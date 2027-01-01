from __future__ import annotations

import asyncio
import ctypes
import hashlib
import json
import os
import struct
import uuid
from pathlib import Path
from typing import Callable, Awaitable

# Shared LazyPC file-channel wire format:
# magic(4) + header_length(uint32 BE) + UTF-8 JSON header + optional raw payload.
MAGIC = b"LPF1"
CHUNK_SIZE = 60 * 1024
MAX_HEADER = 56 * 1024


def encode_frame(kind: str, **fields) -> bytes:
    header = json.dumps({"type": kind, **fields}, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    if len(header) > MAX_HEADER:
        raise ValueError("file protocol header too large")
    return MAGIC + struct.pack(">I", len(header)) + header


def encode_chunk(transfer_id: str, index: int, payload: bytes) -> bytes:
    head = encode_frame("chunk", id=transfer_id, index=index)
    return head + payload


def decode_frame(data: bytes) -> tuple[dict, bytes]:
    if len(data) < 8 or data[:4] != MAGIC:
        raise ValueError("invalid file-channel frame")
    size = struct.unpack(">I", data[4:8])[0]
    if size <= 0 or size > MAX_HEADER or len(data) < 8 + size:
        raise ValueError("invalid file-channel header length")
    header = json.loads(data[8:8 + size].decode("utf-8"))
    if not isinstance(header, dict) or not isinstance(header.get("type"), str):
        raise ValueError("invalid file-channel header")
    return header, data[8 + size:]


class FileTransferManager:
    """Authenticated-session file transfer manager for the dedicated files channel."""

    def __init__(self, send_bytes: Callable[[bytes], bool], on_event=None, download_dir=None):
        self._send = send_bytes
        self._on_event = on_event
        self._download_dir = Path(download_dir or (Path.home() / "Downloads" / "LazyPC"))
        self._download_dir.mkdir(parents=True, exist_ok=True)
        self._incoming: dict[str, dict] = {}
        self._acks: dict[tuple[str, int], asyncio.Future] = {}
        self._send_lock = asyncio.Lock()
        self._outgoing: dict[str, asyncio.Task] = {}

    async def _emit(self, event: dict):
        if self._on_event:
            result = self._on_event(event)
            if asyncio.iscoroutine(result):
                await result

    async def _send_frame(self, frame: bytes):
        # Native layer applies its own bufferedAmount limit. Retry briefly rather
        # than allowing a file queue to grow and starve control traffic.
        for _ in range(100):
            if self._send(frame):
                return
            await asyncio.sleep(0.025)
        raise RuntimeError("files channel is busy or closed")

    @staticmethod
    def _sha256_file(source: Path, limit: int | None = None) -> str:
        digest = hashlib.sha256()
        remaining = limit
        with source.open("rb") as stream:
            while remaining is None or remaining > 0:
                block = stream.read(CHUNK_SIZE if remaining is None else min(CHUNK_SIZE, remaining))
                if not block:
                    break
                digest.update(block)
                if remaining is not None:
                    remaining -= len(block)
        return digest.hexdigest()

    async def send_file(
        self,
        path: str | os.PathLike,
        *,
        transfer_id: str | None = None,
        offset: int = 0,
        resume: dict | None = None,
    ):
        source = Path(path).expanduser().resolve(strict=True)
        if not source.is_file():
            raise ValueError("source is not a regular file")
        stat = source.stat()
        size = stat.st_size
        if size > 20 * 1024**3:
            raise ValueError("file exceeds 20 GiB limit")

        full_hash = await asyncio.to_thread(self._sha256_file, source)
        transfer_id = transfer_id or uuid.uuid4().hex
        start_index = 0
        actual_offset = 0
        if resume:
            requested_offset = int(resume.get("offset", 0))
            requested_index = int(resume.get("index", -1))
            valid_boundary = requested_offset == size or requested_offset % CHUNK_SIZE == 0
            expected_index = (requested_offset + CHUNK_SIZE - 1) // CHUNK_SIZE
            identity_matches = (
                int(resume.get("size", -1)) == size
                and int(resume.get("mtime_ns", -1)) == stat.st_mtime_ns
                and str(resume.get("sha256", "")) == full_hash
                and requested_index == expected_index
                and 0 <= requested_offset <= size
                and valid_boundary
            )
            prefix_matches = False
            if identity_matches:
                prefix_hash = await asyncio.to_thread(self._sha256_file, source, requested_offset)
                prefix_matches = prefix_hash == str(resume.get("prefix_sha256", ""))
            if identity_matches and prefix_matches:
                actual_offset = requested_offset
                start_index = requested_index
            else:
                # Keep the request id stable. The receiver treats start(offset=0)
                # as a clean restart and can still correlate cancel/error events.
                actual_offset = 0
                start_index = 0

        await self._send_frame(encode_frame(
            "start", id=transfer_id, name=source.name, size=size,
            chunk_size=CHUNK_SIZE, offset=actual_offset, index=start_index,
            sha256=full_hash, mtime_ns=stat.st_mtime_ns, path=str(source)
        ))
        await self._emit({"type": "send_started", "id": transfer_id, "name": source.name, "size": size, "done": actual_offset})
        index = start_index
        sent = actual_offset
        try:
            with source.open("rb") as stream:
                stream.seek(actual_offset)
                while True:
                    chunk = stream.read(CHUNK_SIZE)
                    if not chunk:
                        break
                    future = asyncio.get_running_loop().create_future()
                    key = (transfer_id, index)
                    self._acks[key] = future
                    packet = encode_chunk(transfer_id, index, chunk)
                    try:
                        async with self._send_lock:
                            for attempt in range(5):
                                await self._send_frame(packet)
                                try:
                                    await asyncio.wait_for(asyncio.shield(future), timeout=3.0)
                                    break
                                except asyncio.TimeoutError:
                                    if attempt == 4:
                                        raise RuntimeError(f"chunk {index} was not acknowledged")
                    finally:
                        self._acks.pop(key, None)
                    sent += len(chunk)
                    index += 1
                    await self._emit({"type": "send_progress", "id": transfer_id, "name": source.name, "size": size, "done": sent})
            await self._send_frame(encode_frame("finish", id=transfer_id, sha256=full_hash, chunks=index))
            await self._emit({"type": "send_complete", "id": transfer_id, "name": source.name, "size": size, "done": size})
            return transfer_id
        except asyncio.CancelledError:
            await self._emit({"type": "cancelled", "id": transfer_id, "name": source.name, "done": sent, "size": size})
            raise
        finally:
            for key in [key for key in self._acks if key[0] == transfer_id]:
                future = self._acks.pop(key, None)
                if future and not future.done():
                    future.cancel()

    async def _run_download(self, transfer_id: str, source: Path, resume: dict | None):
        try:
            await self.send_file(source, transfer_id=transfer_id, resume=resume)
        except asyncio.CancelledError:
            try:
                await asyncio.shield(self._send_frame(encode_frame("cancelled", id=transfer_id)))
            except Exception:
                pass
            raise
        except Exception as error:
            await self._send_frame(encode_frame("file_error", id=transfer_id, path=str(source), message=str(error)[:500]))
            await self._emit({"type": "error", "id": transfer_id, "message": str(error)})
        finally:
            self._outgoing.pop(transfer_id, None)

    async def handle_frame(self, data: bytes):
        transfer_id = ""
        kind = "unknown"
        try:
            header, payload = decode_frame(data)
            transfer_id = str(header.get("id", ""))
            kind = str(header.get("type", "unknown"))
            await self._handle_frame(header, payload)
        except asyncio.CancelledError:
            raise
        except Exception as error:
            # File-channel protocol errors are isolated to this transfer. In
            # particular, they must not escape into the native WebRTC event loop.
            if transfer_id and kind in {"start", "chunk", "finish"}:
                state = self._incoming.pop(transfer_id, None)
                if state:
                    try:
                        state["stream"].close()
                    except Exception:
                        pass
                    try:
                        state["temp"].unlink(missing_ok=True)
                    except OSError:
                        pass
            await self._emit({"type": "error", "id": transfer_id, "message": str(error)[:500]})
            if transfer_id and kind in {"start", "chunk", "finish", "download"}:
                try:
                    await self._send_frame(encode_frame(
                        "file_error", id=transfer_id, message=str(error)[:500]
                    ))
                except Exception:
                    pass

    async def _handle_frame(self, header: dict, payload: bytes):
        kind = header["type"]
        transfer_id = str(header.get("id", ""))
        if kind == "ack":
            key = (transfer_id, int(header.get("index", -1)))
            future = self._acks.get(key)
            if future and not future.done():
                future.set_result(True)
            return
        if kind == "list":
            requested_path = header.get("path")
            try:
                offset = max(0, int(header.get("offset", 0)))
                result = await asyncio.to_thread(self._list_directory, requested_path, offset)
                await self._send_frame(encode_frame("list_result", **result))
            except Exception as error:
                await self._send_frame(encode_frame(
                    "list_error", path=str(requested_path or ""), message=str(error)[:500]
                ))
            return
        if kind == "download":
            requested_path = header.get("path")
            try:
                source = self._resolve_pc_path(requested_path, must_be_file=True)
                if not transfer_id:
                    raise ValueError("download request has no transfer id")
                previous = self._outgoing.get(transfer_id)
                if previous and not previous.done():
                    await self._send_frame(encode_frame("file_error", id=transfer_id, message="Эта загрузка уже выполняется"))
                    return
                resume = header.get("resume") if isinstance(header.get("resume"), dict) else None
                task = asyncio.create_task(self._run_download(transfer_id, source, resume))
                self._outgoing[transfer_id] = task
            except Exception as error:
                await self._send_frame(encode_frame(
                    "file_error", id=transfer_id, path=str(requested_path or ""), message=str(error)[:500]
                ))
            return
        if kind == "start":
            name = Path(str(header.get("name", "file"))).name
            size = int(header.get("size", -1))
            if not transfer_id or size < 0 or size > 20 * 1024**3:
                raise ValueError("invalid incoming file metadata")
            previous = self._incoming.pop(transfer_id, None)
            if previous:
                try:
                    previous["stream"].close()
                except OSError:
                    pass
            temp = self._download_dir / f".{transfer_id}.part"
            stream = temp.open("w+b")
            self._incoming[transfer_id] = {"name": name, "size": size, "done": 0, "index": 0, "hash": hashlib.sha256(), "temp": temp, "stream": stream}
            await self._emit({"type": "receive_started", "id": transfer_id, "name": name, "size": size, "done": 0})
            return
        state = self._incoming.get(transfer_id)
        if kind == "chunk":
            if state is None:
                raise ValueError("chunk for unknown transfer")
            index = int(header.get("index", -1))
            if not payload or len(payload) > CHUNK_SIZE:
                raise ValueError("invalid file chunk size")
            # App-level ACKs may be delayed. A retransmitted block that was
            # already committed must be ACKed again, never written twice.
            if index < state["index"]:
                if index < 0:
                    raise ValueError("negative file chunk index")
                position = index * CHUNK_SIZE
                expected_length = min(CHUNK_SIZE, max(0, state["size"] - position))
                if expected_length != len(payload) or position + len(payload) > state["done"]:
                    raise ValueError("duplicate file chunk is outside committed range")
                state["stream"].flush()
                state["stream"].seek(position)
                previous = state["stream"].read(len(payload))
                state["stream"].seek(0, os.SEEK_END)
                if previous != payload:
                    raise ValueError("duplicate file chunk content mismatch")
                await self._send_frame(encode_frame("ack", id=transfer_id, index=index))
                return
            if index != state["index"]:
                raise ValueError(f"unexpected file chunk index {index}; expected {state['index']}")
            expected_length = min(CHUNK_SIZE, max(0, state["size"] - state["done"]))
            if len(payload) != expected_length:
                raise ValueError(f"invalid file chunk length {len(payload)}; expected {expected_length}")
            state["stream"].write(payload)
            state["hash"].update(payload)
            state["done"] += len(payload)
            state["index"] += 1
            await self._send_frame(encode_frame("ack", id=transfer_id, index=index))
            await self._emit({"type": "receive_progress", "id": transfer_id, "name": state["name"], "size": state["size"], "done": state["done"]})
            return
        if kind == "finish":
            if state is None:
                raise ValueError("finish for unknown transfer")
            state["stream"].flush()
            state["stream"].close()
            actual = state["hash"].hexdigest()
            if state["done"] != state["size"] or actual != str(header.get("sha256", "")):
                state["temp"].unlink(missing_ok=True)
                self._incoming.pop(transfer_id, None)
                raise ValueError("file size or SHA-256 mismatch")
            target = self._download_dir / state["name"]
            if target.exists():
                stem, suffix = target.stem, target.suffix
                n = 1
                while target.exists():
                    target = self._download_dir / f"{stem} ({n}){suffix}"
                    n += 1
            state["temp"].replace(target)
            self._incoming.pop(transfer_id, None)
            await self._emit({"type": "receive_complete", "id": transfer_id, "name": target.name, "path": str(target), "size": state["size"], "done": state["size"]})
            return
        if kind == "cancel":
            outgoing = self._outgoing.get(transfer_id)
            if outgoing and not outgoing.done():
                outgoing.cancel()
                # The outgoing task sends its own cancellation acknowledgement.
                return
            if state:
                state["stream"].close()
                state["temp"].unlink(missing_ok=True)
                self._incoming.pop(transfer_id, None)
            await self._send_frame(encode_frame("cancelled", id=transfer_id))
            await self._emit({"type": "cancelled", "id": transfer_id})
            return
        raise ValueError(f"unknown file protocol message: {kind}")

    @staticmethod
    def _available_drives() -> list[Path]:
        """Return local Windows drive roots; no arbitrary root is accepted from the phone."""
        if os.name == "nt":
            mask = ctypes.windll.kernel32.GetLogicalDrives()
            return [Path(f"{chr(65 + index)}:/") for index in range(26) if mask & (1 << index)]
        # Allows protocol tests to run on non-Windows hosts without exposing the host root.
        return [Path(Path.home().anchor or str(Path.home()))]

    @classmethod
    def _resolve_pc_path(cls, raw_path, *, must_be_file=False) -> Path:
        if not isinstance(raw_path, str) or not raw_path.strip():
            raise ValueError("path is required")
        target = Path(raw_path).expanduser().resolve(strict=True)
        allowed_roots = [root.resolve(strict=True) for root in cls._available_drives()]
        if not any(target == root or root in target.parents for root in allowed_roots):
            raise PermissionError("path is outside an available drive")
        if must_be_file and not target.is_file():
            raise ValueError("selected item is not a file")
        if not must_be_file and not target.is_dir():
            raise ValueError("selected item is not a folder")
        return target

    @classmethod
    def _list_directory(cls, raw_path=None, offset: int = 0) -> dict:
        if raw_path in (None, ""):
            entries = []
            for root in cls._available_drives():
                try:
                    resolved = root.resolve(strict=True)
                    entries.append({"name": f"{resolved.drive or 'Root'} ({root})", "path": str(root), "is_dir": True, "size": 0})
                except OSError:
                    continue
            return {"path": "", "parent": None, "entries": entries, "offset": 0, "next_offset": None, "truncated": False}

        folder = cls._resolve_pc_path(raw_path)
        entries = []
        truncated = False
        try:
            children = list(folder.iterdir())
        except PermissionError:
            raise PermissionError("access denied")
        children.sort(key=lambda item: (not item.is_dir(), item.name.casefold()))
        page_size = 10
        page = children[offset:offset + page_size]
        truncated = offset + page_size < len(children)
        for child in page:
            try:
                resolved = child.resolve(strict=True)
                # Do not expose symlinks/junctions that escape the selected drive.
                if not any(resolved == root or root in resolved.parents for root in [r.resolve(strict=True) for r in cls._available_drives()]):
                    continue
                is_dir = resolved.is_dir()
                if not is_dir and not resolved.is_file():
                    continue
                resolved_text = str(resolved)
                if len(resolved_text) > 1024:
                    continue
                entries.append({
                    "name": child.name[:160],
                    "path": resolved_text,
                    "is_dir": is_dir,
                    "size": 0 if is_dir else resolved.stat().st_size,
                })
            except (OSError, PermissionError):
                continue
        parent = str(folder.parent) if folder.parent != folder else None
        next_offset = offset + page_size if truncated else None
        return {"path": str(folder), "parent": parent, "entries": entries, "offset": offset, "next_offset": next_offset, "truncated": truncated}

    def close(self):
        for state in self._incoming.values():
            try:
                state["stream"].close()
                state["temp"].unlink(missing_ok=True)
            except OSError:
                pass
        self._incoming.clear()
        for task in self._outgoing.values():
            task.cancel()
        self._outgoing.clear()
        for future in self._acks.values():
            if not future.done():
                future.cancel()
        self._acks.clear()

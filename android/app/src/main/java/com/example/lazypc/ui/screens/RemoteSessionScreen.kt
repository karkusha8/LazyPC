package com.example.lazypc.ui.screens

import android.content.res.Configuration
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.lazypc.input.keyboard.core.KeyboardEngine
import com.example.lazypc.input.keyboard.emit.KeyboardEmitter
import com.example.lazypc.input.keyboard.ui.KeyboardScreen
import com.example.lazypc.input.mouse.CursorState
import com.example.lazypc.video.CustomVideoRenderer
import com.example.lazypc.video.ScreenViewport
import com.example.lazypc.video.VideoGestureController
import org.webrtc.EglBase
import kotlin.math.roundToInt

private val LazyBackground = Color(0xFFF7F5F9)
private val LazySurface = Color(0xFFFFFFFF)
private val LazyPrimary = Color(0xFF7655B7)
private val LazyText = Color(0xFF24212A)
private val LazySecondary = Color(0xFF8E8995)
private val LazyBorder = Color(0xFFE9E3F0)
private val LazyGreen = Color(0xFF20A34A)

data class RecentFileTransfer(
    val name: String,
    val direction: String,
    val sizeBytes: Long,
    val completedAtMillis: Long
)

data class RemoteFileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun RemoteSessionScreen(
    eglContext: EglBase.Context,
    videoWidth: Int,
    videoHeight: Int,
    onSurfaceCreated: (CustomVideoRenderer) -> Unit,
    onTouch: (MotionEvent) -> Unit,
    cursorState: CursorState,
    onMouseAreaSizeChanged: (Float, Float) -> Unit,
    onVideoAreaSizeChanged: (Float, Float) -> Unit,
    onRecenterMouse: (Float, Float) -> Unit,
    onMouseActionBoundsChanged: (Float, Float, Float, Float) -> Unit,
    keyboardEngine: KeyboardEngine,
    keyboardEmitter: KeyboardEmitter,
    onDragModeChanged: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    onSendFile: () -> Unit,
    fileTransferStatus: String?,
    fileTransferProgress: Float? = null,
    activeRemoteDownloadId: String? = null,
    onCancelRemoteDownload: (String) -> Unit = {},
    recentFileTransfers: List<RecentFileTransfer> = emptyList(),
    mouseSensitivity: Int,
    onMouseSensitivityChange: (Int) -> Unit,
    onMouseSensitivityChangeFinished: (Int) -> Unit,
    pcName: String = "Подключённый ПК",
    initialDragModeEnabled: Boolean = false,
    remoteFiles: List<RemoteFileEntry> = emptyList(),
    remotePath: String = "",
    remoteParentPath: String? = null,
    remoteFilesLoading: Boolean = false,
    remoteNextOffset: Int = -1,
    onRequestRemoteDirectory: (String?, Int) -> Unit = { _, _ -> },
    onDownloadRemoteFile: (String) -> Unit = {}
) {
    var keyboardVisible by remember { mutableStateOf(false) }
    var dragModeEnabled by remember(initialDragModeEnabled) {
        mutableStateOf(initialDragModeEnabled)
    }
    var panModeActive by remember { mutableStateOf(false) }
    var moreDialogVisible by remember { mutableStateOf(false) }
    var filesPanelVisible by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var sensitivitySliderValue by remember(mouseSensitivity) {
        mutableFloatStateOf(mouseSensitivity.toFloat())
    }

    val viewport = remember { ScreenViewport() }
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    val gestureController = remember(viewport) {
        VideoGestureController(
            viewport = viewport,
            onMouseEvent = onTouch,
            onPanModeChanged = { panModeActive = it },
            onRecenterMouse = onRecenterMouse
        )
    }

    DisposableEffect(gestureController) {
        onDispose { gestureController.dispose() }
    }

    LaunchedEffect(videoWidth, videoHeight) {
        if (videoWidth > 0 && videoHeight > 0) {
            viewport.setVideoSize(videoWidth.toFloat(), videoHeight.toFloat())
        }
    }

    LaunchedEffect(
        viewport.scale,
        viewport.offsetX,
        viewport.offsetY,
        viewport.fittedWidth,
        viewport.fittedHeight
    ) {
        val width = viewport.fittedWidth
        val height = viewport.fittedHeight
        if (width <= 0f || height <= 0f) return@LaunchedEffect

        val scale = viewport.scale.coerceAtLeast(0.0001f)
        val centerX = width / 2f
        val centerY = height / 2f

        val minX = (centerX + (0f - centerX - viewport.offsetX) / scale).coerceIn(0f, width)
        val maxX = (centerX + (width - centerX - viewport.offsetX) / scale).coerceIn(0f, width)
        val minY = (centerY + (0f - centerY - viewport.offsetY) / scale).coerceIn(0f, height)
        val maxY = (centerY + (height - centerY - viewport.offsetY) / scale).coerceIn(0f, height)

        onMouseActionBoundsChanged(
            minOf(minX, maxX), maxOf(minX, maxX),
            minOf(minY, maxY), maxOf(minY, maxY)
        )
    }

    fun updateViewportSize(width: Int, height: Int) {
        viewport.setViewportSize(width.toFloat(), height.toFloat())
        gestureController.updateTouchAreaSize(width.toFloat(), height.toFloat())
        onMouseAreaSizeChanged(width.toFloat(), height.toFloat())
    }

    if (moreDialogVisible) {
        AlertDialog(
            onDismissRequest = { moreDialogVisible = false },
            containerColor = LazySurface,
            title = { Text("Дополнительно", color = LazyText, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Чувствительность мыши", color = LazyText, fontWeight = FontWeight.Medium)
                            Text(
                                sensitivitySliderValue.roundToInt().toString(),
                                color = LazyPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Slider(
                            value = sensitivitySliderValue,
                            onValueChange = {
                                val level = it.roundToInt().coerceIn(1, 100)
                                sensitivitySliderValue = level.toFloat()
                                onMouseSensitivityChange(level)
                            },
                            onValueChangeFinished = {
                                onMouseSensitivityChangeFinished(sensitivitySliderValue.roundToInt())
                            },
                            valueRange = 1f..100f,
                            steps = 98
                        )
                        Text("50 — стандартная скорость", color = LazySecondary, fontSize = 12.sp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    sensitivitySliderValue = 50f
                                    onMouseSensitivityChange(50)
                                    onMouseSensitivityChangeFinished(50)
                                }
                            ) {
                                Text("Сбросить", color = LazyPrimary)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Режим перетаскивания", color = LazyText, fontWeight = FontWeight.Medium)
                            Text("Зажатие и перемещение объектов", color = LazySecondary, fontSize = 12.sp)
                        }
                        Switch(
                            checked = dragModeEnabled,
                            onCheckedChange = {
                                dragModeEnabled = it
                                onDragModeChanged(it)
                            }
                        )
                    }
                    if (!fileTransferStatus.isNullOrBlank()) {
                        Text(fileTransferStatus, color = LazySecondary, fontSize = 12.sp)
                    }
                    TextButton(
                        onClick = {
                            moreDialogVisible = false
                            onSendFile()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Отправить файл на ПК", color = LazyPrimary)
                    }
                    TextButton(
                        onClick = {
                            moreDialogVisible = false
                            onDisconnect()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Отключиться", color = Color(0xFFB3261E))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { moreDialogVisible = false }) {
                    Text("Готово", color = LazyPrimary)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LazyBackground)
    ) {
        if (!fullscreen) {
            SessionHeader(
                pcName = pcName,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                onBack = onDisconnect,
                onFullscreen = { fullscreen = true }
            )
        }

        if (filesPanelVisible && !fullscreen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.Black)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.48f)
                        .onSizeChanged { updateViewportSize(it.width, it.height) }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInteropFilter { event ->
                                gestureController.handleTouch(event)
                                true
                            }
                    ) {
                        VideoViewport(
                            viewport = viewport,
                            eglContext = eglContext,
                            onSurfaceCreated = onSurfaceCreated,
                            cursorState = cursorState,
                            cursorScale = if (isLandscape) 0.8f else 0.7f,
                            onVideoAreaSizeChanged = onVideoAreaSizeChanged
                        )
                    }
                    PanModeOverlay(visible = panModeActive, onExit = { gestureController.exitPanMode() })
                }
                FilesPanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.52f),
                    fileTransferStatus = fileTransferStatus,
                    fileTransferProgress = fileTransferProgress,
                    activeRemoteDownloadId = activeRemoteDownloadId,
                    onCancelRemoteDownload = onCancelRemoteDownload,
                    recentFiles = recentFileTransfers,
                    remoteFiles = remoteFiles,
                    remotePath = remotePath,
                    remoteParentPath = remoteParentPath,
                    remoteFilesLoading = remoteFilesLoading,
                    remoteNextOffset = remoteNextOffset,
                    onRequestDirectory = onRequestRemoteDirectory,
                    onDownloadRemoteFile = onDownloadRemoteFile,
                    onSendToPc = onSendFile
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.Black)
                    .onSizeChanged { updateViewportSize(it.width, it.height) }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInteropFilter { event ->
                            gestureController.handleTouch(event)
                            true
                        }
                ) {
                    VideoViewport(
                        viewport = viewport,
                        eglContext = eglContext,
                        onSurfaceCreated = onSurfaceCreated,
                        cursorState = cursorState,
                        cursorScale = if (isLandscape) 0.8f else 0.7f,
                        onVideoAreaSizeChanged = onVideoAreaSizeChanged
                    )
                }
                PanModeOverlay(visible = panModeActive, onExit = { gestureController.exitPanMode() })
                if (fullscreen) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                            .clip(RoundedCornerShape(14.dp)).clickable { fullscreen = false },
                        color = Color(0x66FFFFFF)
                    ) {
                        Icon(Icons.Default.FullscreenExit, contentDescription = "Выйти из полноэкранного режима", tint = LazyText, modifier = Modifier.padding(8.dp))
                    }
                }
            }
        }

        if (keyboardVisible && !fullscreen) {
            KeyboardScreen(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(if (isLandscape) 0.9f else 0.78f),
                keyboardEngine = keyboardEngine,
                keyboardEmitter = keyboardEmitter
            )
        }

        if (!filesPanelVisible && !fileTransferStatus.isNullOrBlank() && fileTransferProgress != null) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                color = LazySurface,
                shape = RoundedCornerShape(12.dp),
                shadowElevation = 2.dp
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Download, contentDescription = null, tint = LazyPrimary, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(fileTransferStatus.substringAfter(": ", fileTransferStatus), color = LazyText, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        Text("${(fileTransferProgress.coerceIn(0f, 1f) * 100).roundToInt()}%", color = LazyPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        if (activeRemoteDownloadId != null) {
                            TextButton(onClick = { onCancelRemoteDownload(activeRemoteDownloadId) }, contentPadding = PaddingValues(start = 8.dp, end = 0.dp, top = 0.dp, bottom = 0.dp)) {
                                Text("✕", color = Color(0xFFB3261E), fontSize = 14.sp)
                            }
                        }
                    }
                    LinearProgressIndicator(progress = fileTransferProgress.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth().height(3.dp), color = LazyPrimary, trackColor = LazyBorder)
                }
            }
        }

        if (!fullscreen) {
            ControlDock(
                keyboardVisible = keyboardVisible,
                onMouse = { keyboardVisible = false; filesPanelVisible = false },
                onKeyboard = { filesPanelVisible = false; keyboardVisible = !keyboardVisible },
                onFiles = {
                    keyboardVisible = false
                    val opening = !filesPanelVisible
                    filesPanelVisible = opening
                    if (opening) onRequestRemoteDirectory(null, 0)
                },
                filesSelected = filesPanelVisible,
                onMore = { moreDialogVisible = true }
            )
        }
    }
}

@Composable
private fun FilesPanel(
    modifier: Modifier = Modifier,
    fileTransferStatus: String?,
    fileTransferProgress: Float?,
    activeRemoteDownloadId: String?,
    onCancelRemoteDownload: (String) -> Unit,
    recentFiles: List<RecentFileTransfer>,
    remoteFiles: List<RemoteFileEntry>,
    remotePath: String,
    remoteParentPath: String?,
    remoteFilesLoading: Boolean,
    remoteNextOffset: Int,
    onRequestDirectory: (String?, Int) -> Unit,
    onDownloadRemoteFile: (String) -> Unit,
    onSendToPc: () -> Unit
) {
    Column(
        modifier = modifier
            .background(Color(0xFF111114))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Файлы", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("Передача с ПК и на ПК", color = Color(0xFFAAA6B0), fontSize = 11.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(
                modifier = Modifier.weight(1f).height(52.dp).clickable(onClick = onSendToPc),
                color = LazyPrimary, shape = RoundedCornerShape(14.dp)
            ) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(Icons.Default.Upload, contentDescription = null, tint = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("На компьютер", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("Выбрать файл", color = Color.White.copy(alpha = 0.8f), fontSize = 10.sp)
                    }
                }
            }
            Surface(
                modifier = Modifier.weight(1f).height(52.dp),
                color = Color(0xFF29272E), shape = RoundedCornerShape(14.dp)
            ) {
                Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = Color(0xFFD0BDF5))
                    Spacer(Modifier.width(7.dp))
                    Column {
                        Text("С компьютера", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("Выберите файл ниже", color = Color(0xFFB8B3BE), fontSize = 10.sp)
                    }
                }
            }
        }
        if (!fileTransferStatus.isNullOrBlank()) {
            Surface(color = Color(0xFF242229), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fileTransferStatus, color = Color.White, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        if (fileTransferProgress != null) Text("${(fileTransferProgress.coerceIn(0f, 1f) * 100).roundToInt()}%", color = Color(0xFFD0BDF5), fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                        if (activeRemoteDownloadId != null) {
                            TextButton(onClick = { onCancelRemoteDownload(activeRemoteDownloadId) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                                Text("Отменить", color = Color(0xFFFF9B9B), fontSize = 10.sp)
                            }
                        }
                    }
                    if (fileTransferProgress != null) {
                        LinearProgressIndicator(progress = fileTransferProgress.coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth(), color = Color(0xFFB99AEF), trackColor = Color(0xFF494550))
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                modifier = Modifier.size(30.dp).clickable(enabled = !remoteFilesLoading && remotePath.isNotBlank()) {
                    onRequestDirectory(remoteParentPath, 0)
                },
                color = Color(0xFF29272E), shape = RoundedCornerShape(9.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "На уровень выше", tint = if (remotePath.isNotBlank()) Color.White else Color(0xFF68646D), modifier = Modifier.size(17.dp))
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Файлы компьютера", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(if (remotePath.isBlank()) "Этот компьютер · диски" else remotePath, color = Color(0xFFAAA6B0), fontSize = 10.sp, maxLines = 1)
            }
            TextButton(onClick = { onRequestDirectory(remotePath.takeIf { it.isNotBlank() }, 0) }, enabled = !remoteFilesLoading) {
                Text("Обновить", color = Color(0xFFD0BDF5), fontSize = 11.sp)
            }
        }
        if (remoteFilesLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Color(0xFFB99AEF), trackColor = Color(0xFF494550))
        }
        if (remoteFiles.isEmpty() && !remoteFilesLoading) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("Нет элементов или папка недоступна", color = Color(0xFFAAA6B0), fontSize = 12.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(remoteFiles, key = { it.path }) { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color(0xFF242229))
                            .clickable(enabled = !remoteFilesLoading && (entry.isDirectory || activeRemoteDownloadId == null)) {
                                if (entry.isDirectory) onRequestDirectory(entry.path, 0) else onDownloadRemoteFile(entry.path)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (entry.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                            contentDescription = null,
                            tint = if (entry.isDirectory) Color(0xFFD0BDF5) else Color(0xFFAAA6B0),
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(entry.name, color = Color.White, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        Text(if (entry.isDirectory) "Папка" else formatFileSize(entry.sizeBytes), color = Color(0xFFAAA6B0), fontSize = 10.sp)
                        Spacer(Modifier.width(5.dp))
                        Icon(if (entry.isDirectory) Icons.Default.ArrowBack else Icons.Default.Download, contentDescription = null, tint = Color(0xFFAAA6B0), modifier = Modifier.size(14.dp))
                    }
                }
                if (remoteNextOffset >= 0) {
                    item(key = "remote-more-$remoteNextOffset") {
                        TextButton(
                            onClick = { onRequestDirectory(remotePath.takeIf { it.isNotBlank() }, remoteNextOffset) },
                            enabled = !remoteFilesLoading,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Показать ещё", color = Color(0xFFD0BDF5), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        if (recentFiles.isNotEmpty()) {
            Text("Недавние передачи: " + recentFiles.take(2).joinToString(" · ") { it.name }, color = Color(0xFFAAA6B0), fontSize = 10.sp, maxLines = 1)
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes Б"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${"%.1f".format(kb)} КБ"
    return "${"%.1f".format(kb / 1024.0)} МБ"
}

@Composable
private fun SessionHeader(
    pcName: String,
    videoWidth: Int,
    videoHeight: Int,
    onBack: () -> Unit,
    onFullscreen: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LazyBackground
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = RoundedCornerShape(14.dp),
                color = Color.Transparent,
                onClick = onBack
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = LazyText)
                }
            }

            Spacer(Modifier.width(8.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    text = pcName,
                    color = LazyText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(Modifier.size(7.dp), shape = RoundedCornerShape(50), color = LazyGreen) {}
                    Spacer(Modifier.width(6.dp))
                    val resolution = if (videoWidth > 0 && videoHeight > 0) {
                        "${videoWidth}×${videoHeight}"
                    } else {
                        "Ожидание видео"
                    }
                    Text(
                        text = "Подключено · $resolution",
                        color = LazySecondary,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onFullscreen),
                color = Color.Transparent
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Fullscreen, contentDescription = "На весь экран", tint = LazyText)
                }
            }
        }
    }
}

@Composable
private fun ControlDock(
    keyboardVisible: Boolean,
    onMouse: () -> Unit,
    onKeyboard: () -> Unit,
    onFiles: () -> Unit,
    filesSelected: Boolean,
    onMore: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        color = LazySurface,
        shadowElevation = 12.dp,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            DockItem(
                modifier = Modifier.weight(1f),
                label = "Мышь",
                selected = !keyboardVisible && !filesSelected,
                icon = { Icon(Icons.Default.Mouse, contentDescription = null) },
                onClick = onMouse
            )
            DockItem(
                modifier = Modifier.weight(1f),
                label = "Клавиатура",
                selected = keyboardVisible,
                icon = { Icon(Icons.Default.Keyboard, contentDescription = null) },
                onClick = onKeyboard
            )
            DockItem(
                modifier = Modifier.weight(1f),
                label = "Звук",
                selected = false,
                enabled = false,
                icon = { Icon(Icons.Default.VolumeUp, contentDescription = null) },
                onClick = {}
            )
            DockItem(
                modifier = Modifier.weight(1f),
                label = "Файлы",
                selected = filesSelected,
                icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                onClick = onFiles
            )
            DockItem(
                modifier = Modifier.weight(1f),
                label = "Ещё",
                selected = false,
                icon = { Icon(Icons.Default.MoreHoriz, contentDescription = null) },
                onClick = onMore
            )
        }
    }
}

@Composable
private fun DockItem(
    modifier: Modifier = Modifier,
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    icon: @Composable () -> Unit,
    onClick: () -> Unit
) {
    val foreground = when {
        !enabled -> LazySecondary.copy(alpha = 0.7f)
        selected -> Color.White
        else -> LazyText
    }
    Surface(
        modifier = modifier
            .fillMaxHeight()
            .padding(horizontal = 3.dp)
            .clip(RoundedCornerShape(16.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        color = if (selected) LazyPrimary else Color.Transparent
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            CompositionLocalProviderTint(foreground, icon)
            Spacer(Modifier.height(3.dp))
            Text(label, color = foreground, fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        }
    }
}

@Composable
private fun CompositionLocalProviderTint(
    tint: Color,
    content: @Composable () -> Unit
) {
    androidx.compose.material3.LocalContentColor provides tint
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.material3.LocalContentColor provides tint,
        content = content
    )
}

@Composable
private fun PanModeOverlay(
    visible: Boolean,
    onExit: () -> Unit
) {
    if (!visible) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = LazyPrimary
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("ПЕРЕМЕЩЕНИЕ", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(10.dp))
                Text(
                    "✕",
                    color = Color.White,
                    modifier = Modifier.clickable(onClick = onExit)
                )
            }
        }
    }
}

@Composable
private fun VideoViewport(
    viewport: ScreenViewport,
    eglContext: EglBase.Context,
    onSurfaceCreated: (CustomVideoRenderer) -> Unit,
    cursorState: CursorState,
    cursorScale: Float,
    onVideoAreaSizeChanged: (Float, Float) -> Unit
) {
    val fittedWidth = viewport.fittedWidth.roundToInt()
    val fittedHeight = viewport.fittedHeight.roundToInt()

    LaunchedEffect(fittedWidth, fittedHeight) {
        if (fittedWidth > 0 && fittedHeight > 0) {
            onVideoAreaSizeChanged(fittedWidth.toFloat(), fittedHeight.toFloat())
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clipToBounds()
    ) {
        if (fittedWidth > 0 && fittedHeight > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .width(with(LocalDensity.current) { fittedWidth.toDp() })
                    .height(with(LocalDensity.current) { fittedHeight.toDp() })
                    .clipToBounds()
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        CustomVideoRenderer(context).apply {
                            initRenderer(eglContext)
                            onSurfaceCreated(this)
                            setContentTransform(scale = 1f, offsetX = 0f, offsetY = 0f)
                        }
                    },
                    update = { renderer ->
                        renderer.setContentTransform(
                            scale = viewport.scale,
                            offsetX = viewport.offsetX,
                            offsetY = viewport.offsetY
                        )
                    }
                )
                LocalCursor(
                    modifier = Modifier.fillMaxSize(),
                    cursorState = cursorState,
                    cursorScale = cursorScale,
                    viewport = viewport
                )
            }
        }
    }
}

@Composable
private fun LocalCursor(
    modifier: Modifier = Modifier,
    cursorState: CursorState,
    cursorScale: Float = 1f,
    viewport: ScreenViewport
) {
    androidx.compose.foundation.Canvas(modifier = modifier.fillMaxSize()) {
        val s = cursorScale
        val boxWidth = viewport.fittedWidth
        val boxHeight = viewport.fittedHeight
        val centerX = boxWidth / 2f
        val centerY = boxHeight / 2f
        val cursorX = (cursorState.x - centerX) * viewport.scale + centerX + viewport.offsetX
        val cursorY = (cursorState.y - centerY) * viewport.scale + centerY + viewport.offsetY

        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(cursorX, cursorY)
            lineTo(cursorX, cursorY + 34f * s)
            lineTo(cursorX + 10f * s, cursorY + 25f * s)
            lineTo(cursorX + 17f * s, cursorY + 40f * s)
            lineTo(cursorX + 23f * s, cursorY + 37f * s)
            lineTo(cursorX + 16f * s, cursorY + 23f * s)
            lineTo(cursorX + 30f * s, cursorY + 23f * s)
            close()
        }
        drawPath(
            path = path,
            color = Color.Black,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f * s)
        )
        drawPath(path = path, color = Color.White)
    }
}

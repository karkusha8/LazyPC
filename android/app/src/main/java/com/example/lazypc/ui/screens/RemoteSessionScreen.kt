package com.example.lazypc.ui.screens

import android.content.res.Configuration
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
    mouseSensitivity: Int,
    onMouseSensitivityChange: (Int) -> Unit,
    onMouseSensitivityChangeFinished: (Int) -> Unit,
    pcName: String = "Подключённый ПК",
    initialDragModeEnabled: Boolean = false
) {
    var keyboardVisible by remember { mutableStateOf(false) }
    var dragModeEnabled by remember(initialDragModeEnabled) {
        mutableStateOf(initialDragModeEnabled)
    }
    var panModeActive by remember { mutableStateOf(false) }
    var moreDialogVisible by remember { mutableStateOf(false) }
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

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black)
                .onSizeChanged { updateViewportSize(it.width, it.height) }
        ) {
            // Remote touch input is confined to the video layer.
            // UI overlays remain outside this receiver and can handle their own taps.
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

            PanModeOverlay(
                visible = panModeActive,
                onExit = { gestureController.exitPanMode() }
            )

            if (fullscreen) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { fullscreen = false },
                    color = Color(0x66FFFFFF)
                ) {
                    Icon(
                        imageVector = Icons.Default.FullscreenExit,
                        contentDescription = "Выйти из полноэкранного режима",
                        tint = LazyText,
                        modifier = Modifier.padding(8.dp)
                    )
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

        if (!fullscreen) {
            ControlDock(
                keyboardVisible = keyboardVisible,
                onMouse = { keyboardVisible = false },
                onKeyboard = { keyboardVisible = !keyboardVisible },
                onMore = { moreDialogVisible = true }
            )
        }
    }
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
                selected = !keyboardVisible,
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

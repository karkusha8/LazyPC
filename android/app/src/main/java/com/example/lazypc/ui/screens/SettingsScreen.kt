package com.example.lazypc.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material3.Divider
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lazypc.settings.LazyPcSettings
import com.example.lazypc.settings.LazyPcSettingsStore
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val SettingsBackground = Color(0xFFF7F5F9)
private val SettingsSurface = Color(0xFFFFFFFF)
private val SettingsPrimary = Color(0xFF7655B7)
private val SettingsText = Color(0xFF24212A)
private val SettingsSecondary = Color(0xFF8E8995)
private val SettingsBorder = Color(0xFFE9E3F0)

private enum class SettingsSection(
    val title: String,
    val subtitle: String,
    val icon: ImageVector
) {
    CONTROL("Управление", "Мышь и жесты", Icons.Default.Mouse),
    CLIPBOARD("Буфер обмена", "Синхронизация текста", Icons.Default.ContentPaste),
    ABOUT("О приложении", "Версия и информация", Icons.Default.Info)
}

@Composable
fun SettingsScreen(
    onClose: () -> Unit
) {
    var selectedSection by remember { mutableStateOf<SettingsSection?>(null) }
    val context = LocalContext.current
    val store = remember(context) { LazyPcSettingsStore(context) }
    val settings by store.settings.collectAsState(initial = LazyPcSettings())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SettingsBackground)
    ) {
        SettingsHeader(
            title = selectedSection?.title ?: "Настройки",
            onBack = {
                if (selectedSection != null) selectedSection = null else onClose()
            }
        )

        if (selectedSection == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = SettingsSurface,
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, SettingsBorder)
                ) {
                    Column {
                        SettingsSection.values().forEachIndexed { index, section ->
                            SettingsRow(
                                section = section,
                                onClick = { selectedSection = section }
                            )
                            if (index != SettingsSection.values().lastIndex) {
                                Divider(
                                    modifier = Modifier.padding(start = 68.dp),
                                    color = SettingsBorder
                                )
                            }
                        }
                    }
                }
            }
        } else {
            SettingsDetail(
                section = selectedSection!!,
                settings = settings,
                store = store,
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            )
        }
    }
}

@Composable
private fun SettingsHeader(
    title: String,
    onBack: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = SettingsBackground
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onBack),
                color = Color.Transparent
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.ArrowBack,
                        contentDescription = "Назад",
                        tint = SettingsText
                    )
                }
            }
            Spacer(Modifier.size(8.dp))
            Text(
                title,
                color = SettingsText,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun SettingsRow(
    section: SettingsSection,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(SettingsPrimary.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                section.icon,
                contentDescription = null,
                tint = SettingsPrimary,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                section.title,
                color = SettingsText,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                section.subtitle,
                color = SettingsSecondary,
                fontSize = 12.sp
            )
        }
        Icon(
            Icons.Default.ChevronRight,
            contentDescription = null,
            tint = SettingsSecondary
        )
    }
}

@Composable
private fun SettingsDetail(
    section: SettingsSection,
    settings: LazyPcSettings,
    store: LazyPcSettingsStore,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        when (section) {
            SettingsSection.CONTROL -> {
                var sensitivity by remember(settings.mouseSensitivity) {
                    mutableFloatStateOf(settings.mouseSensitivity)
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = SettingsSurface,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, SettingsBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 17.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Чувствительность мыши",
                                color = SettingsText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Text(
                                sensitivity.roundToInt().toString(),
                                color = SettingsPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Slider(
                            value = sensitivity,
                            onValueChange = { sensitivity = it.roundToInt().toFloat() },
                            onValueChangeFinished = {
                                scope.launch { store.setMouseSensitivity(sensitivity.roundToInt().toFloat()) }
                            },
                            valueRange = 1f..100f,
                            steps = 98
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Медленно · 1", color = SettingsSecondary, fontSize = 11.sp)
                            Text("Стандарт · 50", color = SettingsSecondary, fontSize = 11.sp)
                            Text("Быстро · 100", color = SettingsSecondary, fontSize = 11.sp)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Шкала от 1 до 100. Значение 50 — стандартная скорость. Меняет движение курсора и перетаскивание.",
                            color = SettingsSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    sensitivity = 50f
                                    scope.launch { store.setMouseSensitivity(50f) }
                                }
                            ) {
                                Text("Сбросить", color = SettingsPrimary)
                            }
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = SettingsSurface,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, SettingsBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Режим перетаскивания по умолчанию",
                                color = SettingsText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Будет включаться при начале каждой новой удалённой сессии. Во время сессии режим можно изменить.",
                                color = SettingsSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                        Switch(
                            checked = settings.dragModeDefault,
                            onCheckedChange = { enabled ->
                                scope.launch { store.setDragModeDefault(enabled) }
                            }
                        )
                    }
                }
            }

            SettingsSection.CLIPBOARD -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = SettingsSurface,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, SettingsBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Синхронизация текста",
                                color = SettingsText,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Передавать текст между буфером обмена телефона и подключённого компьютера.",
                                color = SettingsSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                        Switch(
                            checked = settings.clipboardSyncEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch { store.setClipboardSyncEnabled(enabled) }
                            }
                        )
                    }
                }
            }

            SettingsSection.ABOUT -> {
                InfoCard(
                    title = "LazyPC",
                    description = "Приложение для удалённого управления компьютером с Android.\nВерсия: 1.0"
                )
            }
        }
    }
}

@Composable
private fun InfoCard(
    title: String,
    description: String
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = SettingsSurface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, SettingsBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp)
        ) {
            Text(
                title,
                color = SettingsText,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(5.dp))
            Text(
                description,
                color = SettingsSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }
    }
}

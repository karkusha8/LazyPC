package com.example.lazypc.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lazypc.security.TrustedPc
import com.example.lazypc.history.SessionHistoryEntry

@Composable
fun HomeScreen(
    trustedPcs: List<TrustedPc>,
    onComputerClick: (TrustedPc) -> Unit,
    onAddComputer: () -> Unit,
    onConnectById: () -> Unit,
    pcOnline: Map<String, Boolean?> = emptyMap(),
    connecting: Boolean = false,
    connectionError: String? = null,
    onCancelConnection: () -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onDeleteComputer: (TrustedPc) -> Unit = {},
    onRenameComputer: (TrustedPc, String) -> Boolean = { _, _ -> false },
    historyEntries: List<SessionHistoryEntry> = emptyList()
) {
    var selectedPc by remember { mutableStateOf<TrustedPc?>(null) }
    var deletePc by remember { mutableStateOf<TrustedPc?>(null) }
    var renamePc by remember { mutableStateOf<TrustedPc?>(null) }
    var selectedTab by remember { mutableStateOf(LazyPcTab.DEVICES) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Box(modifier = Modifier.weight(1f)) {
            when (selectedTab) {
                LazyPcTab.DEVICES -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .padding(horizontal = 20.dp, vertical = 24.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "LazyPC",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Мои компьютеры",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.62f)
                                )
                            }

                            IconButton(onClick = { selectedTab = LazyPcTab.SETTINGS }) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = "Настройки"
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(28.dp))

                        if (trustedPcs.isEmpty()) {
                            EmptyComputersState(
                                onAddComputer = onAddComputer,
                                onConnectById = onConnectById
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                trustedPcs.forEach { pc ->
                                    ComputerCard(
                                        pc = pc,
                                        online = pcOnline[pc.pcIdentityPublic],
                                        onClick = { selectedPc = pc }
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(24.dp))
                            AddComputerButton(onClick = onAddComputer)

                            Spacer(modifier = Modifier.height(2.dp))
                            ConnectByIdButton(onClick = onConnectById)
                        }
                    }
                }

                LazyPcTab.HISTORY -> HistoryScreen(historyEntries)
                LazyPcTab.FILES -> FilesScreen()
                LazyPcTab.SETTINGS -> SettingsScreen(
                    onClose = { selectedTab = LazyPcTab.DEVICES }
                )
            }
        }

        LazyPcBottomNavigation(
            selectedTab = selectedTab,
            onSelect = { selectedTab = it }
        )
    }

    selectedPc?.let { pc ->
        ComputerActionSheet(
            pc = pc,
            online = pcOnline[pc.pcIdentityPublic],
            connecting = connecting,
            connectionError = connectionError,
            onDismiss = {
                if (!connecting) {
                    selectedPc = null
                }
            },
            onConnect = { onComputerClick(pc) },
            onRename = { renamePc = pc },
            onCancelConnection = onCancelConnection,
            onDelete = {
                if (!connecting) {
                    selectedPc = null
                    deletePc = pc
                }
            }
        )
    }

    deletePc?.let { pc ->
        DeleteComputerDialog(
            pc = pc,
            onDismiss = { deletePc = null },
            onConfirm = {
                deletePc = null
                onDeleteComputer(pc)
            }
        )
    }

    renamePc?.let { pc ->
        RenameComputerDialog(
            pc = pc,
            onDismiss = { renamePc = null },
            onConfirm = { newName ->
                if (onRenameComputer(pc, newName)) {
                    if (selectedPc?.pcIdentityPublic == pc.pcIdentityPublic) {
                        selectedPc = pc.copy(name = newName)
                    }
                    renamePc = null
                }
            }
        )
    }
}

@Composable
private fun ComputerCard(
    pc: TrustedPc,
    online: Boolean?,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Computer,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.size(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = pc.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )

                pc.platform?.takeIf { it.isNotBlank() }?.let { platform ->
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = platform,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.height(5.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when (online) {
                                    true -> Color(0xFF4CAF50)
                                    false -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                    null -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.75f)
                                }
                            )
                    )

                    Spacer(modifier = Modifier.size(6.dp))

                    Text(
                        text = when (online) {
                            true -> "Онлайн"
                            false -> "Оффлайн"
                            null -> "Проверяем…"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                }
            }

            Text(
                text = "›",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComputerActionSheet(
    pc: TrustedPc,
    online: Boolean?,
    connecting: Boolean,
    connectionError: String?,
    onDismiss: () -> Unit,
    onConnect: () -> Unit,
    onRename: () -> Unit,
    onCancelConnection: () -> Unit,
    onDelete: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { newValue ->
            !connecting || newValue != androidx.compose.material3.SheetValue.Hidden
        }
    )

    ModalBottomSheet(
        onDismissRequest = {
            if (!connecting) onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Computer,
                    contentDescription = null,
                    modifier = Modifier.size(31.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = pc.name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(3.dp))

            Text(
                text = pc.platform?.takeIf { it.isNotBlank() } ?: "Компьютер",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(7.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            when (online) {
                                true -> Color(0xFF24B34B)
                                false -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                null -> MaterialTheme.colorScheme.tertiary
                            }
                        )
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = when (online) {
                        true -> "Онлайн"
                        false -> "Оффлайн"
                        null -> "Проверяем статус…"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = when (online) {
                        true -> Color(0xFF24A148)
                        false -> MaterialTheme.colorScheme.onSurfaceVariant
                        null -> MaterialTheme.colorScheme.tertiary
                    }
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            if (!connecting && connectionError != null) {
                Text(
                    text = connectionError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            Button(
                onClick = onConnect,
                enabled = !connecting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                if (connecting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(19.dp),
                        strokeWidth = 2.3.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.size(9.dp))
                    Text("Подключение…", fontWeight = FontWeight.SemiBold)
                } else {
                    Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.size(7.dp))
                    Text("Подключиться", fontWeight = FontWeight.SemiBold)
                }
            }

            if (!connecting) {
                Spacer(modifier = Modifier.height(10.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(15.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onRename)
                                .padding(horizontal = 15.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.size(13.dp))
                            Text(
                                text = "Переименовать",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onDelete)
                                .padding(horizontal = 15.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.size(13.dp))
                            Text(
                                text = "Удалить",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Устанавливаем защищённое соединение…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onCancelConnection,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Отменить подключение")
                }
            }
        }
    }
}

@Composable
private fun RenameComputerDialog(
    pc: TrustedPc,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(pc.pcIdentityPublic) { mutableStateOf(pc.name) }
    val normalizedName = name.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Переименовать компьютер") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Название") },
                placeholder = { Text("Например, Домашний ПК") }
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(normalizedName) },
                enabled = normalizedName.isNotEmpty()
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}


@Composable
private fun DeleteComputerDialog(
    pc: TrustedPc,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Удалить компьютер?") },
        text = {
            Text(
                "${pc.name} будет удалён из списка. " +
                        "Для подключения его потребуется добавить снова."
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = "Удалить",
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}


@Composable
private fun AddComputerButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp),
        shape = RoundedCornerShape(17.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary
        )
    ) {
        Icon(
            imageVector = Icons.Default.Add,
            contentDescription = null
        )
        Spacer(modifier = Modifier.size(8.dp))
        Text(
            text = "Добавить компьютер",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun ConnectByIdButton(onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp),
        shape = RoundedCornerShape(17.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.primary
        ),
        border = BorderStroke(
            width = 1.2.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)
        )
    ) {
        Icon(
            imageVector = Icons.Default.Link,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.size(8.dp))
        Text(
            text = "Подключиться по ID",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun EmptyComputersState(
    onAddComputer: () -> Unit,
    onConnectById: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(70.dp))

        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Computer,
                contentDescription = null,
                modifier = Modifier.size(42.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "Нет компьютеров",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Добавьте компьютер или\nподключитесь к нему по ID",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f),
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(24.dp))

        AddComputerButton(onClick = onAddComputer)

        Spacer(modifier = Modifier.height(4.dp))
        ConnectByIdButton(onClick = onConnectById)
    }
}


private enum class LazyPcTab {
    DEVICES, HISTORY, FILES, SETTINGS
}

@Composable
private fun LazyPcBottomNavigation(
    selectedTab: LazyPcTab,
    onSelect: (LazyPcTab) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        color = Color.White,
        shadowElevation = 10.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LazyPcNavItem(
                modifier = Modifier.weight(1f),
                label = "Устройства",
                icon = Icons.Default.Computer,
                selected = selectedTab == LazyPcTab.DEVICES,
                onClick = { onSelect(LazyPcTab.DEVICES) }
            )
            LazyPcNavItem(
                modifier = Modifier.weight(1f),
                label = "История",
                icon = Icons.Default.History,
                selected = selectedTab == LazyPcTab.HISTORY,
                onClick = { onSelect(LazyPcTab.HISTORY) }
            )
            LazyPcNavItem(
                modifier = Modifier.weight(1f),
                label = "Файлы",
                icon = Icons.Default.Folder,
                selected = selectedTab == LazyPcTab.FILES,
                onClick = { onSelect(LazyPcTab.FILES) }
            )
            LazyPcNavItem(
                modifier = Modifier.weight(1f),
                label = "Настройки",
                icon = Icons.Default.Settings,
                selected = selectedTab == LazyPcTab.SETTINGS,
                onClick = { onSelect(LazyPcTab.SETTINGS) }
            )
        }
    }
}

@Composable
private fun LazyPcNavItem(
    modifier: Modifier = Modifier,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    val tint = if (selected) Color(0xFF7655B7) else Color(0xFF8E8995)
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

package com.example.lazypc.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.TransformedText

@Composable
fun ConnectByIdScreen(
    connecting: Boolean,
    connected: Boolean,
    awaitingSecret: Boolean,
    error: String?,
    onConnect: (String) -> Unit,
    onSubmitSecret: (String) -> Unit,
    onBack: () -> Unit
) {
    var pcId by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var verifyingCode by remember { mutableStateOf(false) }

    LaunchedEffect(awaitingSecret, connecting, error) {
        if (!awaitingSecret || !connecting || error != null) {
            verifyingCode = false
        }
    }

    val title = if (awaitingSecret) "Подтверждение" else "Подключение по ID"
    val heading = if (awaitingSecret) "Подтвердите подключение" else "Подключиться к ПК"
    val description = if (awaitingSecret) {
        "Введите одноразовый 9-значный код,\nпоказанный на компьютере"
    } else {
        "Введите ID компьютера,\nк которому хотите подключиться"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, enabled = true) {
                Icon(
                    imageVector = Icons.Default.ArrowBack,
                    contentDescription = "Назад",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }

            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.11f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (awaitingSecret) Icons.Default.Lock else Icons.Default.Computer,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(26.dp))

            Text(
                text = heading,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.62f),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(28.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    if (awaitingSecret) {
                        OutlinedTextField(
                            value = secret,
                            onValueChange = { value ->
                                secret = value.filter { it.isDigit() }.take(9)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !verifyingCode,
                            singleLine = true,
                            label = { Text("Одноразовый код") },
                            leadingIcon = {
                                Icon(Icons.Default.Lock, contentDescription = null)
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            visualTransformation = GroupedDigitsVisualTransformation(),
                            shape = RoundedCornerShape(15.dp),
                            colors = lazyPcTextFieldColors()
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = "${secret.length} / 9",
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.End,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.48f)
                        )

                        Spacer(modifier = Modifier.height(18.dp))

                        Button(
                            onClick = {
                                verifyingCode = true
                                onSubmitSecret(secret)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp),
                            enabled = secret.length == 9 && !verifyingCode,
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary
                            )
                        ) {
                            if (verifyingCode) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.size(10.dp))
                                Text("Проверка кода...")
                            } else {
                                Text("Подтвердить", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = pcId,
                            onValueChange = { value ->
                                pcId = value.filter { it.isDigit() }.take(9)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !connecting,
                            singleLine = true,
                            label = { Text("ID компьютера") },
                            leadingIcon = {
                                Icon(Icons.Default.Link, contentDescription = null)
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            visualTransformation = GroupedDigitsVisualTransformation(),
                            shape = RoundedCornerShape(15.dp),
                            colors = lazyPcTextFieldColors()
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = "${pcId.length} / 9",
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.End,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.48f)
                        )

                        Spacer(modifier = Modifier.height(18.dp))

                        Button(
                            onClick = { onConnect(pcId) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp),
                            enabled = pcId.length == 9 && !connecting,
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary
                            )
                        ) {
                            if (connecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.size(10.dp))
                                Text("Поиск компьютера...")
                            } else {
                                Text("Подключиться", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            if (error != null) {
                Spacer(modifier = Modifier.height(16.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.08f)
                ) {
                    Text(
                        text = error,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "Разовое подключение\nКомпьютер не будет сохранён в списке доверенных",
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.48f)
            )
        }
    }
}

@Composable
private fun lazyPcTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    cursorColor = MaterialTheme.colorScheme.primary
)

/**
 * Displays 9 digits as 123 456 789 while keeping the actual TextField
 * value as raw digits. The callback therefore receives the original string.
 */
private class GroupedDigitsVisualTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text

        if (raw.isEmpty()) {
            return TransformedText(AnnotatedString(""), OffsetMapping.Identity)
        }

        val builder = StringBuilder()
        raw.forEachIndexed { index, char ->
            if (index > 0 && index % 3 == 0) builder.append(' ')
            builder.append(char)
        }

        val transformed = builder.toString()
        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                if (offset <= 0) return 0
                return offset + (offset - 1) / 3
            }

            override fun transformedToOriginal(offset: Int): Int {
                if (offset <= 0) return 0
                var original = 0
                var transformedIndex = 0
                while (transformedIndex < offset && original < raw.length) {
                    if (transformedIndex < transformed.length && transformed[transformedIndex] == ' ') {
                        transformedIndex++
                    } else {
                        transformedIndex++
                        original++
                    }
                }
                return original.coerceIn(0, raw.length)
            }
        }

        return TransformedText(AnnotatedString(transformed), offsetMapping)
    }
}

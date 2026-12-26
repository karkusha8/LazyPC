package com.example.lazypc.ui.screens

import com.example.lazypc.history.SessionHistoryEntry
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val HistoryBackground = Color(0xFFF7F5F9)
private val HistoryPrimary = Color(0xFF7655B7)
private val HistoryText = Color(0xFF24212A)
private val HistorySecondary = Color(0xFF8E8995)
private val HistoryCard = Color(0xFFEFEAF3)
private val HistorySuccess = Color(0xFF2EAD58)

@Composable
fun HistoryScreen(sessions: List<SessionHistoryEntry>) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HistoryBackground)
            .padding(horizontal = 22.dp, vertical = 26.dp)
    ) {
        Text(
            "История",
            color = HistoryText,
            fontSize = 25.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.size(8.dp))
        Text(
            "Недавние подключения",
            color = HistorySecondary,
            fontSize = 13.sp
        )

        if (sessions.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        shape = RoundedCornerShape(26.dp),
                        color = HistoryPrimary.copy(alpha = 0.10f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = null,
                            tint = HistoryPrimary,
                            modifier = Modifier.padding(24.dp).size(52.dp)
                        )
                    }
                    Spacer(Modifier.size(20.dp))
                    Text(
                        "История пока пуста",
                        color = HistoryText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        "Здесь будут отображаться завершённые\nподключения к компьютерам.",
                        color = HistorySecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            val grouped = sessions.sortedByDescending { it.startedAtMillis }
                .groupBy { historyDateLabel(it.startedAtMillis) }

            Column(
                modifier = Modifier.fillMaxSize().padding(top = 22.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                grouped.forEach { (dateLabel, daySessions) ->
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(
                            dateLabel,
                            color = HistoryText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        daySessions.forEach { session ->
                            HistorySessionCard(session)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistorySessionCard(session: SessionHistoryEntry) {
    val timeFormat = rememberHistoryTimeFormat()
    val start = timeFormat.format(Date(session.startedAtMillis))
    val end = timeFormat.format(Date(session.endedAtMillis))
    val duration = formatSessionDuration(session.endedAtMillis - session.startedAtMillis)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(17.dp),
        color = HistoryCard
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = "Подключение завершено",
                tint = HistorySuccess,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    session.computerName,
                    color = HistoryText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Spacer(Modifier.size(3.dp))
                Text(
                    "$start – $end · $duration",
                    color = HistorySecondary,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun rememberHistoryTimeFormat(): SimpleDateFormat =
    androidx.compose.runtime.remember {
        SimpleDateFormat("HH:mm", Locale.getDefault())
    }

private fun historyDateLabel(timestamp: Long): String {
    val target = Calendar.getInstance().apply { timeInMillis = timestamp }
    val today = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }

    return when {
        sameCalendarDay(target, today) -> "Сегодня"
        sameCalendarDay(target, yesterday) -> "Вчера"
        else -> SimpleDateFormat("d MMMM", Locale("ru")).format(Date(timestamp))
    }
}

private fun sameCalendarDay(first: Calendar, second: Calendar): Boolean =
    first.get(Calendar.YEAR) == second.get(Calendar.YEAR) &&
            first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR)

private fun formatSessionDuration(durationMillis: Long): String {
    val totalMinutes = (durationMillis.coerceAtLeast(0L) / 60_000L).toInt()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 -> "$hours ч $minutes мин"
        hours > 0 -> "$hours ч"
        else -> "$minutes мин"
    }
}

@Composable
fun FilesScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(HistoryBackground)
            .padding(horizontal = 22.dp, vertical = 26.dp)
    ) {
        androidx.compose.foundation.layout.Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Файлы",
                color = HistoryText,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            Surface(
                color = HistoryPrimary.copy(alpha = 0.12f),
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    "Скоро",
                    color = HistoryPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = HistoryPrimary.copy(alpha = 0.10f)
                ) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Default.Folder,
                        contentDescription = null,
                        tint = HistoryPrimary,
                        modifier = Modifier
                            .padding(26.dp)
                            .size(58.dp)
                    )
                }
                Spacer(Modifier.size(22.dp))
                Text(
                    "Передача файлов",
                    color = HistoryText,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    "В будущем здесь можно будет\nпередавать файлы между телефоном и ПК.",
                    color = HistorySecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

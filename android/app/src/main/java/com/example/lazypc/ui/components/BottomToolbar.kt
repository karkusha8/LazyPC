package com.example.lazypc.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.lazypc.ui.theme.LazyDarkSurface
import com.example.lazypc.ui.theme.LazyDarkSurfaceAlt
import com.example.lazypc.ui.theme.LazyPrimaryLight
import com.example.lazypc.ui.theme.LazySuccess

@Composable
fun BottomToolbar(
    keyboardVisible: Boolean,
    dragModeEnabled: Boolean,
    onToggleKeyboard: () -> Unit,
    onToggleDrag: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = LazyDarkSurface,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                modifier = Modifier.weight(1f).height(44.dp),
                onClick = onToggleKeyboard,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (keyboardVisible) LazyPrimaryLight else LazyDarkSurfaceAlt,
                    contentColor = if (keyboardVisible) Color(0xFF211632) else Color(0xFFF7F5FA)
                ),
                contentPadding = ButtonDefaults.ContentPadding
            ) {
                Text(
                    text = if (keyboardVisible) "⌨  Клавиатура включена" else "⌨  Клавиатура",
                    style = MaterialTheme.typography.labelLarge
                )
            }

            Button(
                modifier = Modifier.weight(1f).height(44.dp),
                onClick = onToggleDrag,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (dragModeEnabled) LazySuccess else LazyDarkSurfaceAlt,
                    contentColor = if (dragModeEnabled) Color(0xFF10251A) else Color(0xFFF7F5FA)
                ),
                contentPadding = ButtonDefaults.ContentPadding
            ) {
                Text(
                    text = if (dragModeEnabled) "↔  Перетаскивание" else "↔  Перетаскивание",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

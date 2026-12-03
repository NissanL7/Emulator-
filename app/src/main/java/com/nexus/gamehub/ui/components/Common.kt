package com.nexus.gamehub.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexus.gamehub.core.CoreStatus
import com.nexus.gamehub.core.CoreRegistry
import com.nexus.gamehub.ui.theme.NexusColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun StatusChip(status: String, modifier: Modifier = Modifier) {
    val (bg, fg) = when (status) {
        "WORKING" -> NexusColors.Green.copy(alpha = 0.16f) to NexusColors.Green
        "EXPERIMENTAL" -> NexusColors.Amber.copy(alpha = 0.16f) to NexusColors.Amber
        "PLANNED" -> NexusColors.Blue.copy(alpha = 0.16f) to NexusColors.Blue
        else -> NexusColors.Red.copy(alpha = 0.16f) to NexusColors.Red
    }
    val pill = RoundedCornerShape(50)
    Box(
        modifier
            .clip(pill)
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.40f), pill),
    ) {
        Text(
            text = status,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        trailing?.invoke()
    }
}

@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color? = null) {
    Row(modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = valueColor ?: MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

fun formatPlaytime(ms: Long): String {
    if (ms <= 0) return "0 min"
    val minutes = ms / 60000
    val hours = minutes / 60
    return if (hours > 0) "$hours h ${minutes % 60} min" else "$minutes min"
}

fun formatDate(ms: Long?): String {
    if (ms == null || ms <= 0) return "never"
    val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    return sdf.format(Date(ms))
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "%.1f KB".format(bytes / 1e3)
    else -> "$bytes B"
}

fun statusColor(status: CoreStatus): Color = when (status) {
    CoreStatus.WORKING -> NexusColors.Green
    CoreStatus.EXPERIMENTAL -> NexusColors.Amber
    CoreStatus.PLANNED -> NexusColors.Blue
    CoreStatus.UNSUPPORTED -> NexusColors.Red
}

@Composable
fun CardSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .clip(MaterialTheme.shapes.large)
            .background(GlassStyle.Fill)
            .glassBorder(MaterialTheme.shapes.large),
    ) {
        // Specular glass highlight: a soft light band across the top edge of the pane.
        Spacer(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.07f),
                    0.3f to Color.Transparent,
                ),
            ),
        )
        Column(Modifier.padding(16.dp)) { content() }
    }
}

fun labelBackground(status: String) = when (status) {
    "WORKING" -> NexusColors.Green
    "EXPERIMENTAL" -> NexusColors.Amber
    "PLANNED" -> NexusColors.Blue
    else -> NexusColors.Red
}

fun Modifier.badgeBackground(color: Color): Modifier = this.then(
    Modifier.background(color.copy(alpha = 0.16f)),
)

@Composable
fun PlatformBadge(platformName: String, status: String) {
    val pill = RoundedCornerShape(50)
    Box(
        Modifier
            .clip(pill)
            .background(labelBackground(status).copy(alpha = 0.14f))
            .border(1.dp, labelBackground(status).copy(alpha = 0.35f), pill),
    ) {
        Text(
            text = platformName,
            style = MaterialTheme.typography.labelSmall,
            color = labelBackground(status),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun RowSpacer(width: Int = 12) = Spacer(Modifier.width(width.dp))

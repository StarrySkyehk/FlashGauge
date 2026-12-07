package com.starryskyehk.flashgauge.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starryskyehk.flashgauge.model.InferredNANDType
import com.starryskyehk.flashgauge.model.StabilityRating
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FGColors {
    val Canvas = Color(0xFF090E17)
    val Card = Color(0xFF131B2B)
    val CardElevated = Color(0xFF1A2438)
    val Border = Color(0xFF25334E)

    val ReadCyan = Color(0xFF00D4FF)
    val WriteEmerald = Color(0xFF00E5A0)
    val Amber = Color(0xFFFFB020)
    val Crimson = Color(0xFFFF4D6D)
    val Violet = Color(0xFF946BFF)

    val TextPrimary = Color(0xFFF4F7FC)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)

    fun stabilityColor(rating: StabilityRating): Color = when (rating) {
        StabilityRating.EXCELLENT -> WriteEmerald
        StabilityRating.GOOD -> ReadCyan
        StabilityRating.MODERATE -> Amber
        StabilityRating.UNSTABLE -> Crimson
    }

    fun thermalColor(level: Int): Color = when (level) {
        0 -> WriteEmerald
        1 -> ReadCyan
        2 -> Amber
        else -> Crimson
    }

    fun nandColor(type: InferredNANDType): Color = when (type) {
        InferredNANDType.HIGH_END_TLC -> WriteEmerald
        InferredNANDType.MAINSTREAM_TLC -> ReadCyan
        InferredNANDType.QLC -> Amber
        InferredNANDType.ENTRY_FLASH -> Crimson
        InferredNANDType.INTERFACE_LIMITED -> Violet
        InferredNANDType.INCONCLUSIVE -> TextSecondary
    }
}

private val DarkScheme = darkColorScheme(
    primary = FGColors.ReadCyan,
    secondary = FGColors.WriteEmerald,
    tertiary = FGColors.Violet,
    background = FGColors.Canvas,
    surface = FGColors.Card,
    surfaceVariant = FGColors.CardElevated,
    onPrimary = FGColors.Canvas,
    onSecondary = FGColors.Canvas,
    onBackground = FGColors.TextPrimary,
    onSurface = FGColors.TextPrimary,
    onSurfaceVariant = FGColors.TextSecondary,
    error = FGColors.Crimson
)

@Composable
fun FlashGaugeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        content = content
    )
}

@Composable
fun FGCard(
    modifier: Modifier = Modifier,
    elevated: Boolean = false,
    borderColor: Color = FGColors.Border,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (elevated) FGColors.CardElevated else FGColors.Card,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(14.dp), content = content)
    }
}

@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .border(0.8.dp, color.copy(alpha = 0.4f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

object FGFormat {
    fun mbps(value: Double): String = when {
        value >= 1000.0 -> String.format(Locale.US, "%.0f MB/s", value)
        value >= 100.0 -> String.format(Locale.US, "%.1f MB/s", value)
        else -> String.format(Locale.US, "%.2f MB/s", value)
    }

    fun mbpsNumber(value: Double): String = when {
        value >= 1000.0 -> String.format(Locale.US, "%.0f", value)
        value >= 100.0 -> String.format(Locale.US, "%.1f", value)
        else -> String.format(Locale.US, "%.2f", value)
    }

    fun iopsShort(value: Double): String =
        if (value >= 1000.0) String.format(Locale.US, "%.1fK", value / 1000.0)
        else String.format(Locale.US, "%.0f", value)

    fun iopsFull(value: Double): String {
        val nf = NumberFormat.getIntegerInstance(Locale.US)
        return "${nf.format(value.toLong())} IOPS"
    }

    fun bytes(bytes: Long): String {
        val gb = bytes / 1_000_000_000.0
        if (gb >= 1000.0) return String.format(Locale.US, "%.2f TB", gb / 1000.0)
        if (gb >= 1.0) return String.format(Locale.US, "%.1f GB", gb)
        val mb = bytes / 1_000_000.0
        return String.format(Locale.US, "%.0f MB", mb)
    }

    fun latencyUs(us: Double): String =
        if (us >= 1000.0) String.format(Locale.US, "%.2f ms", us / 1000.0)
        else String.format(Locale.US, "%.0f µs", us)

    fun duration(sec: Double): String {
        if (sec >= 60.0) {
            val mins = (sec / 60).toInt()
            val rem = (sec % 60).toInt()
            return "${mins}m ${rem}s"
        }
        return String.format(Locale.US, "%.1f s", sec)
    }

    fun dateShort(epochMs: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))

    fun dateFull(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
}

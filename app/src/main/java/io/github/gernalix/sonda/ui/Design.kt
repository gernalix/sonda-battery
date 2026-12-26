package io.github.gernalix.sonda.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.gernalix.sonda.core.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

data class Palette(
    val bg: Color = Color(0xFFF3F6F4),
    val surface: Color = Color.White,
    val ink: Color = Color(0xFF132D2C),
    val muted: Color = Color(0xFF506865),
    val line: Color = Color(0xFFE0E8E4),
    val soft: Color = Color(0xFFEDF3EF),
    val brand: Color = Color(0xFF006957),
    val onBrand: Color = Color.White,
    val tint: Color = Color(0xFFD8F6E8),
    val orange: Color = Color(0xFF95500F),
    val amber: Color = Color(0xFFFFEFDA),
    val error: Color = Color(0xFFAF3436),
    val blue: Color = Color(0xFF315D9C),
    val ice: Color = Color(0xFFE4EEFF),
)
private val night = Palette(
    Color(0xFF0D1818), Color(0xFF172524), Color(0xFFE9F4F1), Color(0xFFABC2BD),
    Color(0xFF2C403C), Color(0xFF213431), Color(0xFF92ECC9), Color(0xFF003B30),
    Color(0xFF184638), Color(0xFFFFC782), Color(0xFF452F19), Color(0xFFFFB6B6),
    Color(0xFFA8CBFF), Color(0xFF1F3852),
)
val forest = Color(0xFF103739)
val mint = Color(0xFFA1F3C7)
val pale = Color(0xFFCCE2DE)
private val LocalPalette = staticCompositionLocalOf { Palette() }
val c: Palette @Composable get() = LocalPalette.current

@Composable
fun SondaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val p = if (dark) night else Palette()
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.brand, onPrimary = p.onBrand, background = p.bg, onBackground = p.ink,
        surface = p.surface, onSurface = p.ink, error = p.error,
        surfaceContainer = p.surface, surfaceContainerHigh = p.surface, surfaceContainerLow = p.soft,
        surfaceVariant = p.soft, onSurfaceVariant = p.muted,
        secondaryContainer = p.tint, onSecondaryContainer = p.brand,
        primaryContainer = p.tint, onPrimaryContainer = p.brand,
        outline = p.muted, outlineVariant = p.line, surfaceTint = Color.Transparent,
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

enum class G(val path: String) {
    Pulse("M2 12H7L10 4L14 20L17 12H22"),
    Bars("M4 20V13 M12 20V4 M20 20V9"),
    Trends("M3 19V5M3 19H21 M6 14L11 9L15 12L21 6"),
    Lab("M8 3H16 M10 3V10L4 18Q3 21 6 21H18Q21 21 20 18L14 10V3 M7 14H17"),
    Layers("M2 7L12 2L22 7L12 12Z M2 12L12 17L22 12 M2 17L12 22L22 17"),
    Settings("M3 6H7M11 6H21M3 12H13M17 12H21M3 18H6M10 18H21 M7 6A2 2 0 1 0 11 6A2 2 0 1 0 7 6M13 12A2 2 0 1 0 17 12A2 2 0 1 0 13 12M6 18A2 2 0 1 0 10 18A2 2 0 1 0 6 18"),
    Clock("M2 12A10 10 0 1 0 22 12A10 10 0 1 0 2 12 M12 6V12L16 14"),
    Sun("M7 12A5 5 0 1 0 17 12A5 5 0 1 0 7 12 M12 2V4M12 20V22M2 12H4M20 12H22M5 5L6 6M18 18L19 19M5 19L6 18M18 6L19 5"),
    Moon("M20 15A9 9 0 0 1 9 4A9 9 0 1 0 20 15Z"),
    Temp("M9 14V5A3 3 0 0 1 15 5V14A5 5 0 1 1 9 14Z M12 9V17"),
    Zap("M14 2L4 14H11L10 22L20 10H13Z"),
    Battery("M4 6H17Q19 6 19 8V16Q19 18 17 18H4Q2 18 2 16V8Q2 6 4 6Z M22 10V14 M6 10V14 M10 10V14"),
    Bolt("M5 5L12 19L19 5"),
    Arrow("M9 5L16 12L9 19"),
    Back("M20 12H4 M11 5L4 12L11 19"),
    Down("M6 9L12 15L18 9"),
    Import("M12 3V15M7 10L12 15L17 10 M4 16V20Q4 21 5 21H19Q20 21 20 20V16"),
    Export("M12 16V3M7 8L12 3L17 8 M4 16V20Q4 21 5 21H19Q20 21 20 20V16"),
    Alert("M12 8V12 M12 16V16.2 M2 12A10 10 0 1 0 22 12A10 10 0 1 0 2 12"),
    Info("M12 11V16M12 7V7.2M2 12A10 10 0 1 0 22 12A10 10 0 1 0 2 12"),
    Plus("M5 12H19M12 5V19"),
    Close("M6 6L18 18M6 18L18 6"),
    Check("M4 12L10 18L20 6"),
    Wifi("M2 8Q12 -1 22 8M5 12Q12 6 19 12M8 16Q12 13 16 16M12 20V20.1"),
    Cpu("M5 5H19V19H5Z M9 9H15V15H9Z M9 2V5M15 2V5M9 19V22M15 19V22M2 9H5M2 15H5M19 9H22M19 15H22"),
    Shield("M12 2L20 6V12Q20 18 12 22Q4 18 4 12V6Z M8.5 12L11 14.5L16 9"),
    Phone("M7 2H17Q19 2 19 4V20Q19 22 17 22H7Q5 22 5 20V4Q5 2 7 2Z M11 18H13"),
    Delete("M3 6H21 M6 6L7 21H17L18 6 M10 10V17M14 10V17M9 6V3H15V6"),
    Calendar("M4 5H20V21H4Z M8 3V7M16 3V7M4 10H20M8 14H11M14 14H16M8 17H10"),
    Play("M6 4L20 12L6 20Z"),
    Stop("M5 5H19V19H5Z"),
    Copy("M9 9H20V21H9Z M5 15H4V3H15V5"),
    Search("M3 10A7 7 0 1 0 17 10A7 7 0 1 0 3 10M15 15L21 21"),
    Dot("M12 11V13"),
}

@Composable
fun Glyph(icon: G, size: Int = 22, color: Color = c.ink, label: String? = null, weight: Float = 1.85f) {
    val path = remember(icon) { PathParser().parsePathString(icon.path).toPath() }
    Canvas(Modifier.size(size.dp).then(if (label == null) Modifier else Modifier.semantics { contentDescription = label })) {
        scale(this.size.minDimension / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, color, style = Stroke(weight, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun Txt(
    text: String, size: Int = 15, weight: FontWeight = FontWeight.Normal, color: Color = c.ink,
    modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE, tracking: Double = 0.0,
) {
    Text(
        text, modifier, color, style = TextStyle(
            fontWeight = weight, fontSize = size.sp, lineHeight = (size * if (size >= 22) 1.18 else 1.36).sp,
            letterSpacing = tracking.sp, fontFeatureSettings = "tnum",
        ), maxLines = lines, overflow = TextOverflow.Ellipsis
    )
}

@Composable
fun Heading(title: String, sub: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Txt(title, 28, FontWeight.Bold, modifier = Modifier.semantics { heading() }, tracking = -0.8)
        if (sub != null) Txt(sub, 14, color = c.muted)
    }
}

@Composable
fun Subheading(label: String, action: String? = null, click: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(label, 18, FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() }, tracking = -0.35)
        if (action != null) LinkButton(action, click)
    }
}

@Composable
fun Panel(
    modifier: Modifier = Modifier, background: Color = c.surface, padding: Int = 18, gap: Int = 13,
    action: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(background)
            .then(if (background == c.surface) Modifier.border(1.dp, c.line, shape) else Modifier)
            .then(if (action != null) Modifier.clickable(role = Role.Button, onClick = action) else Modifier)
            .padding(padding.dp), verticalArrangement = Arrangement.spacedBy(gap.dp), content = content,
    )
}

@Composable
fun Tag(text: String, bg: Color = c.tint, fg: Color = c.brand, dot: Boolean = false) {
    Row(Modifier.clip(CircleShape).background(bg).padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (dot) Box(Modifier.size(7.dp).background(fg, CircleShape))
        Txt(text, 12, FontWeight.SemiBold, fg)
    }
}

@Composable
fun Badge(icon: G, bg: Color = c.tint, fg: Color = c.brand, size: Int = 40) {
    Box(Modifier.size(size.dp).background(bg, RoundedCornerShape((size * .34f).dp)), contentAlignment = Alignment.Center) {
        Glyph(icon, (size * .54).toInt(), fg)
    }
}

@Composable
fun Primary(
    label: String, icon: G? = null, modifier: Modifier = Modifier, enabled: Boolean = true,
    subtle: Boolean = false, danger: Boolean = false, onClick: () -> Unit,
) {
    val fg = if (danger) Color.White else if (subtle) c.brand else c.onBrand
    Button(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 50.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (danger) c.error else if (subtle) c.tint else c.brand, contentColor = fg
        ),
    ) {
        if (icon != null) {
            Glyph(icon, 19, LocalContentColor.current)
            Spacer(Modifier.width(8.dp))
        }
        Txt(label, 15, FontWeight.SemiBold, LocalContentColor.current)
    }
}

@Composable
fun LinkButton(label: String, onClick: () -> Unit, color: Color = c.brand) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 7.dp, vertical = 3.dp)) {
        Txt(label, 14, FontWeight.SemiBold, color)
    }
}

@Composable
fun Choose(items: List<String>, index: Int, onChoice: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(c.soft).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { i, label ->
            val selected = i == index
            Box(Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(12.dp))
                .background(if (selected) c.surface else Color.Transparent)
                .clickable(role = Role.RadioButton) { onChoice(i) }
                .semantics { this.selected = selected }
                .padding(vertical = 8.dp, horizontal = 4.dp), contentAlignment = Alignment.Center) {
                Txt(label, 13, if (selected) FontWeight.Bold else FontWeight.Medium, if (selected) c.brand else c.muted)
            }
        }
    }
}

@Composable
fun Options(items: List<String>, index: Int, onChoice: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { i, label ->
            val selected = i == index
            Box(Modifier.heightIn(min = 46.dp).clip(CircleShape)
                .clickable(role = Role.RadioButton) { onChoice(i) }.semantics { this.selected = selected },
                contentAlignment = Alignment.Center) {
                Box(Modifier.clip(CircleShape).background(if (selected) c.brand else c.soft)
                    .padding(horizontal = 15.dp, vertical = 10.dp)) {
                    Txt(label, 14, FontWeight.SemiBold, if (selected) c.onBrand else c.muted)
                }
            }
        }
    }
}

@Composable
fun Line() = HorizontalDivider(color = c.line)

@Composable
fun PairLine(label: String, value: String, highlight: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Txt(label, 14, color = c.muted, modifier = Modifier.weight(1f))
        Txt(value, 14, FontWeight.SemiBold, if (highlight) c.brand else c.ink,
            modifier = Modifier.widthIn(max = 185.dp))
    }
}

@Composable
fun ActionLine(
    icon: G, title: String, sub: String? = null, onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Badge(icon, c.soft, c.brand)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Txt(title, 15, FontWeight.SemiBold)
            if (sub != null) Txt(sub, 13, color = c.muted)
        }
        if (trailing != null) trailing() else if (onClick != null) Glyph(G.Arrow, 17, c.muted)
    }
}

@Composable
fun Note(title: String, body: String, warning: Boolean = false, icon: G = G.Info) {
    val fg = if (warning) c.orange else c.brand
    Panel(background = if (warning) c.amber else c.tint, padding = 16, gap = 6) {
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(if (warning) G.Alert else icon, 19, fg)
            Txt(title, 15, FontWeight.Bold, fg)
        }
        Txt(body, 14, color = c.ink)
    }
}

fun fmt(value: Double?, digits: Int = 1, unit: String = "") = if (value == null || !value.isFinite()) "—"
    else String.format(Locale.ITALY, "%.${digits}f", value) + unit
fun percent(value: Double?) = fmt(value, 0, "%")
fun duration(ms: Long?): String {
    if (ms == null) return "—"
    return when {
        ms == 0L -> "0 s"
        ms < 1000 -> "$ms ms"
        ms < MINUTE -> fmt(ms / 1000.0, 1, " s")
        ms < HOUR -> "${ms / MINUTE} min ${ms % MINUTE / 1000} s"
        else -> "${ms / HOUR} h ${ms % HOUR / MINUTE} min"
    }
}

fun bytes(n: Long?) = when {
    n == null -> "—"
    n < 1000 -> "$n B"
    n < 1_000_000 -> fmt(n / 1000.0, 1, " kB")
    n < 1_000_000_000 -> fmt(n / 1e6, 1, " MB")
    else -> fmt(n / 1e9, 2, " GB")
}
fun time(epoch: Long, pattern: String = "HH:mm"): String = Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern(pattern, Locale.ITALY))
fun span(range: TimeRange): String {
    val day = time(range.start, "d MMM yyyy")
    return if (day == time(range.end, "d MMM yyyy")) "$day · ${time(range.start)} – ${time(range.end)}"
        else "${time(range.start, "d MMM HH:mm")} – ${time(range.end, "d MMM HH:mm")}"
}

fun Link.label() = when (this) {
    Link.CELL -> "Rete mobile"
    Link.WIFI -> "Wi-Fi"
    Link.ETHERNET -> "Ethernet"
    Link.VPN -> "VPN"
    Link.OFFLINE -> "Offline"
    Link.OTHER -> "Altra rete"
    Link.UNKNOWN -> "—"
}
fun Origin.label() = when (this) {
    Origin.ADB -> "File importato"
    Origin.DEMO -> "Esempio"
    Origin.SHIZUKU -> "Shizuku"
}
fun Boolean?.yes() = when (this) {
    true -> "Sì"
    false -> "No"
    null -> "—"
}
fun Sample.status() = when (plugged) {
    true -> if (level == 100) "Carica completa" else "Collegata"
    false -> "In scarica"
    null -> "Stato ignoto"
}
fun signed(v: Double?, digits: Int = 1, unit: String = "") =
    if (v == null) "—" else (if (v > 0) "+" else if (v < 0) "−" else "") + fmt(abs(v), digits, unit)

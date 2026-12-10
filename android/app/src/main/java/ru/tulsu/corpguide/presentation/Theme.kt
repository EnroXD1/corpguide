package ru.tulsu.corpguide.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.tulsu.corpguide.domain.Kind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val Paper = Color(0xFFF7F8F3)
internal val Ink = Color(0xFF16352F)
internal val Subtle = Color(0xFF53655E)
internal val Green = Color(0xFF11594E)
internal val Deep = Color(0xFF123C37)
internal val Mint = Color(0xFFE0F0E4)
internal val Line = Color(0xFFDEE6DD)
internal val Gold = Color(0xFFF7ECD4)
internal val White = Color(0xFFFFFFFF)
internal val CardShape = RoundedCornerShape(22.dp)
internal val serif = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal,
    fontSize = 39.sp, lineHeight = 43.sp, letterSpacing = (-1.2).sp)

@Composable
fun GuideTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Green, onPrimary = White, background = Paper,
        onBackground = Ink, surface = White, onSurface = Ink, surfaceVariant = Mint,
        onSurfaceVariant = Subtle, outline = Line, primaryContainer = Mint, onPrimaryContainer = Deep),
        content = content)
}

internal fun kindIcon(kind: Kind): ImageVector = when (kind) {
    Kind.EMPLOYEE -> Icons.Default.Person
    Kind.DEPARTMENT -> Icons.Default.AccountBox
    Kind.MATERIAL -> Icons.Default.List
    Kind.LOCATION -> Icons.Default.Place
}

internal fun kindColor(kind: Kind): Color = when (kind) {
    Kind.EMPLOYEE -> Mint
    Kind.DEPARTMENT -> Color(0xFFE8ECE0)
    Kind.MATERIAL -> Gold
    Kind.LOCATION -> Color(0xFFE5EEF1)
}

@Composable
internal fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier, style = MaterialTheme.typography.titleLarge,
        color = Ink, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun DotLabel(text: String, warning: Boolean = false, dark: Boolean = false) {
    Surface(shape = CircleShape, color = if (dark) Color(0xFF25534C) else if (warning) Gold else Mint,
        contentColor = if (dark) Color(0xFFE4F5E9) else Deep) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(if (warning) Color(0xFFA16824) else Color(0xFF45946E), CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
internal fun IconTile(icon: ImageVector, tint: Color = Green, fill: Color = Mint, size: Int = 42) {
    Box(Modifier.size(size.dp).background(fill, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
    }
}

@Composable
internal fun ActionRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit, fill: Color = Mint) {
    Surface(shape = RoundedCornerShape(16.dp), color = White) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, fill = fill)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = Subtle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Subtle)
        }
    }
}

@Composable
internal fun Notice(title: String, text: String = "", action: String? = null, onAction: () -> Unit = {}) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp), color = Mint) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodySmall, color = Subtle)
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
internal fun EmptyState(title: String, text: String, icon: ImageVector = Icons.Default.Info) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        IconTile(icon, size = 51)
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(text, style = MaterialTheme.typography.bodySmall, color = Subtle,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
internal fun GuideMark() {
    IconTile(Icons.Default.List, tint = Deep, fill = Mint, size = 38)
}

@Composable
internal fun HeroRings(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val center = Offset(size.width * .94f, size.height * .58f)
        listOf(.27f, .40f, .53f, .66f, .79f).forEach {
            drawCircle(Color(0xFF8AC8AA).copy(alpha = .23f), size.height * it, center, style = Stroke(1.dp.toPx()))
        }
        drawCircle(Color(0xFFBCE0C4), 3.dp.toPx(), Offset(size.width * .76f, size.height * .36f))
        drawCircle(Color(0xFF75B596), 2.dp.toPx(), Offset(size.width * .66f, size.height * .66f))
    }
}

internal fun displayDate(seconds: Long): String = if (seconds == 0L) "Ещё не выполнялась" else
    DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.forLanguageTag("ru"))
        .withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(seconds))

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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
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

internal val HeroBackground = Color(0xFF123C37)
internal val HeroForeground = Color.White
internal val HeroMuted = Color(0xFFCEE7D8)
internal val CardShape = RoundedCornerShape(22.dp)
internal val serif = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Normal,
    fontSize = 39.sp, lineHeight = 43.sp, letterSpacing = (-1.2).sp)

private val LightGuideColors = lightColorScheme(
    primary = Color(0xFF11594E), onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F0E4), onPrimaryContainer = Color(0xFF123C37),
    secondaryContainer = Color(0xFFDCEDE3), onSecondaryContainer = Color(0xFF203D32),
    background = Color(0xFFF7F8F3), onBackground = Color(0xFF16352F),
    surface = Color.White, onSurface = Color(0xFF16352F),
    surfaceVariant = Color(0xFFE0F0E4), onSurfaceVariant = Color(0xFF53655E),
    surfaceContainer = Color(0xFFF0F5EF), surfaceContainerHigh = Color(0xFFEBF1EA),
    outline = Color(0xFF697E73), outlineVariant = Color(0xFFDEE6DD),
    inverseSurface = Color(0xFF21382F), inverseOnSurface = Color(0xFFEBF5EF),
    inversePrimary = Color(0xFFA4D9C5),
)

private val DarkGuideColors = darkColorScheme(
    primary = Color(0xFFA4D9C5), onPrimary = Color(0xFF0D3830),
    primaryContainer = Color(0xFF26483D), onPrimaryContainer = Color(0xFFDBF4E5),
    secondary = Color(0xFFABCBBE), onSecondary = Color(0xFF19372D),
    secondaryContainer = Color(0xFF29483C), onSecondaryContainer = Color(0xFFDDF2E6),
    background = Color(0xFF101B18), onBackground = Color(0xFFEBF5EF),
    surface = Color(0xFF192823), onSurface = Color(0xFFEBF5EF),
    surfaceVariant = Color(0xFF2C4138), onSurfaceVariant = Color(0xFFBACBC2),
    surfaceContainerLowest = Color(0xFF0D1714), surfaceContainerLow = Color(0xFF17251F),
    surfaceContainer = Color(0xFF20302A), surfaceContainerHigh = Color(0xFF253730),
    surfaceContainerHighest = Color(0xFF2C4138),
    outline = Color(0xFF82998D), outlineVariant = Color(0xFF3C5449),
    inverseSurface = Color(0xFFDCEBE2), inverseOnSurface = Color(0xFF16352F),
    inversePrimary = Color(0xFF11594E),
)

private data class GuideAccents(
    val department: Color, val location: Color, val warning: Color,
    val warningIndicator: Color, val normalIndicator: Color,
)

private val LightGuideAccents = GuideAccents(Color(0xFFE8ECE0), Color(0xFFE5EEF1), Color(0xFFF7ECD4),
    Color(0xFFA16824), Color(0xFF45946E))
private val DarkGuideAccents = GuideAccents(Color(0xFF303B2E), Color(0xFF263B44), Color(0xFF443720),
    Color(0xFFE2B36C), Color(0xFF8BCFAB))
private val LocalGuideAccents = staticCompositionLocalOf { LightGuideAccents }

@Composable
fun GuideTheme(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalGuideAccents provides if (dark) DarkGuideAccents else LightGuideAccents) {
        MaterialTheme(colorScheme = if (dark) DarkGuideColors else LightGuideColors, content = content)
    }
}

internal fun kindIcon(kind: Kind): ImageVector = when (kind) {
    Kind.EMPLOYEE -> Icons.Default.Person
    Kind.DEPARTMENT -> Icons.Default.AccountBox
    Kind.MATERIAL -> Icons.Default.List
    Kind.LOCATION -> Icons.Default.Place
}

@Composable
internal fun kindColor(kind: Kind): Color = when (kind) {
    Kind.EMPLOYEE -> MaterialTheme.colorScheme.primaryContainer
    Kind.DEPARTMENT -> LocalGuideAccents.current.department
    Kind.MATERIAL -> warningSurface()
    Kind.LOCATION -> LocalGuideAccents.current.location
}

@Composable
internal fun warningSurface(): Color = LocalGuideAccents.current.warning

@Composable
internal fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier, style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun DotLabel(text: String, warning: Boolean = false, onHero: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val accents = LocalGuideAccents.current
    Surface(shape = CircleShape,
        color = if (onHero) Color(0xFF25534C) else if (warning) accents.warning else colors.primaryContainer,
        contentColor = if (onHero) Color(0xFFE4F5E9) else colors.onPrimaryContainer) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            val indicatorColor = if (warning) accents.warningIndicator else accents.normalIndicator
            Box(Modifier.size(7.dp).background(indicatorColor, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
internal fun IconTile(icon: ImageVector, tint: Color = MaterialTheme.colorScheme.primary,
                      fill: Color = MaterialTheme.colorScheme.primaryContainer, size: Int = 42) {
    Box(Modifier.size(size.dp).background(fill, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
    }
}

@Composable
internal fun ActionRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit,
                       fill: Color = MaterialTheme.colorScheme.primaryContainer) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(16.dp), color = colors.surface) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, fill = fill)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun Notice(title: String, text: String = "", action: String? = null, onAction: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp), color = colors.primaryContainer) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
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
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
internal fun GuideMark() {
    IconTile(Icons.Default.List, tint = MaterialTheme.colorScheme.onPrimaryContainer, size = 38)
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

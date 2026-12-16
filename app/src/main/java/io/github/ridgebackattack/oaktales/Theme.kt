package io.github.ridgebackattack.oaktales

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import android.app.Activity
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/** OakTrails-Farben (aus dem Banner). */
object Oak {
    val forest = Color(0xFF1F3A2E)
    val forestDeep = Color(0xFF26473A)
    val canopy = Color(0xFF2F5D43)
    val leaf = Color(0xFF3F6B4E)
    val sage = Color(0xFF46624F)
    val mintLight = Color(0xFFCFE3D3)
    val mint = Color(0xFFE6EEE7)
    val ground = Color(0xFFF4F7F2)
    val line = Color(0xFFDCE6DD)
    val outline = Color(0xFFA9C4AE)
    val gold = Color(0xFFF2C46B)
    val trunk = Color(0xFFA86A35)
    val wood = Color(0xFFC08A55)
    val onDark = Color(0xFFF1F5EF)
    val net = Color(0xFFD8E9DB)
}

val Fraunces = FontFamily(
    Font(R.font.fraunces_medium, FontWeight.Medium),
    Font(R.font.fraunces_bold, FontWeight.Bold),
)
val Manrope = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold),
)

private val light = lightColorScheme(
    primary = Oak.canopy, onPrimary = Oak.onDark,
    primaryContainer = Oak.mintLight, onPrimaryContainer = Oak.forest,
    secondary = Oak.sage, onSecondary = Oak.onDark,
    secondaryContainer = Oak.mintLight, onSecondaryContainer = Oak.forest,
    tertiary = Oak.trunk, onTertiary = Color.White,
    tertiaryContainer = Oak.gold, onTertiaryContainer = Oak.forest,
    background = Oak.ground, onBackground = Oak.forest,
    surface = Oak.ground, onSurface = Oak.forest,
    surfaceVariant = Oak.mint, onSurfaceVariant = Oak.sage,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEEF3EE),
    surfaceContainer = Oak.mint, surfaceContainerHigh = Color(0xFFDDE7DE), surfaceContainerHighest = Color(0xFFD5E1D7),
    outline = Oak.outline, outlineVariant = Oak.line,
    inverseSurface = Oak.forest, inverseOnSurface = Oak.onDark,
)

/** Nachtansicht: tiefes Blau (wie der Abendhimmel im Player), Gold bleibt die Akzentfarbe. */
object Night {
    val bg = Color(0xFF121A26)
    val surface = Color(0xFF1A2436)
    val variant = Color(0xFF222F47)
    val selected = Color(0xFF2E4166)
    val line = Color(0xFF2A3A57)
    val text = Color(0xFFEEF2F8)
    val sub = Color(0xFFB8C6DE)
    val label = Color(0xFF8FA3C4)
}

private val dark = darkColorScheme(
    primary = Color(0xFFD5E0F2), onPrimary = Night.bg,
    primaryContainer = Night.selected, onPrimaryContainer = Night.text,
    secondary = Night.label, onSecondary = Night.bg,
    secondaryContainer = Night.line, onSecondaryContainer = Night.text,
    tertiary = Oak.gold, onTertiary = Oak.forest,
    tertiaryContainer = Oak.gold, onTertiaryContainer = Oak.forest,
    background = Night.bg, onBackground = Night.text,
    surface = Night.bg, onSurface = Night.text,
    surfaceVariant = Night.variant, onSurfaceVariant = Night.sub,
    surfaceContainerLowest = Color(0xFF0D131D), surfaceContainerLow = Color(0xFF161F2E),
    surfaceContainer = Night.surface, surfaceContainerHigh = Night.variant, surfaceContainerHighest = Color(0xFF2A3854),
    outline = Night.label, outlineVariant = Night.line,
    inverseSurface = Color(0xFFE6EDF7), inverseOnSurface = Night.bg,
)

/** true, solange die Nachtansicht aktiv ist. */
val LocalNight = staticCompositionLocalOf { false }

/** Zweitfarbe für Text auf den dunklen Player-Flächen. */
@Composable
fun subOnDark(): Color = if (LocalNight.current) Night.sub else Oak.mintLight

/** Grundfarbe für Player und Mini-Player (ohne Cover-Farben). */
@Composable
fun playerBase(): Pair<Color, Color> = if (LocalNight.current) Night.selected to Night.bg else Oak.forest to Oak.forest

private fun typo(): Typography {
    val t = Typography()
    fun TextStyle.f(family: FontFamily, w: FontWeight) = copy(fontFamily = family, fontWeight = w)
    return Typography(
        displayLarge = t.displayLarge.f(Fraunces, FontWeight.Bold),
        displayMedium = t.displayMedium.f(Fraunces, FontWeight.Bold),
        displaySmall = t.displaySmall.f(Fraunces, FontWeight.Bold),
        headlineLarge = t.headlineLarge.f(Fraunces, FontWeight.Bold),
        headlineMedium = t.headlineMedium.f(Fraunces, FontWeight.Bold),
        headlineSmall = t.headlineSmall.f(Fraunces, FontWeight.Bold),
        titleLarge = t.titleLarge.f(Fraunces, FontWeight.Bold),
        titleMedium = t.titleMedium.f(Manrope, FontWeight.Bold),
        titleSmall = t.titleSmall.f(Manrope, FontWeight.Bold),
        bodyLarge = t.bodyLarge.f(Manrope, FontWeight.Normal),
        bodyMedium = t.bodyMedium.f(Manrope, FontWeight.Normal),
        bodySmall = t.bodySmall.f(Manrope, FontWeight.Normal),
        labelLarge = t.labelLarge.f(Manrope, FontWeight.Bold),
        labelMedium = t.labelMedium.f(Manrope, FontWeight.SemiBold),
        labelSmall = t.labelSmall.f(Manrope, FontWeight.SemiBold),
    )
}

@Composable
fun OakTheme(content: @Composable () -> Unit) {
    val mode by Settings.themeFlow.collectAsState()
    val night = when (mode) {
        Settings.THEME_DAY -> false
        Settings.THEME_NIGHT -> true
        else -> isSystemInDarkTheme()
    }
    val scheme = if (night) dark else light
    // Statusleiste und Navigationsleiste: Symbole passend hell oder dunkel
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        (view.context as? Activity)?.window?.let { w ->
            WindowCompat.getInsetsController(w, view).apply {
                isAppearanceLightStatusBars = !night
                isAppearanceLightNavigationBars = !night
            }
        }
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = typo(),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(18.dp),
            large = RoundedCornerShape(24.dp),
            extraLarge = RoundedCornerShape(28.dp),
        ),
    ) {
        // Standard-Textfarbe passend zum Hintergrund – sonst bleibt Text außerhalb einer Surface schwarz (Dunkelmodus)
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, LocalNight provides night, content = content)
    }
}

/** Abschnittsüberschrift in Großbuchstaben (wie „WEITERHÖREN“ in der Vorschau). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), modifier = modifier,
        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.6.sp, fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Das OakTales-Logo (wie das App-Icon: Eiche hinter offenem Buch mit Note). */
@Composable
fun AppLogo(size: Dp, modifier: Modifier = Modifier, alpha: Float = 1f) {
    androidx.compose.foundation.Image(
        painter = androidx.compose.ui.res.painterResource(R.drawable.logo_app),
        contentDescription = null, alpha = alpha, modifier = modifier.size(size),
    )
}

/** Die Eiche aus dem OakTrails-Logo (Krone als Wolke, optional mit Netz). */
@Composable
fun OakLogo(size: Dp, modifier: Modifier = Modifier, canopy: Color = Oak.canopy, trunk: Color = Oak.trunk, net: Color? = null) {
    Canvas(modifier.size(size)) {
        // Vorlage: viewBox 290 170 300 320
        val s = minOf(this.size.width / 300f, this.size.height / 320f)
        val dx = (this.size.width - 300f * s) / 2f
        val dy = (this.size.height - 320f * s) / 2f
        translate(dx, dy) {
            scale(s, s, pivot = Offset.Zero) {
                translate(-290f, -170f) {
                    val trunkPath = Path().apply {
                        moveTo(404f, 490f)
                        cubicTo(410f, 430f, 408f, 382f, 398f, 340f)
                        lineTo(442f, 340f)
                        cubicTo(432f, 382f, 430f, 430f, 438f, 490f)
                        close()
                    }
                    drawPath(trunkPath, trunk)
                    listOf(
                        Triple(330f, 300f, 62f), Triple(400f, 250f, 78f), Triple(482f, 268f, 70f),
                        Triple(542f, 314f, 52f), Triple(452f, 330f, 60f), Triple(370f, 334f, 55f),
                    ).forEach { (x, y, r) -> drawCircle(canopy, r, Offset(x, y)) }
                    drawRoundRect(canopy, Offset(296f, 300f), Size(286f, 66f), CornerRadius(33f, 33f))
                    if (net != null) {
                        val p = Path().apply {
                            moveTo(352f, 304f); lineTo(410f, 246f); lineTo(478f, 282f); lineTo(530f, 322f)
                            lineTo(452f, 334f); close()
                            moveTo(410f, 246f); lineTo(452f, 334f)
                        }
                        drawPath(p, net, style = Stroke(width = 4f))
                    }
                }
            }
        }
    }
}

internal val tileColors = listOf(
    Triple(Oak.canopy, Oak.gold, Oak.mintLight),
    Triple(Oak.wood, Oak.forest, Color(0xFF3B2A18)),
    Triple(Oak.mintLight, Oak.forest, Oak.sage),
    Triple(Oak.sage, Oak.onDark, Oak.mintLight),
    Triple(Oak.gold, Oak.forest, Color(0xFF5A4412)),
    Triple(Oak.forestDeep, Oak.gold, Oak.mintLight),
)

/** Cover eines Buchs; ohne Bild eine Kachel mit Titel und Autor in OakTrails-Farben. */
@Composable
fun BookCover(book: Book, modifier: Modifier = Modifier, large: Boolean = false, offline: Boolean = false) {
    val shape = RoundedCornerShape(if (large) 28.dp else 18.dp)
    Box(modifier.clip(shape)) {
        // Dateiprüfung nur einmal je Cover, nicht bei jedem Neuzeichnen (beim Scrollen spürbar)
        val cover = remember(book.coverFile) { Library.coverOf(book) }
        if (cover != null) {
            AsyncImage(
                model = cover, contentDescription = book.title,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
        } else {
            val (bg, fg, sub) = tileColors[(book.id.hashCode() and 0x7fffffff) % tileColors.size]
            Box(Modifier.fillMaxSize().background(bg)) {
                OakLogo(
                    if (large) 220.dp else 110.dp,
                    Modifier.align(Alignment.BottomEnd).padding(0.dp),
                    canopy = fg.copy(alpha = 0.12f), trunk = fg.copy(alpha = 0.10f),
                )
                Column(Modifier.fillMaxSize().padding(if (large) 24.dp else 12.dp)) {
                    Text(
                        book.title, color = fg, maxLines = if (large) 4 else 4, overflow = TextOverflow.Ellipsis,
                        style = (if (large) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium)
                            .copy(fontFamily = Fraunces, fontWeight = FontWeight.Bold, lineHeight = if (large) 34.sp else 20.sp),
                        modifier = Modifier.weight(1f),
                    )
                    if (book.author.isNotEmpty()) Text(
                        book.author, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = if (large) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        if (offline) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).clip(CircleShape).background(Oak.ground),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.DownloadDone, stringResource(R.string.offline_available), tint = Oak.canopy, modifier = Modifier.size(18.dp))
            }
        }
    }
}

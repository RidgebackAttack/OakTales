package io.github.ridgebackattack.oaktales

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/* ---------- Übergang: das Cover „fliegt“ vom Mini-Player in den Player ---------- */

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalAnimScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Modifier für das Cover eines Buchs, das zwischen Bildschirmen „mitfliegt“ (ohne Übergang: nichts). */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun sharedCover(bookId: String): Modifier {
    val shared = LocalSharedScope.current ?: return Modifier
    val anim = LocalAnimScope.current ?: return Modifier
    return with(shared) { Modifier.sharedElement(rememberSharedContentState("cover-$bookId"), anim) }
}

/* ---------- Farben vom Cover ---------- */

/** Passende dunkle Hintergrundfarben (oben, unten) aus dem Cover-Bild; null ohne Bild. */
@Composable
fun rememberCoverTones(book: Book): Pair<Color, Color>? {
    val file = remember(book.coverFile) { Library.coverOf(book) }
    val tones by produceState<Pair<Color, Color>?>(null, file) {
        value = file?.let { f ->
            withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 8 })
                        ?: return@runCatching null
                    val p = Palette.from(bmp).maximumColorCount(16).generate()
                    bmp.recycle()
                    val rgb = (p.darkMutedSwatch ?: p.darkVibrantSwatch ?: p.mutedSwatch ?: p.dominantSwatch)?.rgb
                        ?: return@runCatching null
                    tones(rgb)
                }.getOrNull()
            }
        }
    }
    return tones
}

/** Aus einer Cover-Farbe zwei dunkle Töne machen, auf denen helle Schrift gut lesbar bleibt. */
private fun tones(rgb: Int): Pair<Color, Color> {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(rgb, hsl)
    // Gedeckt halten: kräftige Cover (Rot, Gelb) sollen nicht grell wirken
    hsl[1] = hsl[1].coerceAtMost(0.30f)
    val top = hsl.copyOf().also { it[2] = it[2].coerceIn(0.14f, 0.22f) }
    val bottom = hsl.copyOf().also { it[2] = top[2] * 0.45f; it[1] = it[1] * 0.8f }
    return Color(ColorUtils.HSLToColor(top)) to Color(ColorUtils.HSLToColor(bottom))
}

/* ---------- Gesamt-Buch-Leiste mit Kapitel-Strichen ---------- */

@Composable
fun BookBar(book: Book, track: Int, posMs: Long, modifier: Modifier = Modifier) {
    val total = book.durationMs
    if (total <= 0) return
    val frac = (book.absolute(track, posMs).toFloat() / total).coerceIn(0f, 1f)
    val ticks = remember(book) {
        val starts = if (book.chapters.size > 1) book.chapters.drop(1).map { book.absolute(it.track, it.startMs) }
        else (1 until book.tracks.size).map { book.absolute(it, 0) }
        starts.map { it.toFloat() / total }.filter { it > 0f && it < 1f }
    }
    Canvas(modifier.fillMaxWidth().height(10.dp)) {
        val h = 4.dp.toPx()
        val y = (size.height - h) / 2
        drawRoundRect(Color.White.copy(alpha = 0.18f), Offset(0f, y), Size(size.width, h), CornerRadius(h / 2))
        drawRoundRect(Oak.gold, Offset(0f, y), Size(size.width * frac, h), CornerRadius(h / 2))
        val w = 2.dp.toPx()
        // Bei sehr vielen Kapiteln keine Striche – sie würden zu einem Balken verschmelzen
        if (size.width / (ticks.size + 1) >= 7.dp.toPx()) ticks.forEach { t ->
            drawRoundRect(
                if (t < frac) Oak.forest else Color.White.copy(alpha = 0.45f),
                Offset(size.width * t - w / 2, 0f), Size(w, size.height), CornerRadius(w / 2),
            )
        }
    }
}

/* ---------- Läuft-Anzeige, Fortschritt und „Gehört“-Siegel auf den Kacheln ---------- */

@Composable
fun EqualizerBadge(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "eq")
    Row(
        modifier.background(Oak.forest, RoundedCornerShape(11.dp)).padding(horizontal = 7.dp, vertical = 5.dp).height(12.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom,
    ) {
        listOf(0, 250, 500, 150).forEach { delay ->
            val s = t.animateFloat(
                0.25f, 1f,
                infiniteRepeatable(tween(450, easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset(delay)),
                label = "bar",
            )
            Box(
                Modifier.width(3.dp).fillMaxHeight()
                    .graphicsLayer { scaleY = s.value; transformOrigin = TransformOrigin(0.5f, 1f) }
                    .background(Oak.gold, RoundedCornerShape(2.dp))
            )
        }
    }
}

/** Dünner goldener Fortschrittsbalken unten auf einem Cover. */
@Composable
fun CoverProgress(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(5.dp).background(Color(0x730F1A14))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(Oak.gold))
    }
}

/** Rundes „Gehört“-Siegel; mit [stamp] wird es aufgestempelt. */
@Composable
fun HeardSeal(size: Dp, modifier: Modifier = Modifier, stamp: Boolean = false) {
    val scale = remember { Animatable(if (stamp) 2.4f else 1f) }
    val fade = remember { Animatable(if (stamp) 0f else 1f) }
    if (stamp) LaunchedEffect(Unit) {
        fade.animateTo(1f, tween(120))
    }
    if (stamp) LaunchedEffect(Unit) {
        scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 320f))
    }
    Box(
        modifier.size(size)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value; alpha = fade.value; rotationZ = -12f }
            .border(size * 0.06f, Oak.gold.copy(alpha = 0.35f), CircleShape)
            .padding(size * 0.06f)
            .background(Oak.gold, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.Check, null, Modifier.size(size * 0.36f), tint = Oak.forest)
            Text(
                stringResource(R.string.badge_heard), color = Oak.forest, maxLines = 1,
                style = TextStyle(fontSize = (size.value * 0.16f).sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp),
            )
        }
    }
}

/* ---------- Buch beendet: Eichenblätter rieseln ---------- */

object Celebrate {
    private val _event = MutableStateFlow(0L)
    val event: StateFlow<Long> = _event
    fun bookFinished() {
        _event.value = System.currentTimeMillis()
    }
}

private class Leaf(val x: Float, val delay: Float, val speed: Float, val sway: Float, val spin: Float, val color: Color, val scale: Float)

private val leafColors = listOf(Oak.gold, Oak.trunk, Color(0xFF7FA36B), Oak.wood)

/** Blätter fallen etwa fünf Sekunden über den Bildschirm, wenn gerade ein Buch zu Ende gegangen ist. */
@Composable
fun LeafFall() {
    val ev by Celebrate.event.collectAsStateLifecycle()
    if (ev == 0L) return
    var running by remember(ev) { mutableStateOf(System.currentTimeMillis() - ev < 10_000) }
    if (!running) return
    val time = remember(ev) { mutableFloatStateOf(0f) }
    LaunchedEffect(ev) {
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            time.floatValue = (now - start) / 1e9f
            if (time.floatValue > 7f) break
        }
        running = false
    }
    val leaves = remember(ev) {
        val r = Random(ev)
        List(22) { Leaf(r.nextFloat(), r.nextFloat() * 2.5f, 0.55f + r.nextFloat() * 0.5f, 20f + r.nextFloat() * 40f, (r.nextFloat() - 0.5f) * 400f, leafColors[it % leafColors.size], 0.7f + r.nextFloat() * 0.6f) }
    }
    val path = remember {
        Path().apply {
            moveTo(0f, -12f)
            cubicTo(7f, -6f, 8f, 4f, 0f, 12f)
            cubicTo(-8f, 4f, -7f, -6f, 0f, -12f)
            close()
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val t = time.floatValue
        val px = 1.dp.toPx()
        leaves.forEach { l ->
            val lt = t - l.delay
            if (lt < 0) return@forEach
            val y = -30 * px + lt * l.speed * size.height / 3.2f
            if (y > size.height + 30 * px) return@forEach
            val x = l.x * size.width + sin(lt * 2.2f + l.x * 6f) * l.sway * px
            translate(x, y) {
                rotate(l.spin * lt + l.x * 90f, pivot = Offset.Zero) {
                    scale(l.scale * px, l.scale * px, pivot = Offset.Zero) { drawPath(path, l.color) }
                }
            }
        }
    }
}

/* ---------- Schlaftimer: Sterne und ein sinkender Mond ---------- */

val NightSky = Color(0xFF08110D)

@Composable
fun SleepSky(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "sky")
    val sink = t.animateFloat(0f, 1f, infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Reverse), label = "moon")
    val twinkle = t.animateFloat(0f, 1f, infiniteRepeatable(tween(3_000, easing = LinearEasing)), label = "stars")
    val stars = remember { val r = Random(7); List(16) { Triple(r.nextFloat(), r.nextFloat() * 0.45f, r.nextFloat()) } }
    Canvas(modifier) {
        stars.forEach { (x, y, phase) ->
            val a: Float = 0.2f + 0.7f * abs(sin((twinkle.value + phase) * PI.toFloat()))
            drawCircle(Color.White.copy(alpha = a), 1.6.dp.toPx(), Offset(x * size.width, y * size.height))
        }
        val r = 32.dp.toPx()
        val c = Offset(size.width - 78.dp.toPx() + sink.value * 10.dp.toPx(), 70.dp.toPx() + sink.value * 70.dp.toPx())
        drawCircle(Brush.radialGradient(listOf(Oak.gold.copy(alpha = 0.4f), Color.Transparent), c, r * 1.9f), r * 1.9f, c)
        drawCircle(Brush.radialGradient(listOf(Color(0xFFFFF3D6), Oak.gold), Offset(c.x - r * 0.3f, c.y - r * 0.3f), r * 1.3f), r, c)
        drawCircle(NightSky, r * 0.94f, Offset(c.x + r * 0.56f, c.y - r * 0.19f))
    }
}

/* ---------- Regal-Ansicht ---------- */

/** Text um 90° gedreht (Buchrücken); die Länge richtet sich nach der verfügbaren Höhe. */
private fun Modifier.vertical() = layout { measurable, c ->
    val p = measurable.measure(c.copy(minWidth = 0, maxWidth = c.maxHeight, minHeight = 0, maxHeight = c.maxWidth))
    layout(p.height, p.width) { p.place(-(p.width - p.height) / 2, -(p.height - p.width) / 2) }
}.graphicsLayer { rotationZ = -90f }

private fun spineWidth(b: Book): Dp = (26 + (b.durationMs / 3_600_000f).coerceIn(0f, 16f) * 1.1f).dp
private fun spineHeight(b: Book): Dp = (150 + (b.id.hashCode() and 0x7fffffff) % 35).dp

/** Bücher als Buchrücken auf Holzbrettern; das laufende steht ein Stück heraus. */
@Composable
fun Shelf(books: List<Book>, currentId: String?, progress: Map<String, BookProgress>, onOpen: (Book) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 4.dp
        val avail = maxWidth - 20.dp
        val rows = remember(books, avail) {
            val out = mutableListOf<MutableList<Book>>()
            var used = 0.dp
            books.forEach { b ->
                val w = spineWidth(b)
                if (out.isEmpty() || used + w > avail) { out += mutableListOf<Book>(); used = 0.dp }
                out.last() += b
                used += w + gap
            }
            out
        }
        Column {
            rows.forEach { row ->
                Row(
                    Modifier.fillMaxWidth().height(204.dp).padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Bottom,
                ) { row.forEach { b -> Spine(b, b.id == currentId, progress[b.id]?.finished == true) { onOpen(b) } } }
                Box(
                    Modifier.fillMaxWidth().height(14.dp).shadow(8.dp, RoundedCornerShape(3.dp))
                        .background(Brush.verticalGradient(listOf(Oak.wood, Color(0xFF8A5427))), RoundedCornerShape(3.dp))
                )
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun Spine(b: Book, current: Boolean, finished: Boolean, onClick: () -> Unit) {
    val (bg, fg, _) = tileColors[(b.id.hashCode() and 0x7fffffff) % tileColors.size]
    val shape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 2.dp, bottomEnd = 2.dp)
    Box(
        Modifier.offset(y = if (current) (-14).dp else 0.dp).width(spineWidth(b)).height(spineHeight(b))
            .then(if (current) Modifier.border(2.dp, Oak.gold, shape) else Modifier)
            .clip(shape).background(bg).clickable(onClick = onClick)
    ) {
        Box(Modifier.align(Alignment.TopCenter).padding(top = 10.dp).fillMaxWidth().height(3.dp).background(fg.copy(alpha = 0.5f)))
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).fillMaxWidth().height(3.dp).background(fg.copy(alpha = 0.5f)))
        Box(Modifier.fillMaxSize().padding(top = 22.dp, bottom = 40.dp), contentAlignment = Alignment.Center) {
            Text(
                b.title, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis, softWrap = false,
                style = TextStyle(fontFamily = Fraunces, fontWeight = FontWeight.Bold, fontSize = 13.sp),
                modifier = Modifier.vertical(),
            )
        }
        if (finished) Box(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp).size(14.dp).background(Oak.gold, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.Check, null, Modifier.size(10.dp), tint = Oak.forest) }
    }
}

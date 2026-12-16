package io.github.ridgebackattack.oaktales

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOutBack
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Dauer der Teile (Sekunden): Buch klappt auf, Eiche wächst heraus, Note erscheint, kurz stehen lassen. */
private const val BOOK_END = 0.45f
private const val OAK_START = 0.4f
private const val OAK_END = 1.0f
private const val NOTE_START = 0.95f
private const val NOTE_END = 1.25f
private const val TOTAL = 1.5f

/** Anteil 0..1 eines Abschnitts zur Zeit [t], mit Kurve. */
private fun part(t: Float, from: Float, to: Float, easing: androidx.compose.animation.core.Easing) =
    easing.transform(((t - from) / (to - from)).coerceIn(0f, 1f))

/**
 * Startbild beim Kaltstart: das Buch klappt auf, die Eiche wächst heraus, die Note erscheint.
 * Läuft immer ganz durch (ca. 1,5 s); ein Tipp überspringt es.
 */
@Composable
fun Intro(onDone: () -> Unit) {
    val time = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        time.animateTo(TOTAL, tween((TOTAL * 1000).toInt(), easing = LinearEasing))
        fade.animateTo(0f, tween(180))
        onDone()
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }.background(Oak.forest)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDone),
        contentAlignment = Alignment.Center,
    ) {
        // Groß: etwa drei Viertel der schmaleren Seite
        val w = (minOf(maxWidth, maxHeight) * 0.75f).coerceAtMost(360.dp)
        val h = w * (64f / 68f)
        Box(Modifier.size(w, h)) {
            Image(
                painterResource(R.drawable.intro_oak), null,
                Modifier.fillMaxSize().graphicsLayer {
                    val p = part(time.value, OAK_START, OAK_END, EaseOutBack)
                    scaleX = p; scaleY = p
                    transformOrigin = TransformOrigin(0.5f, 33f / 64f)
                },
            )
            Image(
                painterResource(R.drawable.intro_book), null,
                Modifier.fillMaxSize().graphicsLayer {
                    val p = part(time.value, 0f, BOOK_END, FastOutSlowInEasing)
                    scaleX = p; scaleY = 0.85f + 0.15f * p; alpha = (p * 3).coerceAtMost(1f)
                    transformOrigin = TransformOrigin(0.5f, 46f / 64f)
                },
            )
            Image(
                painterResource(R.drawable.intro_note), null,
                Modifier.fillMaxSize().graphicsLayer {
                    val p = part(time.value, NOTE_START, NOTE_END, EaseOutBack)
                    scaleX = p; scaleY = p; rotationZ = -25f * (1f - p)
                    transformOrigin = TransformOrigin(37f / 68f, 32f / 64f)
                },
            )
        }
    }
}


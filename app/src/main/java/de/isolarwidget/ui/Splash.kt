package de.isolarwidget.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.isolarwidget.ui.theme.Pv

/** Ease-out (kubisch) auf einen Abschnitt [start, start+len] der Gesamtzeit. */
private fun ease(t: Float, start: Float, len: Float): Float {
    val x = ((t - start) / len).coerceIn(0f, 1f)
    return 1f - (1f - x) * (1f - x) * (1f - x)
}

/**
 * Startanimation: Sonnenring zeichnet sich, Strahlen drehen ein, dann „PV Control“ und
 * „by Onuaslan“. Dauert ca. 2,4 s und ruft danach [onDone] auf.
 */
@Composable
fun SplashScreen(onDone: () -> Unit) {
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        time.animateTo(2.4f, tween(2400, easing = LinearEasing))
        onDone()
    }
    val t = time.value
    Box(Modifier.fillMaxSize().background(Pv.background), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(150.dp)) { drawSunLogo(t) }
            Spacer(Modifier.height(18.dp))
            val n = ease(t, 1.0f, 0.5f)
            Text(
                "PV Control",
                style = TextStyle(color = Pv.Text, fontSize = 34.sp, fontWeight = FontWeight.Bold),
                modifier = Modifier.graphicsLayer { alpha = n; translationY = 12.dp.toPx() * (1 - n) },
            )
            Spacer(Modifier.height(8.dp))
            val b = ease(t, 1.45f, 0.5f)
            Text(
                "by Onuaslan",
                style = TextStyle(brush = Pv.logoGradient, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
                modifier = Modifier.graphicsLayer { alpha = b; translationY = 8.dp.toPx() * (1 - b) },
            )
        }
    }
}

/** Logo A4 (Sonne mit 8 Strahlen) in einem 100×100-Raster, animiert über [t] (Sekunden); t ≥ 2 = fertig. */
fun DrawScope.drawSunLogo(t: Float = 10f) {
    val u = size.minDimension / 100f
    val brush = Brush.linearGradient(listOf(Pv.GradStart, Pv.GradMid, Pv.GradEnd), Offset(12 * u, 12 * u), Offset(88 * u, 88 * u))
    val stroke = 7f * u
    // Ring
    val ring = ease(t, 0f, 0.6f)
    drawArc(
        brush, startAngle = -90f, sweepAngle = 360f * ring, useCenter = false,
        topLeft = Offset(33 * u, 33 * u), size = Size(34 * u, 34 * u),
        style = Stroke(width = stroke, cap = StrokeCap.Round),
    )
    // Strahlen: von 34 bis 40 Einheiten vom Mittelpunkt
    val spin = ease(t, 0.35f, 1.2f)
    rotate(-45f + 45f * spin, pivot = Offset(50 * u, 50 * u)) {
        for (i in 0 until 8) {
            val k = ease(t, 0.35f + i * 0.06f, 0.25f)
            if (k <= 0f) continue
            val a = Math.toRadians(i * 45.0 - 90.0)
            val cos = Math.cos(a).toFloat(); val sin = Math.sin(a).toFloat()
            val mid = 37f; val half = 3f * (0.6f + 0.4f * k)
            drawLine(
                brush,
                Offset((50 + cos * (mid - half)) * u, (50 + sin * (mid - half)) * u),
                Offset((50 + cos * (mid + half)) * u, (50 + sin * (mid + half)) * u),
                strokeWidth = stroke, cap = StrokeCap.Round, alpha = k,
            )
        }
    }
}

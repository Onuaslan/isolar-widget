package de.isolarwidget.ui.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils

/** Zeichnet Grafiken als Bitmap, weil Glance-Widgets keine Canvas-Zeichnung unterstützen. */
object WidgetGraphics {

    const val ORANGE = 0xFFF4A24C.toInt()
    const val TURQUOISE = 0xFF86D8C3.toInt()
    private const val DASH = 0xFF3B4A4E.toInt()
    private const val LABEL = 0xFF8B989B.toInt()
    /** Kartenfarbe hinter Beschriftungen und im Endpunkt (mittlerer Ton des Widget-Hintergrunds). */
    private const val CARD = 0xFF222E32.toInt()
    private const val GRAD_START = 0xFF7FD6C2.toInt()
    private const val GRAD_MID = 0xFFF4C45C.toInt()
    private const val GRAD_END = 0xFFEE7448.toInt()

    /** Standard-Akzent: Verlauf türkis → gelb → orange (WP Control). */
    val GRADIENT = intArrayOf(GRAD_START, GRAD_MID, GRAD_END)

    /**
     * Ring für Autarkie/Eigenverbrauch: grauer Hintergrundring, Anteil im Akzent-Verlauf, Prozent in der Mitte.
     * [pct] null = keine Daten (nur grauer Ring mit „–“).
     */
    fun ring(pct: Double?, sizePx: Int, accent: IntArray, trackColor: Int, textColor: Int): Bitmap {
        val s = sizePx.coerceAtLeast(16)
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val stroke = s * 0.11f
        val r = RectF(stroke, stroke, s - stroke, s - stroke)
        c.drawArc(r, 0f, 360f, false, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; color = trackColor
        })
        if (pct != null && pct > 0) {
            val sweep = (pct.coerceIn(0.0, 100.0) * 3.6).toFloat()
            val colors = if (accent.size == 1) intArrayOf(accent[0], accent[0]) else accent
            val shader = android.graphics.SweepGradient(s / 2f, s / 2f, colors, null).apply {
                setLocalMatrix(android.graphics.Matrix().apply { postRotate(-100f, s / 2f, s / 2f) })
            }
            c.drawArc(r, -90f, sweep, false, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; this.shader = shader
            })
        }
        val text = pct?.let { String.format(java.util.Locale.GERMANY, "%.0f %%", it) } ?: "–"
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor; textSize = s * 0.22f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        val fm = tp.fontMetrics
        c.drawText(text, s / 2f, s / 2f - (fm.ascent + fm.descent) / 2, tp)
        return bmp
    }

    /** Ampel: dunkles Gehäuse mit drei Lichtern, [lit] 0 = rot (oben), 1 = gelb, 2 = grün, -1 = alle aus. */
    fun trafficLight(lit: Int, widthPx: Int, heightPx: Int, housing: Int): Bitmap {
        val w = widthPx.coerceAtLeast(8); val h = heightPx.coerceAtLeast(20)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), w / 2f, w / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = housing })
        val colors = intArrayOf(0xFFF07F4F.toInt(), 0xFFF4C95D.toInt(), 0xFF4FD27A.toInt())
        val off = 0xFF3A4446.toInt()
        val r = w * 0.3f
        for (i in 0..2) {
            val cy = h * (i + 1) / 4f
            val on = i == lit
            if (on) c.drawCircle(w / 2f, cy, r * 1.45f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.setAlphaComponent(colors[i], 70)
            })
            c.drawCircle(w / 2f, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (on) colors[i] else off })
        }
        return bmp
    }

    /** Liegende Ampel (Pille mit drei Punkten) wie in der Vorschau: [lit] 0 = rot (links), 1 = gelb, 2 = grün, -1 = aus. */
    fun trafficLightRow(lit: Int, widthPx: Int, heightPx: Int, housing: Int): Bitmap {
        val w = widthPx.coerceAtLeast(20); val h = heightPx.coerceAtLeast(8)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), h / 2f, h / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = housing })
        val colors = intArrayOf(0xFFF07F4F.toInt(), 0xFFF4C95D.toInt(), 0xFF4FD27A.toInt())
        val off = 0xFF3A4446.toInt()
        val r = h * 0.3f
        for (i in 0..2) {
            val cx = w * (i + 1) / 4f
            val on = i == lit
            c.drawCircle(cx, h / 2f, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (on) colors[i] else off })
        }
        return bmp
    }

    /** Wettersymbol der Tagesprognose: 2 = Sonne, 1 = Sonne mit Wolke, 0 = Wolke. */
    fun weather(level: Int, sizePx: Int, color: Int, cloud: Int = 0xFFD3DADC.toInt()): Bitmap {
        val s = sizePx.coerceAtLeast(12)
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        fun sun(cx: Float, cy: Float, r: Float) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            c.drawCircle(cx, cy, r, p)
            val ray = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color; strokeWidth = r * 0.38f; strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE
            }
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                val cos = Math.cos(a).toFloat(); val sin = Math.sin(a).toFloat()
                c.drawLine(cx + cos * r * 1.55f, cy + sin * r * 1.55f, cx + cos * r * 2.15f, cy + sin * r * 2.15f, ray)
            }
        }
        fun cloudAt(x: Float, y: Float, w: Float) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = cloud }
            c.drawCircle(x + w * 0.32f, y - w * 0.05f, w * 0.22f, p)
            c.drawCircle(x + w * 0.58f, y - w * 0.14f, w * 0.27f, p)
            c.drawRoundRect(RectF(x + w * 0.08f, y - w * 0.1f, x + w * 0.92f, y + w * 0.2f), w * 0.15f, w * 0.15f, p)
        }
        when (level) {
            2 -> sun(s / 2f, s / 2f, s * 0.2f)
            1 -> { sun(s * 0.38f, s * 0.36f, s * 0.15f); cloudAt(s * 0.15f, s * 0.7f, s * 0.8f) }
            else -> cloudAt(s * 0.05f, s * 0.6f, s * 0.9f)
        }
        return bmp
    }

    /** Kreispfeil zum Aktualisieren (ca. 300° Bogen mit Pfeilspitze). */
    fun refresh(sizePx: Int, color: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val stroke = sizePx * 0.11f
        val r = sizePx / 2f - stroke * 1.6f
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND
        }
        // Bogen von 300° gegen 0° (rechts oben offen), im Uhrzeigersinn
        c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -60f, 300f, false, p)
        // Pfeilspitze am Bogenende (240°), zeigt in Laufrichtung (im Uhrzeigersinn)
        val t = Math.toRadians(240.0)
        val ex = cx + r * Math.cos(t).toFloat()
        val ey = cy + r * Math.sin(t).toFloat()
        val dx = -Math.sin(t).toFloat()   // Tangente im Uhrzeigersinn (y nach unten)
        val dy = Math.cos(t).toFloat()
        val nx = Math.cos(t).toFloat()    // Normale (nach außen)
        val ny = Math.sin(t).toFloat()
        val h = stroke * 2.2f
        val head = Path().apply {
            moveTo(ex + dx * h, ey + dy * h)
            lineTo(ex + nx * h * 0.85f, ey + ny * h * 0.85f)
            lineTo(ex - nx * h * 0.85f, ey - ny * h * 0.85f)
            close()
        }
        c.drawPath(head, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL })
        return bmp
    }

    /**
     * Glatte Kurve wie in der Vorlage. [fullDay] = x-Achse über 0–24 Uhr, sonst nur über den Bereich mit Daten.
     * Gibt bei fehlenden Daten nur die gestrichelte Grundlinie zurück.
     */
    fun sparkline(
        values: List<Float?>, widthPx: Int, heightPx: Int, color: Int,
        fill: Boolean, fullDay: Boolean = false, strokePx: Float = 4f,
        /** Anteil der Breite, den die Kurve nutzt (Rest: nur gestrichelte Linie). */
        curveFraction: Float = 1f,
        /** Schriftgröße in px für Wattangaben (Spitzenwert, aktueller Wert); 0 = ohne Beschriftung. */
        labelPx: Float = 0f,
        /** Farben für helles Design: Kartenton hinter Beschriftungen, Grundlinie, Spitzenwert. */
        cardColor: Int = CARD, dashColor: Int = DASH, labelColor: Int = LABEL,
    ): Bitmap {
        val w = widthPx.coerceAtLeast(10); val h = heightPx.coerceAtLeast(10)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // Mit Endpunkt Abstand nach unten, damit der Kreis bei 0 W nicht abgeschnitten wird
        val baseY = h - if (labelPx > 0f) strokePx * 2.4f else strokePx

        val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; this.color = dashColor; strokeWidth = strokePx / 2
            pathEffect = DashPathEffect(floatArrayOf(strokePx * 2, strokePx * 2), 0f)
        }
        c.drawLine(0f, baseY, w.toFloat(), baseY, dash)

        val idx = values.indices.filter { values[it] != null }
        if (idx.size < 2) return bmp
        val first = if (fullDay) 0 else idx.first()
        val last = if (fullDay) values.size - 1 else idx.last()
        val max = idx.maxOf { values[it]!! }.coerceAtLeast(1f)
        val span = (last - first).coerceAtLeast(1)
        val labels = labelPx > 0f
        // Platz oben für die Beschriftung des Spitzenwerts freihalten
        val top = if (labels) labelPx * 1.25f + strokePx else strokePx * 2
        val pts = idx.map { i ->
            val x = (i - first).toFloat() / span * (w * curveFraction - strokePx * 2) + strokePx
            val y = baseY - (values[i]!!.coerceAtLeast(0f) / max) * (baseY - top)
            x to y
        }

        val path = Path().apply {
            moveTo(pts[0].first, pts[0].second)
            for (k in 1 until pts.size) {
                val (x0, y0) = pts[k - 1]; val (x1, y1) = pts[k]
                val mx = (x0 + x1) / 2
                cubicTo(mx, y0, mx, y1, x1, y1)
            }
        }
        if (fill) {
            val area = Path(path).apply {
                lineTo(pts.last().first, baseY); lineTo(pts.first().first, baseY); close()
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, top, 0f, baseY,
                    ColorUtils.setAlphaComponent(color, 110), ColorUtils.setAlphaComponent(color, 10), Shader.TileMode.CLAMP)
            }
            c.drawPath(area, fillPaint)
        }
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; this.color = color; strokeWidth = strokePx
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        })
        if (labels) drawLabels(c, values, idx, pts, w, h, color, strokePx, labelPx, cardColor, labelColor)
        return bmp
    }

    /**
     * Wattangaben wie in der iSolarCloud-App: Spitzenwert grau über dem höchsten Punkt,
     * aktueller (letzter) Wert fett in Kurvenfarbe rechts neben einem Punkt am Kurvenende.
     * Überschneiden sich beide, bleibt nur der aktuelle Wert.
     */
    private fun drawLabels(
        c: Canvas, values: List<Float?>, idx: List<Int>, pts: List<Pair<Float, Float>>,
        w: Int, h: Int, color: Int, strokePx: Float, labelPx: Float,
        cardColor: Int, labelColor: Int,
    ) {
        val pad = strokePx
        val nowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; textSize = labelPx; typeface = Typeface.DEFAULT_BOLD
        }
        val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = labelColor; textSize = labelPx
        }
        val fm = nowPaint.fontMetrics

        // Punkt am Kurvenende
        val (ex, ey) = pts.last()
        c.drawCircle(ex, ey, strokePx * 1.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        c.drawCircle(ex, ey, strokePx * 0.6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = cardColor })

        // Aktueller Wert: rechts vom Punkt, sonst (zu wenig Platz) darüber
        val nowText = watt(values[idx.last()]!!)
        val nowW = nowPaint.measureText(nowText)
        val textH = fm.descent - fm.ascent
        var nx = ex + strokePx * 2.5f
        var nyTop = ey - textH / 2
        if (nx + nowW > w - pad) {
            nx = (ex - nowW / 2).coerceIn(pad, w - pad - nowW)
            nyTop = ey - strokePx * 2 - textH
        }
        nyTop = nyTop.coerceIn(0f, h - textH)
        // Hintergrund in Kartenfarbe, damit die gestrichelte Linie die Zahl nicht kreuzt
        val nowBox = RectF(nx - strokePx * 0.5f, nyTop, nx + nowW + strokePx * 0.5f, nyTop + textH)
        c.drawRect(nowBox, Paint().apply { this.color = cardColor })
        c.drawText(nowText, nx, nyTop - fm.ascent, nowPaint)

        // Spitzenwert: zentriert über dem höchsten Punkt (nicht, wenn er der aktuelle ist)
        val peakK = idx.indices.maxByOrNull { values[idx[it]]!! } ?: return
        if (peakK == idx.size - 1 || values[idx[peakK]]!! <= 0f) return
        val peakText = watt(values[idx[peakK]]!!)
        val peakW = peakPaint.measureText(peakText)
        val (px, py) = pts[peakK]
        val tx = (px - peakW / 2).coerceIn(pad, w - pad - peakW)
        val tyTop = (py - strokePx - textH).coerceAtLeast(0f)
        val peakBox = RectF(tx, tyTop, tx + peakW, tyTop + textH)
        if (RectF.intersects(peakBox, nowBox)) return
        c.drawText(peakText, tx, tyTop - fm.ascent, peakPaint)
    }

    /** "850 W" bzw. "3,2 kW" – kurz genug fürs Widget. */
    fun watt(w: Float): String = when {
        w >= 1000f -> String.format(java.util.Locale.GERMANY, "%.1f kW", w / 1000f)
        else -> String.format(java.util.Locale.GERMANY, "%.0f W", w.coerceAtLeast(0f))
    }

    /** Batterie-Symbol mit Füllstand: türkis mit Verlauf ≥ 30 %, orange ≥ 15 %, sonst rot; grau ohne Wert. */
    fun battery(socPct: Double?, widthPx: Int, heightPx: Int, vertical: Boolean = false, accent: IntArray = GRADIENT): Bitmap {
        if (vertical) {
            // Horizontal zeichnen und um 90° drehen (Pol nach oben)
            val horiz = battery(socPct, heightPx, widthPx, vertical = false, accent = accent)
            val m = android.graphics.Matrix().apply { postRotate(-90f) }
            return Bitmap.createBitmap(horiz, 0, 0, horiz.width, horiz.height, m, true)
        }
        val w = widthPx.coerceAtLeast(12); val h = heightPx.coerceAtLeast(6)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val stroke = h * 0.12f
        val capW = w * 0.08f
        val body = RectF(stroke / 2, stroke / 2, w - capW - stroke / 2, h - stroke / 2)
        val r = h * 0.22f
        val color = when {
            socPct == null -> 0xFF6E7B7E.toInt()
            socPct >= 30 -> accent.first()
            socPct >= 15 -> ORANGE
            else -> 0xFFF08B74.toInt()
        }
        c.drawRoundRect(body, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; this.color = color
        })
        val pad = stroke * 1.6f
        val frac = ((socPct ?: 0.0) / 100.0).coerceIn(0.0, 1.0).toFloat()
        val inner = RectF(body.left + pad, body.top + pad, body.left + pad + (body.width() - 2 * pad) * frac, body.bottom - pad)
        // Füllung im Verlauf türkis → gelb → orange (wie App), bei niedrigem Stand in Warnfarbe
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            if (socPct != null && socPct >= 30) {
                shader = LinearGradient(body.left, 0f, body.right, 0f, accent, null, Shader.TileMode.CLAMP)
            } else this.color = color
        }
        if (frac > 0f) c.drawRoundRect(inner, r / 2, r / 2, fillPaint)
        c.drawRoundRect(RectF(w - capW, h * 0.32f, w.toFloat(), h * 0.68f), capW / 2, capW / 2,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        return bmp
    }
}


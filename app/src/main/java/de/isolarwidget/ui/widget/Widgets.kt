package de.isolarwidget.ui.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import de.isolarwidget.R
import de.isolarwidget.data.cache.DayCurve
import de.isolarwidget.data.cache.PvCache
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.logic.Ampel
import de.isolarwidget.logic.DayEnergy
import de.isolarwidget.logic.Freshness
import de.isolarwidget.logic.FreshnessCalc
import de.isolarwidget.logic.Quotas
import de.isolarwidget.logic.SavingsCalc
import de.isolarwidget.logic.Surplus
import de.isolarwidget.settings.AppSettings
import de.isolarwidget.settings.InfoLine
import de.isolarwidget.settings.Settings
import de.isolarwidget.ui.Format
import de.isolarwidget.ui.MainActivity
import de.isolarwidget.live.LiveService
import de.isolarwidget.worker.SyncScheduler
import java.time.LocalDate
import java.time.LocalDateTime
import de.isolarwidget.data.forecast.ForecastRepository
import de.isolarwidget.data.forecast.SunOutlook
import de.isolarwidget.logic.SunForecast
import de.isolarwidget.logic.SunLevel
import de.isolarwidget.logic.WashNow
import kotlinx.coroutines.flow.map

/** Aktualisiert alle Widget-Typen (nach Sync, Refresh, Einstellungen). */
object Widgets {
    suspend fun updateAll(context: Context) {
        SmallWidget().updateAll(context)
        WideWidget().updateAll(context)
        NowWidget().updateAll(context)
    }
}

/** Farben und Einstellungen für das aktuelle Rendern (Dunkel/Hell, Akzent, Ampel, Grenzen). */
private val LocalStyle = androidx.compose.runtime.staticCompositionLocalOf<WidgetStyle> { error("kein Stil") }
private val LocalCfg = androidx.compose.runtime.staticCompositionLocalOf { Settings() }
private val LocalOutlook = androidx.compose.runtime.staticCompositionLocalOf { SunOutlook.EMPTY }

/** Basis: liest ausschließlich den lokalen Cache – kein Netzwerk beim Rendern. */
abstract class CacheWidget : GlanceAppWidget() {
    /** Feste Layout-Stufen; manche Launcher melden bei SizeMode.Exact falsche Höhen. */
    abstract val breakpoints: Set<DpSize>
    override val sizeMode: SizeMode get() = SizeMode.Responsive(breakpoints)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val cache = PvCache(context)
        val settings = AppSettings.get(context)
        val initialCfg = settings.current()
        val forecast = ForecastRepository.get(context)
        val outlookFlow = forecast.outlookFlow(settings.flow.map { it.forecast })
        provideContent {
            val snap by cache.snapshot.collectAsState(initial = PvSnapshot.EMPTY)
            val cfg by settings.flow.collectAsState(initial = initialCfg)
            val outlook by outlookFlow.collectAsState(initial = SunOutlook.EMPTY)
            Content(snap, cfg, outlook)
        }
    }

    /** Rendert mit Stil aus den Einstellungen (Dunkel/Hell, Akzentfarbe). */
    @Composable
    fun Content(s: PvSnapshot, cfg: Settings = Settings(), outlook: SunOutlook = SunOutlook.EMPTY) {
        val style = WidgetStyle.of(LocalContext.current, cfg)
        androidx.compose.runtime.CompositionLocalProvider(
            LocalStyle provides style, LocalCfg provides cfg, LocalOutlook provides outlook,
        ) { Body(s) }
    }

    @Composable
    protected abstract fun Body(s: PvSnapshot)
}

/** „Mein Zuhause“ 2×2: Tagesertrag und Tagesverbrauch. */
class SmallWidget : CacheWidget() {
    override val breakpoints = setOf(DpSize(110.dp, 60.dp), DpSize(110.dp, SMALL_FULL))

    @Composable
    override fun Body(s: PvSnapshot) {
        val c = LocalSize.current.height < SMALL_FULL
        val fontScale = LocalContext.current.resources.configuration.fontScale
        CompositionLocalProvider(LocalTextFix provides fontScale.coerceAtLeast(1f)) { Card(c) {
            Header(s, c)
            Spacer(GlanceModifier.defaultWeight())
            // Werte so groß wie möglich, aber nie abgeschnitten: Platz = Breite − Knopf − „ kWh“.
            // Schrift ist hier per LocalTextFix von der Systemgröße entkoppelt, sp entspricht also dp.
            val density = LocalContext.current.resources.displayMetrics.density
            val touch = if (c) 24.dp else 28.dp
            val unitW = (if (c) 11f else 13f) * 0.6f * 4
            val longest = maxOf(Format.number(s.values?.dailyYieldKwh).length, Format.number(s.values?.consumptionTodayKwh).length)
            val fit = ((realWidth() - 36.dp - touch - 4.dp).value - unitW) / (longest * 0.64f)
            val valueSize = minOf(if (c) 18f else 23f, fit).coerceAtLeast(12f).sp
            ValueBlock("Tagesertrag", s.values?.dailyYieldKwh, valueSize, c)
            Spacer(GlanceModifier.height(if (c) 4.dp else 10.dp))
            // Knopf nur neben dem Wert, damit „Tagesverbrauch“ die volle Breite hat
            ValueBlock("Tagesverbrauch", s.values?.consumptionTodayKwh, valueSize, c) {
                RefreshIcon(s, if (c) 16.dp else 18.dp, touch, density)
            }
        } }
    }
}

/** „Mein Zuhause“ 4×2: je eine Mini-Kurve über Tagesertrag (orange) und Tagesverbrauch (türkis). */
class WideWidget : CacheWidget() {
    override val breakpoints = setOf(
        DpSize(250.dp, 40.dp), DpSize(250.dp, WIDE_NO_CURVE), DpSize(250.dp, WIDE_FULL), DpSize(250.dp, WIDE_TALL),
    )

    @Composable
    override fun Body(s: PvSnapshot) {
        val st = LocalStyle.current
        val h = LocalSize.current.height
        // 4×3: Ampel, Tages-Empfehlung und Kreise wandern in die freie Mitte (oben fallen Pille und Zeile weg)
        val tall = h >= WIDE_TALL
        val c = h < WIDE_FULL
        val showCurve = h >= WIDE_NO_CURVE
        val colW = (realWidth() - 36.dp - 20.dp) / 2
        // Querformat (kompakt): Kurve nutzt die freie Höhe (bis 56 dp),
        // ab 28 dp mit Wattangaben
        val curveH = if (c) (realHeight() - 85.dp).coerceIn(18.dp, 56.dp) else 36.dp
        val labels = curveH >= 28.dp
        val gap = if (c) 4.dp else 10.dp
        val valueSize = if (c) 18.sp else 22.sp
        val curve = s.todayCurve()
        Card(c, tight = !showCurve) {
            Header(s, c, extras = !tall)
            Spacer(GlanceModifier.defaultWeight())
            if (tall) {
                MiddleBlock(s)
                Spacer(GlanceModifier.defaultWeight())
            }
            Row(GlanceModifier.fillMaxWidth()) {
                Column(GlanceModifier.defaultWeight()) {
                    if (showCurve) {
                        Curve(curve.pv, colW, curveH, st.orange, fill = true, labels = labels)
                        Spacer(GlanceModifier.height(gap))
                    }
                    ValueBlock("Tagesertrag", s.values?.dailyYieldKwh, valueSize, c)
                }
                Spacer(GlanceModifier.width(20.dp))
                Column(GlanceModifier.defaultWeight()) {
                    if (showCurve) {
                        Curve(curve.load, colW, curveH, st.turquoise, fill = false, labels = labels)
                        Spacer(GlanceModifier.height(gap))
                    }
                    // Knopf nur neben dem Wert, damit „Tagesverbrauch“ die volle Breite hat
                    val density = LocalContext.current.resources.displayMetrics.density
                    ValueBlock("Tagesverbrauch", s.values?.consumptionTodayKwh, valueSize, c) {
                        RefreshIcon(s, if (c) 16.dp else 18.dp, if (c) 24.dp else 28.dp, density)
                    }
                }
            }
        }
    }
}

// ---------------- Mittelteil im 4×3 ----------------

/**
 * Schriftgröße, bei der [text] in [width] passt: höchstens [maxSp], kleiner nur wenn nötig.
 * Berücksichtigt die Systemschriftgröße (fontScale), damit nichts mit „…“ abgeschnitten wird.
 */
@Composable
private fun fitSp(text: String, width: Dp, maxSp: Float, bold: Boolean = false): TextUnit {
    val scale = LocalContext.current.resources.configuration.fontScale.coerceAtLeast(0.5f)
    val em = if (bold) 0.62f else 0.56f          // mittlere Zeichenbreite (großzügig geschätzt)
    val fitting = width.value / (text.length.coerceAtLeast(1) * em) / scale
    return minOf(maxSp, fitting).coerceAtLeast(7f).sp
}

/** Längste Zeile, wenn [text] möglichst gleichmäßig auf zwei Zeilen umbricht. */
private fun longestOfTwoLines(text: String): String {
    val w = text.split(' ')
    if (w.size < 2) return text
    return (1 until w.size).map { i -> listOf(w.take(i).joinToString(" "), w.drop(i).joinToString(" ")) }
        .minByOrNull { l -> l.maxOf { it.length } }!!.maxByOrNull { it.length }!!
}

private val SUN_GOOD = Color(0xFF7FE0B4)

/** Farbe der Tagesstufe; im hellen Design abgedunkelt. */
@Composable
private fun levelColor(l: SunLevel): Color {
    val c = when (l) { SunLevel.GUT -> SUN_GOOD; SunLevel.MITTEL -> YELLOW; SunLevel.WENIG -> GRAY }
    return if (LocalStyle.current.dark) c else Color(red = c.red * 0.62f, green = c.green * 0.62f, blue = c.blue * 0.62f, alpha = 1f)
}

/**
 * Links: liegende Ampel mit dem Überschuss von jetzt, darunter die Empfehlung für den ganzen Tag
 * („Heute lohnt sich Waschen“, ab 15 Uhr für morgen). Rechts Autarkie und Eigenverbrauch als Kreise.
 * Ohne Prognose (kein Standort) steht statt der Empfehlung die Ampel-Aussage in groß.
 */
@Composable
private fun MiddleBlock(s: PvSnapshot) {
    val st = LocalStyle.current
    val cfg = LocalCfg.current
    val density = LocalContext.current.resources.displayMetrics.density
    val v = s.values
    val amp = Surplus.ampel(v, cfg.ampelGreenW, s.lastUpdatedEpochMs, System.currentTimeMillis())
    val (ampColor, _) = ampelLabel(amp)
    // Neben der Pille: „Einspeisung 1,8 kW“, „Netzbezug 2,0 kW“, „In Batterie 1,1 kW“
    val ampText = Format.ampel(amp, short = true)
    val lit = when (amp.ampel) { Ampel.ROT -> 0; Ampel.GELB -> 1; Ampel.GRUEN -> 2; Ampel.GRAU -> -1 }
    // Prognose eingeschaltet, aber keine Daten (offline, Fehler, Standort fehlt): „Keine Prognose“ statt raten
    // Echte Produktion geht vor Wetterbericht; ohne eingeschaltete Prognose bleibt der Bereich wie bisher
    val now = LocalDateTime.now()
    val live = if (cfg.forecast.enabled) WashNow.live(s, now, System.currentTimeMillis()) else null
    val rec = SunForecast.recommend(LocalOutlook.current.days, now, live, cfg.forecast.strictness)
        ?: if (cfg.forecast.enabled) de.isolarwidget.logic.Recommendation.NO_FORECAST else null
    // Mit Empfehlung etwas kleinere Kreise, damit der Text links Platz hat
    val ring = (realHeight() - WIDE_FULL - 22.dp).coerceIn(40.dp, if (rec != null) 52.dp else 62.dp)
    val leftW = realWidth() - 36.dp - ring * 2 - 18.dp
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(GlanceModifier.defaultWeight()) {
            if (cfg.ampelInWidget || rec == null) Row(verticalAlignment = Alignment.CenterVertically) {
                Image(
                    provider = ImageProvider(WidgetGraphics.trafficLightRow(lit, (40 * density).toInt(), (14 * density).toInt(), st.housing)),
                    contentDescription = "Ampel: $ampText, tippen zum Aktualisieren",
                    modifier = GlanceModifier.size(40.dp, 14.dp).clickable(actionRunCallback<RefreshAction>()),
                )
                Text("  $ampText", style = TextStyle(color = st.label, fontSize = fitSp("  $ampText", leftW - 42.dp, 10f)), maxLines = 1)
            }
            if (rec != null) {
                val col = levelColor(rec.level)
                Spacer(GlanceModifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val icon = if (rec.chancePct != null || rec.noData || rec.live) 34.dp else 26.dp
                    Image(
                        provider = ImageProvider(
                            if (rec.chancePct != null) WidgetGraphics.ring(rec.chancePct.toDouble(), (34 * density).toInt(), intArrayOf(col.toArgbInt()), st.ringTrack, st.ringText)
                            else if (rec.noData) WidgetGraphics.ring(null, (34 * density).toInt(), intArrayOf(col.toArgbInt()), st.ringTrack, st.ringText)
                            else if (rec.live) WidgetGraphics.weather(SunLevel.GUT.ordinal, (34 * density).toInt(), col.toArgbInt())
                            else WidgetGraphics.weather(rec.level.ordinal, (26 * density).toInt(), col.toArgbInt()),
                        ),
                        contentDescription = rec.chancePct?.let { "Wasch-Chance $it Prozent" }, modifier = GlanceModifier.size(icon),
                    )
                    Spacer(GlanceModifier.width(6.dp))
                    val textW = leftW - icon - 6.dp
                    Column {
                        if (rec.detail == null) {
                            Text(rec.headline, style = TextStyle(color = ColorProvider(col), fontSize = fitSp(longestOfTwoLines(rec.headline), textW, 14f, bold = true), fontWeight = FontWeight.Bold), maxLines = 2)
                            Text(rec.sub, style = TextStyle(color = st.label, fontSize = fitSp(longestOfTwoLines(rec.sub), textW, 9f)), maxLines = 2)
                        } else {
                            // Neue Empfehlung: kurze Kopfzeile + zwei kleine Zeilen (Chance, guter Bereich/Grund/Ausblick)
                            Text(rec.headline, style = TextStyle(color = ColorProvider(col), fontSize = fitSp(rec.headline, textW, 14f, bold = true), fontWeight = FontWeight.Bold), maxLines = 1)
                            val smallSp = fitSp(listOf(rec.sub, rec.detail).maxByOrNull { it.length }!!, textW, 9f)
                            Text(rec.sub, style = TextStyle(color = st.label, fontSize = smallSp), maxLines = 1)
                            val dc = rec.detailLevel?.let { ColorProvider(levelColor(it)) } ?: st.label
                            Text(rec.detail, style = TextStyle(color = dc, fontSize = smallSp), maxLines = 1)
                        }
                    }
                }
            } else {
                val headline = Format.ampelHeadline(amp)
                val headColor = if (st.dark) ampColor else Color(red = ampColor.red * 0.62f, green = ampColor.green * 0.62f, blue = ampColor.blue * 0.62f, alpha = 1f)
                Spacer(GlanceModifier.height(4.dp))
                Text(headline, style = TextStyle(color = ColorProvider(headColor), fontSize = fitSp(headline, leftW, 15f, bold = true), fontWeight = FontWeight.Bold), maxLines = 1)
            }
        }
        Spacer(GlanceModifier.width(8.dp))
        QuotaRing(Quotas.autarky(v?.consumptionTodayKwh, v?.gridBuyTodayKwh), "Autarkie", ring, density)
        Spacer(GlanceModifier.width(10.dp))
        QuotaRing(Quotas.selfConsumption(v?.dailyYieldKwh, v?.feedInTodayKwh), "Eigenverbr.", ring, density)
    }
}

private fun Color.toArgbInt(): Int =
    android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

@Composable
private fun QuotaRing(pct: Double?, label: String, size: Dp, density: Float) {
    val st = LocalStyle.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Image(
            provider = ImageProvider(WidgetGraphics.ring(pct, (size.value * density).toInt(), st.accent, st.ringTrack, st.ringText)),
            contentDescription = "$label ${Format.percent(pct)}",
            modifier = GlanceModifier.size(size),
        )
        Text(label, style = TextStyle(color = st.label, fontSize = 9.sp), maxLines = 1)
    }
}

// ---------------- Bausteine ----------------

/*
 * Höhenstufen. Glance liefert in LocalSize die gewählte Stufe (nicht die echte Größe), daher
 * entspricht jede Stufe der Mindesthöhe, die das jeweilige Layout ohne Abschneiden braucht
 * (Polster + Kopfzeile + Stand + Kurve + Beschriftung + Wert).
 * Darunter (z. B. im Querformat) wird kompakt dargestellt, ganz flach ohne Kurven.
 */
private val SMALL_FULL = 172.dp

/**
 * Teiler für Schriftgrößen in Kopfzeile und Werten. Das kleine 2×2 hat keinen Platz für große
 * Systemschrift (Titel und Tagesverbrauch wurden abgeschnitten) und gleicht sie deshalb aus.
 */
private val LocalTextFix = compositionLocalOf { 1f }

@Composable
private fun TextUnit.fix(): TextUnit = (value / LocalTextFix.current).sp
private val WIDE_FULL = 162.dp
/** Ab hier (4×3) passt der Mittelteil mit Ampel, Empfehlung und Kreisen. */
private val WIDE_TALL = 240.dp
private val WIDE_NO_CURVE = 100.dp

/**
 * Echte Widgetbreite aus den Launcher-Optionen (LocalSize liefert nur die Stufe, 250 dp).
 * Damit wird die Kurve in der richtigen Breite gezeichnet und die Schrift nicht in die Breite gezogen.
 */
@Composable
private fun realWidth(): Dp {
    val o = LocalAppWidgetOptions.current
    val landscape = LocalContext.current.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val w = o.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
    val stage = LocalSize.current.width
    return if (w > 0) maxOf(w.dp, stage) else stage
}

/** Echte Widgethöhe (Hochformat: max. Höhe, Querformat: min. Höhe), sonst die Stufe. */
@Composable
private fun realHeight(): Dp {
    val o = LocalAppWidgetOptions.current
    val landscape = LocalContext.current.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val h = o.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
    val stage = LocalSize.current.height
    return if (h > 0) maxOf(h.dp, stage) else stage
}

private fun PvSnapshot.todayCurve(): DayCurve =
    if (curve.date == LocalDate.now().toString()) curve else DayCurve.EMPTY

@Composable
private fun Card(compact: Boolean, tight: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = GlanceModifier.fillMaxSize().background(ImageProvider(LocalStyle.current.bg)).cornerRadius(24.dp)
            // tight (4×1): weniger Rand oben/unten, sonst wird die Unterkante der Zahlen abgeschnitten
            .padding(horizontal = 18.dp, vertical = if (tight) 4.dp else if (compact) 10.dp else 16.dp)
            .clickable(actionRunCallback<OpenIsolarAction>()),
        content = content,
    )
}

/**
 * Titel links, Batterie rechts – wie Vorlage. Der Titel bekommt das Gewicht, damit die Batterie
 * nie abgeschnitten wird. Der Aktualisieren-Knopf sitzt rechts unten (siehe [BottomRow]).
 * [extras] (nur 4×2): kleine Ampel-Zeile oben rechts und darunter Autarkie/Eigenverbrauch oder Ersparnis.
 */
@Composable
private fun Header(s: PvSnapshot, compact: Boolean, extras: Boolean = false, title: String = "Mein Zuhause") {
    val st = LocalStyle.current
    val cfg = LocalCfg.current
    val density = LocalContext.current.resources.displayMetrics.density
    val (stand, standColor) = standLine(s)
    val standStyle = TextStyle(color = standColor, fontSize = 11.sp.fix(), fontWeight = if (standColor == st.label) FontWeight.Normal else FontWeight.Medium)
    val showPill = extras && cfg.ampelInWidget
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title, style = TextStyle(color = st.title, fontSize = 13.sp.fix()), maxLines = 1,
            modifier = if (compact) GlanceModifier else GlanceModifier.defaultWeight(),
        )
        if (compact) {
            // Kompakt: Stand-Zeile in die Kopfzeile, spart eine Zeile Höhe
            Text("  $stand", style = standStyle, maxLines = 1, modifier = GlanceModifier.defaultWeight())
        }
        if (showPill) AmpelPill(s, compact)
        Spacer(GlanceModifier.width(6.dp))
        Image(
            provider = ImageProvider(WidgetGraphics.battery(s.values?.batterySocPct, (22 * density).toInt(), (12 * density).toInt(), accent = st.accent)),
            contentDescription = "Batterie ${Format.percent(s.values?.batterySocPct)}, tippen zum Aktualisieren",
            modifier = GlanceModifier.size(22.dp, 12.dp).clickable(actionRunCallback<RefreshAction>()),
        )
    }
    if (!compact) {
        val info = if (extras) infoLine(s, cfg) else null
        if (info == null) Text(stand, style = standStyle, maxLines = 1)
        else Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stand, style = standStyle, maxLines = 1, modifier = GlanceModifier.defaultWeight())
            Text(info, style = TextStyle(color = st.label, fontSize = 9.sp.fix()), maxLines = 1)
        }
    }
}

/** „Live 14:05“ türkis (Heimnetz) bzw. „Werte von 14:00“ / „Stand 14:05“ grau, ab der Alt-Grenze gelb mit „· alt“, ab der Offline-Grenze orange mit Warnzeichen. */
@Composable
private fun standLine(s: PvSnapshot): Pair<String, ColorProvider> {
    val st = LocalStyle.current
    val cfg = LocalCfg.current
    if (s.syncing) return "Aktualisiere…" to st.label
    if (s.lastUpdatedEpochMs == null) return "⚠ keine Daten" to st.offline
    val t = Format.time(s.lastUpdatedEpochMs)
    return when (FreshnessCalc.of(s.lastUpdatedEpochMs, System.currentTimeMillis(), cfg.staleMin, cfg.offlineMin)) {
        Freshness.AKTUELL -> Format.stand(s) to if (s.values?.fromHome == true) st.live else st.label
        Freshness.ALT -> "Stand $t · alt" to st.stale
        Freshness.OFFLINE -> "⚠ Stand $t · offline" to st.offline
    }
}

/** Kleine Zeile rechts neben „Stand“: Quoten oder Ersparnis von heute. */
private fun infoLine(s: PvSnapshot, cfg: Settings): String? {
    val v = s.values ?: return null
    return when (cfg.infoLine) {
        InfoLine.AUS -> null
        InfoLine.QUOTEN -> {
            val a = Quotas.autarky(v.consumptionTodayKwh, v.gridBuyTodayKwh)
            val e = Quotas.selfConsumption(v.dailyYieldKwh, v.feedInTodayKwh)
            if (a == null && e == null) null else "Autarkie ${Format.percent(a)} · Eigenverbrauch ${Format.percent(e)}"
        }
        InfoLine.ERSPARNIS -> {
            val day = DayEnergy(v.dailyYieldKwh, v.consumptionTodayKwh, v.feedInTodayKwh, v.gridBuyTodayKwh)
            "Heute gespart ${Format.euro(SavingsCalc.forDay(LocalDate.now(), day, cfg.tariffs).totalEuro)}"
        }
    }
}

private val GREEN = Color(0xFF4FD27A)
private val YELLOW = Color(0xFFF4C95D)
private val RED = Color(0xFFF07F4F)
private val GRAY = Color(0xFF8B989B)

/** Farbe und kurzer Text der Ampel („Einspeisung 1,8 kW“, „Netzbezug 2,0 kW“, „Aus Batterie 900 W“). */
private fun ampelLabel(a: de.isolarwidget.logic.AmpelState): Pair<Color, String> = when (a.ampel) {
    Ampel.GRUEN -> GREEN
    Ampel.GELB -> YELLOW
    Ampel.ROT -> RED
    Ampel.GRAU -> GRAY
} to Format.ampel(a)

@Composable
private fun AmpelPill(s: PvSnapshot, compact: Boolean) {
    val st = LocalStyle.current
    val cfg = LocalCfg.current
    val v = s.values
    val amp = Surplus.ampel(v, cfg.ampelGreenW, s.lastUpdatedEpochMs, System.currentTimeMillis())
    val (color, text) = ampelLabel(amp)
    // Im hellen Design dunklere Schrift, damit Gelb/Grün auf hellem Grund lesbar bleiben
    val textColor = if (st.dark) color else Color(
        red = color.red * 0.62f, green = color.green * 0.62f, blue = color.blue * 0.62f, alpha = 1f,
    )
    Spacer(GlanceModifier.width(6.dp))
    Row(
        GlanceModifier.background(st.pillBg).cornerRadius(10.dp).padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("● ", style = TextStyle(color = ColorProvider(color), fontSize = 9.sp), maxLines = 1)
        Text(
            if (compact) Format.ampel(amp, short = true) else text,
            style = TextStyle(color = ColorProvider(textColor), fontSize = 10.sp, fontWeight = FontWeight.Medium), maxLines = 1,
        )
    }
}

/**
 * Unterste Zeile: Inhalt links, dezenter Aktualisieren-Knopf rechts unten in der Ecke.
 * Die Tippfläche ist größer als das Symbol, damit man ihn gut trifft; während der
 * Aktualisierung wird das Symbol heller.
 */
@Composable
private fun BottomRow(s: PvSnapshot, compact: Boolean, content: @Composable () -> Unit) {
    val density = LocalContext.current.resources.displayMetrics.density
    val icon = if (compact) 16.dp else 18.dp
    val touch = if (compact) 24.dp else 28.dp
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Box(GlanceModifier.defaultWeight()) { content() }
        RefreshIcon(s, icon, touch, density)
    }
}

@Composable
private fun RefreshIcon(s: PvSnapshot, icon: Dp, touch: Dp, density: Float) {
        Box(
            modifier = GlanceModifier.size(touch).cornerRadius(touch / 2)
                .clickable(actionRunCallback<RefreshAction>()),
            // Mittig statt unten bündig: Ist das Widget minimal zu niedrig (z. B. aufgeklapptes
            // Foldable), schneidet die Karte die unterste Kante ab – dort liegt dann nur Leerraum.
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(
                    WidgetGraphics.refresh(
                        (icon.value * density).toInt(),
                        if (s.syncing) LocalStyle.current.refreshActive else LocalStyle.current.refresh,
                    ),
                ),
                contentDescription = "Aktualisieren",
                modifier = GlanceModifier.size(icon),
            )
        }
}

@Composable
private fun ValueBlock(
    label: String, kwh: Double?, size: androidx.compose.ui.unit.TextUnit, compact: Boolean = false,
    /** Optional rechts in der Wertzeile (Aktualisieren-Knopf); die Beschriftung darüber behält die volle Breite. */
    trailing: (@Composable () -> Unit)? = null,
) {
    val st = LocalStyle.current
    Column(if (trailing != null) GlanceModifier.fillMaxWidth() else GlanceModifier) {
        Text(label, style = TextStyle(color = st.label, fontSize = (if (compact) 11.sp else 13.sp).fix()), maxLines = 1)
        if (!compact) Spacer(GlanceModifier.height(2.dp))
        Row(if (trailing != null) GlanceModifier.fillMaxWidth() else GlanceModifier, verticalAlignment = Alignment.Bottom) {
            Text(Format.number(kwh), style = TextStyle(color = st.value, fontSize = size.fix(), fontWeight = FontWeight.Bold), maxLines = 1)
            Text(" kWh", style = TextStyle(color = st.value, fontSize = (if (compact) 11.sp else 13.sp).fix()), maxLines = 1, modifier = GlanceModifier.padding(bottom = if (compact) 2.dp else 3.dp))
            if (trailing != null) {
                Spacer(GlanceModifier.defaultWeight())
                trailing()
            }
        }
    }
}

/**
 * Kurve im linken Teil, gestrichelte Grundlinie über die ganze Spalte – wie Vorlage.
 * Mit [labels] stehen Spitzenwert und aktueller Wert in W/kW an der Kurve (wie iSolarCloud-App).
 */
@Composable
private fun Curve(values: List<Float?>, width: Dp, height: Dp, color: Int, fill: Boolean, labels: Boolean = false) {
    val metrics = LocalContext.current.resources.displayMetrics
    val density = metrics.density
    val bmp = WidgetGraphics.sparkline(
        values, (width.value * density).toInt(), (height.value * density).toInt(), color, fill,
        strokePx = 2f * density, curveFraction = 0.55f,
        labelPx = if (labels) 7.5f * metrics.scaledDensity else 0f,
        cardColor = LocalStyle.current.graphCard, dashColor = LocalStyle.current.graphDash, labelColor = LocalStyle.current.graphLabel,
    )
    Image(
        provider = ImageProvider(bmp),
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        modifier = GlanceModifier.fillMaxWidth().height(height),
    )
}

/**
 * Tipp aufs Widget: öffnet die Sungrow-App iSolarCloud. Gesucht wird unter den installierten Apps
 * nach dem Namen, weil die Paket-ID nicht offiziell dokumentiert ist. Fehlt sie, öffnet sich diese App.
 */
class OpenIsolarAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val target = pm.queryIntentActivities(launcher, 0).firstOrNull { info ->
            val pkg = info.activityInfo.packageName
            pkg != context.packageName && (
                info.loadLabel(pm).toString().contains("isolarcloud", ignoreCase = true) ||
                    pkg.contains("isolarcloud", ignoreCase = true))
        }
        val intent = target?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
            ?: Intent(context, MainActivity::class.java)
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Startet einen einmaligen Sync und zeigt solange "…". */
class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        PvCache(context).setSyncing(true)
        Widgets.updateAll(context)
        // Tipp aufs Widget zählt als Nutzeraktion: Live-Modus darf hier (wieder) starten
        LiveService.ensure(context)
        SyncScheduler.syncNow(context)
    }
}

/**
 * „Jetzt“ 2×2: Ampel, ob sich Verbraucher gerade lohnen, dazu Autarkie und Eigenverbrauch von heute als Ringe.
 * Tipp auf die Ampel aktualisiert.
 */
class NowWidget : CacheWidget() {
    override val breakpoints = setOf(DpSize(110.dp, 110.dp), DpSize(110.dp, SMALL_FULL))

    @Composable
    override fun Body(s: PvSnapshot) {
        val st = LocalStyle.current
        val cfg = LocalCfg.current
        val density = LocalContext.current.resources.displayMetrics.density
        val v = s.values
        val amp = Surplus.ampel(v, cfg.ampelGreenW, s.lastUpdatedEpochMs, System.currentTimeMillis())
        val (color, _) = ampelLabel(amp)
        val headline = Format.ampelHeadline(amp)
        val sub = if (amp.flow == de.isolarwidget.logic.PowerFlow.NICHT_AKTUELL) "Ampel antippen zum Aktualisieren" else Format.ampel(amp)
        val headColor = if (st.dark) color else Color(red = color.red * 0.62f, green = color.green * 0.62f, blue = color.blue * 0.62f, alpha = 1f)
        val lit = when (amp.ampel) { Ampel.ROT -> 0; Ampel.GELB -> 1; Ampel.GRUEN -> 2; Ampel.GRAU -> -1 }
        val (stand, standColor) = standLine(s)
        // Ringe so groß wie Platz ist (Breite: zwei nebeneinander, Höhe: unter dem Text)
        val ring = minOf((realWidth() - 36.dp - 12.dp) / 2, realHeight() - 118.dp).coerceIn(36.dp, 72.dp)
        // Texte verkleinern statt abschneiden (große Systemschrift, schmale Widgets)
        val inner = realWidth() - 36.dp
        // beide Ringbeschriftungen gleich groß, bemessen am längeren Wort
        val labelSp = fitSp("Eigenverbr.", (inner - 12.dp) / 2, 10f)
        Card(compact = false) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(GlanceModifier.defaultWeight()) {
                    Text("Jetzt", style = TextStyle(color = st.title, fontSize = 13.sp), maxLines = 1)
                    Text(stand, style = TextStyle(color = standColor, fontSize = 11.sp), maxLines = 1)
                }
                Image(
                    provider = ImageProvider(WidgetGraphics.trafficLight(lit, (16 * density).toInt(), (44 * density).toInt(), st.housing)),
                    contentDescription = "Ampel: $headline, tippen zum Aktualisieren",
                    modifier = GlanceModifier.size(16.dp, 44.dp).clickable(actionRunCallback<RefreshAction>()),
                )
            }
            Text(headline, style = TextStyle(color = ColorProvider(headColor), fontSize = fitSp(headline, inner, 12f, bold = true), fontWeight = FontWeight.Bold), maxLines = 1)
            Text(sub, style = TextStyle(color = st.label, fontSize = fitSp(sub, inner, 10f)), maxLines = 1)
            Spacer(GlanceModifier.defaultWeight())
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                RingColumn(Quotas.autarky(v?.consumptionTodayKwh, v?.gridBuyTodayKwh), "Autarkie", ring, density, labelSp)
                Spacer(GlanceModifier.width(12.dp))
                RingColumn(Quotas.selfConsumption(v?.dailyYieldKwh, v?.feedInTodayKwh), "Eigenverbr.", ring, density, labelSp)
            }
        }
    }

    @Composable
    private fun androidx.glance.layout.RowScope.RingColumn(pct: Double?, label: String, size: Dp, density: Float, labelSp: TextUnit) {
        val st = LocalStyle.current
        Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                provider = ImageProvider(WidgetGraphics.ring(pct, (size.value * density).toInt(), st.accent, st.ringTrack, st.ringText)),
                contentDescription = "$label ${Format.percent(pct)}",
                modifier = GlanceModifier.size(size),
            )
            Text(label, style = TextStyle(color = st.label, fontSize = labelSp), maxLines = 1)
        }
    }

}

class NowWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NowWidget()
}

class SmallWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SmallWidget()
}

class WideWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WideWidget()
}

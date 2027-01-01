package de.isolarwidget.data.forecast

import android.content.Context
import android.util.Log
import de.isolarwidget.data.history.HistoryStore
import de.isolarwidget.logic.DayEnergy
import de.isolarwidget.logic.DayForecast
import de.isolarwidget.logic.DaySun
import de.isolarwidget.logic.ModelHours
import de.isolarwidget.logic.SunForecast
import de.isolarwidget.logic.YieldForecast
import de.isolarwidget.logic.YieldRange
import de.isolarwidget.settings.ForecastConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Was Widget und App zur Sonnen-Prognose zeigen: heute und die nächsten 2 Tage. */
data class SunOutlook(
    val days: List<DayForecast>,
    /** Gelernter Anlagenfaktor (kWh je kWh/m²), null solange zu wenige Tage vorliegen. */
    val factor: Double?,
    val fetchedAtMs: Long?,
    /** Was morgens für heute gemeldet war (Vergleich am Abend). */
    val morning: YieldRange? = null,
    /** Trefferquote der letzten 14 Tage (Treffer, geprüfte Tage), null solange zu wenige Tage vorliegen. */
    val hits: Pair<Int, Int>? = null,
) {
    companion object { val EMPTY = SunOutlook(emptyList(), null, null) }
}

/**
 * Sonnen-Prognose von Open-Meteo (kostenlos, ohne Konto/Schlüssel; Daten CC BY 4.0).
 * Ein Abruf liefert mehrere Wettermodelle für die letzten 14 Tage (zum Lernen gegen den echten Ertrag, beim ersten
 * Mal 45) und die nächsten 3 Tage. Die Prognosen werden gemerkt, um sie später mit dem Ertrag zu vergleichen.
 * Gesendet wird nur der auf ≈ 1 km gerundete Standort und die Dachangabe.
 */
class ForecastRepository private constructor(context: Context) {
    private val file = File(context.filesDir, "forecast.csv")
    private val metaFile = File(context.filesDir, "forecast_meta.txt")
    private val history = HistoryStore.get(context)
    /** Mittlere Einstrahlung im Mittagsfenster (W/m²) je Tag, wird zusammen mit [sun] gespeichert. */
    @Volatile private var win: Map<LocalDate, Double> = emptyMap()
    private val hourlyFile = File(context.filesDir, "forecast_hourly.csv")
    /** Stundenwerte (W/m², Index = Beginn der Stunde) und Wettercodes für heute und die nächsten Tage. */
    @Volatile private var hourly: Map<LocalDate, Pair<List<Double?>, List<Int?>>> = loadHourly()
    private val spreadFile = File(context.filesDir, "forecast_spread.csv")
    /** Trübstes und sonnigstes Modell je Tag (kWh/m²), nur für heute und die nächsten Tage. */
    @Volatile private var spread: Map<LocalDate, DaySun> = loadTriples(spreadFile).mapValues { (_, v) -> DaySun(v[0], v[1], v[2]) }
    private val logFile = File(context.filesDir, "forecast_log.csv")
    /** Vor dem jeweiligen Tag gemeldeter Ertrag, für Abendvergleich und Trefferquote. */
    @Volatile private var log: Map<LocalDate, YieldRange> = loadTriples(logFile).mapValues { (_, v) -> YieldRange(v[0], v[1], v[2]) }
    private val _sun = MutableStateFlow(load())
    /** Einstrahlung aufs Dach je Tag in kWh/m². */
    val sun: StateFlow<Map<LocalDate, Double>> = _sun.asStateFlow()

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS).build()
    }

    /** Holt neu, wenn die letzte Prognose älter als 3 h ist oder sich Standort/Dach geändert haben. */
    suspend fun refreshIfDue(cfg: ForecastConfig, force: Boolean = false) {
        if (!cfg.enabled || !cfg.hasLocation) return
        val key = key(cfg)
        val (lastKey, lastMs) = meta()
        if (!force && win.isNotEmpty() && hourly.isNotEmpty() && lastKey == key && lastMs != null && System.currentTimeMillis() - lastMs < REFRESH_MS) return
        runCatching { fetch(cfg, if (lastKey == key) PAST_DAYS else FIRST_PAST_DAYS) }
            .onSuccess { models ->
                val days = YieldForecast.daySun(models)
                if (days.isEmpty()) return@onSuccess
                val hours = YieldForecast.hourlyMean(models)
                // Bei geändertem Dach/Standort alte Werte verwerfen, sonst lernt der Faktor falsch
                val base = if (lastKey == key) _sun.value else emptyMap()
                val baseWin = if (lastKey == key) win else emptyMap()
                val cutoff = LocalDate.now().minusDays(KEEP_DAYS)
                val today = LocalDate.now()
                saveHourly(hours.filterKeys { it >= today }.mapValues { (d, w) -> w to YieldForecast.codes(models, d) })
                spread = days.filterKeys { it >= today }
                saveTriples(spreadFile, spread.mapValues { (_, s) -> listOf(s.mean, s.low, s.high) })
                val noon = hours.mapNotNull { (d, w) -> SunForecast.windowMean(d, w)?.let { d to it } }.toMap()
                save((base + days.mapValues { it.value.mean }).filterKeys { it >= cutoff }, (baseWin + noon).filterKeys { it >= cutoff })
                metaFile.writeText("$key\n${System.currentTimeMillis()}")
                if (lastKey != key) log = emptyMap()
                remember(cfg)
            }
            .onFailure { Log.w("Forecast", "Abruf fehlgeschlagen: ${it.message}") }
    }

    /** Die neue Prognose fürs spätere Vergleichen festhalten. */
    private fun remember(cfg: ForecastConfig) {
        val forecast = outlook(cfg, _sun.value, history.days.value).days.mapNotNull { d -> d.range?.let { d.date to it } }.toMap()
        val cutoff = LocalDate.now().minusDays(KEEP_DAYS)
        log = YieldForecast.updateLog(log, forecast, LocalDateTime.now()).filterKeys { it >= cutoff }
        saveTriples(logFile, log.mapValues { (_, r) -> listOf(r.kwh, r.low, r.high) })
    }

    fun fetchedAtMs(): Long? = meta().second

    /** Fertige Tagesübersicht (heute + 2 Tage) aus gespeicherter Prognose und eigener Historie. */
    fun outlook(cfg: ForecastConfig, sun: Map<LocalDate, Double>, hist: Map<LocalDate, DayEnergy>): SunOutlook {
        if (!cfg.enabled || !cfg.hasLocation || sun.isEmpty()) return SunOutlook.EMPTY
        val today = LocalDate.now()
        val past = sun.filterKeys { it < today }
        val yields = hist.mapValues { it.value.yieldKwh }
        val factor = SunForecast.learnFactor(past, yields)
        val consumption = SunForecast.typicalConsumption(
            hist.filterKeys { it < today && it >= today.minusDays(14) }.values.map { it.consumptionKwh },
        )
        val days = (0L..2L).mapNotNull { i ->
            val d = today.plusDays(i)
            val s = sun[d] ?: return@mapNotNull null
            val threshold = SunForecast.thresholdW(factor, cfg.strictness)
            val h = hourly[d]
            // Für die kWh zählt der Faktor ähnlich sonniger Tage, für die Wasch-Schwelle bleibt der allgemeine
            val dayFactor = factor?.let { YieldForecast.factorFor(s, past, yields, it) }
            // Tagesstufe für die Kacheln: bester Block des ganzen Tages (Uhrzeit für heute rechnet die Anzeige ab jetzt)
            val best = h?.let { SunForecast.bestBlock(it.first, threshold) }
            val pct = best?.chancePct ?: win[d]?.let { SunForecast.chance(it, threshold) }
            val level = pct?.let(SunForecast::levelOf) ?: SunForecast.level(s, factor, consumption, cfg.strictness)
            DayForecast(
                d, s, dayFactor?.let { it * s }, level, pct,
                window = best?.let { "${it.startHour} Uhr" } ?: SunForecast.windowLabel(d),
                hourlyW = h?.first, codes = h?.second, thresholdW = threshold,
                range = dayFactor?.let { YieldForecast.range(spread[d] ?: DaySun(s, s, s), it) },
            )
        }
        return SunOutlook(days, factor, fetchedAtMs(), log[today], YieldForecast.hits(log, yields, today))
    }

    fun outlookFlow(cfg: Flow<ForecastConfig>): Flow<SunOutlook> =
        combine(cfg, sun, history.days) { c, s, h -> outlook(c, s, h) }

    fun clear() { file.delete(); metaFile.delete(); hourlyFile.delete(); spreadFile.delete(); logFile.delete(); hourly = emptyMap(); spread = emptyMap(); log = emptyMap(); win = emptyMap(); _sun.value = emptyMap() }

    private class HttpError(val code: Int) : Exception("HTTP $code")

    /** Stundenwerte aller Wettermodelle; Ost/West = Mittel beider Seiten. */
    private suspend fun fetch(cfg: ForecastConfig, pastDays: Int): List<ModelHours> = withContext(Dispatchers.IO) {
        val lat = SunForecast.round2(cfg.lat!!); val lon = SunForecast.round2(cfg.lon!!)
        fun all(models: String?) = YieldForecast.averageSides(
            cfg.effectiveRoof.azimuths.map { az -> fetchSide(lat, lon, cfg.effectiveTilt, az, pastDays, models) },
        )
        // Benennt Open-Meteo ein Modell um, lehnt es die ganze Anfrage ab (400): dann lieber die Standardauswahl
        try { all(MODELS) } catch (e: HttpError) { if (e.code == 400) all(null) else throw e }
    }

    private fun fetchSide(lat: Double, lon: Double, tilt: Int, azimuth: Int, pastDays: Int, models: String?): List<ModelHours> {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&hourly=global_tilted_irradiance,weather_code" +
                "&tilt=%d&azimuth=%d&past_days=%d&forecast_days=3&timezone=auto",
            lat, lon, tilt, azimuth, pastDays,
        ) + (models?.let { "&models=$it" } ?: "")
        http.newCall(Request.Builder().url(url).header("User-Agent", "PV-Control-Android").build()).execute().use { r ->
            if (!r.isSuccessful) throw HttpError(r.code)
            return YieldForecast.parse(Json.parseToJsonElement(r.body!!.string()).jsonObject)
        }
    }

    /** Die Modellauswahl gehört dazu: Mit anderen Modellen passt der gelernte Faktor nicht mehr. */
    private fun key(cfg: ForecastConfig) =
        "${SunForecast.round2(cfg.lat!!)};${SunForecast.round2(cfg.lon!!)};${cfg.effectiveRoof.name};${cfg.effectiveTilt};$MODELS;${YieldForecast.CORE_MODELS.joinToString("+")}"

    private fun meta(): Pair<String?, Long?> = runCatching {
        val l = metaFile.readLines()
        l.getOrNull(0) to l.getOrNull(1)?.toLongOrNull()
    }.getOrDefault(null to null)

    @Synchronized
    private fun save(m: Map<LocalDate, Double>, w: Map<LocalDate, Double>) {
        file.writeText(m.toSortedMap().entries.joinToString("\n") { (d, v) -> "$d,$v" + (w[d]?.let { ",$it" } ?: "") })
        win = w
        _sun.value = m
    }

    /** Format je Zeile: Datum,Stunde,W/m²,Wettercode (leer = unbekannt). */
    @Synchronized
    private fun saveHourly(h: Map<LocalDate, Pair<List<Double?>, List<Int?>>>) {
        hourlyFile.writeText(h.toSortedMap().entries.joinToString("\n") { (d, p) ->
            (0 until 24).joinToString("\n") { i -> "$d,$i,${p.first.getOrNull(i) ?: ""},${p.second.getOrNull(i) ?: ""}" }
        })
        hourly = h
    }

    private fun loadHourly(): Map<LocalDate, Pair<List<Double?>, List<Int?>>> = runCatching {
        if (!hourlyFile.exists()) return emptyMap()
        val w = mutableMapOf<LocalDate, MutableList<Double?>>()
        val c = mutableMapOf<LocalDate, MutableList<Int?>>()
        hourlyFile.readLines().forEach { line ->
            val f = line.split(",")
            val d = runCatching { LocalDate.parse(f[0]) }.getOrNull() ?: return@forEach
            val i = f.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..23 } ?: return@forEach
            w.getOrPut(d) { MutableList(24) { null } }[i] = f.getOrNull(2)?.toDoubleOrNull()
            c.getOrPut(d) { MutableList(24) { null } }[i] = f.getOrNull(3)?.toIntOrNull()
        }
        w.mapValues { (d, l) -> l to c.getValue(d) }
    }.getOrDefault(emptyMap())

    /** Format je Zeile: Datum und drei Zahlen. */
    @Synchronized
    private fun saveTriples(f: File, m: Map<LocalDate, List<Double>>) =
        f.writeText(m.toSortedMap().entries.joinToString("\n") { (d, v) -> "$d,${v.joinToString(",")}" })

    private fun loadTriples(f: File): Map<LocalDate, List<Double>> = runCatching {
        if (!f.exists()) return emptyMap()
        f.readLines().mapNotNull { line ->
            val p = line.split(",")
            val v = p.drop(1).mapNotNull { it.toDoubleOrNull() }
            if (v.size != 3) null else LocalDate.parse(p[0]) to v
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun load(): Map<LocalDate, Double> = runCatching {
        if (!file.exists()) return emptyMap()
        val w = mutableMapOf<LocalDate, Double>()
        val m = file.readLines().mapNotNull { line ->
            val f = line.split(",")
            val d = runCatching { LocalDate.parse(f[0]) }.getOrNull() ?: return@mapNotNull null
            f.getOrNull(2)?.toDoubleOrNull()?.let { w[d] = it }
            d to (f.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null)
        }.toMap()
        win = w
        m
    }.getOrDefault(emptyMap())

    companion object {
        private const val REFRESH_MS = 3 * 60 * 60 * 1000L
        private const val KEEP_DAYS = 60L
        private const val PAST_DAYS = 14
        private const val FIRST_PAST_DAYS = 45

        /** DWD ICON, GeoSphere Austria (Mitteleuropa, sonst ECMWF), ECMWF und Météo-France. */
        private const val MODELS = "icon_seamless,geosphere_seamless,ecmwf_ifs,meteofrance_seamless"

        @Volatile private var instance: ForecastRepository? = null
        fun get(context: Context): ForecastRepository = instance ?: synchronized(this) {
            instance ?: ForecastRepository(context.applicationContext).also { instance = it }
        }
    }
}

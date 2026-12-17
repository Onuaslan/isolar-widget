package de.isolarwidget.data.forecast

import android.content.Context
import android.util.Log
import de.isolarwidget.data.history.HistoryStore
import de.isolarwidget.logic.DayEnergy
import de.isolarwidget.logic.DayForecast
import de.isolarwidget.logic.SunForecast
import de.isolarwidget.settings.ForecastConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Was Widget und App zur Sonnen-Prognose zeigen: heute und die nächsten 2 Tage. */
data class SunOutlook(
    val days: List<DayForecast>,
    /** Gelernter Anlagenfaktor (kWh je kWh/m²), null solange zu wenige Tage vorliegen. */
    val factor: Double?,
    val fetchedAtMs: Long?,
) {
    companion object { val EMPTY = SunOutlook(emptyList(), null, null) }
}

/**
 * Sonnen-Prognose von Open-Meteo (kostenlos, ohne Konto/Schlüssel; Daten CC BY 4.0).
 * Ein Abruf liefert die letzten 14 Tage (zum Lernen gegen den echten Ertrag) und die nächsten 3 Tage.
 * Gesendet wird nur der auf ≈ 1 km gerundete Standort und die Dachangabe.
 */
class ForecastRepository private constructor(context: Context) {
    private val file = File(context.filesDir, "forecast.csv")
    private val metaFile = File(context.filesDir, "forecast_meta.txt")
    private val history = HistoryStore.get(context)
    /** Mittlere Einstrahlung im Mittagsfenster (W/m²) je Tag, wird zusammen mit [sun] gespeichert. */
    @Volatile private var win: Map<LocalDate, Double> = emptyMap()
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
        if (!force && win.isNotEmpty() && lastKey == key && lastMs != null && System.currentTimeMillis() - lastMs < REFRESH_MS) return
        runCatching { fetch(cfg) }
            .onSuccess { days ->
                if (days.first.isEmpty()) return@onSuccess
                // Bei geändertem Dach/Standort alte Werte verwerfen, sonst lernt der Faktor falsch
                val base = if (lastKey == key) _sun.value else emptyMap()
                val baseWin = if (lastKey == key) win else emptyMap()
                val cutoff = LocalDate.now().minusDays(KEEP_DAYS)
                save((base + days.first).filterKeys { it >= cutoff }, (baseWin + days.second).filterKeys { it >= cutoff })
                metaFile.writeText("$key\n${System.currentTimeMillis()}")
            }
            .onFailure { Log.w("Forecast", "Abruf fehlgeschlagen: ${it.message}") }
    }

    fun fetchedAtMs(): Long? = meta().second

    /** Fertige Tagesübersicht (heute + 2 Tage) aus gespeicherter Prognose und eigener Historie. */
    fun outlook(cfg: ForecastConfig, sun: Map<LocalDate, Double>, hist: Map<LocalDate, DayEnergy>): SunOutlook {
        if (!cfg.enabled || !cfg.hasLocation || sun.isEmpty()) return SunOutlook.EMPTY
        val today = LocalDate.now()
        val past = sun.filterKeys { it < today }
        val factor = SunForecast.learnFactor(past, hist.mapValues { it.value.yieldKwh })
        val consumption = SunForecast.typicalConsumption(
            hist.filterKeys { it < today && it >= today.minusDays(14) }.values.map { it.consumptionKwh },
        )
        val days = (0L..2L).mapNotNull { i ->
            val d = today.plusDays(i)
            val s = sun[d] ?: return@mapNotNull null
            val pct = win[d]?.let { SunForecast.chance(it, SunForecast.thresholdW(factor, cfg.strictness)) }
            val level = pct?.let(SunForecast::levelOf) ?: SunForecast.level(s, factor, consumption, cfg.strictness)
            DayForecast(d, s, factor?.let { it * s }, level, pct)
        }
        return SunOutlook(days, factor, fetchedAtMs())
    }

    fun outlookFlow(cfg: Flow<ForecastConfig>): Flow<SunOutlook> =
        combine(cfg, sun, history.days) { c, s, h -> outlook(c, s, h) }

    fun clear() { file.delete(); metaFile.delete(); win = emptyMap(); _sun.value = emptyMap() }

    /** Tagessummen (kWh/m²) und Mittagsfenster (W/m²); Ost/West = Mittel beider Seiten. */
    private suspend fun fetch(cfg: ForecastConfig): Pair<Map<LocalDate, Double>, Map<LocalDate, Double>> = withContext(Dispatchers.IO) {
        val lat = SunForecast.round2(cfg.lat!!); val lon = SunForecast.round2(cfg.lon!!)
        val perSide = cfg.effectiveRoof.azimuths.map { az -> fetchSide(lat, lon, cfg.effectiveTilt, az) }
        perSide.map { it.first }.reduce { a, b -> SunForecast.average(a, b) } to
            perSide.map { it.second }.reduce { a, b -> SunForecast.average(a, b) }
    }

    private fun fetchSide(lat: Double, lon: Double, tilt: Int, azimuth: Int): Pair<Map<LocalDate, Double>, Map<LocalDate, Double>> {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&hourly=global_tilted_irradiance" +
                "&tilt=%d&azimuth=%d&past_days=14&forecast_days=3&timezone=auto",
            lat, lon, tilt, azimuth,
        )
        http.newCall(Request.Builder().url(url).header("User-Agent", "PV-Control-Android").build()).execute().use { r ->
            check(r.isSuccessful) { "HTTP ${r.code}" }
            val root = Json.parseToJsonElement(r.body!!.string()).jsonObject
            val hourly = root["hourly"] as? JsonObject ?: error("keine Stundenwerte")
            val times = hourly["time"]!!.jsonArray.map { it.jsonPrimitive.content }
            val values = (hourly["global_tilted_irradiance"] as JsonArray).map { if (it is JsonNull) null else it.jsonPrimitive.doubleOrNull }
            return SunForecast.dailySums(times, values) to SunForecast.windowMeans(times, values)
        }
    }

    private fun key(cfg: ForecastConfig) =
        "${SunForecast.round2(cfg.lat!!)};${SunForecast.round2(cfg.lon!!)};${cfg.effectiveRoof.name};${cfg.effectiveTilt}"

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

        @Volatile private var instance: ForecastRepository? = null
        fun get(context: Context): ForecastRepository = instance ?: synchronized(this) {
            instance ?: ForecastRepository(context.applicationContext).also { instance = it }
        }
    }
}

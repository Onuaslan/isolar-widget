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
    private val hourlyFile = File(context.filesDir, "forecast_hourly.csv")
    /** Stundenwerte (W/m², Index = Beginn der Stunde) und Wettercodes für heute und die nächsten Tage. */
    @Volatile private var hourly: Map<LocalDate, Pair<List<Double?>, List<Int?>>> = loadHourly()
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
        runCatching { fetch(cfg) }
            .onSuccess { days ->
                if (days.first.isEmpty()) return@onSuccess
                // Bei geändertem Dach/Standort alte Werte verwerfen, sonst lernt der Faktor falsch
                val base = if (lastKey == key) _sun.value else emptyMap()
                val baseWin = if (lastKey == key) win else emptyMap()
                val cutoff = LocalDate.now().minusDays(KEEP_DAYS)
                saveHourly(days.third.filterKeys { it >= LocalDate.now() })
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
            val threshold = SunForecast.thresholdW(factor, cfg.strictness)
            val h = hourly[d]
            // Tagesstufe für die Kacheln: bester Block des ganzen Tages (Uhrzeit für heute rechnet die Anzeige ab jetzt)
            val best = h?.let { SunForecast.bestBlock(it.first, threshold) }
            val pct = best?.chancePct ?: win[d]?.let { SunForecast.chance(it, threshold) }
            val level = pct?.let(SunForecast::levelOf) ?: SunForecast.level(s, factor, consumption, cfg.strictness)
            DayForecast(
                d, s, factor?.let { it * s }, level, pct,
                window = best?.let { "${it.startHour} Uhr" } ?: SunForecast.windowLabel(d),
                hourlyW = h?.first, codes = h?.second, thresholdW = threshold,
            )
        }
        return SunOutlook(days, factor, fetchedAtMs())
    }

    fun outlookFlow(cfg: Flow<ForecastConfig>): Flow<SunOutlook> =
        combine(cfg, sun, history.days) { c, s, h -> outlook(c, s, h) }

    fun clear() { file.delete(); metaFile.delete(); hourlyFile.delete(); hourly = emptyMap(); win = emptyMap(); _sun.value = emptyMap() }

    private class Side(
        val sums: Map<LocalDate, Double>, val win: Map<LocalDate, Double>,
        val hourly: Map<LocalDate, List<Double?>>, val codes: Map<LocalDate, List<Int?>>,
    )

    /** Tagessummen (kWh/m²), Mittagsfenster (W/m²) und Stundenwerte mit Wettercode; Ost/West = Mittel beider Seiten. */
    private suspend fun fetch(cfg: ForecastConfig): Triple<Map<LocalDate, Double>, Map<LocalDate, Double>, Map<LocalDate, Pair<List<Double?>, List<Int?>>>> = withContext(Dispatchers.IO) {
        val lat = SunForecast.round2(cfg.lat!!); val lon = SunForecast.round2(cfg.lon!!)
        val perSide = cfg.effectiveRoof.azimuths.map { az -> fetchSide(lat, lon, cfg.effectiveTilt, az) }
        val hourly = perSide.map { it.hourly }.reduce { a, b ->
            a.keys.intersect(b.keys).associateWith { d ->
                a.getValue(d).zip(b.getValue(d)) { x, y -> if (x == null || y == null) null else (x + y) / 2 }
            }
        }
        val codes = perSide.first().codes
        Triple(
            perSide.map { it.sums }.reduce { a, b -> SunForecast.average(a, b) },
            perSide.map { it.win }.reduce { a, b -> SunForecast.average(a, b) },
            hourly.mapValues { (d, w) -> w to (codes[d] ?: List(24) { null }) },
        )
    }

    private fun fetchSide(lat: Double, lon: Double, tilt: Int, azimuth: Int): Side {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&hourly=global_tilted_irradiance,weather_code" +
                "&tilt=%d&azimuth=%d&past_days=14&forecast_days=3&timezone=auto",
            lat, lon, tilt, azimuth,
        )
        http.newCall(Request.Builder().url(url).header("User-Agent", "PV-Control-Android").build()).execute().use { r ->
            check(r.isSuccessful) { "HTTP ${r.code}" }
            val root = Json.parseToJsonElement(r.body!!.string()).jsonObject
            val hourly = root["hourly"] as? JsonObject ?: error("keine Stundenwerte")
            val times = hourly["time"]!!.jsonArray.map { it.jsonPrimitive.content }
            val values = (hourly["global_tilted_irradiance"] as JsonArray).map { if (it is JsonNull) null else it.jsonPrimitive.doubleOrNull }
            val codes = (hourly["weather_code"] as? JsonArray)?.map { if (it is JsonNull) null else it.jsonPrimitive.doubleOrNull?.toInt() }
                ?: List(times.size) { null }
            return Side(
                SunForecast.dailySums(times, values), SunForecast.windowMeans(times, values),
                SunForecast.byStartHour(times, values), SunForecast.byStartHour(times, codes),
            )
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

package de.isolarwidget.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import de.isolarwidget.logic.HeatPumpCheck
import de.isolarwidget.logic.HeatPumpGate
import de.isolarwidget.logic.SyncPause
import de.isolarwidget.logic.NotifyConfig
import de.isolarwidget.logic.NotifyState
import de.isolarwidget.logic.Strictness
import de.isolarwidget.logic.Tariff
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.LocalDate

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

enum class ThemeMode(val label: String) { HELL("Hell"), DUNKEL("Dunkel"), SYSTEM("Wie System") }

enum class Accent(val label: String) { VERLAUF("WP-Verlauf"), TUERKIS("Türkis"), SONNE("Sonne"), ORANGE("Orange"), BLAULILA("Blau-Lila") }

/** Kleine Zeile oben rechts im 4×2-Widget. */
enum class InfoLine(val label: String) { QUOTEN("Autarkie & Eigenverbrauch"), ERSPARNIS("Heute gespart"), AUS("Aus") }

/** Dachausrichtung; Open-Meteo-Azimut: 0 = Süd, −90 = Ost, 90 = West. Ost/West rechnet beide Seiten. */
enum class Roof(val label: String, val azimuths: List<Int>) {
    OST("Ost", listOf(-90)), SUEDOST("Südost", listOf(-45)), SUED("Süd", listOf(0)),
    SUEDWEST("Südwest", listOf(45)), WEST("West", listOf(90)), OSTWEST("Ost/West", listOf(-90, 90)),
}

/** Sonnen-Prognose: Standort nur gerundet (2 Nachkommastellen), Dach optional. */
data class ForecastConfig(
    val enabled: Boolean = true,
    val lat: Double? = null,
    val lon: Double? = null,
    val roof: Roof = Roof.SUED,
    val tilt: Int = 30,
    /** „Weiß ich nicht – automatisch lernen“: rechnet mit Süd 30°, der gelernte Anlagenfaktor gleicht aus. */
    val autoLearn: Boolean = true,
    val strictness: Strictness = Strictness.NORMAL,
) {
    val hasLocation get() = lat != null && lon != null
    val effectiveRoof get() = if (autoLearn) Roof.SUED else roof
    val effectiveTilt get() = if (autoLearn) 30 else tilt
}

data class Settings(
    val liveMode: Boolean = true,
    /** Stille Daueranzeige mit PV-Werten (nur im Live-Modus). */
    val liveNotification: Boolean = true,
    /** PV-Werte an WP Control (Wärmepumpe) schicken. */
    val heatPumpLink: Boolean = true,
    /** Erst ab so viel PV-Überschuss (W) senden, siehe [HeatPumpGate]. */
    val heatPumpMinSurplusW: Int = HeatPumpGate.DEFAULT_MIN_SURPLUS_W,
    val notify: NotifyConfig = NotifyConfig(),
    val ampelInWidget: Boolean = true,
    val ampelGreenW: Int = 1500,
    val infoLine: InfoLine = InfoLine.QUOTEN,
    val staleMin: Int = 45,
    val offlineMin: Int = 180,
    val theme: ThemeMode = ThemeMode.DUNKEL,
    val accent: Accent = Accent.VERLAUF,
    val tariffs: List<Tariff> = listOf(DEFAULT_TARIFF),
    val forecast: ForecastConfig = ForecastConfig(),
) {
    companion object {
        val DEFAULT_TARIFF = Tariff(LocalDate.of(2026, 1, 1), 30.0, 8.1)
    }
}

/** Einstellungen der App (nicht geheim, daher normaler DataStore). */
class AppSettings(context: Context) {
    private val store = context.applicationContext.settingsStore

    val flow: Flow<Settings> = store.data.map { it.toSettings() }

    suspend fun current(): Settings = flow.first()

    suspend fun update(transform: (Settings) -> Settings) = store.edit { p ->
        val n = transform(p.toSettings())
        p[LIVE] = n.liveMode
        p[LIVE_NOTIF] = n.liveNotification
        p[HEAT_PUMP] = n.heatPumpLink; p[HEAT_PUMP_W] = n.heatPumpMinSurplusW
        p[N_FULL] = n.notify.full; p[N_FULL_SOC] = n.notify.fullSoc
        p[N_LOW] = n.notify.low; p[N_LOW_SOC] = n.notify.lowSoc
        p[N_SURPLUS] = n.notify.surplus; p[N_SURPLUS_W] = n.notify.surplusW; p[N_SURPLUS_MIN] = n.notify.surplusMinutes
        p[N_QUIET] = n.notify.quietHours
        p[AMPEL] = n.ampelInWidget; p[AMPEL_GREEN] = n.ampelGreenW
        p[INFO] = n.infoLine.name
        p[STALE] = n.staleMin; p[OFFLINE] = n.offlineMin
        p[THEME] = n.theme.name; p[ACCENT] = n.accent.name
        p[TARIFFS] = encodeTariffs(n.tariffs)
        val f = n.forecast
        p[F_ON] = f.enabled
        if (f.lat == null || f.lon == null) { p.remove(F_LAT); p.remove(F_LON) }
        else { p[F_LAT] = SunRound.r(f.lat); p[F_LON] = SunRound.r(f.lon) }
        p[F_ROOF] = f.roof.name; p[F_TILT] = f.tilt; p[F_AUTO] = f.autoLearn; p[F_STRICT] = f.strictness.name
    }

    // ---------- Signal an WP Control ----------

    /** Letzte Prüfung und Zeitpunkt des letzten gesendeten Signals. */
    val heatPumpCheck: Flow<Pair<HeatPumpCheck?, Long?>> = store.data.map { it[HP_CHECK]?.let(HeatPumpCheck::decode) to it[HP_SENT] }

    suspend fun saveHeatPumpCheck(c: HeatPumpCheck) = store.edit {
        it[HP_CHECK] = c.encode()
        if (c.sent) it[HP_SENT] = c.atMs
    }

    /** Letzte Zeit am Tag ohne neue Werte, für die WP-Control-Karte. */
    val syncPause: Flow<SyncPause?> = store.data.map { it[SYNC_PAUSE]?.let(SyncPause::decode) }

    suspend fun saveSyncPause(p: SyncPause) = store.edit { it[SYNC_PAUSE] = p.encode() }

    // ---------- Zustand der Hinweise ----------

    suspend fun notifyState(): NotifyState = store.data.first().let { p ->
        NotifyState(
            fullDate = p[S_FULL_DATE], fullActive = p[S_FULL_ACTIVE] == true,
            lowDate = p[S_LOW_DATE], lowActive = p[S_LOW_ACTIVE] == true,
            surplusDate = p[S_SUR_DATE], surplusActive = p[S_SUR_ACTIVE] == true,
            surplusSuppressedDate = p[S_SUR_SUPPRESS], surplusSinceMs = p[S_SUR_SINCE],
        )
    }

    suspend fun saveNotifyState(s: NotifyState) = store.edit { p ->
        p.put(S_FULL_DATE, s.fullDate); p[S_FULL_ACTIVE] = s.fullActive
        p.put(S_LOW_DATE, s.lowDate); p[S_LOW_ACTIVE] = s.lowActive
        p.put(S_SUR_DATE, s.surplusDate); p[S_SUR_ACTIVE] = s.surplusActive
        p.put(S_SUR_SUPPRESS, s.surplusSuppressedDate)
        if (s.surplusSinceMs == null) p.remove(S_SUR_SINCE) else p[S_SUR_SINCE] = s.surplusSinceMs
    }

    /** „Heute nicht mehr“ oder Wegwischen beim Überschuss-Hinweis. */
    suspend fun suppressSurplusToday() = store.edit {
        it[S_SUR_SUPPRESS] = LocalDate.now().toString(); it[S_SUR_ACTIVE] = false
    }

    suspend fun markDismissed(kind: String) = store.edit {
        when (kind) {
            "full" -> it[S_FULL_ACTIVE] = false
            "low" -> it[S_LOW_ACTIVE] = false
            "surplus" -> it[S_SUR_ACTIVE] = false
        }
    }

    private fun MutablePreferences.put(key: Preferences.Key<String>, v: String?) {
        if (v == null) remove(key) else this[key] = v
    }

    private fun Preferences.toSettings(): Settings {
        val d = Settings()
        return Settings(
            liveMode = this[LIVE] ?: d.liveMode,
            liveNotification = this[LIVE_NOTIF] ?: d.liveNotification,
            heatPumpLink = this[HEAT_PUMP] ?: d.heatPumpLink,
            heatPumpMinSurplusW = this[HEAT_PUMP_W] ?: d.heatPumpMinSurplusW,
            notify = NotifyConfig(
                full = this[N_FULL] ?: d.notify.full, fullSoc = this[N_FULL_SOC] ?: d.notify.fullSoc,
                low = this[N_LOW] ?: d.notify.low, lowSoc = this[N_LOW_SOC] ?: d.notify.lowSoc,
                surplus = this[N_SURPLUS] ?: d.notify.surplus, surplusW = this[N_SURPLUS_W] ?: d.notify.surplusW,
                surplusMinutes = this[N_SURPLUS_MIN] ?: d.notify.surplusMinutes,
                quietHours = this[N_QUIET] ?: d.notify.quietHours,
            ),
            ampelInWidget = this[AMPEL] ?: d.ampelInWidget,
            ampelGreenW = this[AMPEL_GREEN] ?: d.ampelGreenW,
            infoLine = this[INFO]?.let { n -> InfoLine.entries.firstOrNull { it.name == n } } ?: d.infoLine,
            staleMin = this[STALE] ?: d.staleMin,
            offlineMin = this[OFFLINE] ?: d.offlineMin,
            theme = this[THEME]?.let { n -> ThemeMode.entries.firstOrNull { it.name == n } } ?: d.theme,
            accent = this[ACCENT]?.let { n -> Accent.entries.firstOrNull { it.name == n } } ?: d.accent,
            tariffs = this[TARIFFS]?.let(::decodeTariffs)?.takeIf { it.isNotEmpty() } ?: d.tariffs,
            forecast = ForecastConfig(
                enabled = this[F_ON] ?: d.forecast.enabled,
                lat = this[F_LAT], lon = this[F_LON],
                roof = this[F_ROOF]?.let { n -> Roof.entries.firstOrNull { it.name == n } } ?: d.forecast.roof,
                tilt = this[F_TILT] ?: d.forecast.tilt,
                autoLearn = this[F_AUTO] ?: d.forecast.autoLearn,
                strictness = this[F_STRICT]?.let { n -> Strictness.entries.firstOrNull { it.name == n } } ?: d.forecast.strictness,
            ),
        )
    }

    companion object {
        @Volatile private var instance: AppSettings? = null
        fun get(context: Context): AppSettings = instance ?: synchronized(this) {
            instance ?: AppSettings(context).also { instance = it }
        }

        /** "2026-01-01;30.0;8.1|2027-01-01;32.5;7.9" */
        fun encodeTariffs(list: List<Tariff>) =
            list.sortedBy { it.validFrom }.joinToString("|") { "${it.validFrom};${it.priceCt};${it.feedInCt}" }

        fun decodeTariffs(s: String): List<Tariff> = s.split("|").mapNotNull { part ->
            val f = part.split(";")
            if (f.size != 3) return@mapNotNull null
            val date = runCatching { LocalDate.parse(f[0]) }.getOrNull() ?: return@mapNotNull null
            Tariff(date, f[1].toDoubleOrNull() ?: return@mapNotNull null, f[2].toDoubleOrNull() ?: return@mapNotNull null)
        }

        private val LIVE = booleanPreferencesKey("live_mode")
        private val LIVE_NOTIF = booleanPreferencesKey("live_notification")
        private val HEAT_PUMP = booleanPreferencesKey("heat_pump_link")
        private val HP_CHECK = stringPreferencesKey("heat_pump_check")
        private val HP_SENT = longPreferencesKey("heat_pump_sent_ms")
        private val SYNC_PAUSE = stringPreferencesKey("sync_pause")
        private val HEAT_PUMP_W = intPreferencesKey("heat_pump_min_surplus_w")
        private val N_FULL = booleanPreferencesKey("n_full")
        private val N_FULL_SOC = intPreferencesKey("n_full_soc")
        private val N_LOW = booleanPreferencesKey("n_low")
        private val N_LOW_SOC = intPreferencesKey("n_low_soc")
        private val N_SURPLUS = booleanPreferencesKey("n_surplus")
        private val N_SURPLUS_W = intPreferencesKey("n_surplus_w")
        private val N_SURPLUS_MIN = intPreferencesKey("n_surplus_min")
        private val N_QUIET = booleanPreferencesKey("n_quiet")
        private val AMPEL = booleanPreferencesKey("ampel_widget")
        private val AMPEL_GREEN = intPreferencesKey("ampel_green_w")
        private val INFO = stringPreferencesKey("info_line")
        private val STALE = intPreferencesKey("stale_min")
        private val OFFLINE = intPreferencesKey("offline_min")
        private val THEME = stringPreferencesKey("theme")
        private val ACCENT = stringPreferencesKey("accent")
        private val TARIFFS = stringPreferencesKey("tariffs")
        private val F_ON = booleanPreferencesKey("f_on")
        private val F_LAT = doublePreferencesKey("f_lat")
        private val F_LON = doublePreferencesKey("f_lon")
        private val F_ROOF = stringPreferencesKey("f_roof")
        private val F_TILT = intPreferencesKey("f_tilt")
        private val F_AUTO = booleanPreferencesKey("f_auto")
        private val F_STRICT = stringPreferencesKey("f_strict")

        private val S_FULL_DATE = stringPreferencesKey("s_full_date")
        private val S_FULL_ACTIVE = booleanPreferencesKey("s_full_active")
        private val S_LOW_DATE = stringPreferencesKey("s_low_date")
        private val S_LOW_ACTIVE = booleanPreferencesKey("s_low_active")
        private val S_SUR_DATE = stringPreferencesKey("s_sur_date")
        private val S_SUR_ACTIVE = booleanPreferencesKey("s_sur_active")
        private val S_SUR_SUPPRESS = stringPreferencesKey("s_sur_suppress")
        private val S_SUR_SINCE = longPreferencesKey("s_sur_since")
    }
}

/** Standort nie genauer als 2 Nachkommastellen (≈ 1 km) speichern. */
private object SunRound { fun r(v: Double) = de.isolarwidget.logic.SunForecast.round2(v) }

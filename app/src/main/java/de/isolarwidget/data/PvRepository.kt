package de.isolarwidget.data

import de.isolarwidget.logic.CounterRate
import de.isolarwidget.logic.LiveCompare
import de.isolarwidget.logic.LiveFresh
import de.isolarwidget.logic.RawPoint

import android.content.Context
import android.net.Uri
import de.isolarwidget.data.api.ApiClient
import de.isolarwidget.data.api.ApiException
import de.isolarwidget.data.api.AuthException
import de.isolarwidget.data.api.IsolarApi
import de.isolarwidget.data.api.resultData
import de.isolarwidget.data.api.str
import de.isolarwidget.data.api.unwrap
import de.isolarwidget.data.auth.AppCredentials
import de.isolarwidget.data.auth.CredentialStore
import de.isolarwidget.data.auth.OAuth
import de.isolarwidget.data.auth.TokenManager
import de.isolarwidget.data.cache.DayCurve
import de.isolarwidget.data.cache.PvCache
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.data.history.HistoryStore
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.IOException
import java.util.UUID

data class Plant(val id: String, val name: String)

class PvRepository private constructor(context: Context) {

    val store = CredentialStore(context)
    val cache = PvCache(context)
    val history = HistoryStore.get(context)
    private val tokens = TokenManager(store)

    val isLoggedIn get() = store.tokens != null
    val isConfigured get() = isLoggedIn && store.plantId != null

    // ---------- Login (OAuth2 Authorization Code) ----------

    fun startLogin(credentials: AppCredentials): String {
        store.credentials = credentials
        val state = UUID.randomUUID().toString()
        store.pendingOAuthState = state
        return OAuth.authorizeUrl(credentials.region, credentials.appId, state)
    }

    /** @return null bei Erfolg, sonst Fehlermeldung für die UI. */
    suspend fun completeLogin(redirect: Uri): String? {
        val cb = OAuth.parseCallback(redirect) ?: return "Kein Autorisierungscode in der URL"
        val expected = store.pendingOAuthState
        // state wird geprüft, wenn der Server ihn zurückgibt (CSRF-Schutz).
        if (cb.state != null && expected != null && cb.state != expected) return "Ungültiger state-Parameter"
        return runCatching { tokens.exchangeCode(cb.code) }
            .onSuccess { store.pendingOAuthState = null }
            .exceptionOrNull()?.let(::describe)
    }

    fun logout() {
        history.clear()
        store.tokens = null
        store.plantId = null
        store.plantName = null
    }

    // ---------- Anlagen ----------

    suspend fun loadPlants(): List<Plant> = authed { api, bearer ->
        val data = api.plantList(store.credentials.secretKey, bearer, body {
            put("page", 1); put("size", 100)
        }).unwrap().resultData()
        (data["pageList"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("ps_id") ?: return@mapNotNull null
            Plant(id, o.str("ps_name") ?: "Anlage $id")
        }
    }

    fun selectPlant(plant: Plant) {
        if (store.plantId != plant.id) history.clear()
        store.deviceKey = null
        store.plantId = plant.id
        store.plantName = plant.name
    }

    // ---------- Sync ----------

    /** Woher der Netzwert beim letzten Abruf kam (für die Diagnose). */
    @Volatile var lastSource: String = "noch kein Abruf"
        private set

    /** Holt Werte und schreibt den Cache. Wirft nie; Fehler landen als STALE/ERROR im Cache. */
    suspend fun sync(): Result<PvValues> {
        val plantId = store.plantId
        val result = if (plantId == null) {
            Result.failure(IllegalStateException("Keine Anlage ausgewählt"))
        } else runCatching {
            authed { api, bearer ->
                val data = api.realtimeData(store.credentials.secretKey, bearer, body {
                    putJsonArray("ps_id_list") { add(JsonPrimitive(plantId)) }
                    putJsonArray("point_id_list") {
                        RealtimeParser.ALL_POINTS.forEach { add(JsonPrimitive(it)) }
                    }
                    put("is_get_point_dict", "0")
                }).unwrap().resultData()
                val values = RealtimeParser.parse(data, plantId, false)
                val (devGrid, devBatt) = deviceData(api, bearer, plantId)
                // Ersatz, wenn die Anlage keine Momentanleistung liefert: gemessene Tageszähler (Bezug/Einspeisung,
                // Akku laden/entladen) seit dem letzten Abruf → mittlere Leistung. Keine Schätzung aus PV − Haus.
                val prev = cache.current().values
                val nowMs = System.currentTimeMillis()
                val moved = CounterRate.moved(prev, values)
                // Basis = letzter Zeitpunkt, an dem die Zähler neu waren (Cloud zählt oft nur alle 5 min weiter)
                val countersAt = if (moved) nowMs else prev?.countersAtMs ?: nowMs
                val rate = if (moved) CounterRate.from(prev, prev?.countersAtMs, values, nowMs) else CounterRate(null, null)
                val measured = (values.gridPowerW ?: devGrid)?.let { if (store.invertGridSign) -it else it }
                // Zähler noch nicht weitergezählt: letzten Zählerwert bis 20 min weiterverwenden
                val carried = prev?.gridPowerW?.takeIf { prev.gridFromCounters && prev.countersAtMs?.let { nowMs - it <= 20 * 60_000L } == true }
                // Sofort ab dem ersten Abruf: Zählerstände der letzten 40 min aus den Minutendaten der Cloud
                val frameList = if (measured == null || devBatt == null) counterFrames(api, bearer, plantId) else emptyList()
                val frames = CounterRate.fromFrames(frameList)
                val grid = measured ?: frames.gridW ?: rate.gridW ?: carried
                val fromCounters = measured == null && grid != null
                val batt = devBatt ?: frames.batteryW ?: rate.batteryW ?: prev?.batteryPowerW?.takeIf { carried != null && prev.batteryMeasured }
                // Nur zur Erklärung in der Live-Prüfung: aus welchem Zählerzuwachs der Netzwert stammt
                val basis = when {
                    !fromCounters -> null
                    frames.gridW != null -> CounterRate.gridSpan(frameList)?.let { (a, b) ->
                        LiveCompare.basisText(a.ms, b.ms, b.buy!! - a.buy!!, b.feed!! - a.feed!!)
                    }
                    rate.gridW != null -> LiveCompare.basisText(
                        prev!!.countersAtMs!!, nowMs,
                        values.gridBuyTodayKwh!! - prev.gridBuyTodayKwh!!, values.feedInTodayKwh!! - prev.feedInTodayKwh!!,
                    )
                    else -> prev?.gridBasis
                }
                lastSource = when {
                    values.gridPowerW != null -> "Anlage (83549/83328)"
                    devGrid != null -> "Gerät typ ${store.deviceType} (13149/13121)"
                    frames.gridW != null -> "Tageszähler 83102/83072 aus Minutendaten (Mittel der letzten Minuten)"
                    fromCounters -> "Tageszähler 83102/83072 (Mittel seit letztem Abruf)"
                    else -> "keine Quelle lieferte Werte"
                }
                values.copy(gridPowerW = grid, batteryPowerW = batt, batteryMeasured = batt != null,
                    countersAtMs = countersAt, gridFromCounters = fromCounters, gridBasis = basis)
            }
        }
        val curve = if (result.isSuccess && plantId != null) loadCurve(plantId, cache.current().curve) else null
        result.onSuccess { cache.saveSuccess(it, curve) }
            .onFailure { cache.saveFailure(describe(it)) }
        return result
    }

    /** Minutendaten (5 min) der Tageszähler der letzten 40 min. Fehler (außer Anmeldung): leere Liste. */
    private suspend fun counterFrames(api: IsolarApi, bearer: String, plantId: String): List<CounterRate.Companion.Frame> =
        runCatching { counterFrameList(api, bearer, plantId) }
            .onFailure { if (it is AuthException) throw it }.getOrElse { emptyList() }

    // ---------- Tageskurve ----------

    /**
     * Lädt PV-Leistung und Hauslast von 0 Uhr bis jetzt in 15-Minuten-Schritten.
     * Die API begrenzt evtl. den Zeitraum pro Anfrage, daher in 3-Stunden-Fenstern.
     * Fehler sind nicht fatal: dann bleibt die alte Kurve stehen (Rückgabe null).
     */
    private suspend fun loadCurve(plantId: String, cached: DayCurve): DayCurve? = runCatching {
        val zone = java.time.ZoneId.systemDefault()
        val now = java.time.LocalDateTime.now(zone)
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        val today = now.toLocalDate()
        // Im Live-Modus nur den neuen Teil des Tages holen (spart Anfragen): ab dem letzten
        // bekannten Slot (der noch unvollständig sein kann) statt jedes Mal ab 0 Uhr.
        val sameDay = cached.date == today.toString()
        val pv: Array<Float?> = if (sameDay) cached.pv.toTypedArray() else arrayOfNulls(DayCurve.SLOTS)
        val load: Array<Float?> = if (sameDay) cached.load.toTypedArray() else arrayOfNulls(DayCurve.SLOTS)
        val lastSlot = if (sameDay) maxOf(pv.indexOfLast { it != null }, load.indexOfLast { it != null }) else -1
        var start = if (lastSlot > 0) today.atStartOfDay().plusMinutes(lastSlot * 15L) else today.atStartOfDay()
        authed { api, bearer ->
            while (start.isBefore(now)) {
                val end = minOf(start.plusHours(3), now)
                val data = api.minuteData(store.credentials.secretKey, bearer, body {
                    putJsonArray("ps_id_list") { add(JsonPrimitive(plantId)) }
                    put("points", "p${RealtimeParser.CURVE_PV},p${RealtimeParser.CURVE_LOAD}")
                    put("start_time_stamp", start.format(fmt))
                    put("end_time_stamp", end.format(fmt))
                    put("minute_interval", "15")
                    put("is_get_point_dict", "0")
                }).unwrap().resultData()
                RealtimeParser.parseCurveInto(data, pv, load)
                start = end
            }
        }
        DayCurve(now.toLocalDate().toString(), pv.toList(), load.toList())
    }.onFailure { android.util.Log.w("PvRepository", "Kurve nicht geladen", it) }.getOrNull()

    // ---------- Historie (Woche/Monat/Jahr) ----------

    /**
     * Holt fehlende Tagessummen vergangener Tage nach, neueste zuerst, höchstens [maxDays] pro Aufruf.
     * Zurück bis zum 1. Januar des Vorjahres (für den Vorjahresvergleich). Ein Tag = eine Anfrage
     * (Fenster 23:00–23:59, dort stehen die Tageszähler auf ihrem Endstand).
     * Liefert die API für ältere Tage keine Daten mehr, merkt sich die App die Grenze.
     */
    suspend fun backfillHistory(maxDays: Int = 20) {
        val plantId = store.plantId ?: return
        val today = java.time.LocalDate.now()
        val oldest = java.time.LocalDate.of(today.year - 1, 1, 1)
        val floor = history.floor
        val missing = generateSequence(today.minusDays(1)) { it.minusDays(1) }
            .takeWhile { !it.isBefore(oldest) && (floor == null || it.isAfter(floor)) }
            .filter { !history.has(it) }
            .take(maxDays).toList()
        if (missing.isEmpty()) return
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        val found = LinkedHashMap<java.time.LocalDate, de.isolarwidget.logic.DayEnergy>()
        var emptyRun = 0
        var errorRun = 0
        try {
            authed { api, bearer ->
                for (day in missing) {
                    val e = try {
                        val data = api.minuteData(store.credentials.secretKey, bearer, body {
                            putJsonArray("ps_id_list") { add(JsonPrimitive(plantId)) }
                            put("points", RealtimeParser.DAY_TOTAL_POINTS.joinToString(",") { "p$it" })
                            put("start_time_stamp", day.atTime(23, 0).format(fmt))
                            put("end_time_stamp", day.atTime(23, 59, 59).format(fmt))
                            put("minute_interval", "15")
                            put("is_get_point_dict", "0")
                        }).unwrap().resultData()
                        errorRun = 0
                        RealtimeParser.parseDayTotals(data)
                    } catch (ex: ApiException) {
                        // Zeitraum zu alt o. Ä.: nach drei Fehlern in Folge hier aufhören
                        if (++errorRun >= 3) { history.floor = day; break }
                        continue
                    }
                    found[day] = e
                    emptyRun = if (e.isEmpty) emptyRun + 1 else 0
                    // 14 leere Tage am Stück: hier fängt die Anlage an (oder die API hat nichts Älteres)
                    if (emptyRun >= 14) { history.floor = day; break }
                }
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            android.util.Log.w("PvRepository", "Historie nicht vollständig geladen", t)
        } finally {
            history.put(found)
        }
    }

    // ---------- Geräteebene (Netzleistung) ----------

    private data class Device(val psKey: String, val type: Int, val name: String)

    private suspend fun devices(api: IsolarApi, bearer: String, plantId: String): List<Device> {
        val data = api.deviceList(store.credentials.secretKey, bearer, body {
            put("ps_id", plantId); put("page", 1); put("size", 50)
        }).unwrap().resultData()
        return (data["pageList"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val key = o.str("ps_key") ?: return@mapNotNull null
            Device(key, o.str("device_type")?.toIntOrNull() ?: 0, o.str("device_name").orEmpty())
        }
    }

    /** Reihenfolge beim Suchen: Energiespeichersystem/Hybrid (14), Wechselrichter (1), Zähler (7), dann alle anderen. */
    private fun candidates(list: List<Device>): List<Device> =
        list.sortedBy { listOf(14, 1, 7).indexOf(it.type).let { i -> if (i < 0) 99 else i } }

    private fun pickDevice(list: List<Device>): Device? = candidates(list).firstOrNull()
    private suspend fun deviceRealtime(api: IsolarApi, bearer: String, d: Device, points: List<String>, dict: Boolean) =
        api.deviceRealtimeData(store.credentials.secretKey, bearer, body {
            put("device_type", d.type)
            putJsonArray("ps_key_list") { add(JsonPrimitive(d.psKey)) }
            putJsonArray("point_id_list") { points.forEach { add(JsonPrimitive(it)) } }
            if (dict) put("is_get_point_dict", "1")
        }).unwrap().resultData()

    /**
     * Netz- und Batterieleistung aus Gerätedaten; null-Werte, wenn nicht verfügbar.
     * Gemerkt wird nur ein Gerät, das wirklich Netzwerte (13149/13121) liefert. Liefert das gemerkte Gerät nichts mehr,
     * wird beim nächsten Abruf neu gesucht (früher blieb ein falsch gewähltes Gerät für immer hängen → „Netzwert fehlt“).
     */
    private suspend fun deviceData(api: IsolarApi, bearer: String, plantId: String): Pair<Double?, Double?> = runCatching {
        val cachedKey = store.deviceKey
        if (cachedKey != null) {
            val r = RealtimeParser.parseDevice(deviceRealtime(api, bearer, Device(cachedKey, store.deviceType, ""), RealtimeParser.DEVICE_POINTS, false))
            if (r.first != null) return@runCatching r
            store.deviceKey = null
        }
        var batteryOnly: Pair<Double?, Double?> = null to null
        for (d in candidates(devices(api, bearer, plantId))) {
            val r = runCatching { RealtimeParser.parseDevice(deviceRealtime(api, bearer, d, RealtimeParser.DEVICE_POINTS, false)) }
                .onFailure { if (it is AuthException) throw it }.getOrNull() ?: continue
            if (r.first != null) {
                store.deviceKey = d.psKey; store.deviceType = d.type
                return@runCatching r
            }
            if (batteryOnly.second == null && r.second != null) batteryOnly = r
        }
        batteryOnly
    }.onFailure { if (it is AuthException) throw it }.getOrElse { null to null }

    /**
     * Diagnose: fragt alle bekannten Messpunkte ab und liefert die, für die die Anlage Werte hat,
     * als lesbaren Text ("p83067 Name = 2450 W").
     */
    suspend fun diagnose(): String {
        val plantId = store.plantId ?: return "Keine Anlage ausgewählt"
        return runCatching {
            authed { api, bearer ->
                val data = api.realtimeData(store.credentials.secretKey, bearer, body {
                    putJsonArray("ps_id_list") { add(JsonPrimitive(plantId)) }
                    putJsonArray("point_id_list") { RealtimeParser.DIAGNOSTIC_POINTS.forEach { add(JsonPrimitive(it)) } }
                    put("is_get_point_dict", "1")
                }).unwrap().resultData()
                val dict = (data["point_dict"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                    .associateBy { it.str("point_id").orEmpty() }
                val entry = (data["device_point_list"] as? JsonArray)?.firstOrNull() as? JsonObject
                    ?: return@authed "Keine Daten"
                val point = (entry["device_point"] as? JsonObject) ?: entry
                point.keys.filter { it.startsWith("p") && it.drop(1).all(Char::isDigit) }.sorted()
                    .mapNotNull { k ->
                        val v = point.str(k)?.takeIf { it.isNotBlank() && it != "--" } ?: return@mapNotNull null
                        val d = dict[k.drop(1)]
                        "$k ${d?.str("point_name").orEmpty()} = $v ${d?.str("point_unit").orEmpty()}".trim()
                    }.joinToString("\n").ifEmpty { "Keine Messpunkte mit Werten" }
                    .plus("\n\nNetzwert zuletzt aus: $lastSource")
                    .plus("\n\n" + diagnoseDevices(api, bearer, plantId))
            }
        }.getOrElse { describe(it) }
    }

    private suspend fun diagnoseDevices(api: IsolarApi, bearer: String, plantId: String): String = runCatching {
        val list = devices(api, bearer, plantId)
        val header = "Geräte:\n" + list.joinToString("\n") { "typ ${it.type} ${it.name} (${it.psKey})" }
        val parts = candidates(list).take(4).map { d ->
            runCatching {
                val point = RealtimeParser.deviceMap(deviceRealtime(api, bearer, d, RealtimeParser.DEVICE_POINTS, true))
                val values = point?.keys?.filter { it.startsWith("p") && it.drop(1).all(Char::isDigit) }?.sorted()
                    ?.joinToString("\n") { "$it = ${point.str(it)}" }.orEmpty().ifEmpty { "keine Werte" }
                "Gerät typ ${d.type}:\n$values"
            }.getOrElse { "Gerät typ ${d.type}: ${describe(it)}" }
        }
        (listOf(header) + parts).joinToString("\n\n")
    }.getOrElse { "Geräte: ${describe(it)}" }

    /** Führt einen Aufruf aus; bei Auth-Fehler genau einmal Token erneuern und wiederholen. */
    private suspend fun <T> authed(block: suspend (IsolarApi, String) -> T): T {
        val api = ApiClient.forRegion(store.credentials.region)
        val token = tokens.validAccessToken()
        return try {
            block(api, "Bearer $token")
        } catch (e: AuthException) {
            val fresh = tokens.forceRefresh(token)
            block(api, "Bearer $fresh")
        }
    }

    private fun body(extra: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
        put("appkey", store.credentials.appKey)
        put("lang", "_de_DE")
        extra()
    }

    // ---------- Live-Prüfung (nur lesen, ändert nichts am Cache) ----------

    /**
     * Holt alles frisch von iSolarCloud und schreibt es als Text: Anlagen-Messpunkte mit Name/Einheit, alle Geräte mit
     * ihren Live-Messpunkten, die Tageszähler der letzten 40 min (daraus rechnet die App den Netzwert, wenn kein
     * Live-Wert kommt) und das Ergebnis dieser Rechnung. Speichert nichts, Widget bleibt unverändert.
     */
    suspend fun liveCheck(): Result<Pair<LiveFresh, String>> {
        val plantId = store.plantId ?: return Result.failure(IllegalStateException("Keine Anlage ausgewählt"))
        return runCatching {
            authed { api, bearer ->
                val out = StringBuilder()
                val atMs = System.currentTimeMillis()
                // 1. Anlage
                val data = api.realtimeData(store.credentials.secretKey, bearer, body {
                    putJsonArray("ps_id_list") { add(JsonPrimitive(plantId)) }
                    putJsonArray("point_id_list") { RealtimeParser.DIAGNOSTIC_POINTS.forEach { add(JsonPrimitive(it)) } }
                    put("is_get_point_dict", "1")
                }).unwrap().resultData()
                val values = runCatching { RealtimeParser.parse(data, plantId, false) }.getOrNull()
                out.append("== Anlage (frisch von iSolarCloud) ==\n")
                out.append(pointLines(data).ifEmpty { "keine Messpunkte mit Werten" }).append("\n")

                // 2. Geräte
                out.append("\n== Geräte ==\n")
                val list = runCatching { devices(api, bearer, plantId) }
                    .onFailure { if (it is AuthException) throw it }
                    .getOrElse { out.append("Geräteliste: ${describe(it)}\n"); emptyList() }
                if (list.isEmpty()) out.append("keine Geräte geliefert\n")
                for (d in candidates(list)) {
                    out.append("\nGerät typ ${d.type} ${d.name} (${d.psKey})\n")
                    val lines = devicePointIds(d.type).chunked(50).map { chunk ->
                        runCatching { pointLines(deviceRealtime(api, bearer, d, chunk, true)) }
                            .onFailure { if (it is AuthException) throw it }
                            .getOrElse { "Fehler: ${describe(it)}" }
                    }.filter { it.isNotBlank() }
                    out.append(lines.joinToString("\n").ifEmpty { "keine Werte" }).append("\n")
                }
                val (devGrid, devBatt) = deviceData(api, bearer, plantId)

                // 3. Tageszähler (Minutendaten)
                out.append("\n== Tageszähler letzte 40 min (Wh) ==\n")
                out.append("Uhrzeit   Bezug(83102) Einsp.(83072) Laden(83322) Entl.(83323)\n")
                val frames = runCatching { counterFrameList(api, bearer, plantId) }
                    .onFailure { if (it is AuthException) throw it }
                    .getOrElse { out.append("Fehler: ${describe(it)}\n"); emptyList() }
                val tf = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
                fun wh(k: Double?) = k?.let { Math.round(it * 1000).toString() } ?: "–"
                frames.sortedBy { it.ms }.forEach { f ->
                    val t = java.time.Instant.ofEpochMilli(f.ms).atZone(java.time.ZoneId.systemDefault()).format(tf)
                    out.append("$t  ${wh(f.buy).padStart(10)} ${wh(f.feed).padStart(12)} ${wh(f.charge).padStart(12)} ${wh(f.discharge).padStart(12)}\n")
                }
                if (frames.isEmpty()) out.append("keine Minutendaten\n")
                val rate = CounterRate.fromFrames(frames)

                // 4. Rechenweg
                fun w(x: Double?) = x?.let { "${Math.round(it)} W" } ?: "–"
                out.append("\n== Rechenweg der App (frisch) ==\n")
                out.append("Netz live Anlage (83549/83328): ${w(values?.gridPowerW)}\n")
                out.append("Netz live Gerät (13149 − 13121): ${w(devGrid)}\n")
                out.append("Netz aus Tageszählern (Ø zwischen erstem und letztem Zählerstand): ${w(rate.gridW)}\n")
                out.append("Akku live Gerät (13126 − 13150): ${w(devBatt)}\n")
                out.append("Akku aus Tageszählern: ${w(rate.batteryW)}\n")
                val pv = values?.pvPowerW; val load = values?.loadPowerW
                out.append("PV live: ${w(pv)}   Haus live: ${w(load)}\n")
                if (pv != null && load != null) out.append("Zum Vergleich PV − Haus: ${w(pv - load)} (+ = Überschuss, ohne Akku)\n")
                val used = values?.gridPowerW ?: devGrid
                out.append("→ Die App nimmt: ").append(when {
                    used != null -> "Live-Wert ${w(used)}"
                    rate.gridW != null -> "Tageszähler-Mittel ${w(rate.gridW)} (kein Live-Wert vorhanden)"
                    else -> "nichts (Netzwert fehlt)"
                }).append(if (store.invertGridSign) ", Vorzeichen umgekehrt" else "").append("\n")
                val live = used?.let { if (store.invertGridSign) -it else it }
                LiveFresh(
                    atMs = atMs, pvW = pv, loadW = load, socPct = values?.batterySocPct, gridW = live,
                    batteryW = devBatt ?: rate.batteryW, batteryLive = devBatt != null, points = mainPoints(data),
                ) to out.toString()
            }
        }.recoverCatching { if (it is kotlinx.coroutines.CancellationException) throw it else throw IllegalStateException(describe(it)) }
    }

    /** Die fünf Messpunkte, auf die es beim Vergleich ankommt; fehlende bleiben sichtbar. */
    private fun mainPoints(data: JsonObject): List<RawPoint> {
        val point = RealtimeParser.deviceMap(data)
        return listOf(
            Triple("83033", "PV-Leistung", "W"), Triple("83106", "Hausverbrauch", "W"), Triple("83549", "Netzleistung", "W"),
            Triple("83102", "Netzbezug heute", "Wh"), Triple("83072", "Einspeisung heute", "Wh"),
        ).map { (id, name, unit) ->
            val n = point?.str("p$id")?.trim()?.toDoubleOrNull()
            RawPoint(id, name, n?.let { String.format(java.util.Locale.GERMANY, "%,.0f %s", it, unit) })
        }
    }

    /** „p13149 Name = 0 W“ je Messpunkt mit Wert; Namen/Einheiten aus point_dict. */
    private fun pointLines(data: JsonObject): String {
        val dict = (data["point_dict"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .associateBy { it.str("point_id").orEmpty() }
        val point = RealtimeParser.deviceMap(data) ?: return ""
        return point.keys.filter { it.startsWith("p") && it.drop(1).all(Char::isDigit) }
            .sortedBy { it.drop(1).toIntOrNull() ?: 0 }
            .mapNotNull { k ->
                val v = point.str(k)?.takeIf { it.isNotBlank() && it != "--" } ?: return@mapNotNull null
                val d = dict[k.drop(1)]
                "$k ${d?.str("point_name").orEmpty()} = $v ${d?.str("point_unit").orEmpty()}".trim()
            }.joinToString("\n")
    }

    /** Messpunkte, die je Gerätetyp abgefragt werden (bekannte Bereiche; die Cloud liefert nur vorhandene). */
    private fun devicePointIds(type: Int): List<String> = when (type) {
        14 -> (13001..13160).map { it.toString() }             // Energiespeichersystem / Hybrid-WR
        7 -> (8001..8080).map { it.toString() }                // Zähler
        1 -> (1..120).map { it.toString() }                    // Wechselrichter
        else -> RealtimeParser.DEVICE_POINTS
    }.distinct()

    private suspend fun counterFrameList(api: IsolarApi, bearer: String, plantId: String): List<CounterRate.Companion.Frame> {
        val now = java.time.LocalDateTime.now()
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        // nicht über Mitternacht zurück, dort springen die Tageszähler auf 0
        val start = maxOf(now.minusMinutes(40), now.toLocalDate().atStartOfDay())
        val data = api.minuteData(store.credentials.secretKey, bearer, body {
            putJsonArray("ps_id_list") { add(JsonPrimitive(plantId)) }
            put("points", RealtimeParser.COUNTER_POINTS.joinToString(",") { "p$it" })
            put("start_time_stamp", start.format(fmt))
            put("end_time_stamp", now.format(fmt))
            put("minute_interval", "5")
            put("is_get_point_dict", "0")
        }).unwrap().resultData()
        return RealtimeParser.parseCounterFrames(data)
    }

    private fun describe(t: Throwable): String = when (t) {
        is AuthException -> "Anmeldung: ${t.message}"
        is IOException -> "Keine Verbindung"
        is SerializationException -> "Unerwartete Antwort"
        is ApiException -> "API: ${t.message}"
        else -> t.message ?: t.javaClass.simpleName
    }

    companion object {
        @Volatile private var instance: PvRepository? = null
        fun get(context: Context): PvRepository =
            instance ?: synchronized(this) {
                instance ?: PvRepository(context.applicationContext).also { instance = it }
            }
    }
}

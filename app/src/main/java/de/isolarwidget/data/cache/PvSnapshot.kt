package de.isolarwidget.data.cache

enum class SyncStatus { OK, STALE, ERROR }

/** Werte, wie sie die API für eine Anlage liefert (null = Messpunkt nicht vorhanden). */
data class PvValues(
    val pvPowerW: Double?,
    val batterySocPct: Double?,
    /** Positiv = Netzbezug, negativ = Einspeisung. */
    val gridPowerW: Double?,
    val dailyYieldKwh: Double?,
    /** Batterieleistung (W): + laden, − entladen. */
    val batteryPowerW: Double? = null,
    /** Aktuelle Hauslast (W). */
    val loadPowerW: Double? = null,
    /** Tageswerte in kWh. */
    val consumptionTodayKwh: Double? = null,
    val gridBuyTodayKwh: Double? = null,
    val feedInTodayKwh: Double? = null,
    val batteryChargeTodayKwh: Double? = null,
    val batteryDischargeTodayKwh: Double? = null,
    /** true = Batterieleistung aus Gerätedaten gemessen, false = nur aus PV/Netz/Haus zurückgerechnet. */
    val batteryMeasured: Boolean = true,
    /** Wann sich die Tageszähler (Bezug/Einspeisung/Akku) zuletzt bewegt haben (ms); Basis für [de.isolarwidget.logic.CounterRate]. */
    val countersAtMs: Long? = null,
    /** true = Netzwert stammt aus den Tageszählern (mittlere Leistung), nicht aus einer Momentanmessung. */
    val gridFromCounters: Boolean = false,
    /** Zeitraum und Zählerzuwachs hinter einem Netzwert aus den Tageszählern (Klartext für die Live-Prüfung). */
    val gridBasis: String? = null,
)

/**
 * Tagesverlauf in 15-Minuten-Slots (96 pro Tag), Werte in W, null = keine Daten.
 * @param date ISO-Datum (yyyy-MM-dd), damit gestrige Kurven nach Mitternacht nicht angezeigt werden.
 */
data class DayCurve(val date: String, val pv: List<Float?>, val load: List<Float?>) {
    companion object {
        const val SLOTS = 96
        val EMPTY = DayCurve("", List(SLOTS) { null }, List(SLOTS) { null })
    }
}

/** Gesamter Cache-Inhalt, den Widget und App lesen. */
data class PvSnapshot(
    val values: PvValues?,
    val lastUpdatedEpochMs: Long?,
    val lastAttemptEpochMs: Long?,
    val status: SyncStatus,
    val message: String?,
    val syncing: Boolean,
    val curve: DayCurve = DayCurve.EMPTY,
) {
    /** Auch ohne Fehler gilt ein Stand als veraltet, wenn er zu alt ist. */
    fun isOutdated(now: Long = System.currentTimeMillis()): Boolean =
        status != SyncStatus.OK || lastUpdatedEpochMs == null || now - lastUpdatedEpochMs > MAX_AGE_MS

    companion object {
        const val MAX_AGE_MS = 90 * 60 * 1000L
        val EMPTY = PvSnapshot(null, null, null, SyncStatus.ERROR, "Noch keine Daten", false)
    }
}

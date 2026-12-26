package de.isolarwidget.auto

import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.SyncStatus
import de.isolarwidget.ui.Format

/**
 * Inhalt und Takt der Auto-Ansicht, ohne Android.
 *
 * Android Auto erlaubt nur wenige neue Ansichten hintereinander. Als bloße Auffrischung zählt eine Kachel-Ansicht nur, wenn
 * Titel, Anzahl und Überschriften der Kacheln gleich bleiben. Deshalb stehen alle wechselnden Werte ausschließlich in [Tile.text].
 */
object CarView {
    const val TITLE = "PV Control"
    private const val LIVE_MS = 60_000L
    private const val RETRY_MS = 2 * 60_000L
    private const val CLOUD_MS = 5 * 60_000L

    enum class Kind(val title: String) {
        PV("PV-Leistung"), HAUS("Hausverbrauch"), AKKU("Akku"), NETZ("Netz"),
        ERTRAG("Ertrag heute"), VERBRAUCH("Verbrauch heute"), NETZ_HEUTE("Netz heute"), STAND("Stand"),
    }

    data class Tile(val kind: Kind, val text: String)

    fun tiles(s: PvSnapshot, now: Long = System.currentTimeMillis()): List<Tile> {
        val v = s.values
        return Kind.entries.map { k ->
            Tile(k, when (k) {
                Kind.PV -> Format.powerShort(v?.pvPowerW)
                Kind.HAUS -> Format.powerShort(v?.loadPowerW)
                Kind.AKKU -> Format.percent(v?.batterySocPct) + battery(v?.batteryPowerW)
                Kind.NETZ -> grid(v?.gridPowerW)
                Kind.ERTRAG -> "${Format.number(v?.dailyYieldKwh)} kWh"
                Kind.VERBRAUCH -> "${Format.number(v?.consumptionTodayKwh)} kWh"
                Kind.NETZ_HEUTE -> "↑ ${Format.number(v?.feedInTodayKwh)} · ↓ ${Format.number(v?.gridBuyTodayKwh)} kWh"
                Kind.STAND -> stand(s, now)
            })
        }
    }

    private fun battery(w: Double?): String = when {
        w == null -> ""
        w > 20 -> " · lädt ${Format.powerShort(w)}"
        w < -20 -> " · entlädt ${Format.powerShort(-w)}"
        else -> ""
    }

    private fun grid(w: Double?): String = when {
        w == null -> "–"
        w < 0 -> "Einspeisung ${Format.powerShort(-w)}"
        w > 0 -> "Bezug ${Format.powerShort(w)}"
        else -> "0 W"
    }

    /** „Live 14:52“ (vom Modul), „Cloud 14:45“ (Messzeit), „Abruf 14:49“ (Messzeit unbekannt), „veraltet · 14:45“. */
    fun stand(s: PvSnapshot, now: Long = System.currentTimeMillis()): String {
        val measured = s.values?.measuredAtMs
        val time = Format.time(measured ?: s.lastUpdatedEpochMs)
        return when {
            s.isOutdated(now) -> "veraltet · $time"
            s.values?.fromHome == true -> "Live $time"
            measured != null -> "Cloud $time"
            else -> "Abruf $time"
        }
    }

    fun emptyText(s: PvSnapshot?, configured: Boolean): String = when {
        !configured -> "Noch keine Daten. Bitte PV Control am Handy einrichten."
        s == null || s.lastAttemptEpochMs == null || s.syncing -> "Lade Werte…"
        else -> "Keine Werte: ${s.message ?: "Abruf fehlgeschlagen"}"
    }

    /**
     * Wartezeit bis zum nächsten Abruf, 0 = sofort. Direkt vom Modul jede Minute, aus iSolarCloud alle 5 min (öfter gibt es dort
     * nichts Neues), nach einem Fehler nach 2 min. Beim Öffnen ([opening]) reichen schon Werte, die älter als 1 min sind.
     */
    fun waitMs(s: PvSnapshot, now: Long, opening: Boolean = false): Long {
        val every = when {
            opening -> LIVE_MS
            s.status != SyncStatus.OK -> RETRY_MS
            s.values?.fromHome == true -> LIVE_MS
            else -> CLOUD_MS
        }
        val age = now - (s.lastAttemptEpochMs ?: return 0L)
        // Handy-Uhr zurückgestellt: nicht bis in die alte Zukunft warten
        return if (age < 0) 0L else (every - age).coerceAtLeast(0L)
    }
}

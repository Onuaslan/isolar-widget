package de.isolarwidget.data.history

import android.content.Context
import de.isolarwidget.logic.DayEnergy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.LocalDate

/**
 * Tageswerte vergangener Tage (Ertrag, Verbrauch, Einspeisung, Netzbezug) als kleine CSV-Datei.
 * Vergangene Tage ändern sich nicht mehr, daher wird jeder Tag nur einmal von der API geholt.
 * Tage ohne Daten werden als leer vermerkt, damit sie nicht immer wieder abgefragt werden.
 */
class HistoryStore private constructor(context: Context) {
    private val file = File(context.filesDir, "history.csv")
    private val metaFile = File(context.filesDir, "history_meta.txt")
    private val _days = MutableStateFlow(load())
    val days: StateFlow<Map<LocalDate, DayEnergy>> = _days.asStateFlow()

    /** Ältestes Datum, ab dem die API keine Daten mehr liefert (Nachladen hört dort auf). */
    var floor: LocalDate?
        get() = runCatching { LocalDate.parse(metaFile.readText().trim()) }.getOrNull()
        set(v) { if (v == null) metaFile.delete() else metaFile.writeText(v.toString()) }

    fun has(day: LocalDate) = _days.value.containsKey(day)

    @Synchronized
    fun put(entries: Map<LocalDate, DayEnergy>) {
        if (entries.isEmpty()) return
        val merged = _days.value + entries
        file.writeText(merged.toSortedMap().entries.joinToString("\n") { (d, e) ->
            listOf(d.toString(), e.yieldKwh, e.consumptionKwh, e.feedInKwh, e.gridBuyKwh)
                .joinToString(",") { it?.toString().orEmpty() }
        })
        _days.value = merged
    }

    @Synchronized
    fun clear() {
        file.delete(); metaFile.delete(); _days.value = emptyMap()
    }

    private fun load(): Map<LocalDate, DayEnergy> = runCatching {
        if (!file.exists()) return emptyMap()
        file.readLines().mapNotNull { line ->
            val f = line.split(",")
            if (f.size < 5) return@mapNotNull null
            val d = runCatching { LocalDate.parse(f[0]) }.getOrNull() ?: return@mapNotNull null
            d to DayEnergy(f[1].toDoubleOrNull(), f[2].toDoubleOrNull(), f[3].toDoubleOrNull(), f[4].toDoubleOrNull())
        }.toMap()
    }.getOrDefault(emptyMap())

    companion object {
        @Volatile private var instance: HistoryStore? = null
        fun get(context: Context): HistoryStore = instance ?: synchronized(this) {
            instance ?: HistoryStore(context.applicationContext).also { instance = it }
        }
    }
}

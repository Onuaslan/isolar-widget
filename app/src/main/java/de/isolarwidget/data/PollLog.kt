package de.isolarwidget.data

import android.content.Context
import de.isolarwidget.logic.LiveCompare
import de.isolarwidget.ui.Format
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Protokoll der letzten Abrufe: womit der Netzwert im Widget gerechnet wurde. So lässt sich eine falsche Anzeige
 * auch dann noch nachvollziehen, wenn der nächste Abruf die Werte schon überschrieben hat. Bleibt auf dem Handy.
 */
class PollLog(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("poll_log", Context.MODE_PRIVATE)

    @Synchronized fun add(atMs: Long, line: String) {
        val time = SimpleDateFormat("dd.MM. HH:mm:ss", Locale.GERMANY).format(Date(atMs))
        val entries = (listOf("$time  $line") + entries()).take(MAX)
        prefs.edit().putString(KEY, entries.joinToString(SEPARATOR)).apply()
    }

    /** Neueste zuerst. */
    fun entries(): List<String> = prefs.getString(KEY, null)?.split(SEPARATOR).orEmpty()

    fun clear() = prefs.edit().clear().apply()

    companion object {
        const val MAX = 24
        private const val KEY = "entries"
        private const val SEPARATOR = "\u001E"

        fun line(pvW: Double?, loadW: Double?, batteryW: Double?, gridW: Double?, measured: Boolean, raw: String): String =
            "PV ${Format.power(pvW)} · Haus ${Format.power(loadW)} · Akku ${LiveCompare.batteryText(batteryW)} → Netz " +
                (if (gridW == null) "fehlt" else LiveCompare.gridText(gridW) + if (measured) " (gemessen)" else " (berechnet)") + "\n  $raw"
    }
}

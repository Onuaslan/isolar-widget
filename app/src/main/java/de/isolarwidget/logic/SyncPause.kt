package de.isolarwidget.logic

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Zeitraum am Tag, in dem keine neuen Werte ankamen (z. B. weil das Handy die App gebremst hat). */
data class SyncPause(val fromMs: Long, val toMs: Long) {
    fun encode() = "$fromMs;$toMs"

    /** „Keine Werte von 10:40 bis 12:05“; null, wenn die Pause nicht heute war. */
    fun text(nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String? {
        val from = Instant.ofEpochMilli(fromMs).atZone(zone)
        val to = Instant.ofEpochMilli(toMs).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        if (to.toLocalDate() != today) return null
        val start = if (from.toLocalDate() == today) from.format(TIME) else from.format(DATE_TIME)
        return "Keine Werte von $start bis ${to.format(TIME)}"
    }

    companion object {
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
        private val DATE_TIME = DateTimeFormatter.ofPattern("dd.MM. HH:mm")

        /** Nachts wird absichtlich selten abgerufen, und Überschuss gibt es dann nicht: zählt erst ab dieser Zeit. */
        private val DAY_START: LocalTime = LocalTime.of(6, 0)

        /** Ab so vielen Minuten ohne Werte ist es eine Pause; [generating] = beim letzten Abruf wurde Strom erzeugt (5-Minuten-Takt). */
        fun limitMin(liveMode: Boolean, generating: Boolean) = if (liveMode && generating) 20L else 35L

        /** Pause zwischen dem letzten erfolgreichen Abruf und jetzt, sonst null. */
        fun between(
            lastOkMs: Long?, nowMs: Long, liveMode: Boolean, generating: Boolean, zone: ZoneId = ZoneId.systemDefault(),
        ): SyncPause? {
            if (lastOkMs == null) return null
            val dayStart = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().atTime(DAY_START).atZone(zone).toInstant().toEpochMilli()
            val counted = nowMs - maxOf(lastOkMs, dayStart)
            return if (counted >= limitMin(liveMode, generating) * 60_000L) SyncPause(lastOkMs, nowMs) else null
        }

        fun decode(s: String): SyncPause? {
            val f = s.split(";")
            if (f.size != 2) return null
            return SyncPause(f[0].toLongOrNull() ?: return null, f[1].toLongOrNull() ?: return null)
        }
    }
}

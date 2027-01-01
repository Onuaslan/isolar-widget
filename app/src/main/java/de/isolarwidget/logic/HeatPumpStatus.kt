package de.isolarwidget.logic

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Ergebnis der letzten Prüfung, ob WP Control das Signal bekommt. [failed] = Abruf fehlgeschlagen, keine Werte. */
data class HeatPumpCheck(
    val atMs: Long,
    val surplusW: Double?,
    val socPct: Double?,
    val minSurplusW: Int,
    val sent: Boolean,
    val failed: Boolean = false,
) {
    fun encode() = listOf(atMs, surplusW ?: "", socPct ?: "", minSurplusW, sent, failed).joinToString(";")

    companion object {
        fun decode(s: String): HeatPumpCheck? {
            val f = s.split(";")
            if (f.size != 6) return null
            return HeatPumpCheck(f[0].toLongOrNull() ?: return null, f[1].toDoubleOrNull(), f[2].toDoubleOrNull(),
                f[3].toIntOrNull() ?: return null, f[4] == "true", f[5] == "true")
        }
    }
}

/** Text für das Statusfeld in der Karte „WP Control“: gesendet, oder woran es liegt. */
data class HeatPumpStatus(val kind: Kind, val title: String, val lines: List<String>) {
    enum class Kind { SENT, BLOCKED, NEUTRAL }

    companion object {
        fun of(
            enabled: Boolean, installed: Boolean, check: HeatPumpCheck?, lastSentMs: Long?,
            nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
        ): HeatPumpStatus {
            if (!enabled) return HeatPumpStatus(Kind.NEUTRAL, "Senden ist ausgeschaltet", listOf("PV Control schickt nichts"))
            if (!installed) return HeatPumpStatus(Kind.BLOCKED, "WP Control ist nicht installiert", listOf("Signal kann nicht ankommen"))
            if (check == null) return HeatPumpStatus(Kind.NEUTRAL, "Noch nicht geprüft", listOf("Wird beim nächsten Abruf geprüft"))

            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
            fun time(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).format(if (day(ms) == today) TIME else DATE_TIME)
            val surplus = check.surplusW?.let { watts(it.coerceAtLeast(0.0)) }
            val soc = check.socPct?.let { "Akku ${it.toInt()} %" }

            if (check.sent) return HeatPumpStatus(Kind.SENT, "Signal gesendet um ${time(check.atMs)}", listOf("Überschuss $surplus, $soc"))

            val stand = "Stand ${time(check.atMs)}, " +
                if (lastSentMs != null && day(lastSentMs) == today) "zuletzt gesendet ${time(lastSentMs)}" else "heute noch nichts gesendet"
            fun blocked(reason: String, detail: String) = HeatPumpStatus(Kind.BLOCKED, "Nicht gesendet: $reason", listOf(detail, stand))
            val missing = "iSolarCloud hat keinen Wert geliefert"
            return when {
                check.failed -> blocked("Abruf fehlgeschlagen", "Nächster Versuch beim nächsten Abruf")
                surplus == null -> blocked("Netzwert fehlt", missing)
                soc == null -> blocked("Akkustand fehlt", missing)
                !HeatPumpGate.enoughSurplus(check.surplusW, check.minSurplusW) ->
                    blocked("zu wenig Überschuss", "$surplus von ${watts(check.minSurplusW.toDouble())}, $soc")
                check.socPct < HeatPumpGate.MIN_SOC_PCT -> blocked("Akku unter ${HeatPumpGate.MIN_SOC_PCT.toInt()} %", "$soc, Überschuss $surplus")
                // Werte passten, aber WP Control war bei der Prüfung noch nicht installiert
                else -> blocked("WP Control fehlte", "Nächster Versuch beim nächsten Abruf")
            }
        }

        private fun watts(w: Double) = String.format(Locale.GERMANY, "%,d W", w.roundToInt())
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
        private val DATE_TIME = DateTimeFormatter.ofPattern("dd.MM. HH:mm")
    }
}

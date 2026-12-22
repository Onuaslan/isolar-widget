package de.isolarwidget.logic

import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.ui.Format

/*
 * Livetest für WP Control: Testwerte, Antworten und Texte. Reine Logik ohne Android, fasst Cache und echte Werte nie an.
 */

/** Testwerte in W bzw. %. Netz: + Bezug / − Einspeisung, Akku: + laden / − entladen (wie bei den echten Werten). */
data class WpTestValues(val gridW: Int, val batteryW: Int, val pvW: Int, val socPct: Int) {
    fun toPvValues() = PvValues(
        pvPowerW = pvW.toDouble(), batterySocPct = socPct.toDouble(), gridPowerW = gridW.toDouble(), dailyYieldKwh = null,
        batteryPowerW = batteryW.toDouble(),
    )
}

/** [NO_REPLY] = zugestellt, aber keine Antwort. [NOT_SUPPORTED] = WP Control ohne „Nur prüfen“. */
enum class WpOutcome { START, STOP, ABANDON, NOTHING, ERROR, NO_REPLY, NOT_SUPPORTED, NOT_INSTALLED }

/** Antwort einer WP-Control-Variante; [variant] nur gesetzt, wenn mehrere installiert sind. */
data class WpAnswer(val outcome: WpOutcome, val reason: String? = null, val tookMs: Long? = null, val variant: String? = null)

/** Ein gesendeter Test. [answers] null = wartet noch auf Antwort. */
data class WpTestRun(val atMs: Long, val values: WpTestValues, val dryRun: Boolean, val answers: List<WpAnswer>? = null)

object WpTest {
    val PRESETS: List<Pair<String, WpTestValues>> = listOf(
        "Überschuss 1.500 W" to WpTestValues(-1500, 0, 2500, 80),
        "Überschuss 3.000 W" to WpTestValues(-3000, 0, 4000, 80),
        "Bezug 500 W" to WpTestValues(500, 0, 300, 80),
        "Ausgeglichen" to WpTestValues(0, 0, 800, 80),
    )

    fun outcomeOf(code: String?): WpOutcome = when (code) {
        "start" -> WpOutcome.START
        "stop" -> WpOutcome.STOP
        "abandon" -> WpOutcome.ABANDON
        "nothing" -> WpOutcome.NOTHING
        else -> WpOutcome.ERROR
    }

    fun gridLabel(w: Int) = when { w < 0 -> "${watt(-w)} Einspeisung"; w > 0 -> "${watt(w)} Bezug"; else -> "0 W" }
    fun batteryLabel(w: Int) = when { w < 0 -> "${watt(-w)} entladen"; w > 0 -> "${watt(w)} laden"; else -> "0 W" }
    fun watt(w: Int) = String.format(java.util.Locale.GERMANY, "%,d W", w)

    /** Ergebnis in einem Satz. Beim Prüfen „Würde …“, beim echten Test, was wirklich passiert ist. */
    fun headline(o: WpOutcome, dryRun: Boolean): String = when (o) {
        WpOutcome.START -> if (dryRun) "Würde Warmwasser einschalten" else "Warmwasser eingeschaltet"
        WpOutcome.STOP -> if (dryRun) "Würde zurückschalten" else "Zurückgeschaltet"
        WpOutcome.ABANDON -> if (dryRun) "Würde die Automatik beenden" else "Automatik beendet"
        WpOutcome.NOTHING -> if (dryRun) "Würde nichts schalten" else "Nichts geschaltet"
        WpOutcome.ERROR -> "Fehler in WP Control"
        WpOutcome.NO_REPLY -> "Keine Antwort von WP Control"
        WpOutcome.NOT_SUPPORTED -> "WP Control ist zu alt"
        WpOutcome.NOT_INSTALLED -> "WP Control ist nicht installiert"
    }

    fun hint(o: WpOutcome): String? = when (o) {
        WpOutcome.NO_REPLY -> "Entweder ist WP Control zu alt für eine Antwort, oder das Handy hat die App am Start gehindert. " +
            "WP Control einmal öffnen und nochmal senden."
        WpOutcome.NOT_SUPPORTED -> "„Nur prüfen“ braucht die neue WP-Control-Version. Es wurde nichts gesendet."
        else -> null
    }

    fun answered(o: WpOutcome) = o !in setOf(WpOutcome.NO_REPLY, WpOutcome.NOT_SUPPORTED, WpOutcome.NOT_INSTALLED)

    fun shareText(runs: List<WpTestRun>): String = "Livetest WP Control · PV Control ${Format.appVersion}\n" + runs.joinToString("\n") { r ->
        val v = r.values
        "${Format.time(r.atMs)} ${if (r.dryRun) "nur geprüft" else "ECHT gesendet"} · Netz ${gridLabel(v.gridW)}, Akku ${batteryLabel(v.batteryW)}, " +
            "PV ${watt(v.pvW)}, Ladestand ${v.socPct} % → " + (r.answers?.joinToString("; ") { a ->
                listOfNotNull(a.variant, headline(a.outcome, r.dryRun), a.reason, a.tookMs?.let { "$it ms" }).joinToString(", ")
            } ?: "wartet")
    }
}

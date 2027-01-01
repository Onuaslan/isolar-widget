package de.isolarwidget.logic

import java.time.LocalDateTime

/** Einstellungen für die Hinweise (Schwellen wie in der App einstellbar). */
data class NotifyConfig(
    val full: Boolean = true, val fullSoc: Int = 100,
    val low: Boolean = true, val lowSoc: Int = 15,
    val surplus: Boolean = true, val surplusW: Int = 2000, val surplusMinutes: Int = 10,
    val quietHours: Boolean = true,
)

/** Was schon gemeldet wurde (damit höchstens einmal pro Ereignis und Tag gemeldet wird). */
data class NotifyState(
    val fullDate: String? = null, val fullActive: Boolean = false,
    val lowDate: String? = null, val lowActive: Boolean = false,
    val surplusDate: String? = null, val surplusActive: Boolean = false,
    val surplusSuppressedDate: String? = null,
    /** Seit wann der Überschuss über der Schwelle liegt (ms), null = gerade nicht. */
    val surplusSinceMs: Long? = null,
)

sealed interface NotifyAction {
    data class PostFull(val soc: Double, val feedInW: Double?) : NotifyAction
    data class PostLow(val soc: Double) : NotifyAction
    /** [update] = Hinweis ist schon sichtbar, nur Wert aktualisieren (ohne Ton). */
    data class PostSurplus(val surplusW: Double, val soc: Double?, val update: Boolean) : NotifyAction
    data object CancelFull : NotifyAction
    data object CancelLow : NotifyAction
    data object CancelSurplus : NotifyAction
}

object NotifyRules {
    /** Nachtruhe 22–7 Uhr. */
    fun isQuiet(now: LocalDateTime, cfg: NotifyConfig) = cfg.quietHours && (now.hour >= 22 || now.hour < 7)

    /**
     * Entscheidet nach jedem Abruf, welche Hinweise gezeigt, aktualisiert oder entfernt werden.
     * Hinweise räumen sich selbst weg, sobald der Anlass beim nächsten Abruf vorbei ist.
     */
    fun evaluate(
        soc: Double?, surplusW: Double?, feedInW: Double?,
        cfg: NotifyConfig, state: NotifyState, now: LocalDateTime, nowMs: Long,
    ): Pair<NotifyState, List<NotifyAction>> {
        val today = now.toLocalDate().toString()
        val quiet = isQuiet(now, cfg)
        val actions = mutableListOf<NotifyAction>()
        var s = state

        // Akku voll
        if (s.fullActive && (!cfg.full || soc == null || soc < cfg.fullSoc - 5)) {
            actions += NotifyAction.CancelFull; s = s.copy(fullActive = false)
        } else if (cfg.full && soc != null && soc >= cfg.fullSoc && s.fullDate != today && !quiet) {
            actions += NotifyAction.PostFull(soc, feedInW); s = s.copy(fullDate = today, fullActive = true)
        }

        // Akku fast leer
        if (s.lowActive && (!cfg.low || soc == null || soc > cfg.lowSoc + 5)) {
            actions += NotifyAction.CancelLow; s = s.copy(lowActive = false)
        } else if (cfg.low && soc != null && soc < cfg.lowSoc && s.lowDate != today && !quiet) {
            actions += NotifyAction.PostLow(soc); s = s.copy(lowDate = today, lowActive = true)
        }

        // Viel Überschuss: erst melden, wenn er die eingestellte Zeit (über mindestens zwei Abrufe) anhält
        val over = surplusW != null && surplusW >= cfg.surplusW
        val gone = surplusW == null || surplusW < cfg.surplusW * 0.75
        if (over) {
            val since = s.surplusSinceMs ?: nowMs
            s = s.copy(surplusSinceMs = since)
            val heldLongEnough = since < nowMs && nowMs - since >= cfg.surplusMinutes * 60_000L - 60_000L
            if (!cfg.surplus) {
                if (s.surplusActive) { actions += NotifyAction.CancelSurplus; s = s.copy(surplusActive = false) }
            } else if (s.surplusActive) {
                actions += NotifyAction.PostSurplus(surplusW!!, soc, update = true)
            } else if (heldLongEnough && s.surplusDate != today && s.surplusSuppressedDate != today && !quiet) {
                actions += NotifyAction.PostSurplus(surplusW!!, soc, update = false)
                s = s.copy(surplusDate = today, surplusActive = true)
            }
        } else if (gone) {
            s = s.copy(surplusSinceMs = null)
            if (s.surplusActive) { actions += NotifyAction.CancelSurplus; s = s.copy(surplusActive = false) }
        }
        return s to actions
    }
}

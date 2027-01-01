package de.isolarwidget.data.auth

import de.isolarwidget.data.api.ApiException
import de.isolarwidget.data.api.AuthException
import kotlinx.coroutines.CancellationException

/**
 * Führt [block] mit [token] aus; bei einem Auth-Fehler genau einmal den Token erneuern und wiederholen.
 * Lehnt iSolarCloud auch den frischen Token ab, liegt es nicht an der Anmeldung (die Erneuerung hat ja geklappt),
 * sondern an der Berechtigung für diese Abfrage. Das wird als API-Fehler gemeldet, nicht als Anmeldefehler.
 */
internal suspend fun <T> callWithToken(token: String, refresh: suspend (String) -> String, block: suspend (String) -> T): T {
    try {
        return block(token)
    } catch (e: AuthException) {
        val fresh = refresh(token)
        try {
            return block(fresh)
        } catch (e: AuthException) {
            throw ApiException("iSolarCloud verweigert den Zugriff (${e.message})")
        }
    }
}

/**
 * Zusätzliche Abfrage, auf die der Rest verzichten kann: Fehler gehen an [onError], das Ergebnis ist dann null.
 * Auch „Unauthorized access“ (E900) bricht nicht ab: So antwortet iSolarCloud, wenn die Developer-App diese eine
 * Schnittstelle nicht nutzen darf (z. B. getOpenPointInfo). Ist der Token wirklich ungültig, fällt das bei der nächsten Abfrage auf.
 */
internal suspend fun <T> optionalCall(onError: (Throwable) -> Unit, block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    onError(e)
    null
}

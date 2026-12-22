package de.isolarwidget.data.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import de.isolarwidget.data.auth.CredentialStore
import de.isolarwidget.logic.HomeReading
import kotlinx.coroutines.delay
import javax.net.SocketFactory

/** Zugang zum Modul im Heimnetz. Liegt nur verschlüsselt auf dem Handy. */
data class HomeAccess(
    val host: String = "",
    val user: String = "user",
    val password: String = "",
    /** Fingerabdruck des Moduls; vorhanden = Verbindungstest war mit diesen Angaben erfolgreich. */
    val pin: String? = null,
    val enabled: Boolean = false,
)

/** Heimnetz-Modus: liest das Modul, wenn er eingeschaltet und das Handy im WLAN ist. */
class HomeSource(context: Context, private val store: CredentialStore) {
    private val app = context.applicationContext

    /** Warum die letzte Messung nicht klappte (für die Live-Prüfung). */
    @Volatile var lastError: String? = null
        private set

    /** Verbindungstest: merkt sich bei vollständigen Werten den Fingerabdruck des Moduls. */
    suspend fun test(access: HomeAccess): HomeModuleClient.Result {
        val net = wifi() ?: throw HomeException.NoWifi()
        val r = HomeModuleClient(access.host, access.user, access.password, null, net).read()
        store.homeLoginFails = 0
        store.home = access.copy(pin = r.pin.takeIf { r.reading.complete }, enabled = access.enabled && r.reading.complete)
        return r
    }

    /** Messung für Widget und App, null = nicht zu Hause, ausgeschaltet oder nicht erreichbar (dann gilt die Cloud). */
    suspend fun readOrNull(): HomeReading? {
        val a = store.home
        if (!a.enabled || a.pin == null) { lastError = null; return null }
        // Nach mehreren Ablehnungen nicht weiter probieren, sonst sperrt das Modul den Zugang womöglich
        if (store.homeLoginFails >= MAX_LOGIN_FAILS) { lastError = "Anmeldung mehrfach abgelehnt, bitte Verbindung neu testen"; return null }
        val net = wifi() ?: run { lastError = HomeException.NoWifi().message; return null }
        repeat(2) { attempt ->
            try {
                val r = HomeModuleClient(a.host, a.user, a.password, a.pin, net).read().reading
                store.homeLoginFails = 0
                lastError = if (r.complete) null else "Modul lieferte nicht: ${r.missing.joinToString()}"
                return r.takeIf { it.complete }
            } catch (e: HomeException) {
                lastError = e.message
                if (e is HomeException.Login) store.homeLoginFails += 1
                if (e !is HomeException.Unreachable) return null
                if (attempt == 0) delay(1_500)
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun wifi(): SocketFactory? {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return null
        return cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        }?.socketFactory
    }

    private companion object { const val MAX_LOGIN_FAILS = 3 }
}

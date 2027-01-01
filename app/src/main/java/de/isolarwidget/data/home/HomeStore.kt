package de.isolarwidget.data.home

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import de.isolarwidget.data.auth.CredentialStore
import de.isolarwidget.logic.HomeReading
import de.isolarwidget.logic.HomeRoute
import kotlinx.coroutines.delay
import java.net.InetAddress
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

/** Direktabruf beim Aktualisieren: liest das Modul, wenn er eingeschaltet und das Handy zu Hause oder per VPN verbunden ist. */
class HomeSource(context: Context, private val store: CredentialStore) {
    private val app = context.applicationContext

    /** Warum die letzte Messung nicht klappte (für die Live-Prüfung). */
    @Volatile var lastError: String? = null
        private set

    /** Verbindungstest: merkt sich bei vollständigen Werten den Fingerabdruck des Moduls. */
    suspend fun test(access: HomeAccess): HomeModuleClient.Result {
        val way = way(access.host) ?: throw HomeException.NoRoute()
        val r = try {
            HomeModuleClient(access.host, access.user, access.password, null, way.sockets).read()
        } catch (e: HomeException.Unreachable) {
            throw HomeException.Unreachable(viaVpn = way.route == HomeRoute.VPN)
        }
        store.homeLoginFails = 0
        store.home = access.copy(pin = r.pin.takeIf { r.reading.complete }, enabled = access.enabled && r.reading.complete)
        return r
    }

    /** Messung für Widget und App, null = weder zu Hause noch VPN, ausgeschaltet oder nicht erreichbar (dann gilt die Cloud). */
    suspend fun readOrNull(): HomeReading? {
        val a = store.home
        if (!a.enabled || a.pin == null) { lastError = null; return null }
        // Nach mehreren Ablehnungen nicht weiter probieren, sonst sperrt das Modul den Zugang womöglich
        if (store.homeLoginFails >= MAX_LOGIN_FAILS) { lastError = "Anmeldung mehrfach abgelehnt, bitte Verbindung neu testen"; return null }
        val way = way(a.host) ?: run { lastError = HomeException.NoRoute().message; return null }
        // Unterwegs nur ein Versuch: Ist das Funknetz schlecht, soll die Cloud nicht unnötig warten
        val attempts = if (way.route == HomeRoute.VPN) 1 else 2
        repeat(attempts) { attempt ->
            try {
                val r = HomeModuleClient(a.host, a.user, a.password, a.pin, way.sockets).read().reading
                store.homeLoginFails = 0
                lastError = if (r.complete) null else "Modul lieferte nicht: ${r.missing.joinToString()}"
                return r.takeIf { it.complete }
            } catch (e: HomeException) {
                lastError = if (e is HomeException.Unreachable) HomeException.Unreachable(way.route == HomeRoute.VPN).message else e.message
                if (e is HomeException.Login) store.homeLoginFails += 1
                if (e !is HomeException.Unreachable) return null
                if (attempt < attempts - 1) delay(1_500)
            }
        }
        return null
    }

    private class Way(val route: HomeRoute, val sockets: SocketFactory)

    /** Netz, über das das Modul erreichbar ist, siehe [HomeRoute.choose]. null = weder zu Hause noch VPN. */
    @Suppress("DEPRECATION")
    private fun way(host: String): Way? {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return null
        // Nur Zahlenadressen, siehe HomeReading.privateHost: fragt kein DNS
        val address = HomeReading.privateHost(host)?.let { InetAddress.getByName(it) } ?: return null
        // Ein VPN ist nur dann das aktive Netz, wenn es auch für diese App gilt
        val active = cm.activeNetwork
        val nets = cm.allNetworks.mapNotNull { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@mapNotNull null
            val routes = cm.getLinkProperties(n)?.routes.orEmpty().filter { it.matches(address) }
            n to HomeRoute.Net(
                vpn = c.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                lan = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                active = n == active, reaches = routes.isNotEmpty(), sameSubnet = routes.any { !it.isDefaultRoute },
            )
        }
        val (index, route) = HomeRoute.choose(nets.map { it.second }) ?: return null
        return Way(route, nets[index].first.socketFactory)
    }

    private companion object { const val MAX_LOGIN_FAILS = 3 }
}

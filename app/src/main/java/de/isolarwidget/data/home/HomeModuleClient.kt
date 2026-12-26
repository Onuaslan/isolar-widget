package de.isolarwidget.data.home

import de.isolarwidget.logic.HomePoint
import de.isolarwidget.logic.HomeReading
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** Fehler mit Text für die Oberfläche. */
sealed class HomeException(message: String) : Exception(message) {
    class NoRoute : HomeException("Weder zu Hause noch VPN aktiv.")
    class Unreachable(viaVpn: Boolean = false) : HomeException(
        (if (viaVpn) "VPN aktiv, Modul antwortet nicht." else "Das Modul antwortet nicht.") +
            " Stimmt die Adresse, und ist seine Webseite im Browser geschlossen?",
    )
    class Login(detail: String) : HomeException("Das Modul hat die Anmeldung abgelehnt. Bitte Benutzer und Passwort prüfen. ($detail)")
    class Certificate : HomeException("Das Gerät unter dieser Adresse ist ein anderes als beim letzten Test. Bitte die Verbindung zu Hause neu testen.")
    class Protocol(detail: String) : HomeException("Das Modul antwortet anders als erwartet: $detail")
}

/**
 * Liest die Messwerte des WiNet-S direkt im Heimnetz (gleicher Weg wie dessen Webseite). Eine kurze Verbindung je Messung:
 * verbinden, anmelden, lesen, trennen. Sendet nur Lese-Anfragen, ändert nichts an der Anlage.
 *
 * Das Modul hat ein selbst ausgestelltes Zertifikat. Beim Verbindungstest merkt sich die App dessen Fingerabdruck ([pin]),
 * danach bekommt nur noch genau dieses Gerät das Passwort (auch in fremden WLANs mit gleicher Adresse).
 */
class HomeModuleClient(
    private val host: String,
    private val user: String,
    private val password: String,
    private val pin: String?,
    private val sockets: SocketFactory? = null,
    private val port: Int = 443,
) {
    data class Result(val reading: HomeReading, val pin: String, val device: String)

    private class PinnedTrust(private val pin: String?) : X509TrustManager {
        @Volatile var seen: String? = null
        @Volatile var mismatch = false

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException("nicht vorgesehen")

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val cert = chain?.firstOrNull() ?: throw CertificateException("kein Zertifikat")
            val print = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
            seen = print
            if (pin != null && pin != print) {
                mismatch = true
                throw CertificateException("anderes Gerät")
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    suspend fun read(): Result {
        val trust = PinnedTrust(pin)
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val client = base.newBuilder()
            .sslSocketFactory(tls.socketFactory, trust)
            .hostnameVerifier(HostnameVerifier { name, _ -> name == host })
            .apply { sockets?.let { socketFactory(it) } }
            .build()
        val inbox = Channel<String>(Channel.UNLIMITED)
        val closed = CompletableDeferred<Unit>()
        val request = Request.Builder().url("https://$host:$port/ws/home/overview").header("Origin", "https://$host").build()
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { inbox.trySend(text) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); inbox.close() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.complete(Unit) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                closed.complete(Unit)
                inbox.close(if (trust.mismatch) HomeException.Certificate() else HomeException.Unreachable())
            }
        })
        try {
            return withTimeout(TIMEOUT_MS) { session(ws, inbox, trust) }
        } catch (e: TimeoutCancellationException) {
            throw HomeException.Unreachable()
        } catch (e: kotlinx.coroutines.channels.ClosedReceiveChannelException) {
            throw HomeException.Unreachable()
        } finally {
            // Sofort wieder freigeben: Das Modul erlaubt oft nur eine Verbindung
            withContext(NonCancellable) {
                ws.close(1000, null)
                withTimeoutOrNull(1_000) { closed.await() }
                ws.cancel()
            }
        }
    }

    private suspend fun session(ws: WebSocket, inbox: Channel<String>, trust: PinnedTrust): Result {
        suspend fun ask(service: String, token: String, extra: JsonObjectBuilder.() -> Unit = {}): JsonObject {
            ws.send(buildJsonObject {
                put("lang", "de_de"); put("token", token); put("service", service); extra()
            }.toString())
            while (true) {
                val msg = runCatching { Json.parseToJsonElement(inbox.receiveOrThrow()) as? JsonObject }
                    .getOrElse { if (it is kotlinx.serialization.SerializationException) null else throw it } ?: continue
                val data = msg["result_data"] as? JsonObject
                val from = data?.text("service")
                // Meldungen, die das Modul von sich aus schickt, überspringen
                if (from != null && from != service) continue
                val code = msg.text("result_code") ?: continue
                if (code != "1") {
                    val detail = "$service: ${msg.text("result_msg") ?: "Code $code"}".take(80)
                    throw if (service == "login") HomeException.Login(detail) else HomeException.Protocol(detail)
                }
                return data ?: JsonObject(emptyMap())
            }
        }
        val hello = ask("connect", "")
        val login = ask("login", hello.text("token") ?: throw HomeException.Protocol("connect ohne Schlüssel")) {
            put("username", user); put("passwd", password)
        }
        val token = login.text("token") ?: throw HomeException.Protocol("login ohne Schlüssel")
        val devices = (ask("devicelist", token) { put("type", "0"); put("is_check_token", "0") }["list"] as? JsonArray)
            .orEmpty().mapNotNull { it as? JsonObject }
        val inverter = devices.firstOrNull { it.text("dev_type") == INVERTER } ?: devices.firstOrNull()
            ?: throw HomeException.Protocol("keine Geräte gemeldet")
        val id = inverter.text("dev_id") ?: throw HomeException.Protocol("Gerät ohne Nummer")
        suspend fun points(service: String) = (ask(service, token) {
            put("dev_id", id); put("time123456", System.currentTimeMillis().toString())
        }["list"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            HomePoint(o.text("data_name") ?: return@mapNotNull null, o.text("data_value").orEmpty(), o.text("data_unit").orEmpty())
        }
        val real = points("real")
        val at = System.currentTimeMillis()
        // Anlagen ohne Akku lehnen diese Frage ab, der Rest bleibt gültig
        val battery = try { points("real_battery") } catch (e: HomeException.Protocol) { emptyList() }
        return Result(HomeReading.of(at, real + battery), trust.seen.orEmpty(), inverter.text("dev_model").orEmpty())
    }

    private suspend fun Channel<String>.receiveOrThrow(): String = receive()

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        private const val INVERTER = "35"
        private const val TIMEOUT_MS = 12_000L

        /** Ohne Protokollierung: Hier geht das Passwort durch. */
        private val base by lazy {
            OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
                .connectionSpecs(listOf(ConnectionSpec.COMPATIBLE_TLS)).retryOnConnectionFailure(false).build()
        }
    }
}

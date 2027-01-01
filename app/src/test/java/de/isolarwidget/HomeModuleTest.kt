package de.isolarwidget

import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.PvValues
import de.isolarwidget.data.cache.SyncStatus
import de.isolarwidget.data.home.HomeException
import de.isolarwidget.data.home.HomeModuleClient
import de.isolarwidget.live.LiveService
import de.isolarwidget.logic.CloudTime
import de.isolarwidget.logic.HomePoint
import de.isolarwidget.logic.HomeReading
import de.isolarwidget.logic.LiveKeep
import de.isolarwidget.ui.Format
import de.isolarwidget.ui.HomeTestResult
import de.isolarwidget.ui.homeTestText
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalTime
import java.util.Collections

/** Nachgebautes Modul (gleiche Nachrichten wie ein WiNet-S an einem SH10RT) und die Rechenregeln des Heimnetz-Modus. */
class HomeModuleTest {
    private val server = MockWebServer()
    private val asked = Collections.synchronizedList(mutableListOf<String>())

    @After fun stop() { runCatching { server.shutdown() } }

    private fun p(n: String, v: String, u: String) = """{"data_name":"$n","data_value":"$v","data_unit":"$u"}"""

    private fun start(password: String = "geheim", battery: Boolean = true) {
        val cert = HeldCertificate.Builder().commonName("sungrow").build()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        repeat(3) {
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val service = Regex("\"service\":\"(\\w+)\"").find(text)!!.groupValues[1]
                    asked += service
                    fun ok(data: String) = webSocket.send("""{"result_code":1,"result_msg":"success","result_data":{"service":"$service",$data}}""")
                    when (service) {
                        "connect" -> { webSocket.send("""{"result_code":1,"result_msg":"success","result_data":{"service":"notice","list":[]}}"""); ok("\"token\":\"t1\",\"uid\":1") }
                        "login" -> if ("\"passwd\":\"$password\"" in text && "\"token\":\"t1\"" in text) ok("\"token\":\"t2\",\"uid\":1")
                            else webSocket.send("""{"result_code":100,"result_msg":"login_err"}""")
                        "devicelist" -> ok("\"list\":[{\"dev_id\":2,\"dev_type\":44},{\"dev_id\":1,\"dev_type\":35,\"dev_model\":\"SH10RT\"}]")
                        "real" -> if ("\"dev_id\":\"1\"" in text && "\"token\":\"t2\"" in text) ok("\"list\":[" + listOf(
                            p(HomeReading.PV, "0.675", "kW"), p(HomeReading.LOAD, "0.282", "kW"),
                            p(HomeReading.BUY, "0.000", "kW"), p(HomeReading.FEED, "0.004", "kW")).joinToString(",") + "]")
                        "real_battery" -> if (battery) ok("\"list\":[" + listOf(p(HomeReading.CHARGE, "0.389", "kW"),
                            p(HomeReading.DISCHARGE, "0.000", "kW"), p(HomeReading.SOC, "3.0", "%")).joinToString(",") + "]")
                            else webSocket.send("""{"result_code":106,"result_msg":"not support"}""")
                    }
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { asked += "zu"; webSocket.close(1000, null) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {}
            }))
        }
        server.start()
    }

    private fun client(password: String = "geheim", pin: String? = null) = HomeModuleClient(server.hostName, "user", password, pin, null, server.port)

    @Test fun readsValuesAndDisconnects() = runBlocking {
        start()
        val r = client().read()
        assertEquals(675.0, r.reading.pvW!!, 0.01); assertEquals(282.0, r.reading.loadW!!, 0.01)
        assertEquals(-4.0, r.reading.gridW!!, 0.01); assertEquals(389.0, r.reading.batteryW!!, 0.01)
        assertEquals(3.0, r.reading.socPct!!, 0.01); assertTrue(r.reading.complete)
        assertEquals("SH10RT", r.device); assertEquals(64, r.pin.length)
        assertEquals(0.0, r.reading.balanceErrorW!!, 0.01)
        assertEquals(listOf("connect", "login", "devicelist", "real", "real_battery", "zu"), asked.toList())
        // zweite Messung mit gemerktem Fingerabdruck
        assertTrue(client(pin = r.pin).read().reading.complete)
    }

    @Test fun wrongPasswordStopsAfterLogin() = runBlocking {
        start()
        try { client("falsch").read(); fail() } catch (e: HomeException.Login) { assertFalse("falsch" in e.message!!) }
        assertFalse("devicelist" in asked)
    }

    @Test fun otherDeviceNeverGetsThePassword() = runBlocking {
        start()
        try { client(pin = "00".repeat(32)).read(); fail() } catch (e: HomeException.Certificate) { }
        assertTrue(asked.isEmpty())
    }

    @Test fun plantWithoutBattery() = runBlocking {
        start(battery = false)
        val r = client().read().reading
        assertNull(r.batteryW); assertNull(r.socPct); assertTrue(r.complete)
    }

    @Test fun closedPortIsReported() = runBlocking {
        val port = java.net.ServerSocket(0).use { it.localPort }
        try { HomeModuleClient("127.0.0.1", "u", "p", null, null, port).read(); fail() } catch (e: HomeException.Unreachable) { }
    }

    @Test fun missingValuesKeepModeOff() {
        val r = HomeReading.of(0, listOf(HomePoint(HomeReading.PV, "1.2", "kW"), HomePoint(HomeReading.LOAD, "--", "kW"), HomePoint(HomeReading.SOC, "50", "%")))
        assertEquals(listOf("Haus", "Netz", "Akku"), r.missing)
    }

    /** Zählerfelder „--“ wie am echten SH10T. */
    private fun sh10t(pv: String, give: String, output: String, backup: String) = HomeReading.of(50, listOf(
        HomePoint(HomeReading.LOAD, "--", "kW"), HomePoint(HomeReading.BUY, "--", "kW"), HomePoint(HomeReading.FEED, "--", "kW"),
        HomePoint(HomeReading.PV, pv, "kW"), HomePoint(HomeReading.CHARGE, "0.000", "kW"), HomePoint(HomeReading.DISCHARGE, give, "kW"),
        HomePoint(HomeReading.SOC, "28.5", "%"), HomePoint(HomeReading.OUTPUT, output, "kW"), HomePoint(HomeReading.BACKUP, backup, "W")))

    /** Messungen an der echten Anlage: 01.01.2027 10:55 und 10:58 (Netz 0 W), 22.12.2026 17:48 (iSolarCloud: 782 W Bezug). */
    @Test fun houseAndGridCalculatedWithoutMeter() {
        val a = sh10t("4.283", "0.840", "4.960", "4911")
        assertTrue(a.complete); assertEquals(4911.0, a.loadW!!, 0.01); assertEquals(0.0, a.gridW!!, 0.0); assertEquals(-840.0, a.batteryW!!, 0.01)
        assertEquals(0.0, sh10t("4.404", "0.780", "5.007", "4895").gridW!!, 0.0)
        assertEquals(793.0, sh10t("0.000", "0.000", "-0.030", "763").gridW!!, 0.01)
        assertEquals(-2000.0, sh10t("3.000", "0.000", "2.900", "900").gridW!!, 0.01)
        assertNull(a.balanceErrorW)
        val m = a.mergeInto(null)
        assertTrue(m.gridCalculated); assertTrue(m.fromHome); assertTrue("ausgeglichen" in m.gridBasis!!)
        // Ohne Abgabe des Wechselrichters keine Rechnung
        assertEquals(listOf("Haus", "Netz"), sh10t("1.0", "0.0", "--", "500").missing)
    }

    @Test fun liveStaysUntilCloudIsNewer() {
        val m = 60_000L; val t = 1_800_000_000_000L
        val live = PvValues(4283.0, 28.5, 0.0, 6.0, -840.0, 4911.0, fromHome = true, gridCalculated = true, measuredAtMs = t)
        val cloud = PvValues(3800.0, 28.0, 0.0, 6.3, -719.0, 4500.0, measuredAtMs = t - 4 * m)
        val kept = LiveKeep.merge(live, cloud, t + 3 * m)
        assertEquals(4283.0, kept.pvPowerW!!, 0.0); assertEquals(6.3, kept.dailyYieldKwh!!, 0.0); assertTrue(kept.fromHome)
        assertEquals(cloud.copy(measuredAtMs = t + m), LiveKeep.merge(live, cloud.copy(measuredAtMs = t + m), t + 5 * m))
        assertEquals(cloud, LiveKeep.merge(live, cloud, t + 16 * m))
        // Messzeit unbekannt: gilt als 10 min alt
        val unknown = cloud.copy(measuredAtMs = null)
        assertTrue(LiveKeep.merge(live, unknown, t + 9 * m).fromHome)
        assertFalse(LiveKeep.merge(live, unknown, t + 10 * m).fromHome)
        assertEquals(cloud, LiveKeep.merge(live.copy(fromHome = false), cloud, t))
    }

    @Test fun mergeKeepsDailyValues() {
        val cloud = PvValues(645.0, 3.0, 798.0, 2.5, 0.0, 1443.0, gridBuyTodayKwh = 8.93, gridCalculated = true, gridBasis = "x")
        val m = HomeReading(99, 675.0, 282.0, -4.0, 389.0, 4.0).mergeInto(cloud)
        assertEquals(8.93, m.gridBuyTodayKwh!!, 0.0); assertEquals(2.5, m.dailyYieldKwh!!, 0.0)
        assertEquals(-4.0, m.gridPowerW!!, 0.0); assertFalse(m.gridCalculated); assertNull(m.gridBasis); assertTrue(m.fromHome)
        assertEquals(99L, m.measuredAtMs)
    }

    @Test fun onlyPrivateAddresses() {
        assertEquals("192.168.178.85", HomeReading.privateHost(" https://192.168.178.85/ "))
        assertEquals("10.0.0.2", HomeReading.privateHost("10.0.0.2:443"))
        listOf("8.8.8.8", "example.com", "192.168.178", "192.168.178.999", "172.32.0.1", "").forEach { assertNull(it, HomeReading.privateHost(it)) }
    }

    /** Werte aus der echten Live-Prüfung vom 22.12.: 13:35 = 645/1443 W. */
    @Test fun cloudTimeFromFiveMinuteFrames() {
        val t0 = 1_800_000_000_000L; val m = 60_000L
        val frames = listOf(CloudTime.Frame(t0, 700.0, 1400.0), CloudTime.Frame(t0 + 5 * m, 645.0, 1443.0))
        assertEquals(t0 + 5 * m, CloudTime.measuredAt(645.0, 1443.0, frames, t0 + 11 * m))
        assertEquals(t0 + 10 * m, CloudTime.measuredAt(721.0, 1568.0, frames, t0 + 13 * m))
        assertNull(CloudTime.measuredAt(721.0, 1568.0, frames, t0 + 16 * m))
        assertNull(CloudTime.measuredAt(721.0, 1568.0, emptyList(), t0))
    }

    private fun snap(v: PvValues, status: SyncStatus = SyncStatus.OK) = PvSnapshot(v, 0, 0, status, null, false)

    @Test fun standTextAndInterval() {
        val home = PvValues(800.0, 3.0, 0.0, 1.0, fromHome = true, measuredAtMs = 0)
        assertTrue(Format.stand(snap(home)).startsWith("Live "))
        assertTrue(Format.stand(snap(home.copy(fromHome = false))).startsWith("Werte von "))
        assertTrue(Format.stand(snap(home.copy(fromHome = false, measuredAtMs = null))).startsWith("Stand "))
        val noon = LocalTime.NOON
        // Live-Werte ändern den Hintergrund-Takt nicht
        assertEquals(300_000L, LiveService.intervalMs(snap(home), noon))
        assertEquals(300_000L, LiveService.intervalMs(snap(home.copy(fromHome = false)), noon))
    }

    @Test fun copyTextHasRawValues() {
        val t = homeTestText(HomeTestResult(HomeReading.of(0, listOf(HomePoint(HomeReading.PV, "1.2", "kW"))), "SH10RT", null))
        assertTrue("I18N_COMMON_TOTAL_DCPOWER = 1.2 kW" in t)
    }
}

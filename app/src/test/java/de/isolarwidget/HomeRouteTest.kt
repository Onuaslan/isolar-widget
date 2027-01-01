package de.isolarwidget

import de.isolarwidget.logic.HomeRoute
import de.isolarwidget.logic.HomeRoute.Net
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Über welches Netz das Modul gefragt wird. */
class HomeRouteTest {
    private val mobile = Net(vpn = false, lan = false, active = true, reaches = true, sameSubnet = false)
    private val homeWifi = Net(vpn = false, lan = true, active = true, reaches = true, sameSubnet = true)
    /** Auto oder Hotel: WLAN, aber ein anderer Adressbereich. */
    private val otherWifi = Net(vpn = false, lan = true, active = false, reaches = true, sameSubnet = false)
    private val vpn = Net(vpn = true, lan = false, active = true, reaches = true, sameSubnet = true)

    @Test fun homeWifiWithoutVpn() = assertEquals(0 to HomeRoute.WLAN, HomeRoute.choose(listOf(homeWifi)))
    @Test fun mobileWithVpn() = assertEquals(1 to HomeRoute.VPN, HomeRoute.choose(listOf(mobile.copy(active = false), vpn)))
    @Test fun carWifiIsIgnored() = assertEquals(2 to HomeRoute.VPN, HomeRoute.choose(listOf(otherWifi, mobile.copy(active = false), vpn)))
    @Test fun alwaysOnVpnAtHome() = assertEquals(1 to HomeRoute.VPN, HomeRoute.choose(listOf(homeWifi.copy(active = false), vpn)))
    /** Android meldet ein VPN für Handys mit WLAN auch als WLAN-Transport. */
    @Test fun vpnOverWifi() = assertEquals(0 to HomeRoute.VPN, HomeRoute.choose(listOf(vpn.copy(lan = true))))
    /** VPN gilt nicht für PV Control: zu Hause weiter direkt. */
    @Test fun vpnForOtherAppsOnly() = assertEquals(1 to HomeRoute.WLAN, HomeRoute.choose(listOf(vpn.copy(active = false), homeWifi)))
    @Test fun vpnWithoutRouteToModule() = assertNull(HomeRoute.choose(listOf(mobile.copy(active = false), vpn.copy(reaches = false, sameSubnet = false))))
    @Test fun nothingUsable() {
        assertNull(HomeRoute.choose(listOf(mobile, otherWifi)))
        assertNull(HomeRoute.choose(emptyList()))
    }
}

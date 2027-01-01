package de.isolarwidget.logic

/** Weg zum Modul am Wechselrichter: im eigenen WLAN oder unterwegs durch ein VPN nach Hause. */
enum class HomeRoute {
    WLAN, VPN;

    /**
     * Ein Netz des Handys. [active] = dieses Netz nutzt die App von sich aus, [reaches] = es hat eine Route zur Adresse des
     * Moduls, [sameSubnet] = und zwar gezielt, nicht nur über den allgemeinen Weg ins Internet.
     */
    data class Net(val vpn: Boolean, val lan: Boolean, val active: Boolean, val reaches: Boolean, val sameSubnet: Boolean)

    companion object {
        /**
         * Gilt ein VPN für diese App, geht nur der Weg hindurch: Android lässt Apps daran nicht vorbei, auch nicht zu Hause.
         * Sonst nur ein WLAN mit dem Adressbereich des Moduls, also weder fremde WLANs noch das des Autos.
         */
        fun choose(nets: List<Net>): Pair<Int, HomeRoute>? {
            val vpn = nets.indexOfFirst { it.vpn && it.active && it.reaches }
            if (vpn >= 0) return vpn to VPN
            val lan = nets.indexOfFirst { it.lan && !it.vpn && it.sameSubnet }
            return if (lan >= 0) lan to WLAN else null
        }
    }
}

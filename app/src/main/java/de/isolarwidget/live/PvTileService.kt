package de.isolarwidget.live

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import de.isolarwidget.R
import de.isolarwidget.data.PvRepository
import de.isolarwidget.logic.Ampel
import de.isolarwidget.logic.Surplus
import de.isolarwidget.settings.AppSettings
import de.isolarwidget.ui.Format
import de.isolarwidget.worker.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Schnellkachel „PV 2,8 kW / Akku 78 %“. Aktiv (farbig) bei Überschuss, sonst grau.
 * Antippen aktualisiert, lange drücken öffnet die App.
 */
class PvTileService : TileService() {
    private var scope: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Main).also { scope = it }
        sc.launch { refreshTile() }
    }

    override fun onStopListening() {
        scope?.cancel(); scope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        qsTile?.apply { subtitleCompat(this, "Aktualisiere…"); updateTile() }
        if (LiveService.running) {
            runCatching { startService(android.content.Intent(this, LiveService::class.java).setAction(LiveService.ACTION_SYNC).putExtra(LiveService.EXTRA_LIVE, true)) }
                .onFailure { SyncScheduler.refresh(this) }
        } else SyncScheduler.refresh(this)
    }

    private suspend fun refreshTile() {
        val tile = qsTile ?: return
        val s = PvRepository.get(this).cache.current()
        val green = AppSettings.get(this).current().ampelGreenW
        val v = s.values
        val amp = Surplus.ampel(v, green, s.lastUpdatedEpochMs, System.currentTimeMillis())
        tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_sun)
        tile.label = if (v == null) "PV Control" else "PV ${Format.powerShort(v.pvPowerW)}"
        subtitleCompat(tile, if (v == null) "keine Daten" else "Akku ${Format.percent(v.batterySocPct)}")
        tile.state = if (amp.ampel == Ampel.GRUEN || amp.ampel == Ampel.GELB) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    private fun subtitleCompat(tile: Tile, text: String) {
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = text
    }

    companion object {
        /** Nach jedem Abruf: System bitten, die Kachel neu zu zeichnen (falls sie sichtbar ist). */
        fun requestUpdate(context: Context) {
            runCatching { requestListeningState(context, ComponentName(context, PvTileService::class.java)) }
        }
    }
}

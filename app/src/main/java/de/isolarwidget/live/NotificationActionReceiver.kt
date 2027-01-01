package de.isolarwidget.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import de.isolarwidget.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Knöpfe „Ausblenden“ / „Heute nicht mehr“ und Wegwischen der Hinweise. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val kind = intent.getStringExtra("kind") ?: return
        val id = intent.getIntExtra("id", 0)
        val settings = AppSettings.get(context)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    NOT_TODAY -> settings.suppressSurplusToday()
                    else -> settings.markDismissed(kind)
                }
                if (intent.action != DISMISSED) NotificationManagerCompat.from(context).cancel(id)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val HIDE = "de.isolarwidget.HIDE"
        const val NOT_TODAY = "de.isolarwidget.NOT_TODAY"
        const val DISMISSED = "de.isolarwidget.DISMISSED"
    }
}

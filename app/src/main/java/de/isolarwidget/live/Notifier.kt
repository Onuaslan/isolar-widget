package de.isolarwidget.live

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.isolarwidget.R
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.logic.Ampel
import de.isolarwidget.logic.NotifyAction
import de.isolarwidget.logic.Surplus
import de.isolarwidget.settings.Settings
import de.isolarwidget.ui.Format
import de.isolarwidget.ui.MainActivity

/** Alle Benachrichtigungen der App: stille Daueranzeige (Live-Modus) und die drei Hinweise. */
object Notifier {
    const val CH_LIVE = "live"
    const val CH_ALERTS = "hinweise"
    const val ID_LIVE = 1
    const val ID_FULL = 11
    const val ID_LOW = 12
    const val ID_SURPLUS = 13

    private const val ACCENT = 0xFF7FD6C2.toInt()

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_LIVE, "Daueranzeige (Live-Modus)", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Stille Anzeige mit dem aktuellen PV-Wert, auch auf dem Sperrbildschirm"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, "Hinweise (Akku, Überschuss)", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Akku voll, Akku fast leer, viel Überschuss"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Daueranzeige: „PV 2,8 kW · Haus 606 W · Akku 78 %“ und darunter die Ampel. */
    fun live(context: Context, s: PvSnapshot, settings: Settings): Notification {
        val v = s.values
        val title = if (v == null) "Noch keine Daten" else listOf(
            "PV ${Format.powerShort(v.pvPowerW)}", "Haus ${Format.powerShort(v.loadPowerW)}", "Akku ${Format.percent(v.batterySocPct)}",
        ).joinToString(" · ")
        val amp = Surplus.ampel(v?.pvPowerW, v?.loadPowerW, settings.ampelGreenW, s.lastUpdatedEpochMs, System.currentTimeMillis())
        return NotificationCompat.Builder(context, CH_LIVE)
            .setSmallIcon(R.drawable.ic_stat_sun)
            .setColor(ACCENT)
            .setContentTitle(title)
            .setContentText(ampelText(amp.ampel, amp.surplusW))
            .setSubText("Stand ${Format.time(s.lastUpdatedEpochMs)}")
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp(context))
            .build()
    }

    fun ampelText(a: Ampel, surplusW: Double?): String = when (a) {
        Ampel.GRUEN -> "🟢 Überschuss ${Format.powerShort(surplusW)}"
        Ampel.GELB -> "🟡 Knapp ${Format.powerShort(surplusW)}"
        Ampel.ROT -> "🔴 Bezug ${Format.powerShort(surplusW?.let { -it })}"
        Ampel.GRAU -> "⚪ Werte nicht aktuell"
    }

    fun showLive(context: Context, s: PvSnapshot, settings: Settings) {
        if (!canPost(context) || !LiveService.running) return
        runCatching { NotificationManagerCompat.from(context).notify(ID_LIVE, live(context, s, settings)) }
    }

    /** Setzt die Entscheidungen aus [de.isolarwidget.logic.NotifyRules] um. */
    fun apply(context: Context, actions: List<NotifyAction>) {
        val nm = NotificationManagerCompat.from(context)
        for (a in actions) when (a) {
            NotifyAction.CancelFull -> nm.cancel(ID_FULL)
            NotifyAction.CancelLow -> nm.cancel(ID_LOW)
            NotifyAction.CancelSurplus -> nm.cancel(ID_SURPLUS)
            is NotifyAction.PostFull -> post(context, ID_FULL, "full",
                "Akku voll (${Format.percent(a.soc)})",
                if ((a.feedInW ?: 0.0) > 50) "Überschuss geht jetzt ins Netz (${Format.powerShort(a.feedInW)})." else "Der Akku ist vollständig geladen.",
                silent = false, withSurplusActions = false)
            is NotifyAction.PostLow -> post(context, ID_LOW, "low",
                "Akku fast leer (${Format.percent(a.soc)})",
                "Ab jetzt kommt der Strom überwiegend aus dem Netz.",
                silent = false, withSurplusActions = false)
            is NotifyAction.PostSurplus -> post(context, ID_SURPLUS, "surplus",
                "Viel Überschuss: ${Format.powerShort(a.surplusW)}",
                "Guter Moment für Waschmaschine oder Spülmaschine." + (a.soc?.let { " Akku ist bei ${Format.percent(it)}." } ?: ""),
                silent = a.update, withSurplusActions = true)
        }
    }

    private fun post(context: Context, id: Int, kind: String, title: String, text: String, silent: Boolean, withSurplusActions: Boolean) {
        if (!canPost(context)) return
        fun action(act: String, code: Int) = PendingIntent.getBroadcast(
            context, code, Intent(context, NotificationActionReceiver::class.java).setAction(act).putExtra("kind", kind).putExtra("id", id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(context, CH_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_sun)
            .setColor(ACCENT)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(silent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openApp(context))
            .setDeleteIntent(action(NotificationActionReceiver.DISMISSED, id * 10 + 1))
        if (withSurplusActions) {
            b.addAction(0, "Ausblenden", action(NotificationActionReceiver.HIDE, id * 10 + 2))
            b.addAction(0, "Heute nicht mehr", action(NotificationActionReceiver.NOT_TODAY, id * 10 + 3))
        }
        runCatching { NotificationManagerCompat.from(context).notify(id, b.build()) }
    }
}

package de.isolarwidget.live

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import de.isolarwidget.data.PvRepository
import de.isolarwidget.data.cache.PvSnapshot
import de.isolarwidget.data.cache.SyncStatus
import de.isolarwidget.settings.AppSettings
import de.isolarwidget.worker.SyncRunner
import de.isolarwidget.worker.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.time.LocalTime

/**
 * Live-Modus: hält eine stille Daueranzeige (auch auf dem Sperrbildschirm) und sorgt dafür,
 * dass tagsüber alle 5 Minuten neue Werte geholt werden. Eine laufende Anzeige darf MagicOS
 * nicht einfach beenden, und Apps mit Daueranzeige dürfen auch im Ruhezustand ins Netz.
 * Der Takt kommt von einem Wecker (AlarmManager), nicht von einer Dauerschleife.
 */
class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Bildschirm an: sind die Werte älter als 4 Minuten, sofort neu holen
            scope.launch {
                val s = PvRepository.get(context).cache.current()
                val age = System.currentTimeMillis() - (s.lastAttemptEpochMs ?: 0L)
                if (age > if (s.values?.fromHome == true) 50_000L else 4 * 60_000L) syncNow()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        val repo = PvRepository.get(this)
        val (snap, settings) = runBlocking { repo.cache.current() to AppSettings.get(this@LiveService).current() }
        ServiceCompat.startForeground(
            this, Notifier.ID_LIVE, Notifier.live(this, snap, settings),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        running = true
        ContextCompat.registerReceiver(
            this, screenOn, IntentFilter(Intent.ACTION_USER_PRESENT).apply { addAction(Intent.ACTION_SCREEN_ON) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_SYNC -> syncNow()
            else -> {
                // Start: holen, wenn die letzten Werte älter als der Takt sind, sonst nur den Wecker stellen
                scope.launch {
                    val s = PvRepository.get(this@LiveService).cache.current()
                    val age = System.currentTimeMillis() - (s.lastAttemptEpochMs ?: 0L)
                    if (age >= intervalMs(s)) syncNow() else scheduleNext(this@LiveService, intervalMs(s) - age)
                }
            }
        }
        return START_STICKY
    }

    private fun syncNow() {
        scope.launch {
            val pm = getSystemService(PowerManager::class.java)
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pvcontrol:sync").apply { acquire(90_000L) }
            try {
                SyncRunner.run(this@LiveService)
            } finally {
                if (lock.isHeld) lock.release()
            }
        }
    }

    override fun onDestroy() {
        running = false
        runCatching { unregisterReceiver(screenOn) }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SYNC = "de.isolarwidget.live.SYNC"
        const val ACTION_STOP = "de.isolarwidget.live.STOP"

        @Volatile var running = false
            private set

        /**
         * Takt: 5 min, solange die Anlage erzeugt; sonst 15 min; nachts (22–5 Uhr) 30 min.
         * Sungrow erneuert die Cloud-Werte nur etwa alle 5 Minuten, öfter bringt nichts. Kommen die Werte direkt vom
         * Modul, ist es bei eingeschaltetem Bildschirm ([screenOn]) 1 min; bei ausgeschaltetem bleibt der Takt, das schont den Akku.
         */
        fun intervalMs(s: PvSnapshot, now: LocalTime = LocalTime.now(), screenOn: Boolean = false): Long {
            val min = when {
                screenOn && s.values?.fromHome == true && s.status == SyncStatus.OK -> 1
                now.hour >= 22 || now.hour < 5 -> 30
                (s.values?.pvPowerW ?: 0.0) > 20.0 -> 5
                else -> 15
            }
            return min * 60_000L
        }

        fun screenOn(context: Context): Boolean = context.getSystemService(PowerManager::class.java)?.isInteractive == true

        /** Startet den Live-Modus, falls er eingeschaltet und die App eingerichtet ist. Wirft nie. */
        fun ensure(context: Context) {
            val app = context.applicationContext
            if (!PvRepository.get(app).isConfigured) return
            val cfg = runBlocking { AppSettings.get(app).current() }
            if (!cfg.liveMode) { stop(app); return }
            if (!cfg.liveNotification) {
                // Live-Abruf ohne Daueranzeige: kein Vordergrunddienst, nur der Wecker (→ WorkManager)
                if (running) runCatching { app.startService(Intent(app, LiveService::class.java).setAction(ACTION_STOP)) }
                val snap = runBlocking { PvRepository.get(app).cache.current() }
                val age = System.currentTimeMillis() - (snap.lastAttemptEpochMs ?: 0L)
                scheduleNext(app, intervalMs(snap) - age)
                return
            }
            try {
                ContextCompat.startForegroundService(app, Intent(app, LiveService::class.java))
            } catch (t: Throwable) {
                // Android 12+: aus dem Hintergrund nicht erlaubt – dann übernimmt WorkManager, bis die App wieder offen ist
                android.util.Log.i("LiveService", "Start nicht erlaubt: ${t.javaClass.simpleName}")
            }
        }

        fun stop(context: Context) {
            val app = context.applicationContext
            cancelAlarm(app)
            if (running) runCatching { app.startService(Intent(app, LiveService::class.java).setAction(ACTION_STOP)) }
        }

        private fun alarmIntent(context: Context) = PendingIntent.getBroadcast(
            context, 7, Intent(context, LiveAlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /** Nächsten Abruf planen (ungenauer Wecker, der auch im Ruhezustand klingeln darf). */
        fun scheduleNext(context: Context, delayMs: Long) {
            val am = context.getSystemService(AlarmManager::class.java) ?: return
            val at = System.currentTimeMillis() + delayMs.coerceAtLeast(60_000L)
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(context)) }
        }

        fun cancelAlarm(context: Context) {
            context.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(context))
        }
    }
}

/** Wecker des Live-Modus: Abruf über den laufenden Dienst, sonst über WorkManager. */
class LiveAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Ersatz-Wecker zuerst: Bricht das System den Abruf ab, bevor er den nächsten plant, bliebe es sonst still
        if (PvRepository.get(context).isConfigured) LiveService.scheduleNext(context, 15 * 60_000L)
        if (LiveService.running) {
            runCatching { context.startService(Intent(context, LiveService::class.java).setAction(LiveService.ACTION_SYNC)) }
                .onFailure { SyncScheduler.syncNow(context) }
        } else {
            LiveService.ensure(context)
            SyncScheduler.syncNow(context)
        }
    }
}

/** Nach Neustart und nach App-Update: Live-Modus und regelmäßigen Abruf wieder anwerfen. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!PvRepository.get(context).isConfigured) return
        SyncScheduler.schedulePeriodic(context)
        LiveService.ensure(context)
    }
}

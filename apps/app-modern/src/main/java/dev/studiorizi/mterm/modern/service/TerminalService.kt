package dev.studiorizi.mterm.modern.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import dev.studiorizi.mterm.core.process_supervisor.ProcessSupervisor
import dev.studiorizi.mterm.core.session_core.SessionManager
import dev.studiorizi.mterm.core.session_core.WakeLockManager
import dev.studiorizi.mterm.modern.MTermApp
import dev.studiorizi.mterm.modern.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Owns session lifetime across Activity recreation (plan section 10.1).
 * Started only from an explicit user action (New Session button).
 * Returns to background and stops itself once no sessions remain.
 */
class TerminalService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val binder = LocalBinder()

    private lateinit var manager: SessionManager
    private lateinit var supervisor: ProcessSupervisor
    private lateinit var notificationManager: NotificationManager

    /** Wake lock manager for keeping sessions alive in background. */
    private lateinit var wakeLockManager: WakeLockManager

    override fun onCreate() {
        super.onCreate()
        wakeLockManager = WakeLockManager(applicationContext)
        val app = application as MTermApp
        manager = app.sessionManager
        supervisor = app.supervisor
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureChannel()

        // Wake lock: acquire when sessions exist, release when empty.
        // Stop the service once the last session exits — but only after at
        // least one session existed. StateFlow replays the initial empty
        // map on subscribe, so an unconditional stopSelf() would arm
        // destruction on every creation.
        var everNonEmpty = false
        scope.launch {
            manager.sessions.collectLatest { sessions ->
                val count = sessions.size
                if (count > 0) {
                    everNonEmpty = true
                }
                wakeLockManager.acquireIfNeeded(count)
                if (count == 0 && everNonEmpty) {
                    wakeLockManager.releaseIfEmpty(0)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    notificationManager.notify(NOTIF_ID, buildNotification(count))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildNotification(manager.sessions.value.size))
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    fun manager(): SessionManager = manager

    fun supervisor(): ProcessSupervisor = supervisor

    override fun onDestroy() {
        wakeLockManager.forceRelease()
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_sessions_running),
            NotificationManager.IMPORTANCE_LOW,
        )
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(count: Int): Notification {
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_sessions_running))
            .setContentText(count.toString())
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .build()
    }

    inner class LocalBinder : Binder() {
        fun service(): TerminalService = this@TerminalService
    }

    companion object {
        const val CHANNEL_ID = "terminal_sessions"
        const val NOTIF_ID = 1

        fun start(context: Context) {
            val intent = Intent(context, TerminalService::class.java)
            context.startForegroundService(intent)
        }
    }
}

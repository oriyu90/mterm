package dev.studiorizi.mterm.core.session_core

import android.content.Context
import android.os.PowerManager
import androidx.annotation.RequiresPermission

/**
 * Manages a single non-reference-counted PARTIAL_WAKE_LOCK for the terminal service.
 * The lock is held while at least one session exists and released when the session
 * count drops to zero or on service teardown. Thread-safe and idempotent.
 */
class WakeLockManager(private val context: Context) {
    private val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val wakeLock: PowerManager.WakeLock = pm.newWakeLock(
        PowerManager.PARTIAL_WAKE_LOCK,
        "mterm:terminal_sessions"
    ).apply { setReferenceCounted(false) }

    private var held = false
    private val lock = Any()

    @RequiresPermission(android.Manifest.permission.WAKE_LOCK)
    fun acquireIfNeeded(sessionCount: Int) {
        synchronized(lock) {
            if (sessionCount > 0 && !held) {
                try {
                    wakeLock.acquire()
                    held = true
                } catch (e: Exception) {
                    // Swallow: wake lock failures must not crash the service.
                }
            }
        }
    }

    @RequiresPermission(android.Manifest.permission.WAKE_LOCK)
    fun releaseIfEmpty(sessionCount: Int) {
        synchronized(lock) {
            if (sessionCount == 0 && held) {
                try {
                    wakeLock.release()
                    held = false
                } catch (e: Exception) {
                    // Swallow: release failures must not crash the service.
                    held = false
                }
            }
        }
    }

    @RequiresPermission(android.Manifest.permission.WAKE_LOCK)
    fun forceRelease() {
        synchronized(lock) {
            if (held) {
                try {
                    wakeLock.release()
                } catch (_: Exception) {
                    // Swallow.
                }
                held = false
            }
        }
    }

    fun isHeld(): Boolean = synchronized(lock) { held }
}
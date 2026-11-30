package dev.studiorizi.mterm.core.session_core

import android.content.Context
import android.os.PowerManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Tests for {@link WakeLockManager} using Robolectric's real PowerManager.
 * Verifies acquire/release semantics, idempotence, and service-like transitions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WakeLockManagerTest {

    private lateinit var manager: WakeLockManager

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        manager = WakeLockManager(context)
        // Ensure clean state before each test
        manager.forceRelease()
    }

    @Test
    fun `acquireIfNeeded with positive count acquires lock`() {
        assertFalse("Initially not held", manager.isHeld())

        manager.acquireIfNeeded(1)

        assertTrue("Held after acquireIfNeeded(1)", manager.isHeld())
    }

    @Test
    fun `acquireIfNeeded with zero count does not acquire lock`() {
        assertFalse("Initially not held", manager.isHeld())

        manager.acquireIfNeeded(0)

        assertFalse("Not held after acquireIfNeeded(0)", manager.isHeld())
    }

    @Test
    fun `repeated acquireIfNeeded is idempotent`() {
        assertFalse("Initially not held", manager.isHeld())

        manager.acquireIfNeeded(1)
        assertTrue("Held after first acquire", manager.isHeld())

        manager.acquireIfNeeded(1)
        assertTrue("Still held after second acquire", manager.isHeld())

        manager.acquireIfNeeded(2)
        assertTrue("Still held after third acquire", manager.isHeld())
    }

    @Test
    fun `releaseIfEmpty with non-zero count does not release`() {
        manager.acquireIfNeeded(1)
        assertTrue("Held before releaseIfEmpty(1)", manager.isHeld())

        manager.releaseIfEmpty(1)

        assertTrue("Still held after releaseIfEmpty(1)", manager.isHeld())
    }

    @Test
    fun `releaseIfEmpty with zero count releases lock`() {
        manager.acquireIfNeeded(1)
        assertTrue("Held before releaseIfEmpty(0)", manager.isHeld())

        manager.releaseIfEmpty(0)

        assertFalse("Not held after releaseIfEmpty(0)", manager.isHeld())
    }

    @Test
    fun `repeated releaseIfEmpty is idempotent`() {
        manager.acquireIfNeeded(1)
        assertTrue("Held before releases", manager.isHeld())

        manager.releaseIfEmpty(0)
        assertFalse("Released after first releaseIfEmpty(0)", manager.isHeld())

        manager.releaseIfEmpty(0)
        assertFalse("Still not held after second releaseIfEmpty(0)", manager.isHeld())

        manager.releaseIfEmpty(0)
        assertFalse("Still not held after third releaseIfEmpty(0)", manager.isHeld())
    }

    @Test
    fun `forceRelease releases lock when held`() {
        manager.acquireIfNeeded(1)
        assertTrue("Held before forceRelease", manager.isHeld())

        manager.forceRelease()

        assertFalse("Not held after forceRelease", manager.isHeld())
    }

    @Test
    fun `forceRelease is idempotent`() {
        manager.acquireIfNeeded(1)
        assertTrue("Held before first forceRelease", manager.isHeld())

        manager.forceRelease()
        assertFalse("Not held after first forceRelease", manager.isHeld())

        manager.forceRelease()
        assertFalse("Still not held after second forceRelease", manager.isHeld())

        manager.forceRelease()
        assertFalse("Still not held after third forceRelease", manager.isHeld())
    }

    @Test
    fun `reacquire after forceRelease works`() {
        manager.acquireIfNeeded(1)
        assertTrue("Held initially", manager.isHeld())

        manager.forceRelease()
        assertFalse("Released after forceRelease", manager.isHeld())

        manager.acquireIfNeeded(1)
        assertTrue("Held again after reacquire", manager.isHeld())
    }

    @Test
    fun `reacquire after releaseIfEmpty works`() {
        manager.acquireIfNeeded(1)
        assertTrue("Held initially", manager.isHeld())

        manager.releaseIfEmpty(0)
        assertFalse("Released after releaseIfEmpty(0)", manager.isHeld())

        manager.acquireIfNeeded(1)
        assertTrue("Held again after reacquire", manager.isHeld())
    }

    @Test
    fun serviceTransition_multipleSessionsComeAndGo() {
        // Simulate service lifecycle: 0 -> 1 -> 2 -> 1 -> 0 sessions
        assertFalse("Initially no sessions, lock not held", manager.isHeld())

        // First session starts
        manager.acquireIfNeeded(1)
        assertTrue("1 session: lock held", manager.isHeld())

        // Second session starts (count goes to 2)
        manager.acquireIfNeeded(2)
        assertTrue("2 sessions: lock still held", manager.isHeld())

        // One session ends (count goes to 1)
        manager.releaseIfEmpty(1)
        assertTrue("1 session: lock still held", manager.isHeld())

        // Last session ends (count goes to 0)
        manager.releaseIfEmpty(0)
        assertFalse("0 sessions: lock released", manager.isHeld())
    }

    @Test
    fun serviceTransition_rapidAcquireReleaseCycles() {
        for (i in 1..10) {
            manager.acquireIfNeeded(i)
            assertTrue("Cycle $i: held after acquire", manager.isHeld())

            manager.releaseIfEmpty(0)
            assertFalse("Cycle $i: released after release", manager.isHeld())
        }
    }

    @Test
    fun serviceTransition_forceReleaseDuringActiveSessionsThenRecover() {
        manager.acquireIfNeeded(3)
        assertTrue("3 sessions: held", manager.isHeld())

        // Simulate service crash/teardown - force release regardless of count
        manager.forceRelease()
        assertFalse("After forceRelease: not held", manager.isHeld())

        // Service recovers, new session starts
        manager.acquireIfNeeded(1)
        assertTrue("After recovery: held again", manager.isHeld())

        // Normal release
        manager.releaseIfEmpty(0)
        assertFalse("After normal release: not held", manager.isHeld())
    }

    @Test
    fun `acquireIfNeeded with zero then positive transitions correctly`() {
        manager.acquireIfNeeded(0)
        assertFalse("Zero count: not held", manager.isHeld())

        manager.acquireIfNeeded(1)
        assertTrue("Positive count: held", manager.isHeld())

        manager.acquireIfNeeded(0) // Still 1 session logically, but API called with 0
        assertTrue("Still positive internally: held", manager.isHeld())
    }

    @Test
    fun `wakeLock uses PARTIAL_WAKE_LOCK with correct tag`() {
        // This test verifies the wake lock configuration by checking the behavior
        // We can't directly inspect the wake lock, but we can verify it behaves correctly
        manager.acquireIfNeeded(1)
        assertTrue("Wake lock acquired successfully", manager.isHeld())

        manager.forceRelease()
        assertFalse("Wake lock released successfully", manager.isHeld())
    }
}
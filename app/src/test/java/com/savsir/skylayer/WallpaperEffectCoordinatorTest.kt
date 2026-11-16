package com.savsir.skylayer

import com.savsir.skylayer.engine.EffectAction
import com.savsir.skylayer.engine.WallpaperEffectCoordinator
import com.savsir.skylayer.engine.WallpaperPlacement
import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperEffectCoordinatorTest {

    @Test
    fun `both screens - starts on wake and keeps running across unlock until screen off`() {
        val coordinator = WallpaperEffectCoordinator()

        assertEquals(
            EffectAction.STOP,
            coordinator.onEngineCreated(
                placement = WallpaperPlacement.BOTH,
                isInteractive = false,
                isKeyguardLocked = true
            )
        )

        // Waking phone starts duration on lock screen
        assertEquals(
            EffectAction.START,
            coordinator.onScreenOn(
                placement = WallpaperPlacement.BOTH,
                isKeyguardLocked = true
            )
        )

        // Unlocking to home screen does NOT restart or stop the running timer
        assertEquals(
            EffectAction.NONE,
            coordinator.onUserPresent(WallpaperPlacement.BOTH)
        )

        // Returning from another app does NOT restart
        assertEquals(
            EffectAction.NONE,
            coordinator.onVisibilityChanged(
                placement = WallpaperPlacement.BOTH,
                becameVisible = false,
                visible = false,
                isInteractive = true,
                isKeyguardLocked = false
            )
        )
        assertEquals(
            EffectAction.NONE,
            coordinator.onVisibilityChanged(
                placement = WallpaperPlacement.BOTH,
                becameVisible = true,
                visible = true,
                isInteractive = true,
                isKeyguardLocked = false
            )
        )

        // Screen off ends session so next wake starts fresh
        assertEquals(
            EffectAction.STOP,
            coordinator.onScreenOff(WallpaperPlacement.BOTH)
        )
        assertEquals(
            EffectAction.START,
            coordinator.onScreenOn(
                placement = WallpaperPlacement.BOTH,
                isKeyguardLocked = true
            )
        )
    }

    @Test
    fun `lock screen only - starts on lock wake and stops immediately when exiting lock screen`() {
        val coordinator = WallpaperEffectCoordinator()

        assertEquals(
            EffectAction.STOP,
            coordinator.onEngineCreated(
                placement = WallpaperPlacement.LOCK_ONLY,
                isInteractive = true,
                isKeyguardLocked = false
            )
        )

        // Waking on lock screen starts effects
        assertEquals(
            EffectAction.START,
            coordinator.onScreenOn(
                placement = WallpaperPlacement.LOCK_ONLY,
                isKeyguardLocked = true
            )
        )

        // Unlocking stops immediately
        assertEquals(
            EffectAction.STOP,
            coordinator.onUserPresent(WallpaperPlacement.LOCK_ONLY)
        )

        // Leaving lock screen visibility also stops immediately and prevents restart until screen off
        coordinator.onScreenOff(WallpaperPlacement.LOCK_ONLY)
        assertEquals(
            EffectAction.START,
            coordinator.onScreenOn(
                placement = WallpaperPlacement.LOCK_ONLY,
                isKeyguardLocked = true
            )
        )
        assertEquals(
            EffectAction.STOP,
            coordinator.onVisibilityChanged(
                placement = WallpaperPlacement.LOCK_ONLY,
                becameVisible = false,
                visible = false,
                isInteractive = true,
                isKeyguardLocked = true
            )
        )
        assertEquals(
            EffectAction.NONE,
            coordinator.onVisibilityChanged(
                placement = WallpaperPlacement.LOCK_ONLY,
                becameVisible = true,
                visible = true,
                isInteractive = true,
                isKeyguardLocked = true
            )
        )
    }

    @Test
    fun `home screen only - waits for unlock and ignores returning from other apps`() {
        val coordinator = WallpaperEffectCoordinator()

        // Waking onto lock screen does NOT start effects
        assertEquals(
            EffectAction.STOP,
            coordinator.onScreenOn(
                placement = WallpaperPlacement.SYSTEM_ONLY,
                isKeyguardLocked = true
            )
        )

        // Passing lock screen starts duration once
        assertEquals(
            EffectAction.START,
            coordinator.onUserPresent(WallpaperPlacement.SYSTEM_ONLY)
        )

        // Duplicate USER_PRESENT does not restart
        assertEquals(
            EffectAction.NONE,
            coordinator.onUserPresent(WallpaperPlacement.SYSTEM_ONLY)
        )

        // Switching to another app and back to home does NOT restart
        assertEquals(
            EffectAction.NONE,
            coordinator.onVisibilityChanged(
                placement = WallpaperPlacement.SYSTEM_ONLY,
                becameVisible = false,
                visible = false,
                isInteractive = true,
                isKeyguardLocked = false
            )
        )
        assertEquals(
            EffectAction.NONE,
            coordinator.onVisibilityChanged(
                placement = WallpaperPlacement.SYSTEM_ONLY,
                becameVisible = true,
                visible = true,
                isInteractive = true,
                isKeyguardLocked = false
            )
        )

        // Locking screen resets session; next wake stays stopped until unlocked again
        assertEquals(
            EffectAction.STOP,
            coordinator.onScreenOff(WallpaperPlacement.SYSTEM_ONLY)
        )
        assertEquals(
            EffectAction.STOP,
            coordinator.onScreenOn(
                placement = WallpaperPlacement.SYSTEM_ONLY,
                isKeyguardLocked = true
            )
        )
        assertEquals(
            EffectAction.START,
            coordinator.onUserPresent(WallpaperPlacement.SYSTEM_ONLY)
        )
    }

    @Test
    fun `home screen only - starts on wake when device has no lock screen`() {
        val coordinator = WallpaperEffectCoordinator()

        assertEquals(
            EffectAction.START,
            coordinator.onScreenOn(
                placement = WallpaperPlacement.SYSTEM_ONLY,
                isKeyguardLocked = false
            )
        )
        assertEquals(
            EffectAction.NONE,
            coordinator.onUserPresent(WallpaperPlacement.SYSTEM_ONLY)
        )
    }

    @Test
    fun `replay on home return restarts effects when returning from any app`() {
        val coordinator = WallpaperEffectCoordinator()

        coordinator.onEngineCreated(
            placement = WallpaperPlacement.BOTH,
            isInteractive = true,
            isKeyguardLocked = false
        )

        // Leaving home screen for another app stops active cycle cleanly
        assertEquals(
            EffectAction.STOP,
            coordinator.onVisibilityChanged(
                placement = WallpaperPlacement.BOTH,
                becameVisible = false,
                visible = false,
                isInteractive = true,
                isKeyguardLocked = false,
                replayOnHomeReturn = true
            )
        )

        // Returning to home screen starts the weather effect again
        assertEquals(
            EffectAction.START,
            coordinator.onVisibilityChanged(
                placement = WallpaperPlacement.BOTH,
                becameVisible = true,
                visible = true,
                isInteractive = true,
                isKeyguardLocked = false,
                replayOnHomeReturn = true
            )
        )

        // LOCK_ONLY placement never replays on home return
        assertEquals(
            EffectAction.NONE,
            coordinator.onVisibilityChanged(
                placement = WallpaperPlacement.LOCK_ONLY,
                becameVisible = true,
                visible = true,
                isInteractive = true,
                isKeyguardLocked = false,
                replayOnHomeReturn = true
            )
        )
    }
}

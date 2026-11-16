package com.savsir.skylayer.engine

internal enum class WallpaperPlacement {
    PREVIEW,
    BOTH,
    LOCK_ONLY,
    SYSTEM_ONLY
}

internal enum class EffectAction {
    NONE,
    START,
    STOP
}

/**
 * Pure state machine deciding when weather effects start or terminate based on where
 * the live wallpaper is assigned (preview, both screens, lock screen only, or home only).
 */
internal class WallpaperEffectCoordinator {

    private var wakeCycleStarted: Boolean = false
    private var lockScreenExitedThisWake: Boolean = false
    private var unlockedThisScreenSession: Boolean = false

    fun onEngineCreated(
        placement: WallpaperPlacement,
        isInteractive: Boolean,
        isKeyguardLocked: Boolean
    ): EffectAction {
        lockScreenExitedThisWake = false
        return when (placement) {
            WallpaperPlacement.PREVIEW -> EffectAction.START
            WallpaperPlacement.BOTH -> {
                if (isInteractive) {
                    wakeCycleStarted = true
                    unlockedThisScreenSession = !isKeyguardLocked
                    EffectAction.START
                } else {
                    wakeCycleStarted = false
                    unlockedThisScreenSession = false
                    EffectAction.STOP
                }
            }
            WallpaperPlacement.LOCK_ONLY -> {
                if (isInteractive && isKeyguardLocked) {
                    wakeCycleStarted = true
                    unlockedThisScreenSession = false
                    EffectAction.START
                } else {
                    wakeCycleStarted = false
                    unlockedThisScreenSession = !isKeyguardLocked
                    EffectAction.STOP
                }
            }
            WallpaperPlacement.SYSTEM_ONLY -> {
                if (isInteractive && !isKeyguardLocked) {
                    unlockedThisScreenSession = true
                    EffectAction.START
                } else {
                    unlockedThisScreenSession = false
                    EffectAction.STOP
                }
            }
        }
    }

    fun onScreenOff(placement: WallpaperPlacement): EffectAction {
        wakeCycleStarted = false
        lockScreenExitedThisWake = false
        unlockedThisScreenSession = false
        return if (placement == WallpaperPlacement.PREVIEW) {
            EffectAction.NONE
        } else {
            EffectAction.STOP
        }
    }

    fun onScreenOn(
        placement: WallpaperPlacement,
        isKeyguardLocked: Boolean
    ): EffectAction {
        return when (placement) {
            WallpaperPlacement.PREVIEW -> EffectAction.START
            WallpaperPlacement.BOTH -> {
                // Starts when phone wakes up and continues across lock -> home until duration ends.
                if (!wakeCycleStarted) {
                    wakeCycleStarted = true
                    EffectAction.START
                } else {
                    EffectAction.NONE
                }
            }
            WallpaperPlacement.LOCK_ONLY -> {
                if (isKeyguardLocked) {
                    if (!lockScreenExitedThisWake && !wakeCycleStarted) {
                        wakeCycleStarted = true
                        EffectAction.START
                    } else {
                        EffectAction.NONE
                    }
                } else {
                    wakeCycleStarted = false
                    lockScreenExitedThisWake = true
                    EffectAction.STOP
                }
            }
            WallpaperPlacement.SYSTEM_ONLY -> {
                if (isKeyguardLocked) {
                    // Still on lock screen; wait until keyguard is dismissed.
                    EffectAction.STOP
                } else if (!unlockedThisScreenSession) {
                    // Screen woke already unlocked (e.g., "None" screen lock).
                    unlockedThisScreenSession = true
                    EffectAction.START
                } else {
                    EffectAction.NONE
                }
            }
        }
    }

    fun onUserPresent(placement: WallpaperPlacement): EffectAction {
        return when (placement) {
            WallpaperPlacement.PREVIEW -> EffectAction.NONE
            WallpaperPlacement.BOTH -> {
                // Usually already started on SCREEN_ON; fallback if USER_PRESENT arrives first.
                if (!wakeCycleStarted) {
                    wakeCycleStarted = true
                    EffectAction.START
                } else {
                    EffectAction.NONE
                }
            }
            WallpaperPlacement.LOCK_ONLY -> {
                wakeCycleStarted = false
                lockScreenExitedThisWake = true
                EffectAction.STOP
            }
            WallpaperPlacement.SYSTEM_ONLY -> {
                if (!unlockedThisScreenSession) {
                    unlockedThisScreenSession = true
                    EffectAction.START
                } else {
                    EffectAction.NONE
                }
            }
        }
    }

    fun onVisibilityChanged(
        placement: WallpaperPlacement,
        becameVisible: Boolean,
        visible: Boolean,
        isInteractive: Boolean,
        isKeyguardLocked: Boolean,
        replayOnHomeReturn: Boolean = false
    ): EffectAction {
        if (placement == WallpaperPlacement.PREVIEW) {
            return if (becameVisible) EffectAction.START else EffectAction.NONE
        }
        if (!visible) {
            return when {
                placement == WallpaperPlacement.LOCK_ONLY -> {
                    wakeCycleStarted = false
                    lockScreenExitedThisWake = true
                    EffectAction.STOP
                }
                replayOnHomeReturn &&
                    (placement == WallpaperPlacement.BOTH || placement == WallpaperPlacement.SYSTEM_ONLY) &&
                    !isKeyguardLocked -> {
                    EffectAction.STOP
                }
                else -> EffectAction.NONE
            }
        }
        if (
            replayOnHomeReturn &&
            (placement == WallpaperPlacement.BOTH || placement == WallpaperPlacement.SYSTEM_ONLY) &&
            becameVisible &&
            isInteractive &&
            !isKeyguardLocked
        ) {
            wakeCycleStarted = true
            unlockedThisScreenSession = true
            return EffectAction.START
        }
        // Returning from another app does not restart effects in BOTH or SYSTEM_ONLY when disabled.
        return if (
            placement == WallpaperPlacement.LOCK_ONLY &&
            becameVisible &&
            isInteractive &&
            isKeyguardLocked &&
            !lockScreenExitedThisWake &&
            !wakeCycleStarted
        ) {
            wakeCycleStarted = true
            EffectAction.START
        } else {
            EffectAction.NONE
        }
    }

    fun onPlacementChanged(
        placement: WallpaperPlacement,
        isInteractive: Boolean,
        isKeyguardLocked: Boolean
    ): EffectAction {
        return if (placement == WallpaperPlacement.LOCK_ONLY && (!isInteractive || !isKeyguardLocked)) {
            wakeCycleStarted = false
            lockScreenExitedThisWake = true
            EffectAction.STOP
        } else {
            EffectAction.NONE
        }
    }

    fun onDurationSettingChanged(
        placement: WallpaperPlacement,
        isInteractive: Boolean,
        isKeyguardLocked: Boolean
    ): EffectAction {
        val shouldStart = when (placement) {
            WallpaperPlacement.PREVIEW -> true
            WallpaperPlacement.BOTH -> isInteractive
            WallpaperPlacement.LOCK_ONLY -> isInteractive && isKeyguardLocked
            WallpaperPlacement.SYSTEM_ONLY -> isInteractive && !isKeyguardLocked
        }
        return if (shouldStart) EffectAction.START else EffectAction.NONE
    }
}

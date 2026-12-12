package com.headswap.desk.dex

/**
 * New installations start on the built-in Android Desktop: Bridge accepts only a DriveDeck signed
 * with its own key, so DriveDeck cannot be the default. Any explicit profile is kept.
 */
internal object DesktopOnboardingPolicy {
    @Suppress("UNUSED_PARAMETER")
    fun initialProfile(saved: Int?, existingPreferences: Boolean): Int = when (saved) {
        DesktopModePolicy.SAMSUNG_DEX, DesktopModePolicy.ANDROID_DESKTOP, DesktopModePolicy.DRIVEDECK -> saved
        else -> DesktopModePolicy.ANDROID_DESKTOP
    }

    fun canComplete(reviewed: Boolean, profileAvailable: Boolean, accessReady: Boolean): Boolean =
        reviewed && profileAvailable && accessReady
}

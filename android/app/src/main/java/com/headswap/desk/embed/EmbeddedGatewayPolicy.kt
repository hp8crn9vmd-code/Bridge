package com.headswap.desk.embed

import com.headswap.desk.dex.DesktopModePolicy
import com.headswap.desk.dex.EmbeddedDisplayPolicy

internal class FullscreenSlotBusyException : IllegalStateException("The previous full-screen window is still open")

/** Pure argument bounds; caller identity and live session generation are checked by the service. */
object EmbeddedGatewayPolicy {
    const val EXPECTED_CALLER_PACKAGE = DesktopModePolicy.DRIVEDECK_PACKAGE
    const val MAX_LEASES = 2

    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val classPattern = Regex("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+")

    /** Activity export/permission checks still apply; only the two desktop hosts cannot embed themselves. */
    fun allowsLauncherPackage(targetPackage: String, headSwapPackage: String): Boolean =
        targetPackage != headSwapPackage && targetPackage != DesktopModePolicy.DRIVEDECK_PACKAGE

    fun requireParent(mode: Int, requestedParentDisplayId: Int, ownedParentDisplayId: Int, ownDesktop: Boolean = false) {
        val requiredMode = if (ownDesktop) DesktopModePolicy.ANDROID_DESKTOP else DesktopModePolicy.DRIVEDECK
        require(mode == requiredMode) { "Parent does not belong to this desktop profile" }
        require(requestedParentDisplayId > 0 && ownedParentDisplayId > 0 &&
            requestedParentDisplayId == ownedParentDisplayId) { "Parent display is not the owned desktop" }
    }

    internal fun requireComponentChild(mode: Int, fullscreen: Boolean, activityDisplay: Int, parent: Int, child: Int) {
        requireParent(mode, activityDisplay, parent, ownDesktop = true)
        check(!fullscreen) { "The DriveDeck window does not belong to the Bridge desktop" }
        EmbeddedDisplayPolicy.requireChildId(child, parent)
    }

    fun requireGeometry(width: Int, height: Int, density: Int) {
        EmbeddedDisplayPolicy.requireSize(width, height, density)
    }

    /** Count includes leases being created or retired until their producer is confirmed closed. */
    fun requireCanAllocate(activeLeaseCount: Int) {
        require(activeLeaseCount in 0 until MAX_LEASES) { "No embedded display lease is available" }
    }

    internal fun requireFullscreenCaller(mode: Int, uid: Int, appUid: Int) {
        if (uid != appUid || !EmbeddedDisplayPolicy.supportsChildren(mode)) {
            throw SecurityException("The full-screen window is available only to Bridge in the Android Desktop or DriveDeck profile")
        }
    }

    /** Accepts full class names, including classes whose namespace differs from the APK package. */
    fun requireComponent(packageName: String, className: String) {
        require(packagePattern.matches(packageName) && classPattern.matches(className)) {
            "Expected an explicit package and full activity class name"
        }
    }
}

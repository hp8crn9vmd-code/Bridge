package com.headswap.desk.dex

/** Permission adoption changes permission checks, never Linux identity or display ownership. */
internal object DelegatedDesktopPolicy {
    const val ADD_TRUSTED_DISPLAY = "android.permission.ADD_TRUSTED_DISPLAY"
    const val INJECT_EVENTS = "android.permission.INJECT_EVENTS"
    const val REAL_GET_TASKS = "android.permission.REAL_GET_TASKS"

    fun requireOwner(processUid: Int, appUid: Int, callerUid: Int) {
        if (appUid % 100000 < 10000 || processUid != appUid || callerUid != appUid) {
            throw SecurityException("The desktop service is available only to its own app")
        }
    }

    fun requirePermissions(trustedDisplay: Boolean, input: Boolean) {
        if (!trustedDisplay || !input) throw SecurityException("Desktop access ended; start the access service again")
    }

    fun requireMode(mode: Int) {
        DesktopModePolicy.requireMode(mode)
        require(mode != DesktopModePolicy.SAMSUNG_DEX) { "This service supports Android Desktop and DriveDeck; Samsung DeX requires Shizuku" }
    }

    data class Component(val packageName: String, val className: String, val ownActivity: Boolean)

    fun desktopComponent(mode: Int, displayId: Int, appPackage: String): Component {
        requireMode(mode)
        require(displayId > 0) { "Launching on the primary display is not allowed" }
        EmbeddedDisplayPolicy.requirePackage(appPackage)
        return if (mode == DesktopModePolicy.DRIVEDECK) {
            Component(DesktopModePolicy.DRIVEDECK_PACKAGE, DesktopModePolicy.DRIVEDECK_HOME_CLASS, false)
        } else Component(appPackage, DesktopModePolicy.ANDROID_HOME_CLASS, true)
    }

    data class Task(val displayId: Int, val userId: Int, val basePackage: String?, val topPackage: String?)

    /** null means unavailable/filtered, not an empty display. Never examine another display or user. */
    fun taskState(id: Int, userId: Int, packageName: String, permitted: Boolean, tasks: List<Task>?): Int {
        require(id > 0) { "Checking the primary display is not allowed" }
        EmbeddedDisplayPolicy.requirePackage(packageName)
        if (!permitted || tasks == null) return -1
        val owned = tasks.filter { it.displayId == id && it.userId == userId }
        val foreground = owned.firstOrNull()?.topPackage
        return when {
            foreground == packageName -> 2
            // Maps can hand its route to the separate Navigator in the same child. Defer
            // automatic restore/Back decisions; only an explicit selection should reopen Maps.
            packageName == "ru.yandex.yandexmaps" && foreground == "ru.yandex.yandexnavi" -> -1
            owned.any { it.basePackage == packageName || it.topPackage == packageName } -> 1
            else -> 0
        }
    }
}

/** Every successful caller receives producer-release ACK, including concurrent/repeated destroy. */
internal class DelegatedShutdownGate {
    @Volatile var started = false
        private set
    private var failure: Throwable? = null

    fun requireOpen() {
        check(!started) { "The desktop service has already ended" }
    }

    @Synchronized fun close(release: () -> Unit) {
        if (started) {
            failure?.let { throw it }
            return
        }
        started = true
        try { release() }
        catch (error: Throwable) {
            failure = error
            throw error
        }
    }
}

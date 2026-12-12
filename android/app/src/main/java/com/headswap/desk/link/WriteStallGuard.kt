package com.headswap.desk.link

/**
 * Roadmap 1.3: when the head unit stops reading, one USB write blocks (a 168 KB frame waited 56 s in the 12.12 log).
 * Control messages share that endpoint, so nothing can be sent around the write; what can be saved is the encoder's
 * work. After [suspendAfterMs] of one blocked video write the encoder input is suspended; when writes move again it is
 * resumed with a key frame, so the head unit gets a clean, current picture instead of a backlog.
 *
 * Pure: the session polls [update] with the age of the current video write.
 */
class WriteStallGuard(private val suspendAfterMs: Long = SUSPEND_AFTER_MS) {
    enum class Action { SUSPEND, RESUME }

    var suspended = false
        private set
    /** Stalls that reached [suspendAfterMs] in this session. */
    var stalls = 0
        private set

    fun update(videoWriteAgeMs: Long): Action? = when {
        !suspended && videoWriteAgeMs >= suspendAfterMs -> {
            suspended = true
            stalls++
            Action.SUSPEND
        }
        suspended && videoWriteAgeMs < suspendAfterMs -> {
            suspended = false
            Action.RESUME
        }
        else -> null
    }

    companion object {
        const val SUSPEND_AFTER_MS = 5_000L
        const val POLL_MS = 250L
    }
}

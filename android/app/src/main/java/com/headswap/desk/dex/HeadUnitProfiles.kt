package com.headswap.desk.dex

import java.security.MessageDigest

/**
 * Roadmap 3.1 and 3.5: desktop display settings remembered per head unit.
 *
 * A head unit is recognised by its transport label (for USB: the accessory's manufacturer, model, description,
 * version and serial), reduced to a short hash so no identifier is stored in clear. The desktop size and interface
 * size the user picks while a head unit is the current one are saved for that unit only, and applied automatically
 * the next time it connects. A unit never seen before starts from the global defaults (automatic size and DPI).
 */
object HeadUnitProfiles {
    /** Stable key for a transport label; null when there is nothing to recognise. */
    fun key(label: String?): String? {
        val normalized = label?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() } ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** Preference name of one per-unit value. Keys are hex, so names cannot collide with global settings. */
    fun pref(key: String, name: String): String {
        require(valid(key)) { "Invalid head unit key" }
        return "hu.$key.$name"
    }

    fun valid(key: String?): Boolean = key != null && KEY.matches(key)

    private val KEY = Regex("[0-9a-f]{16}")

    // The global names are kept as they were before profiles, so existing settings become every unit's default.
    const val RESOLUTION = "desktop_resolution"
    const val CUSTOM_SIZE = "desktop_custom_size"
    const val DENSITY = "desktop_density"
}

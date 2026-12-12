package com.headswap.desk.update

import org.json.JSONArray

/** Only published Bridge releases that actually contain the Bridge APK can be offered. */
object UpdateLogic {
    /** Bridge's own releases: the app updates itself only from here (tag vX.Y.Z, asset Bridge-X.Y.Z.apk). */
    const val REPO = "hp8crn9vmd-code/Bridge"
    const val API_RELEASES = "https://api.github.com/repos/$REPO/releases"
    /** Where the DriveDeck component is still published; unchanged by the move of app updates to [REPO]. */
    const val COMPONENT_REPO = "SadykovIV/headswap_desk"
    const val CHECK_INTERVAL_MS = 6 * 3600_000L
    const val RETRY_MS = 3600_000L

    private val tagPattern = Regex("""v(\d+\.\d+\.\d+)""")

    fun apkName(version: String) = "Bridge-$version.apk"

    class Release private constructor(val tag: String, val version: String, val apkName: String) {
        val apkUrl get() = "https://github.com/$REPO/releases/download/$tag/$apkName"

        companion object {
            /** Saved HeadSwap Desktop releases from the upstream repository no longer match and are dropped. */
            fun fromTag(tag: String?, apkName: String?): Release? {
                val v = tagPattern.matchEntire(tag ?: return null)?.groupValues?.get(1) ?: return null
                if (parseVersion(v) == null) return null
                return if (apkName == apkName(v)) Release(tag, v, apkName) else null
            }
        }
    }

    fun parseVersion(s: String): List<Int>? {
        val m = Regex("""^[vV]?(\d+(?:\.\d+)*)""").find(s.trim()) ?: return null
        return m.groupValues[1].split('.').map { it.toIntOrNull() ?: return null }
    }

    /** Numeric comparison; 0.2.13-desktop-experimental is the installed version of release v0.2.13. */
    fun isNewer(remote: String, local: String): Boolean {
        val r = parseVersion(remote) ?: return false
        val l = parseVersion(local) ?: return false
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** Only published, non-prerelease releases (test builds are prereleases). A lone DriveDeck, HeadSwap Desktop, or renamed APK is not an update. */
    fun newestInPage(page: JSONArray, previous: Release? = null): Release? {
        var best = previous
        for (i in 0 until page.length()) {
            val item = page.optJSONObject(i) ?: continue
            if (item.optBoolean("draft") || item.optBoolean("prerelease")) continue
            val tag = item.optString("tag_name")
            val assets = item.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                if (asset.optString("state") != "uploaded") continue
                val rel = Release.fromTag(tag, asset.optString("name")) ?: continue
                if (asset.optString("browser_download_url") != rel.apkUrl) continue
                if (best == null || isNewer(rel.version, best.version)) best = rel
            }
        }
        return best
    }

    fun shouldCheck(enabled: Boolean, lastCheckMs: Long, nowMs: Long): Boolean =
        enabled && (nowMs - lastCheckMs >= CHECK_INTERVAL_MS || nowMs < lastCheckMs)
}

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

    class Release private constructor(val tag: String, val version: String, val apkName: String,
                                      /** The release description (Markdown), shown before downloading. */
                                      val notes: String = "") {
        val apkUrl get() = "https://github.com/$REPO/releases/download/$tag/$apkName"

        companion object {
            /** Saved HeadSwap Desktop releases from the upstream repository no longer match and are dropped. */
            fun fromTag(tag: String?, apkName: String?, notes: String? = null): Release? {
                val v = tagPattern.matchEntire(tag ?: return null)?.groupValues?.get(1) ?: return null
                if (parseVersion(v) == null) return null
                return if (apkName == apkName(v)) Release(tag, v, apkName, notes.orEmpty().take(MAX_NOTES)) else null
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
                val rel = Release.fromTag(tag, asset.optString("name"), item.optString("body")) ?: continue
                if (asset.optString("browser_download_url") != rel.apkUrl) continue
                if (best == null || isNewer(rel.version, best.version)) best = rel
            }
        }
        return best
    }

    const val MAX_NOTES = 8000
    private val langMarker = Regex("""<!--\s*lang:([a-z]{2})\s*-->""")

    /**
     * Roadmap 5.6: the release description in the app's language. A description may hold several languages, each
     * section opened by a `<!-- lang:xx -->` marker; text before the first marker is shared. The section for [lang]
     * is picked, else English, else the whole text. Markdown is reduced to plain text for a dialog.
     */
    fun notesFor(body: String, lang: String): String {
        val markers = langMarker.findAll(body).toList()
        val text = if (markers.isEmpty()) body else {
            val shared = body.substring(0, markers.first().range.first)
            val sections = markers.mapIndexed { i, m ->
                val end = markers.getOrNull(i + 1)?.range?.first ?: body.length
                m.groupValues[1] to body.substring(m.range.last + 1, end)
            }.toMap()
            shared + (sections[lang] ?: sections["en"] ?: sections.values.first())
        }
        return text.lines().map { line ->
            line.replace(Regex("^#{1,6}\\s*"), "").replace(Regex("^\\s*[-*]\\s+"), "• ")
                .replace("**", "").replace("`", "").replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    fun shouldCheck(enabled: Boolean, lastCheckMs: Long, nowMs: Long): Boolean =
        enabled && (nowMs - lastCheckMs >= CHECK_INTERVAL_MS || nowMs < lastCheckMs)
}

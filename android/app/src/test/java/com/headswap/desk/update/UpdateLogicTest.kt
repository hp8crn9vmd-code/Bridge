package com.headswap.desk.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {
    // Bridge releases: tag vX.Y.Z with the asset Bridge-X.Y.Z.apk next to SHA256SUMS.txt.
    private val owner = "https://github.com/hp8crn9vmd-code/Bridge"
    private fun bridge(v: String) = "Bridge-$v.apk"
    private fun release(v: String, vararg files: String, draft: Boolean = false, prerelease: Boolean = false, repo: String = owner) =
        JSONObject().put("tag_name", "v$v").put("draft", draft).put("prerelease", prerelease).put("assets",
            JSONArray().apply { files.forEach { name ->
                put(JSONObject().put("name", name).put("state", "uploaded")
                    .put("browser_download_url", "$repo/releases/download/v$v/$name"))
            } })

    private fun page(vararg items: JSONObject) = JSONArray(items.toList())

    @Test fun readsReleasesFromBridgeRepository() {
        assertEquals("hp8crn9vmd-code/Bridge", UpdateLogic.REPO)
        assertEquals("https://api.github.com/repos/hp8crn9vmd-code/Bridge/releases", UpdateLogic.API_RELEASES)
        val rel = UpdateLogic.newestInPage(page(release("0.7.3", "SHA256SUMS.txt", bridge("0.7.3"))))!!
        assertEquals("0.7.3", rel.version)
        assertEquals("$owner/releases/download/v0.7.3/Bridge-0.7.3.apk", rel.apkUrl)
        assertEquals(rel.apkUrl, UpdateLogic.Release.fromTag(rel.tag, rel.apkName)?.apkUrl)
    }

    @Test fun neverOffersUpstreamOtherOrMismatchedApk() {
        assertNull(UpdateLogic.newestInPage(page(
            release("0.7.3", "DriveDeck-HeadSwap-0.6.7-code263.apk"),
            release("3.0.0", "headswap-3.0.0.apk"),
            release("0.8.0", "HeadSwap-Desktop-0.8.0.apk"),
            release("0.7.4", bridge("0.7.3")),
            release("0.7.3", bridge("0.7.3"), repo = "https://github.com/SadykovIV/headswap_desk"),
        )))
    }

    @Test fun savedUpstreamReleaseIsDropped() {
        assertNull(UpdateLogic.Release.fromTag("v0.5.1", null))
        assertNull(UpdateLogic.Release.fromTag("v0.5.1", "HeadSwap-Desktop-0.5.1.apk"))
        assertNull(UpdateLogic.Release.fromTag("v0.5.1", "HeadSwap-Desktop-0.5.1-experimental.apk"))
        assertNull(UpdateLogic.Release.fromTag("v0.7.3", bridge("0.7.2")))
    }

    @Test fun checksTagAndAssetStateBeforeOfferingDownload() {
        assertNull(UpdateLogic.Release.fromTag("v0.7.3/../../other", bridge("0.7.3")))
        assertNull(UpdateLogic.Release.fromTag("v0.7.3-beta3", bridge("0.7.3")))
        assertNull(UpdateLogic.Release.fromTag("0.7.3", bridge("0.7.3")))
        val incomplete = release("0.7.3", bridge("0.7.3"))
        incomplete.getJSONArray("assets").getJSONObject(0).put("state", "starter")
        assertNull(UpdateLogic.newestInPage(page(incomplete)))
    }

    @Test fun ordersNumericallyAcrossPagesIgnoringDraftsPrereleasesAndOtherReleases() {
        val first = UpdateLogic.newestInPage(page(release("0.9.9", bridge("0.9.9"), draft = true),
            release("0.9.0", bridge("0.9.0"), prerelease = true),
            release("0.8.1", "DriveDeck.apk"), release("0.7.9", bridge("0.7.9"))))
        val second = UpdateLogic.newestInPage(page(release("0.7.10", bridge("0.7.10")),
            release("0.7.2", bridge("0.7.2"))), first)
        assertEquals("0.7.10", second?.version)
        assertEquals("0.7.10", UpdateLogic.newestInPage(JSONArray(), second)?.version)
    }

    @Test fun comparesInstalledVersionNumerically() {
        assertFalse(UpdateLogic.isNewer("0.7.2", "0.7.2"))
        assertTrue(UpdateLogic.isNewer("0.7.3", "0.7.2"))
        assertTrue(UpdateLogic.isNewer("0.7.10", "0.7.9"))
        assertFalse(UpdateLogic.isNewer("0.7.1", "0.7.2"))
        assertFalse(UpdateLogic.isNewer("latest", "0.7.2"))
        assertFalse(UpdateLogic.isNewer("0.7.2", "?"))
    }

    @Test fun optOutAndCheckIntervals() {
        val now = 100 * 3600_000L
        assertFalse(UpdateLogic.shouldCheck(false, 0, now))
        assertTrue(UpdateLogic.shouldCheck(true, 0, now))
        assertFalse(UpdateLogic.shouldCheck(true, now, now + UpdateLogic.CHECK_INTERVAL_MS - 1))
        assertTrue(UpdateLogic.shouldCheck(true, now, now + UpdateLogic.CHECK_INTERVAL_MS))
        assertTrue(UpdateLogic.shouldCheck(true, now, now - 1))
        val retry = now - UpdateLogic.CHECK_INTERVAL_MS + UpdateLogic.RETRY_MS
        assertFalse(UpdateLogic.shouldCheck(true, retry, now + UpdateLogic.RETRY_MS - 1))
        assertTrue(UpdateLogic.shouldCheck(true, retry, now + UpdateLogic.RETRY_MS))
    }
}

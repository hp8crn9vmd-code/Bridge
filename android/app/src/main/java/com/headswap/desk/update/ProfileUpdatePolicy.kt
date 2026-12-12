package com.headswap.desk.update

import java.net.URI

internal object ProfileUpdatePolicy {
    fun publisherPage(value: Any?): String? {
        val url = (value as? String)?.takeIf { it.length in 1..2048 } ?: return null
        val uri = try { URI(url) } catch (_: Exception) { return null }
        return url.takeIf { uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty() &&
            uri.rawUserInfo == null && uri.port in listOf(-1, 443) }
    }

    fun checkArchive(pkg: String, pins: Set<String>, currentCode: Long, archivePkg: String,
                     archivePins: Set<String>, archiveCode: Long, compatible: Boolean) {
        check(pkg == archivePkg) { "This APK belongs to another app. Expected $pkg." }
        check(pins.isNotEmpty() && archivePins == pins) { "The APK signature differs from the installed component’s signature." }
        check(archiveCode > currentCode) { "Choose an APK with a version code above $currentCode." }
        check(compatible) { "The APK does not contain a compatible entry point for the installed profile." }
    }
}

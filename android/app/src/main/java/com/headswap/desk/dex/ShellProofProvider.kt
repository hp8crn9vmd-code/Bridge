package com.headswap.desk.dex

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import com.headswap.desk.AppLog
import java.io.File
import java.io.FileNotFoundException

/**
 * Access for the ADB shell only: read-only for the fixed private records in [ShellProof.Item], and read/replace/delete
 * for the result of one activation request. Activation and recovery prove they reach this installation, and the phone
 * launcher reports its result, without run-as (and therefore without a debuggable build).
 */
class ShellProofProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val caller = Binder.getCallingUid()
        if (!ShellProof.callerAllowed(caller)) throw SecurityException("Shell only")
        statusToken(uri)?.let { token -> return openStatus(token, mode) }
        if (mode != "r") throw SecurityException("Read only")
        val item = ShellProof.Item.fromSegment(uri.pathSegments.singleOrNull() ?: "")
            ?: throw FileNotFoundException("Unknown record")
        val bytes = read(item) ?: throw FileNotFoundException("No record")
        // Heartbeats are polled; one line per record and process is enough to show which proof path ran.
        if (logged.add(item)) AppLog.i("SHELL PROOF read item=${item.segment} via=provider", false)
        return pipeOut(bytes)
    }

    /** Token of an {@code activation-status/<token>} URI, or null for any other URI. */
    private fun statusToken(uri: Uri): String? {
        val segments = uri.pathSegments
        if (segments.size != 2 || segments[0] != ShellProof.STATUS_SEGMENT) return null
        return segments[1].takeIf { PhoneActivationPolicy.validToken(it) } ?: throw FileNotFoundException("Invalid token")
    }

    /** Read, or atomically replace, the result of one activation request (what run-as cat / cat > tmp && mv did). */
    private fun openStatus(token: String, mode: String): ParcelFileDescriptor {
        val dir = requireNotNull(context).dataDir
        val status = File(dir, PhoneActivationPolicy.statusPath(token))
        if (mode == "r") {
            val bytes = if (status.isFile) bounded(status) else null
            return pipeOut(bytes ?: throw FileNotFoundException("No status"))
        }
        if (mode != "w" && mode != "wt") throw SecurityException("Unsupported mode")
        val (source, sink) = ParcelFileDescriptor.createPipe()
        Thread({
            runCatching {
                val data = ParcelFileDescriptor.AutoCloseInputStream(source).use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        check(out.size() + n <= MAX_STATUS_BYTES) { "Oversized status" }
                        out.write(buffer, 0, n)
                    }
                    out.toByteArray()
                }
                val temporary = File(status.path + ".tmp")
                status.parentFile?.mkdirs()
                temporary.writeBytes(data)
                check(temporary.renameTo(status)) { "Could not publish status" }
                AppLog.i("SHELL PROOF status written via=provider", false)
            }
        }, "shell-proof-status").start()
        return sink
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        if (!ShellProof.callerAllowed(Binder.getCallingUid())) throw SecurityException("Shell only")
        val token = statusToken(uri) ?: return 0
        val status = File(requireNotNull(context).dataDir, PhoneActivationPolicy.statusPath(token))
        return listOf(status, File(status.path + ".tmp")).count { it.delete() }
    }

    private fun pipeOut(bytes: ByteArray): ParcelFileDescriptor {
        val (source, sink) = ParcelFileDescriptor.createPipe()
        Thread({
            // The reader may leave early (timeout); a broken pipe must not crash the app.
            runCatching { ParcelFileDescriptor.AutoCloseOutputStream(sink).use { it.write(bytes) } }
        }, "shell-proof").start()
        return source
    }

    private fun read(item: ShellProof.Item): ByteArray? {
        val context = context ?: return null
        if (item == ShellProof.Item.UID) return Process.myUid().toString().toByteArray(Charsets.US_ASCII)
        val dir = context.dataDir
        if (item == ShellProof.Item.HUD_PREFS) {
            val prefs = File(dir, "shared_prefs")
            if (!prefs.exists()) return EMPTY_PREFS
            val main = File(dir, item.path)
            val backup = File(dir, item.path + ".bak")
            val file = if (backup.exists()) backup else main
            return if (file.isFile) bounded(file) else EMPTY_PREFS
        }
        val file = File(dir, item.path)
        return if (file.isFile) bounded(file) else null
    }

    private fun bounded(file: File): ByteArray? {
        if (file.length() > ShellProof.MAX_BYTES) return null
        return file.readBytes()
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    private companion object {
        val logged: MutableSet<ShellProof.Item> = java.util.Collections.synchronizedSet(HashSet())
        const val MAX_STATUS_BYTES = 8192
        val EMPTY_PREFS = "<map/>".toByteArray(Charsets.US_ASCII)
    }
}

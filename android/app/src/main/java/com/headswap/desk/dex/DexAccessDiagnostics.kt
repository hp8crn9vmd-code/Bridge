package com.headswap.desk.dex

import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.channels.InterruptedByTimeoutException
import java.util.Locale
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLProtocolException

enum class DexAccessStage {
    VALIDATE, IDENTITY, PAIR_CONNECT, PAIR_HANDSHAKE, PROBE_CONNECT, PROBE_SHELL, CONNECT
}

enum class DexAccessReason {
    INVALID_HOST, INVALID_PORT, INVALID_CODE, REFUSED, TIMEOUT, NETWORK_UNREACHABLE,
    PERMISSION_DENIED, TLS_HANDSHAKE, TLS_PROTOCOL, TLS_PROVIDER, PAIR_REJECTED,
    CONNECTION_CLOSED, IDENTITY_FAILURE, SHELL_REJECTED, IO_FAILURE, INTERNAL,
    AUTHORIZATION_REJECTED, TLS_VERSION_UNSUPPORTED, LOCAL_ADB_CONFIGURATION, LOCAL_ADB_RESTORE_REQUIRED,
    USB_DEBUGGING_DISABLED
}

/** Deliberately omits the raw cause: library errors can carry pairing material. */
class DexAccessException(val stage: DexAccessStage, val reason: DexAccessReason) : IOException(
    "${DexAccessDiagnostics.stageLabel(stage)}: ${DexAccessDiagnostics.reasonLabel(reason, stage)} [$stage/$reason]"
)

internal object DexAccessDiagnostics {
    fun stageLabel(stage: DexAccessStage): String = when (stage) {
        DexAccessStage.VALIDATE -> "Checking parameters"
        DexAccessStage.IDENTITY -> "Saved ADB key"
        DexAccessStage.PAIR_CONNECT -> "Connecting to the pairing port"
        DexAccessStage.PAIR_HANDSHAKE -> "Secure pairing"
        DexAccessStage.PROBE_CONNECT, DexAccessStage.CONNECT -> "Connecting to main debugging"
        DexAccessStage.PROBE_SHELL -> "Checking Android shell access"
    }

    fun reasonLabel(reason: DexAccessReason, stage: DexAccessStage): String {
        val pairing = stage == DexAccessStage.PAIR_CONNECT || stage == DexAccessStage.PAIR_HANDSHAKE
        val endpointHint = if (pairing) "Reopen the pairing code window and check the current IP and port shown there; keep it open" else
            "Check the IP and main port on the “Wireless debugging” screen; the port from the code window does not work here"
        return when (reason) {
        DexAccessReason.INVALID_HOST -> "enter this phone’s IP from the debugging settings or 127.0.0.1; other devices’ addresses are not allowed"
        DexAccessReason.INVALID_PORT -> "the port must be a number from 1 to 65535"
        DexAccessReason.INVALID_CODE -> "a 6-digit code from the open system pairing window is required"
        DexAccessReason.REFUSED -> "the phone does not accept connections on this port. $endpointHint"
        DexAccessReason.TIMEOUT -> "timed out. Check the current port, the IP and that wireless debugging is on"
        DexAccessReason.NETWORK_UNREACHABLE -> "the phone’s address is unreachable. Check the Wi-Fi connection and the IP"
        DexAccessReason.PERMISSION_DENIED -> "Android did not allow the network connection. Allow local network access if the system asks for it"
        DexAccessReason.TLS_HANDSHAKE -> "the phone did not complete the secure connection. Activate again; if the error persists, send the log"
        DexAccessReason.TLS_PROTOCOL -> "the secure exchange with debugging failed. Activate again; if the error persists, send the log from Settings"
        DexAccessReason.AUTHORIZATION_REJECTED -> if (pairing)
            "the phone rejected pairing. Open a new code window and try again"
            else "the phone rejected the saved pairing. Choose “Pair again” and enter a new code; there is no need to clear app data"
        DexAccessReason.TLS_VERSION_UNSUPPORTED -> "debugging rejected the required secure connection version. Send the log so firmware compatibility can be checked"
        DexAccessReason.TLS_PROVIDER -> "Android’s TLS component did not complete the exchange. Save the log for a compatibility check"
        DexAccessReason.PAIR_REJECTED -> "the code was not accepted or the pairing window is closed. Reopen it and enter the current code and port"
        DexAccessReason.CONNECTION_CLOSED -> "the phone closed the connection. $endpointHint"
        DexAccessReason.IDENTITY_FAILURE -> "could not read or create the app key. Save the log; do not clear app data"
        DexAccessReason.SHELL_REJECTED -> "pairing did not grant shell access. Check the main port and the list of paired devices"
        DexAccessReason.IO_FAILURE -> "communication with the phone failed. Save the log with the failed step"
        DexAccessReason.LOCAL_ADB_CONFIGURATION -> "could not enable recovery without Wi-Fi. It requires Bridge’s own pairing and the regular debugging configuration; another app’s existing setup is not replaced. Send the log, or turn off this option and activate again"
        DexAccessReason.LOCAL_ADB_RESTORE_REQUIRED -> "regular debugging mode is not confirmed. Turn on Wi-Fi and choose “Activation → Fix activation setup”. If debugging is unavailable, run adb usb on a computer"
        DexAccessReason.USB_DEBUGGING_DISABLED -> DesktopUsbDebugging.MISSING
        DexAccessReason.INTERNAL -> "internal error while preparing the connection. Save the log"
        }
    }

    fun chain(error: Throwable): List<Throwable> {
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        val result = mutableListOf<Throwable>()
        var cursor: Throwable? = error
        while (cursor != null && result.size < 8 && seen.add(cursor)) {
            result += cursor
            cursor = cursor.cause
        }
        return result
    }

    fun classify(error: Throwable): DexAccessReason {
        if (error is DexAccessException) return error.reason
        val causes = chain(error)
        // Inspect known platform tokens only; never return or log arbitrary exception messages.
        if (causes.any { it is SecurityException || it.message.orEmpty().contains("EACCES") || it.message.orEmpty().contains("EPERM") }) return DexAccessReason.PERMISSION_DENIED
        if (causes.any { it is SocketTimeoutException || it is InterruptedByTimeoutException || it is java.util.concurrent.TimeoutException || it.message.orEmpty().contains("ETIMEDOUT") }) return DexAccessReason.TIMEOUT
        if (causes.any { it is NoRouteToHostException || it.message.orEmpty().contains("ENETUNREACH") || it.message.orEmpty().contains("EHOSTUNREACH") }) return DexAccessReason.NETWORK_UNREACHABLE
        if (causes.any { it is ConnectException || it.message.orEmpty().contains("ECONNREFUSED") }) return DexAccessReason.REFUSED
        // Keep diagnostics loadable on the project's JDK 17 host tests. Kadb's Android
        // artifact contains Java 25 bytecode before D8 conversion; referencing its exception
        // types here would load them even while classifying an unrelated platform error.
        if (causes.any { isAdbAuthorizationFailure(it.javaClass.name) }) return DexAccessReason.AUTHORIZATION_REJECTED
        when (tlsSignal(error)) {
            TlsSignal.CERTIFICATE_REQUIRED, TlsSignal.UNKNOWN_CA, TlsSignal.CERTIFICATE_UNKNOWN,
            TlsSignal.BAD_CERTIFICATE, TlsSignal.ACCESS_DENIED -> return DexAccessReason.AUTHORIZATION_REJECTED
            TlsSignal.PROTOCOL_VERSION -> return DexAccessReason.TLS_VERSION_UNSUPPORTED
            else -> Unit
        }
        if (causes.any { it is SSLProtocolException }) return DexAccessReason.TLS_PROTOCOL
        if (causes.any { it is SSLHandshakeException }) return DexAccessReason.TLS_HANDSHAKE
        if (causes.any { it is SSLException }) return DexAccessReason.TLS_PROVIDER
        if (causes.any { it.message.orEmpty().contains("exportKeyingMaterial") || it.message.orEmpty().contains("Conscrypt") }) return DexAccessReason.TLS_PROVIDER
        if (causes.any {
                it.message.orEmpty().contains("Could not exchange peer info") ||
                    it.message.orEmpty().contains("Exchanging message wasn't successful")
            }) return DexAccessReason.PAIR_REJECTED
        if (causes.any { it is SocketException || it is EOFException }) return DexAccessReason.CONNECTION_CLOSED
        return if (causes.any { it is IOException }) DexAccessReason.IO_FAILURE else DexAccessReason.INTERNAL
    }

    internal fun isAdbAuthorizationFailure(typeName: String): Boolean = typeName in setOf(
        "com.flyfishxu.kadb.exception.AdbPairAuthException",
        "com.flyfishxu.kadb.exception.AdbAuthException",
    )

    /** Whitelisted TLS alerts only. Neither arbitrary exception messages nor credentials escape. */
    enum class TlsSignal {
        CERTIFICATE_REQUIRED, UNKNOWN_CA, CERTIFICATE_UNKNOWN, BAD_CERTIFICATE, ACCESS_DENIED,
        PROTOCOL_VERSION, WRONG_VERSION_NUMBER, BAD_RECORD_MAC, DECRYPTION_FAILED, UNEXPECTED_MESSAGE,
        HANDSHAKE_FAILURE, NONE
    }

    fun tlsSignal(error: Throwable): TlsSignal {
        val causes = chain(error)
        if (causes.none { it is SSLException }) return TlsSignal.NONE
        for (cause in causes) {
            val tokens = cause.message.orEmpty().uppercase(Locale.ROOT).replace(Regex("[^A-Z0-9]+"), "_")
            for (signal in TlsSignal.entries) {
                if (signal != TlsSignal.NONE && Regex("(^|_)${signal.name}(_|$)").containsMatchIn(tokens)) return signal
            }
        }
        return TlsSignal.NONE
    }

    /** Only exception class names and our own frame names/line numbers, never messages. */
    fun safeTrace(error: Throwable): String = chain(error).joinToString(" <- ") { cause ->
        val name = cause.javaClass.simpleName.filter { it.isLetterOrDigit() || it == '_' }.take(80)
        fun frameName(value: String) = value.filter { it.isLetterOrDigit() || it in "_$<>" }.take(80)
        val frames = cause.stackTrace.filter { it.className.startsWith("com.headswap.desk.") }
            .take(5).joinToString(",") { "${frameName(it.className.substringAfterLast('.'))}.${frameName(it.methodName)}:${it.lineNumber}" }
        if (frames.isEmpty()) name else "$name{$frames}"
    }
}

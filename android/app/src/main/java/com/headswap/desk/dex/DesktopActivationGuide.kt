package com.headswap.desk.dex

/** User-visible commands, with Android substitutions quoted for the host shell. */
internal object DesktopActivationGuide {
    const val PLATFORM_TOOLS_URL = "https://developer.android.com/tools/releases/platform-tools"
    fun command(windows: Boolean, audio: Boolean, screen: Boolean): String {
        val adb = if (windows) ".\\adb.exe" else "./adb"
        val flags = (if (audio) " --audio" else "") + (if (screen) " --screen" else "")
        return "$adb -d shell 'CLASSPATH=\$(pm path com.headswap.desk | cut -d: -f2 | head -n 1) app_process / com.headswap.desk.dex.ManualAccessLauncher$flags'"
    }
    fun instructions(audio: Boolean, screen: Boolean): String = """
        1. Install Android Platform Tools from the Android Developers website and open a terminal in the platform-tools folder.
        2. Turn on “USB debugging” in the phone’s Developer options. Connect the USB cable and allow the computer access on the phone.
        3. Check the connection:

        Windows PowerShell:
        .\adb.exe devices

        macOS / Linux:
        ./adb devices

        4. Run the one command for your system:

        Windows PowerShell:
        ${command(true, audio, screen)}

        macOS / Linux:
        ${command(false, audio, screen)}

        5. Wait for HEADSWAP_READY. Then connect the phone to CarLife.

        The command matches the selected sound and panel control settings. After a restart or an app update, activate again. Recovering the independent display service on Android 17 may need Wi-Fi and wireless debugging.
    """.trimIndent()
}

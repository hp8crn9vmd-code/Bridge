package com.headswap.desk.dex

import android.app.Activity
import android.app.AlertDialog
import android.widget.CheckBox
import com.headswap.desk.component.DesktopComponentEntry
import com.headswap.desk.component.DesktopComponents

/** Profile names belong to the phone UI. Independent profiles run on the Android Desktop engine. */
internal object DesktopProfilePicker {
    fun name(entry: DesktopComponentEntry) = when {
        entry.modeId != "carbridge" -> entry.label
        entry.packageName == "com.example.headswap.panel.carbridgepreview" ->
            if (entry.dashboard) "CarBridge · Bridge panel" else "CarBridge · SDK test"
        else -> "CarBridge"
    }

    fun show(activity: Activity, currentMode: Int, unlocked: () -> Boolean, apply: (Int, DesktopComponentEntry?, Boolean) -> Unit) {
        val installed = DesktopComponents.list(activity)
        val selected = DesktopComponents.selected(activity).takeIf { currentMode == DesktopModePolicy.ANDROID_DESKTOP }
        val carBridge = installed.filter { it.modeId == "carbridge" }
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        var checked = -1

        fun row(label: String, active: Boolean, action: () -> Unit) {
            if (active) checked = labels.size
            labels += label
            actions += action
        }
        fun builtin(label: String, mode: Int) =
            row(label, selected == null && currentMode == mode) { if (unlocked()) apply(mode, null, false) }
        fun choose(entry: DesktopComponentEntry) {
            if (!unlocked()) return
            if (entry == selected && !entry.dashboard) return
            val media = if (entry.dashboard) CheckBox(activity).apply {
                text = "Allow showing the current track and album art and controlling playback"
                isChecked = DesktopComponents.mediaAllowed(activity, entry)
            } else null
            val dialog = AlertDialog.Builder(activity).setTitle("Use the ${name(entry)} profile?")
                .setMessage("App: ${entry.appLabel}\nPackage: ${entry.packageName}\nActivity: ${entry.componentName.className}\nVersion: ${entry.versionName} (${entry.versionCode})\nCertificate SHA-256:\n${entry.signerSha256.sorted().joinToString("\n")}\n\nThe profile will be able to show its own interface and request opening regular apps in the head unit window.")
                .setPositiveButton("Use") { _, _ -> if (unlocked()) apply(DesktopModePolicy.ANDROID_DESKTOP, entry, media?.isChecked == true) }
                .setNegativeButton("Cancel", null)
            if (media != null) dialog.setView(media)
            dialog.show()
        }
        builtin("Android Desktop", DesktopModePolicy.ANDROID_DESKTOP)
        val carBridgeTitle = when (carBridge.size) {
            0 -> "CarBridge · not installed"
            1 -> name(carBridge.single())
            else -> "CarBridge"
        }
        row(carBridgeTitle, selected?.modeId == "carbridge") {
            when (carBridge.size) {
                0 -> AlertDialog.Builder(activity).setTitle("CarBridge profile")
                    .setMessage("This profile needs a compatible panel APK from the CarBridge author. The standalone CarBridge Offline v0.43 app does not declare the HeadSwap panel interface.")
                    .setPositiveButton("Got it", null).show()
                1 -> choose(carBridge.single())
                else -> AlertDialog.Builder(activity).setTitle("CarBridge profile · choose a component")
                    .setItems(carBridge.map { "${it.appLabel}\n${it.componentName.flattenToShortString()}" }.toTypedArray()) { _, index -> choose(carBridge[index]) }
                    .setNegativeButton("Cancel", null).show()
            }
        }
        // Roadmap 4.5: DriveDeck is listed only while a copy signed for Bridge is installed (or it is the current choice).
        if (currentMode == DesktopModePolicy.DRIVEDECK || DesktopModePolicy.driveDeckAvailable(activity))
            builtin("DriveDeck", DesktopModePolicy.DRIVEDECK)
        if (SamsungDexCapability.isAvailable(activity)) builtin("Samsung DeX · Shizuku", DesktopModePolicy.SAMSUNG_DEX)
        for (entry in installed.filterNot { it.modeId == "carbridge" }) {
            row("${name(entry)} · ${entry.packageName}", selected?.componentName == entry.componentName) { choose(entry) }
        }
        AlertDialog.Builder(activity).setTitle("Desktop profile")
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, index ->
                dialog.dismiss()
                if (unlocked()) actions[index]()
            }.setNegativeButton("Cancel", null).show()
    }
}

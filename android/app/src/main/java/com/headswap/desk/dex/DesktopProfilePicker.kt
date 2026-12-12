package com.headswap.desk.dex

import com.headswap.desk.R
import android.app.Activity
import android.app.AlertDialog
import android.widget.CheckBox
import com.headswap.desk.component.DesktopComponentEntry
import com.headswap.desk.component.DesktopComponents

/** Profile names belong to the phone UI. Independent profiles run on the Android Desktop engine. */
internal object DesktopProfilePicker {
    fun name(activity: Activity, entry: DesktopComponentEntry) = when {
        entry.modeId != "carbridge" -> entry.label
        entry.packageName == "com.example.headswap.panel.carbridgepreview" ->
            if (entry.dashboard) activity.getString(R.string.prof_carbridge_bridge_panel) else activity.getString(R.string.prof_carbridge_sdk_test)
        else -> activity.getString(R.string.prof_carbridge)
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
                text = activity.getString(R.string.prof_allow_showing_the_current_track)
                isChecked = DesktopComponents.mediaAllowed(activity, entry)
            } else null
            val dialog = AlertDialog.Builder(activity).setTitle(activity.getString(R.string.prof_use_the_profile, name(activity, entry)))
                .setMessage(activity.getString(R.string.prof_details, entry.appLabel, entry.packageName, entry.componentName.className, entry.versionName, entry.versionCode, entry.signerSha256.sorted().joinToString("\n")))
                .setPositiveButton(activity.getString(R.string.prof_use)) { _, _ -> if (unlocked()) apply(DesktopModePolicy.ANDROID_DESKTOP, entry, media?.isChecked == true) }
                .setNegativeButton(activity.getString(R.string.prof_cancel), null)
            if (media != null) dialog.setView(media)
            dialog.show()
        }
        builtin(activity.getString(R.string.prof_android_desktop), DesktopModePolicy.ANDROID_DESKTOP)
        val carBridgeTitle = when (carBridge.size) {
            0 -> activity.getString(R.string.prof_carbridge_not_installed)
            1 -> name(activity, carBridge.single())
            else -> activity.getString(R.string.prof_carbridge)
        }
        row(carBridgeTitle, selected?.modeId == "carbridge") {
            when (carBridge.size) {
                0 -> AlertDialog.Builder(activity).setTitle(activity.getString(R.string.prof_carbridge_profile))
                    .setMessage(activity.getString(R.string.prof_this_profile_needs_a_compatible))
                    .setPositiveButton(activity.getString(R.string.perm_got_it), null).show()
                1 -> choose(carBridge.single())
                else -> AlertDialog.Builder(activity).setTitle(activity.getString(R.string.prof_carbridge_profile_choose_a_component))
                    .setItems(carBridge.map { "${it.appLabel}\n${it.componentName.flattenToShortString()}" }.toTypedArray()) { _, index -> choose(carBridge[index]) }
                    .setNegativeButton(activity.getString(R.string.prof_cancel), null).show()
            }
        }
        // Roadmap 4.5: DriveDeck is listed only while a copy signed for Bridge is installed (or it is the current choice).
        if (currentMode == DesktopModePolicy.DRIVEDECK || DesktopModePolicy.driveDeckAvailable(activity))
            builtin(activity.getString(R.string.prof_drivedeck), DesktopModePolicy.DRIVEDECK)
        if (SamsungDexCapability.isAvailable(activity)) builtin(activity.getString(R.string.prof_samsung_dex_shizuku), DesktopModePolicy.SAMSUNG_DEX)
        for (entry in installed.filterNot { it.modeId == "carbridge" }) {
            row("${name(activity, entry)} · ${entry.packageName}", selected?.componentName == entry.componentName) { choose(entry) }
        }
        AlertDialog.Builder(activity).setTitle(activity.getString(R.string.prof_desktop_profile))
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, index ->
                dialog.dismiss()
                if (unlocked()) actions[index]()
            }.setNegativeButton(activity.getString(R.string.prof_cancel), null).show()
    }
}

package com.headswap.desk.dex

import com.headswap.desk.R
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.net.Uri
import android.provider.Settings
import android.widget.LinearLayout
import com.headswap.desk.cluster.ClusterNavigationListener
import com.headswap.desk.update.*

/** The wizard and Settings show the same grantable capabilities. Never request another package's grants. */
internal class DesktopPermissionList(private val activity: Activity, private val ui: DesktopSetupViews) {
    private val pm get() = activity.packageManager
    private fun pkgUri(pkg: String) = Uri.fromParts("package", pkg, null)
    private fun details(pkg: String) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri(pkg))
    private fun settings(vararg intents: Intent) {
        for (intent in intents) {
            try { activity.startActivity(intent); return } catch (_: android.content.ActivityNotFoundException) { }
            catch (_: SecurityException) { }
        }
        AlertDialog.Builder(activity).setMessage(activity.getString(R.string.perm_on_this_phone_open_the))
            .setPositiveButton(activity.getString(R.string.perm_got_it), null).show()
    }
    private fun row(parent: LinearLayout, name: String, granted: Boolean?, reason: String, action: () -> Unit) {
        ui.permission(parent, name, action).update(granted, reason)
    }
    private fun runtime(parent: LinearLayout, pkg: String) {
        @Suppress("DEPRECATION")
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        val mine = pkg == activity.packageName
        info.requestedPermissions.orEmpty().distinct().forEach { permission ->
            @Suppress("DEPRECATION")
            val declared = try { pm.getPermissionInfo(permission, 0) } catch (_: PackageManager.NameNotFoundException) { return@forEach }
            if (declared.protection != PermissionInfo.PROTECTION_DANGEROUS ||
                (mine && permission == Manifest.permission.POST_NOTIFICATIONS)) return@forEach
            val granted = pm.checkPermission(permission, pkg) == PackageManager.PERMISSION_GRANTED
            val label = labels[permission]?.let { activity.getString(it) } ?: declared.loadLabel(pm).toString()
            row(parent, label, granted, when {
                mine && permission == "android.permission.ACCESS_LOCAL_NETWORK" -> activity.getString(R.string.perm_finding_the_phone_and_connecting)
                mine -> activity.getString(R.string.perm_for_wireless_connection_to_a)
                else -> if (granted) activity.getString(R.string.perm_allowed_for_drivedeck) else activity.getString(R.string.perm_not_granted_you_can_set)
            }) {
                if (!mine) DriveDeckPermissions.openAppSettings(activity)
                else if (granted) settings(details(pkg))
                else activity.requestPermissions(arrayOf(permission), REQUEST)
            }
        }
    }
    fun headswap(parent: LinearLayout) {
        val pkg = activity.packageName
        val debug = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        val usb = DesktopUsbDebugging.state(activity)
        row(parent, activity.getString(R.string.perm_usb_debugging), when (usb) {
            DesktopUsbDebuggingPolicy.State.ENABLED -> true
            DesktopUsbDebuggingPolicy.State.DISABLED -> false
            else -> null
        }, activity.getString(R.string.perm_usb_debugging_desc)) { settings(debug, Intent(Settings.ACTION_SETTINGS)) }
        val wifi = runCatching { Settings.Global.getString(activity.contentResolver, "adb_wifi_enabled") }.getOrNull()
        row(parent, activity.getString(R.string.perm_wireless_debugging), when (wifi) { "1" -> true; "0" -> false; else -> null },
            activity.getString(R.string.perm_for_activation_on_the_phone)) { settings(debug, Intent(Settings.ACTION_SETTINGS)) }
        val blocked = PhonePairingService.notificationBlock(activity, needsCode = true)
        row(parent, activity.getString(R.string.perm_bridge_notifications), blocked == null, when (blocked) {
            PairingNotificationBlock.CODE_CHANNEL -> activity.getString(R.string.perm_turn_on_the_pairing_code)
            PairingNotificationBlock.PROGRESS_CHANNEL -> activity.getString(R.string.perm_turn_on_the_bridge_activation)
            else -> activity.getString(R.string.perm_activation_status_and_code_entry)
        }) {
            if (activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST)
            else settings(PhonePairingService.notificationSettings(activity, blocked ?: PairingNotificationBlock.APP), details(pkg))
        }
        val component = ComponentName(activity, ClusterNavigationListener::class.java)
        row(parent, activity.getString(R.string.perm_notification_access),
            activity.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component),
            activity.getString(R.string.perm_for_navigation_hints_on_the)) {
            settings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString()), Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        row(parent, activity.getString(R.string.perm_display_over_apps), Settings.canDrawOverlays(activity),
            activity.getString(R.string.perm_for_the_notification_shade_on)) {
            settings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri(pkg)), details(pkg))
        }
        val battery = DesktopOnboardingActivity.batteryExempt(activity)
        row(parent, activity.getString(R.string.perm_battery), battery, activity.getString(R.string.perm_battery_desc)) {
            if (battery) settings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), details(pkg))
            else DesktopOnboardingActivity.requestBatteryExemption(activity)
        }
        row(parent, activity.getString(R.string.perm_component_install), pm.canRequestPackageInstalls(), activity.getString(R.string.perm_component_install_desc)) {
            settings(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri(pkg)), details(pkg))
        }
        runtime(parent, pkg)
    }
    fun drivedeck(parent: LinearLayout) {
        val state = DriveDeckPermissions.snapshot(activity)
        if (state.availability != DriveDeckPermissions.Availability.READY) {
            ui.text(parent, state.description)
            ui.button(parent, activity.getString(R.string.perm_install_components)) { activity.startActivity(Intent(activity, ComponentUpdatesActivity::class.java)) }
            return
        }
        row(parent, activity.getString(R.string.perm_drivedeck_music), state.musicAccess,
            activity.getString(R.string.perm_for_the_track_title_and)) { DriveDeckPermissions.openMusicAccess(activity) }
        try { runtime(parent, DriveDeckPermissionPolicy.PACKAGE) }
        catch (_: PackageManager.NameNotFoundException) { ui.text(parent, activity.getString(R.string.perm_component_uninstalled)) }
    }
    companion object {
        const val REQUEST = 1307
        private val labels = mapOf(
            Manifest.permission.ACCESS_COARSE_LOCATION to R.string.perm_approx_location,
            Manifest.permission.ACCESS_FINE_LOCATION to R.string.perm_precise_location,
            Manifest.permission.READ_CONTACTS to R.string.perm_contacts,
            Manifest.permission.READ_PHONE_STATE to R.string.perm_phone_state,
            Manifest.permission.BLUETOOTH_CONNECT to R.string.perm_bt_connect,
            Manifest.permission.BLUETOOTH_SCAN to R.string.perm_bt_scan,
            Manifest.permission.NEARBY_WIFI_DEVICES to R.string.perm_nearby_wifi,
            Manifest.permission.POST_NOTIFICATIONS to R.string.perm_drivedeck_notifications,
            "android.permission.ACCESS_LOCAL_NETWORK" to R.string.perm_local_network,
        )
    }
}

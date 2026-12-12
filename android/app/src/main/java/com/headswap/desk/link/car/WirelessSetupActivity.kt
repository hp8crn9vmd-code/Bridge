package com.headswap.desk.link.car

import com.headswap.desk.R
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import com.headswap.desk.AppLocale
import com.headswap.desk.CarLifeState
import com.headswap.desk.dex.DesktopSetupViews

/** Configuration only. The foreground BridgeService owns all connection resources. */
class WirelessSetupActivity : Activity() {
    private lateinit var ui: DesktopSetupViews
    private lateinit var status: TextView
    private lateinit var selectedCar: TextView
    private lateinit var network: TextView
    private val main = Handler(Looper.getMainLooper())
    private var afterPermission: (() -> Unit)? = null
    private val refresh = object : Runnable {
        override fun run() { updateStatus(); main.postDelayed(this, 1000) }
    }

    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(AppLocale.wrap(base))

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = DesktopSetupViews(this)
        val content = ui.column().apply { setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(24)) }
        val scroll = ScrollView(this).apply { setBackgroundColor(ui.background); addView(content) }
        setContentView(scroll)
        ui.button(content, getString(R.string.wl_back)) { finish() }
        ui.text(content, getString(R.string.wl_carlife_over_wi_fi), 26f, true)
        ui.text(content, getString(R.string.wl_for_head_units_with_wireless))
        val connection = ui.section(content, getString(R.string.wl_connection))
        ui.toggle(connection, getString(R.string.wl_wireless_connection), WirelessPrefs(this).enabled) {
            WirelessPrefs(this).enabled = it
            updateStatus()
        }
        status = ui.text(connection, "")
        ui.button(connection, getString(R.string.wl_allow_connection)) { withPermissions { updateStatus() } }
        ui.button(connection, getString(R.string.wl_connect_over_wi_fi)) { withPermissions { WirelessCarLife.startReady(this); updateStatus() } }
        ui.text(connection, getString(R.string.wl_turn_on_the_phone_s))
        ui.button(connection, getString(R.string.wl_open_wi_fi)) { startActivity(Intent(Settings.Panel.ACTION_WIFI)) }
        ui.button(connection, getString(R.string.wl_open_bluetooth)) { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }

        val car = ui.section(content, getString(R.string.wl_my_head_unit))
        selectedCar = ui.text(car, "")
        ui.text(car, getString(R.string.wl_choose_the_head_unit_s))
        ui.button(car, getString(R.string.wl_choose_head_unit)) { withPermissions { CarPairing.start(this) } }
        ui.button(car, getString(R.string.wl_forget_head_unit)) { CarPairing.forget(this); updateStatus() }

        val wifi = ui.section(content, getString(R.string.wl_head_unit_network))
        network = ui.text(wifi, "")
        ui.text(wifi, getString(R.string.wl_wi_fi_direct_is_set))
        ui.button(wifi, getString(R.string.wl_set_head_unit_network)) { editNetwork() }
        ui.button(wifi, getString(R.string.wl_remove_network)) { CarWifi(this).clear(); updateStatus() }
        ui.text(content, getString(R.string.wl_this_mode_requires_the_head))
    }

    override fun onResume() { super.onResume(); main.removeCallbacks(refresh); main.post(refresh) }
    override fun onPause() { main.removeCallbacks(refresh); super.onPause() }

    private fun updateStatus() {
        if (!::status.isInitialized) return
        status.text = WirelessCarLife.unavailableReason(this) ?: when {
            CarLifeState.wirelessSession && CarLifeState.running -> getString(R.string.wl_carlife_connected_over_wi_fi)
            CarLifeState.wireless != null -> CarLifeState.wireless
            else -> getString(R.string.wl_ready_to_connect)
        }
        selectedCar.text = CarProfile(this).let { it.btName ?: if (it.isSet) getString(R.string.wl_head_unit_selected) else getString(R.string.wl_no_head_unit_selected_yet) }
        network.text = CarWifi(this).ssid?.let { getString(R.string.wl_saved_network, it) } ?: getString(R.string.wl_no_network_set_manually)
    }

    private fun withPermissions(action: () -> Unit) {
        if (!WirelessPrefs(this).enabled) {
            status.text = getString(R.string.wl_turn_on_wireless_connection_first)
            return
        }
        val missing = WirelessCarLife.missingPermissions(this)
        if (missing.isEmpty()) { action(); return }
        afterPermission = action
        requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_PERMISSIONS) return
        val next = afterPermission
        afterPermission = null
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED } &&
            WirelessCarLife.missingPermissions(this).isEmpty()) next?.invoke()
        updateStatus()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CarPairing.REQ_CAR_PAIR) { CarPairing.onResult(this, resultCode, data); updateStatus() }
    }

    private fun editNetwork() {
        val saved = CarWifi(this)
        val box = ui.column().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }
        val name = EditText(this).apply {
            hint = getString(R.string.wl_head_unit_wi_fi_network)
            setSingleLine(true)
            setText(saved.ssid)
        }
        val password = EditText(this).apply {
            hint = getString(R.string.wl_password_empty_for_an_open)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            isSaveEnabled = false
            setText(saved.pass)
        }
        box.addView(name); box.addView(password)
        val dialog = AlertDialog.Builder(this).setTitle(getString(R.string.wl_head_unit_network)).setView(box)
            .setPositiveButton(getString(R.string.wl_save), null).setNegativeButton(getString(R.string.wl_cancel), null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val ssid = name.text.toString()
                val pass = password.text.toString()
                if (ssid.isBlank() || ssid.toByteArray(Charsets.UTF_8).size > 32) {
                    name.error = getString(R.string.wl_enter_a_network_name_up)
                } else if (pass.isNotEmpty() && pass.length !in 8..63) {
                    password.error = getString(R.string.wl_the_password_must_be_8)
                } else {
                    saved.save(ssid, pass)
                    dialog.dismiss()
                    updateStatus()
                }
            }
        }
        dialog.show()
    }

    companion object { private const val REQUEST_PERMISSIONS = 196 }
}

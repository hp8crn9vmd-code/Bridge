package com.headswap.desk.dex

import com.headswap.desk.link.ReceiverAudioCalibration
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.headswap.desk.AppLog
import com.headswap.desk.BuildConfig
import com.headswap.desk.BridgeService
import com.headswap.desk.aa.AaPrefs
import com.headswap.desk.aa.DesktopResolution
import com.headswap.desk.CarLifeState
import com.headswap.desk.component.DesktopComponentEntry
import com.headswap.desk.component.DesktopComponents
import com.headswap.desk.MainActivity
import com.headswap.desk.R
import com.headswap.desk.ui.Actions
import com.headswap.desk.link.car.CarLifeConnectionMode
import com.headswap.desk.link.car.WirelessPrefs
import com.headswap.desk.link.car.WirelessCarLife
import com.headswap.desk.link.car.WirelessSetupActivity
import com.headswap.desk.ui.LogShare
import com.headswap.desk.update.ComponentPackages
import com.headswap.desk.update.ComponentUpdatesActivity
import com.headswap.desk.update.DesktopComponent
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import rikka.shizuku.Shizuku

/** USB desktop setup; local ADB activation is a separate, explicit action. */
open class DexSetupActivity : Activity() {
    private lateinit var prefs: DexPrefs
    private val clusterPrefs by lazy { AaPrefs(this) }
    private lateinit var title: TextView
    private lateinit var hint: TextView
    private lateinit var progress: ProgressBar
    private lateinit var installedVersions: TextView
    private var driveDeckInstalled = false
    private lateinit var installProfileButton: Button
    private lateinit var connectionModeChoice: Button
    private lateinit var wirelessSetupButton: Button
    private var pairingPermissionAction: (() -> Unit)? = null
    private lateinit var initialSetupSection: LinearLayout
    private lateinit var activationStatus: TextView
    private lateinit var activationStatusHint: TextView
    private lateinit var activationProgress: ProgressBar
    private lateinit var initialSetupIntro: LinearLayout
    private lateinit var setupAccessButton: Button
    private lateinit var setupDoneButton: Button
    private var setupRequested = false
    private var phoneReplyAttempt: String? = null
    private lateinit var connectButton: Button
    private lateinit var connectButtonHint: TextView
    private lateinit var phoneActivationSection: LinearLayout
    private lateinit var computerActivationSection: LinearLayout
    private lateinit var computerActivationInstructions: TextView
    private lateinit var phoneActivationButton: Button
    private lateinit var cancelPhoneActivationButton: Button
    private lateinit var phonePairSection: LinearLayout
    private lateinit var phonePairCode: EditText
    private lateinit var phoneActivationHint: TextView
    private lateinit var activationRepairSection: LinearLayout
    private lateinit var activationRepairHint: TextView
    private lateinit var activationRepairButton: Button
    private var phoneLaunchCommitted = false
    private var endingComputerAccess = false
    private var restoringDebugMode = false
    private var phoneStatusSeen = ""
    private var connectionButtonState = DesktopConnectionButtonPolicy.State.IDLE
    private lateinit var phoneScreenButton: Button
    private lateinit var phoneScreenHint: TextView
    private lateinit var phoneCurtainButton: Button
    private lateinit var idleModeChoice: Button
    private lateinit var idleTimeoutChoice: Button
    private var idleModeHelp = ""
    private val phoneIdle by lazy {
        PhoneScreenIdleController(this,
            isEnabled = { when (prefs.phoneIdleMode) {
                PhoneIdleMode.CURTAIN -> prefs.desktopPanelControl
                PhoneIdleMode.PANEL -> !CarLifePhoneIdleTimer.ownsPhysicalTimer && prefs.desktopPanelControl &&
                    (prefs.useShizuku || prefs.useDelegated && DelegatedPanelAccess.hasPermission(this))
                PhoneIdleMode.DISABLED -> false
            } },
            isConnected = { prefs.useDesktopService && !stopped && desktopIdleSessionReady() },
            prefersPhysicalOff = { prefs.phoneIdleMode == PhoneIdleMode.PANEL },
            requestPhysicalOff = {
                prefs.phoneIdleMode == PhoneIdleMode.PANEL && prefs.desktopPanelControl && desktopIdleSessionReady() &&
                    (prefs.useShizuku || prefs.useDelegated && DelegatedPanelAccess.isAvailable(this)) && runCatching {
                    startService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACTION_PHONE_SCREEN_OFF)) != null
                }.getOrDefault(false)
            },
            panelBusy = { DexState.phoneScreenBusy }, panelOff = { DexState.phoneScreenOff })
    }
    private lateinit var desktopChoice: Button
    private lateinit var desktopChoiceHint: TextView
    private var selectedPanel: DesktopComponentEntry? = null
    private val profilePackageChange = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (DesktopComponent.entries.any { it.pkg == intent.data?.schemeSpecificPart }) renderInstalledVersions()
            if (intent.data?.schemeSpecificPart == selectedPanel?.packageName) {
                selectedPanel = DesktopComponents.selected(this@DexSetupActivity)
                renderAccessControls()
            }
        }
    }
    private val desktopProfileName: String get() = selectedPanel?.takeIf { prefs.desktopMode == DesktopModePolicy.ANDROID_DESKTOP }
        ?.let { DesktopProfilePicker.name(this, it) } ?: DesktopModePolicy.label(prefs.desktopMode)
    private val desktopName: String get() = if (prefs.useDesktopService) desktopProfileName else "DeX"
    private lateinit var setup: LinearLayout
    private lateinit var shizukuSetup: LinearLayout
    private lateinit var shizukuHelp: TextView
    private lateinit var wizardComputerAction: Button
    private lateinit var shizukuGrantButton: Button
    private lateinit var shizukuManagerButton: Button
    private val ui by lazy { DesktopSetupViews(this) }
    private lateinit var homePage: ScrollView
    private lateinit var settingsPage: ScrollView
    private lateinit var settingsNavigator: DesktopSettingsNavigator
    private lateinit var activationAccessRow: DesktopSetupViews.PermissionRow
    private lateinit var appPermissionList: LinearLayout
    private val wizardStep get() = this is DesktopWizardActivationActivity
    private var wizardProfileAvailable = false
    private lateinit var noticesHint: TextView
    private lateinit var autoMusicChoice: DesktopSetupViews.Toggle
    private lateinit var imageSettings: LinearLayout
    private lateinit var audioSettings: LinearLayout
    private lateinit var phoneSettings: LinearLayout
    private lateinit var phoneControlDetails: LinearLayout
    private lateinit var accessChoice: Button
    private lateinit var adbOptions: Button
    private var manualAdbOpen = false
    private lateinit var adbAdvanced: LinearLayout
    private lateinit var finishComputerAccess: Button
    private lateinit var accessHint: TextView
    private lateinit var accessChangeHint: TextView
    private lateinit var densityChoice: Button
    private lateinit var resolutionChoice: Button
    private lateinit var fpsChoice: Button
    private var videoTuningHelp = ""
    private lateinit var usbAudioChoice: DesktopSetupViews.Toggle
    private var usbAudioHelp = ""
    private lateinit var usbAudioStatus: TextView
    private lateinit var panelControlChoice: DesktopSetupViews.Toggle
    private lateinit var navigationChoice: DesktopSetupViews.Toggle
    private lateinit var streetNamesChoice: DesktopSetupViews.Toggle
    private var panelControlHelp = ""
    private lateinit var panelControlStatus: TextView
    private var densityHelp = ""
    private lateinit var dpiAppsButton: Button
    private val densityPresets = listOf(0, 128, 160, 200)
    private lateinit var code: EditText
    private lateinit var host: EditText
    private lateinit var pairPort: EditText
    private lateinit var connectPort: EditText
    private lateinit var detail: TextView
    private val inputViews = mutableListOf<View>()
    private val main = Handler(Looper.getMainLooper())
    private val flow = DexSetupFlow()
    private var discovery: DexDiscovery? = null
    private var discoveryToken = -1L
    private var discoveryDeadline: Runnable? = null
    private var permissionAction: (() -> Unit)? = null
    private var visible = false
    private var receiverRegistered = false
    private val stopped: Boolean get() = Actions.isUsbAutoStartStopped()
    private var observedStop = false
    private var armed = false
    private var monitorBridge = false
    private var screenBusy = false
    private var retryUsbPermission = false
    private var deferredConnect = false
    private var restartAt = 0L
    private var bridgeStartedAt = 0L
    private var lastUsbScanAt = 0L
    private var applyingFields = false
    private var hostEdited = false
    private var pairPortEdited = false
    private var connectPortEdited = false
    private var lastDiscovery = ""
    private var lastError = ""
    private var applyingAccessChoice = false
    private var shizukuPermissionToken: Long? = null
    private var shizukuListenersRegistered = false
    private var launchInitialSetup = false
    private var activationStopPending = false
    private var setupResumeScheduled = false

    companion object {
        private const val REQUEST_SETTINGS_NOTIFICATIONS = DesktopPermissionList.REQUEST

        const val EXTRA_SHOW_ACTIVATION = "com.headswap.desk.SHOW_ACTIVATION"
        const val EXTRA_COMPUTER_ACTIVATION = "com.headswap.desk.COMPUTER_ACTIVATION"
        const val EXTRA_SHOW_PERMISSIONS = "com.headswap.desk.SHOW_PERMISSIONS"
        const val EXTRA_RETURN_TO_SETUP = "com.headswap.desk.RETURN_TO_SETUP"
        private const val REQUEST_NETWORK = 2
        private const val REQUEST_PAIRING_NOTIFICATIONS = 21
        private const val REQUEST_SHIZUKU = 1005
        private const val DISCOVERY_TIMEOUT_MS = 12_000L
        // Survives Activity recreation: returning to the app cannot start a second ADB worker.
        private val workerBusy = AtomicBoolean(false)
        private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dex-setup").apply { isDaemon = true } }
    }

    private val refresh = object : Runnable {
        override fun run() {
            if (!visible) return
            phoneIdle.refresh()
            if (activationStopPending || permissionAction != null) {
                renderAccessControls()
                main.postDelayed(this, 500)
                return
            }
            if (observePhoneActivation()) {
                main.postDelayed(this, 500)
                return
            }
            if (intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)) {
                renderAccessControls()
                main.postDelayed(this, 500)
                return
            }
            if (!WirelessCarLife.preferUsb(this@DexSetupActivity)) {
                continuePendingConnection()
                when {
                    stopped -> {
                        observedStop = true
                        cancelContinuation()
                        showState(getString(R.string.dex_stopped), getString(R.string.dex_tap_connect_to_start_the))
                    }
                    desktopConnectionReady() -> showState(getString(R.string.dex_connected, desktopName), getString(R.string.dex_the_picture_is_being_sent, DesktopAudioState.status) + lockIsolationHint())
                    BridgeService.alive -> showState(getString(R.string.dex_connecting_over_wi_fi), CarLifeState.status, busy = true)
                    workerBusy.get() || permissionAction != null || shizukuPermissionToken != null ||
                        flow.phase in setOf(DexSetupFlow.Phase.FIND_PAIRING, DexSetupFlow.Phase.PAIRING,
                            DexSetupFlow.Phase.FIND_CONNECT, DexSetupFlow.Phase.PROBING, DexSetupFlow.Phase.ACTIVATING) -> Unit
                    !DesktopAccess.isReadyForProjection(this@DexSetupActivity) -> showAccessSetup()
                    else -> { armed = false; monitorBridge = false; showState(getString(R.string.dex_ready_for_wi_fi_carlife), CarLifeState.status) }
                }
                renderAccessControls()
                main.postDelayed(this, 500)
                return
            }
            Actions.observeUsbConnection(this@DexSetupActivity)
            if (stopped) {
                observedStop = true
                cancelContinuation()
                showState(getString(R.string.dex_stopped), getString(R.string.dex_reconnect_usb_or_tap_connect))
                main.postDelayed(this, 500)
                return
            }
            if (WirelessPrefs(this@DexSetupActivity).mode == CarLifeConnectionMode.USB && Actions.isUsbDetachedIdle()) {
                showUsbDetached()
                renderAccessControls()
                main.postDelayed(this, 500)
                return
            }
            if (observedStop) {
                observedStop = false
                if (prefs.useDesktopService) beginConnect(explicit = false)
            }
            val now = SystemClock.elapsedRealtime()
            continuePendingConnection()
            if (!stopped && restartAt == 0L && (monitorBridge || BridgeService.alive)) {
                monitorBridge = true
                when {
                    DexState.error != null -> {
                        lastError = DexState.error.orEmpty()
                        armed = false
                        showState(getString(R.string.dex_the_desktop_did_not_start), "$lastError\n\nTap “Connect” to try again. If the error persists, send the log.")
                    }
                    desktopConnectionReady() -> showState(getString(R.string.dex_connected, desktopName),
                        getString(R.string.dex_the_desktop_picture_is_being) + (if (prefs.usbPlaybackAudio)
                            DesktopAudioState.status else getString(R.string.dex_sound_stays_on_the_phone)) + lockIsolationHint())
                    DexState.running && CarLifeState.running -> showState(getString(R.string.dex_waiting_for_carlife),
                        getString(R.string.dex_the_head_unit_is_not), busy = true)
                    Actions.lastUsbResult.state == Actions.UsbScanState.FAILED && !BridgeService.alive -> {
                        armed = false
                        lastError = Actions.lastUsbResult.detail.orEmpty()
                        showState(getString(R.string.dex_usb_did_not_connect), getString(R.string.dex_reconnect_the_cable_and_tap))
                    }
                    Actions.lastUsbResult.state == Actions.UsbScanState.WAITING_FOR_ACCESSORY -> {
                        showUsbResult(Actions.lastUsbResult)
                    }
                    bridgeStartedAt != 0L && now - bridgeStartedAt > 40_000 -> {
                        armed = false
                        showState(getString(R.string.dex_the_desktop_picture_did_not), getString(R.string.dex_tap_connect_to_try_again))
                    }
                    BridgeService.alive -> showState(getString(R.string.dex_starting, desktopName), getString(R.string.dex_waiting_for_the_carlife_connection), busy = true)
                }
            }
            // This only checks USB, never ADB. The USB gate deduplicates permission dialogs/starts.
            if (armed && !screenBusy && !CarLifeState.running && !monitorBridge && now - lastUsbScanAt >= 1_500) {
                scanUsb(retryPermission = false)
            }
            detail.updateText(buildString {
                if (lastDiscovery.isNotBlank()) append(lastDiscovery).append('\n')
                if (lastError.isNotBlank()) append(lastError).append('\n')
                append(getString(R.string.dex_desktop)).append(DexState.status)
                append("\nCarLife: ").append(CarLifeState.status)
            })
            renderAccessControls()
            main.postDelayed(this, 500)
        }
    }

    private val shizukuReceived = Shizuku.OnBinderReceivedListener {
        main.post {
            if (visible && !stopped && prefs.useShizuku && !screenBusy && !armed && !BridgeService.alive) {
                beginConnect(explicit = false)
            }
        }
    }
    private val shizukuDead = Shizuku.OnBinderDeadListener {
        main.post {
            if (!isDestroyed && prefs.useShizuku) {
                cancelContinuation()
                Actions.stopBridge(this, userInitiated = false)
                if (visible && !stopped) showShizukuSetup(DexPrivilegeAccess.status(this))
            }
        }
    }
    private val shizukuPermissionResult = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        main.post {
            val token = shizukuPermissionToken
            if (requestCode != REQUEST_SHIZUKU || token == null || token != flow.token ||
                !visible || isDestroyed || stopped || !prefs.useShizuku) return@post
            shizukuPermissionToken = null
            if (grantResult == PackageManager.PERMISSION_GRANTED && DexPrivilegeAccess.isReady(this)) {
                readyWithDesktop()
            } else {
                showShizukuSetup(DexPrivilegeAccess.status(this), denied = true)
            }
        }
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                MainActivity.ACTION_PERMISSION -> Actions.handleUsbPermissionResult(context, intent)?.let {
                    if (visible && !stopped) showUsbResult(it)
                }
                UsbManager.ACTION_USB_ACCESSORY_ATTACHED -> if (visible) usbAttached()
            }
        }
    }

    // API 30–32 have no NOT_EXPORTED contract; USB grant callbacks also verify a nonce and UsbManager permission.
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLog.init(this)
        prefs = DexPrefs(this)
        launchInitialSetup = savedInstanceState == null && prefs.initialSetupAutoPending &&
            !prefs.initialSetupCompleted && !intent.getBooleanExtra(EXTRA_SHOW_ACTIVATION, false) &&
            !intent.getBooleanExtra(EXTRA_SHOW_PERMISSIONS, false) &&
            !intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)
        prefs.enabled = true
        setupRequested = savedInstanceState?.getBoolean("setup_requested") == true || intent.getBooleanExtra(EXTRA_SHOW_ACTIVATION, false)
        manualAdbOpen = savedInstanceState?.getBoolean("manual_adb_open") == true
        buildView()
        openSettings(savedInstanceState?.getBoolean("settings_open") == true)
        settingsNavigator.restore(savedInstanceState)
        if (savedInstanceState == null) {
            if (intent.getBooleanExtra(EXTRA_SHOW_PERMISSIONS, false)) openPermissionSettings()
            else if (setupRequested) openActivationSetup()
        }
        if (savedInstanceState != null && homePage.visibility == View.VISIBLE) {
            val y = savedInstanceState.getInt("page_scroll")
            homePage.post { homePage.scrollTo(0, y) }
        }
        if (intent.getBooleanExtra(EXTRA_COMPUTER_ACTIVATION, false)) homePage.post { showComputerActivationHelp() }
        Shizuku.addBinderReceivedListenerSticky(shizukuReceived)
        Shizuku.addBinderDeadListener(shizukuDead)
        Shizuku.addRequestPermissionResultListener(shizukuPermissionResult)
        shizukuListenersRegistered = true
        val usbFilter = IntentFilter().apply {
            addAction(MainActivity.ACTION_PERMISSION)
            addAction(UsbManager.ACTION_USB_ACCESSORY_ATTACHED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, usbFilter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(usbReceiver, usbFilter)
        receiverRegistered = true

    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_ACTIVATION, false)) {
            setupRequested = true
            openActivationSetup()
        }
        if (intent.getBooleanExtra(EXTRA_SHOW_PERMISSIONS, false)) openPermissionSettings()
        if (intent.getBooleanExtra(EXTRA_COMPUTER_ACTIVATION, false)) showComputerActivationHelp()
        if (intent.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED && visible) usbAttached()
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(profilePackageChange, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }, Context.RECEIVER_NOT_EXPORTED)
        visible = true
        if (launchInitialSetup) {
            launchInitialSetup = false
            startActivity(Intent(this, DesktopOnboardingActivity::class.java))
            return
        }
        Actions.observeUsbConnection(this)
        main.post(refresh)
        if (intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false) && !setupRequested) return
        if (observePhoneActivation(force = true)) return
        when {
            setupRequested && prefs.useDelegated && !DelegatedDesktopAccess.isReady(this) -> showDelegatedSetup()
            stopped -> showState(getString(R.string.dex_stopped), getString(R.string.dex_reconnect_usb_or_tap_connect))
            WirelessPrefs(this).mode == CarLifeConnectionMode.USB && Actions.isUsbDetachedIdle() -> showUsbDetached()
            BridgeService.alive && CarLifeState.running -> { armed = true; monitorBridge = true; bridgeStartedAt = SystemClock.elapsedRealtime() }
            prefs.useDesktopService -> beginConnect(explicit = false)
            workerBusy.get() -> {
                deferredConnect = true
                showState(getString(R.string.dex_finishing_the_previous_check), getString(R.string.dex_the_connection_will_continue_automatically), busy = true)
            }
            prefs.hasPaired -> beginConnect(explicit = false)
            else -> showSetup()
        }
    }

    override fun onStop() {
        unregisterReceiver(profilePackageChange)
        visible = false
        activationStopPending = false
        main.removeCallbacks(refresh)
        cancelContinuation()
        code.text.clear()
        phonePairCode.text.clear()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        selectedPanel = DesktopComponents.selected(this)
        renderInstalledVersions()
        if (wizardStep) wizardProfileAvailable = DesktopOnboardingActivity.profileAvailable(this, prefs)
        refreshPermissionList()
        renderAccessControls()
        navigationChoice.control.isChecked = clusterPrefs.metaNavi
        streetNamesChoice.control.isChecked = clusterPrefs.metaNaviStreetNames
        phoneIdle.onStart()
    }

    override fun onPause() {
        phoneIdle.onStop()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::prefs.isInitialized) phoneIdle.onFocusChanged(hasFocus)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (::prefs.isInitialized) phoneIdle.onUserInteraction()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val settingsOpen = settingsPage.visibility == View.VISIBLE
        outState.putBoolean("settings_open", settingsOpen)
        settingsNavigator.save(outState)
        outState.putInt("page_scroll", if (settingsOpen) settingsPage.scrollY else homePage.scrollY)
        outState.putBoolean("manual_adb_open", manualAdbOpen)
        outState.putBoolean("setup_requested", setupRequested)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        closeDiscovery()
        if (shizukuListenersRegistered) {
            Shizuku.removeBinderReceivedListener(shizukuReceived)
            Shizuku.removeBinderDeadListener(shizukuDead)
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionResult)
        }
        if (receiverRegistered) unregisterReceiver(usbReceiver)
        super.onDestroy()
    }

    private fun buildView() {
        val frame = FrameLayout(this).apply { setBackgroundColor(ui.background) }
        window.setDecorFitsSystemWindows(false)
        frame.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        fun page(content: LinearLayout): ScrollView = ScrollView(this).apply {
            isFillViewport = true
            content.setPadding(dp(16), dp(12), dp(16), dp(20))
            content.isFocusableInTouchMode = true
            addView(content)
            frame.addView(this, FrameLayout.LayoutParams(-1, -1))
        }
        val home = ui.column()
        val settings = ui.column()
        homePage = page(home)
        settingsPage = page(settings)
        setContentView(frame)

        val header = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            home.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        ui.brand(header, 48)
        ui.text(header, getString(R.string.app_name), 23f, true).layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        ui.button(header, getString(R.string.dex_settings)) { openSettings(true) }.layoutParams = LinearLayout.LayoutParams(-2, -2)
        installedVersions = ui.text(home, "", 12f)
        renderInstalledVersions()
        initialSetupSection = ui.section(home)
        ui.text(initialSetupSection, getString(R.string.dex_initial_setup), 18f, true)
        initialSetupIntro = ui.group(initialSetupSection)
        ui.text(initialSetupIntro, getString(R.string.dex_three_short_steps_drivedeck_permissions), 14f)
        ui.button(initialSetupIntro, getString(R.string.dex_set_up_the_app)) {
            startActivity(Intent(this, DesktopOnboardingActivity::class.java))
        }
        settingsNavigator = DesktopSettingsNavigator(ui, settingsPage, settings) {
            if (wizardStep) returnToWizardPermissions() else if (intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)) finish() else openSettings(false)
        }
        val activation = settingsNavigator.subpage("activation", getString(R.string.dex_activation), "")
        if (wizardStep) ui.text(activation, getString(R.string.dex_initial_setup_3_of_3), 14f)
        activationStatus = ui.text(activation, "", 20f, true).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        activationStatusHint = ui.text(activation, "", 14f)
        activationProgress = ProgressBar(this).apply {
            visibility = View.GONE
            activation.addView(this, LinearLayout.LayoutParams(dp(28), dp(28)))
        }
        val connection = ui.section(home, getString(R.string.dex_connection))
        title = ui.text(connection, getString(R.string.dex_ready_to_set_up), 22f, true)
        hint = ui.text(connection, "", 15f)
        accessHint = ui.text(connection, "", 13f)
        progress = ProgressBar(this).apply {
            visibility = View.GONE
            connection.addView(this, LinearLayout.LayoutParams(dp(28), dp(28)))
        }
        connectButton = ui.button(connection, getString(R.string.dex_connect)) {
            // Honor the action the user saw, even if USB disconnected since the last refresh.
            if (connectionButtonState.stopsSession) stop() else beginConnect(explicit = true)
        }
        connectButtonHint = ui.text(connection, getString(R.string.dex_tap_again_to_cancel_the), 13f).apply { visibility = View.GONE }
        phoneScreenButton = ui.button(connection, getString(R.string.dex_turn_off_the_phone_panel)) { togglePhoneScreen() }
        phoneCurtainButton = ui.button(connection, getString(R.string.dex_turn_off_the_phone_screen)) {
            phoneIdle.showNow(manualCurtain = true)
        }
        phoneScreenHint = ui.text(connection, "", 13f)
        setupAccessButton = ui.button(connection, getString(R.string.dex_activate)) { openActivationSetup() }

        val profile = ui.section(home, getString(R.string.dex_profile))
        desktopChoice = ui.button(profile, getString(R.string.dex_profile_2, desktopProfileName)) {
            if (!accessChoiceLocked()) DesktopProfilePicker.show(this, prefs.desktopMode, { !accessChoiceLocked() }, ::selectDesktopProfile)
        }.apply { setTextColor(Color.WHITE) }
        desktopChoiceHint = ui.text(profile, "", 13f)
        installProfileButton = ui.button(profile, getString(R.string.dex_install_drivedeck_headswap)) {
            startActivity(Intent(this, ComponentUpdatesActivity::class.java))
        }
        val transport = ui.section(home, getString(R.string.dex_connection_type))
        connectionModeChoice = ui.button(transport, "") {
            if (!accessChoiceLocked()) {
                val wireless = WirelessPrefs(this)
                val choices = CarLifeConnectionMode.entries.toTypedArray()
                AlertDialog.Builder(this).setTitle(getString(R.string.dex_connection_type))
                    .setSingleChoiceItems(arrayOf("USB", "Wi-Fi", "Automatic"), choices.indexOf(wireless.mode)) { dialog, index ->
                        dialog.dismiss()
                        if (!accessChoiceLocked()) wireless.mode = choices[index]
                        renderAccessControls()
                    }.setNegativeButton(getString(R.string.dex_cancel), null).show()
            }
        }
        wirelessSetupButton = ui.button(transport, getString(R.string.dex_set_up_a_wireless_head)) {
            startActivity(Intent(this, WirelessSetupActivity::class.java))
        }
        ui.text(transport, getString(R.string.dex_automatic_usb_when_the_cable), 13f)
        accessChoice = ui.button(activation, "") { chooseAccessMode() }
        accessChangeHint = ui.text(activation, "", 13f)
        phoneActivationSection = ui.group(activation)
        ui.text(phoneActivationSection,
            getString(R.string.dex_connect_the_phone_to_wi), 14f)
        phoneActivationHint = ui.text(phoneActivationSection, "", 14f)
        phonePairSection = ui.group(phoneActivationSection).apply { visibility = View.GONE }
        ui.text(phonePairSection, getString(R.string.dex_android_shows_the_code_in), 13f)
        phonePairCode = field(phonePairSection, getString(R.string.dex_6_digit_code), "", 1005, secret = true, legacyBusyControl = false)
        phoneActivationButton = ui.button(phoneActivationSection, getString(R.string.dex_activate)) {
            if (PhonePairingService.replyAttempt() != null) beginPhonePair() else beginPhoneActivation()
        }
        cancelPhoneActivationButton = ui.button(phoneActivationSection, getString(R.string.dex_cancel_activation)) {
            PhonePairingService.snapshot.attempt?.let { PhonePairingService.cancel(this, it) }
            renderAccessControls()
        }
        computerActivationSection = ui.group(activation)
        computerActivationInstructions = ui.text(computerActivationSection, "", 14f).apply { setTextIsSelectable(true) }
        ui.text(computerActivationSection,
            getString(R.string.dex_the_commands_grant_the_app), 13f)
        if (wizardStep) {
            ui.text(computerActivationSection, getString(R.string.dex_the_button_below_copies_the), 13f)
            wizardComputerAction = ui.button(computerActivationSection, getString(R.string.dex_activate)) {
                val guide = DesktopActivationGuide.instructions(prefs.usbPlaybackAudio, prefs.desktopPanelControl)
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.dex_bridge_activation), guide))
                android.widget.Toast.makeText(this, getString(R.string.dex_instructions_with_commands_copied), android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        ui.button(computerActivationSection, getString(R.string.dex_download_android_platform_tools)) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DesktopActivationGuide.PLATFORM_TOOLS_URL))) }
                .onFailure { android.widget.Toast.makeText(this, getString(R.string.dex_open_developer_android_com_tools), android.widget.Toast.LENGTH_LONG).show() }
        }
        shizukuSetup = ui.group(activation).apply { visibility = View.GONE }

        shizukuHelp = ui.text(shizukuSetup, getString(R.string.dex_start_shizuku_and_allow_access))
        shizukuManagerButton = ui.button(shizukuSetup, getString(R.string.dex_open_shizuku)) { openShizuku() }
        shizukuGrantButton = ui.button(shizukuSetup, getString(R.string.dex_allow_shizuku_access)) { beginShizuku(explicit = true) }

        setup = ui.group(activation)
        ui.text(setup, getString(R.string.dex_dex_pairing_over_adb), 16f, true)
        ui.text(setup, getString(R.string.dex_turn_on_wi_fi_and))
        ui.text(setup, getString(R.string.dex_keep_the_code_window_open), 14f, true)
        ui.button(setup, getString(R.string.dex_open_debugging_settings)) { withNetworkPermission { openDebugSettings() } }
        code = field(setup, getString(R.string.dex_6_digit_code), "", 1003, secret = true)
        ui.button(setup, getString(R.string.dex_pair_and_connect)) { beginPair(manual = false) }.also(inputViews::add)

        adbOptions = ui.button(activation, getString(R.string.dex_enter_the_address_and_ports)) {
            manualAdbOpen = !manualAdbOpen
            renderAccessControls()
        }
        adbAdvanced = ui.group(activation)
        ui.text(adbAdvanced, getString(R.string.dex_these_fields_are_usually_not), 13f)
        host = field(adbAdvanced, getString(R.string.dex_this_phone_s_ip), prefs.host, 1004, address = true)
        pairPort = field(adbAdvanced, getString(R.string.dex_port_from_the_code_window), "", 1002).apply { isSaveEnabled = false }
        connectPort = field(adbAdvanced, getString(R.string.dex_port_from_the_main_debugging), prefs.connectPort.takeIf { it > 0 }?.toString().orEmpty(), 1001)
        ui.button(adbAdvanced, getString(R.string.dex_check_manually)) {
            val endpoint = manualEndpoint(connectPort) ?: return@button
            withNetworkPermission(endpoint.host) {
                if (!canBeginWork()) return@withNetworkPermission
                prepareAttempt(explicit = true)
                execute(flow.beginConnect(manual = endpoint))
            }
        }.also(inputViews::add)
        ui.button(adbAdvanced, getString(R.string.dex_pair_with_the_specified_port)) {
            setup.visibility = View.VISIBLE
            beginPair(manual = true)
        }.also(inputViews::add)
        ui.button(adbAdvanced, getString(R.string.dex_set_up_pairing_again)) {
            cancelContinuation()
            showSetup()
        }.also(inputViews::add)
        ui.button(adbAdvanced, getString(R.string.dex_open_debugging_settings)) { withNetworkPermission { openDebugSettings() } }

        setupDoneButton = ui.button(activation, getString(R.string.dex_back_to_home)) {
            if (wizardStep) {
                wizardProfileAvailable = DesktopOnboardingActivity.profileAvailable(this, prefs)
                if (wizardCanFinish()) {
                    prefs.initialSetupCompleted = true
                    prefs.initialSetupAutoPending = false
                    prefs.initialSetupInProgress = false
                    finish()
                } else renderAccessControls()
                return@button
            }
            if (intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)) {
                finish()
                return@button
            }
            setupRequested = false
            openSettings(false)
            renderAccessControls()
        }
        if (wizardStep) ui.button(activation, getString(R.string.dex_close_setup)) {
            prefs.initialSetupInProgress = false
            finish()
        }
        finishComputerAccess = ui.button(activation, getString(R.string.dex_end_access_and_close_bridge)) {
            finishActivationForBackendChange()
        }
        activationRepairSection = ui.section(activation, getString(R.string.dex_activation_setup_is_not_finished)).apply { visibility = View.GONE }
        activationRepairHint = ui.text(activationRepairSection, "")
        activationRepairButton = ui.button(activationRepairSection, getString(R.string.dex_fix_activation_setup)) { confirmRestoreDebugMode() }
        detail = ui.text(adbAdvanced, "", 12f).apply { setTextIsSelectable(true) }
        watch(host) { hostEdited = true }
        watch(pairPort) { pairPortEdited = true }
        watch(connectPort) { connectPortEdited = true }
        setup.visibility = if (prefs.useDesktopService || prefs.hasPaired) View.GONE else View.VISIBLE

        buildDisplaySettings()
        buildOutputSettings()
        buildPermissionSettings()
        val components = settingsNavigator.block(getString(R.string.dex_bridge_components))
        ui.button(components, getString(R.string.dex_install_and_update_components)) {
            startActivity(Intent(this, com.headswap.desk.update.ComponentUpdatesActivity::class.java))
        }
        val maintenance = settingsNavigator.block(getString(R.string.dex_maintenance))
        ui.button(maintenance, getString(R.string.dex_run_initial_setup_again)) {
            prefs.initialSetupInProgress = false
            setupResumeScheduled = false
            startActivity(Intent(this, DesktopOnboardingActivity::class.java))
        }
        ui.button(maintenance, getString(R.string.dex_send_log)) { LogShare.shareLog(this) }
        // UX roadmap 1.2: the app language (English, Arabic, Russian) is chosen in Android's per-app language page.
        ui.button(maintenance, getString(R.string.dex_app_language)) {
            runCatching { startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", packageName, null))) }
                .onFailure { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }
        }
        renderAccessControls()
    }

    private fun buildDisplaySettings() {
        imageSettings = settingsNavigator.block(getString(R.string.dex_picture_settings))
        resolutionChoice = ui.button(imageSettings, "") {
            if (!accessChoiceLocked()) {
                val values = DesktopResolution.entries
                android.app.AlertDialog.Builder(this).setTitle(getString(R.string.dex_head_unit_screen_resolution))
                    .setSingleChoiceItems(values.map { it.title }.toTypedArray(), values.indexOf(prefs.desktopResolution)) { dialog, index ->
                        dialog.dismiss()
                        if (!accessChoiceLocked()) {
                            if (values[index] == DesktopResolution.CUSTOM) showCustomResolution()
                            else prefs.desktopResolution = values[index]
                        }
                        renderAccessControls()
                    }.setNegativeButton(getString(R.string.dex_cancel), null).show()
            }
        }
        densityChoice = ui.button(imageSettings, "") {
            if (!accessChoiceLocked()) {
                val densityValues = (densityPresets + prefs.desktopDensity).distinct()
                android.app.AlertDialog.Builder(this).setTitle(getString(R.string.dex_interface_size_on_the_head))
                    .setSingleChoiceItems((densityValues.map { if (it == 0) getString(R.string.dex_auto_matches_the_selected_resolution) else "$it DPI" } + getString(R.string.dex_custom_size)).toTypedArray(),
                        densityValues.indexOf(prefs.desktopDensity)) { dialog, index ->
                        dialog.dismiss()
                        if (!accessChoiceLocked()) {
                            if (index == densityValues.size) showCustomDensity()
                            else prefs.desktopDensity = densityValues[index]
                        }
                        renderAccessControls()
                    }.setNegativeButton(getString(R.string.dex_cancel), null).show()
            }
        }
        fpsChoice = ui.button(imageSettings, "") {
            if (!accessChoiceLocked()) {
                val values = (listOf(1, 2, 4, 6, 8, 12, 16, 20) + prefs.desktopBitrateMbps).distinct().sorted()
                AlertDialog.Builder(this).setTitle(getString(R.string.dex_video_bitrate))
                    .setSingleChoiceItems((values.map { "$it Mbps" } + getString(R.string.dex_custom_bitrate)).toTypedArray(),
                        values.indexOf(prefs.desktopBitrateMbps)) { dialog, index ->
                        dialog.dismiss()
                        if (!accessChoiceLocked()) {
                            if (index == values.size) showCustomBitrate()
                            else prefs.desktopBitrateMbps = values[index]
                        }
                        renderAccessControls()
                    }.setNegativeButton(getString(R.string.dex_cancel), null).show()
            }
        }
        ui.help(resolutionChoice, getString(R.string.dex_head_unit_screen_resolution)) { densityHelp }
        ui.help(densityChoice, getString(R.string.dex_interface_size_on_the_head)) {
            getString(R.string.dex_the_selected_dpi_sets_the, densityHelp)
        }
        ui.help(fpsChoice, getString(R.string.dex_video_bitrate)) { videoTuningHelp }
        dpiAppsButton = ui.button(imageSettings, getString(R.string.dex_fix_app_dpi)) {
            startActivity(Intent(this, DpiCorrectionActivity::class.java))
        }
        ui.help(dpiAppsButton, getString(R.string.dex_fix_app_dpi)) {
            getString(R.string.dex_choose_apps_that_need_their)
        }
    }

    /** Local installed package versions only; never called from the periodic status renderer. */
    private fun renderInstalledVersions() {
        driveDeckInstalled = DesktopModePolicy.driveDeckAvailable(this)
        val components = DesktopComponent.entries.mapNotNull { spec ->
            val info = try { ComponentPackages.installed(this, spec) }
                catch (_: SecurityException) { null }
            info?.let {
                val version = it.versionName?.takeIf(String::isNotBlank)?.let { name -> "$name (${it.longVersionCode})" }
                    ?: "build ${it.longVersionCode}"
                "${spec.title.substringBefore(" · ")} $version"
            }
        }
        installedVersions.updateText((listOf(getString(R.string.dex_version, BuildConfig.VERSION_NAME)) + components).joinToString("  ·  "))
    }

    private fun buildOutputSettings() {
        audioSettings = settingsNavigator.block(getString(R.string.dex_sound))
        usbAudioChoice = ui.toggle(audioSettings, getString(R.string.dex_send_sound_over_usb_carlife), prefs.usbPlaybackAudio) { checked ->
            if (!applyingAccessChoice && !accessChoiceLocked() && prefs.useDelegated) {
                prefs.usbPlaybackAudio = checked
                renderAccessControls()
            }
        }
        ui.help(usbAudioChoice.row, getString(R.string.dex_send_sound_over_usb_carlife)) { usbAudioHelp }
        usbAudioStatus = ui.text(audioSettings, "", 13f)
        ui.button(audioSettings, getString(R.string.dex_audio_sync)) { showReceiverAudioTiming() }
        autoMusicChoice = ui.toggle(audioSettings, getString(R.string.dex_resume_music_automatically_on_connection), prefs.autoMusicPlayback) {
            prefs.autoMusicPlayback = it
        }
        ui.help(autoMusicChoice.row, getString(R.string.dex_resume_music_automatically_on_connection)) {
            getString(R.string.dex_in_bridge_access_mode_music)
        }
        phoneSettings = settingsNavigator.subpage("phone-display", getString(R.string.dex_phone_screen_control), "")
        ui.text(phoneSettings, getString(R.string.dex_when_this_is_off_the))
        panelControlChoice = ui.toggle(phoneSettings, getString(R.string.dex_phone_display_control), prefs.desktopPanelControl) { checked ->
            if (!applyingAccessChoice && !accessChoiceLocked()) {
                prefs.desktopPanelControl = checked
                phoneIdle.refresh()
                renderAccessControls()
            }
        }
        ui.help(panelControlChoice.row, getString(R.string.dex_phone_display_control)) { panelControlHelp }
        phoneControlDetails = ui.group(phoneSettings)
        panelControlStatus = ui.text(phoneControlDetails, "", 13f)
        idleModeChoice = ui.button(phoneControlDetails, getString(R.string.dex_screen_off_method)) {
            val modes = listOf(PhoneIdleMode.PANEL, PhoneIdleMode.CURTAIN)
            android.app.AlertDialog.Builder(this).setTitle(getString(R.string.dex_phone_screen_off_method))
                .setSingleChoiceItems(modes.map { it.label }.toTypedArray(), modes.indexOf(prefs.phoneScreenMode)) { dialog, index ->
                    prefs.phoneScreenMode = modes[index]
                    dialog.dismiss()
                    phoneIdle.refresh()
                    renderAccessControls()
                }.setNegativeButton(getString(R.string.dex_cancel), null).show()
        }
        ui.help(idleModeChoice, getString(R.string.dex_phone_screen_off_method)) { idleModeHelp }
        idleTimeoutChoice = ui.button(phoneControlDetails, getString(R.string.dex_turn_off_after)) {
            val choices = PhoneIdleTimeout.entries
            android.app.AlertDialog.Builder(this).setTitle(getString(R.string.dex_turn_off_the_screen_while))
                .setSingleChoiceItems((choices.map { it.label } + getString(R.string.dex_no_timeout)).toTypedArray(),
                    if (prefs.phoneTimerEnabled) prefs.phoneIdleTimeout.ordinal else choices.size) { dialog, index ->
                    prefs.phoneTimerEnabled = index < choices.size
                    if (index < choices.size) prefs.phoneIdleTimeout = choices[index]
                    dialog.dismiss()
                    phoneIdle.refresh()
                    renderPhoneScreenControl()
                }.setNegativeButton(getString(R.string.dex_cancel), null).show()
        }
        ui.help(idleTimeoutChoice, getString(R.string.dex_phone_screen_timeout)) {
            getString(R.string.dex_choose_the_idle_time_while, idleModeHelp)
        }
        val notices = settingsNavigator.block(getString(R.string.dex_notifications_on_the_head_unit))
        val shade = ui.toggle(notices, getString(R.string.dex_show_the_notification_shade), false) {}
        shade.setEnabled(false)
        ui.help(shade.row, getString(R.string.dex_show_the_notification_shade)) {
            getString(R.string.dex_the_notification_shade_is_temporarily)
        }
        noticesHint = ui.text(notices, getString(R.string.dex_temporarily_disabled), 13f)
        val hud = settingsNavigator.block(getString(R.string.dex_instrument_cluster_and_hud))
        ui.help(hud.getChildAt(0), getString(R.string.dex_instrument_cluster_and_hud)) {
            getString(R.string.dex_the_track_title_and_available)
        }
        navigationChoice = ui.toggle(hud, getString(R.string.dex_navigation_hints_on_the_instrument), clusterPrefs.metaNavi) {
            clusterPrefs.metaNavi = it
            renderSettingsOverview()
        }
        ui.help(navigationChoice.row, getString(R.string.dex_navigation_hints_on_the_instrument)) {
            getString(R.string.dex_allow_bridge_notification_access_and)
        }
        streetNamesChoice = ui.toggle(hud, getString(R.string.dex_show_street_hints), clusterPrefs.metaNaviStreetNames) {
            clusterPrefs.metaNaviStreetNames = it
        }
        ui.help(streetNamesChoice.row, getString(R.string.dex_show_street_hints)) {
            getString(R.string.dex_sends_the_street_name_of)
        }
        val appNotifications = ui.button(hud, getString(R.string.dex_app_notification_settings)) {
            openNotificationSettings(Intent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS),
                Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS,
                getString(R.string.dex_open_the_app_notification_settings))
        }
        ui.help(appNotifications, getString(R.string.dex_app_notification_settings)) {
            getString(R.string.dex_opens_android_system_settings_allow)
        }

    }

    private fun showReceiverAudioTiming() {
        val selected = ReceiverAudioCalibration.selected(this)
        val dialog = AlertDialog.Builder(this).setTitle(getString(R.string.dex_audio_sync))
        if (selected == null) {
            dialog.setMessage(getString(R.string.dex_sync_works_automatically_after_the))
                .setPositiveButton(getString(R.string.dex_got_it), null).show()
            return
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(4))
            setSingleLine(); setText(selected.ms.toString()); selectAll()
            contentDescription = getString(R.string.dex_extra_audio_delay_milliseconds)
        }
        val alert = dialog.setMessage("${selected.name}\n\nBridge synchronizes the streams automatically. If sound from the CarLife speakers is still ahead of the picture, enter by how much: 0 to 2000 ms. 0 means automatic only. This offset does not apply to Bluetooth.")
            .setView(input).setNegativeButton(getString(R.string.dex_cancel), null).setPositiveButton(getString(R.string.dex_save), null).create()
        alert.setOnShowListener {
            alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val ms = input.text.toString().toIntOrNull()
                if (ms == null || ms !in 0..ReceiverAudioCalibration.MAX_MS) input.error = getString(R.string.dex_enter_0_to_2000_ms)
                else { ReceiverAudioCalibration.set(this, selected, ms); alert.dismiss() }
            }
        }
        alert.show()
    }

    private fun buildPermissionSettings() {
        val permissions = settingsNavigator.subpage("permissions", getString(R.string.dex_app_permissions), "")
        ui.help(ui.text(permissions, getString(R.string.dex_permission_status), 16f, true), getString(R.string.dex_permission_status)) {
            getString(R.string.dex_a_green_check_means_access)
        }
        activationAccessRow = ui.permission(permissions, getString(R.string.dex_desktop_access)) { openActivationSetup() }
        appPermissionList = ui.group(permissions)
        refreshPermissionList()
    }

    private fun refreshPermissionList() {
        if (!::appPermissionList.isInitialized) return
        appPermissionList.removeAllViews()
        DesktopPermissionList(this, ui).headswap(appPermissionList)
    }

    private fun hasNotificationAccess(): Boolean = runCatching {
        getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(
            android.content.ComponentName(this, com.headswap.desk.cluster.ClusterNavigationListener::class.java))
    }.getOrDefault(false)

    private fun renderSettingsOverview() {
        if (!::settingsNavigator.isInitialized || settingsPage.visibility != View.VISIBLE) return
        val listener = hasNotificationAccess()
        val battery = DesktopOnboardingActivity.batteryExempt(this)
        val notificationBlock = PhonePairingService.notificationBlock(this, needsCode = true)
        noticesHint.updateText(getString(R.string.dex_temporarily_disabled))
        val missing = mutableListOf<String>()
        val usbRequired = DesktopUsbDebugging.required(this)
        val usbState = DesktopUsbDebugging.state(this)
        if (usbRequired && usbState == DesktopUsbDebuggingPolicy.State.DISABLED) missing += getString(R.string.dex_missing_usb_debugging)
        if (!DesktopAccess.isReady(this)) missing += "app activation"
        if (clusterPrefs.metaNavi && !listener) missing += "notification access"
        if (notificationBlock != null) missing += when (notificationBlock) {
            PairingNotificationBlock.CODE_CHANNEL -> "code entry notification"
            PairingNotificationBlock.PROGRESS_CHANNEL -> "activation notifications"
            PairingNotificationBlock.APP -> getString(R.string.dex_bridge_notifications)
        }
        settingsNavigator.summary("permissions", when {
            missing.isNotEmpty() -> getString(R.string.dex_needs_setup_list, missing.joinToString(", "))
            !battery -> getString(R.string.dex_permissions_granted_you_can_remove)
            else -> getString(R.string.dex_all_set)
        })
        val access = DesktopAccess.isReady(this)
        activationAccessRow.update(access, if (access) getString(R.string.dex_permissions_granted) else getString(R.string.dex_app_activation_required))
    }

    private fun openNotificationSettings(primary: Intent, fallback: String, instructions: String) {
        for (intent in listOf(primary, Intent(fallback))) {
            try {
                startActivity(intent)
                return
            } catch (_: android.content.ActivityNotFoundException) {
                // Some vendor Settings packages omit the more specific screen.
            } catch (_: SecurityException) {
                // The OEM may also expose a screen that only system apps can start.
            }
        }
        android.app.AlertDialog.Builder(this).setTitle(getString(R.string.dex_notification_settings)).setMessage(instructions)
            .setPositiveButton(getString(R.string.dex_close), null).show()
    }

    private fun openSettings(open: Boolean) {
        if (open && settingsPage.visibility != View.VISIBLE) settingsNavigator.open(null)
        homePage.visibility = if (open) View.GONE else View.VISIBLE
        settingsPage.visibility = if (open) View.VISIBLE else View.GONE
        setTitle(if (open) getString(R.string.dex_settings) else getString(R.string.app_name))
        if (open) renderSettingsOverview()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (settingsPage.visibility == View.VISIBLE) settingsNavigator.back() else super.onBackPressed()
    }

    private fun field(parent: LinearLayout, label: String, initial: String, id: Int, secret: Boolean = false,
        address: Boolean = false, legacyBusyControl: Boolean = true) = EditText(this).apply {
        this.id = id
        hint = label
        setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY); setSingleLine(true)
        inputType = when {
            address -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            secret -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> InputType.TYPE_CLASS_NUMBER
        }
        filters = arrayOf(InputFilter.LengthFilter(if (address) 80 else if (secret) 6 else 5))
        setText(initial)
        isSaveEnabled = !secret
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        parent.addView(this, LinearLayout.LayoutParams(-1, dp(52)))
        // The phone activation prompt stays editable while its foreground worker is waiting.
        // Toggling enabled off/on during a status refresh dismisses Android's input connection.
        if (legacyBusyControl) inputViews.add(this)
    }


    private fun accessLabel(mode: DesktopAccessMode): String = when (mode) {
        DesktopAccessMode.COMPUTER -> getString(R.string.dex_bridge_access)
        DesktopAccessMode.SHIZUKU -> getString(R.string.dex_shizuku)
        DesktopAccessMode.LEGACY_ADB -> getString(R.string.dex_built_in_adb_fallback)
    }

    private fun chooseAccessMode() {
        if (accessChoiceLocked()) return
        val methods = ActivationMethod.entries
        AlertDialog.Builder(this).setTitle(getString(R.string.dex_activation_method))
            .setSingleChoiceItems(methods.map { it.label }.toTypedArray(), methods.indexOf(prefs.activationMethod)) { dialog, index ->
                dialog.dismiss()
                val method = methods[index]
                if (accessChoiceLocked() || method == prefs.activationMethod) return@setSingleChoiceItems
                val backend = method.backend(prefs.desktopMode)
                if (backend == null) {
                    AlertDialog.Builder(this).setTitle(getString(R.string.dex_samsung_dex))
                        .setMessage(getString(R.string.dex_for_this_profile_use_shizuku))
                        .setPositiveButton(getString(R.string.dex_got_it), null).show()
                    return@setSingleChoiceItems
                }
                if (requireBackendHandoff(backend)) return@setSingleChoiceItems
                cancelContinuation()
                prefs.activationMethod = method
                manualAdbOpen = false
                renderAccessControls()
                showAccessSetup()
            }.setNegativeButton(getString(R.string.dex_cancel), null).show()
    }

    private fun selectDesktopProfile(mode: Int, entry: DesktopComponentEntry?, mediaAllowed: Boolean) {
        if (accessChoiceLocked()) return
        if (requireBackendHandoff(prefs.accessModeFor(mode))) return
        if (entry == null) DesktopComponents.clear(this)
        else if (!DesktopComponents.select(this, entry, mediaAllowed)) {
            AlertDialog.Builder(this).setTitle(getString(R.string.dex_the_component_has_changed))
                .setMessage(getString(R.string.dex_reopen_the_profile_list_and))
                .setPositiveButton(getString(R.string.dex_got_it), null).show()
            return
        }
        selectedPanel = entry
        cancelContinuation()
        prefs.desktopMode = mode
        manualAdbOpen = false
        renderAccessControls()
        showAccessSetup()
    }

    private fun requireBackendHandoff(next: DesktopAccessMode): Boolean {
        if (!DesktopBackendTransitionPolicy.requiresActivationEnd(DelegatedDesktopAccess.ownsActivation,
                prefs.accessMode, next)) return false
        showBackendHandoff(next)
        return true
    }

    private fun showBackendHandoff(next: DesktopAccessMode) {
        AlertDialog.Builder(this).setTitle(getString(R.string.dex_switching_to, accessLabel(next)))
            .setMessage(getString(R.string.dex_end_the_current_activation_first))
            .setPositiveButton(getString(R.string.dex_end_access_and_close)) { _, _ -> finishActivationForBackendChange() }
            .setNegativeButton(getString(R.string.dex_cancel), null).show()
    }

    private fun finishActivationForBackendChange() {
        if (accessChoiceLocked() || !DelegatedDesktopAccess.ownsActivation) return
        if (DelegatedDesktopAccess.requestStop()) {
            endingComputerAccess = true
            cancelContinuation()
            val recovery = if (IndependentRecoveryAccess.hasManagedState(this))
                " The extra debugging Bridge opened will be closed if its owner is confirmed. If the restore is not confirmed, a notice about unfinished setup will remain at next launch." else ""
            showState(getString(R.string.dex_ending_bridge_access), getString(R.string.dex_the_app_will_close_once, recovery), busy = true)
            renderAccessControls()
        }
    }

    private fun numberField(label: String, value: Int, maxDigits: Int) = EditText(this).apply {
        hint = label
        inputType = InputType.TYPE_CLASS_NUMBER
        filters = arrayOf(InputFilter.LengthFilter(maxDigits))
        setSingleLine(true)
        setText(value.toString())
        selectAll()
    }

    private fun showCustomResolution() {
        val width = numberField(getString(R.string.dex_width_pixels), prefs.customDesktopWidth, 5)
        val height = numberField(getString(R.string.dex_height_pixels), prefs.customDesktopHeight, 5)
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(TextView(this@DexSetupActivity).apply {
                text = getString(R.string.dex_width_640_1920_height_480)
            })
            addView(width)
            addView(height)
        }
        val dialog = android.app.AlertDialog.Builder(this).setTitle(getString(R.string.dex_custom_resolution))
            .setView(fields).setPositiveButton(getString(R.string.dex_save), null).setNegativeButton(getString(R.string.dex_cancel), null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (accessChoiceLocked()) { dialog.dismiss(); renderAccessControls(); return@setOnClickListener }
                val w = width.text.toString().toIntOrNull()
                val h = height.text.toString().toIntOrNull()
                if (w == null || w !in 640..1920 || w % 2 != 0) {
                    width.error = getString(R.string.dex_enter_an_even_width_from); return@setOnClickListener
                }
                if (h == null || h !in 480..1080 || h % 2 != 0 || h > w) {
                    height.error = getString(R.string.dex_even_height_480_1080_not); return@setOnClickListener
                }
                runCatching { prefs.setCustomDesktopSize(w, h) }
                    .onSuccess { dialog.dismiss(); renderAccessControls() }
                    .onFailure { height.error = it.message ?: getString(R.string.dex_size_not_supported) }
            }
        }
        dialog.show()
    }

    private fun showCustomBitrate() {
        val value = numberField(getString(R.string.dex_mbps), prefs.desktopBitrateMbps, 2)
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(TextView(this@DexSetupActivity).apply {
                text = getString(R.string.dex_a_whole_number_from_1)
            })
            addView(value)
        }
        val dialog = AlertDialog.Builder(this).setTitle(getString(R.string.dex_custom_video_bitrate))
            .setView(fields).setPositiveButton(getString(R.string.dex_save), null).setNegativeButton(getString(R.string.dex_cancel), null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (accessChoiceLocked()) { dialog.dismiss(); renderAccessControls(); return@setOnClickListener }
                val mbps = value.text.toString().trim().toIntOrNull()
                if (mbps == null || mbps !in 1..20) {
                    value.error = getString(R.string.dex_enter_a_whole_number_from); return@setOnClickListener
                }
                prefs.desktopBitrateMbps = mbps
                dialog.dismiss()
                renderAccessControls()
            }
        }
        dialog.show()
    }

    private fun showCustomDensity() {
        val value = numberField("DPI", prefs.desktopDensity.takeIf { it > 0 } ?: 160, 4)
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(TextView(this@DexSetupActivity).apply {
                text = getString(R.string.dex_96_to_640_dpi_a)
            })
            addView(value)
        }
        val dialog = android.app.AlertDialog.Builder(this).setTitle(getString(R.string.dex_custom_interface_size))
            .setView(fields).setPositiveButton(getString(R.string.dex_save), null).setNegativeButton(getString(R.string.dex_cancel), null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (accessChoiceLocked()) { dialog.dismiss(); renderAccessControls(); return@setOnClickListener }
                val dpi = value.text.toString().toIntOrNull()
                if (dpi == null || dpi !in 96..640) {
                    value.error = getString(R.string.dex_enter_a_number_from_96); return@setOnClickListener
                }
                prefs.desktopDensity = dpi
                dialog.dismiss()
                renderAccessControls()
            }
        }
        dialog.show()
    }

    private fun beginShizuku(explicit: Boolean) {
        if (!canBeginWork()) return
        prepareAttempt(explicit)
        when (val status = DexPrivilegeAccess.status(this)) {
            DexPrivilegeAccess.Status.READY -> readyWithDesktop()
            DexPrivilegeAccess.Status.PERMISSION_REQUIRED -> {
                showShizukuSetup(status)
                if (!explicit) return
                shizukuPermissionToken = flow.token
                showState(getString(R.string.dex_allow_shizuku_access), getString(R.string.dex_confirm_the_request_for_bridge), busy = true)
                try { DexPrivilegeAccess.requestPermission(REQUEST_SHIZUKU) }
                catch (_: Exception) {
                    shizukuPermissionToken = null
                    showShizukuSetup(DexPrivilegeAccess.status(this))
                }
            }
            else -> showShizukuSetup(status)
        }
    }

    /** Every backend prepares its access first; only this continuation chooses a transport. */
    private fun readyWithDesktop() {
        if (!visible || stopped) return
        if (!DesktopAccess.isReadyForProjection(this)) { showAccessSetup(); return }
        if (wizardStep) {
            showState(getString(R.string.dex_access_active), getString(R.string.dex_tap_finish_setup_then_connect))
            return
        }
        setup.visibility = View.GONE
        shizukuSetup.visibility = View.GONE
        armed = true
        // No local ADB work is needed after activation, irrespective of the CarLife transport.
        if (!WirelessCarLife.preferUsb(this)) {
            if (retryUsbPermission && WirelessCarLife.missingPermissions(this).isNotEmpty()) {
                armed = false
                WirelessCarLife.start(this)
                return
            }
            if (WirelessCarLife.startReady(this)) {
                monitorBridge = true
                bridgeStartedAt = SystemClock.elapsedRealtime()
                showState(getString(R.string.dex_connecting_over_wi_fi), getString(R.string.dex_open_wireless_carlife_on_the), busy = true)
            } else {
                armed = false
                showState(getString(R.string.dex_set_up_wi_fi_carlife), WirelessCarLife.unavailableReason(this) ?: CarLifeState.status)
            }
        } else scanUsb(retryUsbPermission)
    }

    private fun beginDelegated(explicit: Boolean) {
        if (!canBeginWork()) return
        prepareAttempt(explicit)
        if (prefs.desktopMode == DesktopModePolicy.SAMSUNG_DEX) {
            showState(getString(R.string.dex_choose_android_desktop_or_drivedeck), getString(R.string.dex_bridge_access_without_shizuku_does))
            return
        }
        if (DelegatedDesktopAccess.isReady(this)) readyWithDesktop() else {
            showDelegatedSetup()
            if (explicit) openActivationSetup()
        }
    }

    private fun showAccessSetup() {
        when {
            prefs.useDelegated -> showDelegatedSetup()
            prefs.useShizuku -> showShizukuSetup(DexPrivilegeAccess.status(this))
            else -> showSetup()
        }
    }

    private fun showDelegatedSetup() {
        setup.visibility = View.GONE
        shizukuSetup.visibility = View.GONE
        if (DelegatedDesktopAccess.isReady(this)) {
            showState(getString(R.string.dex_bridge_access_active), getString(R.string.dex_connect_carlife_the_way_you_3))
        } else {
            showState(getString(R.string.dex_activation_required), getString(R.string.dex_activate_bridge_then_connect_carlife))
        }
    }

    private fun openActivationSetup() {
        setupRequested = true
        openSettings(true)
        if (intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)) settingsNavigator.openEntry("activation")
        else settingsNavigator.open("activation")
        renderAccessControls()
    }

    private fun wizardCanFinish(): Boolean = DesktopOnboardingPolicy.canComplete(prefs.initialSetupReviewed,
        wizardProfileAvailable, if (prefs.useDelegated) DesktopAccess.activationSetupComplete(this) else DesktopAccess.isReadyForProjection(this))

    private fun returnToWizardPermissions() {
        prefs.initialSetupStep = 1
        startActivity(Intent(this, DesktopOnboardingActivity::class.java))
        finish()
    }

    private fun openPermissionSettings() {
        openSettings(true)
        if (intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)) settingsNavigator.openEntry("permissions")
        else settingsNavigator.open("permissions")
        renderSettingsOverview()
    }

    private fun showComputerActivationHelp() {
        if (accessChoiceLocked() || requireBackendHandoff(DesktopAccessMode.COMPUTER)) return
        if (ActivationMethod.COMPUTER.backend(prefs.desktopMode) == null) return
        prefs.activationMethod = ActivationMethod.COMPUTER
        openActivationSetup()
    }

    private fun beginPhoneActivation() {
        if (canRetryFailedProjection()) {
            stopProjectionForActivation()
            return
        }
        if (!canStartPhoneActivation()) return
        if (DesktopUsbDebugging.confirmedMissing(this)) {
            AlertDialog.Builder(this).setTitle(getString(R.string.dex_turn_on_usb_debugging))
                .setMessage(DesktopUsbDebugging.MISSING)
                .setNegativeButton(getString(R.string.dex_later), null)
                .setPositiveButton(getString(R.string.dex_open_settings)) { _, _ -> openDebugSettings() }.show()
            return
        }
        if (DesktopActivationCoordinator.currentStep(this) == DesktopReadinessPolicy.Step.RECONFIGURATION_REQUIRED) {
            showState(getString(R.string.dex_access_needs_updating), getString(R.string.dex_the_selected_features_need_additional))
            return
        }
        if (independentRecoveryApplicable() && !prefs.independentRecoveryWithoutWifi) {
            AlertDialog.Builder(this).setTitle(getString(R.string.dex_automatic_recovery))
                .setMessage(getString(R.string.dex_to_recover_after_usb_disconnects))
                .setNegativeButton(getString(R.string.dex_cancel), null)
                .setPositiveButton(getString(R.string.dex_allow_and_activate)) { _, _ ->
                    if (canStartPhoneActivation()) {
                        prefs.independentRecoveryWithoutWifi = true
                        startNotificationActivation(openSettings = !prefs.hasPaired)
                    }
                }.show()
        } else startNotificationActivation(openSettings = !prefs.hasPaired)
    }

    private fun startNotificationActivation(openSettings: Boolean, allowWithoutNotification: Boolean = false,
        requestNotificationPermission: Boolean = true) {
        if (!canStartPhoneActivation()) return
        if (DesktopActivationCoordinator.isReady(this)) {
            prepareAttempt(explicit = true)
            PhonePairingService.start(this, allowWithoutNotification = allowWithoutNotification)
            observePhoneActivation(force = true)
            return
        }
        if (!allowWithoutNotification && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            requestNotificationPermission) {
            pairingPermissionAction = { startNotificationActivation(openSettings, requestNotificationPermission = false) }
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_PAIRING_NOTIFICATIONS)
            return
        }
        val block = PhonePairingService.notificationBlock(this, !prefs.hasPaired)
        if (!allowWithoutNotification && block != null) {
            showPairingNotificationBlocked(block, openSettings)
            return
        }
        withNetworkPermission {
            if (!visible || !canStartPhoneActivation()) return@withNetworkPermission
            prepareAttempt(explicit = true)
            if (PhonePairingService.start(this, allowWithoutNotification = allowWithoutNotification) == null) {
                PhonePairingService.notificationBlock(this, !prefs.hasPaired)?.let { showPairingNotificationBlocked(it, openSettings) }
                return@withNetworkPermission
            }
            showState(getString(R.string.dex_activation_on_the_phone), getString(R.string.dex_checking_access_if_a_new), busy = true)
            if (openSettings) openDebugSettings()
        }
    }

    private fun showPairingNotificationBlocked(block: PairingNotificationBlock, openSettings: Boolean = !prefs.hasPaired) {
        val reason = when (block) {
            PairingNotificationBlock.APP -> getString(R.string.dex_bridge_notifications_are_turned_off)
            PairingNotificationBlock.CODE_CHANNEL -> getString(R.string.dex_the_pairing_code_entry_channel)
            PairingNotificationBlock.PROGRESS_CHANNEL -> getString(R.string.dex_the_bridge_activation_channel_is)
        }
        AlertDialog.Builder(this).setTitle(getString(R.string.dex_pairing_code_entry))
            .setMessage(getString(R.string.dex_pairing_notification_blocked, reason))
            .setPositiveButton(getString(R.string.dex_notification_settings)) { _, _ ->
                runCatching { startActivity(PhonePairingService.notificationSettings(this, block)) }
                    .onFailure { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
            }
            .setNegativeButton(getString(R.string.dex_enter_in_the_app)) { _, _ ->
                startNotificationActivation(openSettings, allowWithoutNotification = true)
            }.show()
    }

    private fun beginPhonePair() {
        val value = PairingReplyPolicy.code(phonePairCode.text)
        if (value == null) {
            phonePairCode.error = getString(R.string.dex_enter_the_6_digit_code)
            phonePairCode.requestFocus()
            return
        }
        val attempt = phoneReplyAttempt
        if (attempt != null && PhonePairingService.submitCode(this, attempt, value)) phonePairCode.text.clear()
        else phonePairCode.error = getString(R.string.dex_this_entry_is_already_complete)
    }

    private fun canStartPhoneActivation(): Boolean {
        if (!visible || activationStopPending || !prefs.useDelegated || prefs.activationMethod != ActivationMethod.WIFI || phoneLaunchCommitted || PhonePairingService.active) return false
        if (BridgeService.alive || DexState.running) {
            showState(getString(R.string.dex_stop_the_connection_first), getString(R.string.dex_stop_the_session_with_the))
            return false
        }
        if (workerBusy.get()) {
            showState(getString(R.string.dex_the_previous_operation_is_still), getString(R.string.dex_wait_for_it_to_finish))
            return false
        }
        return true
    }

    /** A failed projection must not trap the user behind a disabled reactivation button. */
    private fun canRetryFailedProjection(): Boolean = visible && !endingComputerAccess && permissionAction == null && prefs.useDelegated &&
        prefs.activationMethod == ActivationMethod.WIFI && !activationStopPending &&
        !phoneLaunchCommitted && !PhonePairingService.active && !workerBusy.get() &&
        DexState.error != null && !desktopConnectionReady() && (BridgeService.alive || DexState.running)

    private fun stopProjectionForActivation() {
        cancelContinuation()
        activationStopPending = true
        Actions.stopBridge(this)
        val deadline = SystemClock.elapsedRealtime() + 5_000
        showState(getString(R.string.dex_preparing_reactivation), getString(R.string.dex_ending_the_failed_connection_granted), busy = true)
        main.post(object : Runnable {
            override fun run() {
                if (!activationStopPending || !visible || isDestroyed) return
                if (!BridgeService.alive && !DexState.running) {
                    activationStopPending = false
                    screenBusy = false
                    beginPhoneActivation()
                } else if (SystemClock.elapsedRealtime() >= deadline) {
                    activationStopPending = false
                    showState(getString(R.string.dex_the_connection_is_still_closing), getString(R.string.dex_wait_for_it_to_stop))
                } else main.postDelayed(this, 100)
            }
        })
    }

    private fun confirmRestoreDebugMode() {
        if (accessChoiceLocked() || !DesktopActivationUiPolicy.showRepair(IndependentRecoveryAccess.snapshot(this).kind)) return
        AlertDialog.Builder(this).setTitle(getString(R.string.dex_restore_regular_adb_mode))
            .setMessage(getString(R.string.dex_the_extra_network_adb_mode))
            .setNegativeButton(getString(R.string.dex_cancel), null)
            .setPositiveButton(getString(R.string.dex_restore_regular_mode)) { _, _ -> restoreDebugMode() }.show()
    }

    private fun restoreDebugMode() {
        if (accessChoiceLocked() || !workerBusy.compareAndSet(false, true)) return
        val app = applicationContext
        restoringDebugMode = true
        showState(getString(R.string.dex_restoring_regular_adb_mode), getString(R.string.dex_wait_while_bridge_checks_that), busy = true)
        worker.execute {
            val result = runCatching { IndependentRecoveryAccess.restoreExplicitly(app) }
            workerBusy.set(false)
            main.post {
                if (isFinishing || isDestroyed) return@post
                restoringDebugMode = false
                screenBusy = false
                result.fold(
                    onSuccess = { showState(getString(R.string.dex_regular_adb_mode_restored), getString(R.string.dex_the_extra_port_is_closed)) },
                    onFailure = { showState(getString(R.string.dex_mode_restore_not_confirmed), it.message ?: getString(R.string.dex_could_not_confirm_that_regular)) }
                )
                renderAccessControls()
            }
        }
    }

    private fun observePhoneActivation(force: Boolean = false): Boolean {
        if (!prefs.useDelegated) return false
        if (!PhonePairingService.active && PhonePairingService.resumeCommittedActivation(this)) {
            phoneLaunchCommitted = false
            showState(getString(R.string.dex_checking_the_desktop), getString(R.string.dex_permissions_granted_checking_the_independent), busy = true)
            return true
        }
        val attempt = PhonePairingService.snapshot
        if (PhonePairingService.active) {
            phoneLaunchCommitted = attempt.phase == PhonePairingService.Phase.DISPATCHED
            showState(getString(R.string.dex_activation_on_the_phone), attempt.message, busy = true)
            return true
        }
        val status = PhoneActivationStatus.read(this)
        // The new process may already hold grants while its original launcher is still checking them.
        // Keep that exact transaction busy; do not offer a second activation in this interval.
        if (status.phase == PhoneActivationStatus.Phase.PENDING &&
            status.activationBinding != PhoneCommittedActivationPolicy.Binding.OTHER) {
            phoneLaunchCommitted = true
            showState(getString(R.string.dex_enabling_bridge_access), getString(R.string.dex_checking_that_the_independent_display), busy = true)
            return true
        }
        val ready = DesktopAccess.activationSetupComplete(this)
        val baseReady = DelegatedDesktopAccess.isReady(this)
        // A receipt describes one earlier attempt. Live capabilities take precedence after restart.
        if (ready) {
            phoneLaunchCommitted = false
            if (!setupResumeScheduled && prefs.initialSetupInProgress && prefs.initialSetupStep == 2 &&
                !intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)) {
                setupResumeScheduled = true
                startActivity(Intent(this, DesktopOnboardingActivity::class.java))
                return true
            }
            if (force || phoneStatusSeen != "live-ready") {
                phoneStatusSeen = "live-ready"
                cancelContinuation()
                showState(getString(R.string.dex_bridge_access_active), getString(R.string.dex_connect_carlife_the_way_you_4))
                if (!setupRequested && !stopped && visible && !intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)) readyWithDesktop()
                return true
            }
            return false
        }
        val liveStatus = activationUiStatus(ready)
        if (liveStatus.state == DesktopActivationUiPolicy.State.CONNECTED ||
            liveStatus.state == DesktopActivationUiPolicy.State.ACCESS_ACTIVE) {
            phoneLaunchCommitted = false
            val key = "live:${liveStatus.state}:${liveStatus.recovery}"
            if (force || phoneStatusSeen != key) {
                phoneStatusSeen = key
                showState(activationSummary(liveStatus), activationExplanation(liveStatus))
                return true
            }
            return false
        }
        if (attempt.phase == PhonePairingService.Phase.FAILED || attempt.phase == PhonePairingService.Phase.CANCELLED) {
            val key = "service:${attempt.attempt}:${attempt.phase}:${attempt.message}"
            if (force || phoneStatusSeen != key) {
                phoneStatusSeen = key
                phoneLaunchCommitted = false
                cancelContinuation()
                showState(if (attempt.phase == PhonePairingService.Phase.FAILED) getString(R.string.dex_activation_not_completed) else getString(R.string.dex_activation_cancelled), attempt.message)
                return true
            }
            return false
        }
        if (baseReady) {
            phoneLaunchCommitted = false
            if (force || phoneStatusSeen != "live-access") {
                phoneStatusSeen = "live-access"
                showState(getString(R.string.dex_desktop_preparation_not_completed), getString(R.string.dex_app_permissions_are_kept_tap))
                return true
            }
            return false
        }
        val key = "${status.phase}:${status.startedElapsedMs}:${status.message}"
        when (status.phase) {
            PhoneActivationStatus.Phase.PENDING -> {
                phoneLaunchCommitted = true
                showState(getString(R.string.dex_enabling_bridge_access), getString(R.string.dex_wait_for_the_restart_and), busy = true)
                return true
            }
            PhoneActivationStatus.Phase.FAILED -> if (force || phoneStatusSeen != key || phoneLaunchCommitted) {
                phoneStatusSeen = key
                phoneLaunchCommitted = false
                cancelContinuation()
                showState(getString(R.string.dex_activation_not_completed), status.message)
                return true
            }
            PhoneActivationStatus.Phase.READY, PhoneActivationStatus.Phase.IDLE -> {
                phoneLaunchCommitted = false
            }
        }
        return false
    }

    private fun showShizukuSetup(status: DexPrivilegeAccess.Status, denied: Boolean = false) {
        setup.visibility = View.GONE
        shizukuSetup.visibility = if (status == DexPrivilegeAccess.Status.READY) View.GONE else View.VISIBLE
        shizukuManagerButton.updateText(if (status == DexPrivilegeAccess.Status.NOT_INSTALLED) getString(R.string.dex_install_shizuku) else getString(R.string.dex_open_shizuku))
        val instruction = when (status) {
            DexPrivilegeAccess.Status.NOT_INSTALLED -> getString(R.string.dex_install_shizuku_from_its_official)
            DexPrivilegeAccess.Status.NOT_RUNNING -> getString(R.string.dex_the_shizuku_service_is_not)
            DexPrivilegeAccess.Status.PERMISSION_REQUIRED -> if (denied) getString(R.string.dex_access_not_allowed_tap_connect) else getString(R.string.dex_tap_connect_and_allow_access)
            DexPrivilegeAccess.Status.DENIED_PERMANENTLY -> getString(R.string.dex_open_shizuku_authorized_applications_and)
            DexPrivilegeAccess.Status.READY -> getString(R.string.dex_connect_carlife_the_way_you)
        }
        shizukuHelp.updateText(if (status == DexPrivilegeAccess.Status.NOT_INSTALLED)
            getString(R.string.dex_setup_is_done_in_the)
        else getString(R.string.dex_after_the_phone_restarts_start))
        val heading = when (status) {
            DexPrivilegeAccess.Status.NOT_INSTALLED -> getString(R.string.dex_shizuku_required)
            DexPrivilegeAccess.Status.NOT_RUNNING -> getString(R.string.dex_start_shizuku)
            DexPrivilegeAccess.Status.PERMISSION_REQUIRED, DexPrivilegeAccess.Status.DENIED_PERMANENTLY -> getString(R.string.dex_allow_shizuku_access)
            DexPrivilegeAccess.Status.READY -> getString(R.string.dex_shizuku_ready)
        }
        showState(heading, instruction)
    }

    private fun openShizuku() {
        val intent = packageManager.getLaunchIntentForPackage(DexPrivilegeAccess.MANAGER_PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse(DexPrivilegeAccess.DOWNLOAD_URL))
        try { startActivity(intent) }
        catch (_: Exception) { showState(getString(R.string.dex_could_not_open_shizuku), getString(R.string.dex_open_the_shizuku_app_on)) }
    }

    private fun accessChoiceLocked(): Boolean = endingComputerAccess || activationStopPending || PhonePairingService.active || phoneLaunchCommitted || screenBusy || armed || monitorBridge || workerBusy.get() ||
        BridgeService.alive || DexState.running || restartAt != 0L || permissionAction != null || shizukuPermissionToken != null

    private fun independentRecoveryApplicable(): Boolean = Build.VERSION.SDK_INT >= 37 && prefs.useDelegated &&
        prefs.desktopMode != DesktopModePolicy.SAMSUNG_DEX

    private fun activationUiStatus(setupReady: Boolean = DesktopAccess.activationSetupComplete(this)): DesktopActivationUiPolicy.Status {
        val facts = if (prefs.useDelegated) DesktopActivationCoordinator.facts(this) else null
        val needsNewGrants = facts != null && facts.grants &&
            (prefs.usbPlaybackAudio && !facts.audio || prefs.desktopPanelControl && !facts.panel && !facts.panelUnsupported)
        return DesktopActivationUiPolicy.status(
            inProgress = restoringDebugMode || activationStopPending || PhonePairingService.active || phoneLaunchCommitted,
            committedBlocked = PhonePairingService.blocksProjectionForCommittedActivation(this),
            accessReady = DesktopAccess.isReady(this), needsNewGrants = needsNewGrants,
            hostMissing = facts != null && facts.hostRequired && !facts.host,
            projectionReady = desktopConnectionReady(), setupReady = setupReady,
            attemptFailed = !setupReady && PhonePairingService.snapshot.phase == PhonePairingService.Phase.FAILED,
            recoveryRequested = IndependentRecoveryAccess.requested(this),
            recoveryNeedsApply = facts?.modePending == true,
            recoveryNeedsVerification = facts?.recoveryNeedsVerification == true,
            usbDebuggingMissing = facts?.usbDebuggingMissing == true)
    }

    private fun activationSummary(status: DesktopActivationUiPolicy.Status): String = when (status.state) {
        DesktopActivationUiPolicy.State.ACTIVATING -> getString(R.string.dex_in_progress)
        DesktopActivationUiPolicy.State.INCOMPLETE -> getString(R.string.dex_preparation_not_completed)
        DesktopActivationUiPolicy.State.NEEDS_ACCESS -> getString(R.string.dex_activation_required)
        DesktopActivationUiPolicy.State.NEEDS_UPDATED_ACCESS -> getString(R.string.dex_access_needs_updating)
        DesktopActivationUiPolicy.State.DESKTOP_UNAVAILABLE -> getString(R.string.dex_desktop_unavailable)
        DesktopActivationUiPolicy.State.CONNECTED -> getString(R.string.dex_desktop_connected)
        DesktopActivationUiPolicy.State.READY, DesktopActivationUiPolicy.State.ACCESS_ACTIVE -> getString(R.string.dex_access_active)
        DesktopActivationUiPolicy.State.FAILED -> getString(R.string.dex_activation_not_completed)
        DesktopActivationUiPolicy.State.USB_DEBUGGING_REQUIRED -> getString(R.string.dex_turn_on_usb_debugging)
    }

    private fun recoveryExplanation(status: DesktopActivationUiPolicy.Status): String = when (status.recovery) {
        DesktopActivationUiPolicy.Recovery.NEEDS_SETUP -> getString(R.string.dex_recovery_after_disconnection_needs_setup)
        DesktopActivationUiPolicy.Recovery.UNVERIFIED -> getString(R.string.dex_readiness_for_the_next_reconnection)
        DesktopActivationUiPolicy.Recovery.NOT_REQUIRED, DesktopActivationUiPolicy.Recovery.READY -> ""
    }

    private fun activationExplanation(status: DesktopActivationUiPolicy.Status): String = when (status.state) {
        DesktopActivationUiPolicy.State.ACTIVATING -> hint.text.toString()
        DesktopActivationUiPolicy.State.INCOMPLETE -> getString(R.string.dex_permissions_are_kept_but_the)
        DesktopActivationUiPolicy.State.NEEDS_ACCESS -> getString(R.string.dex_activate_bridge_with_the_selected)
        DesktopActivationUiPolicy.State.NEEDS_UPDATED_ACCESS -> getString(R.string.dex_the_selected_features_need_additional)
        DesktopActivationUiPolicy.State.DESKTOP_UNAVAILABLE -> getString(R.string.dex_app_permissions_are_kept_but)
        DesktopActivationUiPolicy.State.CONNECTED -> listOf(getString(R.string.dex_the_picture_is_being_sent, DesktopAudioState.status), recoveryExplanation(status)).filter(String::isNotBlank).joinToString("\n")
        DesktopActivationUiPolicy.State.ACCESS_ACTIVE -> listOf(getString(R.string.dex_app_permissions_and_the_desktop), recoveryExplanation(status)).filter(String::isNotBlank).joinToString("\n")
        DesktopActivationUiPolicy.State.READY -> getString(R.string.dex_connect_carlife_the_way_you_2)
        DesktopActivationUiPolicy.State.FAILED -> PhonePairingService.snapshot.message
        DesktopActivationUiPolicy.State.USB_DEBUGGING_REQUIRED -> DesktopUsbDebugging.MISSING
    }

    private fun renderAccessControls() {
        val desktop = prefs.useDesktopService
        val enabled = !accessChoiceLocked()
        val computerReady = prefs.useDelegated && DelegatedDesktopAccess.isReady(this)
        val accessReady = DesktopAccess.isReady(this)
        initialSetupSection.visibility = if (prefs.initialSetupCompleted) View.GONE else View.VISIBLE
        setupDoneButton.visibility = if (wizardStep || !PhonePairingService.active && !phoneLaunchCommitted) View.VISIBLE else View.GONE
        setupDoneButton.isEnabled = !wizardStep || (!PhonePairingService.active && !phoneLaunchCommitted && wizardCanFinish())
        setupDoneButton.updateText(if (wizardStep) getString(R.string.dex_finish_setup) else if (intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)) getString(R.string.dex_back_to_setup) else getString(R.string.dex_back_to_home))
        val activationReady = DesktopAccess.activationSetupComplete(this)
        val activationUi = activationUiStatus(activationReady)
        setupAccessButton.visibility = if (activationReady || activationUi.state == DesktopActivationUiPolicy.State.CONNECTED) View.GONE else View.VISIBLE
        setupAccessButton.updateText(if (computerReady) getString(R.string.dex_reactivate) else getString(R.string.dex_activate))
        setupAccessButton.isEnabled = !PhonePairingService.active && !phoneLaunchCommitted
        val activationInProgress = restoringDebugMode || activationStopPending || PhonePairingService.active || phoneLaunchCommitted
        settingsNavigator.summary("activation", activationSummary(activationUi))
        activationProgress.visibility = if (activationInProgress) View.VISIBLE else View.GONE
        activationStatus.updateText(if (activationInProgress) title.text.toString() else activationSummary(activationUi))
        activationStatusHint.updateText(activationExplanation(activationUi))
        val wirelessPrefs = WirelessPrefs(this)
        val wirelessSelected = wirelessPrefs.enabled
        val transportLabel = when (wirelessPrefs.mode) {
            CarLifeConnectionMode.USB -> "USB"
            CarLifeConnectionMode.WIFI -> getString(R.string.dex_wi_fi)
            CarLifeConnectionMode.AUTO -> getString(R.string.dex_automatic)
        }
        connectionModeChoice.updateText("$transportLabel ▾")
        connectionModeChoice.isEnabled = enabled
        wirelessSetupButton.visibility = if (wirelessSelected) View.VISIBLE else View.GONE
        wirelessSetupButton.isEnabled = enabled
        accessHint.updateText(when {
            computerReady && !DelegatedDesktopInstrumentation.keyboardRoutingReady -> getString(R.string.dex_bridge_is_waiting_for_the)
            desktop -> "$transportLabel CarLife · ${prefs.desktopResolutionLabel}"
            else -> "$transportLabel CarLife · DeX over ADB · 1280 × 720"
        })
        if (desktop) setup.visibility = View.GONE
        adbOptions.visibility = if (desktop) View.GONE else View.VISIBLE
        adbAdvanced.visibility = if (!desktop && manualAdbOpen) View.VISIBLE else View.GONE
        adbOptions.updateText(if (manualAdbOpen) getString(R.string.dex_hide_manual_entry) else getString(R.string.dex_enter_the_address_and_ports))
        desktopChoice.updateText(getString(R.string.dex_profile_2, desktopProfileName))
        desktopChoice.isEnabled = enabled
        installProfileButton.visibility = View.GONE // Roadmap 4.5: no installable desktop component is offered for DriveDeck
        desktopChoiceHint.updateText(if (prefs.desktopMode == DesktopModePolicy.DRIVEDECK && !driveDeckInstalled)
            getString(R.string.dex_drivedeck_is_not_available_in)
            else if (!enabled) getString(R.string.dex_stop_the_connection_to_change_4)
            else when (prefs.desktopMode) {
                DesktopModePolicy.DRIVEDECK -> getString(R.string.dex_map_and_player_side_by)
                DesktopModePolicy.SAMSUNG_DEX -> getString(R.string.dex_the_samsung_desktop_on_the)
                else -> getString(R.string.dex_an_app_sidebar_and_the)
            })
        accessChoice.updateText(getString(R.string.dex_method, prefs.activationMethod.label))
        accessChoice.isEnabled = enabled
        accessChangeHint.visibility = if (enabled) View.GONE else View.VISIBLE
        accessChangeHint.updateText(getString(R.string.dex_stop_the_connection_to_change))
        activationRepairSection.visibility = if (!activationInProgress &&
            DesktopActivationUiPolicy.showRepair(IndependentRecoveryAccess.snapshot(this).kind)) View.VISIBLE else View.GONE
        activationRepairButton.isEnabled = enabled
        activationRepairHint.updateText(getString(R.string.dex_closing_of_the_extra_network) +
            if (enabled) getString(R.string.dex_the_fix_asks_for_separate)
            else getString(R.string.dex_stop_the_connection_first_then))
        finishComputerAccess.visibility = if (!wizardStep && DelegatedDesktopAccess.ownsActivation) View.VISIBLE else View.GONE
        finishComputerAccess.isEnabled = enabled && DelegatedDesktopAccess.ownsActivation
        densityChoice.isEnabled = enabled
        dpiAppsButton.isEnabled = desktop
        resolutionChoice.isEnabled = enabled && desktop
        fpsChoice.isEnabled = enabled && desktop
        resolutionChoice.updateText(getString(R.string.dex_resolution, prefs.desktopResolutionLabel))
        densityChoice.updateText(if (prefs.desktopDensity == 0) getString(R.string.dex_interface_size_auto)
            else getString(R.string.dex_interface_size_dpi, prefs.desktopDensity))
        fpsChoice.updateText(getString(R.string.dex_video_bitrate_mbps, prefs.desktopBitrateMbps))
        videoTuningHelp = if (desktop)
            getString(R.string.dex_the_frame_rate_adapts_to)
            else getString(R.string.dex_in_dex_fallback_adb_mode)
        densityHelp = when {
            !enabled -> getString(R.string.dex_stop_the_connection_to_change_2)
            !desktop -> getString(R.string.dex_dex_over_adb_uses_1280)
            else -> getString(R.string.dex_changes_take_effect_from_the) +
                (if (prefs.currentHeadUnit != null) " Resolution and interface size are saved for the last connected head unit and restored when it connects again; another head unit keeps its own." else "")
        }
        applyingAccessChoice = true
        try { usbAudioChoice.control.isChecked = prefs.usbPlaybackAudio } finally { applyingAccessChoice = false }
        usbAudioChoice.setEnabled(enabled && prefs.useDelegated)
        autoMusicChoice.setEnabled(prefs.useDelegated)
        usbAudioHelp = when {
            !prefs.useDelegated -> getString(R.string.dex_sending_sound_to_carlife_is)
            !enabled -> getString(R.string.dex_stop_the_connection_to_change_5, if (prefs.usbPlaybackAudio) getString(R.string.dex_music_and_prompts_are_sent) else getString(R.string.dex_sound_stays_on_the_phone))
            !prefs.usbPlaybackAudio -> getString(R.string.dex_sound_stays_on_the_phone_2)
            !DesktopAudioAccess.hasPermission(this) -> getString(R.string.dex_sound_output_is_selected_activate)
            else -> getString(R.string.dex_the_phone_s_music_and)
        }
        usbAudioStatus.updateText(when {
            !prefs.useDelegated || !prefs.usbPlaybackAudio -> ""
            DesktopAudioState.error != null -> DesktopAudioState.error.orEmpty()
            !DesktopAudioAccess.hasPermission(this) -> getString(R.string.dex_activation_required_to_send_sound)
            else -> DesktopAudioState.status
        })
        usbAudioStatus.visibility = if (usbAudioStatus.text.isEmpty()) View.GONE else View.VISIBLE
        applyingAccessChoice = true
        try { panelControlChoice.control.isChecked = prefs.desktopPanelControl } finally { applyingAccessChoice = false }
        panelControlChoice.setEnabled(enabled && desktop)
        settingsNavigator.summary("phone-display", if (prefs.desktopPanelControl) getString(R.string.dex_managed_by_bridge) else getString(R.string.dex_managed_by_the_phone))
        phoneControlDetails.visibility = View.VISIBLE
        idleModeChoice.isEnabled = desktop && prefs.desktopPanelControl
        idleTimeoutChoice.isEnabled = desktop && prefs.desktopPanelControl
        panelControlHelp = when {
            !desktop -> getString(R.string.dex_screen_control_is_unavailable_in)
            !enabled -> getString(R.string.dex_stop_the_connection_to_change_3)
            !prefs.desktopPanelControl -> getString(R.string.dex_turn_on_screen_control_to)
            prefs.phoneScreenMode == PhoneIdleMode.CURTAIN -> getString(R.string.dex_keep_bridge_open_on_the)
            PhonePanelPolicy.prefersCurtain -> getString(R.string.dex_on_this_model_turning_the)
            DelegatedPanelAccess.unsupportedThisActivation -> PhoneActivationPolicy.PANEL_MESSAGE
            !DelegatedPanelAccess.isAvailable(this) -> getString(R.string.dex_for_the_timeout_and_double)
            else -> getString(R.string.dex_before_turning_the_panel_off)
        }
        panelControlStatus.updateText(when {
            DexState.phoneScreenError != null -> DexState.phoneScreenError.orEmpty()
            !prefs.desktopPanelControl -> ""
            !desktop -> getString(R.string.dex_not_available_for_the_selected)
            prefs.phoneScreenMode == PhoneIdleMode.CURTAIN -> ""
            prefs.useDelegated && DelegatedPanelAccess.unsupportedThisActivation -> PhoneActivationPolicy.PANEL_MESSAGE
            prefs.useDelegated && !DelegatedPanelAccess.isAvailable(this) -> getString(R.string.dex_activation_required_for_panel_control)
            else -> ""
        })
        panelControlStatus.visibility = if (panelControlStatus.text.isEmpty()) View.GONE else View.VISIBLE
        renderConnectionControl()
        renderPhoneActivationControls()
        renderPhoneScreenControl()
        renderSettingsOverview()
    }

    private fun renderPhoneActivationControls() {
        val method = prefs.activationMethod
        val desktopWifi = prefs.useDelegated && method == ActivationMethod.WIFI
        phoneActivationSection.visibility = if (desktopWifi) View.VISIBLE else View.GONE
        phoneActivationSection.keepScreenOn = desktopWifi && (PhonePairingService.active || phoneLaunchCommitted)
        if (wizardStep) {
            wizardComputerAction.updateText(if (DelegatedDesktopAccess.isReady(this)) getString(R.string.dex_reactivate) else getString(R.string.dex_activate))
            shizukuGrantButton.updateText(if (method == ActivationMethod.SHIZUKU && DesktopAccess.isReady(this)) getString(R.string.dex_reactivate) else getString(R.string.dex_activate))
        }
        computerActivationSection.visibility = if (method == ActivationMethod.COMPUTER) View.VISIBLE else View.GONE
        if (method == ActivationMethod.COMPUTER) {
            computerActivationInstructions.updateText(DesktopActivationGuide.instructions(prefs.usbPlaybackAudio, prefs.desktopPanelControl))
        }
        shizukuSetup.visibility = if (method == ActivationMethod.SHIZUKU) View.VISIBLE else View.GONE
        val nextReplyAttempt = PhonePairingService.replyAttempt()
        if (phoneReplyAttempt != nextReplyAttempt) { phonePairCode.text.clear(); phonePairCode.error = null }
        phoneReplyAttempt = nextReplyAttempt
        phonePairSection.visibility = if (phoneReplyAttempt != null) View.VISIBLE else View.GONE
        phonePairCode.isEnabled = phoneReplyAttempt != null
        val baseReady = DelegatedDesktopAccess.isReady(this)
        val attempt = PhonePairingService.snapshot
        phoneActivationButton.updateText(when {
            phoneReplyAttempt != null -> getString(R.string.dex_confirm_code)
            activationStopPending || PhonePairingService.active || phoneLaunchCommitted -> getString(R.string.dex_activating)
            DesktopUsbDebugging.confirmedMissing(this) -> getString(R.string.dex_open_debugging_settings)
            baseReady -> getString(R.string.dex_reactivate)
            else -> getString(R.string.dex_activate)
        })
        phoneActivationButton.isEnabled = phoneReplyAttempt != null || canRetryFailedProjection() ||
            (!activationStopPending && !PhonePairingService.active && !phoneLaunchCommitted &&
            !screenBusy && !workerBusy.get() && permissionAction == null && !BridgeService.alive && !DexState.running)
        cancelPhoneActivationButton.visibility = if (PhonePairingService.active && attempt.phase != PhonePairingService.Phase.DISPATCHED) View.VISIBLE else View.GONE
        phoneActivationHint.updateText(when {
            PhonePairingService.active -> attempt.message
            DesktopUsbDebugging.required(this) && DesktopUsbDebugging.state(this) != DesktopUsbDebuggingPolicy.State.ENABLED ->
                DesktopUsbDebugging.INSTRUCTION
            canRetryFailedProjection() -> getString(R.string.dex_reactivation_stops_the_failed_connection)
            BridgeService.alive || DexState.running -> getString(R.string.dex_to_reactivate_stop_the_connection)
            baseReady -> getString(R.string.dex_the_current_access_is_checked)
            prefs.hasPaired -> getString(R.string.dex_the_saved_pairing_is_checked)
            else -> getString(R.string.dex_the_code_is_entered_once)
        })
    }

    private fun lockIsolationHint(): String {
        if (prefs.desktopMode == DesktopModePolicy.SAMSUNG_DEX) return ""
        return "\n" + when (DexState.independentPhoneLock) {
            true -> getString(R.string.dex_locking_the_phone_does_not)
            false -> getString(R.string.dex_on_this_firmware_use_bridge)
            null -> getString(R.string.dex_independence_of_the_screen_from)
        }
    }

    private fun renderConnectionControl() {
        val wireless = !WirelessCarLife.preferUsb(this)
        val state = DesktopConnectionButtonPolicy.state(
            stopped = stopped, detached = !wireless && Actions.isUsbDetachedIdle(),
            serviceAlive = BridgeService.alive, desktopRunning = DexState.running,
            carLifeRunning = CarLifeState.running,
            videoFlowing = DesktopConnectionState.videoIsFlowing(SystemClock.elapsedRealtime()),
            failed = DexState.error != null || !wireless && Actions.lastUsbResult.state == Actions.UsbScanState.FAILED,
            working = screenBusy || deferredConnect || restartAt != 0L ||
                permissionAction != null || shizukuPermissionToken != null,
            connectionPending = armed || monitorBridge && BridgeService.alive,
        )
        connectionButtonState = state
        connectButton.updateText(state.label)
        val color = when (state) {
            DesktopConnectionButtonPolicy.State.IDLE -> Color.rgb(30, 120, 65)
            DesktopConnectionButtonPolicy.State.CONNECTING, DesktopConnectionButtonPolicy.State.CONNECTED -> Color.rgb(183, 40, 43)
        }
        if (connectButton.backgroundTintList?.defaultColor != color) {
            connectButton.backgroundTintList = ColorStateList.valueOf(color)
        }
        connectButton.setTextColor(Color.WHITE)
        connectButton.isEnabled = !phoneLaunchCommitted && !PhonePairingService.active
        connectButton.contentDescription = state.label
        connectButton.tooltipText = null
        connectButtonHint.updateText(getString(R.string.dex_the_connection_is_not_ready))
        connectButtonHint.visibility = if (state == DesktopConnectionButtonPolicy.State.CONNECTING && !phoneLaunchCommitted) View.VISIBLE else View.GONE

    }

    private fun desktopIdleSessionReady(): Boolean = BridgeService.alive && DexState.running &&
        CarLifeState.running && DexState.error == null && DesktopConnectionState.aliveForIdleTimer(SystemClock.elapsedRealtime())

    private fun desktopConnectionReady(): Boolean = BridgeService.alive && DexState.running &&
        CarLifeState.running && DexState.error == null && DesktopConnectionState.videoIsFlowing(SystemClock.elapsedRealtime())

    private fun renderPhoneScreenControl() {
        val available = prefs.useDesktopService && BridgeService.alive && DexState.running && !stopped &&
            (prefs.desktopPanelControl || DexState.phoneScreenOff)
        val visibility = if (available) View.VISIBLE else View.GONE
        val mode = prefs.phoneScreenMode
        val canBlankPanel = available && prefs.desktopPanelControl && (prefs.useShizuku || prefs.useDelegated && DelegatedPanelAccess.isAvailable(this))
        idleModeChoice.updateText(getString(R.string.dex_screen_off_method_2, mode.label))
        idleTimeoutChoice.updateText(getString(R.string.dex_turn_off_after_2, if (prefs.phoneTimerEnabled) prefs.phoneIdleTimeout.label else getString(R.string.dex_no_timeout)))
        idleModeHelp = when {
            mode == PhoneIdleMode.CURTAIN -> getString(R.string.dex_the_bridge_window_on_the)
            prefs.useDelegated && DelegatedPanelAccess.unsupportedThisActivation -> PhoneActivationPolicy.PANEL_MESSAGE
            prefs.useDelegated && !DelegatedPanelAccess.hasPermission(this) -> getString(R.string.dex_to_turn_the_panel_off)
            else -> getString(R.string.dex_the_phone_panel_is_powered)
        }
        phoneCurtainButton.visibility = if (available && prefs.desktopPanelControl && mode == PhoneIdleMode.CURTAIN && !DexState.phoneScreenOff) View.VISIBLE else View.GONE
        phoneCurtainButton.updateText(getString(R.string.dex_dim_the_phone_screen))
        phoneCurtainButton.isEnabled = desktopConnectionReady() && !DexState.phoneScreenBusy
        phoneScreenButton.visibility = if (DexState.phoneScreenOff || canBlankPanel && mode == PhoneIdleMode.PANEL) View.VISIBLE else View.GONE
        phoneScreenHint.visibility = visibility
        phoneScreenButton.updateText(when {
            DexState.phoneScreenBusy -> getString(R.string.dex_changing_the_screen_state)
            DexState.phoneScreenOff -> getString(R.string.dex_turn_on_the_phone_screen)
            else -> getString(R.string.dex_turn_off_the_phone_panel)
        })
        val enabled = (canBlankPanel || DexState.phoneScreenOff) && !DexState.phoneScreenBusy
        if (phoneScreenButton.isEnabled != enabled) phoneScreenButton.isEnabled = enabled
        phoneScreenHint.updateText(DexState.phoneScreenError ?: idleModeHelp)
    }

    private fun togglePhoneScreen() {
        if (!(prefs.useShizuku || prefs.useDelegated && DelegatedPanelAccess.isAvailable(this)) || !BridgeService.alive || !DexState.running || stopped || DexState.phoneScreenBusy) return
        val action = if (DexState.phoneScreenOff) BridgeService.ACTION_PHONE_SCREEN_ON else BridgeService.ACTION_PHONE_SCREEN_OFF
        try { startService(Intent(this, BridgeService::class.java).setAction(action)) }
        catch (_: Exception) {
            android.app.AlertDialog.Builder(this)
                .setMessage(getString(R.string.dex_could_not_change_the_phone))
                .setPositiveButton(getString(R.string.dex_got_it), null).show()
        }
    }

    private fun beginConnect(explicit: Boolean) {
        if (!visible || endingComputerAccess || phoneLaunchCommitted || PhonePairingService.active) return
        if (prefs.desktopMode == DesktopModePolicy.DRIVEDECK && !driveDeckInstalled) {
            showState(getString(R.string.dex_drivedeck_is_not_available), getString(R.string.dex_choose_android_desktop_in_profile))
            return
        }
        if (DesktopBackendTransitionPolicy.blocksProjection(DelegatedDesktopAccess.ownsActivation, prefs.accessMode)) {
            if (explicit) showBackendHandoff(prefs.accessMode)
            else showState(getString(R.string.dex_end_the_previous_activation), getString(R.string.dex_tap_end_access_and_close, accessLabel(prefs.accessMode)))
            return
        }
        if (WirelessPrefs(this).mode != CarLifeConnectionMode.WIFI) Actions.observeUsbConnection(this)
        // A deliberate retry must not be superseded by the next refresh noticing
        // the previous Stop (especially while a permission dialog is open).
        if (explicit || !stopped) observedStop = false
        when (Actions.connectDecision(explicit, BridgeService.alive, desktopConnectionReady())) {
            DexAutoConnectPolicy.Decision.STOPPED -> return
            DexAutoConnectPolicy.Decision.MONITOR -> {
                armed = true
                monitorBridge = true
                if (bridgeStartedAt == 0L) bridgeStartedAt = SystemClock.elapsedRealtime()
                if (desktopConnectionReady()) {
                    showState(getString(R.string.dex_connected, desktopName), getString(R.string.dex_the_picture_is_already_being))
                } else {
                    showState(getString(R.string.dex_starting, desktopName), getString(R.string.dex_already_connecting_wait_for_the), busy = true)
                }
                return
            }
            DexAutoConnectPolicy.Decision.RESTART -> {
                Actions.stopBridge(this, userInitiated = false)
                cancelContinuation()
                restartAt = SystemClock.elapsedRealtime()
                showState(getString(R.string.dex_restarting_the_connection), getString(R.string.dex_this_will_take_a_few), busy = true)
                return
            }
            DexAutoConnectPolicy.Decision.CONNECT -> Unit
        }
        if (prefs.useDelegated) { beginDelegated(explicit); return }
        if (prefs.useShizuku) { beginShizuku(explicit); return }
        if (!prefs.hasPaired) { showSetup(); return }
        if (!canBeginWork()) {
            deferredConnect = true
            return
        }
        withNetworkPermission {
            prepareAttempt(explicit)
            execute(flow.beginConnect(saved = savedEndpoint()))
        }
    }

    private fun continuePendingConnection() {
        if (stopped) return
        if (restartAt != 0L) {
            if (!BridgeService.alive) {
                restartAt = 0
                beginConnect(explicit = true)
            } else if (SystemClock.elapsedRealtime() - restartAt > 5_000) {
                restartAt = 0
                showState(getString(R.string.dex_could_not_stop_the_desktop), getString(R.string.dex_tap_stop_and_connect_again))
            }
        } else if (deferredConnect && !workerBusy.get()) {
            deferredConnect = false
            if (prefs.useDesktopService || prefs.hasPaired) beginConnect(explicit = false) else showSetup()
        }
    }

    private fun beginPair(manual: Boolean) {
        if (prefs.useDesktopService) return
        val value = code.text.toString()
        if (!value.matches(Regex("[0-9]{6}"))) {
            code.error = getString(R.string.dex_enter_the_6_digit_code)
            code.requestFocus()
            showState(getString(R.string.dex_enter_the_pairing_code), getString(R.string.dex_the_code_is_shown_in))
            return
        }
        val endpoint = if (manual) manualEndpoint(pairPort) ?: return else null
        if (!canBeginWork()) return
        withNetworkPermission(endpoint?.host) {
            prepareAttempt(explicit = true)
            execute(flow.beginPair(value, manual = endpoint))
        }
    }

    private fun prepareAttempt(explicit: Boolean) {
        cancelContinuation()
        if (explicit) {
            observedStop = false
            Actions.resumeUsbAutoStart()
        }
        retryUsbPermission = explicit
        lastError = ""
        monitorBridge = false
        bridgeStartedAt = 0
    }

    private fun canBeginWork(): Boolean {
        if (!workerBusy.get()) return true
        deferredConnect = true // Only a connection may resume; never repeat pairing automatically.
        showState(getString(R.string.dex_finishing_the_previous_check), getString(R.string.dex_wait_for_it_to_finish_2), busy = true)
        return false
    }

    private fun execute(command: DexSetupFlow.Command) {
        when (command) {
            DexSetupFlow.Command.None -> Unit
            is DexSetupFlow.Command.Discover -> {
                if (command.token != flow.token) return
                if (!hasNetworkPermission()) {
                    withNetworkPermission { execute(command) }
                    return
                }
                val pairing = command.kind == DexService.PAIRING
                showState(if (pairing) getString(R.string.dex_looking_for_the_pairing_window) else getString(R.string.dex_looking_for_the_phone),
                    if (pairing) getString(R.string.dex_keep_the_code_window_open_2) else getString(R.string.dex_checking_the_saved_connection_turn), busy = true)
                startDiscovery(command.token)
                cancelDeadline()
                discoveryDeadline = Runnable { execute(flow.expired(command.token, command.kind)) }.also { main.postDelayed(it, DISCOVERY_TIMEOUT_MS) }
            }
            is DexSetupFlow.Command.Pair -> {
                cancelDeadline()
                showState(getString(R.string.dex_pairing_the_phone), getString(R.string.dex_do_not_close_the_code), busy = true)
                launch(command.token, DexSetupFlow.Phase.PAIRING, {
                    runBlocking { DexAccess.pair(applicationContext, command.endpoint.port, command.code, command.endpoint.host) }
                }) {
                    code.text.clear()
                    phonePairCode.text.clear()
                    setup.visibility = View.GONE
                    execute(flow.paired(command.token))
                }
            }
            is DexSetupFlow.Command.Probe -> {
                cancelDeadline()
                showState(getString(R.string.dex_checking_the_phone), getString(R.string.dex_after_the_check_the_carlife), busy = true)
                launch(command.token, DexSetupFlow.Phase.PROBING, {
                    DexAccess.probe(applicationContext, command.endpoint.port, command.endpoint.host)
                    prefs.host = command.endpoint.host
                    prefs.connectPort = command.endpoint.port
                }) { execute(flow.verified(command.token)) }
            }
            is DexSetupFlow.Command.Ready -> {
                closeDiscovery()
                readyWithDesktop()
            }
            is DexSetupFlow.Command.ProbeFailed -> showSetupFailure(command.error, DexSetupFlow.Phase.PROBING)
            is DexSetupFlow.Command.NotFound -> {
                closeDiscovery()
                if (command.kind == DexService.PAIRING) {
                    setup.visibility = View.VISIBLE
                    showState(getString(R.string.dex_pairing_window_not_found), getString(R.string.dex_open_the_code_window_in))
                } else {
                    showState(getString(R.string.dex_phone_not_found_yet), getString(R.string.dex_turn_on_wi_fi_and_2))
                }
            }
        }
    }

    private fun launch(token: Long, phase: DexSetupFlow.Phase, work: () -> Unit, success: () -> Unit) {
        if (!workerBusy.compareAndSet(false, true)) {
            flow.cancel()
            closeDiscovery()
            showState(getString(R.string.dex_the_previous_check_is_still), getString(R.string.dex_tap_the_button_again_in))
            return
        }
        worker.execute {
            val result = runCatching(work)
            workerBusy.set(false)
            main.post {
                if (!visible || isDestroyed || stopped || !flow.isCurrent(token, phase)) return@post
                result.fold(onSuccess = { success() }, onFailure = { failure ->
                    if (phase == DexSetupFlow.Phase.PROBING && failure is DexAccessException) {
                        execute(flow.probeFailed(token, failure))
                        return@fold
                    }
                    flow.failed(token)
                    showSetupFailure(failure, phase)
                })
            }
        }
    }

    private fun showSetupFailure(failure: Throwable, phase: DexSetupFlow.Phase) {
        closeDiscovery()
        armed = false
        lastError = failure.message ?: failure.javaClass.simpleName
        if (phase == DexSetupFlow.Phase.PAIRING) {
            code.text.clear()
            setup.visibility = View.VISIBLE
        }
        showState(if (phase == DexSetupFlow.Phase.PAIRING) getString(R.string.dex_pairing_not_completed) else getString(R.string.dex_phone_not_ready_yet), friendlyFailure(failure, phase))
        AppLog.i("DEX setup failed: ${failure.javaClass.simpleName}")
    }

    private fun startDiscovery(token: Long) {
        if (discovery != null && discoveryToken == token) return
        closeDiscovery()
        discoveryToken = token
        discovery = DexDiscovery(this) { pairing, connection, error ->
            if (!visible || token != flow.token) return@DexDiscovery
            applyingFields = true
            try {
                (pairing ?: connection)?.let { if (!hostEdited) host.setText(it.host) }
                if (!pairPortEdited) pairPort.setText(pairing?.port?.toString().orEmpty())
                if (!connectPortEdited && connection != null) connectPort.setText(connection.port.toString())
            } finally { applyingFields = false }
            lastDiscovery = "Pairing: ${pairing?.let { "${it.host}:${it.port}" } ?: "not found"}\nConnection: ${connection?.let { "${it.host}:${it.port}" } ?: "not found"}"
            if (error != null) lastError = error
            execute(flow.discovered(token, pairing, connection))
        }.also { it.start() }
    }

    private fun closeDiscovery() {
        cancelDeadline()
        discovery?.close()
        discovery = null
        discoveryToken = -1
    }
    private fun cancelDeadline() {
        discoveryDeadline?.let(main::removeCallbacks)
        discoveryDeadline = null
    }

    private fun cancelContinuation() {
        flow.cancel()
        closeDiscovery()
        armed = false
        monitorBridge = false
        deferredConnect = false
        screenBusy = false
        restartAt = 0
        permissionAction = null
        shizukuPermissionToken = null
    }

    private fun stop() {
        if (phoneLaunchCommitted) return
        cancelContinuation()
        code.text.clear()
        phonePairCode.text.clear()
        Actions.stopBridge(this)
        showState(getString(R.string.dex_stopped), getString(R.string.dex_reconnect_usb_or_tap_connect))
    }

    private fun usbAttached() {
        if (phoneLaunchCommitted || PhonePairingService.active || WirelessPrefs(this).mode == CarLifeConnectionMode.WIFI) return
        Actions.observeUsbConnection(this)
        if (stopped) return
        when {
            !CarLifeState.running && BridgeService.alive && prefs.useDesktopService && DesktopAccess.isReady(this) -> {
                armed = true
                scanUsb(retryPermission = false)
            }
            armed -> scanUsb(retryPermission = false)
            screenBusy -> Unit // The active flow will scan USB after its single probe completes.
            prefs.useDesktopService || prefs.hasPaired -> beginConnect(explicit = false)
            else -> showSetup()
        }
    }

    private fun scanUsb(retryPermission: Boolean) {
        if (!visible || stopped || !armed || WirelessPrefs(this).mode == CarLifeConnectionMode.WIFI) return
        if (prefs.useDesktopService && !DesktopAccess.isReady(this)) {
            cancelContinuation()
            showAccessSetup()
            return
        }
        lastUsbScanAt = SystemClock.elapsedRealtime()
        showUsbResult(Actions.scan(this, "DeX: phone ready", retryPermission))
    }

    private fun showUsbResult(result: Actions.UsbScanResult) {
        when (result.state) {
            Actions.UsbScanState.DETACHED -> showUsbDetached()
            Actions.UsbScanState.WAITING_FOR_ACCESSORY -> {
                monitorBridge = false
                bridgeStartedAt = 0
                showState(getString(R.string.dex_ready_to_connect_automatically), if (prefs.useDesktopService)
                    getString(R.string.dex_open_carlife_on_the_head_2)
                else getString(R.string.dex_open_carlife_on_the_head))
            }
            Actions.UsbScanState.PERMISSION_REQUESTED -> showState(getString(R.string.dex_allow_usb_access), getString(R.string.dex_confirm_the_system_prompt_on))
            Actions.UsbScanState.STARTING, Actions.UsbScanState.ALREADY_RUNNING -> {
                monitorBridge = true
                if (bridgeStartedAt == 0L) bridgeStartedAt = SystemClock.elapsedRealtime()
                showState(getString(R.string.dex_starting, desktopName), getString(R.string.dex_waiting_for_the_carlife_connection), busy = true)
            }
            Actions.UsbScanState.FAILED -> {
                armed = false
                lastError = result.detail.orEmpty()
                showState(getString(R.string.dex_usb_did_not_connect), getString(R.string.dex_allow_usb_access_or_reconnect))
            }
        }
    }

    private fun showUsbDetached() {
        cancelContinuation()
        bridgeStartedAt = 0
        lastError = ""
        if (BridgeService.alive) {
            showState(getString(R.string.dex_usb_disconnected), getString(R.string.dex_a_short_pause_to_reconnect))
        } else {
            showState(getString(R.string.dex_session_stopped), getString(R.string.dex_you_can_connect_the_phone))
        }
    }

    private fun showSetup() {
        if (prefs.useDelegated) { showDelegatedSetup(); return }
        if (prefs.useShizuku) { showShizukuSetup(DexPrivilegeAccess.status(this)); return }
        setup.visibility = View.VISIBLE
        showState(getString(R.string.dex_first_connection_required), getString(R.string.dex_enter_the_code_from_the))
    }

    private fun showState(value: String, explanation: String, busy: Boolean = false) {
        title.updateText(value)
        val panelWarning = prefs.useDelegated && DelegatedPanelAccess.unsupportedThisActivation &&
            !explanation.contains(PhoneActivationPolicy.PANEL_MESSAGE)
        hint.updateText(if (panelWarning) explanation + "\n" + PhoneActivationPolicy.PANEL_MESSAGE else explanation)
        screenBusy = busy
        val visibility = if (busy) View.VISIBLE else View.GONE
        if (progress.visibility != visibility) progress.visibility = visibility
        inputViews.forEach { if (it.isEnabled == busy) it.isEnabled = !busy }
        renderAccessControls()
    }

    private fun friendlyFailure(error: Throwable, phase: DexSetupFlow.Phase): String {
        val pairing = phase == DexSetupFlow.Phase.PAIRING
        val problem = error as? DexAccessException
        return when (problem?.reason) {
            DexAccessReason.PERMISSION_DENIED -> getString(R.string.dex_allow_the_app_local_network)
            DexAccessReason.INVALID_HOST, DexAccessReason.NETWORK_UNREACHABLE -> getString(R.string.dex_connect_to_wi_fi_and)
            DexAccessReason.IDENTITY_FAILURE -> getString(R.string.dex_could_not_open_the_saved)
            DexAccessReason.AUTHORIZATION_REJECTED, DexAccessReason.TLS_VERSION_UNSUPPORTED, DexAccessReason.TLS_PROTOCOL,
            DexAccessReason.LOCAL_ADB_CONFIGURATION, DexAccessReason.LOCAL_ADB_RESTORE_REQUIRED,
            DexAccessReason.USB_DEBUGGING_DISABLED -> problem?.message.orEmpty()
            DexAccessReason.PAIR_REJECTED -> getString(R.string.dex_open_a_new_pairing_window)
            else -> if (pairing) getString(R.string.dex_open_a_new_code_window) else getString(R.string.dex_check_that_wireless_debugging_is)
        }
    }

    private fun hasNetworkPermission() = Build.VERSION.SDK_INT < 37 ||
        checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    private fun withNetworkPermission(address: String? = null, action: () -> Unit) {
        if (hasNetworkPermission() || address == "127.0.0.1" || address == "::1") { action(); return }
        permissionAction = action
        showState(getString(R.string.dex_allow_finding_this_phone), getString(R.string.dex_automatic_connection_needs_local_network))
        if (Build.VERSION.SDK_INT >= 37) requestPermissions(arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK), REQUEST_NETWORK)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_SETTINGS_NOTIFICATIONS) {
            refreshPermissionList()
            renderSettingsOverview()
            return
        }
        if (requestCode == REQUEST_PAIRING_NOTIFICATIONS) {
            val action = pairingPermissionAction
            pairingPermissionAction = null
            action?.invoke()
            return
        }
        if (requestCode != REQUEST_NETWORK) return
        val action = permissionAction
        permissionAction = null
        if (hasNetworkPermission() && visible) action?.invoke() else if (visible) {
            showState(getString(R.string.dex_local_network_permission_required), getString(R.string.dex_allow_it_in_the_app))
        }
    }

    private fun savedEndpoint(): DexEndpoint? {
        return if (prefs.connectPort in 1..65535 && DexAccess.acceptsHost(prefs.host)) DexEndpoint(prefs.host, prefs.connectPort) else null
    }
    private fun manualEndpoint(port: EditText): DexEndpoint? {
        val address = host.text.toString().trim()
        val number = port.text.toString().toIntOrNull()
        if (!DexAccess.acceptsHost(address)) {
            host.error = getString(R.string.dex_enter_this_phone_s_own)
            return null
        }
        if (number == null || number !in 1..65535) { port.error = getString(R.string.dex_enter_a_port_from_1); return null }
        return DexEndpoint(address, number)
    }

    private fun openDebugSettings() {
        try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
        catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
    private fun watch(field: EditText, edited: () -> Unit) {
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { if (!applyingFields) edited() }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }
    private fun TextView.updateText(value: String) { if (text.toString() != value) text = value }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

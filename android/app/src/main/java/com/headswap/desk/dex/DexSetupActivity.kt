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
        ?.let(DesktopProfilePicker::name) ?: DesktopModePolicy.label(prefs.desktopMode)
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
                        showState("Stopped", "Tap “Connect” to start the wireless connection.")
                    }
                    desktopConnectionReady() -> showState("$desktopName connected", "The picture is being sent to CarLife. ${DesktopAudioState.status}" + lockIsolationHint())
                    BridgeService.alive -> showState("Connecting over Wi-Fi…", CarLifeState.status, busy = true)
                    workerBusy.get() || permissionAction != null || shizukuPermissionToken != null ||
                        flow.phase in setOf(DexSetupFlow.Phase.FIND_PAIRING, DexSetupFlow.Phase.PAIRING,
                            DexSetupFlow.Phase.FIND_CONNECT, DexSetupFlow.Phase.PROBING, DexSetupFlow.Phase.ACTIVATING) -> Unit
                    !DesktopAccess.isReadyForProjection(this@DexSetupActivity) -> showAccessSetup()
                    else -> { armed = false; monitorBridge = false; showState("Ready for Wi-Fi CarLife", CarLifeState.status) }
                }
                renderAccessControls()
                main.postDelayed(this, 500)
                return
            }
            Actions.observeUsbConnection(this@DexSetupActivity)
            if (stopped) {
                observedStop = true
                cancelContinuation()
                showState("Stopped", "Reconnect USB or tap “Connect”.")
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
                        showState("The desktop did not start", "$lastError\n\nTap “Connect” to try again. If the error persists, send the log.")
                    }
                    desktopConnectionReady() -> showState("$desktopName connected",
                        "The desktop picture is being sent to CarLife. " + (if (prefs.usbPlaybackAudio)
                            DesktopAudioState.status else "Sound stays on the phone’s regular output.") + lockIsolationHint())
                    DexState.running && CarLifeState.running -> showState("Waiting for CarLife…",
                        "The head unit is not accepting the picture yet. Open CarLife or stop the connection.", busy = true)
                    Actions.lastUsbResult.state == Actions.UsbScanState.FAILED && !BridgeService.alive -> {
                        armed = false
                        lastError = Actions.lastUsbResult.detail.orEmpty()
                        showState("USB did not connect", "Reconnect the cable and tap “Connect”.")
                    }
                    Actions.lastUsbResult.state == Actions.UsbScanState.WAITING_FOR_ACCESSORY -> {
                        showUsbResult(Actions.lastUsbResult)
                    }
                    bridgeStartedAt != 0L && now - bridgeStartedAt > 40_000 -> {
                        armed = false
                        showState("The desktop picture did not appear", "Tap “Connect” to try again, or send the log.")
                    }
                    BridgeService.alive -> showState("Starting $desktopName…", "Waiting for the CarLife connection and the phone picture.", busy = true)
                }
            }
            // This only checks USB, never ADB. The USB gate deduplicates permission dialogs/starts.
            if (armed && !screenBusy && !CarLifeState.running && !monitorBridge && now - lastUsbScanAt >= 1_500) {
                scanUsb(retryPermission = false)
            }
            detail.updateText(buildString {
                if (lastDiscovery.isNotBlank()) append(lastDiscovery).append('\n')
                if (lastError.isNotBlank()) append(lastError).append('\n')
                append("Desktop: ").append(DexState.status)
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
            stopped -> showState("Stopped", "Reconnect USB or tap “Connect”.")
            WirelessPrefs(this).mode == CarLifeConnectionMode.USB && Actions.isUsbDetachedIdle() -> showUsbDetached()
            BridgeService.alive && CarLifeState.running -> { armed = true; monitorBridge = true; bridgeStartedAt = SystemClock.elapsedRealtime() }
            prefs.useDesktopService -> beginConnect(explicit = false)
            workerBusy.get() -> {
                deferredConnect = true
                showState("Finishing the previous check…", "The connection will continue automatically.", busy = true)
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
        ui.button(header, "Settings") { openSettings(true) }.layoutParams = LinearLayout.LayoutParams(-2, -2)
        installedVersions = ui.text(home, "", 12f)
        renderInstalledVersions()
        initialSetupSection = ui.section(home)
        ui.text(initialSetupSection, "Initial setup", 18f, true)
        initialSetupIntro = ui.group(initialSetupSection)
        ui.text(initialSetupIntro, "Three short steps: DriveDeck, permissions and activation. Complete setup before connecting to the head unit for the first time.", 14f)
        ui.button(initialSetupIntro, "Set up the app") {
            startActivity(Intent(this, DesktopOnboardingActivity::class.java))
        }
        settingsNavigator = DesktopSettingsNavigator(ui, settingsPage, settings) {
            if (wizardStep) returnToWizardPermissions() else if (intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)) finish() else openSettings(false)
        }
        val activation = settingsNavigator.subpage("activation", "Activation", "")
        if (wizardStep) ui.text(activation, "Initial setup · 3 of 3", 14f)
        activationStatus = ui.text(activation, "", 20f, true).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        activationStatusHint = ui.text(activation, "", 14f)
        activationProgress = ProgressBar(this).apply {
            visibility = View.GONE
            activation.addView(this, LinearLayout.LayoutParams(dp(28), dp(28)))
        }
        val connection = ui.section(home, "Connection")
        title = ui.text(connection, "Ready to set up", 22f, true)
        hint = ui.text(connection, "", 15f)
        accessHint = ui.text(connection, "", 13f)
        progress = ProgressBar(this).apply {
            visibility = View.GONE
            connection.addView(this, LinearLayout.LayoutParams(dp(28), dp(28)))
        }
        connectButton = ui.button(connection, "Connect") {
            // Honor the action the user saw, even if USB disconnected since the last refresh.
            if (connectionButtonState.stopsSession) stop() else beginConnect(explicit = true)
        }
        connectButtonHint = ui.text(connection, "Tap again to cancel the connection.", 13f).apply { visibility = View.GONE }
        phoneScreenButton = ui.button(connection, "Turn off the phone panel") { togglePhoneScreen() }
        phoneCurtainButton = ui.button(connection, "Turn off the phone screen") {
            phoneIdle.showNow(manualCurtain = true)
        }
        phoneScreenHint = ui.text(connection, "", 13f)
        setupAccessButton = ui.button(connection, "Activate") { openActivationSetup() }

        val profile = ui.section(home, "Profile")
        desktopChoice = ui.button(profile, "Profile: $desktopProfileName ▾") {
            if (!accessChoiceLocked()) DesktopProfilePicker.show(this, prefs.desktopMode, { !accessChoiceLocked() }, ::selectDesktopProfile)
        }.apply { setTextColor(Color.WHITE) }
        desktopChoiceHint = ui.text(profile, "", 13f)
        installProfileButton = ui.button(profile, "Install DriveDeck · HeadSwap") {
            startActivity(Intent(this, ComponentUpdatesActivity::class.java))
        }
        val transport = ui.section(home, "Connection type")
        connectionModeChoice = ui.button(transport, "") {
            if (!accessChoiceLocked()) {
                val wireless = WirelessPrefs(this)
                val choices = CarLifeConnectionMode.entries.toTypedArray()
                AlertDialog.Builder(this).setTitle("Connection type")
                    .setSingleChoiceItems(arrayOf("USB", "Wi-Fi", "Automatic"), choices.indexOf(wireless.mode)) { dialog, index ->
                        dialog.dismiss()
                        if (!accessChoiceLocked()) wireless.mode = choices[index]
                        renderAccessControls()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
        wirelessSetupButton = ui.button(transport, "Set up a wireless head unit") {
            startActivity(Intent(this, WirelessSetupActivity::class.java))
        }
        ui.text(transport, "Automatic: USB when the cable is connected, otherwise the configured wireless head unit.", 13f)
        accessChoice = ui.button(activation, "") { chooseAccessMode() }
        accessChangeHint = ui.text(activation, "", 13f)
        phoneActivationSection = ui.group(activation)
        ui.text(phoneActivationSection,
            "Connect the phone to Wi-Fi and turn on “Wireless debugging” in Developer options. The first time, open “Pair device with pairing code”. Enter the 6 digits here or in the Bridge notification, and keep the code window open.", 14f)
        phoneActivationHint = ui.text(phoneActivationSection, "", 14f)
        phonePairSection = ui.group(phoneActivationSection).apply { visibility = View.GONE }
        ui.text(phonePairSection, "Android shows the code in “Wireless debugging” → “Pair device with pairing code”. Keep that window open and reply in the Bridge notification. To enter the code here, use split screen. Being connected to Wi-Fi alone is not enough.", 13f)
        phonePairCode = field(phonePairSection, "6-digit code", "", 1005, secret = true, legacyBusyControl = false)
        phoneActivationButton = ui.button(phoneActivationSection, "Activate") {
            if (PhonePairingService.replyAttempt() != null) beginPhonePair() else beginPhoneActivation()
        }
        cancelPhoneActivationButton = ui.button(phoneActivationSection, "Cancel activation") {
            PhonePairingService.snapshot.attempt?.let { PhonePairingService.cancel(this, it) }
            renderAccessControls()
        }
        computerActivationSection = ui.group(activation)
        computerActivationInstructions = ui.text(computerActivationSection, "", 14f).apply { setTextIsSelectable(true) }
        ui.text(computerActivationSection,
            "The commands grant the app access. On Android 17, automatic recovery after USB reconnection also requires Wi-Fi activation: the computer’s key does not replace pairing Bridge itself.", 13f)
        if (wizardStep) {
            ui.text(computerActivationSection, "The button below copies the commands for your computer. Run them in a terminal, then finish setup here.", 13f)
            wizardComputerAction = ui.button(computerActivationSection, "Activate") {
                val guide = DesktopActivationGuide.instructions(prefs.usbPlaybackAudio, prefs.desktopPanelControl)
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Bridge activation", guide))
                android.widget.Toast.makeText(this, "Instructions with commands copied", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        ui.button(computerActivationSection, "Download Android Platform Tools") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DesktopActivationGuide.PLATFORM_TOOLS_URL))) }
                .onFailure { android.widget.Toast.makeText(this, "Open developer.android.com/tools/releases/platform-tools", android.widget.Toast.LENGTH_LONG).show() }
        }
        shizukuSetup = ui.group(activation).apply { visibility = View.GONE }

        shizukuHelp = ui.text(shizukuSetup, "Start Shizuku and allow access for Bridge once. While Shizuku is running, connect CarLife the way you selected. After the phone restarts, start the service again.")
        shizukuManagerButton = ui.button(shizukuSetup, "Open Shizuku") { openShizuku() }
        shizukuGrantButton = ui.button(shizukuSetup, "Allow Shizuku access") { beginShizuku(explicit = true) }

        setup = ui.group(activation)
        ui.text(setup, "DeX pairing over ADB", 16f, true)
        ui.text(setup, "Turn on Wi-Fi and wireless debugging. Open Settings and Bridge in split screen, then choose “Pair device with pairing code” in debugging.")
        ui.text(setup, "Keep the code window open until pairing finishes. Only the code is needed here: the app finds the phone by itself.", 14f, true)
        ui.button(setup, "Open debugging settings") { withNetworkPermission { openDebugSettings() } }
        code = field(setup, "6-digit code", "", 1003, secret = true)
        ui.button(setup, "Pair and connect") { beginPair(manual = false) }.also(inputViews::add)

        adbOptions = ui.button(activation, "Enter the address and ports manually") {
            manualAdbOpen = !manualAdbOpen
            renderAccessControls()
        }
        adbAdvanced = ui.group(activation)
        ui.text(adbAdvanced, "These fields are usually not needed. Here you can manually enter this phone’s details from the debugging settings.", 13f)
        host = field(adbAdvanced, "This phone’s IP", prefs.host, 1004, address = true)
        pairPort = field(adbAdvanced, "Port from the code window", "", 1002).apply { isSaveEnabled = false }
        connectPort = field(adbAdvanced, "Port from the main debugging screen", prefs.connectPort.takeIf { it > 0 }?.toString().orEmpty(), 1001)
        ui.button(adbAdvanced, "Check manually") {
            val endpoint = manualEndpoint(connectPort) ?: return@button
            withNetworkPermission(endpoint.host) {
                if (!canBeginWork()) return@withNetworkPermission
                prepareAttempt(explicit = true)
                execute(flow.beginConnect(manual = endpoint))
            }
        }.also(inputViews::add)
        ui.button(adbAdvanced, "Pair with the specified port") {
            setup.visibility = View.VISIBLE
            beginPair(manual = true)
        }.also(inputViews::add)
        ui.button(adbAdvanced, "Set up pairing again") {
            cancelContinuation()
            showSetup()
        }.also(inputViews::add)
        ui.button(adbAdvanced, "Open debugging settings") { withNetworkPermission { openDebugSettings() } }

        setupDoneButton = ui.button(activation, "Back to home") {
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
        if (wizardStep) ui.button(activation, "Close setup") {
            prefs.initialSetupInProgress = false
            finish()
        }
        finishComputerAccess = ui.button(activation, "End access and close Bridge") {
            finishActivationForBackendChange()
        }
        activationRepairSection = ui.section(activation, "Activation setup is not finished").apply { visibility = View.GONE }
        activationRepairHint = ui.text(activationRepairSection, "")
        activationRepairButton = ui.button(activationRepairSection, "Fix activation setup") { confirmRestoreDebugMode() }
        detail = ui.text(adbAdvanced, "", 12f).apply { setTextIsSelectable(true) }
        watch(host) { hostEdited = true }
        watch(pairPort) { pairPortEdited = true }
        watch(connectPort) { connectPortEdited = true }
        setup.visibility = if (prefs.useDesktopService || prefs.hasPaired) View.GONE else View.VISIBLE

        buildDisplaySettings()
        buildOutputSettings()
        buildPermissionSettings()
        val components = settingsNavigator.block("Bridge components")
        ui.button(components, "Install and update components") {
            startActivity(Intent(this, com.headswap.desk.update.ComponentUpdatesActivity::class.java))
        }
        val maintenance = settingsNavigator.block("Maintenance")
        ui.button(maintenance, "Run initial setup again") {
            prefs.initialSetupInProgress = false
            setupResumeScheduled = false
            startActivity(Intent(this, DesktopOnboardingActivity::class.java))
        }
        ui.button(maintenance, "Send log") { LogShare.shareLog(this) }
        renderAccessControls()
    }

    private fun buildDisplaySettings() {
        imageSettings = settingsNavigator.block("Picture settings")
        resolutionChoice = ui.button(imageSettings, "") {
            if (!accessChoiceLocked()) {
                val values = DesktopResolution.entries
                android.app.AlertDialog.Builder(this).setTitle("Head unit screen resolution")
                    .setSingleChoiceItems(values.map { it.title }.toTypedArray(), values.indexOf(prefs.desktopResolution)) { dialog, index ->
                        dialog.dismiss()
                        if (!accessChoiceLocked()) {
                            if (values[index] == DesktopResolution.CUSTOM) showCustomResolution()
                            else prefs.desktopResolution = values[index]
                        }
                        renderAccessControls()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
        densityChoice = ui.button(imageSettings, "") {
            if (!accessChoiceLocked()) {
                val densityValues = (densityPresets + prefs.desktopDensity).distinct()
                android.app.AlertDialog.Builder(this).setTitle("Interface size on the head unit")
                    .setSingleChoiceItems((densityValues.map { if (it == 0) "Auto: matches the selected resolution" else "$it DPI" } + "Custom size…").toTypedArray(),
                        densityValues.indexOf(prefs.desktopDensity)) { dialog, index ->
                        dialog.dismiss()
                        if (!accessChoiceLocked()) {
                            if (index == densityValues.size) showCustomDensity()
                            else prefs.desktopDensity = densityValues[index]
                        }
                        renderAccessControls()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
        fpsChoice = ui.button(imageSettings, "") {
            if (!accessChoiceLocked()) {
                val values = (listOf(1, 2, 4, 6, 8, 12, 16, 20) + prefs.desktopBitrateMbps).distinct().sorted()
                AlertDialog.Builder(this).setTitle("Video bitrate")
                    .setSingleChoiceItems((values.map { "$it Mbps" } + "Custom bitrate…").toTypedArray(),
                        values.indexOf(prefs.desktopBitrateMbps)) { dialog, index ->
                        dialog.dismiss()
                        if (!accessChoiceLocked()) {
                            if (index == values.size) showCustomBitrate()
                            else prefs.desktopBitrateMbps = values[index]
                        }
                        renderAccessControls()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
        ui.help(resolutionChoice, "Head unit screen resolution") { densityHelp }
        ui.help(densityChoice, "Interface size on the head unit") {
            "The selected DPI sets the interface size on the head unit. The phone screen keeps its own scaling.\n\n$densityHelp"
        }
        ui.help(fpsChoice, "Video bitrate") { videoTuningHelp }
        dpiAppsButton = ui.button(imageSettings, "Fix app DPI") {
            startActivity(Intent(this, DpiCorrectionActivity::class.java))
        }
        ui.help(dpiAppsButton, "Fix app DPI") {
            "Choose apps that need their own scaling correction. It applies in Android Desktop and DriveDeck from the next connection. The phone screen keeps its own scaling."
        }
    }

    /** Local installed package versions only; never called from the periodic status renderer. */
    private fun renderInstalledVersions() {
        driveDeckInstalled = runCatching { ComponentPackages.trustedInstalled(this, DesktopComponent.DRIVEDECK) != null }.getOrDefault(false)
        val components = DesktopComponent.entries.mapNotNull { spec ->
            val info = try { ComponentPackages.installed(this, spec) }
                catch (_: SecurityException) { null }
            info?.let {
                val version = it.versionName?.takeIf(String::isNotBlank)?.let { name -> "$name (${it.longVersionCode})" }
                    ?: "build ${it.longVersionCode}"
                "${spec.title.substringBefore(" · ")} $version"
            }
        }
        installedVersions.updateText((listOf("Version ${BuildConfig.VERSION_NAME}") + components).joinToString("  ·  "))
    }

    private fun buildOutputSettings() {
        audioSettings = settingsNavigator.block("Sound")
        usbAudioChoice = ui.toggle(audioSettings, "Send sound over USB (CarLife)", prefs.usbPlaybackAudio) { checked ->
            if (!applyingAccessChoice && !accessChoiceLocked() && prefs.useDelegated) {
                prefs.usbPlaybackAudio = checked
                renderAccessControls()
            }
        }
        ui.help(usbAudioChoice.row, "Send sound over USB (CarLife)") { usbAudioHelp }
        usbAudioStatus = ui.text(audioSettings, "", 13f)
        ui.button(audioSettings, "Audio sync") { showReceiverAudioTiming() }
        autoMusicChoice = ui.toggle(audioSettings, "Resume music automatically on connection", prefs.autoMusicPlayback) {
            prefs.autoMusicPlayback = it
        }
        ui.help(autoMusicChoice.row, "Resume music automatically on connection") {
            "In “Bridge access” mode, music resumes once picture and sound are ready. Open the player and start a track first: this resumes existing playback. Auto-resume is not available in Shizuku mode yet."
        }
        phoneSettings = settingsNavigator.subpage("phone-display", "Phone screen control", "")
        ui.text(phoneSettings, "When this is off, the phone manages its own screen. When it is on, Bridge turns the screen off while connected to CarLife.")
        panelControlChoice = ui.toggle(phoneSettings, "Phone display control", prefs.desktopPanelControl) { checked ->
            if (!applyingAccessChoice && !accessChoiceLocked()) {
                prefs.desktopPanelControl = checked
                phoneIdle.refresh()
                renderAccessControls()
            }
        }
        ui.help(panelControlChoice.row, "Phone display control") { panelControlHelp }
        phoneControlDetails = ui.group(phoneSettings)
        panelControlStatus = ui.text(phoneControlDetails, "", 13f)
        idleModeChoice = ui.button(phoneControlDetails, "Screen-off method") {
            val modes = listOf(PhoneIdleMode.PANEL, PhoneIdleMode.CURTAIN)
            android.app.AlertDialog.Builder(this).setTitle("Phone screen-off method")
                .setSingleChoiceItems(modes.map { it.label }.toTypedArray(), modes.indexOf(prefs.phoneScreenMode)) { dialog, index ->
                    prefs.phoneScreenMode = modes[index]
                    dialog.dismiss()
                    phoneIdle.refresh()
                    renderAccessControls()
                }.setNegativeButton("Cancel", null).show()
        }
        ui.help(idleModeChoice, "Phone screen-off method") { idleModeHelp }
        idleTimeoutChoice = ui.button(phoneControlDetails, "Turn off after ▾") {
            val choices = PhoneIdleTimeout.entries
            android.app.AlertDialog.Builder(this).setTitle("Turn off the screen while connected to CarLife")
                .setSingleChoiceItems((choices.map { it.label } + "No timeout").toTypedArray(),
                    if (prefs.phoneTimerEnabled) prefs.phoneIdleTimeout.ordinal else choices.size) { dialog, index ->
                    prefs.phoneTimerEnabled = index < choices.size
                    if (index < choices.size) prefs.phoneIdleTimeout = choices[index]
                    dialog.dismiss()
                    phoneIdle.refresh()
                    renderPhoneScreenControl()
                }.setNegativeButton("Cancel", null).show()
        }
        ui.help(idleTimeoutChoice, "Phone screen timeout") {
            "Choose the idle time while connected to CarLife. “Same as phone” uses the system timeout; “No timeout” turns off automatic screen-off.\n\n$idleModeHelp"
        }
        val notices = settingsNavigator.block("Notifications on the head unit screen")
        val shade = ui.toggle(notices, "Show the notification shade", false) {}
        shade.setEnabled(false)
        ui.help(shade.row, "Show the notification shade") {
            "The notification shade is temporarily disabled while its interface is being reworked. The pairing notification on the phone and instrument cluster hints work independently."
        }
        noticesHint = ui.text(notices, "Temporarily disabled", 13f)
        val hud = settingsNavigator.block("Instrument cluster and HUD")
        ui.help(hud.getChildAt(0), "Instrument cluster and HUD") {
            "The track title and available album art come from the Android media session. Whether they appear depends on the instrument cluster."
        }
        navigationChoice = ui.toggle(hud, "Navigation hints on the instrument cluster and HUD", clusterPrefs.metaNavi) {
            clusterPrefs.metaNavi = it
            renderSettingsOverview()
        }
        ui.help(navigationChoice.row, "Navigation hints on the instrument cluster and HUD") {
            "Allow Bridge notification access and start route guidance. On Android 16 and later, Bridge can also read the turn and distance from the Navigator or Maps card in the open head unit window. Hints appear if the head unit subscribes to navigation."
        }
        streetNamesChoice = ui.toggle(hud, "Show street hints", clusterPrefs.metaNaviStreetNames) {
            clusterPrefs.metaNaviStreetNames = it
        }
        ui.help(streetNamesChoice.row, "Show street hints") {
            "Sends the street name of the next manoeuvre to a compatible instrument cluster or HUD. Display and screen selection depend on the car. Experimental."
        }
        val appNotifications = ui.button(hud, "App notification settings") {
            openNotificationSettings(Intent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS),
                Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS,
                "Open the app notification settings on the phone and allow notifications for your navigation app.")
        }
        ui.help(appNotifications, "App notification settings") {
            "Opens Android system settings. Allow route guidance notifications for your navigation app so Bridge can pass on hints."
        }

    }

    private fun showReceiverAudioTiming() {
        val selected = ReceiverAudioCalibration.selected(this)
        val dialog = AlertDialog.Builder(this).setTitle("Audio sync")
        if (selected == null) {
            dialog.setMessage("Sync works automatically. After the first CarLife connection you can set an offset for your head unit here.")
                .setPositiveButton("Got it", null).show()
            return
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(4))
            setSingleLine(); setText(selected.ms.toString()); selectAll()
            contentDescription = "Extra audio delay, milliseconds"
        }
        val alert = dialog.setMessage("${selected.name}\n\nBridge synchronizes the streams automatically. If sound from the CarLife speakers is still ahead of the picture, enter by how much: 0 to 2000 ms. 0 means automatic only. This offset does not apply to Bluetooth.")
            .setView(input).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create()
        alert.setOnShowListener {
            alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val ms = input.text.toString().toIntOrNull()
                if (ms == null || ms !in 0..ReceiverAudioCalibration.MAX_MS) input.error = "Enter 0 to 2000 ms"
                else { ReceiverAudioCalibration.set(this, selected, ms); alert.dismiss() }
            }
        }
        alert.show()
    }

    private fun buildPermissionSettings() {
        val permissions = settingsNavigator.subpage("permissions", "App permissions", "")
        ui.help(ui.text(permissions, "Permission status", 16f, true), "Permission status") {
            "A green check means access is granted, a red cross means it is not. Tap a row to set up the permission. The status updates when you return."
        }
        activationAccessRow = ui.permission(permissions, "Desktop access") { openActivationSetup() }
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
        noticesHint.updateText("Temporarily disabled")
        val missing = mutableListOf<String>()
        val usbRequired = DesktopUsbDebugging.required(this)
        val usbState = DesktopUsbDebugging.state(this)
        if (usbRequired && usbState == DesktopUsbDebuggingPolicy.State.DISABLED) missing += "USB debugging"
        if (!DesktopAccess.isReady(this)) missing += "app activation"
        if (clusterPrefs.metaNavi && !listener) missing += "notification access"
        if (notificationBlock != null) missing += when (notificationBlock) {
            PairingNotificationBlock.CODE_CHANNEL -> "code entry notification"
            PairingNotificationBlock.PROGRESS_CHANNEL -> "activation notifications"
            PairingNotificationBlock.APP -> "Bridge notifications"
        }
        settingsNavigator.summary("permissions", when {
            missing.isNotEmpty() -> "Needs setup: ${missing.joinToString(", ")}"
            !battery -> "Permissions granted · you can remove the battery restriction"
            else -> "All set"
        })
        val access = DesktopAccess.isReady(this)
        activationAccessRow.update(access, if (access) "Permissions granted" else "App activation required")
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
        android.app.AlertDialog.Builder(this).setTitle("Notification settings").setMessage(instructions)
            .setPositiveButton("Close", null).show()
    }

    private fun openSettings(open: Boolean) {
        if (open && settingsPage.visibility != View.VISIBLE) settingsNavigator.open(null)
        homePage.visibility = if (open) View.GONE else View.VISIBLE
        settingsPage.visibility = if (open) View.VISIBLE else View.GONE
        setTitle(if (open) "Settings" else getString(R.string.app_name))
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
        DesktopAccessMode.COMPUTER -> "Bridge access"
        DesktopAccessMode.SHIZUKU -> "Shizuku"
        DesktopAccessMode.LEGACY_ADB -> "Built-in ADB (fallback)"
    }

    private fun chooseAccessMode() {
        if (accessChoiceLocked()) return
        val methods = ActivationMethod.entries
        AlertDialog.Builder(this).setTitle("Activation method")
            .setSingleChoiceItems(methods.map { it.label }.toTypedArray(), methods.indexOf(prefs.activationMethod)) { dialog, index ->
                dialog.dismiss()
                val method = methods[index]
                if (accessChoiceLocked() || method == prefs.activationMethod) return@setSingleChoiceItems
                val backend = method.backend(prefs.desktopMode)
                if (backend == null) {
                    AlertDialog.Builder(this).setTitle("Samsung DeX")
                        .setMessage("For this profile, use Shizuku or Wi-Fi pairing. Activation from a computer is available for Android Desktop and components.")
                        .setPositiveButton("Got it", null).show()
                    return@setSingleChoiceItems
                }
                if (requireBackendHandoff(backend)) return@setSingleChoiceItems
                cancelContinuation()
                prefs.activationMethod = method
                manualAdbOpen = false
                renderAccessControls()
                showAccessSetup()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun selectDesktopProfile(mode: Int, entry: DesktopComponentEntry?, mediaAllowed: Boolean) {
        if (accessChoiceLocked()) return
        if (requireBackendHandoff(prefs.accessModeFor(mode))) return
        if (entry == null) DesktopComponents.clear(this)
        else if (!DesktopComponents.select(this, entry, mediaAllowed)) {
            AlertDialog.Builder(this).setTitle("The component has changed")
                .setMessage("Reopen the profile list and check the package and signature of the installed app.")
                .setPositiveButton("Got it", null).show()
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
        AlertDialog.Builder(this).setTitle("Switching to ${accessLabel(next)}")
            .setMessage("End the current activation first. Bridge will close and release the desktop service. Then open the app and choose again.")
            .setPositiveButton("End access and close") { _, _ -> finishActivationForBackendChange() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun finishActivationForBackendChange() {
        if (accessChoiceLocked() || !DelegatedDesktopAccess.ownsActivation) return
        if (DelegatedDesktopAccess.requestStop()) {
            endingComputerAccess = true
            cancelContinuation()
            val recovery = if (IndependentRecoveryAccess.hasManagedState(this))
                " The extra debugging Bridge opened will be closed if its owner is confirmed. If the restore is not confirmed, a notice about unfinished setup will remain at next launch." else ""
            showState("Ending Bridge access…", "The app will close once the desktop is released.$recovery", busy = true)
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
        val width = numberField("Width, pixels", prefs.customDesktopWidth, 5)
        val height = numberField("Height, pixels", prefs.customDesktopHeight, 5)
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(TextView(this@DexSetupActivity).apply {
                text = "Width 640–1920, height 480–1080. Landscape, even values. Both the phone and the head unit must support the size."
            })
            addView(width)
            addView(height)
        }
        val dialog = android.app.AlertDialog.Builder(this).setTitle("Custom resolution")
            .setView(fields).setPositiveButton("Save", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (accessChoiceLocked()) { dialog.dismiss(); renderAccessControls(); return@setOnClickListener }
                val w = width.text.toString().toIntOrNull()
                val h = height.text.toString().toIntOrNull()
                if (w == null || w !in 640..1920 || w % 2 != 0) {
                    width.error = "Enter an even width from 640 to 1920"; return@setOnClickListener
                }
                if (h == null || h !in 480..1080 || h % 2 != 0 || h > w) {
                    height.error = "Even height 480–1080, not greater than the width"; return@setOnClickListener
                }
                runCatching { prefs.setCustomDesktopSize(w, h) }
                    .onSuccess { dialog.dismiss(); renderAccessControls() }
                    .onFailure { height.error = it.message ?: "Size not supported" }
            }
        }
        dialog.show()
    }

    private fun showCustomBitrate() {
        val value = numberField("Mbps", prefs.desktopBitrateMbps, 2)
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(TextView(this@DexSetupActivity).apply {
                text = "A whole number from 1 to 20 Mbps. The frame rate adjusts automatically. The actual bitrate may be lower depending on the head unit and the connection."
            })
            addView(value)
        }
        val dialog = AlertDialog.Builder(this).setTitle("Custom video bitrate")
            .setView(fields).setPositiveButton("Save", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (accessChoiceLocked()) { dialog.dismiss(); renderAccessControls(); return@setOnClickListener }
                val mbps = value.text.toString().trim().toIntOrNull()
                if (mbps == null || mbps !in 1..20) {
                    value.error = "Enter a whole number from 1 to 20"; return@setOnClickListener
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
                text = "96 to 640 DPI. A higher number means a larger interface. This applies only to the head unit desktop."
            })
            addView(value)
        }
        val dialog = android.app.AlertDialog.Builder(this).setTitle("Custom interface size")
            .setView(fields).setPositiveButton("Save", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (accessChoiceLocked()) { dialog.dismiss(); renderAccessControls(); return@setOnClickListener }
                val dpi = value.text.toString().toIntOrNull()
                if (dpi == null || dpi !in 96..640) {
                    value.error = "Enter a number from 96 to 640"; return@setOnClickListener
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
                showState("Allow Shizuku access", "Confirm the request for Bridge. The connection will then continue automatically.", busy = true)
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
            showState("Access active", "Tap “Finish setup”, then connect the head unit.")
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
                showState("Connecting over Wi-Fi…", "Open wireless CarLife on the head unit.", busy = true)
            } else {
                armed = false
                showState("Set up Wi-Fi CarLife", WirelessCarLife.unavailableReason(this) ?: CarLifeState.status)
            }
        } else scanUsb(retryUsbPermission)
    }

    private fun beginDelegated(explicit: Boolean) {
        if (!canBeginWork()) return
        prepareAttempt(explicit)
        if (prefs.desktopMode == DesktopModePolicy.SAMSUNG_DEX) {
            showState("Choose Android Desktop or DriveDeck", "Bridge access without Shizuku does not support Samsung DeX yet. Change the desktop profile.")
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
            showState("Bridge access active", "Connect CarLife the way you selected. The desktop will start automatically.")
        } else {
            showState("Activation required", "Activate Bridge, then connect CarLife the way you selected.")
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
            AlertDialog.Builder(this).setTitle("Turn on USB debugging")
                .setMessage(DesktopUsbDebugging.MISSING)
                .setNegativeButton("Later", null)
                .setPositiveButton("Open settings") { _, _ -> openDebugSettings() }.show()
            return
        }
        if (DesktopActivationCoordinator.currentStep(this) == DesktopReadinessPolicy.Step.RECONFIGURATION_REQUIRED) {
            showState("Access needs updating", "The selected features need additional permissions. End the current access with the button below, open Bridge and activate again.")
            return
        }
        if (independentRecoveryApplicable() && !prefs.independentRecoveryWithoutWifi) {
            AlertDialog.Builder(this).setTitle("Automatic recovery")
                .setMessage("To recover after USB disconnects, Bridge will enable network ADB debugging for previously authorized keys. It is reachable over network interfaces, without TLS. This mode lasts until regular ADB mode is restored or the phone restarts.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Allow and activate") { _, _ ->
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
            showState("Activation on the phone", "Checking access. If a new code is needed, you can enter it here or in the Bridge notification.", busy = true)
            if (openSettings) openDebugSettings()
        }
    }

    private fun showPairingNotificationBlocked(block: PairingNotificationBlock, openSettings: Boolean = !prefs.hasPaired) {
        val reason = when (block) {
            PairingNotificationBlock.APP -> "Bridge notifications are turned off."
            PairingNotificationBlock.CODE_CHANNEL -> "The “Pairing code entry” channel is turned off."
            PairingNotificationBlock.PROGRESS_CHANNEL -> "The “Bridge activation” channel is turned off."
        }
        AlertDialog.Builder(this).setTitle("Pairing code entry")
            .setMessage("$reason Turn on notifications or continue by entering the code in the app. It is the same activation.")
            .setPositiveButton("Notification settings") { _, _ ->
                runCatching { startActivity(PhonePairingService.notificationSettings(this, block)) }
                    .onFailure { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
            }
            .setNegativeButton("Enter in the app") { _, _ ->
                startNotificationActivation(openSettings, allowWithoutNotification = true)
            }.show()
    }

    private fun beginPhonePair() {
        val value = PairingReplyPolicy.code(phonePairCode.text)
        if (value == null) {
            phonePairCode.error = "Enter the 6-digit code"
            phonePairCode.requestFocus()
            return
        }
        val attempt = phoneReplyAttempt
        if (attempt != null && PhonePairingService.submitCode(this, attempt, value)) phonePairCode.text.clear()
        else phonePairCode.error = "This entry is already complete. Wait for the activation result."
    }

    private fun canStartPhoneActivation(): Boolean {
        if (!visible || activationStopPending || !prefs.useDelegated || prefs.activationMethod != ActivationMethod.WIFI || phoneLaunchCommitted || PhonePairingService.active) return false
        if (BridgeService.alive || DexState.running) {
            showState("Stop the connection first", "Stop the session with the button on the home screen, then activate again.")
            return false
        }
        if (workerBusy.get()) {
            showState("The previous operation is still finishing", "Wait for it to finish and tap “Activate” again.")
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
        showState("Preparing reactivation…", "Ending the failed connection. Granted permissions are kept.", busy = true)
        main.post(object : Runnable {
            override fun run() {
                if (!activationStopPending || !visible || isDestroyed) return
                if (!BridgeService.alive && !DexState.running) {
                    activationStopPending = false
                    screenBusy = false
                    beginPhoneActivation()
                } else if (SystemClock.elapsedRealtime() >= deadline) {
                    activationStopPending = false
                    showState("The connection is still closing", "Wait for it to stop and tap “Reactivate”.")
                } else main.postDelayed(this, 100)
            }
        })
    }

    private fun confirmRestoreDebugMode() {
        if (accessChoiceLocked() || !DesktopActivationUiPolicy.showRepair(IndependentRecoveryAccess.snapshot(this).kind)) return
        AlertDialog.Builder(this).setTitle("Restore regular ADB mode?")
            .setMessage("The extra network ADB mode Bridge uses will be turned off. Debugging connections, including those of a computer and other apps, may drop. Android’s “Wireless debugging” setting is kept. The desktop may need reactivation over Wi-Fi.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Restore regular mode") { _, _ -> restoreDebugMode() }.show()
    }

    private fun restoreDebugMode() {
        if (accessChoiceLocked() || !workerBusy.compareAndSet(false, true)) return
        val app = applicationContext
        restoringDebugMode = true
        showState("Restoring regular ADB mode…", "Wait while Bridge checks that the extra port is closed.", busy = true)
        worker.execute {
            val result = runCatching { IndependentRecoveryAccess.restoreExplicitly(app) }
            workerBusy.set(false)
            main.post {
                if (isFinishing || isDestroyed) return@post
                restoringDebugMode = false
                screenBusy = false
                result.fold(
                    onSuccess = { showState("Regular ADB mode restored", "The extra port is closed and recovery without Wi-Fi is off. Android’s “Wireless debugging” setting is kept. If needed, activate the desktop over Wi-Fi again.") },
                    onFailure = { showState("Mode restore not confirmed", it.message ?: "Could not confirm that regular mode was restored. Try again or restart the phone.") }
                )
                renderAccessControls()
            }
        }
    }

    private fun observePhoneActivation(force: Boolean = false): Boolean {
        if (!prefs.useDelegated) return false
        if (!PhonePairingService.active && PhonePairingService.resumeCommittedActivation(this)) {
            phoneLaunchCommitted = false
            showState("Checking the desktop…", "Permissions granted. Checking the independent display and automatic recovery.", busy = true)
            return true
        }
        val attempt = PhonePairingService.snapshot
        if (PhonePairingService.active) {
            phoneLaunchCommitted = attempt.phase == PhonePairingService.Phase.DISPATCHED
            showState("Activation on the phone", attempt.message, busy = true)
            return true
        }
        val status = PhoneActivationStatus.read(this)
        // The new process may already hold grants while its original launcher is still checking them.
        // Keep that exact transaction busy; do not offer a second activation in this interval.
        if (status.phase == PhoneActivationStatus.Phase.PENDING &&
            status.activationBinding != PhoneCommittedActivationPolicy.Binding.OTHER) {
            phoneLaunchCommitted = true
            showState("Enabling Bridge access…", "Checking that the independent display starts. Activation will continue automatically.", busy = true)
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
                showState("Bridge access active", "Connect CarLife the way you selected. Reactivation checks access without pairing again.")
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
                showState(if (attempt.phase == PhonePairingService.Phase.FAILED) "Activation not completed" else "Activation cancelled", attempt.message)
                return true
            }
            return false
        }
        if (baseReady) {
            phoneLaunchCommitted = false
            if (force || phoneStatusSeen != "live-access") {
                phoneStatusSeen = "live-access"
                showState("Desktop preparation not completed", "App permissions are kept. Tap “Reactivate” to check the connection and prepare the independent display.")
                return true
            }
            return false
        }
        val key = "${status.phase}:${status.startedElapsedMs}:${status.message}"
        when (status.phase) {
            PhoneActivationStatus.Phase.PENDING -> {
                phoneLaunchCommitted = true
                showState("Enabling Bridge access…", "Wait for the restart and the activation result.", busy = true)
                return true
            }
            PhoneActivationStatus.Phase.FAILED -> if (force || phoneStatusSeen != key || phoneLaunchCommitted) {
                phoneStatusSeen = key
                phoneLaunchCommitted = false
                cancelContinuation()
                showState("Activation not completed", status.message)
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
        shizukuManagerButton.updateText(if (status == DexPrivilegeAccess.Status.NOT_INSTALLED) "Install Shizuku" else "Open Shizuku")
        val instruction = when (status) {
            DexPrivilegeAccess.Status.NOT_INSTALLED -> "Install Shizuku from its official page, start it and come back here."
            DexPrivilegeAccess.Status.NOT_RUNNING -> "The Shizuku service is not running. Open it and start it; when you return, Bridge will continue connecting automatically."
            DexPrivilegeAccess.Status.PERMISSION_REQUIRED -> if (denied) "Access not allowed. Tap “Connect” to request it again." else "Tap “Connect” and allow access for Bridge in the Shizuku prompt."
            DexPrivilegeAccess.Status.DENIED_PERMANENTLY -> "Open Shizuku → “Authorized applications” and allow Bridge. Then come back here."
            DexPrivilegeAccess.Status.READY -> "Connect CarLife the way you selected and the desktop starts automatically. Over USB, a running Shizuku service does not need Wi-Fi."
        }
        shizukuHelp.updateText(if (status == DexPrivilegeAccess.Status.NOT_INSTALLED)
            "Setup is done in the official Shizuku app."
        else "After the phone restarts, start Shizuku again.")
        val heading = when (status) {
            DexPrivilegeAccess.Status.NOT_INSTALLED -> "Shizuku required"
            DexPrivilegeAccess.Status.NOT_RUNNING -> "Start Shizuku"
            DexPrivilegeAccess.Status.PERMISSION_REQUIRED, DexPrivilegeAccess.Status.DENIED_PERMANENTLY -> "Allow Shizuku access"
            DexPrivilegeAccess.Status.READY -> "Shizuku ready"
        }
        showState(heading, instruction)
    }

    private fun openShizuku() {
        val intent = packageManager.getLaunchIntentForPackage(DexPrivilegeAccess.MANAGER_PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse(DexPrivilegeAccess.DOWNLOAD_URL))
        try { startActivity(intent) }
        catch (_: Exception) { showState("Could not open Shizuku", "Open the Shizuku app on the phone and start the service.") }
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
        DesktopActivationUiPolicy.State.ACTIVATING -> "In progress…"
        DesktopActivationUiPolicy.State.INCOMPLETE -> "Preparation not completed"
        DesktopActivationUiPolicy.State.NEEDS_ACCESS -> "Activation required"
        DesktopActivationUiPolicy.State.NEEDS_UPDATED_ACCESS -> "Access needs updating"
        DesktopActivationUiPolicy.State.DESKTOP_UNAVAILABLE -> "Desktop unavailable"
        DesktopActivationUiPolicy.State.CONNECTED -> "Desktop connected"
        DesktopActivationUiPolicy.State.READY, DesktopActivationUiPolicy.State.ACCESS_ACTIVE -> "Access active"
        DesktopActivationUiPolicy.State.FAILED -> "Activation not completed"
        DesktopActivationUiPolicy.State.USB_DEBUGGING_REQUIRED -> "Turn on USB debugging"
    }

    private fun recoveryExplanation(status: DesktopActivationUiPolicy.Status): String = when (status.recovery) {
        DesktopActivationUiPolicy.Recovery.NEEDS_SETUP -> "Recovery after disconnection needs setup. Reactivation will check the selected recovery method."
        DesktopActivationUiPolicy.Recovery.UNVERIFIED -> "Readiness for the next reconnection is not confirmed yet."
        DesktopActivationUiPolicy.Recovery.NOT_REQUIRED, DesktopActivationUiPolicy.Recovery.READY -> ""
    }

    private fun activationExplanation(status: DesktopActivationUiPolicy.Status): String = when (status.state) {
        DesktopActivationUiPolicy.State.ACTIVATING -> hint.text.toString()
        DesktopActivationUiPolicy.State.INCOMPLETE -> "Permissions are kept, but the check of the current activation did not finish. Tap “Reactivate”."
        DesktopActivationUiPolicy.State.NEEDS_ACCESS -> "Activate Bridge with the selected method, then connect CarLife."
        DesktopActivationUiPolicy.State.NEEDS_UPDATED_ACCESS -> "The selected features need additional permissions. End the current access with the button below, open Bridge and activate again."
        DesktopActivationUiPolicy.State.DESKTOP_UNAVAILABLE -> "App permissions are kept, but the independent display is unavailable. Connect again; if recovery does not finish, reactivate."
        DesktopActivationUiPolicy.State.CONNECTED -> listOf("The picture is being sent to CarLife. ${DesktopAudioState.status}", recoveryExplanation(status)).filter(String::isNotBlank).joinToString("\n")
        DesktopActivationUiPolicy.State.ACCESS_ACTIVE -> listOf("App permissions and the desktop are available.", recoveryExplanation(status)).filter(String::isNotBlank).joinToString("\n")
        DesktopActivationUiPolicy.State.READY -> "Connect CarLife the way you selected. Reactivation will be needed after the phone restarts or the app updates."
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
        setupDoneButton.updateText(if (wizardStep) "Finish setup" else if (intent.getBooleanExtra(EXTRA_RETURN_TO_SETUP, false)) "Back to setup" else "Back to home")
        val activationReady = DesktopAccess.activationSetupComplete(this)
        val activationUi = activationUiStatus(activationReady)
        setupAccessButton.visibility = if (activationReady || activationUi.state == DesktopActivationUiPolicy.State.CONNECTED) View.GONE else View.VISIBLE
        setupAccessButton.updateText(if (computerReady) "Reactivate" else "Activate")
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
            CarLifeConnectionMode.WIFI -> "Wi-Fi"
            CarLifeConnectionMode.AUTO -> "Automatic"
        }
        connectionModeChoice.updateText("$transportLabel ▾")
        connectionModeChoice.isEnabled = enabled
        wirelessSetupButton.visibility = if (wirelessSelected) View.VISIBLE else View.GONE
        wirelessSetupButton.isEnabled = enabled
        accessHint.updateText(when {
            computerReady && !DelegatedDesktopInstrumentation.keyboardRoutingReady -> "Bridge is waiting for the keyboard for the head unit screen."
            desktop -> "$transportLabel CarLife · ${prefs.desktopResolutionLabel}"
            else -> "$transportLabel CarLife · DeX over ADB · 1280 × 720"
        })
        if (desktop) setup.visibility = View.GONE
        adbOptions.visibility = if (desktop) View.GONE else View.VISIBLE
        adbAdvanced.visibility = if (!desktop && manualAdbOpen) View.VISIBLE else View.GONE
        adbOptions.updateText(if (manualAdbOpen) "Hide manual entry" else "Enter the address and ports manually")
        desktopChoice.updateText("Profile: $desktopProfileName ▾")
        desktopChoice.isEnabled = enabled
        installProfileButton.visibility = if (prefs.desktopMode == DesktopModePolicy.DRIVEDECK && !driveDeckInstalled) View.VISIBLE else View.GONE
        desktopChoiceHint.updateText(if (prefs.desktopMode == DesktopModePolicy.DRIVEDECK && !driveDeckInstalled)
            "For this profile, install DriveDeck · HeadSwap from Components. The regular DriveDeck will not work."
            else if (!enabled) "Stop the connection to change the profile."
            else when (prefs.desktopMode) {
                DesktopModePolicy.DRIVEDECK -> "Map and player side by side on the head unit screen."
                DesktopModePolicy.SAMSUNG_DEX -> "The Samsung desktop on the head unit screen."
                else -> "An app sidebar and the Android desktop on the head unit."
            })
        accessChoice.updateText("Method: ${prefs.activationMethod.label} ▾")
        accessChoice.isEnabled = enabled
        accessChangeHint.visibility = if (enabled) View.GONE else View.VISIBLE
        accessChangeHint.updateText("Stop the connection to change the activation method.")
        activationRepairSection.visibility = if (!activationInProgress &&
            DesktopActivationUiPolicy.showRepair(IndependentRecoveryAccess.snapshot(this).kind)) View.VISIBLE else View.GONE
        activationRepairButton.isEnabled = enabled
        activationRepairHint.updateText("Closing of the extra network debugging was not confirmed. " +
            if (enabled) "The fix asks for separate confirmation, because it may drop debugging connections of a computer and other apps."
            else "Stop the connection first. Then you can fix the setup with separate confirmation.")
        finishComputerAccess.visibility = if (!wizardStep && DelegatedDesktopAccess.ownsActivation) View.VISIBLE else View.GONE
        finishComputerAccess.isEnabled = enabled && DelegatedDesktopAccess.ownsActivation
        densityChoice.isEnabled = enabled
        dpiAppsButton.isEnabled = desktop
        resolutionChoice.isEnabled = enabled && desktop
        fpsChoice.isEnabled = enabled && desktop
        resolutionChoice.updateText("Resolution: ${prefs.desktopResolutionLabel} ▾")
        densityChoice.updateText("Interface size: ${if (prefs.desktopDensity == 0) "auto" else "${prefs.desktopDensity} DPI"} ▾")
        fpsChoice.updateText("Video bitrate: ${prefs.desktopBitrateMbps} Mbps ▾")
        videoTuningHelp = if (desktop)
            "The frame rate adapts to the picture and to what the phone and head unit can handle. The selected bitrate sets the upper limit of the video stream."
            else "In DeX fallback ADB mode, automatic FPS and the selected bitrate are unavailable. Use Shizuku for these settings in DeX."
        densityHelp = when {
            !enabled -> "Stop the connection to change picture settings."
            !desktop -> "DeX over ADB uses 1280 × 720. The selected DPI applies from the next connection."
            else -> "Changes take effect from the next connection. “Auto” picks the DPI from the resolution." +
                (if (prefs.currentHeadUnit != null) " Resolution and interface size are saved for the last connected head unit and restored when it connects again; another head unit keeps its own." else "")
        }
        applyingAccessChoice = true
        try { usbAudioChoice.control.isChecked = prefs.usbPlaybackAudio } finally { applyingAccessChoice = false }
        usbAudioChoice.setEnabled(enabled && prefs.useDelegated)
        autoMusicChoice.setEnabled(prefs.useDelegated)
        usbAudioHelp = when {
            !prefs.useDelegated -> "Sending sound to CarLife is available in “Bridge access” mode. Here you can keep sound on the car’s Bluetooth."
            !enabled -> "Stop the connection to change sound output. ${if (prefs.usbPlaybackAudio) "Music and prompts are sent through CarLife." else "Sound stays on the phone’s regular output."}"
            !prefs.usbPlaybackAudio -> "Sound stays on the phone’s regular output, such as the car’s Bluetooth."
            !DesktopAudioAccess.hasPermission(this) -> "Sound output is selected. Activate access to send the phone’s music and prompts to CarLife."
            else -> "The phone’s music and prompts are sent through CarLife. Changing this setting applies after reactivation."
        }
        usbAudioStatus.updateText(when {
            !prefs.useDelegated || !prefs.usbPlaybackAudio -> ""
            DesktopAudioState.error != null -> DesktopAudioState.error.orEmpty()
            !DesktopAudioAccess.hasPermission(this) -> "Activation required to send sound"
            else -> DesktopAudioState.status
        })
        usbAudioStatus.visibility = if (usbAudioStatus.text.isEmpty()) View.GONE else View.VISIBLE
        applyingAccessChoice = true
        try { panelControlChoice.control.isChecked = prefs.desktopPanelControl } finally { applyingAccessChoice = false }
        panelControlChoice.setEnabled(enabled && desktop)
        settingsNavigator.summary("phone-display", if (prefs.desktopPanelControl) "Managed by Bridge" else "Managed by the phone")
        phoneControlDetails.visibility = View.VISIBLE
        idleModeChoice.isEnabled = desktop && prefs.desktopPanelControl
        idleTimeoutChoice.isEnabled = desktop && prefs.desktopPanelControl
        panelControlHelp = when {
            !desktop -> "Screen control is unavailable in DeX fallback ADB mode. Use Shizuku or the Android Desktop profile."
            !enabled -> "Stop the connection to change screen control access. The method and timeout of the enabled feature can be set below."
            !prefs.desktopPanelControl -> "Turn on screen control to change the screen-off method and timeout. Saved values are shown below."
            prefs.phoneScreenMode == PhoneIdleMode.CURTAIN -> "Keep Bridge open on the phone. Double-tap to undim."
            PhonePanelPolicy.prefersCurtain -> "On this model, turning the panel off may also blank the head unit picture. To keep the picture, choose “Dim the screen”."
            DelegatedPanelAccess.unsupportedThisActivation -> PhoneActivationPolicy.PANEL_MESSAGE
            !DelegatedPanelAccess.isAvailable(this) -> "For the timeout and double-tap, activate again on the phone or with --screen on a computer. Bridge will request panel control and access to screen activity time."
            else -> "Before turning the panel off, Bridge opens its own screen for double-tap. The previous phone app may pause until the screen wakes."
        }
        panelControlStatus.updateText(when {
            DexState.phoneScreenError != null -> DexState.phoneScreenError.orEmpty()
            !prefs.desktopPanelControl -> ""
            !desktop -> "Not available for the selected activation method"
            prefs.phoneScreenMode == PhoneIdleMode.CURTAIN -> ""
            prefs.useDelegated && DelegatedPanelAccess.unsupportedThisActivation -> PhoneActivationPolicy.PANEL_MESSAGE
            prefs.useDelegated && !DelegatedPanelAccess.isAvailable(this) -> "Activation required for panel control"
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
            wizardComputerAction.updateText(if (DelegatedDesktopAccess.isReady(this)) "Reactivate" else "Activate")
            shizukuGrantButton.updateText(if (method == ActivationMethod.SHIZUKU && DesktopAccess.isReady(this)) "Reactivate" else "Activate")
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
            phoneReplyAttempt != null -> "Confirm code"
            activationStopPending || PhonePairingService.active || phoneLaunchCommitted -> "Activating…"
            DesktopUsbDebugging.confirmedMissing(this) -> "Open debugging settings"
            baseReady -> "Reactivate"
            else -> "Activate"
        })
        phoneActivationButton.isEnabled = phoneReplyAttempt != null || canRetryFailedProjection() ||
            (!activationStopPending && !PhonePairingService.active && !phoneLaunchCommitted &&
            !screenBusy && !workerBusy.get() && permissionAction == null && !BridgeService.alive && !DexState.running)
        cancelPhoneActivationButton.visibility = if (PhonePairingService.active && attempt.phase != PhonePairingService.Phase.DISPATCHED) View.VISIBLE else View.GONE
        phoneActivationHint.updateText(when {
            PhonePairingService.active -> attempt.message
            DesktopUsbDebugging.required(this) && DesktopUsbDebugging.state(this) != DesktopUsbDebuggingPolicy.State.ENABLED ->
                DesktopUsbDebugging.INSTRUCTION
            canRetryFailedProjection() -> "Reactivation stops the failed connection and checks the desktop again."
            BridgeService.alive || DexState.running -> "To reactivate, stop the connection on the home screen first."
            baseReady -> "The current access is checked first. If it is ready, no new codes or Wi-Fi connection are needed."
            prefs.hasPaired -> "The saved pairing is checked automatically. A new code is needed only if Android removed the authorization."
            else -> "The code is entered once. On reactivation, Bridge uses the saved pairing."
        })
    }

    private fun lockIsolationHint(): String {
        if (prefs.desktopMode == DesktopModePolicy.SAMSUNG_DEX) return ""
        return "\n" + when (DexState.independentPhoneLock) {
            true -> "Locking the phone does not turn off the head unit screen."
            false -> "On this firmware, use Bridge screen-off."
            null -> "Independence of the screen from the lock is not confirmed yet."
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
        connectButtonHint.updateText("The connection is not ready yet. You can stop waiting.")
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
        idleModeChoice.updateText("Screen-off method: ${mode.label} ▾")
        idleTimeoutChoice.updateText("Turn off after: ${if (prefs.phoneTimerEnabled) prefs.phoneIdleTimeout.label else "No timeout"} ▾")
        idleModeHelp = when {
            mode == PhoneIdleMode.CURTAIN -> "The Bridge window on the phone is dimmed. Keep it open. Double-tap the screen to bring the picture back."
            prefs.useDelegated && DelegatedPanelAccess.unsupportedThisActivation -> PhoneActivationPolicy.PANEL_MESSAGE
            prefs.useDelegated && !DelegatedPanelAccess.hasPermission(this) -> "To turn the panel off in hardware, activate again with screen control."
            else -> "The phone panel is powered off during projection. Double-tap brings the picture back."
        }
        phoneCurtainButton.visibility = if (available && prefs.desktopPanelControl && mode == PhoneIdleMode.CURTAIN && !DexState.phoneScreenOff) View.VISIBLE else View.GONE
        phoneCurtainButton.updateText("Dim the phone screen")
        phoneCurtainButton.isEnabled = desktopConnectionReady() && !DexState.phoneScreenBusy
        phoneScreenButton.visibility = if (DexState.phoneScreenOff || canBlankPanel && mode == PhoneIdleMode.PANEL) View.VISIBLE else View.GONE
        phoneScreenHint.visibility = visibility
        phoneScreenButton.updateText(when {
            DexState.phoneScreenBusy -> "Changing the screen state…"
            DexState.phoneScreenOff -> "Turn on the phone screen"
            else -> "Turn off the phone panel"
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
                .setMessage("Could not change the phone screen state. Try again once the desktop is connected.")
                .setPositiveButton("Got it", null).show()
        }
    }

    private fun beginConnect(explicit: Boolean) {
        if (!visible || endingComputerAccess || phoneLaunchCommitted || PhonePairingService.active) return
        if (prefs.desktopMode == DesktopModePolicy.DRIVEDECK && !driveDeckInstalled) {
            showState("Install DriveDeck · HeadSwap", "Open Components and install the adapted DriveDeck, then return to the connection.")
            return
        }
        if (DesktopBackendTransitionPolicy.blocksProjection(DelegatedDesktopAccess.ownsActivation, prefs.accessMode)) {
            if (explicit) showBackendHandoff(prefs.accessMode)
            else showState("End the previous activation", "Tap “End access and close Bridge”, then open the app to connect via ${accessLabel(prefs.accessMode)}.")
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
                    showState("$desktopName connected", "The picture is already being sent through CarLife.")
                } else {
                    showState("Starting $desktopName…", "Already connecting. Wait for the picture.", busy = true)
                }
                return
            }
            DexAutoConnectPolicy.Decision.RESTART -> {
                Actions.stopBridge(this, userInitiated = false)
                cancelContinuation()
                restartAt = SystemClock.elapsedRealtime()
                showState("Restarting the connection…", "This will take a few seconds.", busy = true)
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
                showState("Could not stop the desktop", "Tap “Stop” and connect again.")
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
            code.error = "Enter the 6-digit code"
            code.requestFocus()
            showState("Enter the pairing code", "The code is shown in the open wireless debugging window.")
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
        showState("Finishing the previous check…", "Wait for it to finish. Pairing does not restart by itself.", busy = true)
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
                showState(if (pairing) "Looking for the pairing window…" else "Looking for the phone…",
                    if (pairing) "Keep the code window open in split screen." else "Checking the saved connection. Turn on Wi-Fi and wireless debugging.", busy = true)
                startDiscovery(command.token)
                cancelDeadline()
                discoveryDeadline = Runnable { execute(flow.expired(command.token, command.kind)) }.also { main.postDelayed(it, DISCOVERY_TIMEOUT_MS) }
            }
            is DexSetupFlow.Command.Pair -> {
                cancelDeadline()
                showState("Pairing the phone…", "Do not close the code window in Settings.", busy = true)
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
                showState("Checking the phone…", "After the check, the CarLife connection will continue automatically.", busy = true)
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
                    showState("Pairing window not found", "Open the code window in split screen, enter a fresh code and tap “Pair and connect”.")
                } else {
                    showState("Phone not found yet", "Turn on Wi-Fi and wireless debugging, then tap “Connect”. Pairing again is usually not needed.")
                }
            }
        }
    }

    private fun launch(token: Long, phase: DexSetupFlow.Phase, work: () -> Unit, success: () -> Unit) {
        if (!workerBusy.compareAndSet(false, true)) {
            flow.cancel()
            closeDiscovery()
            showState("The previous check is still finishing", "Tap the button again in a few seconds.")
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
        showState(if (phase == DexSetupFlow.Phase.PAIRING) "Pairing not completed" else "Phone not ready yet", friendlyFailure(failure, phase))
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
        showState("Stopped", "Reconnect USB or tap “Connect”.")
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
                showState("Ready to connect automatically", if (prefs.useDesktopService)
                    "Open CarLife on the head unit and connect the USB cable. The desktop starts automatically; no Wi-Fi or pairing is needed to connect."
                else "Open CarLife on the head unit and connect a USB data cable.")
            }
            Actions.UsbScanState.PERMISSION_REQUESTED -> showState("Allow USB access", "Confirm the system prompt on the phone. The desktop will then start automatically.")
            Actions.UsbScanState.STARTING, Actions.UsbScanState.ALREADY_RUNNING -> {
                monitorBridge = true
                if (bridgeStartedAt == 0L) bridgeStartedAt = SystemClock.elapsedRealtime()
                showState("Starting $desktopName…", "Waiting for the CarLife connection and the phone picture.", busy = true)
            }
            Actions.UsbScanState.FAILED -> {
                armed = false
                lastError = result.detail.orEmpty()
                showState("USB did not connect", "Allow USB access or reconnect the cable, then tap “Connect”.")
            }
        }
    }

    private fun showUsbDetached() {
        cancelContinuation()
        bridgeStartedAt = 0
        lastError = ""
        if (BridgeService.alive) {
            showState("USB disconnected", "A short pause to reconnect. If the cable does not come back, the session ends automatically.")
        } else {
            showState("Session stopped", "You can connect the phone to a computer. Next time you connect to CarLife, the desktop starts automatically if access is active.")
        }
    }

    private fun showSetup() {
        if (prefs.useDelegated) { showDelegatedSetup(); return }
        if (prefs.useShizuku) { showShizukuSetup(DexPrivilegeAccess.status(this)); return }
        setup.visibility = View.VISIBLE
        showState("First connection required", "Enter the code from the debugging settings once. After that the app connects automatically.")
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
            DexAccessReason.PERMISSION_DENIED -> "Allow the app local network access, then connect again."
            DexAccessReason.INVALID_HOST, DexAccessReason.NETWORK_UNREACHABLE -> "Connect to Wi-Fi and turn on wireless debugging, then try again."
            DexAccessReason.IDENTITY_FAILURE -> "Could not open the saved key. Send the log from Settings."
            DexAccessReason.AUTHORIZATION_REJECTED, DexAccessReason.TLS_VERSION_UNSUPPORTED, DexAccessReason.TLS_PROTOCOL,
            DexAccessReason.LOCAL_ADB_CONFIGURATION, DexAccessReason.LOCAL_ADB_RESTORE_REQUIRED,
            DexAccessReason.USB_DEBUGGING_DISABLED -> problem?.message.orEmpty()
            DexAccessReason.PAIR_REJECTED -> "Open a new pairing window and enter a fresh code. Keep that window open until it finishes."
            else -> if (pairing) "Open a new code window in split screen and try again. If the error persists, send the log." else "Check that wireless debugging is on and tap “Connect”. If the phone removed the pairing, set it up again under “Activation”."
        }
    }

    private fun hasNetworkPermission() = Build.VERSION.SDK_INT < 37 ||
        checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    private fun withNetworkPermission(address: String? = null, action: () -> Unit) {
        if (hasNetworkPermission() || address == "127.0.0.1" || address == "::1") { action(); return }
        permissionAction = action
        showState("Allow finding this phone", "Automatic connection needs local network access.")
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
            showState("Local network permission required", "Allow it in the app settings, then try again.")
        }
    }

    private fun savedEndpoint(): DexEndpoint? {
        return if (prefs.connectPort in 1..65535 && DexAccess.acceptsHost(prefs.host)) DexEndpoint(prefs.host, prefs.connectPort) else null
    }
    private fun manualEndpoint(port: EditText): DexEndpoint? {
        val address = host.text.toString().trim()
        val number = port.text.toString().toIntOrNull()
        if (!DexAccess.acceptsHost(address)) {
            host.error = "Enter this phone’s own IP"
            return null
        }
        if (number == null || number !in 1..65535) { port.error = "Enter a port from 1 to 65535"; return null }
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

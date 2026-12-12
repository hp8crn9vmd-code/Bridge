package com.headswap.desk.update

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.headswap.desk.BuildConfig
import com.headswap.desk.CarLifeState
import com.headswap.desk.R
import com.headswap.desk.dex.DesktopSetupViews
import com.headswap.desk.dex.DesktopModePolicy
import com.headswap.desk.dex.DexPrefs
import java.io.File
import java.util.concurrent.Executors

/** Phone-only, explicit updates. Each component keeps its own state and system-window results. */
class ComponentUpdatesActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val cards = mutableListOf<ComponentCard>()
    private lateinit var profiles: InstalledProfileCards
    private lateinit var scroll: ScrollView
    private var legacyTarget = DesktopComponent.entries.first()
    private var busy = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        legacyTarget = DesktopComponent.entries.firstOrNull { it.pkg == state?.getString("component") } ?: legacyTarget
        val ui = DesktopSetupViews(this)
        val pad = ui.dp(16)
        val root = ui.column().apply { setPadding(pad, pad, pad, pad) }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(ui.background)
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
            }
            addView(root)
        }
        setContentView(scroll)
        val header = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            root.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        ui.button(header, "Back") { finish() }.layoutParams = LinearLayout.LayoutParams(-2, -2)
        ui.text(header, "Bridge components", 22f, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            setPadding(ui.dp(12), 0, 0, 0)
        }
        val mainApp = ui.section(root, getString(R.string.app_name))
        ui.text(mainApp, "Main app · ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", 15f)
        ui.button(mainApp, "Check for Bridge updates") { Updater.check(this, manual = true) }
        val savedCards = state?.getBundle("components")
        DesktopComponent.entries.forEachIndexed { index, spec ->
            // An unpublished component keeps its card only while a copy is installed, so it can still be removed.
            if (!spec.published && runCatching { ComponentPackages.installed(this, spec) }.getOrNull() == null) return@forEachIndexed
            // Retain a pending installer/picker from the former single-card screen on recreation.
            val saved = savedCards?.getBundle(spec.pkg) ?: state?.takeIf { savedCards == null && spec == legacyTarget }
            cards += ComponentCard(spec, REQUEST_BASE + index * REQUEST_STRIDE, ui, root, saved)
        }
        profiles = InstalledProfileCards(this, ui, root, worker, state)
        refresh()
        state?.getInt("scrollY")?.let { y -> scroll.post { scroll.scrollTo(0, y) } }
    }

    override fun onResume() { super.onResume(); refresh(); profiles.refresh() }
    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putBundle("components", Bundle().apply {
            cards.forEach { card -> putBundle(card.spec.pkg, card.save()) }
        })
        state.putString("component", legacyTarget.pkg)
        state.putInt("scrollY", scroll.scrollY)
        profiles.save(state)
    }

    private fun refresh() { cards.forEach { it.refresh() } }

    private inner class ComponentCard(val spec: DesktopComponent, private val requestBase: Int,
        ui: DesktopSetupViews, root: LinearLayout, state: Bundle?) {
        private val version: TextView
        private val status: TextView
        private val check: Button
        private val pick: Button
        private val remote: Button
        private val install: Button
        private val remove: Button
        private val permissions: Button?
        private var available: ComponentAsset? = null
        private var pending: File? = ComponentPackages.restore(this@ComponentUpdatesActivity, state?.getString("pending"))
        private var working = false

        init {
            val card = ui.section(root, spec.title)
            fun button(value: String, click: () -> Unit) = ui.button(card, value, click)
            version = ui.text(card, "", 15f)
            check = button("Check component versions") { query() }
            remote = button("") {
                val asset = available ?: return@button
                work("Downloading and verifying the APK…", {
                    ComponentPackages.download(this@ComponentUpdatesActivity, spec, asset)
                }, ::prepared)
            }
            pick = button("Install from file…") {
                launchSystem(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(APK_TYPE), PICK)
            }
            install = button("Continue installation") { installPrepared() }
            remove = button("Uninstall component…") {
                work("Checking the installed component…", {
                    check(!componentInUse()) { "Stop the component session and try again." }
                    ComponentPackages.builtinRemoval(this@ComponentUpdatesActivity, spec)
                }) { launchSystem(it, REMOVE) }
            }
            permissions = if (spec == DesktopComponent.DRIVEDECK)
                button("DriveDeck permissions") { DriveDeckPermissions.open(this@ComponentUpdatesActivity) }
            else null
            status = ui.text(card, state?.getString("status")
                ?: "The APK is downloaded from the component’s verified repository. Its signature and checksum are checked. Android confirms the installation.", 15f)
        }

        fun save() = Bundle().apply {
            putString("pending", pending?.name)
            if (!working) putString("status", status.text.toString())
        }

        fun refresh() {
            val current = ComponentPackages.installed(this@ComponentUpdatesActivity, spec)
            version.text = if (current == null) "Not installed" else "Installed: ${current.versionName} (build ${current.longVersionCode})"
            val next = available?.takeIf { current == null || it.code > current.longVersionCode }
            remote.text = "${if (current == null) "Download" else "Update to"} ${next?.version} (build ${next?.code})"
            remote.visibility = if (next != null) View.VISIBLE else View.GONE
            install.visibility = if (pending != null) View.VISIBLE else View.GONE
            remove.visibility = if (current == null) View.GONE else View.VISIBLE
            permissions?.apply { isEnabled = !busy && current != null }
            listOf(check, pick, install, remote, remove).forEach { it.isEnabled = !busy }
        }

        private fun <T> work(message: String, run: () -> T, done: (T) -> Unit) {
            if (busy) return
            busy = true
            working = true
            status.text = message
            this@ComponentUpdatesActivity.refresh()
            worker.execute {
                val result = runCatching(run)
                runOnUiThread {
                    if (isDestroyed || isFinishing) return@runOnUiThread
                    busy = false
                    working = false
                    result.fold(done) { status.text = it.message ?: "Could not check the component." }
                    this@ComponentUpdatesActivity.refresh()
                }
            }
        }

        private fun query() {
            available = null
            work("Checking ${spec.title} releases…", {
                var latest: ComponentAsset? = null
                ReleaseFeed.pages(spec.repository) { latest = ComponentCatalog.newest(it, spec, latest) }
                latest
            }) { newest ->
                available = newest
                val current = ComponentPackages.installed(this@ComponentUpdatesActivity, spec)
                status.text = when {
                    newest == null -> "No compatible component release found."
                    current == null -> "Available to install."
                    current.longVersionCode >= newest.code -> "Up to date."
                    else -> "A new version is available."
                }
            }
        }

        private fun prepared(apk: PreparedComponent) {
            pending = apk.file
            status.text = "Verified ${spec.title} ${apk.version} (build ${apk.code})."
            // If the user left the screen during the download, wait for another explicit tap.
            if (hasWindowFocus()) handoff(apk)
        }

        private fun installPrepared() {
            val file = pending ?: return
            work("Verifying the APK…", { ComponentPackages.validate(this@ComponentUpdatesActivity, spec, file) }, ::handoff)
        }

        private fun componentInUse(): Boolean = CarLifeState.running && (
            (spec == DesktopComponent.DRIVEDECK && DexPrefs(this@ComponentUpdatesActivity).desktopMode == DesktopModePolicy.DRIVEDECK) ||
            com.headswap.desk.component.DesktopComponents.selected(this@ComponentUpdatesActivity)?.packageName == spec.pkg)

        private fun handoff(apk: PreparedComponent) {
            if (componentInUse()) {
                status.text = "Stop the component session and tap “Continue installation”."
                return
            }
            if (!packageManager.canRequestPackageInstalls()) {
                status.text = "Allow installs from Bridge as a source and come back here."
                launchSystem(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")), SOURCE)
                return
            }
            val intent = runCatching { ComponentPackages.installerIntent(this@ComponentUpdatesActivity, apk) }
                .getOrElse { status.text = it.message ?: "The system APK installer is unavailable."; return }
            launchSystem(intent, INSTALL)
        }

        private fun launchSystem(intent: Intent, request: Int) {
            try { startActivityForResult(intent, requestBase + request) }
            catch (e: RuntimeException) { status.text = "Could not open the system dialog: ${e.message}"; refresh() }
        }

        fun action(request: Int): Int? = (request - requestBase).takeIf { it in PICK..REMOVE }

        fun result(action: Int, resultCode: Int, data: Intent?) {
            when (action) {
                PICK -> if (resultCode == RESULT_OK) data?.data?.let { uri ->
                    pending = null
                    work("Verifying the selected APK…", {
                        checkNotNull(contentResolver.openInputStream(uri)) { "Could not open the file." }.use {
                            ComponentPackages.stage(this@ComponentUpdatesActivity, spec, it)
                        }
                    }, ::prepared)
                }
                SOURCE -> if (packageManager.canRequestPackageInstalls()) installPrepared()
                    else status.text = "Installation not allowed. You can continue later."
                INSTALL -> if (resultCode == RESULT_OK) {
                    pending = null; status.text = "Component installed."
                } else status.text = "Installation not completed. You can try again."
                REMOVE -> if (resultCode == RESULT_OK) {
                    pending = null; available = null; status.text = "Component uninstalled."
                } else status.text = "The component is still installed."
            }
        }
    }

    @Deprecated("Platform Activity callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (profiles.result(requestCode, resultCode, data)) return
        val card = if (requestCode in PICK..REMOVE) cards.firstOrNull { it.spec == legacyTarget }
            else cards.firstOrNull { it.action(requestCode) != null }
        card?.result(card.action(requestCode) ?: requestCode, resultCode, data)
        refresh()
    }

    private companion object {
        const val APK_TYPE = "application/vnd.android.package-archive"
        const val PICK = 1
        const val SOURCE = 2
        const val INSTALL = 3
        const val REMOVE = 4
        const val REQUEST_BASE = 100
        const val REQUEST_STRIDE = 10
    }
}

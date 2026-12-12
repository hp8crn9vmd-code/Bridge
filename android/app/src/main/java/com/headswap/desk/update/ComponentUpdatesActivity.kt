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
        ui.button(header, getString(R.string.cu_back)) { finish() }.layoutParams = LinearLayout.LayoutParams(-2, -2)
        ui.text(header, getString(R.string.cu_bridge_components), 22f, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            setPaddingRelative(ui.dp(12), 0, 0, 0)
        }
        val mainApp = ui.section(root, getString(R.string.app_name))
        ui.text(mainApp, getString(R.string.cu_main_app_build, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), 15f)
        ui.button(mainApp, getString(R.string.cu_check_for_bridge_updates)) { Updater.check(this, manual = true) }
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
            check = button(getString(R.string.cu_check_component_versions)) { query() }
            remote = button("") {
                val asset = available ?: return@button
                work(getString(R.string.cu_downloading_and_verifying_the_apk), {
                    ComponentPackages.download(this@ComponentUpdatesActivity, spec, asset)
                }, ::prepared)
            }
            pick = button(getString(R.string.cu_install_from_file)) {
                launchSystem(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(APK_TYPE), PICK)
            }
            install = button(getString(R.string.cu_continue_installation)) { installPrepared() }
            remove = button(getString(R.string.cu_uninstall_component)) {
                work(getString(R.string.cu_checking_the_installed_component), {
                    check(!componentInUse()) { getString(R.string.cu_stop_session_try_again) }
                    ComponentPackages.builtinRemoval(this@ComponentUpdatesActivity, spec)
                }) { launchSystem(it, REMOVE) }
            }
            permissions = if (spec == DesktopComponent.DRIVEDECK)
                button(getString(R.string.cu_drivedeck_permissions)) { DriveDeckPermissions.open(this@ComponentUpdatesActivity) }
            else null
            status = ui.text(card, state?.getString("status")
                ?: getString(R.string.cu_the_apk_is_downloaded_from), 15f)
        }

        fun save() = Bundle().apply {
            putString("pending", pending?.name)
            if (!working) putString("status", status.text.toString())
        }

        fun refresh() {
            val current = ComponentPackages.installed(this@ComponentUpdatesActivity, spec)
            version.text = if (current == null) getString(R.string.cu_not_installed) else getString(R.string.cu_installed_build, current.versionName, current.longVersionCode)
            val next = available?.takeIf { current == null || it.code > current.longVersionCode }
            remote.text = "${if (current == null) getString(R.string.cu_download) else getString(R.string.cu_update_to)} ${next?.version} (build ${next?.code})"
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
                    result.fold(done) { status.text = it.message ?: getString(R.string.cu_could_not_check_the_component) }
                    this@ComponentUpdatesActivity.refresh()
                }
            }
        }

        private fun query() {
            available = null
            work(getString(R.string.cu_checking_releases, spec.title), {
                var latest: ComponentAsset? = null
                ReleaseFeed.pages(spec.repository) { latest = ComponentCatalog.newest(it, spec, latest) }
                latest
            }) { newest ->
                available = newest
                val current = ComponentPackages.installed(this@ComponentUpdatesActivity, spec)
                status.text = when {
                    newest == null -> getString(R.string.cu_no_compatible_component_release_found)
                    current == null -> getString(R.string.cu_available_to_install)
                    current.longVersionCode >= newest.code -> getString(R.string.cu_up_to_date)
                    else -> getString(R.string.cu_a_new_version_is_available)
                }
            }
        }

        private fun prepared(apk: PreparedComponent) {
            pending = apk.file
            status.text = getString(R.string.cu_verified_build, spec.title, apk.version, apk.code)
            // If the user left the screen during the download, wait for another explicit tap.
            if (hasWindowFocus()) handoff(apk)
        }

        private fun installPrepared() {
            val file = pending ?: return
            work(getString(R.string.cu_verifying_the_apk), { ComponentPackages.validate(this@ComponentUpdatesActivity, spec, file) }, ::handoff)
        }

        private fun componentInUse(): Boolean = CarLifeState.running && (
            (spec == DesktopComponent.DRIVEDECK && DexPrefs(this@ComponentUpdatesActivity).desktopMode == DesktopModePolicy.DRIVEDECK) ||
            com.headswap.desk.component.DesktopComponents.selected(this@ComponentUpdatesActivity)?.packageName == spec.pkg)

        private fun handoff(apk: PreparedComponent) {
            if (componentInUse()) {
                status.text = getString(R.string.cu_stop_the_component_session_and)
                return
            }
            if (!packageManager.canRequestPackageInstalls()) {
                status.text = getString(R.string.cu_allow_installs_from_bridge_as)
                launchSystem(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")), SOURCE)
                return
            }
            val intent = runCatching { ComponentPackages.installerIntent(this@ComponentUpdatesActivity, apk) }
                .getOrElse { status.text = it.message ?: getString(R.string.cu_the_system_apk_installer_is); return }
            launchSystem(intent, INSTALL)
        }

        private fun launchSystem(intent: Intent, request: Int) {
            try { startActivityForResult(intent, requestBase + request) }
            catch (e: RuntimeException) { status.text = getString(R.string.cu_could_not_open_the_system, e.message); refresh() }
        }

        fun action(request: Int): Int? = (request - requestBase).takeIf { it in PICK..REMOVE }

        fun result(action: Int, resultCode: Int, data: Intent?) {
            when (action) {
                PICK -> if (resultCode == RESULT_OK) data?.data?.let { uri ->
                    pending = null
                    work(getString(R.string.cu_verifying_the_selected_apk), {
                        checkNotNull(contentResolver.openInputStream(uri)) { getString(R.string.cu_could_not_open_file) }.use {
                            ComponentPackages.stage(this@ComponentUpdatesActivity, spec, it)
                        }
                    }, ::prepared)
                }
                SOURCE -> if (packageManager.canRequestPackageInstalls()) installPrepared()
                    else status.text = getString(R.string.cu_installation_not_allowed_you_can)
                INSTALL -> if (resultCode == RESULT_OK) {
                    pending = null; status.text = getString(R.string.cu_component_installed)
                } else status.text = getString(R.string.cu_installation_not_completed_you_can)
                REMOVE -> if (resultCode == RESULT_OK) {
                    pending = null; available = null; status.text = getString(R.string.cu_component_uninstalled)
                } else status.text = getString(R.string.cu_the_component_is_still_installed)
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

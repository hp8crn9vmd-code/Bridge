package com.headswap.desk.update

import com.headswap.desk.R
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import com.headswap.desk.CarLifeState
import com.headswap.desk.component.DesktopComponentEntry
import com.headswap.desk.component.DesktopComponents
import com.headswap.desk.component.api.ProfileContract
import com.headswap.desk.dex.DesktopSetupViews
import java.util.concurrent.ExecutorService

/** Updates apply to a publisher's installed APK. Every picker result is bound to the card that opened it. */
internal class InstalledProfileCards(private val activity: Activity, private val ui: DesktopSetupViews,
    parent: LinearLayout, private val worker: ExecutorService, state: Bundle?) {
    private val group = ui.group(parent)
    private data class Card(val entry: DesktopComponentEntry, val title: String, val description: String, val page: String?)
    private var cards = emptyList<Card>()
    private var loaded = false
    private var generation = 0
    private var busy = false
    private var target = state?.getString("profileTarget")?.let(ComponentName::unflattenFromString)
    private var pins = state?.getStringArrayList("profilePins")?.toSet().orEmpty()
    private var mode = state?.getString("profileMode")
    private var pending = ComponentPackages.restore(activity, state?.getString("profileFile"))
    private var message = state?.getString("profileMessage").orEmpty()

    fun save(state: Bundle) {
        state.putString("profileTarget", target?.flattenToString())
        state.putStringArrayList("profilePins", ArrayList(pins))
        state.putString("profileMode", mode)
        state.putString("profileFile", pending?.name)
        if (!busy) state.putString("profileMessage", message)
    }

    @Suppress("DEPRECATION")
    fun refresh() {
        val serial = ++generation
        worker.execute {
            val list = DesktopComponents.list(activity).filter { entry -> DesktopComponent.entries.none { it.pkg == entry.packageName } }
                .groupBy { it.packageName }.values.mapNotNull { profiles ->
                    val entry = profiles.first()
                    try {
                        val info = activity.packageManager.getActivityInfo(entry.componentName, PackageManager.GET_META_DATA)
                        val desc = info.applicationInfo.loadDescription(activity.packageManager)?.take(400)?.filterNot {
                            it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
                        }?.trim()?.toString().orEmpty()
                        Card(entry, if (profiles.size == 1) entry.label else entry.appLabel, desc,
                            ProfileUpdatePolicy.publisherPage(info.metaData?.get(ProfileContract.META_UPDATE_PAGE)))
                    } catch (_: PackageManager.NameNotFoundException) { null }
                    catch (_: android.content.res.Resources.NotFoundException) { null }
                    catch (_: SecurityException) { null }
                }
            activity.runOnUiThread {
                if (!activity.isDestroyed && !activity.isFinishing && serial == generation) {
                    loaded = true
                    cards = list
                    render()
                }
            }
        }
    }

    private fun render() {
        group.removeAllViews()
        if (loaded && cards.isEmpty()) ui.text(group, activity.getString(R.string.cu_no_extra_components_installed))
        for (card in cards) {
            val row = ui.section(group, card.title)
            val entry = card.entry
            ui.text(row, activity.getString(R.string.cu_version_build, entry.versionName, entry.versionCode, entry.packageName))
            if (card.description.isNotEmpty()) ui.text(row, card.description)
            card.page?.let { page ->
                ui.button(row, activity.getString(R.string.cu_developer_s_update_page)) {
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)).addCategory(Intent.CATEGORY_BROWSABLE)) }
                        .onFailure { select(entry); message = activity.getString(R.string.cu_could_not_open_dev_page); render() }
                }.isEnabled = !busy
            }
            ui.button(row, activity.getString(R.string.cu_update_from_apk)) {
                select(entry)
                open(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/vnd.android.package-archive"), PICK)
            }.isEnabled = !busy
            ui.button(row, activity.getString(R.string.cu_uninstall_component)) { select(entry); remove() }.isEnabled = !busy
            if (entry.componentName == target && entry.signerSha256 == pins) {
                if (message.isNotEmpty()) ui.text(row, message)
                if (pending != null) ui.button(row, activity.getString(R.string.cu_continue_installation)) { verifyPending() }.isEnabled = !busy
            }
        }
    }

    private fun select(entry: DesktopComponentEntry) {
        target = entry.componentName; pins = entry.signerSha256; mode = entry.modeId
        pending = null; message = ""
    }

    private fun live(): DesktopComponentEntry {
        val entry = target?.let { DesktopComponents.installed(activity, it) }
        check(entry != null && entry.signerSha256 == pins && entry.modeId == mode) { activity.getString(R.string.cu_component_changed_reopen) }
        check(!CarLifeState.running || DesktopComponents.selected(activity)?.packageName != entry.packageName) {
            activity.getString(R.string.cu_stop_projection_with_this_component)
        }
        return entry
    }

    private fun <T> work(note: String, action: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true; message = note; render()
        worker.execute {
            val result = runCatching(action)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                busy = false
                result.fold({ value -> runCatching { done(value) }.onFailure { message = it.message.orEmpty() } },
                    { message = it.message ?: activity.getString(R.string.cu_could_not_complete_the_action) })
                render()
            }
        }
    }

    private fun open(intent: Intent, code: Int) {
        try { activity.startActivityForResult(intent, code) }
        catch (_: RuntimeException) { message = activity.getString(R.string.cu_system_dialog_unavailable); render() }
    }

    private fun remove() = work(activity.getString(R.string.cu_checking_the_installed_component), ::live) { entry ->
        open(ComponentPackages.uninstallIntent(activity, entry.packageName), REMOVE)
    }

    private fun prepared(apk: PreparedComponent) {
        pending = apk.file
        message = activity.getString(R.string.cu_verified_version_build, apk.version, apk.code)
        if (!activity.hasWindowFocus()) return
        if (activity.packageManager.canRequestPackageInstalls()) {
            open(ComponentPackages.installerIntent(activity, apk), INSTALL)
        } else {
            message = activity.getString(R.string.cu_allow_installs_source)
            open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")), SOURCE)
        }
    }

    private fun verifyPending() {
        val file = pending ?: return
        work(activity.getString(R.string.cu_verifying_the_apk), { ComponentPackages.validateProfile(activity, live(), file) }, ::prepared)
    }

    fun result(code: Int, result: Int, data: Intent?): Boolean {
        when (code) {
            PICK -> if (result == Activity.RESULT_OK) data?.data?.let { uri ->
                work(activity.getString(R.string.cu_checking_the_apk_signature_and), {
                    val entry = live()
                    checkNotNull(activity.contentResolver.openInputStream(uri)) { activity.getString(R.string.cu_could_not_open_apk) }
                        .use { ComponentPackages.stageProfile(activity, entry, it) }
                }, ::prepared)
            }
            SOURCE -> if (activity.packageManager.canRequestPackageInstalls()) verifyPending()
                else message = activity.getString(R.string.cu_installation_not_allowed)
            INSTALL -> if (result == Activity.RESULT_OK) { pending = null; message = activity.getString(R.string.cu_update_installed) }
                else message = activity.getString(R.string.cu_installation_not_completed)
            REMOVE -> {
                if (result == Activity.RESULT_OK) target?.let { DesktopComponents.clearIfRemoved(activity, it.packageName) }
                else message = activity.getString(R.string.cu_the_component_is_still_installed)
            }
            else -> return false
        }
        refresh()
        return true
    }

    companion object {
        private const val PICK = 21
        private const val SOURCE = 22
        private const val INSTALL = 23
        private const val REMOVE = 24
    }
}

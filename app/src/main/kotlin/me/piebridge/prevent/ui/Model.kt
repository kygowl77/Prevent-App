package me.piebridge.prevent.ui

import android.app.ActivityManager.RunningAppProcessInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.text.format.DateUtils
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.piebridge.prevent.R
import me.piebridge.prevent.common.FileUtils
import me.piebridge.prevent.common.PackageUtils
import me.piebridge.prevent.common.PreventIntent
import org.json.JSONObject
import java.io.File
import java.text.Collator
import kotlin.coroutines.resume
import kotlin.math.abs

internal fun uiLog(msg: String, t: Throwable? = null) = if (t == null) Log.d("PreventUI", msg) else Log.d("PreventUI", msg, t)

/** The app's default SharedPreferences (same file name the old PreferenceManager used). */
internal fun Context.prefs(): SharedPreferences = getSharedPreferences(packageName + "_preferences", Context.MODE_PRIVATE)

internal fun SharedPreferences.bool(key: String): Boolean {
    val default = PreventIntent.KEYS_BOOLEAN[key] ?: false
    return try {
        getBoolean(key, default)
    } catch (e: ClassCastException) {
        edit().putBoolean(key, default).apply()
        default
    }
}

/** Stored as a string, like the old ListPreference did. */
internal val SharedPreferences.forceStopTimeout: Long
    get() = runCatching { getString(PreventIntent.KEY_FORCE_STOP_TIMEOUT, null)?.toLongOrNull() }.getOrNull() ?: -1

internal data class App(val pkg: String, val label: String, val system: Boolean, val info: ApplicationInfo, val canPrevent: Boolean)

/** Sends an ordered broadcast to the framework part and waits for its result. */
internal suspend fun Context.ask(action: String, extras: Intent.() -> Unit = {}): Pair<Int, String?> = withTimeoutOrNull(15_000) {
    suspendCancellableCoroutine<Pair<Int, String?>> { cont ->
        val intent = Intent(action, Uri.fromParts(PreventIntent.SCHEME, packageName, null))
            .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY or Intent.FLAG_RECEIVER_FOREGROUND)
            .apply(extras)
        sendOrderedBroadcast(intent, PreventIntent.PERMISSION_SYSTEM, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (cont.isActive) cont.resume(resultCode to resultData)
            }
        }, null, 0, null, null)
    }
} ?: (0 to null)

internal class Model(private val app: Context, private val scope: CoroutineScope) {
    sealed interface Status {
        data object Loading : Status
        data object Ready : Status
        data class Disabled(val message: String) : Status
    }

    var status by mutableStateOf<Status>(Status.Loading)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var apps by mutableStateOf(emptyList<App>())
        private set

    /** Version name of the framework part currently loaded in system_server. */
    var frameworkVersion by mutableStateOf<String?>(null)
        private set
    val prevents = mutableStateMapOf<String, Boolean>()
    val running = mutableStateMapOf<String, Set<Long>>()

    /** Snapshot of prevented packages used for stable top-pinning without jumping mid-toggle. */
    var pinnedPrevents by mutableStateOf<Set<String>>(emptySet())
        private set

    fun syncPinnedOrder() {
        pinnedPrevents = prevents.keys.toSet()
    }

    private val prefs = app.prefs()
    private val backupLock = Any()
    private var synced = false
    private var busy = false
    private var labelsRefreshed = false

    /**
     * [initial]: full-screen loading. [quiet]: back from background, refresh state without an
     * indicator and keep the app list. Otherwise: pull-to-refresh, reloads everything.
     */
    fun refresh(initial: Boolean = false, quiet: Boolean = false) {
        if (busy) return
        busy = true
        if (initial) status = Status.Loading else if (!quiet) refreshing = true
        scope.launch {
            try {
                load(reloadApps = !initial && !quiet)
            } finally {
                busy = false
                refreshing = false
            }
        }
    }

    private suspend fun load(reloadApps: Boolean) {
        PackageUtils.clearInputMethods()
        var result = app.ask(PreventIntent.ACTION_GET_PACKAGES).second
        var packages = result?.let(::parseBooleans)
        if (packages != null && packages.isEmpty() && !synced) {
            synced = true
            if (pushConfiguration(withPreventList = true)) {
                result = app.ask(PreventIntent.ACTION_GET_PACKAGES).second
                packages = result?.let(::parseBooleans)
            }
        }
        if (packages == null) {
            status = Status.Disabled(result ?: app.getString(if (isInternal()) R.string.no_patched else R.string.install_internal))
            return
        }
        (prevents.keys - packages.keys).forEach { prevents.remove(it) }
        prevents.putAll(packages)
        pinnedPrevents = packages.keys.toSet()
        backupIfNeeded(packages.keys)
        if (frameworkVersion == null) app.ask(PreventIntent.ACTION_GET_INFO).second?.let(::applyInfo)
        app.ask(PreventIntent.ACTION_GET_PROCESSES).second?.let(::parseProcesses)?.let {
            (running.keys - it.keys).forEach { pkg -> running.remove(pkg) }
            running.putAll(it)
        }
        if (reloadApps || apps.isEmpty()) apps = withContext(Dispatchers.IO) { loadApps() }
        status = Status.Ready
    }

    private fun parseBooleans(json: String) = runCatching {
        JSONObject(json).let { o -> o.keys().asSequence().associateWith { o.optBoolean(it) } }
    }.onFailure { uiLog("cannot convert to json: $json", it) }.getOrNull()

    private fun parseProcesses(json: String) = runCatching {
        JSONObject(json).let { o ->
            o.keys().asSequence().associateWith<String, Set<Long>> { key ->
                o.optString(key).split(',').mapNotNullTo(LinkedHashSet()) { it.toLongOrNull() }
            }
        }
    }.onFailure { uiLog("cannot convert to json", it) }.getOrNull()

    /** The framework is the source of truth for settings; push ours if it has none. */
    private fun applyInfo(json: String) {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return
        frameworkVersion = o.optString("name")
        val edit = prefs.edit()
        var updated = false
        for (key in PreventIntent.KEYS_LONG) if (o.has(key)) {
            updated = true
            edit.putString(key, o.optLong(key).toString())
        }
        for (key in PreventIntent.KEYS_BOOLEAN.keys) if (o.has(key)) {
            updated = true
            edit.putBoolean(key, o.optBoolean(key))
        }
        edit.apply()
        if (!updated) pushConfiguration()
    }

    /** Sends the settings (and, on an empty system list, the backed-up list). Returns true if a list was restored. */
    fun pushConfiguration(withPreventList: Boolean = false): Boolean {
        val bundle = Bundle()
        bundle.putLong(PreventIntent.KEY_FORCE_STOP_TIMEOUT, prefs.forceStopTimeout)
        for (key in PreventIntent.KEYS_BOOLEAN.keys) bundle.putBoolean(key, prefs.bool(key))
        val restored = if (withPreventList) backedUpList() else emptySet()
        if (restored.isNotEmpty()) {
            showUpdated(restored.size)
            bundle.putStringArrayList(PreventIntent.KEY_PREVENT_LIST, ArrayList(restored))
        }
        val intent = Intent(PreventIntent.ACTION_UPDATE_CONFIGURATION, Uri.fromParts(PreventIntent.SCHEME, app.packageName, null))
            .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
            .putExtra(PreventIntent.EXTRA_CONFIGURATION, bundle)
        app.sendBroadcast(intent, PreventIntent.PERMISSION_SYSTEM)
        return restored.isNotEmpty()
    }

    fun setPrevent(pkg: String, prevent: Boolean) {
        if (prevent && !PackageUtils.canPrevent(app.packageManager, pkg)) {
            Toast.makeText(app, R.string.cannot_prevent, Toast.LENGTH_SHORT).show()
            return
        }
        setPreventBatch(listOf(pkg), prevent)
    }

    fun setPreventBatch(pkgs: List<String>, prevent: Boolean) {
        if (prevent) updatePreventBatch(toEnable = pkgs, toDisable = emptyList())
        else updatePreventBatch(toEnable = emptyList(), toDisable = pkgs)
    }

    fun updatePreventBatch(toEnable: List<String>, toDisable: List<String>) {
        val enableTargets = toEnable.filter { PackageUtils.canPrevent(app.packageManager, it) }
        val disableTargets = toDisable.filter { prevents.containsKey(it) }
        if (enableTargets.isEmpty() && disableTargets.isEmpty()) return
        for (pkg in enableTargets) prevents[pkg] = !running.containsKey(pkg)
        for (pkg in disableTargets) prevents.remove(pkg)
        scope.launch {
            var lastCode = 0
            var lastData: String? = null
            if (enableTargets.isNotEmpty()) {
                val (code, data) = app.ask(PreventIntent.ACTION_UPDATE_PREVENT) {
                    putExtra(PreventIntent.EXTRA_PACKAGES, enableTargets.toTypedArray())
                    putExtra(PreventIntent.EXTRA_PREVENT, true)
                }
                lastCode = code
                lastData = data
            }
            if (disableTargets.isNotEmpty()) {
                val (code, data) = app.ask(PreventIntent.ACTION_UPDATE_PREVENT) {
                    putExtra(PreventIntent.EXTRA_PACKAGES, disableTargets.toTypedArray())
                    putExtra(PreventIntent.EXTRA_PREVENT, false)
                }
                lastCode = code
                lastData = data
            }
            val keys = lastData?.let(::parseBooleans)?.keys ?: return@launch
            if (keys.size == lastCode) {
                showUpdated(lastCode)
                backupIfNeeded(keys)
            } else {
                uiLog("update prevents: ${keys.size} != $lastCode")
            }
        }
    }

    fun onPackageRestarted(pkg: String) {
        running.remove(pkg)
        if (prevents[pkg] == false) prevents[pkg] = true
    }

    fun sendSimple(action: String) {
        val intent = Intent(action, Uri.fromParts(PreventIntent.SCHEME, app.packageName, null)).addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
        app.sendBroadcast(intent, PreventIntent.PERMISSION_SYSTEM)
    }

    private fun showUpdated(size: Int) = Toast.makeText(app, app.getString(R.string.updated_prevents, size), Toast.LENGTH_SHORT).show()

    // ---- backup of the prevent list on external storage ----

    private fun legacyList() = File(File(app.applicationInfo.dataDir, "conf"), FileUtils.PREVENT_LIST)

    private fun backupFiles() = app.getExternalFilesDirs(null).orEmpty().filterNotNull().map { File(it, FileUtils.PREVENT_LIST) }

    private fun backedUpList(): Set<String> =
        (listOf(legacyList()) + backupFiles()).firstOrNull { it.isFile }?.let(FileUtils::load).orEmpty()

    fun backupIfNeeded(packages: Set<String> = prevents.keys.toSet()) {
        val backup = prefs.bool(PreventIntent.KEY_BACKUP_PREVENT_LIST)
        val sorted = if (backup) packages.sorted() else emptyList()
        scope.launch(Dispatchers.IO) {
            synchronized(backupLock) {
                for (file in backupFiles()) {
                    if (backup) FileUtils.save(file.absolutePath, sorted) else file.delete()
                }
                legacyList().delete()
            }
        }
    }

    private fun isInternal(): Boolean {
        val source = app.applicationInfo.sourceDir
        return source.startsWith(Environment.getDataDirectory().absolutePath) || source.startsWith(Environment.getRootDirectory().absolutePath)
    }

    // ---- installed apps ----

    private fun loadApps(): List<App> {
        val pm = app.packageManager
        val cache = app.getSharedPreferences("label-" + java.util.Locale.getDefault(), Context.MODE_PRIVATE)
        val edit = cache.edit()
        val collator = Collator.getInstance()
        return pm.getInstalledApplications(0).filter { it.enabled }.map { info ->
            val label = cache.getString(info.packageName, null) ?: info.loadLabel(pm).toString().trim().also { edit.putString(info.packageName, it) }
            App(info.packageName, label, PackageUtils.isSystemPackage(info.flags), info, PackageUtils.canPrevent(pm, info))
        }.sortedWith { a, b -> collator.compare(a.label, b.label) }.also {
            edit.apply()
            if (!labelsRefreshed) {
                labelsRefreshed = true
                scope.launch(Dispatchers.IO) { refreshLabels(it) }
            }
        }
    }

    /** Labels come from the cache first; refresh them once in the background. */
    private suspend fun refreshLabels(list: List<App>) {
        val pm = app.packageManager
        val cache = app.getSharedPreferences("label-" + java.util.Locale.getDefault(), Context.MODE_PRIVATE)
        val fresh = list.map { it.copy(label = it.info.loadLabel(pm).toString().trim()) }
        if (fresh.zip(list).all { (a, b) -> a.label == b.label }) return
        cache.edit().apply { fresh.forEach { putString(it.pkg, it.label) } }.apply()
        val collator = Collator.getInstance()
        withContext(Dispatchers.Main) { apps = fresh.sortedWith { a, b -> collator.compare(a.label, b.label) } }
    }

    companion object {
        @Suppress("DEPRECATION")
        private val STATUS = mapOf(
            RunningAppProcessInfo.IMPORTANCE_BACKGROUND to R.string.importance_background,
            RunningAppProcessInfo.IMPORTANCE_EMPTY to R.string.importance_empty,
            RunningAppProcessInfo.IMPORTANCE_FOREGROUND to R.string.importance_foreground,
            RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE to R.string.importance_foreground_service,
            RunningAppProcessInfo.IMPORTANCE_GONE to R.string.importance_gone,
            RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE to R.string.importance_perceptible,
            RunningAppProcessInfo.IMPORTANCE_SERVICE to R.string.importance_service,
            RunningAppProcessInfo.IMPORTANCE_TOP_SLEEPING to R.string.importance_top_sleeping,
            RunningAppProcessInfo.IMPORTANCE_VISIBLE to R.string.importance_visible,
            -RunningAppProcessInfo.IMPORTANCE_FOREGROUND to R.string.importance_inactive,
            -RunningAppProcessInfo.IMPORTANCE_SERVICE to R.string.importance_service_not_started,
            9001 to R.string.extra_audio_focused,
            9002 to R.string.extra_vpn_established,
            9003 to R.string.extra_launcher,
            9004 to R.string.extra_input_method,
        ).mapKeys { it.key.toLong() }

        private val SPECIAL_TAGS = linkedMapOf(
            9001L to R.string.extra_audio_focused,
            9002L to R.string.extra_vpn_established,
            9003L to R.string.extra_launcher,
            9004L to R.string.extra_input_method,
        )

        internal data class RunningStatusInfo(val summary: String, val tags: List<Int>)

        /** Splits running status into primary importance/elapsed summary and highlight tag resources (Audio/VPN/etc.). */
        fun describeRunning(context: Context, status: Set<Long>?, now: Long): RunningStatusInfo? {
            status ?: return null
            val service = RunningAppProcessInfo.IMPORTANCE_SERVICE.toLong()
            val values = if (service in status && -service in status) status - (-service) else status
            val tags = ArrayList<Int>(2)
            val parts = ArrayList<String>(values.size)
            for (v in values) {
                val tag = SPECIAL_TAGS[v]
                if (tag != null) {
                    if (tag !in tags) tags.add(tag)
                } else {
                    val label = STATUS[v]?.let { context.getString(it) } ?: DateUtils.formatElapsedTime(now - abs(v))
                    if (label !in parts) parts.add(label)
                }
            }
            return RunningStatusInfo(parts.joinToString(" · "), tags)
        }

        /** "Service, 05:23": importance codes, plus time since the user left the app. */
        fun format(context: Context, status: Set<Long>?, now: Long): String {
            status ?: return context.getString(R.string.not_running)
            val service = RunningAppProcessInfo.IMPORTANCE_SERVICE.toLong()
            val values = if (service in status && -service in status) status - (-service) else status
            return values.map { v -> STATUS[v]?.let { context.getString(it) } ?: DateUtils.formatElapsedTime(now - abs(v)) }
                .distinct().joinToString(" · ")
        }
    }
}

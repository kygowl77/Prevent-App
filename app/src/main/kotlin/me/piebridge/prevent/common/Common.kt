package me.piebridge.prevent.common

import android.app.ActivityManager.RunningAppProcessInfo
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.inputmethod.InputMethodManager
import me.piebridge.prevent.BuildConfig
import java.io.File
import java.io.IOException
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap

/** Log tag shared by the framework part and common code. */
object L {
    private const val TAG = "Prevent"
    fun v(msg: String, t: Throwable? = null) = if (t == null) Log.v(TAG, msg) else Log.v(TAG, msg, t)
    fun d(msg: String, t: Throwable? = null) = if (t == null) Log.d(TAG, msg) else Log.d(TAG, msg, t)
    fun i(msg: String) = Log.i(TAG, msg)
    fun w(msg: String, t: Throwable? = null) = if (t == null) Log.w(TAG, msg) else Log.w(TAG, msg, t)
    fun e(msg: String, t: Throwable? = null) = if (t == null) Log.e(TAG, msg) else Log.e(TAG, msg, t)
}

/** Settings pushed from the UI to system_server. Only keys that were set are kept. */
object Configuration {
    private val bundle = Bundle()

    private fun bool(key: String) = synchronized(bundle) { bundle.getBoolean(key, PreventIntent.KEYS_BOOLEAN.getValue(key)) }

    val forceStopTimeout: Long get() = synchronized(bundle) { bundle.getLong(PreventIntent.KEY_FORCE_STOP_TIMEOUT, -1) }
    val allowEmptySender get() = bool(PreventIntent.KEY_ALLOW_EMPTY_SENDER)
    val autoPrevent get() = bool(PreventIntent.KEY_AUTO_PREVENT)
    val destroyProcesses get() = bool(PreventIntent.KEY_DESTROY_PROCESSES)
    val stopSignatureApps get() = bool(PreventIntent.KEY_STOP_SIGNATURE_APPS)
    val useAppStandby get() = bool(PreventIntent.KEY_USE_APP_STANDBY)
    val optimizeAudio get() = bool(PreventIntent.KEY_OPTIMIZE_AUDIO)
    val optimizeVpn get() = bool(PreventIntent.KEY_OPTIMIZE_VPN)

    fun snapshot(): Bundle = synchronized(bundle) { Bundle(bundle) }

    fun update(from: Bundle) = synchronized(bundle) {
        for (key in PreventIntent.KEYS_LONG) if (from.containsKey(key)) {
            bundle.putLong(key, from.getLong(key).also { L.d("update $key to $it") })
        }
        for (key in PreventIntent.KEYS_BOOLEAN.keys) if (from.containsKey(key)) {
            bundle.putBoolean(key, from.getBoolean(key).also { L.d("update $key to $it") })
        }
    }
}

/** Plain-text list files (one entry per line), written through a lock file and renamed. */
object FileUtils {
    const val PREVENT_LIST = "prevent.list"

    fun save(path: String, lines: Iterable<String>) {
        val lock = File("$path.lock")
        val parent = lock.parentFile ?: return
        if (parent.isFile) parent.delete()
        if (!parent.isDirectory) parent.mkdirs()
        while (lock.exists() && System.currentTimeMillis() - lock.lastModified() < 3000) Thread.sleep(100)
        try {
            lock.writeText(lines.joinToString("") { "$it\n" })
            lock.renameTo(File(path))
        } catch (e: IOException) {
            L.e("cannot save $path", e)
        }
    }

    @Suppress("DEPRECATION")
    fun save(path: String, bundle: Bundle) = save(path, bundle.keySet().sorted().map { "$it=${bundle.get(it)}" })

    fun load(file: File): Set<String> {
        val out = TreeSet<String>()
        if (!file.exists()) return out
        try {
            file.forEachLine { line ->
                if (!line.startsWith("#")) line.substringBefore('=').trim().takeIf { it.isNotEmpty() }?.let(out::add)
            }
            L.i("load ${file.absolutePath}, size: ${out.size}")
        } catch (e: IOException) {
            L.e("cannot load ${file.absolutePath}", e)
        }
        return out
    }
}

object PackageUtils {
    const val FIRST_APPLICATION_UID = 10000

    @Volatile
    private var launchers: Set<String>? = null
    private val inputMethods: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun isSystemPackage(flags: Int) = flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

    private fun isSystemSignature(pm: PackageManager, pkg: String) = pm.checkSignatures("android", pkg) != PackageManager.SIGNATURE_NO_MATCH

    fun isLauncher(pm: PackageManager, pkg: String?): Boolean {
        val set = launchers ?: synchronized(this) {
            launchers ?: pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .mapTo(HashSet()) { it.activityInfo.packageName }.also { launchers = it }
        }
        return pkg in set
    }

    fun canPrevent(pm: PackageManager, pkg: String): Boolean =
        try {
            canPrevent(pm, pm.getApplicationInfo(pkg, 0))
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }

    fun canPrevent(pm: PackageManager, info: ApplicationInfo) =
        info.uid >= FIRST_APPLICATION_UID && (!isSystemPackage(info.flags) || canPreventSystem(pm, info))

    private fun canPreventSystem(pm: PackageManager, info: ApplicationInfo) = when {
        isLauncher(pm, info.packageName) -> false
        pm.getLaunchIntentForPackage(info.packageName) != null -> true
        isSystemSignature(pm, BuildConfig.APPLICATION_ID) -> false // abnormal rom
        else -> !isSystemSignature(pm, info.packageName)
    }

    fun packageName(intent: Intent): String? = intent.data?.schemeSpecificPart

    fun isInputMethod(context: Context, pkg: String?): Boolean {
        if (inputMethods.isEmpty()) {
            context.getSystemService(InputMethodManager::class.java)?.enabledInputMethodList?.forEach { inputMethods += it.packageName }
        }
        return pkg in inputMethods
    }

    fun clearInputMethods() = inputMethods.clear()
}

object TimeUtils {
    @Suppress("DEPRECATION")
    private val IMPORTANCES = setOf(
        RunningAppProcessInfo.IMPORTANCE_BACKGROUND, RunningAppProcessInfo.IMPORTANCE_EMPTY,
        RunningAppProcessInfo.IMPORTANCE_FOREGROUND, RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE,
        RunningAppProcessInfo.IMPORTANCE_GONE, RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE,
        RunningAppProcessInfo.IMPORTANCE_SERVICE, RunningAppProcessInfo.IMPORTANCE_TOP_SLEEPING,
        RunningAppProcessInfo.IMPORTANCE_VISIBLE,
    ).map { it.toLong() }.toSet()
    private val MAX = IMPORTANCES.max()

    /** Seconds since boot. */
    fun now() = SystemClock.elapsedRealtime() / 1000

    /** Shifts a timestamp so it can't be mistaken for an importance code. */
    fun fixImportance(time: Long): Long {
        if (time > MAX) return time
        var fixed = time
        while (fixed in IMPORTANCES) fixed++
        return fixed
    }
}

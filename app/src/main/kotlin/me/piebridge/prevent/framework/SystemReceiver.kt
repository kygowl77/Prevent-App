package me.piebridge.prevent.framework

import android.accounts.AccountManager
import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.AppOpsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import me.piebridge.prevent.BuildConfig
import me.piebridge.prevent.common.Configuration
import me.piebridge.prevent.common.L
import me.piebridge.prevent.common.PackageUtils
import me.piebridge.prevent.common.PreventIntent
import me.piebridge.prevent.common.TimeUtils
import org.json.JSONObject
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Requests from the UI, package/screen events, and per-package activity bookkeeping. */
internal class SystemReceiver(private val context: Context) : BroadcastReceiver() {

    companion object {
        val MANAGER_ACTIONS = listOf(
            PreventIntent.ACTION_GET_PACKAGES, PreventIntent.ACTION_GET_PROCESSES, PreventIntent.ACTION_GET_INFO,
            PreventIntent.ACTION_UPDATE_PREVENT, PreventIntent.ACTION_SYSTEM_LOG, PreventIntent.ACTION_UPDATE_CONFIGURATION,
            PreventIntent.ACTION_SOFT_REBOOT, PreventIntent.ACTION_REBOOT,
        )
        val PACKAGE_ACTIONS = listOf(Intent.ACTION_PACKAGE_RESTARTED, Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED)
        val NON_SCHEME_ACTIONS = listOf(
            AccountManager.LOGIN_ACCOUNTS_CHANGED_ACTION, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON,
        )

        private const val AUDIO_FOCUSED = 9001L
        private const val VPN_ESTABLISHED = 9002L
        private const val LAUNCHER = 9003L
        private const val INPUT_METHOD = 9004L
    }

    private val prevents get() = SystemHook.prevents

    /** package -> names of its live activities */
    private val activities = ConcurrentHashMap<String, MutableSet<String>>()

    /** package -> time (seconds since boot) the user left it */
    private val leaving = ConcurrentHashMap<String, Long>()

    @Volatile
    private var screen = false

    @Volatile
    private var leavingFuture: ScheduledFuture<*>? = null
    private var logFuture: Future<*>? = null

    init {
        PreventList.loadConfiguration(context)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.action ?: return
        try {
            when (action) {
                in MANAGER_ACTIONS -> handleManager(intent, action)
                in PACKAGE_ACTIONS -> handlePackage(intent, action)
                in NON_SCHEME_ACTIONS -> handleNonScheme(action)
            }
        } catch (t: Throwable) {
            L.e("cannot handle $intent", t)
        }
    }

    @Suppress("DEPRECATION")
    private fun handleManager(intent: Intent, action: String) {
        when (action) {
            PreventIntent.ACTION_GET_PACKAGES -> {
                val copy = TreeMap(prevents)
                resultCode = copy.size
                resultData = JSONObject(copy as Map<*, *>).toString()
                Logs.request(action, null, copy.size)
                abortBroadcast()
            }
            PreventIntent.ACTION_GET_PROCESSES -> handleGetProcesses(action)
            PreventIntent.ACTION_GET_INFO -> {
                val info = linkedMapOf<String, Any?>(
                    "method" to SystemHook.method, "version" to SystemHook.version,
                    "name" to BuildConfig.VERSION_NAME, "code" to BuildConfig.VERSION_CODE,
                )
                val conf = Configuration.snapshot()
                for (key in conf.keySet()) info[key] = conf.get(key)
                resultData = JSONObject(info as Map<*, *>).toString()
            }
            PreventIntent.ACTION_UPDATE_PREVENT -> handleUpdatePrevent(action, intent)
            PreventIntent.ACTION_SYSTEM_LOG -> sendLogAsync()
            PreventIntent.ACTION_UPDATE_CONFIGURATION -> intent.getBundleExtra(PreventIntent.EXTRA_CONFIGURATION)?.let { handleConfiguration(it) }
            PreventIntent.ACTION_SOFT_REBOOT -> {
                Hidden.setProperty("ctl.restart", "surfaceflinger")
                Hidden.setProperty("ctl.restart", "zygote")
            }
            PreventIntent.ACTION_REBOOT -> Hidden.setProperty("sys.powerctl", "reboot")
        }
    }

    private fun handleConfiguration(bundle: Bundle) {
        Configuration.update(bundle)
        if (!Configuration.optimizeAudio) SystemHook.audioFocus.clear()
        if (!Configuration.optimizeVpn) SystemHook.vpnPackage = null
        bundle.getStringArrayList(PreventIntent.KEY_PREVENT_LIST)?.let { list ->
            L.i("update prevent: ${list.size}")
            for (pkg in list) if (!prevents.containsKey(pkg)) {
                SystemHook.setBackground(pkg, AppOpsManager.MODE_IGNORED)
                prevents[pkg] = true
            }
            PreventList.save(context, prevents.keys, true)
        }
        PreventList.saveConfiguration(context, true)
    }

    private fun handleUpdatePrevent(action: String, intent: Intent) {
        val packages = intent.getStringArrayExtra(PreventIntent.EXTRA_PACKAGES).orEmpty()
        val prevent = intent.getBooleanExtra(PreventIntent.EXTRA_PREVENT, true)
        for (name in packages) {
            if (prevent) {
                SystemHook.setBackground(name, AppOpsManager.MODE_IGNORED)
                prevents[name] = countCounter(name) == 0
            } else {
                SystemHook.setBackground(name, AppOpsManager.MODE_ALLOWED)
                prevents.remove(name)
            }
        }
        PreventList.save(context, prevents.keys, true)
        resultCode = prevents.size
        resultData = JSONObject(prevents as Map<*, *>).toString()
        Logs.request(action, null, prevents.size)
        abortBroadcast()
    }

    private fun handlePackage(intent: Intent, action: String) {
        val pkg = PackageUtils.packageName(intent) ?: return
        val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
        when (action) {
            Intent.ACTION_PACKAGE_RESTARTED -> {
                Logs.request("PACKAGE_RESTARTED", pkg, -1)
                activities.remove(pkg)
                if (prevents.containsKey(pkg)) prevents[pkg] = true
                SystemHook.killNoFather()
            }
            Intent.ACTION_PACKAGE_ADDED -> {
                SafeActions.onPackageChanged(pkg)
                if (pkg == BuildConfig.APPLICATION_ID && !replacing) {
                    SystemHook.setSupported()
                    PreventList.save(context, prevents.keys, false)
                    PreventList.saveConfiguration(context, false)
                } else if (!replacing && Configuration.autoPrevent) {
                    prevents[pkg] = true
                    SystemHook.setBackground(pkg, AppOpsManager.MODE_IGNORED)
                    showUpdated(pkg, prevents.size)
                    PreventList.save(context, prevents.keys, true)
                }
            }
            Intent.ACTION_PACKAGE_REMOVED -> {
                SafeActions.onPackageChanged(pkg)
                leaving.remove(pkg)
                if (pkg == BuildConfig.APPLICATION_ID && !replacing) {
                    SystemHook.setNotSupported()
                    PreventList.onRemoved(context)
                } else if (!replacing) {
                    prevents.remove(pkg)
                    PreventList.save(context, prevents.keys, true)
                }
            }
        }
    }

    private fun showUpdated(pkg: String, size: Int) {
        try {
            val pm = context.packageManager
            val res = pm.getResourcesForApplication(BuildConfig.APPLICATION_ID)
            val label = runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm) }.getOrDefault(pkg)
            Toast.makeText(context, Res.format(res, "updated_prevents", size) + "($label)", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            L.d("cannot show toast", e)
        }
    }

    private fun handleNonScheme(action: String) {
        when (action) {
            Intent.ACTION_SCREEN_OFF -> {
                L.d("screen off")
                screen = false
                cancelLeavingCheck()
                checkLeavingPackages()
            }
            Intent.ACTION_SCREEN_ON -> {
                L.d("screen on")
                screen = true
                cancelLeavingCheck()
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                L.d("boot completed")
                Accounts.fetch(context)
                if (!SystemHook.supported) {
                    PreventList.notifyNotSupported(context)
                } else if (!PreventList.canLoad(context)) {
                    PreventList.notifyNoPrevents(context)
                }
            }
            AccountManager.LOGIN_ACCOUNTS_CHANGED_ACTION -> {
                L.d("login accounts changed")
                Accounts.fetch(context)
            }
        }
    }

    // ---- process list for the UI ----

    @Suppress("DEPRECATION")
    private fun handleGetProcesses(action: String) {
        val running = runningProcesses()
        for ((pkg, status) in running) {
            if (SystemHook.isAppInactive(pkg)) status += -RunningAppProcessInfo.IMPORTANCE_FOREGROUND.toLong()
        }
        for ((pkg, status) in running) {
            val last = leaving[pkg] ?: if (prevents[pkg] != false || pkg == SystemHook.currentPackage) continue else fixLeaving(pkg)
            status += TimeUtils.fixImportance(last)
        }
        Logs.request(action, null, running.size)
        resultData = JSONObject(running.mapValues { it.value.joinToString(",") } as Map<*, *>).toString()
        abortBroadcast()
    }

    @Suppress("DEPRECATION")
    private fun runningProcesses(): Map<String, MutableSet<Long>> {
        val running = HashMap<String, MutableSet<Long>>()
        val am = context.getSystemService(ActivityManager::class.java)
        val services = am.getRunningServices(Int.MAX_VALUE).orEmpty().filter { it.started }.mapTo(HashSet()) { it.service.packageName }
        val processes = am.runningAppProcesses ?: run {
            L.w("cannot get running processes")
            return running
        }
        val pm = context.packageManager
        for (process in processes) for (pkg in process.pkgList.orEmpty()) {
            val importance = running.getOrPut(pkg) { LinkedHashSet() }
            val value = process.importance.toLong()
            importance += if (process.importance != RunningAppProcessInfo.IMPORTANCE_SERVICE || pkg in services) value else -value
            importance.mark(AUDIO_FOCUSED, Configuration.optimizeAudio && SystemHook.audioFocus.containsValue(pkg))
            importance.mark(VPN_ESTABLISHED, Configuration.optimizeVpn && SystemHook.vpnPackage == pkg)
            importance.mark(LAUNCHER, PackageUtils.isLauncher(pm, pkg))
            importance.mark(INPUT_METHOD, PackageUtils.isInputMethod(context, pkg))
        }
        return running
    }

    private fun MutableSet<Long>.mark(flag: Long, on: Boolean) {
        if (on) add(flag) else remove(flag)
    }

    private fun sendLogAsync() {
        logFuture?.cancel(true)
        logFuture = SystemHook.logExecutor.submit(Runnable {
            try {
                Logcat.dump(Logcat.PREVENT, "-s Prevent:v PreventUI:v")
                Logcat.dump(Logcat.SYSTEM, "ContentResolver:s *:v")
                Logcat.send(context, Logcat.BOOT)
                Logcat.send(context, Logcat.PREVENT)
                Logcat.send(context, Logcat.SYSTEM)
                Logcat.completed(context)
            } catch (t: Throwable) {
                L.e("cannot send logs", t)
            }
        })
    }

    // ---- activity bookkeeping ----

    fun countCounter(pkg: String): Int = activities[pkg]?.size ?: -1

    fun onLaunchActivity(record: Any?) {
        val pkg = ActivityRecords.packageName(record) ?: return
        SystemHook.cancelCheck(pkg)
        if (prevents.containsKey(pkg)) prevents[pkg] = false
        ActivityRecords.name(record)?.let { name ->
            val known = activities.containsKey(pkg)
            val set = activities.getOrPut(pkg) { ConcurrentHashMap.newKeySet() }
            set += name
            Logs.activity(if (known) "${name}activity already started" else "start activity", pkg, set.size)
        }
        leaving.remove(pkg)
    }

    fun onDestroyActivity(record: Any?): Boolean {
        val pkg = ActivityRecords.packageName(record) ?: run {
            L.e("package null destroyed ")
            return false
        }
        val set = activities[pkg]
        if (set != null) {
            val name = ActivityRecords.name(record)
            if (name != null) {
                if (set.remove(name)) Logs.activity("destroy activity", pkg, set.size)
                if (set.isNotEmpty()) return false
            }
        }
        if (prevents.containsKey(pkg)) {
            prevents[pkg] = true
            Logs.forceStop("destroy activity", pkg, "if needed in ${SystemHook.TIME_DESTROY}s")
            SystemHook.checkForceStop(pkg, SystemHook.TIME_DESTROY)
        }
        return true
    }

    fun onDestroyActivity(reason: String, pkg: String?) {
        if (pkg != null && prevents.containsKey(pkg)) {
            prevents[pkg] = true
            Logs.forceStop(reason, pkg, "destroy in ${SystemHook.TIME_SUICIDE}s")
            SystemHook.checkForceStop(pkg, SystemHook.TIME_SUICIDE)
        }
    }

    fun onResumeActivity(record: Any?) {
        val pkg = ActivityRecords.packageName(record) ?: return
        SystemHook.cancelCheck(pkg)
        if (prevents[pkg] == true) prevents[pkg] = false
        Logs.activity("resume activity", pkg, countCounter(pkg))
        leaving.remove(pkg)
    }

    fun onUserLeavingActivity(record: Any?) {
        val pkg = ActivityRecords.packageName(record) ?: return
        leaving[pkg] = TimeUtils.now()
        Logs.activity("user leaving activity", pkg, countCounter(pkg))
    }

    fun onAppDied(processRecord: Any?) {
        val pkg = ProcessRecords.info(processRecord)?.packageName ?: return
        if (leaving.containsKey(pkg)) {
            Logs.activity("app died when user leaving", pkg, -1)
            return
        }
        Logs.activity("app died", pkg, countCounter(pkg))
        if (activities[pkg]?.isEmpty() == false) return
        if (prevents.containsKey(pkg)) {
            prevents[pkg] = true
            SystemHook.checkForceStop(pkg, SystemHook.TIME_DESTROY)
        }
    }

    // ---- force stop after the screen has been off for a while (optional) ----

    private fun fixLeaving(pkg: String): Long {
        L.d("$pkg is not prevented and has no leaving time, fix it")
        return TimeUtils.now().also { leaving[pkg] = it }
    }

    private fun cancelLeavingCheck() {
        leavingFuture?.takeIf { it.getDelay(TimeUnit.SECONDS) > 0 }?.cancel(false)
    }

    private fun checkLeavingPackages() {
        val timeout = Configuration.forceStopTimeout
        if (timeout <= 0) return
        L.d("checking leaving packages")
        val now = TimeUtils.now()
        val stop = HashSet<String>()
        var needCheckMore = false
        for ((pkg, prevent) in prevents) {
            if (prevent || pkg == SystemHook.currentPackage) continue
            if (Configuration.optimizeAudio && SystemHook.audioFocus.containsValue(pkg)) {
                L.i("leaving package $pkg audio focused")
                continue
            }
            if (Configuration.optimizeVpn && SystemHook.vpnPackage == pkg) {
                L.i("leaving package $pkg vpn established")
                continue
            }
            val elapsed = now - (leaving[pkg] ?: fixLeaving(pkg))
            if (elapsed >= timeout) {
                L.i("leaving package $pkg for $elapsed seconds")
                stop += pkg
            } else {
                needCheckMore = true
            }
        }
        for (pkg in stop) {
            if (screen) break
            if (SystemHook.forceStopPackage(pkg, false)) leaving.remove(pkg)
        }
        if (needCheckMore && !screen) {
            leavingFuture = SystemHook.schedule(SystemHook.TIME_CHECK_USER_LEAVING) { if (!screen) checkLeavingPackages() }
        }
    }
}

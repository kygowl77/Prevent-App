package me.piebridge.prevent.framework

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import me.piebridge.prevent.BuildConfig
import me.piebridge.prevent.common.Configuration
import me.piebridge.prevent.common.L
import me.piebridge.prevent.common.PackageUtils
import me.piebridge.prevent.common.PreventIntent
import java.io.File
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** State and scheduling of the framework part (lives in system_server). */
internal object SystemHook {
    const val TIME_SUICIDE = 6L
    const val TIME_DESTROY = 6L
    private const val TIME_CHECK_SERVICE = 30L
    private const val TIME_KILL = 1L
    private const val TIME_CHECK_DISALLOW = 5L
    const val TIME_CHECK_USER_LEAVING = 60L

    private val executor = ScheduledThreadPoolExecutor(2) { Thread(it, "Prevent") }
    val logExecutor = Executors.newSingleThreadExecutor { Thread(it, "PreventLog") }

    @Volatile
    var classLoader: ClassLoader? = null

    @Volatile
    var context: Context? = null
        private set

    /** package -> true: blocked now, false: in the prevent list but allowed for the moment. */
    val prevents = ConcurrentHashMap<String, Boolean>()

    @Volatile
    var receiver: SystemReceiver? = null
        private set

    @Volatile
    var supported = true
        private set

    @Volatile
    var version = 0

    @Volatile
    var method: String? = null

    @Volatile
    var currentPackage: String? = null

    /** audio focus client id -> package */
    val audioFocus = ConcurrentHashMap<String, String>()

    @Volatile
    var vpnPackage: String? = null

    val isSystemProcess = Process.myUid() == Process.SYSTEM_UID

    @Volatile
    private var expired = true

    @Volatile
    private var currentPackages: Set<String> = emptySet()

    private val checkingLock = Any()
    private val currentLock = Any()
    private val checkingPackages = TreeSet<String>()
    private val checkingWhiteList = TreeSet<String>()
    private val serviceFutures = HashMap<String, ScheduledFuture<*>>()
    private val restoreFutures = ConcurrentHashMap<String, ScheduledFuture<*>>()
    @Volatile
    private var checkingFuture: ScheduledFuture<*>? = null

    @Volatile
    private var killingFuture: ScheduledFuture<*>? = null

    private fun safe(block: () -> Unit) = Runnable {
        try {
            block()
        } catch (t: Throwable) {
            L.e("prevent task failed", t)
        }
    }

    fun execute(block: () -> Unit) = executor.execute(safe(block))

    fun schedule(delay: Long, unit: TimeUnit = TimeUnit.SECONDS, block: () -> Unit): ScheduledFuture<*> = executor.schedule(safe(block), delay, unit)

    private fun ScheduledFuture<*>?.pending() = this != null && getDelay(TimeUnit.SECONDS) > 0

    fun expire() {
        expired = true
    }

    fun setNotSupported() {
        if (supported) L.e("not supported", Exception())
        supported = false
    }

    fun setSupported() {
        supported = true
    }

    fun init(ctx: Context) {
        if (context != null) return
        synchronized(this) {
            if (context != null) return
            if (PreventList.canLoad(ctx)) {
                PreventList.load(ctx).also { L.d("prevent list size: ${it.size}") }.forEach { prevents[it] = true }
            }
            context = ctx
            registerReceiver(ctx)
        }
    }

    private fun registerReceiver(ctx: Context) {
        val handler = Handler(HandlerThread("PreventService").apply { start() }.looper)
        val r = SystemReceiver(ctx).also { receiver = it }
        ctx.registerReceiver(r, IntentFilter().apply {
            SystemReceiver.MANAGER_ACTIONS.forEach { addAction(it) }
            addDataScheme(PreventIntent.SCHEME)
        }, PreventIntent.PERMISSION_MANAGER, handler)
        ctx.registerReceiver(r, IntentFilter().apply {
            SystemReceiver.PACKAGE_ACTIONS.forEach { addAction(it) }
            addDataScheme("package")
        }, null, handler)
        ctx.registerReceiver(r, IntentFilter().apply {
            SystemReceiver.NON_SCHEME_ACTIONS.forEach { addAction(it) }
            priority = IntentFilter.SYSTEM_HIGH_PRIORITY
        }, null, handler)
        L.i("prevent running ${BuildConfig.VERSION_NAME} activated")
    }

    fun isFramework(pkg: String?) = pkg == "android"

    fun isSystemPackage(pkg: String?): Boolean {
        if (isFramework(pkg)) return true
        val pm = context?.packageManager ?: return false
        if (pkg == null) return false
        return try {
            PackageUtils.isSystemPackage(pm.getApplicationInfo(pkg, 0).flags)
        } catch (e: PackageManager.NameNotFoundException) {
            L.d("cannot find package: $pkg", e)
            false
        }
    }

    fun hasRunningActivity(pkg: String?): Boolean {
        pkg ?: return false
        // countCounter is -1 for packages never seen, which also counts as running (original semantics)
        val r = receiver
        if (r != null && r.countCounter(pkg) != 0) return true
        return restoreFutures[pkg].pending() // temporarily allowed
    }

    fun currentPackages(): Set<String> {
        if (expired) synchronized(currentLock) {
            if (expired) {
                expired = false
                currentPackages = runCatching { Tasks.currentPackages() }.getOrElse {
                    L.e("cannot get current packages", it)
                    emptySet()
                }
            }
        }
        return currentPackages
    }

    // ---- delayed checks ----

    /** Checks the package's services 30s after it was allowed to start. */
    fun checkRunningServices(pkg: String?, forceStop: Boolean) {
        pkg ?: return
        synchronized(checkingLock) {
            serviceFutures[pkg]?.takeIf { it.pending() }?.cancel(false)
            checkingWhiteList += pkg
        }
        val future = schedule(TIME_CHECK_SERVICE) {
            synchronized(checkingLock) { checkingWhiteList -= pkg }
            if (forceStop) forceStopPackageIfNeeded(pkg)
            checkServices(listOf(pkg), emptyList())
        }
        synchronized(checkingLock) { serviceFutures[pkg] = future }
    }

    private fun checkRunningServices(pkg: String, seconds: Long) {
        synchronized(checkingLock) { checkingPackages += pkg }
        if (checkingFuture.pending()) return
        checkingFuture = schedule(seconds) {
            val names = synchronized(checkingLock) { TreeSet(checkingPackages).also { checkingPackages.clear() } }
            val whiteList = synchronized(checkingLock) { TreeSet(checkingWhiteList) }
            checkServices(names, whiteList)
        }
    }

    fun checkForceStop(pkg: String, seconds: Long) {
        synchronized(checkingLock) { checkingPackages += pkg }
        if (checkingFuture.pending()) return
        checkingFuture = schedule(seconds) {
            val names = synchronized(checkingLock) { TreeSet(checkingPackages).also { checkingPackages.clear() } }
            names.forEach { forceStopPackage(it, false) }
        }
    }

    fun cancelCheck(pkg: String) {
        synchronized(checkingLock) { checkingPackages -= pkg }
    }

    private fun checkServices(names: Collection<String>, whiteList: Collection<String>) {
        if (names.isNotEmpty() && names == whiteList) return
        L.d("checking services, packages: $names, whitelist: $whiteList")
        val stop = TreeSet<String>()
        var packages = names
        if (Configuration.destroyProcesses) {
            stop += names
            stop -= whiteList
            packages = emptyList()
        }
        val ctx = context ?: return
        for (service in ctx.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE).orEmpty()) {
            val name = service.service.packageName
            val prevent = prevents[name] == true
            if (service.started && (BuildConfig.DEBUG || prevent || service.uid >= PackageUtils.FIRST_APPLICATION_UID)) {
                L.v("prevents: $prevent, name: $name, count: ${service.clientCount}, label: ${service.clientLabel}, uid: ${service.uid}, pid: ${service.pid}, process: ${service.process}, flags: ${service.flags}")
            }
            if (prevent && name !in whiteList && (name in packages || service.started)) stop += name
        }
        val how = if (Configuration.useAppStandby) "standby" else "force stop"
        for (name in stop) {
            L.i(if (Configuration.destroyProcesses) "$how $name" else "$name has running services, $how it")
            forceStopPackageIfNeeded(name)
        }
        L.v("complete checking running service")
    }

    fun restoreLater(pkg: String) {
        restoreFutures[pkg]?.takeIf { it.pending() }?.cancel(false)
        restoreFutures[pkg] = schedule(TIME_CHECK_DISALLOW) { restorePrevent(pkg) }
    }

    private fun restorePrevent(pkg: String) {
        if (receiver?.countCounter(pkg) == 0 && prevents[pkg] == false) {
            L.v("restore prevent for $pkg")
            prevents[pkg] = true
            checkRunningServices(pkg, TIME_DESTROY)
        }
    }

    /** Kills orphaned processes (parent is init) whose packages are all prevented. */
    fun killNoFather() {
        if (killingFuture.pending()) return
        killingFuture = schedule(TIME_KILL) {
            L.d("doKillNoFather")
            val pm = context?.packageManager ?: return@schedule
            File("/proc").listFiles()?.forEach { dir ->
                val pid = dir.name.toIntOrNull() ?: return@forEach
                val (ppid, uid) = status(pid) ?: return@forEach
                if (ppid != 1 || uid < PackageUtils.FIRST_APPLICATION_UID) return@forEach
                val names = pm.getPackagesForUid(uid) ?: return@forEach
                if (names.all { prevents[it] == true }) {
                    Process.killProcess(pid)
                    L.i("kill $pid(without parent), package: ${names.singleOrNull() ?: names.toList()}")
                }
            }
        }
    }

    /** (PPid, Uid) from /proc/<pid>/status. */
    private fun status(pid: Int): Pair<Int, Int>? = try {
        var ppid = -1
        var uid = -1
        File("/proc/$pid/status").useLines { lines ->
            for (line in lines) {
                when {
                    line.startsWith("PPid:") -> ppid = line.substring(5).trim().toInt()
                    line.startsWith("Uid:") -> uid = line.substring(4).trim().split('\t', ' ').first().toInt()
                }
                if (uid >= 0) break
            }
        }
        if (ppid >= 0 && uid >= 0) ppid to uid else null
    } catch (e: Exception) {
        null
    }

    // ---- stopping ----

    fun forceStopPackageIfNeeded(pkg: String) {
        val ctx = context ?: return
        if (prevents[pkg] != true) {
            L.d("package not in PreventPackages: $pkg")
            return
        }
        if (PackageUtils.isInputMethod(ctx, pkg)) {
            L.d("input method cannot be force stoped: $pkg")
            return
        }
        execute {
            if (prevents[pkg] != true) {
                L.d("package not in PreventPackages: $pkg")
            } else {
                forceStopPackage(pkg, false)
                L.d("forceStopPackage $pkg")
            }
        }
    }

    fun forceStopPackage(pkg: String, force: Boolean): Boolean {
        val ctx = context ?: return false
        return when {
            !Configuration.stopSignatureApps && AmsHook.cannotPrevent(pkg) -> {
                L.i("wont force-stop important system package: $pkg, force: $force")
                false
            }
            Configuration.optimizeAudio && audioFocus.containsValue(pkg) -> {
                L.i("Audio Focused Activity will not be removed")
                false
            }
            Configuration.optimizeVpn && vpnPackage == pkg -> {
                L.i("Vpn Established Activity will not be removed. package name: $pkg")
                false
            }
            force -> {
                Hidden.forceStopPackage(ctx, pkg)
                true
            }
            Configuration.useAppStandby -> {
                L.i("wont force-stop standby package: $pkg, force: $force")
                inactive(ctx, pkg)
                setBackground(pkg, AppOpsManager.MODE_IGNORED)
                false
            }
            (receiver?.countCounter(pkg) ?: 0) > 0 -> {
                L.i("$pkg has activities, seems not safe to force stop")
                false
            }
            pkg in currentPackages() -> {
                L.i("$pkg is current package, seems not safe to force stop")
                false
            }
            PackageUtils.isInputMethod(ctx, pkg) -> {
                L.i("$pkg inputmethod cannot be force stoped")
                false
            }
            else -> {
                Nms.keepNotification(pkg)
                Hidden.forceStopPackage(ctx, pkg)
                true
            }
        }
    }

    private fun usageStats() = context?.getSystemService(UsageStatsManager::class.java)

    fun isAppInactive(pkg: String) = runCatching { usageStats()?.isAppInactive(pkg) == true }.getOrDefault(false)

    private fun inactive(ctx: Context, pkg: String) {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return
        if (isAppInactive(pkg)) {
            L.d("$pkg already inactive")
        } else if (Hidden.setAppInactive(usm, pkg)) {
            L.d("set $pkg to inactive, current inactive: ${isAppInactive(pkg)}")
        }
    }

    fun setBackground(pkg: String, mode: Int) {
        val ctx = context ?: return
        try {
            val uid = ctx.packageManager.getPackageUid(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
            Hidden.setRunInBackground(ctx, uid, pkg, mode)
        } catch (e: Exception) {
            L.d("cannot set background for $pkg", e)
        }
    }

    // ---- events from the hook ----

    fun onLaunchActivity(record: Any?) {
        expired = true
        currentPackage = ActivityRecords.packageName(record)
        L.v("launch, current: $currentPackage")
        receiver?.onLaunchActivity(record)
    }

    fun onResumeActivity(record: Any?) {
        expired = true
        currentPackage = ActivityRecords.packageName(record)
        L.v("resume, current: $currentPackage")
        receiver?.onResumeActivity(record)
    }

    fun onUserLeavingActivity(record: Any?) {
        expired = true
        L.v("leaving, current: ${ActivityRecords.packageName(record)}")
        receiver?.onUserLeavingActivity(record)
    }

    fun onDestroyActivity(record: Any?) {
        expired = true
        if (receiver?.onDestroyActivity(record) == true) L.v("destroy all activity: ${ActivityRecords.packageName(record)}")
    }

    fun onStartHomeActivity(pkg: String?) {
        expired = true
        receiver?.onDestroyActivity("start home activity", pkg)
    }

    fun onMoveActivityToBack(pkg: String?) {
        expired = true
        L.v("move activity to back, package: $pkg")
        schedule(0x200, TimeUnit.MILLISECONDS) { receiver?.onDestroyActivity("move activity to back", pkg) }
    }

    fun onAppDied(processRecord: Any?) {
        expired = true
        receiver?.onAppDied(processRecord)
    }

    fun onRequestAudioFocus(clientId: String?, pkg: String?) {
        if (!Configuration.optimizeAudio) return
        expired = true
        L.i("Activity Request Audio Focuse. ClientId:$clientId PackageName: $pkg")
        if (clientId != null && pkg != null) audioFocus[clientId] = pkg
    }

    /** Abandoned or lost on death: drop every client of that package, then stop it if idle. */
    fun onAudioFocusGone(clientId: String?) {
        if (!Configuration.optimizeAudio) {
            if (audioFocus.isNotEmpty()) audioFocus.clear()
            return
        }
        expired = true
        val pkg = clientId?.let { audioFocus[it] }
        L.i("Activity Abandon/Lost Audio Focuse. ClientId:$clientId PackageName: $pkg")
        pkg ?: return
        audioFocus.values.removeAll { it == pkg }
        if (receiver?.countCounter(pkg) == 0) checkForceStop(pkg, TIME_DESTROY)
    }

    fun onEstablishVpn(pkg: String?) {
        if (!Configuration.optimizeVpn) return
        expired = true
        L.i("Activity Establish Vpn Connection. PackageName: $pkg")
        vpnPackage = pkg
    }

    fun onVpnDisconnected() {
        if (!Configuration.optimizeVpn) {
            vpnPackage = null
            return
        }
        expired = true
        val pkg = vpnPackage
        L.i("Disconnecting Vpn Connection. PackageName: $pkg")
        vpnPackage = null
        if (pkg != null && receiver?.countCounter(pkg) == 0) checkForceStop(pkg, TIME_DESTROY)
    }
}

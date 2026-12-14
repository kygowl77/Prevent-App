package me.piebridge.prevent.framework

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import me.piebridge.prevent.common.L
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Cached reflection. Everything returns null instead of throwing: this code runs inside
 * system_server, where an uncaught exception reboots the phone.
 */
internal object Ref {
    private val MISSING = Any()
    private val fields = ConcurrentHashMap<String, Any>()
    private val methods = ConcurrentHashMap<String, Any>()

    private fun hierarchy(c: Class<*>) = generateSequence<Class<*>>(c) { it.superclass }

    fun type(name: String): Class<*>? =
        runCatching { Class.forName(name, false, SystemHook.classLoader ?: Ref::class.java.classLoader) }.getOrNull()

    fun field(c: Class<*>, name: String): Field? {
        val key = c.name + '#' + name
        fields[key]?.let { return it as? Field }
        val f = runCatching { c.getField(name) }.getOrNull()
            ?: hierarchy(c).firstNotNullOfOrNull { runCatching { it.getDeclaredField(name) }.getOrNull() }
        f?.isAccessible = true
        fields[key] = f ?: MISSING
        return f
    }

    fun method(c: Class<*>, name: String, argc: Int): Method? {
        val key = c.name + '#' + name + '/' + argc
        methods[key]?.let { return it as? Method }
        val m = c.methods.firstOrNull { it.name == name && it.parameterTypes.size == argc }
            ?: hierarchy(c).firstNotNullOfOrNull { k -> k.declaredMethods.firstOrNull { it.name == name && it.parameterTypes.size == argc } }
        m?.isAccessible = true
        methods[key] = m ?: MISSING
        return m
    }

    fun get(o: Any?, name: String): Any? = o?.let {
        try {
            field(it.javaClass, name)?.get(it)
        } catch (e: Exception) {
            L.e("cannot access $name in ${it.javaClass}", e)
            null
        }
    }

    fun call(o: Any?, name: String, vararg args: Any?): Any? = o?.let {
        try {
            method(it.javaClass, name, args.size)?.invoke(it, *args)
        } catch (e: Exception) {
            L.e("cannot invoke $name in ${it.javaClass}", e)
            null
        }
    }

    fun methodExact(c: Class<*>, name: String, vararg paramTypes: Class<*>): Method? {
        val key = c.name + '#' + name + '(' + paramTypes.joinToString(",") { it.name } + ')'
        methods[key]?.let { return it as? Method }
        val m = runCatching { c.getMethod(name, *paramTypes) }.getOrNull()
            ?: hierarchy(c).firstNotNullOfOrNull { runCatching { it.getDeclaredMethod(name, *paramTypes) }.getOrNull() }
        m?.isAccessible = true
        methods[key] = m ?: MISSING
        return m
    }

    fun callExact(o: Any?, name: String, paramTypes: Array<Class<*>>, vararg args: Any?): Any? = o?.let {
        try {
            methodExact(it.javaClass, name, *paramTypes)?.invoke(it, *args)
        } catch (e: Exception) {
            L.e("cannot invoke $name in ${it.javaClass}", e)
            null
        }
    }
}

/** Hidden framework APIs. system_server is exempt from hidden API enforcement. */
internal object Hidden {
    private val INT = Int::class.java
    private val BOOL = Boolean::class.java

    private val getService by lazy { runCatching { Ref.type("android.os.ServiceManager")!!.getMethod("getService", String::class.java) }.getOrNull() }
    private val setProperty by lazy { runCatching { Ref.type("android.os.SystemProperties")!!.getMethod("set", String::class.java, String::class.java) }.getOrNull() }
    private val ipmClass by lazy { Ref.type("android.content.pm.IPackageManager") }
    private val ipm by lazy { runCatching { Ref.type("android.app.AppGlobals")!!.getMethod("getPackageManager").invoke(null) }.getOrNull() }
    private val isProtected by lazy { runCatching { ipmClass!!.getMethod("isProtectedBroadcast", String::class.java) }.getOrNull() }
    private val getServiceInfo by lazy { runCatching { ipmClass!!.getMethod("getServiceInfo", ComponentName::class.java, INT, INT) }.getOrNull() }
    private val forceStop by lazy { runCatching { ActivityManager::class.java.getMethod("forceStopPackage", String::class.java) }.getOrNull() }
    private val setInactive by lazy { runCatching { UsageStatsManager::class.java.getMethod("setAppInactive", String::class.java, BOOL) }.getOrNull() }
    private val setMode by lazy { runCatching { AppOpsManager::class.java.getMethod("setMode", INT, INT, String::class.java, INT) }.getOrNull() }
    private val opRunInBackground by lazy { runCatching { AppOpsManager::class.java.getField("OP_RUN_IN_BACKGROUND").getInt(null) }.getOrDefault(63) }

    fun service(name: String): IBinder? = runCatching { getService?.invoke(null, name) as? IBinder }.getOrNull()

    fun setProperty(key: String, value: String) {
        runCatching { setProperty!!.invoke(null, key, value) }.onFailure { L.e("cannot set $key", it) }
    }

    fun isProtectedBroadcast(action: String) = runCatching { isProtected?.invoke(ipm, action) == true }.getOrDefault(false)

    fun serviceInfo(cn: ComponentName): ServiceInfo? = runCatching { getServiceInfo?.invoke(ipm, cn, 0, 0) as? ServiceInfo }.getOrNull()

    fun forceStopPackage(context: Context, pkg: String) {
        try {
            L.i("trying to force stop package $pkg")
            forceStop!!.invoke(context.getSystemService(ActivityManager::class.java), pkg)
        } catch (t: Throwable) {
            L.e("cannot force stop package $pkg", t)
        }
    }

    fun setAppInactive(usm: UsageStatsManager, pkg: String) = try {
        setInactive!!.invoke(usm, pkg, true)
        true
    } catch (t: Throwable) {
        L.d("cannot inactive $pkg", t)
        false
    }

    fun setRunInBackground(context: Context, uid: Int, pkg: String, mode: Int) {
        setMode!!.invoke(context.getSystemService(AppOpsManager::class.java), opRunInBackground, uid, pkg, mode)
    }

    fun outer(o: Any?): Any? = o?.let { runCatching { it.javaClass.getDeclaredField("this\$0").apply { isAccessible = true }.get(it) }.getOrNull() }
}

internal object ActivityRecords {
    fun isRecord(o: Any?) = o != null && o.javaClass.simpleName.endsWith("ActivityRecord")
    fun isStack(o: Any?) = o != null && o.javaClass.simpleName.endsWith("ActivityStack")
    fun isTask(o: Any?) = o != null && o.javaClass.simpleName.endsWith("Task")

    private fun record(target: Any?): Any? {
        if (target == null || isRecord(target)) return target
        val weak = Ref.field(target.javaClass, "weakActivity") ?: run {
            L.e("cannot find weakActivity in ${target.javaClass}")
            SystemHook.setNotSupported()
            return null
        }
        return (weak.get(target) as? WeakReference<*>)?.get()
    }

    private fun field(target: Any?, name: String): Any? {
        val r = record(target) ?: return null
        val f = Ref.field(r.javaClass, name) ?: run {
            L.e("cannot find $name in ${r.javaClass}")
            SystemHook.setNotSupported()
            return null
        }
        return f.get(r)
    }

    fun packageName(target: Any?) = field(target, "packageName") as? String

    /** Stable per-record id. `stringName` is filled lazily by toString(). */
    fun name(target: Any?): String? =
        field(target, "stringName") as? String ?: record(target)?.let { it.toString(); field(it, "stringName") as? String }
}

internal object ProcessRecords {
    private val type by lazy { Ref.type("com.android.server.am.ProcessRecord") }
    private val info by lazy {
        type?.let { Ref.field(it, "info") }.also {
            if (it == null) {
                L.e("cannot find ProcessRecord.info")
                SystemHook.setNotSupported()
            }
        }
    }

    fun info(pr: Any?): ApplicationInfo? =
        if (pr != null && type?.isInstance(pr) == true) info?.get(pr) as? ApplicationInfo else null
}

internal object BroadcastFilters {
    private val filterType by lazy { Ref.type("com.android.server.am.BroadcastFilter") }
    private val listType by lazy { Ref.type("com.android.server.am.ReceiverList") }
    private val receiverList by lazy { filterType?.let { Ref.field(it, "receiverList") } }
    private val app by lazy { listType?.let { Ref.field(it, "app") } }
    private val receiver by lazy { listType?.let { Ref.field(it, "receiver") } }
    private val ready by lazy {
        (receiverList != null && app != null && receiver != null).also {
            if (!it) {
                L.e("cannot find classes for BroadcastFilterUtils")
                SystemHook.setNotSupported()
            }
        }
    }

    fun isBroadcastFilter(filter: Any) = ready && filterType!!.isInstance(filter)

    fun packageName(filter: Any): String? =
        if (isBroadcastFilter(filter)) ProcessRecords.info(app!!.get(receiverList!!.get(filter)))?.packageName else null

    /** Class name of the in-process BroadcastReceiver behind the filter, if any. */
    fun receiverName(filter: Any): String? {
        if (!isBroadcastFilter(filter)) return null
        val r = receiver!!.get(receiverList!!.get(filter)) ?: return null
        val dispatcher = (Ref.get(r, "mDispatcher") as? WeakReference<*>)?.get() ?: return null
        return Ref.get(dispatcher, "mReceiver")?.javaClass?.name
    }
}

/** android.content.pm.PackageParser intent infos, as passed to IntentFilter.match on Android 10. */
internal object Parser {
    private fun type(name: String) = Ref.type("android.content.pm.PackageParser\$" + name)
    private val activityInfo by lazy { type("ActivityIntentInfo") }
    private val serviceInfo by lazy { type("ServiceIntentInfo") }
    private val fActivity by lazy { activityInfo?.let { Ref.field(it, "activity") } }
    private val fService by lazy { serviceInfo?.let { Ref.field(it, "service") } }
    private val component by lazy { type("Component") }
    private val fOwner by lazy { component?.let { Ref.field(it, "owner") } }
    private val fClassName by lazy { component?.let { Ref.field(it, "className") } }
    private val pkg by lazy { type("Package") }
    private val fReceivers by lazy { pkg?.let { Ref.field(it, "receivers") } }
    private val fAppInfo by lazy { pkg?.let { Ref.field(it, "applicationInfo") } }

    fun isActivityInfo(filter: Any) = activityInfo?.isInstance(filter) == true
    fun isServiceInfo(filter: Any) = serviceInfo?.isInstance(filter) == true
    fun activity(filter: Any): Any? = fActivity?.get(filter)
    fun service(filter: Any): Any? = fService?.get(filter)
    fun owner(component: Any?): Any? = component?.let { fOwner?.get(it) }
    fun className(component: Any?) = component?.let { fClassName?.get(it) as? String }
    fun receivers(owner: Any?) = owner?.let { fReceivers?.get(it) as? List<*> }
    fun packageName(owner: Any?) = owner?.let { (fAppInfo?.get(it) as? ApplicationInfo)?.packageName }
}

/** Packages with activities in the focused / fullscreen / docked stacks (Q/R) or root tasks (S+). */
internal object Tasks {
    private const val FULLSCREEN_WORKSPACE_STACK_ID = 1
    private const val DOCKED_STACK_ID = 3
    private const val WINDOWING_MODE_FULLSCREEN = 1
    private const val WINDOWING_MODE_SPLIT_SCREEN_PRIMARY = 3
    private const val WINDOWING_MODE_SPLIT_SCREEN_SECONDARY = 4
    private const val ACTIVITY_TYPE_UNDEFINED = 0
    private val TWO_INTS: Array<Class<*>> = arrayOf(Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
    private val ONE_INT: Array<Class<*>> = arrayOf(Int::class.javaPrimitiveType!!)

    fun currentPackages(): Set<String> {
        val atm = Hidden.service("activity_task") ?: return emptySet()
        val out = LinkedHashSet<String>()
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            val supervisor = Ref.get(atm, "mStackSupervisor")
            val display = Ref.get(supervisor, "mTopResumedActivity")?.let { Ref.call(it, "getDisplay") }
                ?: Ref.call(Ref.get(supervisor, "mRootActivityContainer"), "getDefaultDisplay")
            val focused = Ref.call(display, "getFocusedStack")
            addQ(out, focused, false)
            for (id in intArrayOf(FULLSCREEN_WORKSPACE_STACK_ID, DOCKED_STACK_ID)) {
                Ref.call(display, "getStack", id)?.takeIf { it !== focused }?.let { addQ(out, it, true) }
            }
        } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.R) {
            val area = Ref.call(Ref.get(atm, "mRootWindowContainer"), "getDefaultTaskDisplayArea")
            val focused = Ref.call(area, "getFocusedStack")
            addR(out, focused)
            for (id in intArrayOf(FULLSCREEN_WORKSPACE_STACK_ID, DOCKED_STACK_ID)) {
                Ref.call(area, "getStack", id)?.takeIf { it !== focused }?.let { addR(out, it) }
            }
        } else {
            // Android 12 (S) and later: ActivityStack was merged into Task.
            val area = Ref.call(Ref.get(atm, "mRootWindowContainer"), "getDefaultTaskDisplayArea")
            val focused = Ref.call(area, "getFocusedRootTask")
            addS(out, focused)
            for (mode in intArrayOf(
                WINDOWING_MODE_FULLSCREEN,
                WINDOWING_MODE_SPLIT_SCREEN_PRIMARY,
                WINDOWING_MODE_SPLIT_SCREEN_SECONDARY,
            )) {
                Ref.callExact(area, "getRootTask", TWO_INTS, mode, ACTIVITY_TYPE_UNDEFINED)
                    ?.takeIf { it !== focused }
                    ?.let { addS(out, it) }
            }
        }
        L.d("current packages: $out")
        return out
    }

    private fun addQ(out: MutableSet<String>, stack: Any?, checkVisible: Boolean) {
        (Ref.get(stack, "mTaskHistory") as? List<*>)?.toList()?.forEach { task ->
            (Ref.get(task, "mActivities") as? List<*>)?.toList()?.forEach { r ->
                val pkg = ActivityRecords.packageName(r) ?: return@forEach
                if (!checkVisible || !invisible(stack, r)) out += pkg
            }
        }
    }

    private fun invisible(stack: Any?, record: Any?) =
        (Ref.call(stack, "getVisibility", record) as? Int).let { it != null && it != 0 }

    private fun addR(out: MutableSet<String>, stack: Any?) {
        val count = Ref.call(stack, "getChildCount") as? Int ?: return
        for (i in 0 until count) {
            val task = Ref.callExact(stack, "getChildAt", ONE_INT, i)
            val activities = when {
                ActivityRecords.isRecord(task) -> Ref.get(Ref.get(task, "app"), "mActivities")
                ActivityRecords.isStack(task) -> Ref.get(Ref.get(task, "mRootProcess"), "mActivities")
                else -> null
            } as? List<*>
            activities?.toList()?.forEach { r -> ActivityRecords.packageName(r)?.let(out::add) }
        }
    }

    private fun addS(out: MutableSet<String>, container: Any?, depth: Int = 0) {
        if (container == null || depth > 8) return
        if (ActivityRecords.isRecord(container)) {
            ActivityRecords.packageName(container)?.let(out::add)
            val activities = Ref.get(Ref.get(container, "app"), "mActivities") as? List<*>
            activities?.toList()?.forEach { r -> ActivityRecords.packageName(r)?.let(out::add) }
            return
        }
        if (ActivityRecords.isTask(container)) {
            val activities = Ref.get(Ref.get(container, "mRootProcess"), "mActivities") as? List<*>
            activities?.toList()?.forEach { r -> ActivityRecords.packageName(r)?.let(out::add) }
        }
        val count = Ref.call(container, "getChildCount") as? Int ?: return
        for (i in 0 until count) {
            addS(out, Ref.callExact(container, "getChildAt", ONE_INT, i), depth + 1)
        }
    }
}

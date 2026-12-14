package me.piebridge.prevent.framework

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.SearchManager
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SyncAdapterType
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Environment
import android.os.Process
import android.util.Base64
import me.piebridge.prevent.BuildConfig
import me.piebridge.prevent.common.Configuration
import me.piebridge.prevent.common.FileUtils
import me.piebridge.prevent.common.L
import me.piebridge.prevent.common.PreventIntent
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.lang.reflect.Method
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal const val NO_MATCH = IntentFilter.NO_MATCH_ACTION

/** Components that may start even when their package is prevented. */
internal object SafeActions {
    private const val SYNC_ADAPTER = "android.content.SyncAdapter"
    private const val ACCOUNT_AUTHENTICATOR = "android.accounts.AccountAuthenticator"
    private val SAFE_PACKAGE_ACTIONS = mapOf(
        "com.eg.android.AlipayGphone" to listOf("com.eg.android.AlipayGphone.IAlixPay"),
        "com.android.vending" to listOf("com.android.vending.billing.InAppBillingService.BIND"),
    )
    private val SAFE_CONTENT_PROVIDERS = setOf(ComponentName("com.tencent.mm", "com.tencent.mm.plugin.base.stub.MMPluginProvider"))

    private val syncAdapters = ConcurrentHashMap<String, MutableSet<ComponentName>>()
    private val accountAdapters = ConcurrentHashMap<String, MutableSet<ComponentName>>()
    private val safeActions = ConcurrentHashMap<String, MutableSet<ComponentName>>()
    private val widgets: MutableSet<ComponentName> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var searchWidget: ComponentName? = null

    @Volatile
    private var retrievedSearchWidget = false

    fun onPackageChanged(pkg: String?) {
        pkg ?: return
        syncAdapters.remove(pkg)
        accountAdapters.remove(pkg)
        safeActions.remove(pkg)
    }

    private fun add(map: ConcurrentHashMap<String, MutableSet<ComponentName>>, cn: ComponentName) {
        L.i("add ${cn.flattenToShortString()} as safe component")
        map.getOrPut(cn.packageName) { ConcurrentHashMap.newKeySet() }.add(cn)
    }

    private fun cached(map: Map<String, Set<ComponentName>>, cn: ComponentName) = map[cn.packageName]?.contains(cn) == true

    fun isSafeBroadcast(cn: ComponentName?) = cn != null && cn != searchWidget && cn in widgets

    fun isSyncService(context: Context, cn: ComponentName?, sender: String?) = cn != null &&
        (SystemHook.isFramework(sender) && cached(syncAdapters, cn) || isAdapter(context, cn, SYNC_ADAPTER, syncAdapters))

    fun isAccountService(context: Context, cn: ComponentName?, sender: String?) = cn != null &&
        (SystemHook.isFramework(sender) && cached(accountAdapters, cn) || isAdapter(context, cn, ACCOUNT_AUTHENTICATOR, accountAdapters))

    private fun isAdapter(context: Context, cn: ComponentName, action: String, cache: ConcurrentHashMap<String, MutableSet<ComponentName>>): Boolean {
        L.v("check $action for service: ${cn.flattenToShortString()}")
        return isActionService(context, cn, action).also { if (it) add(cache, cn) }
    }

    private fun isActionService(context: Context, cn: ComponentName, action: String) =
        context.packageManager.queryIntentServices(Intent(action).setPackage(cn.packageName), 0)
            .any { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) == cn }

    fun isSafeAction(action: String?) = when {
        action == null -> false
        action == AppWidgetManager.ACTION_APPWIDGET_UPDATE -> true
        else -> !action.startsWith("android.intent.action") && !Hidden.isProtectedBroadcast(action)
    }

    fun isSafeAction(pkg: String, action: String?) = SAFE_PACKAGE_ACTIONS[pkg]?.contains(action) == true

    fun updateWidget(cn: ComponentName?, added: Boolean) {
        cn ?: return
        if (added) {
            L.i("add widget ${cn.flattenToShortString()}")
            widgets += cn
        } else {
            L.i("remove widget ${cn.flattenToShortString()}")
            widgets -= cn
        }
        val context = SystemHook.context
        if (!retrievedSearchWidget && context != null) {
            searchWidget = searchWidgetProvider(context)
            L.i("search widget: $searchWidget")
            retrievedSearchWidget = true
        }
    }

    fun cannotPrevent(context: Context, cn: ComponentName): Boolean {
        if (cached(safeActions, cn)) return true
        val actions = SAFE_PACKAGE_ACTIONS[cn.packageName] ?: return false
        return actions.any { isActionService(context, cn, it) }.also { if (it) add(safeActions, cn) }
    }

    fun isUnsafeService(cn: ComponentName) = Hidden.serviceInfo(cn)?.permission
        .let { it == JobService.PERMISSION_BIND || it == Manifest.permission.BIND_VOICE_INTERACTION }

    fun isSafeService(cn: ComponentName) = Hidden.serviceInfo(cn)?.permission == Manifest.permission.BIND_NFC_SERVICE

    fun isSafeContentProvider(cn: ComponentName?) =
        cn == null || cn in SAFE_CONTENT_PROVIDERS || SystemHook.isSystemPackage(cn.packageName.removePrefix("{"))

    @Suppress("DEPRECATION")
    private fun searchWidgetProvider(context: Context): ComponentName? {
        val activity = try {
            context.getSystemService(SearchManager::class.java)?.globalSearchActivity
        } catch (e: RuntimeException) {
            L.e("cannot get search activity", e)
            null
        } ?: return null
        return AppWidgetManager.getInstance(context).installedProviders.orEmpty().firstOrNull {
            it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_SEARCHBOX != 0 && it.provider?.packageName == activity.packageName
        }?.provider
    }
}

internal object Accounts {
    private const val NS = "http://schemas.android.com/apk/res/android"

    @Volatile
    private var accounts: Array<Account> = emptyArray()

    fun fetch(context: Context) {
        try {
            accounts = AccountManager.get(context).accounts
            L.i("found accounts: ${accounts.size}")
        } catch (e: RuntimeException) {
            L.e("cannot find system's account", e)
        }
    }

    fun isComponentSyncable(context: Context, cn: ComponentName): Boolean {
        val name = cn.flattenToShortString()
        L.d("check sync for $name")
        val type = syncAdapter(context, cn) ?: run {
            L.w("cannot find sync adapter for $name")
            return false
        }
        val syncable = type.isUserVisible && accounts.any {
            it.type == type.accountType && ContentResolver.getSyncAutomatically(it, type.authority) &&
                ContentResolver.getIsSyncable(it, type.authority) > 0
        }
        L.d(if (syncable) "$name is syncable, account type: ${type.accountType}, authority: ${type.authority}" else "$name isn't syncable")
        return syncable
    }

    private fun syncAdapter(context: Context, cn: ComponentName): SyncAdapterType? = try {
        val pm = context.packageManager
        val si = pm.getServiceInfo(cn, PackageManager.GET_META_DATA)
        val res = pm.getResourcesForApplication(si.packageName)
        si.loadXmlMetaData(pm, "android.content.SyncAdapter")?.use { parser ->
            var type = parser.next()
            while (type != XmlPullParser.END_DOCUMENT) {
                if (type == XmlPullParser.START_TAG && parser.name == "sync-adapter") return parse(res, cn, parser)
                type = parser.next()
            }
            null
        }
    } catch (e: Exception) {
        L.d("cannot parse ${cn.flattenToShortString()}", e)
        null
    }

    private fun parse(res: Resources, cn: ComponentName, parser: XmlResourceParser): SyncAdapterType? {
        fun value(name: String, default: String): String {
            val v = parser.getAttributeValue(NS, name) ?: return default
            val id = v.removePrefix("@")
            if (v.startsWith("@") && id.isNotEmpty() && id.all(Char::isDigit)) {
                runCatching { return res.getString(id.toInt()) }
            }
            return v
        }
        val authority = value("contentAuthority", "")
        val accountType = value("accountType", "")
        val userVisible = value("userVisible", "true").toBoolean()
        val supportsUploading = value("supportsUploading", "true").toBoolean()
        L.v("${cn.flattenToShortString()}, accountType: $accountType, contentAuthority: $authority, userVisible: $userVisible, supportsUploading: $supportsUploading")
        if (authority.isEmpty() || accountType.isEmpty()) return null
        return SyncAdapterType(authority, accountType, userVisible, supportsUploading)
    }
}

/** Keeps ordinary notifications of force-stopped apps, removing only sticky ones. */
internal object Nms {
    private const val NMS = "com.android.server.NotificationManagerService$"
    private const val NMS_21 = "com.android.server.notification.NotificationManagerService$"
    private const val REASON_PACKAGE_CHANGED = 5
    private val REMOVE_FLAGS = intArrayOf(Notification.FLAG_FOREGROUND_SERVICE, Notification.FLAG_NO_CLEAR, Notification.FLAG_ONGOING_EVENT)

    private val keep: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "PreventNotification") }

    @Volatile
    private var success: Boolean? = null

    @Volatile
    private var filter: Any? = null

    private val cancelAll: Pair<Any, Method>? by lazy {
        L.d("init NotificationManagerServiceUtils")
        val binder = Hidden.service(Context.NOTIFICATION_SERVICE) ?: return@lazy null
        val nms = (if ('$' in binder.javaClass.name) Hidden.outer(binder) else binder) ?: return@lazy null
        generateSequence<Class<*>>(nms.javaClass) { it.superclass }
            .firstNotNullOfOrNull { c -> c.declaredMethods.firstOrNull { it.name == "cancelAllNotificationsInt" } }
            ?.let { it.isAccessible = true; L.d("find cancelAllNotificationsInt: $it"); nms to it }
            .also { if (it == null) L.d("cannot find cancelAllNotificationsInt in $nms") }
    }

    fun keepNotification(pkg: String) {
        keep += pkg
    }

    fun canHook(filter: Any, data: Uri?, action: String?): Boolean {
        val pkg = data?.schemeSpecificPart ?: return false
        return isNmsFilter(filter, action) && keep.remove(pkg)
    }

    private fun isNmsFilter(filter: Any, action: String?): Boolean {
        if (action != Intent.ACTION_PACKAGE_RESTARTED) return false
        this.filter?.let { return it == filter }
        val name = BroadcastFilters.receiverName(filter) ?: return false
        return (name.startsWith(NMS) || name.startsWith(NMS_21)).also { if (it) this.filter = filter }
    }

    fun hook(data: Uri, prevents: Map<String, Boolean>): Int? {
        val pkg = data.schemeSpecificPart
        return if (cancelAll != null && pkg != null && prevents.containsKey(pkg) && cancelSticky(pkg)) NO_MATCH else null
    }

    private fun cancelSticky(pkg: String): Boolean {
        if (success == false) return false
        val future = executor.submit<Boolean> { cancelStickyBlocking(pkg) }
        if (success == true) return true
        try {
            success = future.get(1, TimeUnit.SECONDS)
        } catch (e: Exception) {
            L.d("cannot cancelStickyNotification", e)
        }
        return success == true
    }

    private fun cancelStickyBlocking(pkg: String): Boolean {
        val (nms, method) = cancelAll ?: return false
        val uid = Process.myUid()
        val pid = Process.myPid()
        L.v("cancel sticky notification: $pkg")
        return try {
            for (flag in REMOVE_FLAGS) when (method.parameterTypes.size) {
                4 -> method.invoke(nms, pkg, flag, 0, true)
                5 -> method.invoke(nms, pkg, flag, 0, true, 0)
                9 -> method.invoke(nms, uid, pid, pkg, flag, 0, true, 0, REASON_PACKAGE_CHANGED, null)
                10 -> method.invoke(nms, uid, pid, pkg, null, flag, 0, true, 0, REASON_PACKAGE_CHANGED, null)
            }
            true
        } catch (e: Exception) {
            L.d("cannot invoke cancelAllNotificationsInt", e)
            false
        }
    }
}

internal object Res {
    private fun id(res: Resources, name: String) = res.getIdentifier(name, "string", BuildConfig.APPLICATION_ID)
    fun string(res: Resources, name: String) = id(res, name).let { if (it != 0) res.getString(it) else "($name)" }
    fun format(res: Resources, name: String, n: Int) = id(res, name).let { if (it != 0) res.getString(it, n) else "($name, $n)" }
}

/** Prevent list and configuration files, kept in the data dir of the "android" package (/data/system). */
internal object PreventList {
    private const val LIST = "me.piebridge.prevent.list"
    private const val CONF = "me.piebridge.prevent.conf"

    private fun file(context: Context, name: String): File {
        val dir = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).applicationInfo?.dataDir }.getOrNull()
            ?: (Environment.getDataDirectory().path + "/system/")
        return File(dir, name).also { if (it.isDirectory) it.deleteRecursively() }
    }

    @Synchronized
    fun save(context: Context, packages: Set<String>, force: Boolean) {
        val f = file(context, LIST)
        if (force || f.isFile) {
            FileUtils.save(f.absolutePath, TreeSet(packages))
            L.i("update prevents: ${packages.size}")
        }
    }

    @Synchronized
    fun saveConfiguration(context: Context, force: Boolean) {
        val f = file(context, CONF)
        if (force || f.isFile) FileUtils.save(f.absolutePath, Configuration.snapshot())
    }

    fun canLoad(context: Context) = file(context, LIST).let { it.isFile && it.canRead() }

    fun load(context: Context) = FileUtils.load(file(context, LIST))

    fun onRemoved(context: Context) {
        file(context, LIST).delete()
        file(context, CONF).delete()
        Logcat.deleteBootLog()
    }

    fun loadConfiguration(context: Context) {
        val f = file(context, CONF)
        if (!f.isFile || !f.canRead()) return
        val bundle = Bundle()
        runCatching {
            f.forEachLine { line ->
                if (line.startsWith("#") || '=' !in line) return@forEachLine
                val key = line.substringBefore('=')
                val value = line.substringAfter('=')
                when (key) {
                    in PreventIntent.KEYS_BOOLEAN -> bundle.putBoolean(key, value.toBoolean())
                    in PreventIntent.KEYS_LONG -> value.toLongOrNull()?.let { bundle.putLong(key, it) } ?: L.w("cannot parse long from $value")
                }
            }
        }.onFailure { L.d("cannot load configuration", it) }
        Configuration.update(bundle)
    }

    fun notifyNotSupported(context: Context) = notify(context, PreventIntent.ACTION_NOT_SUPPORTED, "not_supported")

    fun notifyNoPrevents(context: Context) = notify(context, Intent.ACTION_MAIN, "no_prevents")

    private fun notify(context: Context, action: String, identifier: String) {
        L.d("notify $identifier")
        val open = Intent(action)
            .setComponent(ComponentName(BuildConfig.APPLICATION_ID, BuildConfig.APPLICATION_ID + ".ui.PreventActivity"))
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val pm = context.packageManager
        val res = pm.getResourcesForApplication(BuildConfig.APPLICATION_ID)
        val statIconId = res.getIdentifier("ic_stat_brevent", "drawable", BuildConfig.APPLICATION_ID)
        val appName = Res.string(res, "app_name")
        // "ALERTS" is one of the channels the system package registers (SystemNotificationChannels).
        val builder = Notification.Builder(context, "ALERTS")
            .setAutoCancel(true)
            .setShowWhen(false)
            .setContentTitle(appName)
            .setContentText(Res.string(res, identifier))
            .setContentIntent(activity)
        if (statIconId != 0) {
            builder.setSmallIcon(Icon.createWithResource(BuildConfig.APPLICATION_ID, statIconId))
        } else {
            val fallback = context.resources.getIdentifier("ic_menu_blocked_user", "drawable", context.packageName)
                .takeIf { it != 0 } ?: pm.getApplicationInfo(context.packageName, 0).icon
            builder.setSmallIcon(fallback)
        }
        context.getSystemService(NotificationManager::class.java)?.notify(0, builder.build())
    }
}

/** Logcat dumps written by system_server and streamed to the UI's content provider. */
internal object Logcat {
    private const val CACHE_PREFIX = "/data/system/me.piebridge.prevent.log."
    const val BOOT = PreventIntent.LOGCAT_BOOT
    const val PREVENT = "prevent"
    const val SYSTEM = "system"

    fun dump(prefix: String, filter: String) {
        File(CACHE_PREFIX + prefix).delete()
        val command = "/system/bin/logcat -d -v time -f $CACHE_PREFIX$prefix $filter"
        try {
            L.d("will execute: $command")
            Runtime.getRuntime().exec(command.split(' ').toTypedArray()).waitFor()
            L.d("execute complete: $command")
        } catch (e: Exception) {
            L.e("exec wrong", e)
        }
    }

    fun send(context: Context, prefix: String) {
        val cache = File(CACHE_PREFIX + prefix)
        if (!cache.exists()) {
            if (prefix != BOOT) L.d("not exist: ${cache.absolutePath}")
            return
        }
        L.d("send $prefix log, size: ${cache.length()}")
        try {
            cache.inputStream().buffered().use { sendToUi(context, it, prefix) }
            L.d("send to ui successfully")
        } catch (e: Exception) {
            L.d("cannot send log to ui", e)
        }
        cache.delete()
    }

    private fun sendToUi(context: Context, input: InputStream, prefix: String) {
        val path = prefix + "." + SimpleDateFormat("yyyyMMdd.HH.mm.ss'.txt'", Locale.US).format(Date())
        val buffer = ByteArray(0x4000)
        var offset = 0
        while (true) {
            val length = input.read(buffer)
            if (length == -1) break
            query(context, path, offset, Base64.encodeToString(buffer, 0, length, Base64.URL_SAFE or Base64.NO_WRAP))
            offset += length
        }
    }

    fun completed(context: Context) = query(context, PreventIntent.LOGCAT_COMPLETED, 0, "")

    private fun query(context: Context, path: String, offset: Int, log: String) {
        val uri = PreventIntent.CONTENT_URI.buildUpon()
            .appendQueryParameter("path", path)
            .appendQueryParameter("offset", offset.toString())
            .appendQueryParameter("log", log)
            .build()
        context.contentResolver.query(uri, null, null, null, null)?.close()
    }

    fun deleteBootLog() = File(CACHE_PREFIX + BOOT).delete()
}

internal object Logs {
    private fun strip(action: String) = action.removePrefix(PreventIntent.NAMESPACE)

    fun forceStop(action: String, pkg: String, message: String) = L.d("action: ${strip(action)}, will force stop $pkg $message")

    fun request(action: String, pkg: String?, count: Int) = L.i(buildString {
        append("action: ").append(strip(action))
        if (pkg != null) append(", package: ").append(pkg)
        if (count >= 0) append(", count: ").append(count)
    })

    fun activity(action: String, pkg: String, count: Int) = L.d("action: $action, package: $pkg, count: $count")

    fun startProcess(disallow: Boolean, pkg: String, hostingType: String?, hostingName: ComponentName?, sender: String?) {
        val msg = buildString {
            append(if (disallow) "disallow" else "allow").append(" start ")
            if (hostingType != null) append(hostingType).append(' ')
            append(hostingName?.flattenToShortString() ?: pkg)
            if (sender != null) append(", sender: ").append(sender)
        }
        if (disallow || hostingType == "activity" || pkg == sender) L.d(msg) else L.i(msg)
    }

    fun intentFilter(disallow: Boolean, sender: String?, filter: Any, action: String?, pkg: String, info: Boolean = false) {
        if (!info && !BuildConfig.DEBUG && !disallow) return
        val msg = buildString {
            append(if (disallow) "disallow" else "allow")
            val component = when {
                Parser.isActivityInfo(filter) -> " broadcast " to Parser.activity(filter)
                Parser.isServiceInfo(filter) -> " service " to Parser.service(filter)
                else -> null
            }
            if (component != null) {
                append(component.first).append(ComponentName(pkg, Parser.className(component.second) ?: "?").flattenToShortString())
            } else {
                append(", package: ").append(pkg).append(", filter: ").append(filter)
            }
            if (sender != null) append(", sender: ").append(sender)
            if (BuildConfig.DEBUG) {
                append(", action: ").append(action?.let { strip(it) }).append(", filter: ").append(filter)
                append(", callingUid: ").append(Binder.getCallingUid()).append(", callingPid: ").append(Binder.getCallingPid())
            }
        }
        if (info) L.i(msg) else L.v(msg)
    }
}

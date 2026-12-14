package me.piebridge.prevent.framework

import android.accounts.AccountManager
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Process
import android.provider.Settings
import me.piebridge.prevent.BuildConfig
import me.piebridge.prevent.common.Configuration
import me.piebridge.prevent.common.L
import me.piebridge.prevent.common.PackageUtils
import java.util.concurrent.ConcurrentHashMap

/** Decides whether ActivityManagerService may start a process for a prevented package. */
internal object AmsHook {
    private val prevents get() = SystemHook.prevents
    private val settingsPackages: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val importantSystemPackages: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun hookStartProcessLocked(context: Context?, info: ApplicationInfo?, hostingType: String?, hostingName: ComponentName?, sender: String?): Boolean {
        val pkg = info?.packageName ?: return true
        if (SystemHook.context == null && context != null) SystemHook.init(context)
        if (BuildConfig.DEBUG) {
            L.v("startProcessLocked, ${hostingName?.let { "hostingName: " + it.flattenToShortString() } ?: "packageName: $pkg"}, hostingType: $hostingType, sender: $sender")
        }
        if (SystemHook.context == null) {
            L.e("prevent list shouldn't be null")
            return true
        }
        var blocked = prevents[pkg] == true
        if (hostingType == "activity") {
            SystemHook.cancelCheck(pkg)
            if (blocked) { // never block activity
                prevents[pkg] = false
                blocked = false
            }
            Logs.startProcess(false, pkg, hostingType, hostingName, sender)
        }
        return !blocked || hookDependency(hostingName, hostingType, pkg, sender)
    }

    private fun hookDependency(hostingName: ComponentName?, hostingType: String?, pkg: String, sender: String?): Boolean {
        if (pkg == sender) {
            Logs.startProcess(false, pkg, "$hostingType(self)", hostingName, sender)
            return true
        }
        when (hostingType) {
            "broadcast" -> return allowIf(SafeActions.isSafeBroadcast(hostingName), pkg, "broadcast", hostingName, sender, "(safe)", false)
            "service" -> return hookService(hostingName, "service", pkg, sender)
            "content provider" -> if (!SafeActions.isSafeContentProvider(hostingName)) {
                Logs.startProcess(true, pkg, hostingType, hostingName, sender)
                return false
            }
        }
        SystemHook.checkRunningServices(pkg, false)
        Logs.startProcess(false, pkg, "$hostingType(should safe)", hostingName, sender)
        return true
    }

    /** Logs the decision; when allowed, schedules a service check (with force stop if [forceStop]). */
    private fun allowIf(allow: Boolean, pkg: String, hostingType: String, hostingName: ComponentName?, sender: String?, tag: String, forceStop: Boolean): Boolean {
        if (allow) {
            SystemHook.checkRunningServices(pkg, forceStop)
            Logs.startProcess(false, pkg, hostingType + tag, hostingName, sender)
        } else {
            Logs.startProcess(true, pkg, hostingType + if (tag == "(safe)") "" else tag, hostingName, sender)
        }
        return allow
    }

    private fun hookService(hostingName: ComponentName?, hostingType: String, pkg: String, sender: String?): Boolean {
        val context = SystemHook.context!!
        if (SafeActions.isSyncService(context, hostingName, sender)) {
            val allow = ContentResolver.getMasterSyncAutomatically() && Accounts.isComponentSyncable(context, hostingName!!)
            if (allow) allowSafeService(pkg)
            return allowIf(allow, pkg, hostingType, hostingName, sender, "(sync)", true)
        }
        if (SafeActions.isAccountService(context, hostingName, sender)) {
            val current = SystemHook.currentPackage
            L.d("account authenticator, current package: $current, ${hostingName?.flattenToShortString()}")
            if (settingsPackages.isEmpty()) retrieveSettingsPackages(context.packageManager)
            val allow = current in settingsPackages
            if (allow) allowSafeService(pkg)
            return allowIf(allow, pkg, hostingType, hostingName, sender, "(account)", true)
        }
        return allowIf(cannotPrevent(sender, pkg, hostingName), pkg, hostingType, hostingName, sender, "", true)
    }

    private fun cannotPrevent(sender: String?, pkg: String, cn: ComponentName?): Boolean = when {
        cn != null && SafeActions.isUnsafeService(cn) -> false
        cn != null && (SafeActions.isSafeService(cn) || SafeActions.cannotPrevent(SystemHook.context!!, cn)) -> true
        sender == null -> Configuration.allowEmptySender
        else -> cannotPrevent(sender, pkg)
    }

    private fun retrieveSettingsPackages(pm: PackageManager) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", BuildConfig.APPLICATION_ID, null))
        for (ri in pm.queryIntentActivities(intent, 0)) {
            val name = ri.activityInfo.packageName
            if (SystemHook.isSystemPackage(name)) {
                L.d("add $name as settings")
                settingsPackages += name
            }
        }
    }

    private fun cannotPrevent(sender: String, pkg: String): Boolean = when {
        SystemHook.isFramework(pkg) -> true
        sender.isNotEmpty() && sender.all(Char::isDigit) -> sender.toIntOrNull()?.let { it < PackageUtils.FIRST_APPLICATION_UID } ?: false
        // the sender cannot be prevented, has no launcher, or is running and calls a system package
        else -> cannotPrevent(sender) ||
            SystemHook.context!!.packageManager.getLaunchIntentForPackage(sender) == null ||
            (SystemHook.isSystemPackage(pkg) && SystemHook.hasRunningActivity(sender))
    }

    fun cannotPrevent(pkg: String): Boolean {
        if (pkg in importantSystemPackages) return true
        val pm = SystemHook.context?.packageManager ?: return false
        return try {
            val info = pm.getApplicationInfo(pkg, 0)
            (!PackageUtils.canPrevent(pm, info)).also { if (it && PackageUtils.isSystemPackage(info.flags)) importantSystemPackages += pkg }
        } catch (e: PackageManager.NameNotFoundException) {
            L.d("cannot find package: $pkg", e)
            false
        }
    }

    private fun allowSafeService(pkg: String) {
        if (prevents[pkg] == true) {
            L.i("allow $pkg for next service/broadcast")
            prevents[pkg] = false
            SystemHook.restoreLater(pkg)
        }
    }

    fun onCleanUpRemovedTask(pkg: String?) {
        val context = SystemHook.context ?: return
        pkg ?: return
        if (PackageUtils.isInputMethod(context, pkg)) {
            L.i("$pkg is input method so will not be cleaned")
            return
        }
        if (prevents.containsKey(pkg)) {
            prevents[pkg] = true
            SystemHook.execute {
                if (prevents[pkg] == true) {
                    Logs.forceStop("removeTask", pkg, "")
                    SystemHook.forceStopPackage(pkg, true)
                }
            }
        }
    }
}

/** Filters receivers and services out of intent resolution for prevented packages. */
internal object IntentFilterHook {
    private val prevents get() = SystemHook.prevents

    fun canHook(result: Int) = result >= 0 && SystemHook.isSystemProcess && SystemHook.context != null

    /** Returns a replacement match result, or null to keep the original one. */
    fun hook(filter: Any, sender: String?, action: String?, data: Uri?): Int? = when {
        Parser.isActivityInfo(filter) -> hookReceiver(filter, sender, action)
        Parser.isServiceInfo(filter) -> hookService(filter, sender, action)
        BroadcastFilters.isBroadcastFilter(filter) -> hookBroadcastFilter(filter, action, data)
        else -> null
    }

    private fun hookBroadcastFilter(filter: Any, action: String?, data: Uri?): Int? {
        if (data != null && Nms.canHook(filter, data, action)) return Nms.hook(data, prevents)
        if (action == Intent.ACTION_CLOSE_SYSTEM_DIALOGS) {
            val pkg = BroadcastFilters.packageName(filter)
            if (pkg != null && prevents.containsKey(pkg)) {
                Logs.intentFilter(true, "(ignore)", filter, action, pkg)
                return NO_MATCH
            }
        }
        return null
    }

    private fun isSystemSender(sender: String?) = (sender == null || sender == "android") && Binder.getCallingUid() == Process.SYSTEM_UID

    private fun cannotPrevent(pkg: String, sender: String?) =
        prevents[pkg] != true || pkg == sender || (SystemHook.isSystemPackage(pkg) && SystemHook.hasRunningActivity(sender))

    /** Activity intent infos: only receivers are blocked, activities never. */
    private fun hookReceiver(filter: Any, sender: String?, action: String?): Int? {
        val activity = Parser.activity(filter)
        val owner = Parser.owner(activity)
        if (Parser.receivers(owner)?.contains(activity) != true) return null
        val pkg = Parser.packageName(owner) ?: return null
        if (cannotPrevent(pkg, sender) || (isSystemSender(sender) && SafeActions.isSafeAction(action))) {
            Logs.intentFilter(false, sender, filter, action, pkg)
            return null
        }
        Logs.intentFilter(true, sender, filter, action, pkg)
        return NO_MATCH
    }

    private fun isSafeServiceAction(action: String?) = action != null &&
        (action == "android.content.SyncAdapter" || action == AccountManager.ACTION_AUTHENTICATOR_INTENT || action.startsWith("android.nfc.cardemulation"))

    private fun hookService(filter: Any, sender: String?, action: String?): Int? {
        val pkg = Parser.packageName(Parser.owner(Parser.service(filter))) ?: return null
        if (cannotPrevent(pkg, sender) || isSafeServiceAction(action) || SafeActions.isSafeAction(pkg, action)) {
            Logs.intentFilter(false, sender, filter, action, pkg)
            return null
        }
        if (!SystemHook.isSystemPackage(pkg) && !isSystemSender(sender)) {
            Logs.intentFilter(true, sender, filter, action, pkg, info = true)
            return NO_MATCH
        }
        Logs.intentFilter(false, sender, filter, action, pkg)
        return null
    }
}

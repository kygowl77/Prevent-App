package me.piebridge.prevent.framework

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import com.android.server.am.PreventRunningHook
import me.piebridge.prevent.BuildConfig
import me.piebridge.prevent.common.L

/**
 * Entry point loaded by the patched services.jar via DexClassLoader:
 * `me.piebridge.prevent.framework.PreventRunning`. Every callback runs inside system_server,
 * so nothing may throw out of here.
 */
class PreventRunning : PreventRunningHook {
    private val sender = ThreadLocal<String?>()

    init {
        L.i("prevent running ${BuildConfig.VERSION_NAME}")
        // Prefer the ClassLoader that loaded PreventRunningHook (services.jar's PathClassLoader),
        // since Thread.currentThread().contextClassLoader may be BootClassLoader on Binder threads.
        SystemHook.classLoader = PreventRunningHook::class.java.classLoader
            ?: PreventRunning::class.java.classLoader?.parent
            ?: Thread.currentThread().contextClassLoader
        SystemHook.logExecutor.execute { Logcat.dump(Logcat.BOOT, "*:v") }
    }

    private inline fun <T> guard(fallback: T, block: () -> T): T =
        if (!SystemHook.supported) {
            fallback
        } else {
            try {
                block()
            } catch (t: Throwable) {
                L.e("prevent hook failed", t)
                fallback
            }
        }

    override fun setSender(sender: String?) = guard(Unit) { this.sender.set(sender) }

    override fun onBroadcastIntent(intent: Intent?) = guard(Unit) {
        when (intent?.action) {
            AppWidgetManager.ACTION_APPWIDGET_ENABLED -> SafeActions.updateWidget(intent.component, true)
            AppWidgetManager.ACTION_APPWIDGET_DISABLED -> SafeActions.updateWidget(intent.component, false)
            else -> {}
        }
    }

    override fun onCleanUpRemovedTask(packageName: String?) = guard(Unit) { AmsHook.onCleanUpRemovedTask(packageName) }

    override fun onStartHomeActivity(packageName: String?) = guard(Unit) { SystemHook.onStartHomeActivity(packageName) }

    override fun onMoveActivityTaskToBack(packageName: String?) = guard(Unit) { SystemHook.onMoveActivityToBack(packageName) }

    override fun onAppDied(processRecord: Any?) = guard(Unit) { SystemHook.onAppDied(processRecord) }

    override fun onLaunchActivity(activityRecord: Any?) = guard(Unit) { SystemHook.onLaunchActivity(activityRecord) }

    override fun onResumeActivity(activityRecord: Any?) = guard(Unit) { SystemHook.onResumeActivity(activityRecord) }

    override fun onUserLeavingActivity(activityRecord: Any?) = guard(Unit) { SystemHook.onUserLeavingActivity(activityRecord) }

    override fun onDestroyActivity(activityRecord: Any?) = guard(Unit) { SystemHook.onDestroyActivity(activityRecord) }

    override fun onActivityRequestAudioFocus(uid: Int, pid: Int, clientId: String?, packageName: String?) =
        guard(Unit) { SystemHook.onRequestAudioFocus(clientId, packageName) }

    override fun onActivityAbandonAudioFocus(uid: Int, pid: Int, clientId: String?) = guard(Unit) { SystemHook.onAudioFocusGone(clientId) }

    override fun onActivityLostAudioFocusOnDeath(clientId: String?) = guard(Unit) { SystemHook.onAudioFocusGone(clientId) }

    override fun onActivityEstablishVpnConnection(packageName: String?) = guard(Unit) { SystemHook.onEstablishVpn(packageName) }

    override fun onVpnConnectionDisconnected() = guard(Unit) { SystemHook.onVpnDisconnected() }

    override fun isExcludingStopped(action: String?) = guard(true) { !SafeActions.isSafeAction(action) }

    override fun hookStartProcessLocked(context: Context?, info: ApplicationInfo?, hostingType: String?, hostingName: ComponentName?) =
        guard(true) { AmsHook.hookStartProcessLocked(context, info, hostingType, hostingName, sender.get()) }

    override fun match(match: Int, filter: Any?, action: String?, type: String?, scheme: String?, data: Uri?, categories: MutableSet<String>?): Int =
        guard(match) {
            if (filter != null && IntentFilterHook.canHook(match)) IntentFilterHook.hook(filter, sender.get(), action, data) ?: match else match
        }

    override fun setVersion(version: Int) {
        L.d("bridge version: $version")
        SystemHook.version = version
    }

    override fun setMethod(method: String?) {
        L.d("bridge method: $method")
        SystemHook.method = method
    }

    override fun hookBindService(service: Intent?) = true

    override fun hookStartService(service: Intent?) = true
}

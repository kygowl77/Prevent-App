package me.piebridge.prevent.common

import android.net.Uri

/** Protocol shared by the UI and the framework part. Values must not change. */
object PreventIntent {
    const val NAMESPACE = "me.piebridge.prevent."

    const val ACTION_GET_PACKAGES = NAMESPACE + "GET_PACKAGES"
    const val ACTION_GET_PROCESSES = NAMESPACE + "GET_PROCESSES"
    const val ACTION_GET_INFO = NAMESPACE + "GET_INFO"
    const val ACTION_UPDATE_PREVENT = NAMESPACE + "UPDATE_PREVENT"
    const val ACTION_SYSTEM_LOG = NAMESPACE + "SYSTEM_LOG"
    const val ACTION_UPDATE_CONFIGURATION = NAMESPACE + "UPDATE_CONFIGURATION"
    const val ACTION_SOFT_REBOOT = NAMESPACE + "SOFT_REBOOT"
    const val ACTION_REBOOT = NAMESPACE + "REBOOT"
    const val ACTION_NOT_SUPPORTED = NAMESPACE + "NOT_SUPPORTED"

    const val EXTRA_PACKAGES = NAMESPACE + "PACKAGES"
    const val EXTRA_PREVENT = NAMESPACE + "PREVENT"
    const val EXTRA_CONFIGURATION = NAMESPACE + "CONFIGURATION"

    const val SCHEME = "prevent"
    const val PERMISSION_MANAGER = "me.piebridge.prevent.permission.MANAGER"
    const val PERMISSION_SYSTEM = "android.permission.SHUTDOWN"

    const val KEY_FORCE_STOP_TIMEOUT = "force_stop_timeout"
    const val KEY_DESTROY_PROCESSES = "destroy_processes"
    const val KEY_BACKUP_PREVENT_LIST = "backup_prevent_list"
    const val KEY_LOCK_SYNC_SETTINGS = "lock_sync_settings"
    const val KEY_AUTO_PREVENT = "auto_prevent"
    const val KEY_STOP_SIGNATURE_APPS = "stop_signature_apps"
    const val KEY_USE_APP_STANDBY = "use_app_standby"
    const val KEY_ALLOW_EMPTY_SENDER = "allow_empty_sender"
    const val KEY_PREVENT_LIST = "prevent_list"
    const val KEY_OPTIMIZE_AUDIO = "optimize_audio"
    const val KEY_OPTIMIZE_VPN = "optimize_vpn"

    val KEYS_LONG = arrayOf(KEY_FORCE_STOP_TIMEOUT)

    /** Boolean keys with their defaults, in the order the UI shows them. */
    val KEYS_BOOLEAN = linkedMapOf(
        KEY_DESTROY_PROCESSES to false,
        KEY_LOCK_SYNC_SETTINGS to false,
        KEY_AUTO_PREVENT to true,
        KEY_ALLOW_EMPTY_SENDER to true,
        KEY_STOP_SIGNATURE_APPS to true,
        KEY_OPTIMIZE_AUDIO to false,
        KEY_OPTIMIZE_VPN to false,
        KEY_USE_APP_STANDBY to false,
    )

    val CONTENT_URI: Uri = Uri.parse("content://me.piebridge.prevent.provider")
    const val LOGCAT_BOOT = "boot"
    const val LOGCAT_COMPLETED = "completed"
}

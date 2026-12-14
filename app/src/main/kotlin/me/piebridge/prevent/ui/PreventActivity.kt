package me.piebridge.prevent.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import me.piebridge.prevent.common.PackageUtils
import me.piebridge.prevent.common.PreventIntent

class PreventActivity : ComponentActivity() {
    private val model by lazy { Model(applicationContext, lifecycleScope) }
    private var started = false

    private val restarted = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            PackageUtils.packageName(intent)?.let(model::onPackageRestarted)
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        ThemeSettings.nightOverride(base)?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val reportBug = savedInstanceState == null && intent?.action == PreventIntent.ACTION_NOT_SUPPORTED
        setContent { PreventApp(model, reportBug) }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(Intent.ACTION_PACKAGE_RESTARTED).apply { addDataScheme("package") }
        ContextCompat.registerReceiver(this, restarted, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        model.refresh(initial = !started, quiet = started)
        started = true
    }

    override fun onStop() {
        unregisterReceiver(restarted)
        super.onStop()
    }
}

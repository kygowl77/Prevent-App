package me.piebridge.prevent.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.piebridge.prevent.BuildConfig
import me.piebridge.prevent.R
import me.piebridge.prevent.common.PreventIntent
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** system_server streams logcat dumps here, base64 encoded in the query string. */
class PreventProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val log = uri.getQueryParameter("log") ?: return null
        val dir = context?.externalCacheDir ?: return null
        val path = File(uri.getQueryParameter("path") ?: "logcat.log").name
        if (path.startsWith(PreventIntent.LOGCAT_BOOT) && uri.getQueryParameter("offset") == "0") {
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
        runCatching { File(dir, path).appendBytes(Base64.decode(log, Base64.URL_SAFE or Base64.NO_WRAP)) }
            .onFailure { uiLog("cannot save log", it) }
        return null
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

/** Collects logs (from system_server when [fromSystem]) into a zip and opens the share sheet. */
internal suspend fun reportBug(context: Context, fromSystem: Boolean) {
    val cache = context.externalCacheDir ?: return
    val dir = context.getExternalFilesDir(null) ?: return
    if (fromSystem) {
        cache.listFiles()?.filterNot { it.name.startsWith(PreventIntent.LOGCAT_BOOT) }?.forEach { it.delete() }
        context.ask(PreventIntent.ACTION_SYSTEM_LOG)
        withTimeoutOrNull(60_000) { while (!File(cache, PreventIntent.LOGCAT_COMPLETED).exists()) delay(500) }
    }
    val zip = File(dir, "logs-v${BuildConfig.VERSION_NAME}.zip")
    withContext(Dispatchers.IO) {
        ZipOutputStream(zip.outputStream()).use { out ->
            val files = cache.listFiles().orEmpty().filter { it.isFile }
            for (file in files) {
                out.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(out) }
                out.closeEntry()
            }
            if (files.isEmpty()) {
                out.putNextEntry(ZipEntry("empty"))
                out.closeEntry()
            }
        }
    }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", zip)
    val subject = "${context.getString(R.string.app_name)} ${BuildConfig.VERSION_NAME}(Android ${Locale.getDefault()}-${Build.VERSION.RELEASE})"
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/zip")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, Build.FINGERPRINT)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(send, context.getString(R.string.report_bug)))
    } catch (e: Exception) {
        Toast.makeText(context, zip.absolutePath, Toast.LENGTH_LONG).show()
    }
}

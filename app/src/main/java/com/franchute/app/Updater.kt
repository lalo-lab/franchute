package com.franchute.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Una versión publicada en GitHub Releases. */
data class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val sizeMb: Int)

/**
 * Actualizaciones desde GitHub Releases (repositorio público, sin cuentas ni claves).
 * Busca la última versión, baja el APK y lo instala con el instalador de Android (pide confirmación).
 */
object Updater {
    const val REPO = "lalo-lab/franchute"
    private const val ACTION = "com.franchute.app.INSTALL_STATUS"

    fun currentVersion(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"

    /** "0.4.1" > "0.4.0" */
    fun newer(a: String, b: String): Boolean {
        val x = a.trimStart('v').split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.trimStart('v').split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /** Devuelve la versión nueva si la hay; null si no hay o no hay internet. */
    suspend fun check(ctx: Context): UpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val tag = j.getString("tag_name")
            val assets = j.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".apk") }
                ?: return@runCatching null
            if (!newer(tag, currentVersion(ctx))) return@runCatching null
            UpdateInfo(tag.trimStart('v'), j.optString("body").take(600), apk.getString("browser_download_url"),
                (apk.optLong("size") / 1_000_000).toInt())
        }.getOrNull()
    }

    /** Baja el APK (con avance 0..1) y abre el instalador de Android. */
    suspend fun downloadAndInstall(ctx: Context, u: UpdateInfo, onProgress: (Float) -> Unit) {
        val file = File(ctx.cacheDir, "update.apk")
        withContext(Dispatchers.IO) {
            var url = URL(u.apkUrl)
            var c: HttpURLConnection
            while (true) {   // GitHub redirige a su CDN
                c = url.openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 15000; c.readTimeout = 30000
                if (c.responseCode in 300..399) { url = URL(url, c.getHeaderField("Location")); c.disconnect(); continue }
                break
            }
            val total = c.contentLengthLong.coerceAtLeast(1)
            c.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16); var done = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        onProgress(done.toFloat() / total)
                    }
                }
            }
        }
        withContext(Dispatchers.IO) { install(ctx, file) }
    }

    private fun install(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        // Android 12+: la app se actualiza a sí misma sin preguntar (la primera vez Android igual puede pedir confirmación)
        if (android.os.Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            apk.inputStream().use { input -> s.openWrite("franchute.apk", 0, apk.length()).use { input.copyTo(it); s.fsync(it) } }
            ContextCompat.registerReceiver(ctx.applicationContext, StatusReceiver(), IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
            val intent = Intent(ACTION).setPackage(ctx.packageName)
            val pending = PendingIntent.getBroadcast(ctx, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            s.commit(pending.intentSender)
        }
    }

    /** Android pide confirmación al usuario: se abre su pantalla de "¿Actualizar esta app?". */
    private class StatusReceiver : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -99)
            com.franchute.app.AppLog.i("actualizar", "Estado de instalación: $st ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""}")
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                @Suppress("DEPRECATION")
                val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}

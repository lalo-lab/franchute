package com.franchute.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Registro de lo que pasa en la app, para diagnosticar fallos en el teléfono del alumno.
 * - Guarda en memoria y en archivo (sobrevive a cierres y congelamientos).
 * - Anota errores no atrapados y bloqueos de la pantalla (> 4 s sin responder) con su traza.
 * - Al abrir, recupera de Android por qué se cerró la vez anterior (memoria, congelamiento, error nativo).
 */
object AppLog {
    private const val MAX_LINES = 1500
    private val lines = ArrayDeque<String>()
    private val io = Executors.newSingleThreadExecutor { Thread(it, "registro").apply { isDaemon = true } }
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var file: File? = null
    private var appCtx: Context? = null
    private val started = System.currentTimeMillis()

    fun init(ctx: Context) {
        if (appCtx != null) return
        appCtx = ctx.applicationContext
        val dir = ctx.filesDir
        val cur = File(dir, "registro.txt")
        // El registro de la sesión anterior se conserva aparte (ahí está lo que pasó antes del cierre)
        if (cur.exists()) cur.copyTo(File(dir, "registro_anterior.txt"), overwrite = true)
        cur.writeText("")
        file = cur
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            // Se escribe directo (no por el hilo de fondo): el proceso va a morir
            val msg = "${now()} FATAL [${t.name}] ${Log.getStackTraceString(e)}"
            runCatching { file?.appendText(msg + "\n") }
            previous?.uncaughtException(t, e)
        }
        startWatchdog()
        i("app", "Inicio ${version(ctx)} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${memory(ctx)}")
    }

    private fun now() = fmt.format(Date())

    fun i(tag: String, msg: String) = add("I", tag, msg)
    fun w(tag: String, msg: String) = add("W", tag, msg)
    fun e(tag: String, msg: String, t: Throwable? = null) =
        add("E", tag, if (t == null) msg else "$msg: ${Log.getStackTraceString(t).take(3000)}")

    private fun add(level: String, tag: String, msg: String) {
        val line = "${now()} $level [$tag] $msg"
        when (level) { "E" -> Log.e("Franchute", line); "W" -> Log.w("Franchute", line); else -> Log.i("Franchute", line) }
        synchronized(lines) { lines.addLast(line); while (lines.size > MAX_LINES) lines.removeFirst() }
        val f = file ?: return
        io.execute { runCatching { if (f.length() < 2_000_000) f.appendText(line + "\n") } }
    }

    /** Si la pantalla deja de responder más de 4 s, anota qué estaba haciendo el hilo principal. */
    private fun startWatchdog() {
        val main = Handler(Looper.getMainLooper())
        Thread({
            var reported = false
            while (true) {
                val flag = java.util.concurrent.atomic.AtomicBoolean(false)
                main.post { flag.set(true) }
                Thread.sleep(4000)
                val done = flag.get()
                if (!done && !reported) {
                    reported = true
                    val st = Looper.getMainLooper().thread.stackTrace.take(25).joinToString("\n    at ")
                    w("bloqueo", "La pantalla no responde hace >4 s. Hilo principal:\n    at $st")
                } else if (done) reported = false
            }
        }, "vigia").apply { isDaemon = true }.start()
    }

    fun version(ctx: Context): String = runCatching {
        val p = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        "v${p.versionName} (${p.longVersionCode})"
    }.getOrDefault("?")

    fun memory(ctx: Context): String {
        val am = ctx.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val rt = Runtime.getRuntime()
        return "RAM libre ${mi.availMem shr 20}/${mi.totalMem shr 20} MB${if (mi.lowMemory) " (BAJA)" else ""} · " +
            "app nativa ${Debug.getNativeHeapAllocatedSize() shr 20} MB, total ${Debug.getPss() shr 10} MB, java ${(rt.totalMemory() - rt.freeMemory()) shr 20}/${rt.maxMemory() shr 20} MB"
    }

    /** Por qué se cerró la app las últimas veces (Android 11+). */
    private fun exitReasons(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 30) return "(Android < 11: no disponible)\n"
        val am = ctx.getSystemService(ActivityManager::class.java)
        val sb = StringBuilder()
        val names = mapOf(ApplicationExitInfo.REASON_ANR to "CONGELADA (ANR)", ApplicationExitInfo.REASON_CRASH to "ERROR (Java)",
            ApplicationExitInfo.REASON_CRASH_NATIVE to "ERROR NATIVO", ApplicationExitInfo.REASON_LOW_MEMORY to "SIN MEMORIA",
            ApplicationExitInfo.REASON_EXIT_SELF to "cerrada por la app", ApplicationExitInfo.REASON_USER_REQUESTED to "cerrada por el usuario",
            ApplicationExitInfo.REASON_SIGNALED to "matada por el sistema", ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE to "uso excesivo",
            ApplicationExitInfo.REASON_PACKAGE_UPDATED to "actualizada", ApplicationExitInfo.REASON_OTHER to "otra")
        runCatching {
            for (x in am.getHistoricalProcessExitReasons(ctx.packageName, 0, 6)) {
                sb.append("- ${SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date(x.timestamp))}: ${names[x.reason] ?: "código ${x.reason}"}" +
                    " · ${x.description ?: ""} · memoria ${x.pss shr 10} MB (rss ${x.rss shr 10} MB)\n")
                if (x.reason == ApplicationExitInfo.REASON_ANR || x.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    runCatching { x.traceInputStream?.bufferedReader()?.use { r -> sb.append("    traza: ").append(r.readText().take(6000)).append('\n') } }
                }
            }
        }.onFailure { sb.append("(no se pudo leer: ${it.message})\n") }
        return sb.ifEmpty { "(ninguno)\n" }.toString()
    }

    /** Arma el reporte completo y abre "Compartir" (WhatsApp, correo…). No bloquea la pantalla. */
    fun share(ctx: Context, extra: String) {
        Thread({
            val text = runCatching { build(ctx, extra) }.getOrElse { "Error armando el reporte: $it" }
            runCatching { File(ctx.filesDir, "reporte.txt").writeText(text) }
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Reporte Franchute ${version(ctx)}")
                .putExtra(Intent.EXTRA_TEXT, text.takeLast(60_000))
            Handler(Looper.getMainLooper()).post {
                runCatching { ctx.startActivity(Intent.createChooser(send, "Enviar reporte").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }, "reporte").start()
    }

    private fun build(ctx: Context, extra: String): String {
        val sb = StringBuilder()
        sb.append("REPORTE FRANCHUTE ${version(ctx)} · ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n")
        sb.append("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.SUPPORTED_ABIS.joinToString()}\n")
        sb.append(memory(ctx)).append(" · sesión de ${(System.currentTimeMillis() - started) / 1000} s\n")
        sb.append(extra).append("\n\n== Cierres anteriores (Android) ==\n").append(exitReasons(ctx))
        val prev = File(ctx.filesDir, "registro_anterior.txt")
        if (prev.exists() && prev.length() > 0) sb.append("\n== Sesión anterior (final) ==\n").append(prev.readText().takeLast(15_000))
        sb.append("\n== Esta sesión ==\n")
        synchronized(lines) { lines.toList() }.takeLast(400).forEach { sb.append(it).append('\n') }
        return sb.toString()
    }
}

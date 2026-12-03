package com.franchute.app.models

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Descarga (con reanudación) y guarda los modelos en la memoria interna de la app. */
class ModelStore(context: Context) {
    val root = File(context.filesDir, "models").apply { mkdirs() }

    fun dir(m: ModelFile) = File(root, m.id)

    /** Borra modelos de versiones anteriores que ya no se usan (p. ej. Whisper small, voces Piper). */
    fun removeExcept(keep: Collection<ModelFile>) {
        val ids = keep.map { it.id }.toSet()
        root.listFiles()?.forEach { f ->
            val id = f.name.removeSuffix(".ok").removeSuffix(".part")
            if (id !in ids) f.deleteRecursively()
        }
    }
    private fun doneMarker(m: ModelFile) = File(root, "${m.id}.ok")
    fun isReady(m: ModelFile) = doneMarker(m).exists()

    /** Archivo principal: el .gguf / .onnx bajado o la carpeta extraída. */
    fun path(m: ModelFile): File = if (m.archive) dir(m) else File(dir(m), m.url.substringAfterLast('/'))

    /** Busca un archivo dentro de la carpeta del modelo (los .tar traen subcarpetas). */
    fun find(m: ModelFile, predicate: (File) -> Boolean): File? =
        dir(m).walkTopDown().firstOrNull { it.isFile && predicate(it) }

    suspend fun ensure(m: ModelFile, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        if (isReady(m)) { onProgress(1f); return@withContext }
        dir(m).mkdirs()
        val tmp = File(root, "${m.id}.part")
        download(m.url, tmp, onProgress)
        if (m.archive) {
            extractTarBz2(tmp, dir(m), m.keep)
            tmp.delete()
        } else {
            tmp.renameTo(path(m))
        }
        doneMarker(m).writeText("ok")
        onProgress(1f)
    }

    private fun download(url: String, dest: File, onProgress: (Float) -> Unit) {
        var current = url
        repeat(8) { // sigue redirecciones (GitHub y Hugging Face redirigen a su CDN)
            val already = if (dest.exists()) dest.length() else 0L
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "Franchute/0.1")
                if (already > 0) setRequestProperty("Range", "bytes=$already-")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                current = URL(URL(current), conn.getHeaderField("Location")).toString()
                conn.disconnect()
                return@repeat
            }
            if (code == 416) { conn.disconnect(); return } // ya estaba completo
            require(code == 200 || code == 206) { "Error $code al bajar $url" }
            val append = code == 206
            val total = (if (append) already else 0L) + conn.contentLengthLong
            var done = if (append) already else 0L
            conn.inputStream.use { input ->
                FileOutputStream(dest, append).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0 && done - lastReport > 1_000_000) {
                            lastReport = done
                            onProgress((done.toFloat() / total).coerceIn(0f, 0.99f))
                        }
                    }
                }
            }
            return
        }
        error("Demasiadas redirecciones: $url")
    }

    private fun extractTarBz2(archive: File, target: File, keep: (String) -> Boolean) {
        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(archive.inputStream(), 1 shl 16))).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                if (entry.isDirectory || !keep(entry.name)) continue
                val out = File(target, entry.name)
                require(out.canonicalPath.startsWith(target.canonicalPath)) { "Ruta no válida en el archivo" }
                out.parentFile?.mkdirs()
                FileOutputStream(out).use { tar.copyTo(it) }
            }
        }
    }
}

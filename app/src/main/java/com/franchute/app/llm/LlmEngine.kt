package com.franchute.app.llm

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Cerebro local: Gemma corriendo con llama.cpp dentro del teléfono. */
class LlmEngine private constructor(private var handle: Long) {

    /** Recibe trozos UTF-8 desde C++. Devuelve false para cortar la generación. */
    fun interface ByteSink { fun onBytes(bytes: ByteArray): Boolean }

    /**
     * Genera una respuesta. [onText] recibe texto ya decodificado a medida que sale;
     * si devuelve false se detiene. Devuelve el texto completo.
     */
    @Synchronized
    fun generate(prompt: String, maxTokens: Int = 400, temperature: Float = 0.7f, onText: (String) -> Boolean): String {
        check(handle != 0L) { "motor cerrado" }
        val out = StringBuilder()
        val pending = java.io.ByteArrayOutputStream()
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        nativeGenerate(handle, prompt.toByteArray(Charsets.UTF_8), maxTokens, temperature, ByteSink { bytes -> try {
            pending.write(bytes)
            // Un token puede traer medio carácter (tildes, emojis): esperamos a tenerlo completo.
            val text = try {
                decoder.reset(); decoder.decode(ByteBuffer.wrap(pending.toByteArray())).toString()
            } catch (_: CharacterCodingException) { null }
            if (text != null) {
                pending.reset()
                out.append(text)
                onText(text)
            } else true
        } catch (_: Throwable) { false } }) // una excepción no debe cruzar a C++
        return out.toString()
    }

    @Synchronized
    fun close() {
        if (handle != 0L) { nativeFree(handle); handle = 0L }
    }

    private external fun nativeGenerate(h: Long, prompt: ByteArray, maxTokens: Int, temp: Float, cb: ByteSink): Int
    private external fun nativeFree(h: Long)

    companion object {
        init { System.loadLibrary("franchute_llm") }

        @JvmStatic private external fun nativeLoad(path: String, nCtx: Int, nThreads: Int): Long

        fun load(path: String, nCtx: Int = 4096, nThreads: Int = 0): LlmEngine {
            val h = nativeLoad(path, nCtx, nThreads)
            require(h != 0L) { "No se pudo cargar el modelo: $path" }
            return LlmEngine(h)
        }
    }
}

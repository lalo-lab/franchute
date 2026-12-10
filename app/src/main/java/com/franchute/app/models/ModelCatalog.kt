package com.franchute.app.models

/**
 * Todo lo que la app baja UNA sola vez. Después funciona sin internet.
 * Fuentes oficiales: Hugging Face (ggml-org) y los lanzamientos de sherpa-onnx en GitHub.
 */
data class ModelFile(
    val id: String,
    val title: String,
    val url: String,
    val approxMb: Int,
    /** Si es un .tar.bz2, se extrae a la carpeta [id]; [keep] filtra qué archivos guardar. */
    val archive: Boolean = false,
    val keep: (String) -> Boolean = { true },
)

data class Voice(
    val id: String,
    val name: String,
    val description: String,
    /** Hablante de Supertonic 3 (0..9). */
    val speaker: Int,
)

object ModelCatalog {
    private const val SHERPA = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
    private const val HF = "https://huggingface.co"

    val llmFast = ModelFile(
        "llm-e2b", "Cerebro rápido (Gemma 4 E2B)",
        "$HF/ggml-org/gemma-4-E2B-it-GGUF/resolve/main/gemma-4-E2B-it-Q4_0.gguf", 2710,
    )
    val llmSmart = ModelFile(
        "llm-e4b", "Cerebro más listo (Gemma 4 E4B)",
        "$HF/ggml-org/gemma-4-E4B-it-GGUF/resolve/main/gemma-4-E4B-it-Q4_0.gguf", 4378,
    )

    // Oído: Whisper turbo entiende mucho mejor el francés con acento que small (prueba en PC, oct. 2026: −30 % errores).
    val whisper = ModelFile(
        "whisper-turbo", "Oído (Whisper turbo)",
        "$SHERPA/asr-models/sherpa-onnx-whisper-turbo.tar.bz2", 540,
        archive = true,
        keep = { it.endsWith("turbo-encoder.int8.onnx") || it.endsWith("turbo-decoder.int8.onnx") || it.endsWith("turbo-tokens.txt") },
    )
    const val WHISPER_PREFIX = "turbo"

    // Oído rápido para español: Parakeet v3 (NVIDIA, CC-BY-4.0). ~12× más rápido que turbo; en francés con acento
    // mezcla idiomas, por eso solo se usa con el micrófono en ES.
    val parakeet = ModelFile(
        "parakeet-v3", "Oído rápido para español (Parakeet)",
        "$SHERPA/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2", 465,
        archive = true,
        keep = { it.endsWith(".int8.onnx") || it.endsWith("tokens.txt") },
    )

    /** Oído de fonemas para corregir la pronunciación (wav2vec2 espeak de Meta, Apache-2.0, exportado a ONNX). */
    // Versión int8 (339 MB, cuantizada en el PC desde el modelo de Meta): menos memoria y más rápida que la fp16 de 606 MB.
    private const val OWN = "https://github.com/lalo-lab/franchute/releases/download/modelos-1"
    val phonemes = ModelFile(
        "phonemes-int8", "Oído de pronunciación (fonemas)", "$OWN/fonemas-int8.onnx", 339,
    )
    val phonemeVocab = ModelFile(
        "phonemes-vocab", "Lista de sonidos", "$OWN/vocab.json", 1,
    )

    val vad = ModelFile("vad", "Detector de voz", "$SHERPA/asr-models/silero_vad.onnx", 2)

    /** Voz natural (Supertonic 3, MIT): un solo modelo para español y francés, 10 hablantes. */
    val tts = ModelFile(
        "tts-supertonic3", "Voz del profe (Supertonic 3)",
        "$SHERPA/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2", 140,
        archive = true,
    )

    // Tono medido en PC: hablantes 6 ≈89 Hz, 9 ≈90 Hz, 7 ≈95 Hz (graves); 0 ≈194 Hz (mujer).
    val voices = listOf(
        Voice("grave", "Profe Gustavo", "Hombre, voz grave (la elegida)", 9),
        Voice("grave2", "Profe Gustavo (voz 2)", "Hombre, voz muy grave", 6),
        Voice("grave3", "Profe Gustavo (voz 3)", "Hombre, voz grave y cálida", 7),
        Voice("mujer", "Profe Lucía", "Mujer, voz clara", 0),
    )

    fun voice(id: String) = voices.firstOrNull { it.id == id } ?: voices.first()
}

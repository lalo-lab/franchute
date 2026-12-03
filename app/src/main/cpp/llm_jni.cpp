// Puente JNI mínimo entre Kotlin y llama.cpp.
// Mantiene los tokens ya procesados en el KV cache y solo procesa lo nuevo
// de cada turno, así las respuestas empiezan rápido aunque la charla crezca.
#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <thread>
#include <algorithm>
#include "llama.h"

#define TAG "FranchuteLLM"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

struct Engine {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    std::vector<llama_token> cached; // tokens que ya están en el KV cache
    int n_ctx = 0;
    int n_batch = 512;
};

static std::string jbytes_to_string(JNIEnv *env, jbyteArray arr) {
    jsize len = env->GetArrayLength(arr);
    std::string s(len, '\0');
    env->GetByteArrayRegion(arr, 0, len, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

static std::vector<llama_token> tokenize(const Engine *e, const std::string &text) {
    int n = -llama_tokenize(e->vocab, text.c_str(), (int32_t) text.size(), nullptr, 0, false, true);
    std::vector<llama_token> toks(std::max(n, 0));
    if (n > 0) {
        llama_tokenize(e->vocab, text.c_str(), (int32_t) text.size(), toks.data(), n, false, true);
    }
    return toks;
}

static bool decode_tokens(Engine *e, llama_token *toks, int n) {
    for (int i = 0; i < n; i += e->n_batch) {
        int len = std::min(e->n_batch, n - i);
        if (llama_decode(e->ctx, llama_batch_get_one(toks + i, len)) != 0) return false;
    }
    return true;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_franchute_app_llm_LlmEngine_nativeLoad(JNIEnv *env, jobject, jstring jpath, jint nCtx, jint nThreads) {
    const char *path = env->GetStringUTFChars(jpath, nullptr);
    llama_backend_init();
    auto mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    llama_model *model = llama_model_load_from_file(path, mp);
    env->ReleaseStringUTFChars(jpath, path);
    if (!model) { LOGE("no se pudo cargar el modelo"); return 0; }

    auto cp = llama_context_default_params();
    cp.n_ctx = nCtx;
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    int th = nThreads > 0 ? nThreads : std::max(2, (int) std::thread::hardware_concurrency() - 2);
    cp.n_threads = th;
    cp.n_threads_batch = th;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) { llama_model_free(model); LOGE("no se pudo crear el contexto"); return 0; }

    auto *e = new Engine();
    e->model = model;
    e->ctx = ctx;
    e->vocab = llama_model_get_vocab(model);
    e->n_ctx = nCtx;
    LOGI("modelo cargado, ctx=%d hilos=%d", nCtx, th);
    return reinterpret_cast<jlong>(e);
}

// Genera la respuesta para un prompt completo (ya formateado con el template del chat).
// callback.onBytes(byte[]) recibe trozos de texto UTF-8; si devuelve false se detiene.
extern "C" JNIEXPORT jint JNICALL
Java_com_franchute_app_llm_LlmEngine_nativeGenerate(JNIEnv *env, jobject, jlong handle, jbyteArray jprompt,
                                                    jint maxTokens, jfloat temperature, jobject callback) {
    auto *e = reinterpret_cast<Engine *>(handle);
    if (!e) return -1;
    std::string prompt = jbytes_to_string(env, jprompt);
    std::vector<llama_token> toks = tokenize(e, prompt);
    if ((int) toks.size() + maxTokens >= e->n_ctx) {
        LOGE("prompt demasiado largo: %zu", toks.size());
        return -2;
    }

    // Reutiliza el prefijo común con lo que ya está en memoria
    size_t common = 0;
    while (common < e->cached.size() && common < toks.size() && e->cached[common] == toks[common]) common++;
    if (common == toks.size() && common > 0) common--; // hay que decodificar al menos 1 token
    llama_memory_seq_rm(llama_get_memory(e->ctx), 0, (llama_pos) common, -1);
    e->cached.resize(common);

    if (!decode_tokens(e, toks.data() + common, (int) (toks.size() - common))) {
        LOGE("fallo al procesar el prompt");
        llama_memory_clear(llama_get_memory(e->ctx), true);
        e->cached.clear();
        return -3;
    }
    e->cached = toks;

    auto sp = llama_sampler_chain_default_params();
    llama_sampler *smpl = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(e->vocab), 64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(64));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.95f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onBytes = env->GetMethodID(cbClass, "onBytes", "([B)Z");

    int generated = 0;
    char buf[256];
    for (; generated < maxTokens; generated++) {
        llama_token tok = llama_sampler_sample(smpl, e->ctx, -1);
        if (llama_vocab_is_eog(e->vocab, tok)) break;
        int n = llama_token_to_piece(e->vocab, tok, buf, sizeof(buf), 0, false);
        if (n > 0) {
            jbyteArray arr = env->NewByteArray(n);
            env->SetByteArrayRegion(arr, 0, n, reinterpret_cast<jbyte *>(buf));
            jboolean keep = env->CallBooleanMethod(callback, onBytes, arr);
            env->DeleteLocalRef(arr);
            if (!keep) break; // el token no entra al KV cache; el siguiente turno lo reprocesa
        }
        e->cached.push_back(tok);
        if (!decode_tokens(e, &tok, 1)) { LOGE("fallo al generar"); break; }
    }
    llama_sampler_free(smpl);
    return generated;
}

extern "C" JNIEXPORT void JNICALL
Java_com_franchute_app_llm_LlmEngine_nativeFree(JNIEnv *, jobject, jlong handle) {
    auto *e = reinterpret_cast<Engine *>(handle);
    if (!e) return;
    llama_free(e->ctx);
    llama_model_free(e->model);
    delete e;
}

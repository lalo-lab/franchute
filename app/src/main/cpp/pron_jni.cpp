// Puente JNI mínimo para correr el modelo de fonemas (wav2vec2) con el ONNX Runtime que ya trae sherpa-onnx.
// Usar la misma libonnxruntime.so evita choques de versión entre dos ONNX Runtime en la app.
#include <jni.h>
#include <string>
#include <vector>
#include "onnxruntime_c_api.h"

namespace {
const OrtApi* api() {
    static const OrtApi* a = OrtGetApiBase()->GetApi(ORT_API_VERSION);
    return a;
}

struct Model {
    OrtEnv* env = nullptr;
    OrtSession* session = nullptr;
    OrtMemoryInfo* mem = nullptr;
    std::string input, output;
};

bool check(JNIEnv* e, OrtStatus* st) {
    if (!st) return true;
    std::string msg = api()->GetErrorMessage(st);
    api()->ReleaseStatus(st);
    e->ThrowNew(e->FindClass("java/lang/RuntimeException"), ("ONNX: " + msg).c_str());
    return false;
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_franchute_app_speech_PhonemeModel_nativeLoad(JNIEnv* e, jclass, jstring jpath, jint threads) {
    const OrtApi* a = api();
    if (!a) { e->ThrowNew(e->FindClass("java/lang/RuntimeException"), "ONNX Runtime no disponible"); return 0; }
    auto* m = new Model();
    const char* path = e->GetStringUTFChars(jpath, nullptr);
    OrtSessionOptions* opts = nullptr;
    bool ok = check(e, a->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "franchute-pron", &m->env)) &&
              check(e, a->CreateSessionOptions(&opts)) &&
              check(e, a->SetIntraOpNumThreads(opts, threads)) &&
              check(e, a->SetSessionGraphOptimizationLevel(opts, ORT_ENABLE_ALL)) &&
              check(e, a->CreateSession(m->env, path, opts, &m->session)) &&
              check(e, a->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &m->mem));
    e->ReleaseStringUTFChars(jpath, path);
    if (opts) a->ReleaseSessionOptions(opts);
    if (ok) {
        OrtAllocator* al = nullptr;
        char* name = nullptr;
        ok = check(e, a->GetAllocatorWithDefaultOptions(&al)) &&
             check(e, a->SessionGetInputName(m->session, 0, al, &name));
        if (ok) { m->input = name; al->Free(al, name); }
        ok = ok && check(e, a->SessionGetOutputName(m->session, 0, al, &name));
        if (ok) { m->output = name; al->Free(al, name); }
    }
    if (!ok) {
        if (m->session) a->ReleaseSession(m->session);
        if (m->mem) a->ReleaseMemoryInfo(m->mem);
        if (m->env) a->ReleaseEnv(m->env);
        delete m;
        return 0;
    }
    return reinterpret_cast<jlong>(m);
}

/** Entrada: audio normalizado (1, N). Salida: logits aplanados (T * V). */
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_franchute_app_speech_PhonemeModel_nativeRun(JNIEnv* e, jclass, jlong h, jfloatArray jx) {
    const OrtApi* a = api();
    auto* m = reinterpret_cast<Model*>(h);
    jsize n = e->GetArrayLength(jx);
    std::vector<float> x(n);
    e->GetFloatArrayRegion(jx, 0, n, x.data());
    int64_t shape[2] = {1, n};
    OrtValue* in = nullptr;
    OrtValue* out = nullptr;
    if (!check(e, a->CreateTensorWithDataAsOrtValue(m->mem, x.data(), x.size() * sizeof(float), shape, 2,
                                                     ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &in))) return nullptr;
    const char* inNames[] = {m->input.c_str()};
    const char* outNames[] = {m->output.c_str()};
    bool ok = check(e, a->Run(m->session, nullptr, inNames, &in, 1, outNames, 1, &out));
    a->ReleaseValue(in);
    if (!ok) return nullptr;
    OrtTensorTypeAndShapeInfo* info = nullptr;
    size_t count = 0;
    float* data = nullptr;
    jfloatArray res = nullptr;
    if (check(e, a->GetTensorTypeAndShape(out, &info)) && check(e, a->GetTensorShapeElementCount(info, &count)) &&
        check(e, a->GetTensorMutableData(out, reinterpret_cast<void**>(&data)))) {
        res = e->NewFloatArray(static_cast<jsize>(count));
        e->SetFloatArrayRegion(res, 0, static_cast<jsize>(count), data);
    }
    if (info) a->ReleaseTensorTypeAndShapeInfo(info);
    a->ReleaseValue(out);
    return res;
}

extern "C" JNIEXPORT void JNICALL
Java_com_franchute_app_speech_PhonemeModel_nativeFree(JNIEnv*, jclass, jlong h) {
    auto* m = reinterpret_cast<Model*>(h);
    if (!m) return;
    const OrtApi* a = api();
    a->ReleaseSession(m->session);
    a->ReleaseMemoryInfo(m->mem);
    a->ReleaseEnv(m->env);
    delete m;
}

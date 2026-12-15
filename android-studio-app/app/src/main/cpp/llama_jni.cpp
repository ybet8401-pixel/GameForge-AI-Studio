#include <jni.h>
#include <string>
#include <vector>
#include <mutex>
#include <android/log.h>

#define LOG_TAG "GameForgeLlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

#ifdef GAMEFORGE_HAS_LLAMA_CPP
#include "llama.h"

namespace {
std::mutex g_mutex;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
const llama_vocab* g_vocab = nullptr;
}
#endif

extern "C" JNIEXPORT jboolean JNICALL
Java_com_gameforge_studio_core_LlamaNativeBridge_isBackendCompiled(JNIEnv*, jobject) {
#ifdef GAMEFORGE_HAS_LLAMA_CPP
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_gameforge_studio_core_LlamaNativeBridge_nativeLoadModel(
    JNIEnv* env,
    jobject,
    jstring modelPath,
    jint contextSize,
    jint threads
) {
#ifdef GAMEFORGE_HAS_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    const char* pathStr = env->GetStringUTFChars(modelPath, nullptr);
    if (!pathStr) return JNI_FALSE;

    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }

    llama_backend_init();
    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;

    g_model = llama_model_load_from_file(pathStr, mparams);
    env->ReleaseStringUTFChars(modelPath, pathStr);
    if (!g_model) {
        LOGE("Failed to load GGUF model from disk");
        return JNI_FALSE;
    }

    g_vocab = llama_model_get_vocab(g_model);
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = contextSize > 512 ? contextSize : 4096;
    cparams.n_threads = threads > 0 ? threads : 4;
    cparams.n_threads_batch = cparams.n_threads;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGE("Failed to initialize llama_context");
        llama_model_free(g_model);
        g_model = nullptr;
        return JNI_FALSE;
    }

    LOGI("Loaded GGUF model successfully with ctx=%d threads=%d", cparams.n_ctx, cparams.n_threads);
    return JNI_TRUE;
#else
    (void)env;
    (void)modelPath;
    (void)contextSize;
    (void)threads;
    LOGE("llama.cpp backend was not bundled at compile time");
    return JNI_FALSE;
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_gameforge_studio_core_LlamaNativeBridge_nativeGenerate(
    JNIEnv* env,
    jobject,
    jstring prompt,
    jint maxTokens
) {
#ifdef GAMEFORGE_HAS_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_ctx || !g_model || !g_vocab) {
        return env->NewStringUTF("ERROR:MODEL_NOT_LOADED");
    }

    const char* promptChars = env->GetStringUTFChars(prompt, nullptr);
    std::string promptStr(promptChars ? promptChars : "");
    env->ReleaseStringUTFChars(prompt, promptChars);

    std::vector<llama_token> tokens(promptStr.size() + 32);
    int nTokens = llama_tokenize(
        g_vocab,
        promptStr.c_str(),
        static_cast<int32_t>(promptStr.size()),
        tokens.data(),
        static_cast<int32_t>(tokens.size()),
        true,
        true
    );
    if (nTokens < 0) {
        tokens.resize(static_cast<size_t>(-nTokens));
        nTokens = llama_tokenize(
            g_vocab,
            promptStr.c_str(),
            static_cast<int32_t>(promptStr.size()),
            tokens.data(),
            static_cast<int32_t>(tokens.size()),
            true,
            true
        );
    }
    if (nTokens <= 0) {
        return env->NewStringUTF("ERROR:TOKENIZATION_FAILED");
    }
    tokens.resize(static_cast<size_t>(nTokens));

    llama_kv_self_clear(g_ctx);
    llama_batch batch = llama_batch_get_one(tokens.data(), nTokens);
    if (llama_decode(g_ctx, batch) != 0) {
        return env->NewStringUTF("ERROR:DECODE_FAILED");
    }

    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.35f));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(42));

    std::string result;
    const int limit = maxTokens > 16 ? maxTokens : 512;
    for (int i = 0; i < limit; ++i) {
        llama_token nextTok = llama_sampler_sample(sampler, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, nextTok)) break;

        char piece[256];
        int len = llama_token_to_piece(g_vocab, nextTok, piece, sizeof(piece), 0, true);
        if (len > 0) {
            result.append(piece, static_cast<size_t>(len));
        }

        llama_batch nextBatch = llama_batch_get_one(&nextTok, 1);
        if (llama_decode(g_ctx, nextBatch) != 0) break;
    }

    llama_sampler_free(sampler);
    return env->NewStringUTF(result.c_str());
#else
    (void)prompt;
    (void)maxTokens;
    return env->NewStringUTF("ERROR:LLAMA_BACKEND_UNAVAILABLE");
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_gameforge_studio_core_LlamaNativeBridge_nativeUnload(JNIEnv*, jobject) {
#ifdef GAMEFORGE_HAS_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_vocab = nullptr;
#endif
}

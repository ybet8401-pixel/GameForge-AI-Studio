#include <jni.h>
#include <algorithm>
#include <atomic>
#include <cstdint>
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
std::atomic<bool> g_abort_requested{false};
std::atomic<bool> g_is_generating{false};
bool g_backend_initialized = false;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
const llama_vocab* g_vocab = nullptr;

void resetModelStateLocked() {
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_vocab = nullptr;
}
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

extern "C" JNIEXPORT void JNICALL
Java_com_gameforge_studio_core_LlamaNativeBridge_nativeAbort(JNIEnv*, jobject) {
#ifdef GAMEFORGE_HAS_LLAMA_CPP
    if (g_is_generating.load(std::memory_order_acquire)) {
        g_abort_requested.store(true, std::memory_order_release);
    }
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
    if (!modelPath) return JNI_FALSE;
    const char* pathChars = env->GetStringUTFChars(modelPath, nullptr);
    if (!pathChars) return JNI_FALSE;
    std::string modelPathStr(pathChars);
    env->ReleaseStringUTFChars(modelPath, pathChars);

    g_abort_requested.store(false, std::memory_order_release);
    std::lock_guard<std::mutex> lock(g_mutex);
    resetModelStateLocked();

    if (!g_backend_initialized) {
        llama_backend_init();
        g_backend_initialized = true;
    }

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;

    g_model = llama_model_load_from_file(modelPathStr.c_str(), mparams);
    if (!g_model) {
        LOGE("Failed to load GGUF model from disk");
        return JNI_FALSE;
    }

    g_vocab = llama_model_get_vocab(g_model);
    if (!g_vocab) {
        LOGE("Failed to retrieve vocabulary from loaded GGUF model");
        resetModelStateLocked();
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = contextSize > 512 ? static_cast<uint32_t>(contextSize) : 4096u;
    cparams.n_threads = threads > 0 ? static_cast<int32_t>(threads) : 4;
    cparams.n_threads_batch = cparams.n_threads;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGE("Failed to initialize llama_context");
        resetModelStateLocked();
        return JNI_FALSE;
    }

    LOGI(
        "Loaded GGUF model successfully with ctx=%u threads=%d",
        static_cast<unsigned>(llama_n_ctx(g_ctx)),
        cparams.n_threads
    );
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
    struct GenerationScopeGuard {
        GenerationScopeGuard() {
            g_abort_requested.store(false, std::memory_order_release);
            g_is_generating.store(true, std::memory_order_release);
        }
        ~GenerationScopeGuard() {
            g_is_generating.store(false, std::memory_order_release);
            g_abort_requested.store(false, std::memory_order_release);
        }
    } scopeGuard;

    if (!g_ctx || !g_model || !g_vocab) {
        return env->NewStringUTF("ERROR:MODEL_NOT_LOADED");
    }

    std::string promptStr;
    if (prompt) {
        const char* promptChars = env->GetStringUTFChars(prompt, nullptr);
        if (promptChars) {
            promptStr.assign(promptChars);
            env->ReleaseStringUTFChars(prompt, promptChars);
        }
    }

    std::vector<llama_token> tokens(promptStr.size() + 32);
    int32_t nTokens = llama_tokenize(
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

    const uint32_t nCtx = llama_n_ctx(g_ctx);
    const uint32_t nBatch = llama_n_batch(g_ctx);
    if (static_cast<uint32_t>(nTokens) >= nCtx) {
        return env->NewStringUTF("ERROR:PROMPT_EXCEEDS_CONTEXT");
    }

    llama_kv_cache_clear(g_ctx);
    const int32_t maxBatch = nBatch > 0 ? static_cast<int32_t>(nBatch) : 512;
    for (int32_t offset = 0; offset < nTokens; offset += maxBatch) {
        if (g_abort_requested.load(std::memory_order_acquire)) {
            llama_kv_cache_clear(g_ctx);
            return env->NewStringUTF("ERROR:ABORTED");
        }
        const int32_t chunk = std::min(maxBatch, nTokens - offset);
        llama_batch batch = llama_batch_get_one(tokens.data() + offset, chunk);
        if (llama_decode(g_ctx, batch) != 0) {
            llama_kv_cache_clear(g_ctx);
            return env->NewStringUTF("ERROR:DECODE_FAILED");
        }
    }

    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (!sampler) {
        return env->NewStringUTF("ERROR:SAMPLER_INIT_FAILED");
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.35f));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(42));

    std::string result;
    const int limit = maxTokens > 16 ? maxTokens : 512;
    uint32_t usedTokens = static_cast<uint32_t>(nTokens);
    bool aborted = false;
    for (int i = 0; i < limit; ++i) {
        if (g_abort_requested.load(std::memory_order_acquire)) {
            aborted = true;
            break;
        }
        llama_token nextTok = llama_sampler_sample(sampler, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, nextTok)) break;

        char piece[256];
        int32_t len = llama_token_to_piece(
            g_vocab,
            nextTok,
            piece,
            static_cast<int32_t>(sizeof(piece)),
            0,
            true
        );
        if (len > 0) {
            result.append(piece, static_cast<size_t>(len));
        } else if (len < 0) {
            std::vector<char> largePiece(static_cast<size_t>(-len));
            int32_t retryLen = llama_token_to_piece(
                g_vocab,
                nextTok,
                largePiece.data(),
                static_cast<int32_t>(largePiece.size()),
                0,
                true
            );
            if (retryLen > 0) {
                result.append(largePiece.data(), static_cast<size_t>(retryLen));
            }
        }

        if (usedTokens + 1 >= nCtx) break;
        llama_batch nextBatch = llama_batch_get_one(&nextTok, 1);
        if (llama_decode(g_ctx, nextBatch) != 0) break;
        ++usedTokens;
    }

    llama_sampler_free(sampler);
    if (aborted) {
        llama_kv_cache_clear(g_ctx);
        return env->NewStringUTF("ERROR:ABORTED");
    }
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
    if (g_is_generating.load(std::memory_order_acquire)) {
        g_abort_requested.store(true, std::memory_order_release);
    }
    std::lock_guard<std::mutex> lock(g_mutex);
    resetModelStateLocked();
#endif
}

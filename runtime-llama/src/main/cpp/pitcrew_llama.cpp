// JNI glue for dev.pitcrew.runtime.llama.NativeLlama. All real work is in llama_session.cpp.
//
// Text crosses the boundary as UTF-8 byte arrays, never as jstring: JNI strings use "modified
// UTF-8", which cannot carry emoji or a character split between two tokens.
#include <jni.h>

#include <atomic>
#include <exception>
#include <string>
#include <vector>

#include "llama_session.h"

namespace {

using pitcrew::ChatMessage;
using pitcrew::LlamaError;
using pitcrew::Session;

constexpr const char *kExceptionClass = "dev/pitcrew/runtime/llama/LlamaException";
constexpr const char *kSinkClass = "dev/pitcrew/runtime/llama/TokenSink";

void throw_java(JNIEnv *env, const std::string &message) {
    if (env->ExceptionCheck()) {
        return;  // keep the exception that is already pending
    }
    jclass type = env->FindClass(kExceptionClass);
    if (type == nullptr) {
        return;  // FindClass raised NoClassDefFoundError
    }
    env->ThrowNew(type, message.c_str());
    env->DeleteLocalRef(type);
}

std::string to_string(JNIEnv *env, jbyteArray bytes) {
    const jsize size = env->GetArrayLength(bytes);
    std::string text(static_cast<size_t>(size), '\0');
    if (size > 0) {
        env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte *>(text.data()));
    }
    return text;
}

jbyteArray to_java(JNIEnv *env, const char *data, size_t size) {
    jbyteArray array = env->NewByteArray(static_cast<jsize>(size));
    if (array != nullptr && size > 0) {
        env->SetByteArrayRegion(array, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte *>(data));
    }
    return array;
}

std::string to_string(JNIEnv *env, jstring text) {
    const char *chars = env->GetStringUTFChars(text, nullptr);
    if (chars == nullptr) {
        return {};
    }
    std::string result(chars);
    env->ReleaseStringUTFChars(text, chars);
    return result;
}

/** Runs [body], turning any C++ exception into a Java LlamaException and returning [fallback]. */
template <typename T, typename F>
T guarded(JNIEnv *env, T fallback, F &&body) {
    try {
        return body();
    } catch (const std::exception &error) {
        throw_java(env, error.what());
    } catch (...) {
        throw_java(env, "unknown native error");
    }
    return fallback;
}

Session *session_of(jlong handle) { return reinterpret_cast<Session *>(handle); }

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_dev_pitcrew_runtime_llama_NativeLlama_init(JNIEnv *env, jobject, jstring nativeLibDir, jboolean verbose) {
    guarded<bool>(env, false, [&] {
        pitcrew::init_backend(to_string(env, nativeLibDir), verbose == JNI_TRUE);
        return true;
    });
}

JNIEXPORT jstring JNICALL
Java_dev_pitcrew_runtime_llama_NativeLlama_systemInfo(JNIEnv *env, jobject) {
    return env->NewStringUTF(pitcrew::system_info().c_str());
}

JNIEXPORT jlong JNICALL
Java_dev_pitcrew_runtime_llama_NativeLlama_load(JNIEnv *env, jobject, jbyteArray path, jint contextSize,
                                               jint batchSize, jint threads, jboolean useMmap) {
    return guarded<jlong>(env, 0, [&] {
        pitcrew::SessionConfig config;
        config.n_ctx = contextSize;
        config.n_batch = batchSize;
        config.n_threads = threads;
        config.use_mmap = useMmap == JNI_TRUE;
        std::unique_ptr<Session> session = Session::load(to_string(env, path), config);
        return reinterpret_cast<jlong>(session.release());
    });
}

JNIEXPORT void JNICALL
Java_dev_pitcrew_runtime_llama_NativeLlama_free(JNIEnv *, jobject, jlong handle) {
    delete session_of(handle);
}

JNIEXPORT jbyteArray JNICALL
Java_dev_pitcrew_runtime_llama_NativeLlama_applyChatTemplate(JNIEnv *env, jobject, jlong handle,
                                                            jobjectArray roles, jobjectArray contents) {
    return guarded<jbyteArray>(env, nullptr, [&]() -> jbyteArray {
        const jsize count = env->GetArrayLength(roles);
        std::vector<ChatMessage> messages;
        messages.reserve(static_cast<size_t>(count));
        for (jsize i = 0; i < count; ++i) {
            auto role = static_cast<jstring>(env->GetObjectArrayElement(roles, i));
            auto content = static_cast<jbyteArray>(env->GetObjectArrayElement(contents, i));
            messages.push_back({to_string(env, role), to_string(env, content)});
            env->DeleteLocalRef(role);
            env->DeleteLocalRef(content);
        }
        const std::string prompt = session_of(handle)->apply_chat_template(messages);
        return to_java(env, prompt.data(), prompt.size());
    });
}

JNIEXPORT jintArray JNICALL
Java_dev_pitcrew_runtime_llama_NativeLlama_tokenize(JNIEnv *env, jobject, jlong handle, jbyteArray text,
                                                   jboolean addSpecial) {
    return guarded<jintArray>(env, nullptr, [&]() -> jintArray {
        const std::vector<llama_token> tokens = session_of(handle)->tokenize(to_string(env, text), addSpecial == JNI_TRUE);
        jintArray result = env->NewIntArray(static_cast<jsize>(tokens.size()));
        if (result != nullptr && !tokens.empty()) {
            static_assert(sizeof(llama_token) == sizeof(jint), "token ids must fit a Java int");
            env->SetIntArrayRegion(result, 0, static_cast<jsize>(tokens.size()),
                                   reinterpret_cast<const jint *>(tokens.data()));
        }
        return result;
    });
}

/**
 * Returns [promptTokens, generatedTokens, prefillMs, decodeMs, finishReason, reusedTokens,
 * residentTokens]. See Session::generate for [keep] and [retain].
 */
JNIEXPORT jdoubleArray JNICALL
Java_dev_pitcrew_runtime_llama_NativeLlama_generate(JNIEnv *env, jobject, jlong handle, jintArray prompt,
                                                   jint keep, jint retain, jboolean renderSpecial,
                                                   jint maxTokens, jfloat temperature, jfloat topP,
                                                   jfloat minP, jint seed, jboolean greedy, jlong cancel,
                                                   jobject sink) {
    return guarded<jdoubleArray>(env, nullptr, [&]() -> jdoubleArray {
        jclass sinkClass = env->FindClass(kSinkClass);
        if (sinkClass == nullptr) {
            return nullptr;  // NoClassDefFoundError is pending
        }
        jmethodID onPiece = env->GetMethodID(sinkClass, "onPiece", "([B)Z");
        env->DeleteLocalRef(sinkClass);
        if (onPiece == nullptr) {
            return nullptr;  // NoSuchMethodError is pending
        }

        pitcrew::SamplingParams sampling;
        sampling.max_tokens = maxTokens;
        sampling.temperature = temperature;
        sampling.top_p = topP;
        sampling.min_p = minP;
        sampling.seed = static_cast<uint32_t>(seed);
        sampling.greedy = greedy == JNI_TRUE;

        // Set when the sink threw, so that generation stops and the exception propagates.
        bool sink_failed = false;
        auto forward = [&](const char *bytes, size_t size) {
            jbyteArray piece = to_java(env, bytes, size);
            if (piece == nullptr) {
                sink_failed = true;
                return false;
            }
            const jboolean keepGoing = env->CallBooleanMethod(sink, onPiece, piece);
            env->DeleteLocalRef(piece);
            if (env->ExceptionCheck()) {
                sink_failed = true;
                return false;
            }
            return keepGoing == JNI_TRUE;
        };

        const jsize count = env->GetArrayLength(prompt);
        std::vector<llama_token> tokens(static_cast<size_t>(count));
        if (count > 0) {
            env->GetIntArrayRegion(prompt, 0, count, reinterpret_cast<jint *>(tokens.data()));
        }

        const auto *flag = reinterpret_cast<const std::atomic<bool> *>(cancel);
        const pitcrew::GenerationStats stats = session_of(handle)->generate(
                tokens, keep, retain, renderSpecial == JNI_TRUE, sampling, *flag, forward);
        if (sink_failed) {
            return nullptr;  // the sink's exception is pending
        }
        const jdouble values[7] = {
                static_cast<jdouble>(stats.prompt_tokens), static_cast<jdouble>(stats.generated_tokens),
                stats.prefill_ms, stats.decode_ms, static_cast<jdouble>(static_cast<int>(stats.finish)),
                static_cast<jdouble>(stats.reused_tokens), static_cast<jdouble>(stats.resident_tokens)};
        jdoubleArray result = env->NewDoubleArray(7);
        if (result != nullptr) {
            env->SetDoubleArrayRegion(result, 0, 7, values);
        }
        return result;
    });
}

JNIEXPORT jlong JNICALL
Java_dev_pitcrew_runtime_llama_NativeLlama_newCancelFlag(JNIEnv *, jobject) {
    return reinterpret_cast<jlong>(new std::atomic<bool>(false));
}

JNIEXPORT void JNICALL
Java_dev_pitcrew_runtime_llama_NativeLlama_setCancelFlag(JNIEnv *, jobject, jlong flag) {
    reinterpret_cast<std::atomic<bool> *>(flag)->store(true, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_dev_pitcrew_runtime_llama_NativeLlama_freeCancelFlag(JNIEnv *, jobject, jlong flag) {
    delete reinterpret_cast<std::atomic<bool> *>(flag);
}

}  // extern "C"

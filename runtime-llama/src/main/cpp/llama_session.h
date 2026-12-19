// A loaded model plus its context: the part of the bridge that knows llama.cpp but not JNI.
#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

#include "llama.h"

namespace pitcrew {

/** Raised for failures the caller should see as a readable message. */
class LlamaError : public std::runtime_error {
public:
    using std::runtime_error::runtime_error;
};

struct SessionConfig {
    int n_ctx = 2048;
    int n_batch = 512;
    int n_threads = 4;
    bool use_mmap = true;
};

struct SamplingParams {
    int max_tokens = 128;
    float temperature = 0.7f;
    float top_p = 0.95f;
    float min_p = 0.05f;
    uint32_t seed = LLAMA_DEFAULT_SEED;
    bool greedy = false;
};

struct ChatMessage {
    std::string role;
    std::string content;
};

enum class FinishReason : int {
    EndOfGeneration = 0,
    Length = 1,
    Stopped = 2,   // the piece sink asked to stop
    Cancelled = 3,
    ContextFull = 4,
};

struct GenerationStats {
    int prompt_tokens = 0;
    int generated_tokens = 0;
    double prefill_ms = 0.0;
    double decode_ms = 0.0;
    FinishReason finish = FinishReason::EndOfGeneration;
};

/** Receives each decoded piece as raw UTF-8 bytes (possibly a partial character). Return false to stop. */
using PieceSink = std::function<bool(const char *bytes, size_t size)>;

/** One-time process setup: log forwarding and loading ggml's CPU backend from [native_lib_dir]. */
void init_backend(const std::string &native_lib_dir, bool verbose);

/** Text of the last error logged by llama.cpp/ggml, to explain a failed load. */
std::string last_native_error();

/** Which CPU features the loaded ggml backend uses, e.g. "NEON = 1 | ARM_FMA = 1 | MATMUL_INT8 = 1". */
std::string system_info();

class Session {
public:
    /** Loads the model at [path]. Throws LlamaError with a readable reason on failure. */
    static std::unique_ptr<Session> load(const std::string &path, const SessionConfig &config);

    ~Session();
    Session(const Session &) = delete;
    Session &operator=(const Session &) = delete;

    /** Renders [messages] with the model's own chat template, ending with the assistant prompt. */
    std::string apply_chat_template(const std::vector<ChatMessage> &messages) const;

    /**
     * Clears the KV cache, evaluates [prompt] and streams the sampled pieces to [sink].
     * [cancel] is polled once per token and also inside long evaluations. Serialised per session.
     */
    GenerationStats generate(const std::string &prompt, bool add_special, bool render_special,
                             const SamplingParams &sampling, const std::atomic<bool> &cancel,
                             const PieceSink &sink);

private:
    struct Impl;
    explicit Session(std::unique_ptr<Impl> impl);
    std::unique_ptr<Impl> impl_;
};

}  // namespace pitcrew

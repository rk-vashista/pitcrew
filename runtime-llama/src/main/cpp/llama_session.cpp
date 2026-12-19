#include "llama_session.h"

#include <android/log.h>

#include <algorithm>
#include <chrono>
#include <mutex>
#include <string_view>

namespace pitcrew {
namespace {

constexpr const char *kTag = "PitcrewLlama";
constexpr size_t kMaxErrorLength = 512;

// ---- logging -------------------------------------------------------------------------------

std::atomic<bool> g_verbose{false};
// Set when the abort callback fires, so that the errors ggml logs for a deliberate abort are not
// reported as failures.
std::atomic<bool> g_abort_requested{false};
std::mutex g_error_mutex;
std::string g_last_error;                   // guarded by g_error_mutex
ggml_log_level g_previous_level = GGML_LOG_LEVEL_NONE;  // guarded by g_error_mutex

int android_priority(ggml_log_level level) {
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: return ANDROID_LOG_ERROR;
        case GGML_LOG_LEVEL_WARN:  return ANDROID_LOG_WARN;
        case GGML_LOG_LEVEL_INFO:  return ANDROID_LOG_INFO;
        default:                   return ANDROID_LOG_DEBUG;
    }
}

/** Forwards llama.cpp logs to logcat and remembers the last error. It never sees prompts or replies. */
void log_callback(ggml_log_level level, const char *text, void *) {
    std::lock_guard<std::mutex> lock(g_error_mutex);
    const ggml_log_level effective = level == GGML_LOG_LEVEL_CONT ? g_previous_level : level;
    if (effective == GGML_LOG_LEVEL_ERROR && g_abort_requested.load(std::memory_order_relaxed)) {
        return;
    }
    if (level != GGML_LOG_LEVEL_CONT) {
        g_previous_level = level;
    }
    if (effective == GGML_LOG_LEVEL_ERROR) {
        if (level != GGML_LOG_LEVEL_CONT) {
            g_last_error.clear();
        }
        if (g_last_error.size() < kMaxErrorLength) {
            g_last_error.append(text);
        }
    }
    if (g_verbose.load(std::memory_order_relaxed) || effective >= GGML_LOG_LEVEL_WARN) {
        __android_log_print(android_priority(effective), kTag, "%s", text);
    }
}

std::string trimmed(std::string text) {
    while (!text.empty() && (text.back() == '\n' || text.back() == ' ')) {
        text.pop_back();
    }
    return text;
}

// ---- RAII for llama.cpp objects ------------------------------------------------------------

struct ModelDeleter { void operator()(llama_model *p) const { llama_model_free(p); } };
struct ContextDeleter { void operator()(llama_context *p) const { llama_free(p); } };
struct SamplerDeleter { void operator()(llama_sampler *p) const { llama_sampler_free(p); } };
struct BatchDeleter { void operator()(llama_batch_ext *p) const { llama_batch_ext_free(p); } };

using ModelPtr = std::unique_ptr<llama_model, ModelDeleter>;
using ContextPtr = std::unique_ptr<llama_context, ContextDeleter>;
using SamplerPtr = std::unique_ptr<llama_sampler, SamplerDeleter>;
using BatchPtr = std::unique_ptr<llama_batch_ext, BatchDeleter>;

SamplerPtr make_sampler(const SamplingParams &params) {
    SamplerPtr chain(llama_sampler_chain_init(llama_sampler_chain_default_params()));
    if (!chain) {
        throw LlamaError("could not create the sampler chain");
    }
    if (params.greedy || params.temperature <= 0.0f) {
        llama_sampler_chain_add(chain.get(), llama_sampler_init_greedy());
        return chain;
    }
    // The chain owns each sampler once added. Filters first, then temperature, then the draw.
    if (params.top_p < 1.0f) {
        llama_sampler_chain_add(chain.get(), llama_sampler_init_top_p(params.top_p, 1));
    }
    if (params.min_p > 0.0f) {
        llama_sampler_chain_add(chain.get(), llama_sampler_init_min_p(params.min_p, 1));
    }
    llama_sampler_chain_add(chain.get(), llama_sampler_init_temp(params.temperature));
    llama_sampler_chain_add(chain.get(), llama_sampler_init_dist(params.seed));
    return chain;
}

double millis_since(std::chrono::steady_clock::time_point start) {
    return std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count();
}

}  // namespace

// ---- backend -------------------------------------------------------------------------------

void init_backend(const std::string &native_lib_dir, bool verbose) {
    static std::once_flag once;
    static std::string failure;
    g_verbose.store(verbose, std::memory_order_relaxed);
    std::call_once(once, [&] {
        llama_log_set(log_callback, nullptr);
        llama_backend_init();
        ggml_backend_load_all_from_path(native_lib_dir.c_str());
        if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) == nullptr) {
            failure = "no ggml CPU backend found in " + native_lib_dir +
                      ". The app must be packaged with extractNativeLibs enabled "
                      "(packaging.jniLibs.useLegacyPackaging = true).";
        }
    });
    if (!failure.empty()) {
        throw LlamaError(failure);
    }
}

std::string last_native_error() {
    std::lock_guard<std::mutex> lock(g_error_mutex);
    return trimmed(g_last_error);
}

std::string system_info() { return trimmed(llama_print_system_info()); }

// ---- session -------------------------------------------------------------------------------

struct Session::Impl {
    SessionConfig config;
    ModelPtr model;
    ContextPtr context;
    BatchPtr batch;
    const llama_vocab *vocab = nullptr;
    std::mutex generate_mutex;
    // The flag of the generation in flight, read by the abort callback while ggml computes.
    std::atomic<const std::atomic<bool> *> active_cancel{nullptr};
};

namespace {

bool abort_requested(void *data) {
    auto *active = static_cast<std::atomic<const std::atomic<bool> *> *>(data);
    const std::atomic<bool> *flag = active->load(std::memory_order_acquire);
    const bool abort = flag != nullptr && flag->load(std::memory_order_relaxed);
    if (abort) {
        g_abort_requested.store(true, std::memory_order_relaxed);
    }
    return abort;
}

}  // namespace

Session::Session(std::unique_ptr<Impl> impl) : impl_(std::move(impl)) {}

Session::~Session() {
    if (impl_ && impl_->context) {
        // Nothing may call back into freed memory once the context is gone.
        llama_set_abort_callback(impl_->context.get(), nullptr, nullptr);
    }
    // Members are destroyed in reverse order: batch, context, then model.
}

std::unique_ptr<Session> Session::load(const std::string &path, const SessionConfig &config) {
    auto impl = std::make_unique<Impl>();
    impl->config = config;

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    model_params.load_mode = config.use_mmap ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;

    impl->model.reset(llama_model_load_from_file(path.c_str(), model_params));
    if (!impl->model) {
        std::string reason = last_native_error();
        throw LlamaError("could not load the model '" + path + "'" +
                         (reason.empty() ? "" : ": " + reason));
    }
    impl->vocab = llama_model_get_vocab(impl->model.get());

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(config.n_ctx);
    ctx_params.n_batch = static_cast<uint32_t>(std::min(config.n_batch, config.n_ctx));
    ctx_params.n_ubatch = ctx_params.n_batch;
    ctx_params.n_threads = config.n_threads;
    ctx_params.n_threads_batch = config.n_threads;
    ctx_params.no_perf = true;
    // Keep every position of a sliding-window layer (the default). Removing the tail of a prompt to
    // reuse its cached prefix is only valid if the prefix was never evicted from those layers.
    ctx_params.swa_full = true;

    impl->context.reset(llama_init_from_model(impl->model.get(), ctx_params));
    if (!impl->context) {
        std::string reason = last_native_error();
        throw LlamaError("could not create a " + std::to_string(config.n_ctx) +
                         "-token context for the model (probably out of memory)" +
                         (reason.empty() ? "" : ": " + reason));
    }
    llama_set_abort_callback(impl->context.get(), abort_requested, &impl->active_cancel);

    impl->batch.reset(llama_batch_ext_init(impl->context.get()));
    if (!impl->batch) {
        throw LlamaError("could not allocate the token batch");
    }
    return std::unique_ptr<Session>(new Session(std::move(impl)));
}

std::string Session::apply_chat_template(const std::vector<ChatMessage> &messages) const {
    const char *tmpl = llama_model_chat_template(impl_->model.get(), nullptr);
    if (tmpl == nullptr) {
        throw LlamaError("the model has no chat template; build the prompt yourself and use generate()");
    }
    std::vector<llama_chat_message> chat;
    chat.reserve(messages.size());
    size_t total = 0;
    for (const ChatMessage &message : messages) {
        chat.push_back({message.role.c_str(), message.content.c_str()});
        total += message.content.size() + message.role.size();
    }
    std::vector<char> buffer(2 * total + 256);
    int32_t size = llama_chat_apply_template(tmpl, chat.data(), chat.size(), true, buffer.data(),
                                             static_cast<int32_t>(buffer.size()));
    if (size > static_cast<int32_t>(buffer.size())) {
        buffer.resize(static_cast<size_t>(size));
        size = llama_chat_apply_template(tmpl, chat.data(), chat.size(), true, buffer.data(),
                                         static_cast<int32_t>(buffer.size()));
    }
    if (size < 0) {
        throw LlamaError("the model's chat template is not supported by llama.cpp; build the "
                         "prompt yourself and use generate()");
    }
    return std::string(buffer.data(), static_cast<size_t>(size));
}

std::vector<llama_token> Session::tokenize(const std::string &text, bool add_special) const {
    const llama_vocab *vocab = impl_->vocab;
    const int32_t size = static_cast<int32_t>(text.size());
    const int32_t needed = -llama_tokenize(vocab, text.data(), size, nullptr, 0, add_special, true);
    if (needed <= 0) {
        return {};
    }
    std::vector<llama_token> tokens(static_cast<size_t>(needed));
    if (llama_tokenize(vocab, text.data(), size, tokens.data(), needed, add_special, true) < 0) {
        throw LlamaError("could not tokenize the prompt");
    }
    return tokens;
}

GenerationStats Session::generate(const std::vector<llama_token> &prompt, int keep, int retain,
                                  bool render_special, const SamplingParams &sampling,
                                  const std::atomic<bool> &cancel, const PieceSink &sink) {
    std::lock_guard<std::mutex> lock(impl_->generate_mutex);
    llama_context *ctx = impl_->context.get();
    llama_batch_ext *batch = impl_->batch.get();
    const llama_vocab *vocab = impl_->vocab;
    llama_memory_t memory = llama_get_memory(ctx);

    // Clears the cancel flag pointer however we leave.
    struct ActiveCancel {
        std::atomic<const std::atomic<bool> *> &slot;
        ActiveCancel(std::atomic<const std::atomic<bool> *> &s, const std::atomic<bool> *flag) : slot(s) {
            slot.store(flag, std::memory_order_release);
        }
        ~ActiveCancel() {
            slot.store(nullptr, std::memory_order_release);
            g_abort_requested.store(false, std::memory_order_relaxed);
        }
    } active(impl_->active_cancel, &cancel);

    const int n_prompt = static_cast<int>(prompt.size());
    if (n_prompt == 0) {
        throw LlamaError("the prompt is empty or could not be tokenized");
    }
    const int n_ctx = static_cast<int>(llama_n_ctx(ctx));
    if (n_prompt >= n_ctx) {
        throw LlamaError("the prompt needs " + std::to_string(n_prompt) +
                         " tokens but the context holds only " + std::to_string(n_ctx));
    }

    GenerationStats stats;
    stats.prompt_tokens = n_prompt;
    if (cancel.load(std::memory_order_relaxed)) {
        stats.finish = FinishReason::Cancelled;
        stats.resident_tokens = std::max(0, static_cast<int>(llama_memory_seq_pos_max(memory, 0)) + 1);
        return stats;
    }

    // Leaves the first `target` tokens (at most the first `retain` of the prompt) in the cache and
    // removes the rest, or empties the cache if that cannot be done.
    auto settle = [&](int completed) {
        int target = std::min(retain, completed);
        if (target > 0 && (!llama_memory_seq_rm(memory, 0, target, -1) ||
                           llama_memory_seq_pos_max(memory, 0) != target - 1)) {
            target = 0;
        }
        if (target <= 0) {
            llama_memory_clear(memory, false);
            target = 0;
        }
        stats.resident_tokens = target;
    };

    // Prompt tokens known to be completely evaluated and valid in the cache.
    int completed = 0;
    try {
        // Reuse what the caller says is resident, but only as far as the cache agrees. At least one
        // token must be evaluated, because its logits start the reply.
        keep = std::clamp(keep, 0, n_prompt - 1);
        if (keep > 0) {
            const bool resident = llama_memory_seq_pos_min(memory, 0) == 0 &&
                                  llama_memory_seq_pos_max(memory, 0) + 1 >= keep;
            if (!resident || !llama_memory_seq_rm(memory, 0, keep, -1)) {
                keep = 0;
            }
        }
        if (keep == 0) {
            llama_memory_clear(memory, false);
        }
        completed = keep;
        stats.reused_tokens = keep;
        // Never run past the context: shorten the reply instead of failing mid-way.
        const int budget = std::min(sampling.max_tokens, n_ctx - n_prompt);

        SamplerPtr sampler = make_sampler(sampling);

        // Decodes tokens[first, first + count) at consecutive positions starting at `position`.
        auto decode = [&](const llama_token *first, int count, int position) -> int {
            llama_batch_ext_clear(batch);
            for (int i = 0; i < count; ++i) {
                const int32_t index = llama_batch_ext_add_token(batch, 0, first[i]);
                if (index < 0) {
                    throw LlamaError("token batch rejected a token (code " + std::to_string(index) + ")");
                }
                const llama_pos pos = position + i;
                llama_batch_ext_set_pos(batch, index, &pos);
            }
            llama_batch_ext_set_output_logits(batch, count - 1, true);
            return llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        };
        auto fail_decode = [](int code) {
            throw LlamaError("llama_process failed with code " + std::to_string(code));
        };

        // ---- prefill what is not cached yet, in chunks of at most n_batch tokens. A chunk is one
        // ubatch, so an abort drops only the chunk in flight and the finished ones stay resident.
        const auto prefill_start = std::chrono::steady_clock::now();
        const int chunk = static_cast<int>(llama_n_batch(ctx));
        while (completed < n_prompt) {
            const int count = std::min(chunk, n_prompt - completed);
            const int code = decode(prompt.data() + completed, count, completed);
            if (code == 0) {
                completed += count;
            }
            if (code == 2 || (code == 0 && completed < n_prompt && cancel.load(std::memory_order_relaxed))) {
                stats.prefill_ms = millis_since(prefill_start);
                stats.finish = FinishReason::Cancelled;
                settle(completed);
                return stats;
            }
            if (code != 0) {
                fail_decode(code);
            }
        }
        stats.prefill_ms = millis_since(prefill_start);

        // ---- decode, one token at a time
        const auto decode_start = std::chrono::steady_clock::now();
        std::vector<char> piece(256);
        int position = n_prompt;
        stats.finish = FinishReason::Length;
        while (stats.generated_tokens < budget) {
            if (cancel.load(std::memory_order_relaxed)) {
                stats.finish = FinishReason::Cancelled;
                break;
            }
            llama_token token = llama_sampler_sample(sampler.get(), ctx, -1);
            if (llama_vocab_is_eog(vocab, token)) {
                stats.finish = FinishReason::EndOfGeneration;
                break;
            }
            int32_t size = llama_token_to_piece(vocab, token, piece.data(), static_cast<int32_t>(piece.size()),
                                                0, render_special);
            if (size < 0) {
                piece.resize(static_cast<size_t>(-size));
                size = llama_token_to_piece(vocab, token, piece.data(), static_cast<int32_t>(piece.size()),
                                            0, render_special);
            }
            ++stats.generated_tokens;
            if (size > 0 && !sink(piece.data(), static_cast<size_t>(size))) {
                stats.finish = FinishReason::Stopped;
                break;
            }
            if (stats.generated_tokens >= budget) {
                stats.finish = sampling.max_tokens > budget ? FinishReason::ContextFull : FinishReason::Length;
                break;
            }
            const int code = decode(&token, 1, position++);
            if (code == 2 || cancel.load(std::memory_order_relaxed)) {
                stats.finish = FinishReason::Cancelled;
                break;
            }
            if (code != 0) {
                fail_decode(code);
            }
        }
        stats.decode_ms = millis_since(decode_start);
    } catch (...) {
        // Unknown cache state: start clean next time.
        llama_memory_clear(memory, false);
        throw;
    }
    settle(completed);
    return stats;
}

}  // namespace pitcrew

#include <jni.h>
#include "llama.h"
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <limits>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

namespace {
constexpr int kContext = 2048;
constexpr int kBatch = 128;
constexpr size_t kMaxPromptBytes = 131072;
constexpr size_t kMaxOutputBytes = 65536;
constexpr int kEos = 0, kLimit = 1, kCancel = 2, kOverflow = 3, kError = 4;
struct ModelDelete { void operator()(llama_model *p) const { if (p) llama_model_free(p); } };
struct ContextDelete { void operator()(llama_context *p) const { if (p) llama_free(p); } };
struct SamplerDelete { void operator()(llama_sampler *p) const { if (p) llama_sampler_free(p); } };
struct BatchDelete { void operator()(llama_batch_ext *p) const { if (p) llama_batch_ext_free(p); } };
struct Job {
    std::atomic<bool> cancelled{false};
    std::atomic<bool> closed{false};
    std::mutex operation;
    std::unique_ptr<llama_model, ModelDelete> model;
    std::unique_ptr<llama_context, ContextDelete> context;
};
std::mutex registry_mutex;
std::unordered_map<jlong, std::shared_ptr<Job>> jobs;
jlong next_handle = 1;
std::once_flag backend_once;

std::shared_ptr<Job> lookup(jlong handle) {
    std::lock_guard<std::mutex> guard(registry_mutex);
    const auto found = jobs.find(handle);
    return found == jobs.end() ? nullptr : found->second;
}
bool cancelled(void *data) { return static_cast<Job *>(data)->cancelled.load(); }
bool loading(float, void *data) { return !cancelled(data); }
void silent_log(ggml_log_level, const char *, void *) {}

// Return the complete Unicode prefix; a truncated last sequence is held for the next token.
// Invalid sequences, overlong encodings, surrogates, and code points above U+10FFFF fail closed.
size_t utf8_prefix(const std::string &text, bool &valid) {
    size_t i = 0;
    valid = true;
    while (i < text.size()) {
        const auto first = static_cast<unsigned char>(text[i]);
        if (first < 0x80) { ++i; continue; }
        int width = 0;
        uint32_t value = 0;
        if (first >= 0xc2 && first <= 0xdf) { width = 2; value = first & 0x1f; }
        else if (first >= 0xe0 && first <= 0xef) { width = 3; value = first & 0x0f; }
        else if (first >= 0xf0 && first <= 0xf4) { width = 4; value = first & 0x07; }
        else { valid = false; return i; }
        for (int j = 1; j < width; ++j) {
            if (i + j >= text.size()) { return i; }
            const auto part = static_cast<unsigned char>(text[i + j]);
            if ((part & 0xc0) != 0x80) { valid = false; return i; }
            value = (value << 6) | (part & 0x3f);
        }
        if ((width == 2 && value < 0x80) || (width == 3 && value < 0x800) ||
            (width == 4 && value < 0x10000) || (value >= 0xd800 && value <= 0xdfff) || value > 0x10ffff) {
            valid = false; return i;
        }
        i += width;
    }
    return i;
}
bool emit(JNIEnv *env, jobject callback, jmethodID method, const std::string &output, size_t count) {
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(count));
    if (!bytes) { if (env->ExceptionCheck()) env->ExceptionClear(); return false; }
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(count), reinterpret_cast<const jbyte *>(output.data()));
    if (!env->ExceptionCheck()) env->CallVoidMethod(callback, method, bytes);
    env->DeleteLocalRef(bytes);
    if (env->ExceptionCheck()) { env->ExceptionClear(); return false; }
    return true;
}
bool prepare_batch(llama_batch_ext *batch, const llama_token *tokens, int count, int start) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < count; ++i) {
        const int index = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos position = start + i;
        if (index < 0 || !llama_batch_ext_set_pos(batch, index, &position)) return false;
    }
    return llama_batch_ext_set_output_logits(batch, count - 1, true);
}
int run(JNIEnv *env, const std::shared_ptr<Job> &job, jbyteArray input, int max_tokens, jobject callback) {
    if (job->cancelled.load() || job->closed.load()) return kCancel;
    if (!job->model || !input || !callback || max_tokens < 1 || max_tokens > 256) return kError;
    const jsize length = env->GetArrayLength(input);
    if (length <= 0) return kError;
    if (static_cast<size_t>(length) > kMaxPromptBytes) return kOverflow;
    std::string prompt(static_cast<size_t>(length), '\0');
    env->GetByteArrayRegion(input, 0, length, reinterpret_cast<jbyte *>(prompt.data()));
    if (env->ExceptionCheck()) { env->ExceptionClear(); return kError; }
    bool valid;
    if (utf8_prefix(prompt, valid) != prompt.size() || !valid) return kError;
    const llama_vocab *vocab = llama_model_get_vocab(job->model.get());
    std::vector<llama_token> tokens(kContext);
    const int count = llama_tokenize(vocab, prompt.data(), length, tokens.data(), kContext, true, true);
    if (count < 0 || count + max_tokens > kContext) return kOverflow;
    if (count == 0) return kError;
    jclass klass = env->GetObjectClass(callback);
    if (!klass) { if (env->ExceptionCheck()) env->ExceptionClear(); return kError; }
    jmethodID method = env->GetMethodID(klass, "onBytes", "([B)V");
    env->DeleteLocalRef(klass);
    if (!method || env->ExceptionCheck()) { env->ExceptionClear(); return kError; }
    // Every generation starts with a fresh context. No prompt or KV state survives a request.
    job->context.reset();
    auto params = llama_context_default_params();
    params.n_ctx = kContext;
    params.n_batch = kBatch;
    params.n_ubatch = kBatch;
    params.n_seq_max = 1;
    params.n_threads = static_cast<int>(std::max(1u, std::min(4u, std::thread::hardware_concurrency())));
    params.n_threads_batch = params.n_threads;
    params.no_perf = true;
    params.offload_kqv = false;
    params.op_offload = false;
    params.abort_callback = cancelled;
    params.abort_callback_data = job.get();
    job->context.reset(llama_init_from_model(job->model.get(), params));
    if (job->cancelled.load()) return kCancel;
    if (!job->context) return kError;
    std::unique_ptr<llama_batch_ext, BatchDelete> batch(llama_batch_ext_init(job->context.get()));
    if (!batch) return kError;
    auto sp = llama_sampler_chain_default_params();
    sp.no_perf = true;
    std::unique_ptr<llama_sampler, SamplerDelete> sampler(llama_sampler_chain_init(sp));
    if (!sampler) return kError;
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(20));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(0.8f, 1));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(42));
    for (int offset = 0; offset < count; offset += kBatch) {
        if (job->cancelled.load()) return kCancel;
        const int size = std::min(kBatch, count - offset);
        if (!prepare_batch(batch.get(), tokens.data() + offset, size, offset)) return kError;
        if (llama_process(job->context.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0)
            return job->cancelled.load() ? kCancel : kError;
    }
    std::string output;
    size_t emitted = 0;
    for (int i = 0; i < max_tokens; ++i) {
        if (job->cancelled.load()) return kCancel;
        const llama_token token = llama_sampler_sample(sampler.get(), job->context.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) return kEos;
        std::vector<char> piece(256);
        int size = llama_token_to_piece(vocab, token, piece.data(), static_cast<int>(piece.size()), 0, false);
        if (size < 0) {
            if (size == std::numeric_limits<int>::min() || static_cast<size_t>(-size) > kMaxOutputBytes) return kError;
            piece.resize(static_cast<size_t>(-size));
            size = llama_token_to_piece(vocab, token, piece.data(), static_cast<int>(piece.size()), 0, false);
        }
        if (size < 0 || output.size() + static_cast<size_t>(size) > kMaxOutputBytes) return kError;
        output.append(piece.data(), static_cast<size_t>(size));
        const size_t prefix = utf8_prefix(output, valid);
        if (!valid) return kError;
        if (prefix > emitted) {
            if (job->cancelled.load()) return kCancel;
            if (!emit(env, callback, method, output, prefix)) return kError;
            emitted = prefix;
        }
        if (job->cancelled.load()) return kCancel;
        if (i + 1 == max_tokens) return kLimit;
        if (!prepare_batch(batch.get(), &token, 1, count + i)) return kError;
        if (llama_process(job->context.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0)
            return job->cancelled.load() ? kCancel : kError;
    }
    return kLimit;
}
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_samantha_assistant_NativeLlm_create(JNIEnv *, jobject) {
    try {
        std::call_once(backend_once, [] { llama_log_set(silent_log, nullptr); llama_backend_init(); });
        auto job = std::make_shared<Job>();
        std::lock_guard<std::mutex> guard(registry_mutex);
        if (next_handle == std::numeric_limits<jlong>::max()) return 0;
        const jlong handle = next_handle++;
        jobs.emplace(handle, std::move(job));
        return handle;
    } catch (...) { return 0; }
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_samantha_assistant_NativeLlm_load(JNIEnv *env, jobject, jlong handle, jstring path) {
    try {
        auto job = lookup(handle);
        if (!job || !path) return JNI_FALSE;
        std::lock_guard<std::mutex> guard(job->operation);
        if (job->cancelled.load() || job->closed.load() || job->model) return JNI_FALSE;
        const char *chars = env->GetStringUTFChars(path, nullptr);
        if (!chars) { if (env->ExceptionCheck()) env->ExceptionClear(); return JNI_FALSE; }
        // Release JVM storage even if allocating a C++ path string throws.
        std::string file;
        try { file.assign(chars); } catch (...) { env->ReleaseStringUTFChars(path, chars); throw; }
        env->ReleaseStringUTFChars(path, chars);
        auto params = llama_model_default_params();
        params.n_gpu_layers = 0;
        params.load_mode = LLAMA_LOAD_MODE_MMAP;
        params.progress_callback = loading;
        params.progress_callback_user_data = job.get();
        job->model.reset(llama_model_load_from_file(file.c_str(), params));
        if (job->cancelled.load()) { job->model.reset(); return JNI_FALSE; }
        return job->model ? JNI_TRUE : JNI_FALSE;
    } catch (...) { return JNI_FALSE; }
}
extern "C" JNIEXPORT jint JNICALL
Java_com_samantha_assistant_NativeLlm_generate(JNIEnv *env, jobject, jlong handle, jbyteArray prompt, jint maximum, jobject callback) {
    try {
        auto job = lookup(handle);
        if (!job) return kError;
        std::lock_guard<std::mutex> guard(job->operation);
        const int result = run(env, job, prompt, maximum, callback);
        job->context.reset();
        return result;
    } catch (...) { if (env->ExceptionCheck()) env->ExceptionClear(); return kError; }
}
extern "C" JNIEXPORT void JNICALL
Java_com_samantha_assistant_NativeLlm_cancel(JNIEnv *, jobject, jlong handle) {
    try { auto job = lookup(handle); if (job) job->cancelled.store(true); } catch (...) {}
}
extern "C" JNIEXPORT void JNICALL
Java_com_samantha_assistant_NativeLlm_close(JNIEnv *, jobject, jlong handle) {
    try {
        std::shared_ptr<Job> job;
        {
            std::lock_guard<std::mutex> guard(registry_mutex);
            auto found = jobs.find(handle);
            if (found == jobs.end()) return;
            job = found->second;
            job->cancelled.store(true);
            job->closed.store(true);
            jobs.erase(found);
        }
        // Shared ownership protects lookup/cancel while this operation waits for decode/load.
        std::lock_guard<std::mutex> guard(job->operation);
        job->context.reset();
        job->model.reset();
    } catch (...) {}
}

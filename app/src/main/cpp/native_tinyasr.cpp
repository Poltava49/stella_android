#include <jni.h>
#include "tinyasr/tinyasr.h"

#include <array>
#include <cstdint>
#include <limits>
#include <memory>
#include <mutex>
#include <new>
#include <string>
#include <thread>
#include <unordered_map>
#include <utility>

namespace {
constexpr std::size_t kMaxEvent = 16384;
constexpr std::size_t kInputBytes = 3200;
constexpr std::size_t kSamples = 1600;
static_assert(sizeof(float) == 4, "TinyASR requires float32");

enum class Kind { Models, Session };
struct Record {
    explicit Record(Kind value) : kind(value), worker(std::this_thread::get_id()) {}
    virtual ~Record() = default;
    Kind kind;
    std::thread::id worker;
    jobject issuer = nullptr;
    jobject wrapper = nullptr;
    bool busy = false;
    bool closed = false;
};
struct ModelsRecord : Record {
    ModelsRecord() : Record(Kind::Models) {}
    tinyasr_models* models = nullptr;
    std::size_t children = 0;
};

void wipe(void* address, std::size_t length) noexcept {
    auto* bytes = static_cast<volatile unsigned char*>(address);
    while (length != 0) { *bytes++ = 0; --length; }
}
struct SessionRecord : Record {
    explicit SessionRecord(std::shared_ptr<ModelsRecord> value)
        : Record(Kind::Session), parent(std::move(value)) {}
    ~SessionRecord() override {
        wipe(input.data(), input.size());
        wipe(samples.data(), samples.size() * sizeof(float));
    }
    std::shared_ptr<ModelsRecord> parent;
    tinyasr_session* session = nullptr;
    std::array<std::uint8_t, kInputBytes> input{};
    std::array<float, kSamples> samples{};
};
struct ScratchWipe {
    explicit ScratchWipe(SessionRecord& value) : record(value) {}
    ~ScratchWipe() {
        wipe(record.input.data(), record.input.size());
        wipe(record.samples.data(), record.samples.size() * sizeof(float));
    }
    SessionRecord& record;
};

std::mutex registryMutex;
std::unordered_map<jlong, std::shared_ptr<Record>> registry;
jfieldID modelsHandle = nullptr;
jfieldID sessionHandle = nullptr;
jclass modelsClass = nullptr;
jclass sessionClass = nullptr;

jlong keyOf(const Record* record) noexcept {
    return static_cast<jlong>(reinterpret_cast<std::uintptr_t>(record));
}
void fail(JNIEnv* env, const char* type, const char* message) noexcept {
    if (env->ExceptionCheck()) return;
    jclass exceptionClass = env->FindClass(type);
    if (exceptionClass == nullptr) return;
    env->ThrowNew(exceptionClass, message);
    env->DeleteLocalRef(exceptionClass);
}
void invalid(JNIEnv* env) noexcept {
    fail(env, "java/lang/IllegalStateException", "Invalid TinyASR resource lifecycle");
}
void engineError(JNIEnv* env) noexcept {
    fail(env, "java/lang/IllegalStateException", "TinyASR engine failure");
}

template <class Result, class Action>
Result boundary(JNIEnv* env, Result denied, Action&& action) noexcept {
    if (env->ExceptionCheck()) return denied;
    try { return action(); }
    catch (const std::bad_alloc&) {
        fail(env, "java/lang/OutOfMemoryError", "TinyASR allocation failed");
    } catch (...) {
        fail(env, "java/lang/IllegalStateException", "TinyASR adapter failure");
    }
    return denied;
}

// Only the short lookup/lifecycle mutations below hold the registry mutex.
// JNI identity calls and all Rust FFI execute after the mutex is released.
std::shared_ptr<Record> lookup(JNIEnv* env, jobject issuer, jobject wrapper, Kind kind) {
    if (wrapper == nullptr || issuer == nullptr ||
        !env->IsInstanceOf(wrapper, kind == Kind::Models ? modelsClass : sessionClass)) {
        invalid(env); return {};
    }
    if (env->ExceptionCheck()) return {};
    const jlong key = env->GetLongField(wrapper, kind == Kind::Models ? modelsHandle : sessionHandle);
    if (env->ExceptionCheck()) return {};
    std::shared_ptr<Record> record;
    {
        std::lock_guard<std::mutex> lock(registryMutex);
        const auto found = registry.find(key);
        if (found != registry.end()) record = found->second;
    }
    if (!record || record->kind != kind || record->worker != std::this_thread::get_id()) {
        invalid(env); return {};
    }
    if (!env->IsSameObject(record->issuer, issuer) || !env->IsSameObject(record->wrapper, wrapper)) {
        invalid(env); return {};
    }
    bool accepted = false;
    {
        std::lock_guard<std::mutex> lock(registryMutex);
        if (!record->closed && !record->busy) { record->busy = true; accepted = true; }
    }
    if (!accepted) { invalid(env); return {}; }
    return record;
}
struct Operation {
    explicit Operation(std::shared_ptr<Record> value) : record(std::move(value)) {}
    ~Operation() {
        if (record) {
            std::lock_guard<std::mutex> lock(registryMutex);
            record->busy = false;
        }
    }
    std::shared_ptr<Record> record;
};

void deleteReferences(JNIEnv* env, Record& record) noexcept {
    if (record.wrapper != nullptr) env->DeleteGlobalRef(record.wrapper);
    if (record.issuer != nullptr) env->DeleteGlobalRef(record.issuer);
    record.wrapper = nullptr;
    record.issuer = nullptr;
}
struct Acquisition {
    Acquisition(JNIEnv* value, std::shared_ptr<Record> resource) : env(value), record(std::move(resource)) {}
    ~Acquisition() {
        if (committed) return;
        if (record->kind == Kind::Models) {
            auto& own = static_cast<ModelsRecord&>(*record);
            if (own.models != nullptr) tinyasr_free(own.models);
        } else {
            auto& own = static_cast<SessionRecord&>(*record);
            if (own.session != nullptr) tinyasr_session_free(own.session);
        }
        if (inserted) {
            std::lock_guard<std::mutex> lock(registryMutex);
            registry.erase(keyOf(record.get()));
        }
        deleteReferences(env, *record);
    }
    bool prepare(jobject issuer, jobject wrapper) {
        const bool models = record->kind == Kind::Models;
        if (issuer == nullptr || wrapper == nullptr ||
            !env->IsInstanceOf(wrapper, models ? modelsClass : sessionClass)) {
            invalid(env); return false;
        }
        if (env->ExceptionCheck()) return false;
        const jlong existing = env->GetLongField(wrapper, models ? modelsHandle : sessionHandle);
        if (env->ExceptionCheck()) return false;
        if (existing != 0) { invalid(env); return false; }
        record->issuer = env->NewGlobalRef(issuer);
        if (record->issuer == nullptr || env->ExceptionCheck()) return false;
        record->wrapper = env->NewGlobalRef(wrapper);
        if (record->wrapper == nullptr || env->ExceptionCheck()) return false;
        {
            std::lock_guard<std::mutex> lock(registryMutex);
            inserted = registry.emplace(keyOf(record.get()), record).second;
        }
        if (!inserted) invalid(env);
        return inserted;
    }
    JNIEnv* env;
    std::shared_ptr<Record> record;
    bool inserted = false;
    bool committed = false;
};

bool utf8(const unsigned char* bytes, std::size_t length) noexcept {
    std::size_t i = 0;
    while (i < length) {
        std::uint32_t value = bytes[i++];
        if (value <= 0x7f) continue;
        std::size_t continuation;
        std::uint32_t minimum;
        if (value >= 0xc2 && value <= 0xdf) { continuation = 1; minimum = 0x80; value &= 0x1f; }
        else if (value >= 0xe0 && value <= 0xef) { continuation = 2; minimum = 0x800; value &= 0x0f; }
        else if (value >= 0xf0 && value <= 0xf4) { continuation = 3; minimum = 0x10000; value &= 0x07; }
        else return false;
        if (continuation > length - i) return false;
        while (continuation-- != 0) {
            const unsigned char next = bytes[i++];
            if ((next & 0xc0) != 0x80) return false;
            value = (value << 6) | (next & 0x3f);
        }
        if (value < minimum || value > 0x10ffff || (value >= 0xd800 && value <= 0xdfff)) return false;
    }
    return true;
}
std::string pathBytes(JNIEnv* env, jbyteArray array) {
    if (array == nullptr) { invalid(env); return {}; }
    const jsize length = env->GetArrayLength(array);
    if (env->ExceptionCheck()) return {};
    if (length <= 0) { invalid(env); return {}; }
    std::string path(static_cast<std::size_t>(length), '\0');
    env->GetByteArrayRegion(array, 0, length, reinterpret_cast<jbyte*>(path.data()));
    if (env->ExceptionCheck()) return {};
    if (path.find('\0') != std::string::npos ||
        !utf8(reinterpret_cast<const unsigned char*>(path.data()), path.size())) {
        invalid(env); return {};
    }
    return path;
}
jbyteArray events(JNIEnv* env, const char* borrowed) {
    if (borrowed == nullptr) { engineError(env); return nullptr; }
    std::size_t length = 0;
    while (length <= kMaxEvent && borrowed[length] != '\0') ++length;
    if (length == 0 || length > kMaxEvent ||
        !utf8(reinterpret_cast<const unsigned char*>(borrowed), length)) {
        engineError(env); return nullptr;
    }
    jbyteArray output = env->NewByteArray(static_cast<jsize>(length));
    if (output == nullptr || env->ExceptionCheck()) return nullptr;
    env->SetByteArrayRegion(output, 0, static_cast<jsize>(length), reinterpret_cast<const jbyte*>(borrowed));
    if (env->ExceptionCheck()) { env->DeleteLocalRef(output); return nullptr; }
    return output; // CAPI owns borrowed; no bytes_free exists and no next Session call has occurred.
}

jlong load(JNIEnv* env, jobject issuer, jobject wrapper, jbyteArray asr, jbyteArray vad) {
    return boundary<jlong>(env, 0, [&]() -> jlong {
        if (tinyasr_version() != 10) { engineError(env); return 0; }
        const std::string asrPath = pathBytes(env, asr);
        if (env->ExceptionCheck()) return 0;
        const std::string vadPath = pathBytes(env, vad);
        if (env->ExceptionCheck()) return 0;
        auto record = std::make_shared<ModelsRecord>();
        Acquisition pending(env, record);
        if (!pending.prepare(issuer, wrapper)) return 0;
        std::array<char, 512> error{};
        record->models = tinyasr_load_file(asrPath.c_str(), vadPath.c_str(), error.data(), error.size());
        if (record->models == nullptr) { engineError(env); return 0; }
        bool russian = false;
        const std::uint32_t languages = tinyasr_lang_count(record->models);
        for (std::uint32_t i = 0; i < languages; ++i) {
            const char* language = tinyasr_lang(record->models, i);
            if (language != nullptr && language[0] == 'r' && language[1] == 'u' && language[2] == '\0') russian = true;
        }
        if (!russian) { engineError(env); return 0; }
        tinyasr_set_threads(record->models, 1);
        const jlong key = keyOf(record.get());
        env->SetLongField(wrapper, modelsHandle, key);
        if (env->ExceptionCheck()) return 0;
        pending.committed = true;
        return key;
    });
}
jlong newSession(JNIEnv* env, jobject issuer, jobject wrapper, jobject models) {
    return boundary<jlong>(env, 0, [&]() -> jlong {
        auto parent = lookup(env, issuer, models, Kind::Models);
        if (!parent) return 0;
        Operation operation(parent);
        auto own = std::static_pointer_cast<ModelsRecord>(parent);
        if (own->children == std::numeric_limits<std::size_t>::max()) { invalid(env); return 0; }
        auto record = std::make_shared<SessionRecord>(own);
        Acquisition pending(env, record);
        if (!pending.prepare(issuer, wrapper)) return 0;
        std::array<char, 512> error{};
        record->session = tinyasr_session_new(own->models, "ru", nullptr, 1, 0, error.data(), error.size());
        if (record->session == nullptr) { engineError(env); return 0; }
        const jlong key = keyOf(record.get());
        env->SetLongField(wrapper, sessionHandle, key);
        if (env->ExceptionCheck()) return 0;
        ++own->children; // Same owning worker; no allocation after the child becomes visible.
        pending.committed = true;
        return key;
    });
}
jbyteArray push(JNIEnv* env, jobject issuer, jobject wrapper, jbyteArray pcm, jint offset, jint count) {
    return boundary<jbyteArray>(env, nullptr, [&]() -> jbyteArray {
        auto record = lookup(env, issuer, wrapper, Kind::Session);
        if (!record) return nullptr;
        Operation operation(record);
        auto own = std::static_pointer_cast<SessionRecord>(record);
        ScratchWipe erase(*own);
        if (pcm == nullptr) { invalid(env); return nullptr; }
        const jsize length = env->GetArrayLength(pcm);
        if (env->ExceptionCheck()) return nullptr;
        if (offset < 0 || count < 2 || count > static_cast<jint>(kInputBytes) || count % 2 != 0 ||
            count > length || offset > length - count) { invalid(env); return nullptr; }
        env->GetByteArrayRegion(pcm, offset, count, reinterpret_cast<jbyte*>(own->input.data()));
        if (env->ExceptionCheck()) return nullptr;
        for (jint i = 0; i < count / 2; ++i) {
            int value = static_cast<int>(own->input[2 * i]) | (static_cast<int>(own->input[2 * i + 1]) << 8);
            if (value >= 32768) value -= 65536;
            own->samples[static_cast<std::size_t>(i)] = static_cast<float>(value) / 32768.0f;
        }
        const char* borrowed = tinyasr_session_push(own->session, own->samples.data(), static_cast<std::size_t>(count / 2));
        return events(env, borrowed);
    });
}
jbyteArray finish(JNIEnv* env, jobject issuer, jobject wrapper) {
    return boundary<jbyteArray>(env, nullptr, [&]() -> jbyteArray {
        auto record = lookup(env, issuer, wrapper, Kind::Session);
        if (!record) return nullptr;
        Operation operation(record);
        auto own = std::static_pointer_cast<SessionRecord>(record);
        ScratchWipe erase(*own);
        return events(env, tinyasr_session_finish(own->session));
    });
}
void closeSession(JNIEnv* env, jobject issuer, jobject wrapper) {
    boundary<int>(env, 0, [&]() -> int {
        auto record = lookup(env, issuer, wrapper, Kind::Session);
        if (!record) return 0;
        Operation operation(record);
        auto own = std::static_pointer_cast<SessionRecord>(record);
        ScratchWipe erase(*own);
        tinyasr_session_free(own->session);
        own->session = nullptr;
        {
            std::lock_guard<std::mutex> lock(registryMutex);
            --own->parent->children;
            record->closed = true;
            registry.erase(keyOf(record.get()));
        }
        env->SetLongField(wrapper, sessionHandle, 0);
        deleteReferences(env, *record);
        return 0;
    });
}
void closeModels(JNIEnv* env, jobject issuer, jobject wrapper) {
    boundary<int>(env, 0, [&]() -> int {
        auto record = lookup(env, issuer, wrapper, Kind::Models);
        if (!record) return 0;
        Operation operation(record);
        auto own = std::static_pointer_cast<ModelsRecord>(record);
        if (own->children != 0) { invalid(env); return 0; }
        tinyasr_free(own->models);
        own->models = nullptr;
        {
            std::lock_guard<std::mutex> lock(registryMutex);
            record->closed = true;
            registry.erase(keyOf(record.get()));
        }
        env->SetLongField(wrapper, modelsHandle, 0);
        deleteReferences(env, *record);
        return 0;
    });
}

void deleteClasses(JNIEnv* env) noexcept {
    if (modelsClass != nullptr) env->DeleteGlobalRef(modelsClass);
    if (sessionClass != nullptr) env->DeleteGlobalRef(sessionClass);
    modelsClass = nullptr;
    sessionClass = nullptr;
}
} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) return JNI_ERR;
    return boundary<jint>(env, JNI_ERR, [&]() -> jint {
        jclass bridge = env->FindClass("com/samantha/assistant/TinyAsrNativeBridge");
        if (bridge == nullptr) return JNI_ERR;
        jclass models = env->FindClass("com/samantha/assistant/TinyAsrNativeBridge$ModelsImpl");
        if (models == nullptr) return JNI_ERR;
        jclass session = env->FindClass("com/samantha/assistant/TinyAsrNativeBridge$SessionImpl");
        if (session == nullptr) return JNI_ERR;
        modelsHandle = env->GetFieldID(models, "nativeHandle", "J");
        if (modelsHandle == nullptr) return JNI_ERR;
        sessionHandle = env->GetFieldID(session, "nativeHandle", "J");
        if (sessionHandle == nullptr) return JNI_ERR;
        modelsClass = static_cast<jclass>(env->NewGlobalRef(models));
        if (modelsClass == nullptr) return JNI_ERR;
        sessionClass = static_cast<jclass>(env->NewGlobalRef(session));
        if (sessionClass == nullptr) { deleteClasses(env); return JNI_ERR; }
        const JNINativeMethod methods[] = {
            {const_cast<char*>("nLoad"), const_cast<char*>("(Lcom/samantha/assistant/TinyAsrNativeBridge$ModelsImpl;[B[B)J"), reinterpret_cast<void*>(load)},
            {const_cast<char*>("nNewSession"), const_cast<char*>("(Lcom/samantha/assistant/TinyAsrNativeBridge$SessionImpl;Lcom/samantha/assistant/TinyAsrNativeBridge$ModelsImpl;)J"), reinterpret_cast<void*>(newSession)},
            {const_cast<char*>("nPush"), const_cast<char*>("(Lcom/samantha/assistant/TinyAsrNativeBridge$SessionImpl;[BII)[B"), reinterpret_cast<void*>(push)},
            {const_cast<char*>("nFinish"), const_cast<char*>("(Lcom/samantha/assistant/TinyAsrNativeBridge$SessionImpl;)[B"), reinterpret_cast<void*>(finish)},
            {const_cast<char*>("nCloseSession"), const_cast<char*>("(Lcom/samantha/assistant/TinyAsrNativeBridge$SessionImpl;)V"), reinterpret_cast<void*>(closeSession)},
            {const_cast<char*>("nCloseModels"), const_cast<char*>("(Lcom/samantha/assistant/TinyAsrNativeBridge$ModelsImpl;)V"), reinterpret_cast<void*>(closeModels)},
        };
        const jint registered = env->RegisterNatives(bridge, methods, static_cast<jint>(sizeof(methods) / sizeof(methods[0])));
        if (registered != JNI_OK || env->ExceptionCheck()) { deleteClasses(env); return JNI_ERR; }
        env->DeleteLocalRef(session);
        env->DeleteLocalRef(models);
        env->DeleteLocalRef(bridge);
        return JNI_VERSION_1_6;
    });
}

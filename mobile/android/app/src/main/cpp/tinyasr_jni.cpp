#include <jni.h>
#include <zlib.h>
#include "tinyasr_window.h"
#include <memory>

namespace {
/** Weights are kept as downloaded, so the pack matches the published hashes. */
std::vector<uint8_t> unpack(JNIEnv *env, jstring value) {
    const char *path = env->GetStringUTFChars(value, nullptr);
    if (!path) throw std::runtime_error("JNI path");
    const std::unique_ptr<gzFile_s, decltype(&gzclose)> file(gzopen(path, "rb"), gzclose);
    env->ReleaseStringUTFChars(value, path);
    if (!file) throw std::runtime_error("Cannot open TinyASR weights");
    gzbuffer(file.get(), 1 << 18);
    std::vector<uint8_t> bytes;
    size_t used = 0;
    for (;;) {
        if (used == bytes.size()) bytes.resize(used ? used * 3 / 2 : 40 << 20);
        const int count = gzread(file.get(), bytes.data() + used, static_cast<unsigned>(std::min<size_t>(bytes.size() - used, 1 << 24)));
        if (count < 0) throw std::runtime_error("Damaged TinyASR weights");
        if (count == 0) break;
        used += count;
    }
    bytes.resize(used);
    return bytes;
}

struct Session {
    std::unique_ptr<tinyasr_models, decltype(&tinyasr_free)> models{nullptr, tinyasr_free};
    std::unique_ptr<TinylidModel, decltype(&tinylid_free)> lid{nullptr, tinylid_free};
    std::atomic<bool> stop{false};
    std::string language;
};

void fail(JNIEnv *env, const char *message) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}

/** Big endian, for DataInputStream. */
struct Bytes {
    std::vector<jbyte> data;
    void number(int32_t value) { for (int shift = 24; shift >= 0; shift -= 8) data.push_back(static_cast<jbyte>(value >> shift)); }
    void text(const std::string &value) { number(static_cast<int32_t>(value.size())); data.insert(data.end(), value.begin(), value.end()); }
};
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_org_amicoscript_phase0_TinyNative_open(JNIEnv *env, jobject, jstring asr, jstring vad, jstring lid, jint threads, jstring language) {
    try {
        auto session = std::make_unique<Session>();
        const auto voice = unpack(env, vad);
        {
            const auto weights = unpack(env, asr);
            char error[256] = "";
            session->models.reset(tinyasr_load(weights.data(), weights.size(), voice.data(), voice.size(), error, sizeof error));
            if (!session->models) throw std::runtime_error(error);
        }
        const auto weights = unpack(env, lid);
        session->lid.reset(tinylid_load(weights.data(), weights.size()));
        if (!session->lid || tinylid_set_vad(session->lid.get(), voice.data(), voice.size()) != 0) throw std::runtime_error("Language model unavailable");
        tinyasr_set_threads(session->models.get(), threads);
        tinylid_set_threads(session->lid.get(), threads);
        if (language) {
            const char *code = env->GetStringUTFChars(language, nullptr);
            if (!code) return 0;
            session->language = code;
            env->ReleaseStringUTFChars(language, code);
        }
        return reinterpret_cast<jlong>(session.release());
    } catch (const std::exception &error) { fail(env, error.what()); return 0; }
}

/** Language, how many stretches needed a second reading, the words (start and end in milliseconds, text), then the voice heard. Null after cancel. */
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_amicoscript_phase0_TinyNative_decode(JNIEnv *env, jobject, jlong handle, jfloatArray input) {
    auto &s = *reinterpret_cast<Session *>(handle);
    try {
        std::vector<float> pcm(env->GetArrayLength(input));
        env->GetFloatArrayRegion(input, 0, static_cast<jsize>(pcm.size()), pcm.data());
        const auto result = tiny::Window(s.models.get(), s.lid.get(), s.stop, pcm.data(), pcm.size()).run(s.language);
        Bytes out;
        out.text(result.language);
        out.number(result.rescued);
        out.number(static_cast<int32_t>(result.words.size()));
        for (const auto &word : result.words) {
            out.number(static_cast<int32_t>(std::lround(word.start * 1000)));
            out.number(static_cast<int32_t>(std::lround(word.end * 1000)));
            out.text(word.text);
        }
        out.number(static_cast<int32_t>(std::lround(result.heard.seconds * 1000)));
        out.number(static_cast<int32_t>(result.heard.unknown.size()));
        for (const auto &[code, seconds, sure] : result.heard.unknown) {
            out.text(code);
            out.number(static_cast<int32_t>(std::lround(seconds * 1000)));
            out.number(static_cast<int32_t>(std::lround(sure * 1000)));
        }
        auto array = env->NewByteArray(static_cast<jsize>(out.data.size()));
        if (array) env->SetByteArrayRegion(array, 0, static_cast<jsize>(out.data.size()), out.data.data());
        return array;
    } catch (const tiny::Cancelled &) { return nullptr;
    } catch (const std::exception &error) { fail(env, error.what()); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_org_amicoscript_phase0_TinyNative_cancel(JNIEnv *, jobject, jlong handle) { reinterpret_cast<Session *>(handle)->stop = true; }

extern "C" JNIEXPORT void JNICALL
Java_org_amicoscript_phase0_TinyNative_close(JNIEnv *, jobject, jlong handle) { delete reinterpret_cast<Session *>(handle); }

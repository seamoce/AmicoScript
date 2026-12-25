#include <jni.h>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <vector>
#include "whisper.h"

namespace {
struct Session {
    whisper_context * ctx;
    std::atomic<bool> stop {false};
};
void discard_log(ggml_log_level, const char *, void *) {}
void number(std::vector<uint8_t> & out, int32_t n) {
    auto bits = static_cast<uint32_t>(n);
    for (int shift = 24; shift >= 0; shift -= 8) out.push_back((bits >> shift) & 255);
}
void text(std::vector<uint8_t> & out, const char * s) {
    auto len = s ? std::strlen(s) : 0;
    number(out, static_cast<int32_t>(len));
    if (len) out.insert(out.end(), s, s + len);
}
int32_t time_cs(int64_t value) {
    return value < 0 || value > 6000 ? -1 : static_cast<int32_t>(value);
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_amicoscript_phase0_WhisperNative_open(JNIEnv * env, jobject, jstring path) {
    whisper_log_set(discard_log, nullptr);
    auto config = whisper_context_default_params();
    config.use_gpu = false;
    config.flash_attn = false;
    const auto name = env->GetStringUTFChars(path, nullptr);
    if (!name) return 0;
    auto ctx = whisper_init_from_file_with_params(name, config);
    env->ReleaseStringUTFChars(path, name);
    return ctx ? reinterpret_cast<jlong>(new Session{ctx}) : 0;
}

extern "C" JNIEXPORT void JNICALL
Java_org_amicoscript_phase0_WhisperNative_cancel(JNIEnv *, jobject, jlong handle) {
    reinterpret_cast<Session *>(handle)->stop.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_org_amicoscript_phase0_WhisperNative_close(JNIEnv *, jobject, jlong handle) {
    auto s = reinterpret_cast<Session *>(handle);
    whisper_free(s->ctx);
    delete s;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_amicoscript_phase0_WhisperNative_decode(JNIEnv * env, jobject, jlong handle, jfloatArray pcm, jint threads) {
    auto s = reinterpret_cast<Session *>(handle);
    const auto size = env->GetArrayLength(pcm);
    if (size <= 0 || size > 480000 || s->stop.load()) return nullptr;
    std::vector<float> samples(size);
    env->GetFloatArrayRegion(pcm, 0, size, samples.data());
    if (env->ExceptionCheck()) return nullptr;
    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads;
    params.language = "auto";
    params.translate = false;
    params.no_context = true;
    params.token_timestamps = true;
    params.temperature = 0;
    params.temperature_inc = 0;
    params.greedy.best_of = 1;
    params.print_progress = params.print_realtime = params.print_timestamps = params.print_special = false;
    params.abort_callback = [](void * data) { return static_cast<Session *>(data)->stop.load(); };
    params.abort_callback_user_data = s;
    if (whisper_full(s->ctx, params, samples.data(), size) != 0 || s->stop.load()) return nullptr;

    std::vector<uint8_t> out;
    const int lang = whisper_full_lang_id(s->ctx);
    text(out, lang >= 0 ? whisper_lang_str(lang) : nullptr);
    const int segments = whisper_full_n_segments(s->ctx);
    number(out, segments);
    for (int i = 0; i < segments; ++i) {
        number(out, time_cs(whisper_full_get_segment_t0(s->ctx, i)));
        number(out, time_cs(whisper_full_get_segment_t1(s->ctx, i)));
        text(out, whisper_full_get_segment_text(s->ctx, i));
        const auto tokens = whisper_full_n_tokens(s->ctx, i);
        const auto eot = whisper_token_eot(s->ctx);
        int count = 0;
        for (int j = 0; j < tokens; ++j) if (whisper_full_get_token_id(s->ctx, i, j) < eot) ++count;
        number(out, count);
        for (int j = 0; j < tokens; ++j) {
            auto info = whisper_full_get_token_data(s->ctx, i, j);
            if (info.id >= eot) continue;
            number(out, time_cs(info.t0));
            number(out, time_cs(info.t1));
            text(out, whisper_full_get_token_text(s->ctx, i, j));
        }
    }
    auto bytes = env->NewByteArray(static_cast<jsize>(out.size()));
    if (bytes) env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte *>(out.data()));
    return bytes;
}

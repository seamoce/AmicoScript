#include <jni.h>
#include <dlfcn.h>
// The pinned sherpa AAR already packages ONNX Runtime 1.28.2. Resolve it at run time instead of shipping a second copy.
#define ORT_API_MANUAL_INIT
#include <onnxruntime_cxx_api.h>
#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
constexpr int64_t kBands = 128, kVocabulary = 16384, kLabels = 14965, kEnd = 3, kMaxTokens = 512, kLayers = 4;
constexpr size_t kCache = 4 * kLayers;

void loadRuntime() {
    static const bool ready = [] {
        void *library = dlopen("libonnxruntime.so", RTLD_NOW | RTLD_LOCAL); // process lifetime, shared with sherpa
        auto base = library ? reinterpret_cast<decltype(&OrtGetApiBase)>(dlsym(library, "OrtGetApiBase")) : nullptr;
        const OrtApi *api = base ? base()->GetApi(ORT_API_VERSION) : nullptr;
        if (!api) throw std::runtime_error("ONNX Runtime API unavailable");
        Ort::InitApi(api);
        return true;
    }();
    (void) ready;
}

struct Session {
    Ort::Env env{ORT_LOGGING_LEVEL_ERROR, "amico-cohere"};
    Ort::MemoryInfo cpu = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
    Ort::RunOptions run;
    std::atomic<bool> stop{false};
    Ort::Session encoder{nullptr}, decoder{nullptr};
    std::vector<Ort::Value> encoded; // hidden state, word label logits, word boundary logits of the last window

    Session(const std::string &encoderPath, const std::string &decoderPath, int threads) {
        Ort::SessionOptions options;
        options.SetIntraOpNumThreads(threads);
        encoder = Ort::Session(env, encoderPath.c_str(), options);
        decoder = Ort::Session(env, decoderPath.c_str(), options);
    }

    const float *head(size_t index, int64_t width, int64_t &rows) const {
        if (encoded.size() != 3) throw std::runtime_error("No encoded window");
        const auto shape = encoded[index].GetTensorTypeAndShapeInfo().GetShape();
        if (shape.size() != 3 || shape[0] != 1 || shape[2] != width) throw std::runtime_error("Unexpected alignment head");
        rows = shape[1];
        return encoded[index].GetTensorData<float>();
    }
};

std::string path(JNIEnv *env, jstring value) {
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) throw std::runtime_error("JNI path");
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

void fail(JNIEnv *env, const char *message) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}

jfloatArray floats(JNIEnv *env, const std::vector<float> &values) {
    auto result = env->NewFloatArray(static_cast<jsize>(values.size()));
    if (result) env->SetFloatArrayRegion(result, 0, static_cast<jsize>(values.size()), values.data());
    return result;
}

std::vector<jint> generate(Session &s, std::vector<int64_t> ids) {
    std::array<std::string, kCache> past, present;
    const char *suffixes[] = {"decoder.key", "decoder.value", "encoder.key", "encoder.value"};
    for (size_t i = 0; i < kCache; ++i) {
        const auto name = "." + std::to_string(i / 4) + "." + suffixes[i % 4];
        past[i] = "past_key_values" + name;
        present[i] = "present" + name;
    }
    std::array<const char *, kCache + 2> inputNames{"input_ids", "encoder_hidden_states"};
    std::array<const char *, kCache + 1> outputNames{"logits"};
    for (size_t i = 0; i < kCache; ++i) {
        inputNames[i + 2] = past[i].c_str();
        outputNames[i + 1] = present[i].c_str();
    }
    const std::array<int64_t, 4> selfShape{1, 4, 0, 128}, crossShape{1, 8, 0, 128};
    float unused = 0;
    auto self = Ort::Value::CreateTensor<float>(s.cpu, &unused, 0, selfShape.data(), selfShape.size());
    auto cross = Ort::Value::CreateTensor<float>(s.cpu, &unused, 0, crossShape.data(), crossShape.size());

    std::vector<Ort::Value> result;
    std::vector<jint> generated;
    for (auto length = static_cast<int64_t>(ids.size()); length < kMaxTokens; ++length) {
        const std::array<int64_t, 2> shape{1, static_cast<int64_t>(ids.size())};
        auto tokens = Ort::Value::CreateTensor<int64_t>(s.cpu, ids.data(), ids.size(), shape.data(), shape.size());
        std::array<const OrtValue *, kCache + 2> inputs{tokens, s.encoded[0]};
        for (size_t i = 0; i < kCache; ++i) {
            const Ort::Value &cache = result.empty() ? (i % 4 < 2 ? self : cross) : result[i + 1];
            inputs[i + 2] = cache;
        }
        std::array<OrtValue *, kCache + 1> outputs{};
        Ort::ThrowOnError(Ort::GetApi().Run(s.decoder, s.run, inputNames.data(), inputs.data(), inputs.size(),
                                            outputNames.data(), outputNames.size(), outputs.data()));
        result.clear();
        for (auto *value : outputs) result.emplace_back(value);
        const auto count = static_cast<int64_t>(result[0].GetTensorTypeAndShapeInfo().GetElementCount());
        if (count < kVocabulary || count % kVocabulary) throw std::runtime_error("Unexpected decoder logits");
        const float *last = result[0].GetTensorData<float>() + count - kVocabulary;
        const auto token = std::max_element(last, last + kVocabulary) - last;
        if (token == kEnd) return generated;
        generated.push_back(static_cast<jint>(token));
        ids.assign(1, token);
    }
    // Never commit a runaway repetition as if it were speech.
    throw std::runtime_error("Transcription did not end within the model limit");
}
} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_org_amicoscript_phase0_CohereNative_open(JNIEnv *env, jobject, jstring encoder, jstring decoder, jint threads) {
    try {
        loadRuntime();
        return reinterpret_cast<jlong>(new Session(path(env, encoder), path(env, decoder), threads));
    } catch (const std::exception &error) { fail(env, error.what()); return 0; }
}

extern "C" JNIEXPORT void JNICALL
Java_org_amicoscript_phase0_CohereNative_cancel(JNIEnv *, jobject, jlong handle) {
    auto s = reinterpret_cast<Session *>(handle);
    s->stop = true;
    s->run.SetTerminate();
}

extern "C" JNIEXPORT void JNICALL
Java_org_amicoscript_phase0_CohereNative_close(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<Session *>(handle);
}

/** Greedy token ids, or null after cancel. Keeps the alignment heads of this window for the two calls below. */
extern "C" JNIEXPORT jintArray JNICALL
Java_org_amicoscript_phase0_CohereNative_decode(JNIEnv *env, jobject, jlong handle, jfloatArray features, jintArray prompt) {
    auto &s = *reinterpret_cast<Session *>(handle);
    try {
        s.encoded.clear();
        std::vector<float> mel(env->GetArrayLength(features));
        std::vector<jint> start(env->GetArrayLength(prompt));
        if (mel.empty() || mel.size() % kBands || start.empty()) throw std::runtime_error("Invalid model input");
        env->GetFloatArrayRegion(features, 0, static_cast<jsize>(mel.size()), mel.data());
        env->GetIntArrayRegion(prompt, 0, static_cast<jsize>(start.size()), start.data());
        const std::array<int64_t, 3> shape{1, static_cast<int64_t>(mel.size()) / kBands, kBands};
        auto input = Ort::Value::CreateTensor<float>(s.cpu, mel.data(), mel.size(), shape.data(), shape.size());
        const char *in[] = {"input_features"};
        const char *out[] = {"last_hidden_state", "word_timestamp_logits", "word_boundary_logits"};
        s.encoded = s.encoder.Run(s.run, in, &input, 1, out, 3);
        const auto ids = generate(s, {start.begin(), start.end()});
        auto result = env->NewIntArray(static_cast<jsize>(ids.size()));
        if (result) env->SetIntArrayRegion(result, 0, static_cast<jsize>(ids.size()), ids.data());
        return result;
    } catch (const std::exception &error) {
        s.encoded.clear();
        if (!s.stop) fail(env, error.what());
        return nullptr;
    }
}

/** Log-probabilities of the requested classes only, one row per 80 ms. The full head is about 22 MB per window. */
extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_amicoscript_phase0_CohereNative_labelScores(JNIEnv *env, jobject, jlong handle, jintArray classes) {
    try {
        int64_t rows = 0;
        const float *logits = reinterpret_cast<Session *>(handle)->head(1, kLabels, rows);
        std::vector<jint> wanted(env->GetArrayLength(classes));
        env->GetIntArrayRegion(classes, 0, static_cast<jsize>(wanted.size()), wanted.data());
        if (std::any_of(wanted.begin(), wanted.end(), [](jint c) { return c < 0 || c >= kLabels; }))
            throw std::runtime_error("Unknown alignment label");
        std::vector<float> scores;
        scores.reserve(rows * wanted.size());
        for (int64_t row = 0; row < rows; ++row, logits += kLabels) {
            const float top = *std::max_element(logits, logits + kLabels);
            double sum = 0;
            for (int64_t i = 0; i < kLabels; ++i) sum += std::exp(static_cast<double>(logits[i] - top));
            const auto total = static_cast<float>(top + std::log(sum));
            for (jint c : wanted) scores.push_back(logits[c] - total);
        }
        return floats(env, scores);
    } catch (const std::exception &error) { fail(env, error.what()); return nullptr; }
}

/** Raw (start, end) logits of the word boundary head, one pair per 10 ms. */
extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_amicoscript_phase0_CohereNative_boundaryLogits(JNIEnv *env, jobject, jlong handle) {
    try {
        int64_t rows = 0;
        const float *logits = reinterpret_cast<Session *>(handle)->head(2, 2, rows);
        return floats(env, {logits, logits + 2 * rows});
    } catch (const std::exception &error) { fail(env, error.what()); return nullptr; }
}

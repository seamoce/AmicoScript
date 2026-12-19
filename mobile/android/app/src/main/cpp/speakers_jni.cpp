#include <jni.h>
#include <dlfcn.h>
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <memory>
#include <stdexcept>
#include <sys/mman.h>
#include <vector>
#include "c-api.h"

namespace {
struct Path {
    JNIEnv *env;
    jstring value;
    const char *chars;
    Path(JNIEnv *e, jstring v) : env(e), value(v), chars(e->GetStringUTFChars(v, nullptr)) {
        if (!chars) throw std::runtime_error("JNI path");
    }
    ~Path() { env->ReleaseStringUTFChars(value, chars); }
};

struct Samples {
    size_t bytes;
    float *data;
    explicit Samples(int frames) : bytes(static_cast<size_t>(frames) * sizeof(float)),
        data(static_cast<float *>(mmap(nullptr, bytes, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0))) {
        if (data == MAP_FAILED) throw std::runtime_error("Diarization sample allocation failed");
    }
    ~Samples() { munmap(data, bytes); }

    void read(const char *path, int frames) {
        std::unique_ptr<FILE, decltype(&fclose)> input(fopen(path, "rb"), fclose);
        if (!input) throw std::runtime_error("Cannot open local PCM cache");
        int16_t block[16384]; // The cache and supported ARM64 ABI are little-endian.
        for (int position = 0; position < frames;) {
            size_t count = std::min<int>(frames - position, sizeof(block) / sizeof(*block));
            if (fread(block, sizeof(*block), count, input.get()) != count) throw std::runtime_error("Truncated local PCM cache");
            for (size_t i = 0; i < count; ++i) data[position++] = block[i] * (1.0f / 32768.0f);
        }
        if (fgetc(input.get()) != EOF || ferror(input.get())) throw std::runtime_error("Invalid local PCM length");
    }
};

struct Library {
    void *handle = dlopen("libsherpa-onnx-c-api.so", RTLD_NOW | RTLD_LOCAL);
    ~Library() { if (handle) dlclose(handle); }

    template <class T> T get(const char *symbol) const {
        auto ptr = handle ? dlsym(handle, symbol) : nullptr;
        if (!ptr) throw std::runtime_error("sherpa diarization API unavailable");
        return reinterpret_cast<T>(ptr);
    }
};
#define API(name) lib.get<decltype(&name)>(#name)
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_org_amicoscript_phase0_SpeakerNative_process(JNIEnv *env, jobject, jstring segmentation,
                                                  jstring embedding, jstring pcm, jlong frames, jint count) {
    try {
        if (frames <= 0 || frames > INT32_MAX) throw std::runtime_error("Invalid diarization audio length");
        Library lib;
        Path seg(env, segmentation), emb(env, embedding);
        SherpaOnnxOfflineSpeakerDiarizationConfig config{};
        config.segmentation.pyannote.model = seg.chars;
        config.segmentation.num_threads = config.embedding.num_threads = 4;
        config.segmentation.provider = config.embedding.provider = "cpu";
        config.embedding.model = emb.chars;
        config.clustering.num_clusters = count;
        config.clustering.threshold = 0.9f;
        config.min_duration_on = 0.2f;
        config.min_duration_off = 0.5f;
        auto destroy = API(SherpaOnnxDestroyOfflineSpeakerDiarization);
        auto destroyResult = API(SherpaOnnxOfflineSpeakerDiarizationDestroyResult);
        auto destroySegments = API(SherpaOnnxOfflineSpeakerDiarizationDestroySegment);
        const auto process = API(SherpaOnnxOfflineSpeakerDiarizationProcess);
        std::unique_ptr<const SherpaOnnxOfflineSpeakerDiarization, decltype(destroy)> diarizer(
            API(SherpaOnnxCreateOfflineSpeakerDiarization)(&config), destroy);
        if (!diarizer || API(SherpaOnnxOfflineSpeakerDiarizationGetSampleRate)(diarizer.get()) != 16000)
            throw std::runtime_error("Cannot initialize local diarization");
        std::unique_ptr<const SherpaOnnxOfflineSpeakerDiarizationResult, decltype(destroyResult)> result(nullptr, destroyResult);
        {
            // No whole-file Java array or GetFloatArrayElements copy. Only a native Float mapping
            // plus one PCM read block. Keep one global clustering pass across the entire recording.
            Samples samples(static_cast<int>(frames));
            if (pcm) { Path audio(env, pcm); samples.read(audio.chars, static_cast<int>(frames)); }
            result.reset(process(diarizer.get(), samples.data, static_cast<int>(frames)));
        }
        if (!result) throw std::runtime_error("Local diarization failed");
        const int n = API(SherpaOnnxOfflineSpeakerDiarizationResultGetNumSegments)(result.get());
        if (n < 0 || n > INT32_MAX / 3) throw std::runtime_error("Invalid diarization result");
        std::vector<jfloat> values(static_cast<size_t>(n) * 3);
        if (n > 0) {
            std::unique_ptr<const SherpaOnnxOfflineSpeakerDiarizationSegment[], decltype(destroySegments)> turns(
                API(SherpaOnnxOfflineSpeakerDiarizationResultSortByStartTime)(result.get()), destroySegments);
            if (!turns) throw std::runtime_error("Invalid diarization turns");
            for (int i = 0; i < n; ++i) {
                values[i * 3] = turns[i].start;
                values[i * 3 + 1] = turns[i].end;
                values[i * 3 + 2] = static_cast<float>(turns[i].speaker);
            }
        }
        auto array = env->NewFloatArray(n * 3);
        if (array && n > 0) env->SetFloatArrayRegion(array, 0, n * 3, values.data());
        return array;
    } catch (const std::exception &error) {
        if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/io/IOException"), error.what());
        return nullptr;
    }
}

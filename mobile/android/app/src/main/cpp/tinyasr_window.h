#pragma once
// One transcription window with TinyASR. The library recognizes one language per call and, given another one, often
// returns nothing at all. So: split at pauses, choose the language of each phrase, then look for speech left without text.
// Nothing is remembered between windows: a resumed transcription must give the same text as an uninterrupted one.
#include <tinyasr.h>
#include <tinylid.h>
#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdlib>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

namespace tiny {
constexpr size_t kRate = 16000, kFrame = 320; // 20 ms
inline const std::vector<std::string> kLanguages{"en", "it", "es", "pt"}; // all the recognizer has

struct Word { std::string text; double start, end; };
/** A phrase with enough voice to name its language. That is empty for ours, or when the detector has no clear answer. */
struct Heard { double start, end, voice; std::string unknown; bool sure; };
struct Result { std::vector<Word> words; std::string language; int rescued = 0; std::vector<Heard> heard; };
struct Cancelled : std::exception {};

/** The words of one tinyasr_file_next array: {"text","start","end"}, times relative to the audio given. */
inline void parseWords(const char *p, double offset, std::vector<Word> &out) {
    auto string = [&p] {
        std::string s;
        for (++p; *p && *p != '"'; ++p) {
            if (*p != '\\') { s += *p; continue; }
            if (!*++p) break;
            if (*p == 'u') {
                char hex[5] = {};
                for (int i = 0; i < 4 && p[1]; ++i) hex[i] = *++p;
                const auto code = std::strtoul(hex, nullptr, 16); // the library only escapes control characters this way
                s += code < 0x80 && code >= 0x20 ? static_cast<char>(code) : ' ';
            } else s += *p == 'n' || *p == 't' || *p == 'r' ? ' ' : *p;
        }
        if (*p) ++p;
        return s;
    };
    Word word{};
    while (*p) {
        if (*p == '{') { word = {}; ++p; }
        else if (*p == '}') { if (!word.text.empty()) out.push_back(word); ++p; }
        else if (*p == '"') {
            const auto key = string();
            while (*p == ':' || *p == ' ') ++p;
            if (*p == '"') { auto value = string(); if (key == "text") word.text = std::move(value); }
            else {
                char *end;
                const double value = std::strtod(p, &end);
                if (end != p) p = end;
                if (key == "start") word.start = offset + value;
                if (key == "end") word.end = offset + value;
            }
        } else ++p;
    }
}

class Window {
public:
    Window(const tinyasr_models *models, const TinylidModel *lid, const std::atomic<bool> &stop, const float *pcm, size_t size)
        : models(models), lid(lid), stop(stop), pcm(pcm), size(size), frames(size / kFrame) {}

    /** An empty language is automatic. */
    Result run(const std::string &language) {
        Result result;
        if (!language.empty()) {
            result.words = decode(0, size, language);
            result.language = language;
            return result;
        }
        std::vector<std::pair<std::string, double>> seconds;
        auto keep = [&](const std::string &code, std::vector<Word> words) {
            if (words.empty()) return;
            double spoken = 0;
            for (const auto &w : words) spoken += w.end - w.start;
            auto known = std::find_if(seconds.begin(), seconds.end(), [&](const auto &s) { return s.first == code; });
            if (known == seconds.end()) seconds.emplace_back(code, spoken); else known->second += spoken;
            result.words.insert(result.words.end(), std::make_move_iterator(words.begin()), std::make_move_iterator(words.end()));
        };
        const auto spans = runs(result.heard);
        for (const auto &run : spans) keep(run.language, decode(run.start * kFrame, std::min(size, run.end * kFrame), run.language));
        sort(result.words);
        for (const auto &[from, to] : silentSpeech(result.words)) {
            auto [code, words] = rescue(from, to);
            result.rescued += !words.empty();
            keep(code, std::move(words));
        }
        sort(result.words);
        for (const auto &s : seconds) if (result.language.empty() || s.second > longest) { result.language = s.first; longest = s.second; }
        return result;
    }

private:
    struct Phrase { size_t start, end; std::string language; }; // frames
    // A phrase shorter than this joins a neighbour closer than a second: one or two words are too few to name a language.
    static constexpr size_t kPause = 15, kShort = 125, kNear = 50, kPad = 10;
    static constexpr double kGap = 1.0, kGapSpeech = .5;
    static constexpr float kSure = .7f;
    // The usual search, with four hypotheses, can end a phrase with no text. Following one writes what it left out.
    static constexpr uint32_t kSecondBeam = 1;
    // Under three seconds of voice the detector often takes Italian or Spanish for something else.
    static constexpr double kNameable = 3;
    static constexpr float kCovered = .1f, kNamed = .5f;
    // English with an accent often passes for German or Finnish, but not with this much certainty.
    static constexpr float kSureCovered = .03f, kSureNamed = .9f;

    const tinyasr_models *models;
    const TinylidModel *lid;
    const std::atomic<bool> &stop;
    const float *pcm;
    size_t size, frames;
    double longest = 0;
    std::vector<std::string> heard; // languages named with confidence in this window

    static void sort(std::vector<Word> &words) {
        std::stable_sort(words.begin(), words.end(), [](const Word &a, const Word &b) { return a.start < b.start; });
    }
    void check() const { if (stop) throw Cancelled(); }

    std::vector<Word> decode(size_t from, size_t to, const std::string &language, uint32_t beam = 0) const {
        check();
        char error[256] = "";
        tinyasr_file *file = tinyasr_file_new(models, language.c_str(), beam, error, sizeof error);
        if (!file) throw std::runtime_error(error);
        struct Close { tinyasr_file *f; ~Close() { tinyasr_file_free(f); } } close{file};
        tinyasr_file_push(file, pcm + from, to - from);
        tinyasr_file_finish(file);
        std::vector<Word> words;
        while (const char *json = tinyasr_file_next(file)) {
            check();
            parseWords(json, static_cast<double>(from) / kRate, words);
        }
        return words;
    }

    struct Guess { std::string language; float p = 0; };
    Guess detect(size_t from, size_t to, const std::vector<std::string> &languages) const {
        check();
        std::string candidates;
        for (const auto &code : languages) candidates += (candidates.empty() ? "" : ",") + code;
        char code[32] = "";
        float p = 0;
        return tinylid_detect(lid, pcm + from, to - from, candidates.c_str(), code, sizeof code, &p) == 1 ? Guess{code, p} : Guess{};
    }

    /** detect() always answers with one of ours, whatever is spoken. This asks among all the languages it can name. */
    void weigh(size_t from, size_t to, std::vector<Heard> &total) const {
        if (to - from < kNameable * kRate) return;
        check();
        std::vector<float> speech(to - from);
        const auto voiced = tinylid_speech(lid, pcm + from, to - from, speech.data());
        if (voiced < static_cast<int64_t>(kNameable * kRate)) return;
        total.push_back({static_cast<double>(from) / kRate, static_cast<double>(to) / kRate, static_cast<double>(voiced) / kRate, "", false});
        std::vector<float> odds(tinylid_num_languages(lid));
        if (tinylid_predict_parallel(lid, speech.data(), voiced, kRate, 0, odds.data()) != 0) return;
        float covered = 0;
        size_t top = 0;
        for (size_t i = 0; i < odds.size(); ++i) {
            const std::string code = tinylid_language(lid, i);
            if (std::find(kLanguages.begin(), kLanguages.end(), code) != kLanguages.end()) covered += odds[i];
            if (odds[i] > odds[top]) top = i;
        }
        const std::string code = tinylid_language(lid, top);
        if (covered >= kCovered || odds[top] < kNamed || code == "other" || code == "nospeech") return;
        total.back().unknown = code;
        total.back().sure = covered < kSureCovered && odds[top] >= kSureNamed;
    }

    bool known(const std::string &language) const { return std::find(heard.begin(), heard.end(), language) != heard.end(); }

    /**
     * A doubtful guess may name a language nobody speaks here, but always preferring the known one loses whole
     * sentences. Read it both ways: the wrong language leaves words out.
     */
    std::string settle(size_t from, size_t to, const Guess &guess) const {
        if (guess.p >= kSure || heard.empty() || known(guess.language)) return guess.language;
        const auto other = detect(from, to, heard).language;
        auto letters = [&](const std::string &language) {
            size_t count = 0;
            for (const auto &w : decode(from, to, language)) count += w.text.size();
            return count;
        };
        return !other.empty() && letters(other) >= letters(guess.language) ? other : guess.language;
    }

    /** Neighbouring phrases in the same language, padded into the pauses around them. */
    std::vector<Phrase> runs(std::vector<Heard> &total) {
        std::vector<float> level(frames);
        for (size_t i = 0; i < frames; ++i) {
            double sum = 0;
            for (size_t k = 0; k < kFrame; ++k) sum += pcm[i * kFrame + k] * pcm[i * kFrame + k];
            level[i] = static_cast<float>(std::sqrt(sum / kFrame));
        }
        if (level.empty()) return {};
        auto sorted = level;
        std::sort(sorted.begin(), sorted.end());
        const float quiet = std::max(5e-4f, sorted[frames * 95 / 100] * .08f);
        std::vector<Phrase> phrases;
        for (size_t i = 0; i < frames;) {
            while (i < frames && level[i] < quiet) ++i;
            if (i == frames) break;
            const size_t start = i;
            size_t last = i;
            for (; i < frames && i - last < kPause; ++i) if (level[i] >= quiet) last = i;
            if (!phrases.empty() && phrases.back().end - phrases.back().start < kShort && start - phrases.back().end < kNear) phrases.back().end = last + 1;
            else phrases.push_back({start, last + 1, ""});
        }
        auto from = [](const Phrase &p) { return padded(p.start) * kFrame; };
        auto to = [&](const Phrase &p) { return std::min(frames, p.end + kPad) * kFrame; };
        std::vector<Guess> guesses;
        for (const auto &p : phrases) {
            guesses.push_back(detect(from(p), to(p), kLanguages));
            const auto &found = guesses.back();
            if (found.p >= kSure && !known(found.language)) heard.push_back(found.language);
            if (!found.language.empty()) weigh(from(p), to(p), total);
        }
        std::vector<Phrase> out;
        for (size_t i = 0; i < phrases.size(); ++i) {
            auto &p = phrases[i];
            if (guesses[i].language.empty()) continue; // no speech
            p.language = settle(from(p), to(p), guesses[i]);
            if (!out.empty() && out.back().language == p.language) out.back().end = p.end; else out.push_back(p);
        }
        auto cut = out;
        for (size_t i = 0; i < out.size(); ++i) {
            cut[i].start = std::max(padded(out[i].start), i ? (out[i - 1].end + out[i].start) / 2 : 0);
            cut[i].end = std::min(frames, out[i].end + kPad);
            if (i + 1 < out.size()) cut[i].end = std::min(cut[i].end, (out[i].end + out[i + 1].start) / 2);
        }
        return cut;
    }
    static size_t padded(size_t frame) { return frame > kPad ? frame - kPad : 0; }

    /** Stretches with a voice in them and no words. This is how a wrong language shows. */
    std::vector<std::pair<size_t, size_t>> silentSpeech(const std::vector<Word> &words) const {
        std::vector<std::pair<size_t, size_t>> out;
        double covered = 0;
        std::vector<float> speech;
        auto look = [&](double from, double to) {
            if (to - from < kGap) return;
            const auto a = static_cast<size_t>(from * kRate), b = std::min(size, static_cast<size_t>(to * kRate));
            if (b <= a) return;
            check();
            speech.resize(b - a);
            const auto voiced = tinylid_speech(lid, pcm + a, b - a, speech.data());
            if (voiced >= static_cast<int64_t>((kGapSpeech + .4) * kRate)) out.emplace_back(a, b); // 0.2 s is kept on each side
        };
        for (const auto &w : words) { look(covered, w.start); covered = std::max(covered, w.end); }
        look(covered, static_cast<double>(size) / kRate);
        return out;
    }

    /** The likeliest language that yields text. */
    std::pair<std::string, std::vector<Word>> rescue(size_t from, size_t to) const {
        auto guess = detect(from, to, kLanguages);
        if (!guess.language.empty()) guess.language = settle(from, to, guess);
        for (auto left = kLanguages; !guess.language.empty(); guess = detect(from, to, left)) {
            auto words = decode(from, to, guess.language, kSecondBeam);
            if (!words.empty()) return {guess.language, std::move(words)};
            left.erase(std::remove(left.begin(), left.end(), guess.language), left.end());
            if (left.empty()) break;
        }
        return {};
    }
};
} // namespace tiny

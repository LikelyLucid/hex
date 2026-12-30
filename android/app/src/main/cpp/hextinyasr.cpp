#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <new>
#include <fstream>
#include <mutex>
#include <string>
#include <vector>

#include <sched.h>
#include <unistd.h>

#include "tinyasr.h"
#include "tinylid.h"

// Rust's std calls prctl(PR_SET_NAME) to name its worker threads. The keyboard's import policy (check-imports.cmake)
// forbids importing prctl at all; this local, hidden stub answers that one benign option without touching the process,
// and no other prctl call is left unresolved.
extern "C" __attribute__((visibility("hidden"))) int prctl(int option, ...) {
    return option == 15 ? 0 : -1;
}

// TinyASR (standard speech model) through tinyasr's C API. Loaded lazily only when the person chooses TinyASR in
// Settings, from files ModelStore verified against their pinned SHA-256. Audio never leaves the call.
//
// Final dictation text uses tinyasr_file (its full-context second pass, beam 4, VAD-guided sentence pieces); Hex has no
// live transcript UI, so the streaming session is not used. Custom vocabulary/learned words are passed to tinyasr's
// context biasing and still go through Hex's own spelling/formatting rules after the decode.

static std::atomic<jlong> abandoned{0};
static std::mutex error_lock;
static std::string load_error;

// Reads the capacity of the cores and, on a worker thread, pins it to the fast cluster while tinyasr runs. tinyasr's
// own worker threads start from this thread and inherit its affinity; the calling thread's mask is put back after.
struct AffinityGuard {
    cpu_set_t old;
    bool pinned = false;
    AffinityGuard() {
        if (gettid() == getpid()) return;  // never mutate the Android main thread's affinity
        if (sched_getaffinity(0, sizeof(old), &old) != 0) return;
        int cap[CPU_SETSIZE];
        int n = 0;
        int max = 0;
        for (; n < CPU_SETSIZE; ++n) {
            char path[80];
            snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
            std::ifstream f(path);
            if (!f) break;
            if (!(f >> cap[n])) cap[n] = 0;
            if (cap[n] > max) max = cap[n];
        }
        if (max <= 0) return;
        cpu_set_t want;
        CPU_ZERO(&want);
        int big = 0;
        for (int i = 0; i < n; ++i) {
            if (cap[i] * 10 >= max * 9) { CPU_SET(i, &want); ++big; }
        }
        if (big == 0) return;
        if (sched_setaffinity(0, sizeof(want), &want) == 0) pinned = true;
    }
    ~AffinityGuard() {
        if (pinned) sched_setaffinity(0, sizeof(old), &old);
    }
};

static std::string utf8_from_jstring(JNIEnv *env, jstring value) {
    if (!value) return {};
    const jsize n = env->GetStringLength(value);
    const jchar *chars = env->GetStringChars(value, nullptr);
    if (!chars) return {};
    std::string out;
    out.reserve(static_cast<size_t>(n) * 2);
    auto put = [&out](uint32_t cp) {
        if (cp <= 0x7f) out.push_back(static_cast<char>(cp));
        else if (cp <= 0x7ff) {
            out.push_back(static_cast<char>(0xc0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        } else if (cp <= 0xffff) {
            out.push_back(static_cast<char>(0xe0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        } else {
            out.push_back(static_cast<char>(0xf0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        }
    };
    for (jsize i = 0; i < n; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xd800 && cp <= 0xdbff && i + 1 < n) {
            uint32_t low = chars[i + 1];
            if (low >= 0xdc00 && low <= 0xdfff) {
                cp = 0x10000 + ((cp - 0xd800) << 10) + (low - 0xdc00);
                ++i;
            }
        }
        put(cp);
    }
    env->ReleaseStringChars(value, chars);
    return out;
}

static std::vector<float> to_float_pcm(JNIEnv *env, jshortArray samples, jint count) {
    std::vector<float> pcm(static_cast<size_t>(count));
    jshort page[2048];
    for (int i = 0; i < count; i += 2048) {
        const int n = std::min(2048, count - i);
        env->GetShortArrayRegion(samples, i, n, page);
        if (env->ExceptionCheck()) return {};
        for (int j = 0; j < n; ++j) pcm[static_cast<size_t>(i + j)] = page[j] / 32768.0f;
    }
    return pcm;
}

// Minimal JSON reader for tinyasr's word arrays: [{"text":"...","start":0.0,"end":0.0,"join":true}, ...].
// Appends the words to out with spaces where tinyasr did not mark join (Chinese/Khmer characters).
static bool parse_json_string(const char *&p, std::string &out) {
    if (*p != '"') return false;
    ++p;
    auto put = [&out](uint32_t cp) {
        if (cp <= 0x7f) out.push_back(static_cast<char>(cp));
        else if (cp <= 0x7ff) {
            out.push_back(static_cast<char>(0xc0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        } else if (cp <= 0xffff) {
            out.push_back(static_cast<char>(0xe0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        } else {
            out.push_back(static_cast<char>(0xf0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        }
    };
    auto hex = [](char c) -> int {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    };
    while (*p && *p != '"') {
        unsigned char c = static_cast<unsigned char>(*p++);
        if (c != '\\') { out.push_back(static_cast<char>(c)); continue; }
        if (!*p) return false;
        char e = *p++;
        switch (e) {
            case '"': out.push_back('"'); break;
            case '\\': out.push_back('\\'); break;
            case '/': out.push_back('/'); break;
            case 'b': out.push_back('\b'); break;
            case 'f': out.push_back('\f'); break;
            case 'n': out.push_back('\n'); break;
            case 'r': out.push_back('\r'); break;
            case 't': out.push_back('\t'); break;
            case 'u': {
                uint32_t cp = 0;
                for (int i = 0; i < 4; ++i) {
                    int d = *p ? hex(*p++) : -1;
                    if (d < 0) return false;
                    cp = (cp << 4) | static_cast<uint32_t>(d);
                }
                if (cp >= 0xd800 && cp <= 0xdbff && p[0] == '\\' && p[1] == 'u') {
                    p += 2;
                    uint32_t low = 0;
                    for (int i = 0; i < 4; ++i) {
                        int d = *p ? hex(*p++) : -1;
                        if (d < 0) return false;
                        low = (low << 4) | static_cast<uint32_t>(d);
                    }
                    if (low >= 0xdc00 && low <= 0xdfff) cp = 0x10000 + ((cp - 0xd800) << 10) + (low - 0xdc00);
                }
                put(cp);
                break;
            }
            default: out.push_back(e); break;
        }
    }
    if (*p != '"') return false;
    ++p;
    return true;
}

static bool append_words_json(const char *json, std::string &out, bool &firstWord) {
    const char *p = json;
    auto ws = [&p] { while (*p == ' ' || *p == '\n' || *p == '\r' || *p == '\t') ++p; };
    ws();
    if (*p != '[') return false;
    ++p;
    while (true) {
        ws();
        if (*p == ',') { ++p; continue; }
        if (*p == ']' || !*p) break;
        if (*p != '{') return false;
        ++p;
        std::string text;
        bool join = false;
        while (true) {
            ws();
            if (*p == '}') { ++p; break; }
            if (*p == ',') { ++p; continue; }
            if (!*p) return false;
            std::string key;
            if (!parse_json_string(p, key)) return false;
            ws();
            if (*p != ':') return false;
            ++p;
            ws();
            if (key == "text") {
                if (!parse_json_string(p, text)) return false;
            } else if (key == "join") {
                join = std::strncmp(p, "true", 4) == 0;
                while (*p && *p != ',' && *p != '}') ++p;
            } else if (*p == '"') {
                std::string ignored;
                if (!parse_json_string(p, ignored)) return false;
            } else {
                while (*p && *p != ',' && *p != '}') ++p;
            }
        }
        if (!firstWord && !join) out.push_back(' ');
        out += text;
        firstWord = false;
    }
    return true;
}

static bool read_file(const std::string &path, std::vector<uint8_t> &out) {
    std::ifstream in(path, std::ios::binary);
    if (!in) return false;
    in.seekg(0, std::ios::end);
    const std::streamoff n = in.tellg();
    if (n < 0) return false;
    in.seekg(0, std::ios::beg);
    out.resize(static_cast<size_t>(n));
    in.read(reinterpret_cast<char *>(out.data()), n);
    return in.good() || (in.eof() && in.gcount() == n);
}

extern "C" JNIEXPORT jlong JNICALL
Java_ly_anoma_hex_speech_TinyAsr_load(JNIEnv *env, jobject, jstring asr, jstring vad, jint threads) {
    try {
#if defined(__x86_64__) && defined(__ANDROID__)
        // This x86_64 Android build exists only for the software emulator. Without AVX its scalar int8 kernel is much
        // faster under TCG than tinyasr's F32 fallback; arm64 phones keep the run-time-selected dotprod/i8mm kernels.
        setenv("TINYASR_INT8", "scalar", 0);
#endif
        const std::string asr_path = utf8_from_jstring(env, asr);
        const std::string vad_path = utf8_from_jstring(env, vad);
        char err[512] = {0};
        tinyasr_models *m = tinyasr_load_file(asr_path.c_str(), vad_path.c_str(), err, sizeof err);
        {
            std::lock_guard<std::mutex> hold(error_lock);
            load_error = m ? "" : err;
        }
        if (!m) return 0;
        tinyasr_set_threads(m, static_cast<uint32_t>(std::clamp<int>(threads, 1, 4)));
        return reinterpret_cast<jlong>(m);
    } catch (const std::bad_alloc &) {
        std::lock_guard<std::mutex> hold(error_lock);
        load_error = "out of memory";
        return 0;
    } catch (...) {
        return 0;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_ly_anoma_hex_speech_TinyAsr_error(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> hold(error_lock);
    if (load_error.empty()) return nullptr;
    return env->NewStringUTF(load_error.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_ly_anoma_hex_speech_TinyAsr_free(JNIEnv *, jobject, jlong handle) {
    try {
        if (handle) tinyasr_free(reinterpret_cast<tinyasr_models *>(handle));
    } catch (...) {}
}

extern "C" JNIEXPORT void JNICALL
Java_ly_anoma_hex_speech_TinyAsr_abort(JNIEnv *, jobject, jlong job) {
    abandoned.store(job);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_ly_anoma_hex_speech_TinyAsr_decode(JNIEnv *env, jobject, jlong handle, jstring lang_code, jshortArray samples,
                                         jint count, jint beam, jstring context, jlong job) {
    try {
        auto *m = reinterpret_cast<tinyasr_models *>(handle);
        if (!m || !samples || count < 1 || count > env->GetArrayLength(samples)) return nullptr;
        if (abandoned.load() == job) return nullptr;
        const std::string lang = utf8_from_jstring(env, lang_code);
        const std::string ctx = context ? utf8_from_jstring(env, context) : std::string();
        const std::vector<float> pcm = to_float_pcm(env, samples, count);
        if (pcm.empty()) return nullptr;
        char err[512] = {0};
        tinyasr_file *file = tinyasr_file_new(m, lang.c_str(), static_cast<uint32_t>(std::max(1, static_cast<int>(beam))),
                                               err, sizeof err);
        if (!file) return nullptr;
        struct FileGuard {
            tinyasr_file *f;
            ~FileGuard() { tinyasr_file_free(f); }
        } guard{file};
        if (!ctx.empty()) tinyasr_file_set_context(file, ctx.c_str(), nullptr, nullptr, 0.0f);
        AffinityGuard affinity;
        tinyasr_file_push(file, pcm.data(), pcm.size());
        tinyasr_file_finish(file);
        std::string out;
        bool first = true;
        while (true) {
            if (abandoned.load() == job) return nullptr;
            const char *json = tinyasr_file_next(file);
            if (!json) break;
            if (!append_words_json(json, out, first)) return nullptr;
        }
        if (abandoned.load() == job) return nullptr;
        while (!out.empty() && (out.back() == ' ' || out.back() == '\n' || out.back() == '\r')) out.pop_back();
        auto result = env->NewByteArray(static_cast<jsize>(out.size()));
        if (result && !out.empty())
            env->SetByteArrayRegion(result, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte *>(out.data()));
        return result;
    } catch (const std::bad_alloc &) {
        return nullptr;
    } catch (...) {
        return nullptr;
    }
}

// Spoken language identification for Automatic with TinyASR: tinylid over the Silero-filtered speech. Returns
// "chosen\tp\tmicros\tp0,p1,..." (candidate probabilities in the order the caller passed, comma-separated),
// or null when there is no speech / the models can't be read. Always frees the tinylid model.
extern "C" JNIEXPORT jstring JNICALL
Java_ly_anoma_hex_speech_TinyAsr_detect(JNIEnv *env, jobject, jstring lid_path, jstring vad_path, jshortArray samples,
                                         jint count, jstring candidates) {
    try {
        if (!samples || count < 1 || count > env->GetArrayLength(samples)) return nullptr;
        const std::string lidPath = utf8_from_jstring(env, lid_path);
        const std::string vadPath = utf8_from_jstring(env, vad_path);
        const std::string candString = utf8_from_jstring(env, candidates);
        if (candString.empty()) return nullptr;
        std::vector<std::string> cands;
        size_t at = 0;
        while (at <= candString.size()) {
            size_t comma = candString.find(',', at);
            std::string c = candString.substr(at, comma == std::string::npos ? std::string::npos : comma - at);
            if (!c.empty()) cands.push_back(c);
            if (comma == std::string::npos) break;
            at = comma + 1;
        }
        if (cands.empty()) return nullptr;
        std::vector<uint8_t> lidBytes, vadBytes;
        if (!read_file(lidPath, lidBytes) || !read_file(vadPath, vadBytes)) return nullptr;
        TinylidModel *lid = tinylid_load(lidBytes.data(), lidBytes.size());
        if (!lid) return nullptr;
        struct LidGuard {
            TinylidModel *m;
            ~LidGuard() { tinylid_free(m); }
        } lidGuard{lid};
        if (tinylid_set_vad(lid, vadBytes.data(), vadBytes.size()) != 0) return nullptr;
        std::vector<float> pcm = to_float_pcm(env, samples, count);
        if (pcm.empty()) return nullptr;
        char chosen[64] = {0};
        float p = 0.0f;
        const auto started = std::chrono::steady_clock::now();
        int detected;
        {
            AffinityGuard affinity;
            detected = tinylid_detect(lid, pcm.data(), pcm.size(), candString.c_str(), chosen, sizeof chosen, &p);
        }
        const auto micros = std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now() - started).count();
        if (detected != 1 || chosen[0] == '\0') return nullptr;
        const std::string chosenCode(chosen);
        int chosenIndex = -1;
        for (size_t i = 0; i < cands.size(); ++i) {
            if (cands[i].size() == chosenCode.size()) {
                bool same = true;
                for (size_t k = 0; k < cands[i].size(); ++k) {
                    if (std::tolower(static_cast<unsigned char>(cands[i][k])) !=
                        std::tolower(static_cast<unsigned char>(chosenCode[k]))) { same = false; break; }
                }
                if (same) { chosenIndex = static_cast<int>(i); break; }
            }
        }
        if (chosenIndex < 0) {
            for (size_t i = 0; i < cands.size(); ++i) {
                std::string a = cands[i], b = chosenCode;
                auto base = [](std::string &s) {
                    for (char &c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
                    auto pos = s.find_first_of("-_");
                    if (pos != std::string::npos) s.resize(pos);
                };
                base(a); base(b);
                if (a == b) { chosenIndex = static_cast<int>(i); break; }
            }
        }
        if (chosenIndex < 0) return nullptr;
        std::vector<float> weights(cands.size(), 0.0f);
        // Real relative candidate probabilities for Diagnostics; the chosen language and its probability always come
        // from tinylid_detect itself.
        const uint32_t n = tinylid_num_languages(lid);
        std::vector<float> out(static_cast<size_t>(pcm.size()));
        const int64_t speechN = tinylid_speech(lid, pcm.data(), pcm.size(), out.data());
        std::vector<float> probs(n, 0.0f);
        if (speechN > 0 && n > 0 && tinylid_predict(lid, out.data(), static_cast<size_t>(speechN), 16000, 0, probs.data()) == 0) {
            for (uint32_t i = 0; i < n; ++i) {
                const char *code = tinylid_language(lid, i);
                if (!code) continue;
                std::string cls(code);
                for (char &c : cls) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
                auto pos = cls.find_first_of("-_");
                if (pos != std::string::npos) cls.resize(pos);
                for (size_t k = 0; k < cands.size(); ++k) {
                    std::string target = cands[k];
                    for (char &c : target) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
                    auto tp = target.find_first_of("-_");
                    if (tp != std::string::npos) target.resize(tp);
                    if (target == cls) weights[k] += probs[i];
                }
            }
        }
        float total = 0.0f;
        for (size_t i = 0; i < weights.size(); ++i) if (static_cast<int>(i) != chosenIndex) total += weights[i];
        std::vector<float> finalProbs(cands.size(), 0.0f);
        finalProbs[static_cast<size_t>(chosenIndex)] = std::clamp(p, 0.0f, 1.0f);
        const float rest = 1.0f - finalProbs[static_cast<size_t>(chosenIndex)];
        for (size_t i = 0; i < weights.size(); ++i) {
            if (static_cast<int>(i) == chosenIndex) continue;
            finalProbs[i] = total > 0.0f ? rest * (weights[i] / total) : rest / static_cast<float>(std::max<size_t>(1, cands.size() - 1));
        }
        std::string result = chosenCode + "\t" + std::to_string(p) + "\t" + std::to_string(micros) + "\t";
        char buf[64];
        for (size_t i = 0; i < finalProbs.size(); ++i) {
            if (i) result.push_back(',');
            snprintf(buf, sizeof buf, "%.7g", finalProbs[i]);
            result += buf;
        }
        return env->NewStringUTF(result.c_str());
    } catch (...) {
        return nullptr;
    }
}

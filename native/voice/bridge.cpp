// SPDX-License-Identifier: GPL-3.0-only
#include "whisper.h"
#include <jni.h>
#include <atomic>
#include <memory>
#include <string>
#include <vector>

static std::atomic<jlong> cancelled{0};
extern "C" JNIEXPORT void JNICALL
Java_helium314_keyboard_latin_voice_VoiceNative_cancel(JNIEnv*, jobject, jlong id) {
    cancelled.store(id);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_helium314_keyboard_latin_voice_VoiceNative_decode(JNIEnv* env, jobject, jbyteArray path,
        jbyteArray language, jshortArray audio, jint n, jlong id) {
    if (n < 6400 || n > 16000 * 30 || n > env->GetArrayLength(audio)) return nullptr;
    try {
        auto bytes = [env](jbyteArray value) {
            std::string s(env->GetArrayLength(value), 0);
            env->GetByteArrayRegion(value, 0, s.size(), reinterpret_cast<jbyte*>(s.data()));
            return s;
        };
        auto file = bytes(path);
        auto lang = bytes(language);
        std::vector<jshort> pcm(n);
        env->GetShortArrayRegion(audio, 0, n, pcm.data());
        if (env->ExceptionCheck() || cancelled.load() == id) return nullptr;
        std::vector<float> samples(n);
        for (int i=0;i<n;++i) samples[i] = pcm[i] / 32768.0f;
        auto c = whisper_context_default_params();
        c.use_gpu = false;
        std::unique_ptr<whisper_context, decltype(&whisper_free)> ctx(
            whisper_init_from_file_with_params(file.c_str(), c), whisper_free);
        if (!ctx || cancelled.load() == id) return nullptr;
        auto p = whisper_full_default_params(WHISPER_SAMPLING_BEAM_SEARCH);
        p.beam_search.beam_size = 3;
        p.n_threads = 4;
        p.translate = false;
        p.language = whisper_lang_id(lang.c_str()) >= 0 ? lang.c_str() : "auto";
        p.no_context = true;
        p.suppress_nst = true;
        p.temperature_inc = 0;
        p.print_progress = p.print_realtime = p.print_timestamps = p.print_special = false;
        p.abort_callback = [](void* data) { return cancelled.load() == *static_cast<jlong*>(data); };
        p.abort_callback_user_data = &id;
        if (whisper_full(ctx.get(), p, samples.data(), n) != 0 || cancelled.load() == id) return nullptr;
        std::string result;
        for (int i=0;i<whisper_full_n_segments(ctx.get());++i) {
            if (whisper_full_get_segment_no_speech_prob(ctx.get(), i) < 0.65f)
                result += whisper_full_get_segment_text(ctx.get(), i);
        }
        auto out = env->NewByteArray(result.size());
        if (out) env->SetByteArrayRegion(out, 0, result.size(), reinterpret_cast<const jbyte*>(result.data()));
        return out;
    } catch (...) { return nullptr; }
}

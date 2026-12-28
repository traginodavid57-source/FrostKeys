#include <jni.h>

#include <memory>
#include <string>
#include <sentencepiece_processor.h>
#include <vector>

#include "engine.h"

namespace {

// Cached in JNI_OnLoad so no thread ever has to FindClass at call time.
jclass g_illegal_state = nullptr;
jclass g_runtime = nullptr;

void Throw(JNIEnv *env, jclass cls, const char *msg) {
  if (cls) env->ThrowNew(cls, msg ? msg : "bergamot failure");
}

// JNI's GetStringUTFChars yields Modified UTF-8 (CESU-8 for supplementary
// characters), which marian would mis-tokenise. Convert from real UTF-16.
std::string ToUtf8(JNIEnv *env, jstring in) {
  if (!in) return {};
  const jsize n = env->GetStringLength(in);
  const jchar *u = env->GetStringChars(in, nullptr);
  if (!u) return {};

  std::string out;
  out.reserve(static_cast<size_t>(n));
  for (jsize i = 0; i < n; ++i) {
    uint32_t cp = u[i];
    if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < n && u[i + 1] >= 0xDC00 && u[i + 1] <= 0xDFFF) {
      cp = 0x10000 + ((cp - 0xD800) << 10) + (u[i + 1] - 0xDC00);
      ++i;
    }
    if (cp < 0x80) {
      out.push_back(static_cast<char>(cp));
    } else if (cp < 0x800) {
      out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else if (cp < 0x10000) {
      out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    } else {
      out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
      out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
    }
  }
  env->ReleaseStringChars(in, u);
  return out;
}

jstring FromUtf8(JNIEnv *env, const std::string &s) {
  if (s.empty()) return env->NewStringUTF("");
  std::vector<jchar> u;
  u.reserve(s.size());
  size_t i = 0;
  while (i < s.size()) {
    const unsigned char c = static_cast<unsigned char>(s[i]);
    uint32_t cp = 0;
    size_t len = 1;
    if (c < 0x80) {
      cp = c;
    } else if ((c & 0xE0) == 0xC0 && i + 1 < s.size()) {
      cp = (c & 0x1F) << 6;
      cp |= static_cast<unsigned char>(s[i + 1]) & 0x3F;
      len = 2;
    } else if ((c & 0xF0) == 0xE0 && i + 2 < s.size()) {
      cp = (c & 0x0F) << 12;
      cp |= (static_cast<unsigned char>(s[i + 1]) & 0x3F) << 6;
      cp |= static_cast<unsigned char>(s[i + 2]) & 0x3F;
      len = 3;
    } else if ((c & 0xF8) == 0xF0 && i + 3 < s.size()) {
      cp = (c & 0x07) << 18;
      cp |= (static_cast<unsigned char>(s[i + 1]) & 0x3F) << 12;
      cp |= (static_cast<unsigned char>(s[i + 2]) & 0x3F) << 6;
      cp |= static_cast<unsigned char>(s[i + 3]) & 0x3F;
      len = 4;
    } else {
      cp = 0xFFFD;  // malformed input; never reachable from our own engine
    }
    i += len;
    if (cp >= 0x10000) {
      cp -= 0x10000;
      u.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
      u.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
    } else {
      u.push_back(static_cast<jchar>(cp));
    }
  }
  return env->NewString(u.data(), static_cast<jsize>(u.size()));
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
  JNIEnv *env = nullptr;
  if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
  jclass ls = env->FindClass("java/lang/IllegalStateException");
  jclass lr = env->FindClass("java/lang/RuntimeException");
  if (ls) g_illegal_state = static_cast<jclass>(env->NewGlobalRef(ls));
  if (lr) g_runtime = static_cast<jclass>(env->NewGlobalRef(lr));
  if (ls) env->DeleteLocalRef(ls);
  if (lr) env->DeleteLocalRef(lr);
  return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jint JNICALL
Java_helium314_keyboard_latin_translation_BergamotBridge_nativeInit(JNIEnv *env, jclass, jstring modelDir, jstring pair,
                                                                    jint cpuThreads) {
  if (!modelDir || !pair) {
    Throw(env, g_illegal_state, "modelDir is null");
    return frostkeys::kNotReady;
  }
  return frostkeys::EngineInit(ToUtf8(env, modelDir), ToUtf8(env, pair), cpuThreads);
}

extern "C" JNIEXPORT jstring JNICALL
Java_helium314_keyboard_latin_translation_BergamotBridge_nativeTranslate(JNIEnv *env, jclass, jstring text,
                                                                        jstring pair) {
  if (!text) return nullptr;
  const std::string src = ToUtf8(env, text);
  const std::string lp = ToUtf8(env, pair);

  std::string out;
  const int rc = frostkeys::EngineTranslate(src, lp, out);
  if (rc == frostkeys::kOk) return FromUtf8(env, out);
  if (rc == frostkeys::kCancelled) return nullptr;  // caller discards silently
  Throw(env, rc == frostkeys::kNotReady ? g_illegal_state : g_runtime, "bergamot engine not ready");
  return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_helium314_keyboard_latin_translation_BergamotBridge_nativeCancel(JNIEnv *, jclass) {
  frostkeys::EngineCancel();
}

extern "C" JNIEXPORT void JNICALL
Java_helium314_keyboard_latin_translation_BergamotBridge_nativeRelease(JNIEnv *, jclass) {
  frostkeys::EngineRelease();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_helium314_keyboard_latin_translation_BergamotBridge_nativeIsReady(JNIEnv *, jclass) {
  return frostkeys::EngineIsReady() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_helium314_keyboard_latin_translation_BergamotBridge_nativeVersion(JNIEnv *env, jclass) {
  return FromUtf8(env, frostkeys::EngineVersion());
}

 
// Reuse Marian's bundled SentencePiece, without loading a Bergamot model.
extern "C" JNIEXPORT jlong JNICALL
Java_helium314_keyboard_latin_translation_BergamotBridge_nativeTokenizerOpen(JNIEnv *env, jobject, jstring path) {
  try {
    auto tokenizer = std::make_unique<sentencepiece::SentencePieceProcessor>();
    if (!path || !tokenizer->Load(ToUtf8(env, path)).ok()) return 0;
    return reinterpret_cast<jlong>(tokenizer.release());
  } catch (...) { Throw(env, g_runtime, "tokenizer initialization failed"); return 0; }
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_helium314_keyboard_latin_translation_BergamotBridge_nativeTokenizerEncode(JNIEnv *env, jobject, jlong handle, jstring text) {
  try {
    auto *tokenizer = reinterpret_cast<sentencepiece::SentencePieceProcessor *>(handle);
    std::vector<std::string> pieces;
    if (!tokenizer || !text || !tokenizer->Encode(ToUtf8(env, text), &pieces).ok()) return nullptr;
    jclass stringClass = env->FindClass("java/lang/String");
    if (!stringClass) return nullptr;
    auto array = env->NewObjectArray(static_cast<jsize>(pieces.size()), stringClass, nullptr);
    env->DeleteLocalRef(stringClass);
    if (!array) return nullptr;
    for (size_t i = 0; i < pieces.size(); ++i) {
      auto piece = FromUtf8(env, pieces[i]);
      if (!piece) return nullptr;
      env->SetObjectArrayElement(array, static_cast<jsize>(i), piece);
      env->DeleteLocalRef(piece);
      if (env->ExceptionCheck()) return nullptr;
    }
    return array;
  } catch (...) { Throw(env, g_runtime, "tokenizer encoding failed"); return nullptr; }
}

extern "C" JNIEXPORT jstring JNICALL
Java_helium314_keyboard_latin_translation_BergamotBridge_nativeTokenizerDecode(JNIEnv *env, jobject, jlong handle, jobjectArray input) {
  try {
    auto *tokenizer = reinterpret_cast<sentencepiece::SentencePieceProcessor *>(handle);
    if (!tokenizer || !input) return nullptr;
    std::vector<std::string> pieces;
    const auto size = env->GetArrayLength(input);
    pieces.reserve(size);
    for (jsize i = 0; i < size; ++i) {
      auto piece = static_cast<jstring>(env->GetObjectArrayElement(input, i));
      if (!piece) return nullptr;
      pieces.push_back(ToUtf8(env, piece));
      env->DeleteLocalRef(piece);
      if (env->ExceptionCheck()) return nullptr;
    }
    std::string output;
    if (!tokenizer->Decode(pieces, &output).ok()) return nullptr;
    return FromUtf8(env, output);
  } catch (...) { Throw(env, g_runtime, "tokenizer decoding failed"); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_helium314_keyboard_latin_translation_BergamotBridge_nativeTokenizerClose(JNIEnv *, jobject, jlong handle) {
  delete reinterpret_cast<sentencepiece::SentencePieceProcessor *>(handle);
}

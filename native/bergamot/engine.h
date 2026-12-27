#ifndef FROSTKEYS_BERGAMOT_ENGINE_H
#define FROSTKEYS_BERGAMOT_ENGINE_H

#include <string>

namespace frostkeys {

enum EngineError {
  kOk = 0,
  kNotReady = -1,
  kModelMissing = -2,
  kNativeFailure = -3,
  kCancelled = -4,
};

// Initializes the shared service and loads the model once. Idempotent:
// a second call with the same modelDir and pair returns kOk without reloading.
// The active route can reuse up to two models for English pivoting.
int EngineInit(const std::string &modelDir, const std::string &pair, int cpuThreads);

// Blocks until translation completes. Returns kOk and fills |out|, or an
// EngineError. Never called on the main thread by the caller.
int EngineTranslate(const std::string &text, const std::string &languagePair, std::string &out);

// Requests cancellation of any translation in flight. Safe to call from any
// thread; an in-flight marian request cannot be aborted mid-batch, but the
// waiter is released and its result is discarded.
void EngineCancel();

// Tears down service and model. Safe to call repeatedly.
void EngineRelease();

bool EngineIsReady();
const char *EngineVersion();

}  // namespace frostkeys

#endif  // FROSTKEYS_BERGAMOT_ENGINE_H

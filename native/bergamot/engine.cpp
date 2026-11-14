#include "engine.h"

#include <sys/stat.h>

#include <atomic>
#include <condition_variable>
#include <memory>
#include <mutex>
#include <sstream>
#include <stdexcept>

#include "translator/parser.h"
#include "translator/service.h"

namespace frostkeys {
namespace {

using marian::bergamot::AsyncService;
using marian::bergamot::Response;
using marian::bergamot::ResponseOptions;
using marian::bergamot::TranslationModel;

// Lifecycle only. Translation itself is lock-free: two concurrent requests are
// serialized by marian's own batching pool, and a per-call mutex here would
// only stall the keyboard behind an unrelated request.
std::mutex g_lifecycle;
std::unique_ptr<AsyncService> g_service;
std::shared_ptr<TranslationModel> g_model;
std::string g_model_dir;

std::atomic<bool> g_cancelled{false};

// Shared between the waiter and marian's callback thread. Kept alive by the
// lambda marian captures, so abandoning the wait can never dangle it.
struct Result {
  std::mutex m;
  std::condition_variable cv;
  std::string text;
  bool done = false;
};

bool FileExists(const std::string &path) {
  struct stat st;
  return ::stat(path.c_str(), &st) == 0;
}

// Builds the marian config. The model's architecture is embedded in the .bin,
// so only runtime options are needed here.
std::string BuildConfig(const std::string &modelDir) {
  const std::string model = modelDir + "/model.enpt.intgemm.alphas.bin";
  const std::string lex = modelDir + "/lex.50.50.enpt.s2t.bin";
  const std::string vocab = modelDir + "/vocab.enpt.spm";

  std::ostringstream y;
  y << "models:\n"
       "- " << model << "\n"
       "vocabs:\n"
       "- " << vocab << "\n"
       "- " << vocab << "\n"
       "shortlist:\n"
       "- " << lex << "\n"
       "- false\n"
       "beam-size: 6\n"
       "mini-batch-words: 2048\n"  // must exceed max-length-break * 3
       "normalization: 0.6\n"
       "length-penalty: 1.0\n"
       "workspace: 128\n"
       "max-length-break: 128\n"
       "ssplit-mode: wrapped_text\n"
       "ssplit-prefix-file: \"\"\n";
  return y.str();
}

void ThrowIfMissing(const std::string &modelDir) {
  for (const char *f : {"model.enpt.intgemm.alphas.bin", "lex.50.50.enpt.s2t.bin", "vocab.enpt.spm"}) {
    if (!FileExists(modelDir + "/" + f)) throw std::runtime_error(std::string("model file missing: ") + f);
  }
}

}  // namespace

int EngineInit(const std::string &modelDir, int cpuThreads) {
  std::lock_guard<std::mutex> lock(g_lifecycle);
  if (g_service && g_model && g_model_dir == modelDir) return kOk;  // idempotent

  try {
    ThrowIfMissing(modelDir);
  } catch (const std::exception &e) {
    return kModelMissing;
  }

  try {
    g_service.reset();
    g_model.reset();

    AsyncService::Config cfg;
    cfg.numWorkers = cpuThreads > 0 ? static_cast<size_t>(cpuThreads) : 1;
    cfg.cacheSize = 0;  // keyboard requests are short and rarely repeated
    g_service = std::make_unique<AsyncService>(cfg);

    auto options = marian::bergamot::parseOptionsFromString(BuildConfig(modelDir), /*validate=*/true);
    g_model = g_service->createCompatibleModel(options);
    g_model_dir = modelDir;
    g_cancelled = false;
    return kOk;
  } catch (const std::exception &) {
    g_service.reset();
    g_model.reset();
    g_model_dir.clear();
    return kNativeFailure;
  }
}

int EngineTranslate(const std::string &text, const std::string &languagePair, std::string &out) {
  if (languagePair != "en->pt") return kNotReady;
  if (text.empty()) {
    out.clear();
    return kOk;
  }

  std::shared_ptr<AsyncService> service;
  std::shared_ptr<TranslationModel> model;
  {
    std::lock_guard<std::mutex> lock(g_lifecycle);
    if (!g_service || !g_model) return kNotReady;
    service = std::shared_ptr<AsyncService>(g_service.get(), [](AsyncService *) {});
    model = g_model;
  }

  g_cancelled = false;
  auto result = std::make_shared<Result>();

  try {
    ResponseOptions opts;
    opts.qualityScores = false;
    opts.alignment = false;
    opts.HTML = false;
    service->translate(model, std::string(text), [result](Response r) {
      {
        std::lock_guard<std::mutex> lock(result->m);
        result->text = std::move(r.target.text);
        result->done = true;
      }
      result->cv.notify_all();
    }, opts);
  } catch (const std::exception &) {
    return kNativeFailure;
  }

  std::unique_lock<std::mutex> lock(result->m);
  const bool finished = result->cv.wait_for(lock, std::chrono::seconds(30), [&] {
    return result->done || g_cancelled.load();
  });

  if (!finished || g_cancelled.load()) {
    lock.unlock();
    service->clear();  // drop whatever is still queued
    return kCancelled;
  }

  out = std::move(result->text);
  return kOk;
}

void EngineCancel() {
  g_cancelled = true;
  std::lock_guard<std::mutex> lock(g_lifecycle);
  if (g_service) g_service->clear();
}

void EngineRelease() {
  std::lock_guard<std::mutex> lock(g_lifecycle);
  g_cancelled = true;
  // Order matters: tear down the model's backends before the service that
  // owns the worker threads, otherwise the workers race a dying graph.
  g_model.reset();
  if (g_service) {
    g_service->clear();
    g_service.reset();
  }
  g_model_dir.clear();
}

bool EngineIsReady() {
  std::lock_guard<std::mutex> lock(g_lifecycle);
  return g_service && g_model;
}

const char *EngineVersion() { return "frostkeys-bergamot-1 (bergamot 9271618, marian 2781d73)"; }

}  // namespace frostkeys

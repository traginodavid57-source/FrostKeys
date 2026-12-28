#include "engine.h"

#include <chrono>
#include <condition_variable>
#include <map>
#include <memory>
#include <mutex>
#include <stdexcept>

#include "model_config.h"
#include "translator/parser.h"
#include "translator/service.h"

namespace frostkeys {
namespace {

using marian::bergamot::AsyncService;
using marian::bergamot::Response;
using marian::bergamot::ResponseOptions;
using marian::bergamot::TranslationModel;

std::mutex g_lifecycle;
std::mutex g_translation;
std::unique_ptr<AsyncService> g_service;
// Keep only the active route: one direct model or two legs through English.
struct LoadedModel {
  std::string directory;
  std::shared_ptr<TranslationModel> model;
};
std::map<std::string, LoadedModel> g_models;
std::string g_pair;

// The callback holds a weak reference so a cancelled request can release its result.
struct Result {
  std::mutex m;
  std::condition_variable cv;
  std::string text;
  bool done = false;
  bool cancelled = false;
};

std::weak_ptr<Result> g_pending;

void CancelLocked() {
  if (auto pending = g_pending.lock()) {
    std::lock_guard<std::mutex> lock(pending->m);
    pending->cancelled = true;
    pending->cv.notify_all();
  }
  if (g_service) g_service->clear();
}

}  // namespace

int EngineInit(const std::string &modelDir, const std::string &pair, int cpuThreads) {
  std::lock_guard<std::mutex> lock(g_lifecycle);
  const auto cached = g_models.find(pair);
  if (cached != g_models.end() && cached->second.directory == modelDir) {
    g_pair = pair;
    return kOk;
  }

  std::string modelConfig;
  try {
    modelConfig = detail::BuildConfig(modelDir);
  } catch (const std::exception &) {
    return kModelMissing;
  }

  try {
    if (g_models.size() == 2) {
      CancelLocked();
      g_service.reset();
      g_models.clear();
    }
    if (!g_service) {
      AsyncService::Config cfg;
      cfg.numWorkers = cpuThreads > 0 ? static_cast<size_t>(cpuThreads) : 1;
      cfg.cacheSize = 0;
      g_service = std::make_unique<AsyncService>(cfg);
    }

    auto options = marian::bergamot::parseOptionsFromString(modelConfig, /*validate=*/true);
    g_models[pair] = {modelDir, g_service->createCompatibleModel(options)};
    g_pair = pair;
    return kOk;
  } catch (const std::exception &) {
    g_service.reset();
    g_models.clear();
    g_pair.clear();
    return kNativeFailure;
  }
}

int EngineTranslate(const std::string &text, const std::string &languagePair, std::string &out) {
  std::lock_guard<std::mutex> singleRequest(g_translation);
  auto result = std::make_shared<Result>();
  try {
    std::lock_guard<std::mutex> lock(g_lifecycle);
    if (!g_service || g_models.empty() || languagePair != g_pair) return kNotReady;
    if (text.empty()) {
      out.clear();
      return kOk;
    }
    g_pending = result;
    ResponseOptions opts;
    opts.qualityScores = false;
    opts.alignment = false;
    opts.HTML = false;
    g_service->translate(g_models.at(languagePair).model, std::string(text), [weak = std::weak_ptr<Result>(result)](Response r) {
      auto result = weak.lock();
      if (!result) return;
      {
        std::lock_guard<std::mutex> lock(result->m);
        if (result->cancelled) return;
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
    return result->done || result->cancelled;
  });

  if (!finished || result->cancelled) {
    result->cancelled = true;
    return kCancelled;
  }

  out = std::move(result->text);
  return kOk;
}

void EngineCancel() {
  std::lock_guard<std::mutex> lock(g_lifecycle);
  CancelLocked();
}

void EngineRelease() {
  std::lock_guard<std::mutex> lock(g_lifecycle);
  CancelLocked();
  g_service.reset();
  g_models.clear();
  g_pair.clear();
}

bool EngineIsReady() {
  std::lock_guard<std::mutex> lock(g_lifecycle);
  return g_service && !g_models.empty();
}

const char *EngineVersion() { return "frostkeys-bergamot-3 (bergamot 9271618, marian 2781d73)"; }

}  // namespace frostkeys

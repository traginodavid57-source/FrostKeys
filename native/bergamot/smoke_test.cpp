#include <cstdio>
#include <string>

#include <exception>

#include "engine.h"

#define STEP(...) do { std::fprintf(stderr, __VA_ARGS__); std::fputc('\n', stderr); } while (0)

// Run with <directory> <source->target> <sample> for each installed pair.
int main(int argc, char **argv) {
  if (argc < 4 || (argc - 1) % 3 != 0) return 2;
  for (int i = 1; i < argc; i += 3) {
    const std::string pair = argv[i + 1];
    const std::string sample = argv[i + 2];
    if (frostkeys::EngineInit(argv[i], pair, 1) != frostkeys::kOk) return 1;
    std::string first, second;
    if (frostkeys::EngineTranslate(sample, pair, first) != frostkeys::kOk ||
        first.empty() || first == sample ||
        frostkeys::EngineTranslate(sample, pair, second) != frostkeys::kOk || first != second ||
        frostkeys::EngineTranslate(sample, "invalid", second) != frostkeys::kNotReady) return 1;
    STEP("%s OK: %s", pair.c_str(), first.c_str());
  }
  frostkeys::EngineRelease();
  frostkeys::EngineRelease();
  return frostkeys::EngineIsReady() ? 1 : 0;
}

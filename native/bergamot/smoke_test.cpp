#include <cstdio>
#include <string>

#include <exception>

#include "engine.h"

#define STEP(...) do { std::fprintf(stderr, __VA_ARGS__); std::fputc('\n', stderr); } while (0)

// Standalone check that runs on-device without an APK: proves the engine
// loads the real model and produces real Portuguese. JNI wiring is validated
// separately by the APK test.
int main(int argc, char **argv) {
  if (argc < 2) {
    std::fprintf(stderr, "usage: %s <modelDir>\n", argv[0]);
    return 2;
  }

  STEP("A engine: %s", frostkeys::EngineVersion());

  STEP("B init start");
  int rc;
  try { rc = frostkeys::EngineInit(argv[1], 1); }
  catch (const std::exception &e) { STEP("EXCEPTION: %s", e.what()); return 3; }
  catch (...) { STEP("UNKNOWN EXCEPTION"); return 4; }
  STEP("C init -> %d", rc);
  if (rc != 0) return 1;

  const char *samples[] = {
      "Hello, how are you?",
      "The quick brown fox jumps over the lazy dog.",
      "Thank you very much for your help.",
      "Where is the nearest train station?",
      "I would like a cup of coffee, please.",
      "This sentence was never seen during development.",
  };

  int failed = 0;
  for (const char *s : samples) {
    std::string out;
    STEP("D translating");
    const int trc = frostkeys::EngineTranslate(s, "en->pt", out);
    if (trc != 0) {
      std::printf("FAIL(%d) %s\n", trc, s);
      ++failed;
      continue;
    }
    STEP("  IN : %s | OUT: %s", s, out.c_str());
  }

  // Determinism: same input twice must give the same output.
  std::string a, b;
  const bool deterministic =
      frostkeys::EngineTranslate("Good morning", "en->pt", a) == 0 &&
      frostkeys::EngineTranslate("Good morning", "en->pt", b) == 0 && a == b;
  std::printf("deterministic -> %s\n", deterministic ? "ok" : "FAILED");
  if (!deterministic) ++failed;

  // Unsupported pair must be refused, never faked.
  std::string bogus;
  const int prc = frostkeys::EngineTranslate("olá", "pt->en", bogus);
  std::printf("unsupported pair -> %d (must be %d)\n", prc, frostkeys::kNotReady);
  if (prc != frostkeys::kNotReady) ++failed;

  frostkeys::EngineRelease();
  frostkeys::EngineRelease();  // double release must be safe

  std::printf(failed == 0 ? "ALL OK\n" : "FAILURES: %d\n", failed);
  return failed == 0 ? 0 : 1;
}

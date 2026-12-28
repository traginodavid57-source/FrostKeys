// SPDX-License-Identifier: GPL-3.0-only
#include "model_config.h"

#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <stdexcept>

namespace fs = std::filesystem;
using frostkeys::detail::BuildConfig;
using frostkeys::detail::YamlPath;

int main() {
  // Use a process-unique temp directory, including spaces and a YAML apostrophe.
  std::string pattern = (fs::temp_directory_path() / "frostkeys model 'test'-XXXXXX").string();
  if (!mkdtemp(pattern.data())) return 2;
  const fs::path dir(pattern);
  struct Cleanup {
    fs::path path;
    ~Cleanup() { std::error_code error; fs::remove_all(path, error); }
  } cleanup{dir};
  auto touch = [&](const char *name) { std::ofstream(dir / name) << "test"; };
  auto expect = [](bool ok) {
    if (!ok) throw std::runtime_error("model configuration test failed");
  };
  auto rejects = [&]() {
    try { BuildConfig(pattern); } catch (const std::runtime_error &) { return true; }
    return false;
  };
  touch("model.bin");
  touch("lex.bin");
  expect(rejects());
  touch("vocab.spm");
  auto vocab = YamlPath(pattern + "/vocab.spm");
  auto config = BuildConfig(pattern);
  expect(config.find("vocabs:\n- " + vocab + "\n- " + vocab + "\n") != std::string::npos);
  expect(config.find("mini-batch-words: 2048") != std::string::npos);
  touch("srcvocab.spm");
  expect(rejects());
  fs::remove(dir / "vocab.spm");
  expect(rejects());
  touch("trgvocab.spm");
  config = BuildConfig(pattern);
  expect(config.find("vocabs:\n- " + YamlPath(pattern + "/srcvocab.spm") +
                     "\n- " + YamlPath(pattern + "/trgvocab.spm") + "\n") != std::string::npos);
  touch("vocab.spm");
  expect(rejects());
  fs::remove(dir / "vocab.spm");
  fs::remove(dir / "model.bin");
  expect(rejects());
  expect(YamlPath("it's here") == "'it''s here'");
  std::cout << "Shared and split vocabulary configurations OK\n";
}

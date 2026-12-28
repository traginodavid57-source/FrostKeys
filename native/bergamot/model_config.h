// SPDX-License-Identifier: GPL-3.0-only
#pragma once

#include <sys/stat.h>

#include <sstream>
#include <stdexcept>
#include <string>
#include <utility>

namespace frostkeys::detail {

inline bool FileExists(const std::string &path) {
  struct stat st{};
  return ::stat(path.c_str(), &st) == 0 && S_ISREG(st.st_mode);
}

// Models with a shared SentencePiece vocabulary use vocab.spm twice;
// split models use source and target vocabularies in this exact order.
inline std::pair<std::string, std::string> VocabPaths(const std::string &dir) {
  const auto shared = dir + "/vocab.spm";
  const auto source = dir + "/srcvocab.spm";
  const auto target = dir + "/trgvocab.spm";
  const bool hasShared = FileExists(shared);
  const bool hasSource = FileExists(source);
  const bool hasTarget = FileExists(target);
  if (hasShared && !hasSource && !hasTarget) return {shared, shared};
  if (!hasShared && hasSource && hasTarget) return {source, target};
  throw std::runtime_error("Missing or ambiguous SentencePiece vocabulary files");
}

// Paths may contain spaces or YAML punctuation (e.g. a Termux smoke-test path).
inline std::string YamlPath(const std::string &path) {
  std::string quoted = "'";
  for (const char ch : path) {
    quoted += ch;
    if (ch == '\'') quoted += '\'';
  }
  return quoted + "'";
}

// The model's architecture is embedded in model.bin; keep the existing
// inference settings for shared and split vocabulary models alike.
inline std::string BuildConfig(const std::string &dir) {
  const auto model = dir + "/model.bin";
  const auto lex = dir + "/lex.bin";
  if (!FileExists(model) || !FileExists(lex))
    throw std::runtime_error("Missing model or lexical shortlist");
  const auto vocabs = VocabPaths(dir);

  std::ostringstream y;
  y << "models:\n"
       "- " << YamlPath(model) << "\n"
       "vocabs:\n"
       "- " << YamlPath(vocabs.first) << "\n"
       "- " << YamlPath(vocabs.second) << "\n"
       "shortlist:\n"
       "- " << YamlPath(lex) << "\n"
       "- false\n"
       "beam-size: 6\n"
       "mini-batch-words: 2048\n"
       "normalization: 0.6\n"
       "length-penalty: 1.0\n"
       "workspace: 128\n"
       "max-length-break: 128\n"
       "ssplit-mode: wrapped_text\n"
       "ssplit-prefix-file: \"\"\n";
  return y.str();
}

}  // namespace frostkeys::detail

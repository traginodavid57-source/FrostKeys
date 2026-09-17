# ❄️ FrostKeys - Guia de Contexto para OpenCode / Agentes de IA

Este documento serve como a principal referência de contexto de engenharia, arquitetura e diretrizes operacionais para o **OpenCode** (e outros assistentes de IA) ao trabalhar no repositório **FrostKeys**.

---

## 1. Identidade e Propósito do Projeto

- **Nome do Projeto**: FrostKeys
- **Application ID**: `com.orion.frostkeys` (Debug: `com.orion.frostkeys.debug`)
- **Package Base**: `helium314.keyboard.latin`
- **Origem**: Fork avançado do [HeliBoard](https://github.com/HeliBorg/HeliBoard) (que por sua vez descende do OpenBoard e AOSP LatinIME).
- **Natureza da Aplicação**: Teclado virtual completo para Android (**IME - Input Method Editor**), focado em privacidade e customização moderna.
- **Diferencial**: Combina a base offline e segura do HeliBoard com efeitos visuais modernos (**Frosted/Liquid Glass Blur**), suporte a **Emoji Kitchen** (geração de figurinhas em WebP 512x512 compatíveis com WhatsApp), painel de mídia **Klipy** (GIFs e stickers animados) e assistente de escrita opcional com **Google Gemini AI**.
- **Licença**: **GPL v3.0** (código derivado) com componentes Apache 2.0 (AOSP).

---

## 2. Stack Tecnológica

| Componente | Tecnologia | Detalhes |
|---|---|---|
| **Linguagens** | Kotlin 2.3.x + Java 17 + C/C++ (NDK) | Código híbrido: motor clássico em Java/C++, UI nova e helpers em Kotlin |
| **Ambiente Android** | `compileSdk = 36`, `targetSdk = 36`, `minSdk = 23` | NDK Version: `28.0.13004108` |
| **UI Framework** | Jetpack Compose + Android View System | Compose BOM `2025.11.01`, Material 3, Custom Canvas Views para digitação ultra-rápida |
| **Glassmorphism / Blur** | `dev.chrisbanes.haze:haze:0.7.3` + `RenderEffect` + Native Window Blur | Compatível com Android 12+ (fallback gracioso para versões anteriores) |
| **Processamento de Imagens** | Coil 2.7.0 + `webp-android:1.1.2` (`libwebp` JNI) | Conversão e redimensionamento de figurinhas em tempo real |
| **Rede & Serialização** | OkHttp 4.12.0 + `kotlinx.serialization` | Uso estritamente pontual para Klipy e Gemini AI |
| **Build & Tooling** | Gradle com Kotlin DSL (`build.gradle.kts`) | Wrapper Gradle incluído (`gradlew`) |

---

## 3. Arquitetura do Repositório e Módulos Principais

```
FrostKeys-main/
├── app/
│   ├── src/main/
│   │   ├── java/
│   │   │   └── helium314/keyboard/
│   │   │       ├── latin/                      # Core do IME e lógica de input
│   │   │       │   ├── LatinIME.java           # O InputMethodService central do teclado
│   │   │       │   ├── emojikitchen/           # Motor do Google Emoji Kitchen
│   │   │       │   │   ├── EmojiKitchenHelper.kt         # Parsing, download e cache de figurinhas
│   │   │       │   │   └── EmojiKitchenSuggestionView.kt # Exibição na barra de sugestões
│   │   │       │   ├── suggestions/            # Predição de palavras e barra de sugestões
│   │   │       │   ├── settings/               # Configurações do teclado
│   │   │       │   ├── inputlogic/             # Gerenciamento de buffers de texto e ações
│   │   │       │   └── stickers/               # Content Provider de stickers e mídias
│   │   │       ├── keyboard/                   # Views de renderização do teclado
│   │   │       │   ├── MainKeyboardView.kt     # Canvas e desenho de teclas
│   │   │       │   ├── AccessPointMenuView.kt  # Barra de ferramentas moderna / atalhos
│   │   │       │   ├── KlipyPalettesView.kt    # Painel de busca de GIFs/Stickers Klipy
│   │   │       │   ├── emoji/                  # Painel de emojis e figurinhas integradas
│   │   │       │   └── clipboard/              # Gerenciador da área de transferência
│   │   ├── jni/                                # Código nativo C++ (NDK)
│   │   │   ├── src/suggest/                    # Motor de predição e pontuação de dicionários
│   │   │   └── Android.mk                      # Build script NDK
│   │   ├── assets/
│   │   │   ├── emojikitchen/                   # emojikitchen_data.bin.gz (combinações offline)
│   │   │   ├── layouts/                        # Layouts de teclado (QWERTY, numérico, símbolos)
│   │   │   └── dicts/                          # Dicionários binários padrão
│   │   └── res/                                # Recursos Android (layouts XML, drawables, strings)
│   └── build.gradle.kts                        # Configurações do app, dependências e variantes
├── .github/workflows/                          # Workflows do GitHub Actions CI/CD
├── GEMINI.md                                   # Regras mandatórias de monitoramento do CI
└── contexto.md                                 # Este documento de referência
```

---

## 4. Recursos Críticos e Particularidades de Implementação

### 4.1. Emoji Kitchen & Envio de Figurinhas
- **Base de Dados**: O arquivo `app/src/main/assets/emojikitchen/emojikitchen_data.bin.gz` contém o mapeamento de pares de emojis para URLs do Google Emoji Kitchen.
- **Formato para WhatsApp**: O WhatsApp exige figurinhas em formato **WebP**, sem animação (ou animadas estritas), com dimensões exatas de **512x512** pixels e tamanho controlado.
- **Compartilhamento Rico**: As figurinhas são entregues via `InputContentInfoCompat` com `FileProvider` / `StickerContentProvider` configurado com a autoridade `com.orion.frostkeys.stickercontentprovider` (ou sufixo `.debug`).

### 4.2. Frosted Glass / Liquid Glass UI
- O efeito de desfoque de fundo usa a API nativa de **Window Blur** do Android 12+ (`WindowManager.LayoutParams.FLAG_BLUR_BEHIND` ou `RenderEffect`).
- **Atenção**: Em dispositivos anteriores ao Android 12 ou ROMs de fabricantes que desabilitaram o blur, o código possui fallback para cores sólidas com transparência para evitar crashes do sistema de renderização.

### 4.3. Privacidade & Acesso à Rede
- Por padrão, FrostKeys opera de forma **100% offline**.
- Chamadas de rede ocorrem **única e exclusivamente** quando o usuário insere suas próprias chaves de API para Klipy ou Google Gemini e aciona os respectivos recursos.
- Qualquer novo código de rede deve respeitar o princípio de fallback gracioso caso não haja conexão.

---

## 5. Diretrizes de CI/CD e Automação (Regra Mandatória)

Conforme estabelecido em `GEMINI.md`:
1. **Sempre após um `git commit` e `git push`**:
   - Consultar o status da execução no GitHub Actions para o repositório `traginodavid57-source/FrostKeys`.
   - O CLI do GitHub (`gh`) está autenticado no ambiente (`gh run list -R traginodavid57-source/FrostKeys`).
2. **Diagnóstico Automático**:
   - Se um job falhar (ex.: erro no `compileDebugKotlin`, `lint` ou `assembleDebug`), baixar os logs imediatamente (`gh run view <run_id> --log-failed -R traginodavid57-source/FrostKeys`).
   - Identificar a causa raiz, corrigir no código, commitar e enviar novamente até o build passar com sucesso (`conclusion: success`).

---

## 6. Comandos Comuns no Ambiente Local (Termux)

```bash
# Verificar status do repositório
git status

# Compilar APK de Debug
./gradlew assembleDebug

# Compilar variante rápida (sem minificação)
./gradlew assembleDebugNoMinify

# Executar testes unitários
./gradlew test

# Monitorar execuções do GitHub Actions
gh run list -R traginodavid57-source/FrostKeys --limit 5
```

---

## 7. Boas Práticas para Agentes de Código (OpenCode)

1. **Interoperabilidade Java/Kotlin**: O código base possui arquivos legados em Java que interagem com novas classes em Kotlin. Sempre verifique anotações de nulidade (`@Nullable`, `@NonNull`) e compatibilidade com lambdas e corrotinas.
2. **Desempenho no Caminho de Digitação**: O método `onCodeInput` e o ciclo de renderização de teclas em `MainKeyboardView` / `LatinIME` são executados a cada toque. **Nunca** realize operações pesadas de I/O, alocação excessiva de memória ou chamadas de rede na thread principal (UI).
3. **Preservação de Licenças e Cabeçalhos**: Mantenha os comentários de licença (`SPDX-License-Identifier`) e cabeçalhos existentes de autores ao modificar arquivos.
4. **Nenhum Dado Sensível no Git**: Chaves privadas, senhas de keystore e tokens nunca devem ser commitados no repositório.

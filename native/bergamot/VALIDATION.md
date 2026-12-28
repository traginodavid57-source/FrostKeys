# FrostKeys — tradução offline

O APK inclui a ponte JNI ARM64 e o catálogo. Os pesos ficam em `noBackupFilesDir/bergamot`.
A tela **Pacotes de tradução** combina o catálogo original fixado em
`app/src/main/assets/bergamot-0.3.3.json` com 51 novas direções em `bergamot-mozilla-v1.json`.
O primeiro catálogo tem prioridade e os pacotes instalados permanecem no mesmo local.
Para publicar outra versão, revise os nomes, os tamanhos e os hashes da origem Mozilla.
O botão **Atualizar** instala novamente a versão aprovada pelo app.

O catálogo adicional usa somente modelos estáveis 1.x de vocabulário único, pesos intgemm alphas
e shortlist. Os hashes são verificados antes da instalação e do primeiro uso. Os modelos v1 não exigem recompilação do JNI, mas a compatibilidade de inferência
de cada modelo adicional precisa ser validada no ARM64. Teste inglês ↔ neerlandês,
português → hindi via inglês e russo → português via inglês, além dos pares originais.
Algumas direções são unidirecionais; a lista de origem e destino respeita essa diferença.

Na preparação deste catálogo, os 153 arquivos adicionais responderam a HEAD com o tamanho
publicado. Os três arquivos de cada direção `ennl`, `nlen`, `enca`, `ruen` e `enhi` foram ainda
baixados e comparados com os SHA-256 publicados; todos os 15 coincidiram. Isso valida os downloads,
não a inferência no Android.

## Catálogo estendido (JNI v3)

O catálogo `bergamot-mozilla-v2.json` acrescenta 40 direções de tradução do Firefox, incluindo
japonês e coreano nos dois sentidos. São 110 direções no total e 56 idiomas distintos.
A lista estendida só é ativada quando a biblioteca anuncia `frostkeys-bergamot-3` ou `frostkeys-bergamot-4`.
Com a biblioteca v2 anterior, o APK continua oferecendo os 70 pares existentes.
As direções já instaladas mantêm os mesmos hashes, tamanhos e locais.

Os modelos de vocabulário separado usam `model.bin`, `lex.bin`, `srcvocab.spm` e
`trgvocab.spm`. O JNI rejeita pacotes com um vocabulário ausente ou ambíguo antes de
inicializar Marian. Os modelos de vocabulário compartilhado continuam usando `vocab.spm`.

Os 122 arquivos adicionais passaram pela checagem de tamanho HTTP HEAD; os 17 arquivos de
`enar`, `enja`, `enko`, `enru` e `jaen` passaram também por download completo e SHA-256.
O teste C++ de configuração (vocabulário único, dividido e incompleto) passou no host.
A inferência da biblioteca ARM64 ainda precisa ser testada no aparelho.

## Compilação nativa

Use Termux ARM64 com Clang, CMake, Ninja e Python. O script usa `BERGAMOT_WORK` ou
`~/.cache/bergamot-work`. O checkout recursivo do Bergamot deve estar em `bergamot-translator`
ou no caminho de `BERGAMOT_SRC`. Confira os commits em [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Compile PCRE2 10.39 em uma pasta separada. O código-fonte do PCRE2 vem do repositório
[PCRE2Project/pcre2](https://github.com/PCRE2Project/pcre2/tree/pcre2-10.39).

```sh
export BERGAMOT_WORK="$HOME/.cache/bergamot-work"
cmake -S "$BERGAMOT_WORK/pcre2" -B "$BERGAMOT_WORK/build-pcre2" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
  -DPCRE2_SUPPORT_JIT=ON -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DCMAKE_INSTALL_PREFIX="$BERGAMOT_WORK/pcre2-install"
cmake --build "$BERGAMOT_WORK/build-pcre2" --target install
bash native/bergamot/build.sh
```

Antes de enviar a biblioteca recompilada para o GitHub, execute o teste de inferência no Termux:

```sh
# O build.sh executa primeiro o teste da configuração C++.
bash native/bergamot/build.sh
strings app/src/main/jniLibs/arm64-v8a/libbergamot_bridge.so | grep frostkeys-bergamot
python3 native/bergamot/smoke-models.py enpt enja jaen
# Opcional: testar mais direções (~20–53 MiB por pacote).
python3 native/bergamot/smoke-models.py enko koen enru enar
```

O script baixa os arquivos oficiais, confere os hashes e executa cada modelo em um processo
separado. Se um modelo falhar, os outros testes continuam. Ele reutiliza os arquivos verificados
em `$BERGAMOT_WORK/smoke-models` e não altera os modelos instalados pelo APK.
Verifique as traduções impressas no terminal e não publique o binário como estável sem testar.

A ponte v4 publica dez métodos JNI e `JNI_OnLoad`. Confira o alinhamento de 16 KiB e as dependências
mostradas pelo script. A configuração de ARM usa Ruy. O Marian escolhe intgemm em x86 e x86_64.
Cada ABI adicional precisa de uma compilação própria, bibliotecas compatíveis e testes de inferência.
O APK atual oferece tradução em ARM64.

## Teste do motor

Para cada direção, use os três arquivos verificados do catálogo. Renomeie os arquivos locais para
`model.bin`, `lex.bin` e `vocab.spm`, na pasta do par. O teste carrega os modelos no mesmo processo,
repete cada tradução, rejeita a direção incorreta e libera a memória.

```sh
"$BERGAMOT_WORK/build-arm64-v8a/bergamot_smoke" \
  "$BERGAMOT_WORK/enpt" 'en->pt' 'Where is the nearest train station?' \
  "$BERGAMOT_WORK/pten" 'pt->en' 'Onde fica a estação de trem mais próxima?'
```

## Teste do APK

Compile com `./gradlew assembleDebug` usando o SDK 36 e o NDK 28.0.13004108.
Execute `./gradlew testRunTestsUnitTest` com Java 21 para o Robolectric no SDK 36.

1. Ative os recursos na nuvem e abra **Pacotes de tradução**. Baixe inglês → português,
   português → inglês e inglês → espanhol. Cancele um download e tente novamente.
2. Desative os recursos na nuvem e a conexão do aparelho. Abra **Traduzir** na barra de ferramentas.
   Teste a inversão, a detecção automática e português → espanhol via inglês.
3. Digite com **Ao digitar** ativo. Confirme que a prévia acompanha a última edição.
   Selecione uma frase e toque em **Inserir** para substituir a seleção.
4. Abra um campo de senha, um campo privado e um campo com aprendizado desativado.
   Verifique que o teclado bloqueia a tradução antes da leitura do texto.
5. Exclua um pacote, tente usar a direção correspondente e confira o atalho de download.

## Segunda engine: ONNX Runtime

O catálogo experimental oferece 66 pacotes OPUS-MT quantizados em 28 idiomas,
com aproximadamente 52–127 MiB por direção. Os quatro pacotes iniciais mantêm
seus arquivos, versões e hashes originais. Eles usam o encoder e o decoder
merged com cache de atenção. A seleção Automático prefere pacotes instalados,
depois Bergamot, e pode combinar engines via inglês. Selecionar uma engine
explicitamente restringe as rotas a ela.

O APK com JNI v3 mantém os modelos Bergamot; para habilitar ONNX, recompile a
ponte (v4) para expor SentencePiece e execute os testes de Bergamot novamente.
O Runtime vem do AAR oficial 1.23.2; os pesos só são baixados sob demanda.
As duas bibliotecas ARM64 extraídas do AAR oficial têm alinhamento de 16 KiB
(0x4000) e não declaram dependência de libc++_shared.so. A engine Kotlin foi
compilada isoladamente contra as classes do AAR.
Os quatro pacotes iniciais e seis novos (en→de, ko→en, en→hi, ru→en, no→de, en→xh)
passaram por SHA-256 dos pesos e inferência local em host com ONNX Runtime 1.23.2
e SentencePiece. Os demais foram verificados estruturalmente: licença do modelo
original, revisões fixas, metadados LFS dos pesos, SHA-256 e tamanho de todos os
arquivos menores, configuração Marian, tokenizadores e vocabulário compatíveis.
Ainda não houve inferência individual com todos os 66 pacotes. A execução Android ainda precisa
ser validada com o binário recompilado (especialmente memória, velocidade,
cancelamento e UI simultânea).

No APK, baixe en→zh e zh→en, selecione ONNX Runtime e traduza, em modo avião:
`Good morning, how are you today?` e `你今天好吗？`. Teste também en↔es;
depois escolha Automático e use pt→zh com pt→en Bergamot e en→zh ONNX instalados.
Teste digitação, apagar, mudança de idioma e fechar o painel durante inferência.

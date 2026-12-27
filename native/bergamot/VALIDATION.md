# FrostKeys — tradução offline

O APK inclui a ponte JNI ARM64 e o catálogo. Os pesos ficam em `noBackupFilesDir/bergamot`.
A tela **Pacotes de tradução** usa o catálogo fixado em `app/src/main/assets/bergamot-0.3.3.json`.
Para publicar outra versão, revise os nomes, os tamanhos e os hashes da origem Mozilla, altere o
catálogo e `MODEL_VERSION` juntos. O botão **Atualizar** instala novamente a versão aprovada pelo app.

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

A ponte publica seis métodos JNI e `JNI_OnLoad`. Confira o alinhamento de 16 KiB e as dependências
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

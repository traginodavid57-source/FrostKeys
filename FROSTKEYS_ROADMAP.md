# Roadmap do FrostKeys

## Digitação e figurinhas offline

- [x] Emoji Kitchen: sugestões automáticas, modo offline e catálogo online opcional.
- [ ] Figurinhas personalizadas a partir do texto digitado (primeira implementação, pendente de teste em dispositivo).
- [ ] Sugestões contextuais de figurinhas, além da composição de texto.
- [ ] Correção gramatical e pontuação inteligente offline.
- [ ] IA local para digitação: previsão de palavras e autocorreção contextual, respeitando o modo incógnito; manter o dicionário existente e avaliar modo híbrido.
- [ ] Liquid Glass opcional respeitando o tema do FrostKeys.
- [ ] Ditado por voz offline.

## IA local para digitação (pesquisa futura)

- Avaliar os modelos comunitários de português brasileiro [futo-portuguese](https://github.com/danmaxis/futo-portuguese) (pesos MIT segundo o autor) e [futo-keyboard-ptbr](https://huggingface.co/barddoo/futo-keyboard-ptbr) (pesos Apache-2.0).
- Avaliar o runtime [llama.cpp](https://github.com/ggml-org/llama.cpp), sem incorporar código do teclado FUTO.
- Antes de distribuir modelos, verificar licenças dos pesos e dos dados de treinamento, formato/tokenização, qualidade, RAM e latência em dispositivos reais. Não carregar modelos por padrão; disponibilizar downloads opcionais.
- Priorizar previsões e autocorreção; gramática, pontuação e sugestões de figurinhas podem exigir componentes próprios.

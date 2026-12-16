# Etapa 4.2 — Correção de Karaokê

[<- 4.1 Karaokê](etapa-4.1-traducao-karaoke.md) | [5.1 Remuxer ->](etapa-5.1-remuxer.md)

---

## Para que serve

Painel **"4.2 Correção de Karaokê"** da SPA (grupo **Karaokê**). No codigo, a fatia se chama `correcaoLegendas`.

Este modulo e o pos-processamento especializado de legendas traduzidas. A regra central e:

```text
Legenda original = referencia imutavel
Legenda traduzida = unico alvo de alteracao
```

Ele compara os arquivos `.ass` originais com os arquivos PT-BR ja traduzidos, preserva estrutura, tempos, estilos e tags da original, e grava somente a legenda traduzida. A original nunca deve ser reescrita.

Quando um contexto e informado, o modulo tambem pode acionar o LLM local para corrigir falas suspeitas depois da correcao estrutural. Sem contexto, a operacao e deterministica e nao usa LLM.

![Painel de Correcao de Legendas](../src/main/resources/static/img/screenshots/cura-legendas.webp)

---

## Pacote e classes principais

| Classe | Papel |
|--------|-------|
| `CorrigirLegendasUseCase` (`correcaoLegendas`) | Orquestra localizacao de pares, validacao de eventos, sanitizacao estrutural, correcao LLM opcional, logs e telemetria |
| `PareadorDeLegendas` | Diz qual traduzida é de qual original, ou por que nenhuma foi escolhida |
| `CopiaDaLegenda` (`legenda`) | Guarda a legenda como estava antes de a tela gravar por cima |
| `SanitizadorTagsService` | Restaura tags ASS da original na traducao e remove/escapa marcacoes invalidas |
| `LetraTraduzidaService` (`legenda`) | Separa a letra traduzida pela 4.1 da letra japonesa estragada; a [Análise de Legenda (1.4)](etapa-1.4-analise-conteudo.md) usa a mesma |
| `MarcacaoDaFala` | Decide que marcação se perdeu e tem de voltar, e qual fica |
| `PlacarDaCorrecao` | Conta o que aconteceu com cada legenda e monta a frase final |
| `CorretorTraducaoLlmService` | Camada opcional: corrige via LLM falas que ainda parecem quebradas |
| `ResultadoCorrecaoLegendas` | Record de retorno da operacao |
| `CorrecaoLegendasRelatorioJson` | Relatorio JSON completo da sessao |
| `LogEventoCorrecaoLegendas` | Evento de log estruturado com timestamp UTC |
| `CorrecaoLegendasLogPersistencia` | Persiste o relatorio JSON em `relatorios/<pasta>/correcao_legendas_*.json` |
| `CorrecaoLegendasController` | Endpoint REST novo e alias legado |

---

## Fluxo

```mermaid
graph TD
    A["Pasta original/ref (.ass)"] --> C["Pareador de arquivos"]
    B["Pasta traduzida PT-BR (.ass)"] --> C
    C --> D{"Eventos alinhados 1:1?"}
    D -->|Nao| E["Pula arquivo com aviso"]
    D -->|Sim| F["Sanitizador estrutural"]
    F --> G{"Contexto informado?"}
    G -->|Nao| K["Guarda a copia da legenda como estava"]
    K --> H["Grava traducao corrigida"]
    G -->|Sim| I["Valida fala e chama LLM se necessario"]
    I --> K
    H --> J["Relatorio JSON + Telemetria"]
```

---

## Pareamento de arquivos

A tela recebe duas pastas e procura, para cada original, a traduzida com o nome que a Tradução Local (2.1) dá:

```text
nome_ENG.ass  -> nome_PT-BR.ass   (ou nome_PTBR.ass)
nome_EN.ass   -> nome_PT-BR.ass   (ou nome_PTBR.ass)
nome.ass      -> nome_PT-BR.ass   (ou nome_PTBR.ass)
```

A traduzida sai sempre de dentro da pasta traduzida escolhida, nesta ordem:

1. **No lugar da original**: ao lado dela, ou na mesma subpasta (`S1/ep01_ENG.ass` com `S1/ep01_PT-BR.ass`).
2. **Em qualquer outra subpasta**, só quando há uma com aquele nome e ela não é de outra original.

Quando há dúvida, nada é gravado e a tela diz o que fazer:

| Situação | O que a tela mostra |
|----------|---------------------|
| duas traduzidas com o mesmo nome (a nova e a antiga, por exemplo) | `[Pulado] ep01_ENG.ass: há 2 legendas traduzidas com esse nome (antiga/..., nova/...). Nenhuma foi mexida. Deixe só uma ou escolha a pasta exata.` |
| só existe a versão incompleta, `_PT-BR.parcial.ass` | `[Pulado] ep01_ENG.ass: a tradução ainda está incompleta (.parcial). Termine na 2.3, em Falas sem tradução.` |
| duas originais da mesma traduzida (`ep01.ass` e `ep01_ENG.ass`) | `[Pulado] ep01.ass e ep01_ENG.ass são originais da mesma ep01_PT-BR.ass. Deixe só uma delas na pasta.` |
| nenhuma traduzida com aquele nome | `[Pulado] ep01_ENG.ass: não há legenda traduzida com esse nome na pasta traduzida.` |

- Com a incompleta ao lado da final, só a final é corrigida: é ela que vai para o vídeo.
- As cópias que outras telas guardam em `backup_...` não contam.
- Há vídeo com `PTBR` no próprio nome (`[DB]86_..._PTBR_ENG.ass`). Vale a marca do fim: essa é a original, e o par dela é `[DB]86_..._PTBR_PT-BR.ass`.
- O caminho copiado do Explorer, com aspas, é aceito nos dois campos.

---

## Sanitizacao estrutural

Regras principais:

1. A marcação que vem antes do texto visível (`{\...}`, `{=...}` ou `{*...}`) é comparada com a da original. O que falta na tradução volta; o que foi trocado volta ao valor da original.
2. Marcação inventada pela tradução sai do diálogo, mesmo quando a original já tem outra marca.
3. Corrupcoes legadas `\N=X` sao revertidas para `{=X}`.
4. `{texto}` sem `\`, `=` ou `*` na frente é nota, e nota não aparece na tela. A fala **inteira** entre chaves volta a aparecer (`{Bom dia}` → `Bom dia`), porque a original tem fala e a legenda ficaria vazia. A nota da original em que o programa mexeu no acento volta a ser a da original. Qualquer outra fica como está, com um aviso que mostra o texto: pode ser nota sua ou um pedaço da fala que o modelo prendeu ali.
5. Espaco em branco apos `}` **nao** e removido — falas de karaoke (OP/ED) usam tags validas no meio da linha, uma por silaba/palavra (ex.: `{\k50}Ka {\k30}ra`), e uma limpeza de espaco pos-`}` gruda as palavras entre si.
6. Se a original tem fala real (`isDialogo` + texto nao vazio) mas a traducao pareada chegou vazia, o arquivo **nao** e "corrigido" com um texto em branco — o evento e mantido como esta, contado a parte (`traducaoAusente`) e reportado como pendencia de revisao manual, em vez de mascarar uma falha de traducao anterior como sucesso.

O que **não** é perda, e por isso fica como está:

| Caso | Original | Tradução |
|------|----------|----------|
| itálico, que o programa tira de propósito | `{\i1}He can` | `Ele pode` |
| recuo invisível, que o programa tira antes de traduzir | `{\fscx60\alpha&HFF&}...{\r}Bell` | `Bell` |
| marca levada para o meio da frase | `{\pos(1,1)}MC:` | `MC: {\pos(1,1)}` |
| as mesmas marcas em outra ordem, ou com espaço | `{\fad(1,1)}{\an8}Hi` | `{\an8\fad(1,1)} Oi` |
| contorno que a Tradução de Karaokê (4.1) pôs na letra | `{\fad(1,1)}Beyond` | `{\fad(1,1)\bord2}Além` |

A marca a mais só fica quando a linha é música: o estilo está na lista de estilos de música ou a fala tem marca de tempo por sílaba (`\k`). `{\i0}` no começo da original não é itálico tirado: ele mantém o texto reto num estilo itálico, e volta quando se perde.

Se a letra também perdeu uma marca da original, a perdida volta e a que o programa pôs continua: original `{\fad(1,1)\pos(5,5)}Beyond`, tradução `{\fad(1,1)\bord2}Além`, resultado `{\fad(1,1)\pos(5,5)}{\bord2}Além`. A marca trocada não fica dos dois jeitos: `{\pos(2,2)}` no lugar de `{\pos(1,1)}` volta a ser só `{\pos(1,1)}`.

---

## Letra de música

A letra japonesa é de quem canta. Quando a tradução troca uma linha em japonês ou em romaji (pelo estilo, pela escrita ou pelo som das palavras), a tela devolve a linha original inteira, e o aviso `karaokê japonês/romaji restaurado` sai na tela.

A letra que a Tradução de Karaokê (4.1) traduziu **não** é dano, e fica como está:

- a original em cima e o português embaixo, na mesma linha da legenda (`You trembled before me\NVocê tremeu diante de mim`);
- só o português, quando o estilo se declara a camada em inglês (`Song ENG`, `ED - English`);
- só o português, em qualquer estilo, quando a letra original é toda em inglês pelos dicionários (`Take me home` em `Song JP`). É a mesma régua com que a 4.1 decide [traduzir essa letra](etapa-4.1-traducao-karaoke.md#inglês-cantado-na-camada-original-desde-24092026).

A letra que mistura as duas línguas (`mugen no Energy yobisamasu`) é japonesa, e volta. Voltam também a letra apagada e a palavra solta de até quatro letras em sílabas japonesas (`yo`, `hi`, `so`): no karaokê desenhado sílaba por sílaba ela é um pedaço do romaji, embora o dicionário inglês a aceite. A tela diz quantas letras ficaram em cada arquivo.

**Sem o dicionário** (hunspell ausente ou fora do ar) não dá para saber se a letra diferente foi traduzida ou estragada. Volta só o japonês que se reconhece sozinho: kana, kanji, e a letra com 80% ou mais das palavras em sílabas japonesas. Uma letra inglesa toda nessas sílabas, trocada no lugar, volta junto; a cópia anterior guarda a tradução. As outras letras ficam como estavam, a tela mostra `NÃO VERIFICADO: sem o dicionário de inglês, N letra(s) diferente(s) do original ficaram como estavam`, e a rodada termina em amarelo.

---

## Cópia antes de gravar

A tela grava por cima da legenda traduzida. Antes da gravação, a legenda como estava é copiada para a pasta do programa, e o caminho inteiro da cópia sai na tela:

```text
backups/correcao-legendas/correcao_yyyyMMdd_HHmmss/<subpasta>/<arquivo>.ass
```

- Há uma pasta por rodada, com as mesmas subpastas da pasta traduzida.
- Os bytes da cópia são conferidos com os da legenda. Se a cópia não puder ser feita (disco cheio, pasta sem permissão), a legenda **não** é gravada: a tela mostra o motivo e conta o arquivo como erro.
- Legenda que não muda não é regravada e não gera cópia.
- Para voltar atrás, copie o arquivo da pasta de cópias para o lugar da legenda. As cópias não são apagadas pelo programa.

---

## A frase final

| Cor | Frase | Quando |
|-----|-------|--------|
| verde | `Correção concluída: 12 corrigido(s), 3 sem alteração, 0 pulado(s), 0 com erro.` | todas as legendas foram vistas, e nenhuma ficou de fora |
| amarelo | a mesma, com pulado(s) | alguma legenda não foi mexida por falta de certeza; o motivo está na linha `[Pulado]` dela |
| amarelo | a mesma, com `Letras não verificadas: N (ficaram como estavam)` embaixo | faltou o dicionário de inglês; veja [Letra de música](#letra-de-música) |
| amarelo | `Correção parada antes do fim: ..., 5 não verificado(s).` | botão Parar; o que já foi corrigido fica gravado |
| amarelo | `NADA FOI VERIFICADO: nenhuma legenda original em <pasta>. Confira se as pastas não estão trocadas.` | nenhuma original na primeira pasta |
| vermelho | `Correção concluída com erro: ...` | alguma legenda não pôde ser lida, copiada ou gravada; ela ficou como estava |

Depois dela saem as contas de falas: corrigidas, refeitas pelo modelo e sem tradução.

Se uma pasta ou subpasta não puder ser lida, a tela mostra qual é e o motivo, e nenhuma legenda é alterada: com a lista incompleta, um par errado poderia parecer o único. Toda rodada deixa relatório e telemetria.

---

## Logs, JSON e telemetria

A correcao registra:

```text
logs/console-web.log
logs/telemetria_compartilhada.json
relatorios/<pasta-traduzida>/correcao_legendas_yyyyMMdd_HHmmss.json
```

O console web recebe as linhas via SSE no canal:

```text
correcao-legendas
```

A linha do console sai **sem relogio** (o console web carimba a hora local no navegador). O instante UTC fica no campo proprio de cada evento persistido (`LogEventoCorrecaoLegendas`) no relatorio JSON. Nao ha tempo relativo por linha.

---

## Endpoints REST

### `POST /api/correcao-legendas`

Endpoint oficial.

```json
{
  "diretorioOriginal": "C:/animes/obra/legendas-en",
  "diretorioTraduzido": "C:/animes/obra/legendas-ptbr",
  "contextoId": "gundam-0083"
}
```

### `POST /api/cura-tags`

Alias legado mantido para compatibilidade.

| Campo | Obrigatorio | Descricao |
|-------|:-----------:|-----------|
| `diretorioOriginal` | Sim | Pasta com legendas originais/referencia |
| `diretorioTraduzido` | Sim | Pasta com legendas PT-BR que podem ser alteradas |
| `contextoId` | Nao | Ativa correcao textual via LLM local |

Respostas (as duas rotas):

| HTTP | Quando |
|------|--------|
| `202` | Trabalho aceito e enviado para a fila unica do pipeline; o progresso sai no canal SSE `correcao-legendas` |
| `400` | Pasta nao informada, pasta inexistente, caminho invalido ou `contextoId` desconhecido |
| `409` | O pipeline ja esta ocupado com outra operacao |

---

## Decisoes importantes

- A original e somente leitura.
- A traducao e o unico arquivo gravado, e só depois de guardada a cópia de como ela estava.
- A revisao de lore continua em modulo separado (`revisaoLore`).
- Este modulo e pos-processamento/refinamento estrutural da legenda pronta.
- Telemetria e relatorio JSON sao parte obrigatoria da operacao.

---

## Navegacao

| Anterior | Proximo |
|----------|---------|
| [<- 4.1 Karaokê](etapa-4.1-traducao-karaoke.md) | [5.1 Remuxer ->](etapa-5.1-remuxer.md) |

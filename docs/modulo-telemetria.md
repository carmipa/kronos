# 📊 Módulo: Telemetria

[← Contextos & Lore](modulo-contextos-lore.md) | [Metadados de Anime →](modulo-metadados-anime.md)

---

## Para que serve

Rastreia **todas** as operações do pipeline (análise, extração, leitura de legenda em imagem, tradução, correção, revisão, remux) em um armazenamento único e persistente, alimentando o painel **Telemetria** da UI em tempo real via SSE e permitindo auditoria histórica de tudo que já foi processado.

![Painel de Telemetria](../src/main/resources/static/img/screenshots/telemetria.webp)

---

## Arquitetura

```mermaid
graph TB
    subgraph OPS["Operações do pipeline"]
        AN["Análise"]
        OC["Legenda em imagem (1.5)"]
        FU["Faixa única para TV (1.6)"]
        TR["Tradução"]
        CO["Correção/Revisão"]
        RX["Remuxer"]
    end

    OPS -->|registrar*| TS["TelemetriaService<br/>(@Service @ApplicationScoped)"]
    TS --> MEM1["bancoMidia (Map)"]
    TS --> MEM2["bancoLlm (Map)"]
    TS --> MEM3["bancoOperacoes (List)"]
    TS -->|escrita atômica<br/>.tmp + Files.move ATOMIC_MOVE| JSON[("logs/telemetria_compartilhada.json")]
    TS -->|@PostConstruct| JSON
    SSE["TelemetriaStreamResource<br/>/api/telemetria/stream"] -->|"registra o sink"| TS
    TS -->|"scheduler - broadcast a cada 5 s"| UI["Painel Telemetria (SSE)"]
    API["GET /api/telemetria"] --> TS
    EXP["GET /api/telemetria/exportar"] --> JSON
    TS -->|"eventos ao vivo, opcional"| RED[("Redis Streams<br/>kronos:telemetria:&lt;fatia&gt;")]
```

- **`TelemetriaService`** mantém 3 bancos em memória e **persiste imediatamente** a cada `registrar*()` — escrita atômica (grava em `.tmp` e faz `Files.move` com `ATOMIC_MOVE`) para não corromper o arquivo se o processo cair no meio da escrita.
- **Tetos:** o histórico guarda no máximo **500 operações**, e cada episódio guarda no máximo **30 avisos** (o resto vira uma linha `(+N avisos omitidos…)`; a lista integral fica no relatório da operação).
- No `@PostConstruct`, recarrega o JSON existente — a telemetria **sobrevive a restarts** do servidor.
- **"Telemetria compartilhada"** = esse arquivo canônico, fonte de verdade das operações de **análise, extração, remux e correções** (não é por sessão nem por anime).

> **Atenção (FASE E8):** a **Tradução Local** NÃO escreve mais neste arquivo — ela ganhou um **arquivo canônico próprio** (`logs/telemetria_traducao.json`), descrito na próxima seção. O `telemetria_compartilhada.json` segue vivo para as demais operações.

---

## Telemetria própria da Tradução Local (`logs/telemetria_traducao.json`)

Para isolar a Tradução Local do módulo `telemetria` (o fence ArchUnit proíbe a aresta `traducao → telemetria`), a fatia escreve seu **próprio** arquivo canônico via `TelemetriaTraducaoAdapter`, lido pelo painel através de `TelemetriaTraducaoLeitura`.

- **Dedup por episódio (nunca append-only):** o registro mais recente de um episódio **substitui** o anterior (chave = nome normalizado). Escrita atômica (`.tmp` + move seguro); um arquivo ilegível é **preservado** como `.corrompido_<timestamp>` em vez de destruído.
- **Schema 1.1 — `pendenciasPorCausa`:** além dos 4 contadores da fatia (alucinações prevenidas, respostas rejeitadas, falhas recuperadas, fallbacks mantidos), cada episódio carrega um **KPI estruturado** que classifica as falas pendentes por `(categoria × causa-raiz)` — ex.: `DIALOGO × MARCADORES_CORROMPIDOS`, `DIALOGO × ECO` — para o painel mostrar *por que* algo não traduziu, não só *quanto*.
- **Falas publicadas iguais ao original (`logs/falas-nao-traduzidas/<obra>/<episódio>.jsonl`):** uma linha por fala, com `motivo` e `detalhe`, sobrescrita a cada tradução do episódio. No motivo `TRADUCAO_IGUAL_AO_ORIGINAL`, o `detalhe` diz quem produziu o texto: o modelo nesta execução, o cache, o conserto do cache, o glossário, o tradutor de máquina, o reforço da lore ou a fonte que já estava em português. No motivo `PENDENTE`, o `detalhe` é a causa que o console mostrou para aquela fala. **Arquivos gravados por versões anteriores** trazem em todos esses casos a frase "o LLM devolveu texto identico — legitimo em nome proprio e fala de uma palavra", sem "nesta execucao": ali ela não prova que o modelo foi chamado. Também trazem a mesma frase em toda fala pendente ("sem traducao aproveitavel — marcador corrompido…"), que não diz a causa. O episódio só ganha o detalhe novo quando é traduzido de novo.

---

## De um episódio ruim à linha de log

Desde 28/12/2026 todo registro de telemetria, de qualquer tela, diz de onde veio:

| Campo | O que é |
|---|---|
| `versao` | commit do programa; `-alterado` quando havia mudança local, `desconhecida` quando não deu para saber |
| `rodada` | código do pedido feito na tela; todos os arquivos do mesmo lote têm o mesmo |
| `execucao` | carimbo do processo: o log dele é `logs/execucoes/kronos-<execucao>.log` |
| `contextoHash` | impressão digital do prompt da obra, na tradução, no karaokê e na revisão de lore |

Para investigar, pegue a linha do episódio em `logs/telemetria_execucoes.jsonl`, abra o log da
`execucao` e procure pela `rodada`. Cada linha do log traz `[rodada=… arquivo=… lote=…]`, então a busca
pelo código mostra só aquele trabalho.

Registros anteriores ficam com os campos vazios: vazio quer dizer que não se sabia. Só `versao` e
`rodada` vão para o dataset público.

---

## Telemetria da tela 1.5

A [1.5 Ler Legenda em Imagem](etapa-1.5-legendas-em-imagem.md) tem dois registros próprios em `logs/`, com uma linha JSON por acontecimento:

| Arquivo | Uma linha por | O que leva |
|---------|---------------|------------|
| `telemetria_ocr_execucoes.jsonl` | arquivo da rodada, inclusive o que falhou e o que nem foi aberto | Nome e SHA-256 do arquivo de imagens (no DVD, também o do `.sub`), obra, tempos, contagem de falas e de dúvidas, desfecho e causa |
| `telemetria_ocr_revisoes.jsonl` | revisão salva | SHA-256 do arquivo de imagens, obra, quantas falas foram decididas, quantas mudaram e quantas faltam |

- **Nunca o texto de uma fala.** Só número, código, nome de arquivo e SHA-256.
- **Teto de 20.000 linhas** em cada arquivo, com 1.000 de folga antes de tirar as mais antigas.
- **No histórico geral** entra uma operação por pasta convertida (`Leitura de legendas em imagem (OCR)`) e uma quando a revisão de uma legenda termina (`Revisão de legendas em imagem (OCR)`), não a cada vez que se salva.
- **Se o registro falhar**, o log ganha um aviso e a legenda sai do mesmo jeito.
- **A contagem por motivo de dúvida ganhou a segunda leitura** em 21/12/2026 (coluna `duvidaReleitura`, linha de conversão com `schemaVersion` 2). Nas linhas de antes ela fica vazia, porque não foi medida; não é zero.

As duas tabelas também vão para o dataset público, descrito mais abaixo.

---

## O que é rastreado

| Registro | Campos principais |
|----------|---------------------|
| `MidiaTelemetria` (por vídeo) | Formato do contêiner, tamanho MB, duração, codec, resolução, fps e a lista de legendas (`LegendaTelemetria`: índice, idioma, formato, tipo, categoria, traduzível e `diferencaFimSegundos`) |
| `LlmTelemetria` (por episódio traduzido) | Modelo LLM usado, total de linhas, falas traduzidas, falas do cache, tempo total, erros, nome do anime/temporada |
| `OperacaoTelemetria` (genérica) | Tipo, detalhe (pasta), duração, arquivos processados, itens detectados/corrigidos, timestamp ISO — cobre leitura de legenda em imagem, exame e geração da faixa única para TV, revisão, correção Google, limpeza de cache, remuxer |
| Contador de alucinações prevenidas | Quantas vezes o `MascaradorTags`/validadores impediram uma tag corrompida de ir parar no arquivo final |

Arquivo que ficou à espera quando o [freio da rodada](etapa-2.1-traducao-llm.md#freio-da-rodada) pausou o lote sai com
`statusFinal` `PAUSADO`: não é falha, não conta como episódio traduzido, e o registro seguinte do mesmo arquivo diz se ele foi
traduzido depois. As falas de exemplo da pausa aparecem só na tela, nunca na telemetria.

As operações que chamam `finalizarOperacao` (leitura de legenda em imagem, revisão de legendas, correções, karaokê) também gravam, em `relatorios/<pasta-da-operação>/`, um relatório `.txt` + `.json` individual timestampado, além da cópia no JSON compartilhado. Quem só chama `registrarOperacao` não gera esse relatório.

---

## Endpoints REST

### `GET /api/telemetria`

Retorna `TelemetriaResumo`:

```json
{
  "cacheCount": 42,
  "totalEpisodios": 12,
  "totalLinhas": 3841,
  "tempoMedioPorLinhaMs": 850,
  "totalCacheHits": 2103,
  "historicoOperacoes": [
    { "nomeOperacao": "...", "detalheOperacao": "...", "duracaoFormatada": "...", "taxaSucesso": 97,
      "origem": "...", "duracaoMs": 1234, "registradoEm": "2026-10-14T12:00:00Z",
      "itensDetectados": 68, "itensCorrigidos": 66 }
  ],
  "traducoesLlm": [ ],
  "operacoes": [ ],
  "revisaoLore": { "totalSessoes": 0, "totalArquivosProcessados": 0, "totalFalasSinalizadas": 0,
                   "totalFalasCorrigidas": 0, "taxaCorrecaoPercent": null },
  "alucinacoesPrevenidas": 17,
  "totalErros": 3,
  "jvmCpuUso": 12.4,
  "jvmThreadsAtivas": 24,
  "jvmHeapUsadoBytes": 536870912,
  "jvmHeapMaxBytes": 4294967296,
  "arquivosSanitizados": 0,
  "respostasTraducaoRejeitadas": 0,
  "falhasTraducaoRecuperadas": 0,
  "fallbacksTraducaoMantidos": 0
}
```

Inclui **métricas de JVM em tempo real**: CPU do processo (em %), threads ativas e heap usado/máximo **em bytes**. `registradoEm` é o instante UTC (ISO-8601); o navegador converte para a hora local.

Na tela, a coluna **Corrigidos** do histórico mostra `itensCorrigidos de itensDetectados` ("66 de 68"); `taxaSucesso`
(divisão inteira, arredondada para baixo) fica só por compatibilidade — ela exibia "0%" para 91 de 24.441. O
**funil** soma a lista `traducoesLlm`: falas traduzíveis (`totalLinhas`, com repetição) e os textos distintos que
vieram do cache (`falasDoCache`) ou do LLM (`falasTraduzidas`); a **eficiência do cache** é cache ÷ (cache + LLM),
na mesma unidade. Nenhuma barra é estimada.

### `GET /api/telemetria/exportar`

Download do arquivo bruto `logs/telemetria_compartilhada.json` como anexo `kronos_telemetria_segura.json`.

### `GET /api/telemetria/stream` (SSE, JAX-RS puro)

Implementado em `TelemetriaStreamResource` (JAX-RS puro, não Spring-style, para evitar colisão de rota com o dispatcher), que **só registra** o `SseEventSink` no `TelemetriaService`. O agendador fica no `TelemetriaService`: um `ScheduledExecutorService` faz `broadcast()` do `TelemetriaResumo` serializado a cada **5 segundos** para todos os clientes conectados.

### Telemetria por fatia

| Endpoint | O que faz |
|----------|-----------|
| `POST /api/telemetria/consolidar-fatias` | Reúne a telemetria espalhada em `relatorios/` num arquivo por fatia, `logs/telemetria_fatia_<fatia>.json`, com o `detalhe` **sanitizado** (sem caminho absoluto). Não toca nos arquivos de origem e é **idempotente**: rodar duas vezes não duplica. |
| `GET /api/telemetria/fatias` | Lista as fatias consolidadas com a contagem de cada uma; lista vazia = ainda não consolidou. |
| `GET /api/telemetria/fatias/{fatia}` | As operações de uma fatia. Fatia sem consolidado responde `404` com `"motivo": "NAO_CONSOLIDADA"`. |

### Fluxo ao vivo (Redis Streams, opcional)

`RedisFluxoTelemetriaAdapter` publica os eventos num Redis Stream **por fatia**, para acompanhar a execução ao vivo e reler depois de um F5. É opcional: sem Redis o KRONOS funciona por inteiro, nenhuma falha de publicação sobe ao pipeline, e o arquivo em disco continua sendo a fonte durável. `GET /api/fluxo/status` informa se está conectado e quantos eventos há, e alimenta o card de fluxo de telemetria no painel inicial.

No KRONOS aberto no Windows, o Redis liga sozinho: ao abrir, o `LigadorRedisLocal` liga o Docker e sobe o Redis em segundo plano, e o card acompanha ("Ligando o Redis…", depois os eventos ou o motivo da falha). O que ele faz, a porta, a senha e como desligar estão em [Contêiner](ref-docker.md#o-redis-liga-sozinho-com-o-kronos-aberto-no-windows).

### `POST /api/telemetria/publicar-dataset`

Botão **"Publicar Dataset"** do painel: publica a telemetria como **dataset público** no repositório Git dedicado **[`kronos-anime-translation-telemetry-dataset`](https://github.com/carmipa/kronos-anime-translation-telemetry-dataset)** (convenção da comunidade `[NomeDoSistema]-telemetry-dataset`, voltada a pesquisa/ML/AIOps).

Fluxo do `TelemetriaDatasetService`:

1. **Consolida por fatia antes** (o mesmo `consolidar-fatias` acima), para o snapshot não sair com o retrato da publicação anterior;
2. **Limpa linha a linha** (`LimpezaDatasetPublico`, desde 28/12/2026) — só sai campo declarado. Nome de arquivo, grupo, pasta, SHA-256, fala e letra de música não saem; do nome do arquivo ficam temporada, episódio, faixa, formato, resolução e codec, e cada aviso vira um código de motivo com a quantidade. As linhas que já estavam publicadas passam pela mesma limpeza. Fabricante e modelo da máquina não são publicados;
3. **Gera**, em `metrics/` no repositório local (clonado/bootstrapado automaticamente, com README e LICENSE na primeira publicação):
   - `kronos-telemetria-dataset.json` (resumo agregado + ambiente de execução);
   - os acervos acumulados `kronos-telemetria-execucoes.jsonl` (tradução), `kronos-karaoke-execucoes.jsonl` (karaokê), `kronos-ocr-execucoes.jsonl` (legendas em imagem convertidas, uma linha por arquivo) e `kronos-ocr-revisoes.jsonl` (uma linha por revisão salva dessas legendas);
   - `kronos-midias.jsonl`, a ficha técnica dos vídeos analisados na 1.1, com as tabelas `kronos-midias.csv`, `kronos-midias-audios.csv` e `kronos-midias-legendas.csv`;
   - `fatias/kronos-fatia-*.json`, uma por fatia, **acumuladas**: a operação publicada que esta máquina não tem mais continua lá (`AcervoDeOperacoes`);
   - `csv/kronos-*.csv` — resumo, ambiente de execução, traduções LLM, operações, execuções, avisos, karaokê, avisos de karaokê, legendas em imagem (`kronos-ocr.csv`) e revisões delas (`kronos-ocr-revisoes.csv`). No karaokê, `traduzidas` e `reaproveitadasCache` mudaram de sentido em 16/12/2026 ([leitura do resumo](etapa-4.1-traducao-karaoke.md#resultado-no-acervo)). Nas duas tabelas de OCR, vazio é o que não foi medido e `0` é o que foi medido e deu zero; as duas, e os acervos delas, só levam número e código, nunca nome de arquivo nem texto de fala;
4. **Confere o resultado** (`GuardaDatasetPublico`) — lê todos os arquivos de `metrics/` e recusa a publicação inteira, antes do commit, se achar nome de arquivo, caminho, endereço, marcação de legenda ou impressão digital;
5. **Commita e faz push** — cada publicação é um commit; o histórico Git é a linha do tempo dos snapshots.

**A chave dos códigos anônimos.** `idArquivo` e `idMidia` são calculados com a chave de `chaves/dataset-id.chave`, criada na primeira publicação e fora do Git. Ela precisa ser **a mesma no desktop e no notebook**: copie o arquivo à mão. Com outra chave, ou sem ela, a publicação é recusada, porque os mesmos arquivos entrariam em dobro. Guarde uma cópia; quem tem a chave consegue reconhecer os arquivos, então ela não pode ser publicada.

**O dataset só cresce.** Até 28/12/2026 as fatias eram regravadas com o que a máquina tinha, e a foto guarda só as últimas 500 operações: 863 operações e 396 traduções já publicadas não estavam mais nos arquivos atuais. Em 29/12/2026 elas foram recuperadas do histórico, já limpas. `origemDoRegistro`, em `kronos-operacoes.csv` e `kronos-execucoes.csv`, diz de onde veio cada linha: `EXECUCAO` é o registro normal; `FOTO_ANTIGA`, o recuperado, com célula em branco no que a época não guardava; `TESTE_AUTOMATICO`, a operação recuperada com prova de que era teste do programa. `kronos-operacoes.csv` sai das fatias, e não da foto, e tem uma coluna por medida.

O histórico Git do dataset recomeçou em 28/12/2026, já no formato limpo. O anterior tem falas e nomes de arquivo; está guardado fora do GitHub e não pode ser publicado como está.

Configuração em `application.yml`: `telemetria-dataset.repositorio-local` (padrão `${KRONOS_DATASET_REPO:../kronos-anime-translation-telemetry-dataset}`), `repositorio-remoto` e `telemetria-dataset.hardware.*` (se publica o ambiente de execução e se detecta o hardware automaticamente). Único passo manual, uma vez: criar o repositório vazio no GitHub.

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← Contextos & Lore](modulo-contextos-lore.md) | [Metadados de Anime →](modulo-metadados-anime.md) |

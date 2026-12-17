# 🗃️ Etapa 2.3 — Correção de Cache

[← 2.2 Tradução sem Lore](etapa-2.2-traducao-sem-lore.md) | [3.1 Revisão de Legendas →](etapa-3.1-revisao-legendas.md)

---

## Para que serve

Depois da tradução inicial sobram, tipicamente, dois problemas: **falas que o LLM não traduziu**
(resíduo em inglês, fallback silencioso) e **erros de concordância de gênero em PT-BR** — o inglês
não marca gênero em pronomes e adjetivos como o português, e `"her sword"` vira `"sua espada dele"`
por calque.

Esta tela ataca os dois **no banco de cache**, que é o que alimenta as próximas traduções. Para
consertar a legenda **já entregue**, as telas são a [3.1](etapa-3.1-revisao-legendas.md), a
[3.2](etapa-3.2-revisao-lore.md) e a [3.3](etapa-3.3-revisao-concordancia.md).

---

## Falas sem tradução: terminar um episódio parcial

Às vezes o modelo não acerta uma fala nem depois de todas as tentativas. O episódio então sai como
`<nome>_PT-BR.parcial.ass`, e a 3.1, a 3.2 e a 3.3 não o aceitam. Desde 16/12/2026 o quadro **Falas sem
tradução** resolve isso sem modelo, sem a legenda em inglês e sem rodar a 2.1 de novo.

1. Escolha a obra no alto da tela e clique em **Mostrar**. Sem obra, a procura é em todas. Nada é alterado.
2. Abra o episódio. Cada fala aparece com o horário, a fala de antes, a de depois e o motivo registrado.
3. Escreva a tradução, ou marque **Manter em inglês** quando o inglês já está certo, como num nome.
4. Clique em **Guardar e gerar**. O que você escreveu vai para o cache, com cópia do arquivo antes. O episódio em
   que não falta mais nada já sai com a legenda final, na pasta em que a última legenda está.

| Na tela | O que quer dizer |
|---|---|
| **Trecho 1 de 3** | a cor, o tamanho ou o itálico muda no meio da fala; cada parte tem o seu campo, e a formatação volta sozinha |
| campo já preenchido | a legenda já tem uma tradução ali, e o cache não; confira e guarde |
| "Aparece 4 vezes neste episódio" | a tradução vale para todas |
| "Texto montado letra a letra" | não dá para escrever; rode a 2.1 de novo ou marque **Manter em inglês** |
| **Gerar a legenda final dos episódios completos** | já não falta tradução no cache, mas a final ainda não saiu com ela |

A fala que você escreve leva a [marca de revisão](#falas-que-você-revisou): nenhuma etapa automática a muda depois.
Só vão para o cache as falas de episódios que você abriu. Se uma for recusada, nada daquele episódio é gravado, e ela
mostra o que acertar.

Viu um erro de digitação depois de guardar? Clique em **Corrigir**, na própria fala, acerte o texto e guarde de novo. Se a
legenda final já tinha saído, ela sai outra vez com a correção, e o que você mudou nela continua valendo. O botão existe
até a lista ser mostrada de novo; depois disso, corrija na própria legenda.

A legenda final é montada com o cache e com a cópia da última legenda publicada (a pasta `.publicado` ao lado do
cache):

- O que você mudou direto na parcial continua valendo, como na [2.1](etapa-2.1-traducao-llm.md). Se a mesma fala tem um texto seu
  na legenda e outro no cache, fica o da legenda, e a tela diz em quantas falas isso aconteceu.
- A parcial continua na pasta. Uma final que já existia ganha cópia antes de ser trocada.
- Sem essa cópia, ou quando ela é de outra versão do episódio, nada é gravado, e a tela pede uma passada na 2.1. Antes
  dela, [marque as correções](ref-solucao-problemas.md#marcar-de-uma-vez-as-revisões-antigas-do-cache) que você fez à mão
  nesta obra: sem a marca, a 2.1 pode trocá-las.
- Se a legenda não está mais na pasta, por exemplo com o disco desligado, as falas ficam guardadas. Ligue o disco e
  clique em **Gerar a legenda final**.

A tradução feita na [2.2, sem lore](etapa-2.2-traducao-sem-lore.md) fica na pasta `sem_lore` do cache da obra e não entra
na procura comum: escolha **Sem obra** e, em **Pasta do cache de traduções**, essa pasta.

---

## Os três fluxos sobre o cache

| Endpoint | Use case | Atua sobre | Método |
|----------|----------|-------------|--------|
| `POST /api/corrigir-cache` | `LimparCacheUseCase` | `cache/**/*.cache.json` | **Nenhum corretor** — invalida (`traduzido = ""`) as entradas que o `ClassificadorEntradaCacheService` marca como falha, forçando retradução na próxima passada de `/api/traduzir` |
| `POST /api/corrigir-scraping` | `CorrigirComGoogleUseCase` | `cache/**/*.cache.json` | **Google Translate** (scraping da API pública `translate.googleapis.com`) |
| `POST /api/revisar-cache` | `RevisarCacheUseCase` | `cache/**/*.cache.json` | **LLM local** — foco em concordância PT-BR |

```mermaid
graph TD
    Cache[("🗃️ cache/**/*.cache.json<br/>alimenta as próximas traduções")]
    Cache --> A["🧹 POST /corrigir-cache<br/>invalida entradas com falha → força retradução"]
    Cache --> B["🌐 POST /corrigir-scraping<br/>Google Translate"]
    Cache <--> P["✍️ GET e POST /corrigir-cache/pendentes<br/>Falas sem tradução: você escreve a que faltou"]
    Cache --> C["🧠 POST /revisar-cache<br/>LLM: concordância PT-BR"]

    classDef fonte fill:#78350f,stroke:#FBBF24,color:#F9FAFB,stroke-width:2px
    classDef limpa fill:#1e293b,stroke:#6B7280,color:#F9FAFB
    classDef web fill:#134e4a,stroke:#2DD4BF,color:#F9FAFB
    classDef llm fill:#4c1d95,stroke:#C4B5FD,color:#F9FAFB
    class Cache fonte
    class A limpa
    class B web
    class C llm
```

> **Quando usar qual:** se a legenda final ainda tem falas 100% em inglês, comece por
> `/corrigir-cache` e rode `/traduzir` de novo — é o mais barato e reaproveita o LLM já
> configurado. Se restarem resíduos, `/corrigir-scraping` entrega algo melhor que "sem tradução
> nenhuma", sem custo. Para erro sutil de gênero, `/revisar-cache` é mais lento, mas entende a lore
> do contexto.
>
> **Escopo:** sem `contextoId`, a varredura pega todos os caches da pasta; com `contextoId`, só os
> caches daquela obra, pela **proveniência** gravada em cada arquivo (cache antigo sem proveniência
> entra). As subpastas `karaoke/`, `auditoria/` e `sem_lore/` nunca são tocadas.
>
> **O cache é propriedade de um dono único** (o peer `cachetraducao`). Nenhuma outra fatia escreve
> nele — ver [Arquitetura](arquitetura.md).

![Painel de Correção de Cache — reúne os fluxos 1, 2 e 3 sobre o cache](../src/main/resources/static/img/screenshots/correcao-cache.webp)

---

## Fluxo 1 — Limpeza de cache (`traducaoCorrige`)

`LimparCacheUseCase` varre os `*.cache.json` e **invalida** (`traduzido = ""`) as entradas que o `ClassificadorEntradaCacheService` marca como `NAO_TRADUZIDA` (idêntica ao original sem que a lore autorize), `INVALIDA` (reprovada pela validação da tradução, que desde 16/12/2026 olha também o inglês, como na 2.1: "Não recebi nenhum relatório assim!" é boa quando a fala original diz isso) ou `ROMAJI_TRADUZIDO` (camada de romaji com tradução gravada). A fala que seria uma dessas, mas que [você revisou](#falas-que-você-revisou), sai `REVISADA` e fica como está. Tradução idêntica que a lore autoriza (nome, sigla, termo protegido) e linhas protegidas (karaokê, estilos musicais, linhas gráficas) ficam como estão. Cada arquivo alterado ganha backup e escrita atômica. Não chama nenhum serviço externo; o objetivo é só preparar o terreno para que a próxima execução de [`/api/traduzir`](etapa-2.1-traducao-llm.md) trate essas falas como pendentes de novo.

---

## Fluxo 2 — Correção/Revisão via Google Translate (`raspagemCorrecao`)

- **`GoogleTranslateScraper`** (`infrastructure`, reutilizado por `raspagemRevisao`) chama `https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=pt&dt=t&q=...` via `java.net.http.HttpClient` — a API pública não-oficial do Google Translate, não a API paga do Google Cloud.
- Mascara tags ASS (`{...}` → `[T0]`) e quebras de linha (`\N` → `[B]`) antes de enviar, restaura na resposta — mesmo princípio do `MascaradorTags` da tradução principal.
- Só vão ao Google as entradas que o mesmo `ClassificadorEntradaCacheService` marca como falha. Os termos protegidos da lore do próprio cache são mascarados antes pelo `ProtetorTermosLoreService` e restaurados na volta; se a restauração não fecha, a entrada continua pendente.
- A resposta do Google passa pela mesma conferência da tradução gravada no cache. Reprovada (inglês sobrando, por exemplo), a fala fica como estava e pendente, com o motivo na tela; na auditoria, `NAO_CORRIGIDA` com `RESPOSTA_REPROVADA`. A conferência não vê nome próprio traduzido: confira os nomes nas falas corrigidas.
- Pausa de 400ms entre chamadas (rate-limit informal da API pública).
- Para corrigir direto no `.ass` entregue, a tela é a [3.1 Revisão de Legendas](etapa-3.1-revisao-legendas.md).

---

## Fluxo 3 — Revisão do cache via LLM (`raspagemRevisao`)

`POST /api/revisar-cache` → `RevisaoCacheController` → `RevisarCacheUseCase`. Revisa concordância, gênero e resíduos em traduções **válidas** já gravadas no cache, usando a lore da proveniência de cada arquivo; entradas vazias ou inválidas ficam para a tradução ou para o Google. Antes de começar, confere se o LLM local está carregado. A proposta do modelo é conferida com o inglês ao lado: a que perde a pergunta não entra, e "Não recebi nenhum relatório" não é recusada quando é o que a personagem diz. Resposta ausente, alucinada ou que não reduz o problema é descartada, e toda alteração tem backup, escrita atômica e auditoria.

---

## Reforço de terminologia (ensaio / aplicar)

`ReforcarTerminologiaCacheUseCase` aplica a terminologia da lore às traduções **já gravadas** no cache, sem retraduzir.

- `POST /api/reforcar-terminologia-ensaio` percorre o cache e conta o que mudaria, por termo, **sem gravar nada**.
- `POST /api/reforcar-terminologia-aplicar` grava, com backup e escrita atômica. Na tela, o botão **Aplicar** só destrava depois de um ensaio no mesmo alvo que a tela **viu terminar** — trocar a pasta ou a obra trava de novo, e ensaio sem fim confirmado não destrava. No servidor, a rota responde `409` enquanto `correcao-cache.reforco-terminologia-aplicar-habilitado` estiver `false` (o padrão), sem ler nem escrever nada.

---

## Falas que você revisou

Desde 16/12/2026, a limpeza, o Google, a revisão gramatical e o reforço deixam como está a fala que uma pessoa revisou no cache, como a [2.1](etapa-2.1-traducao-llm.md#falas-que-você-revisou-no-cache) já fazia. Vale para as três formas de reconhecer a revisão: o texto que você mudou no arquivo, a marca `REVISAO_HUMANA` e a `REVISAO_INFERIDA`. A fala revisada não é apagada, não vai ao Google nem ao modelo e não muda de terminologia.

Quando a tela estranha uma dessas falas, ela avisa e segue:

```text
[REVISADA] ep05.cache.json, evento 12: você revisou esta fala, e ela ficou como está. Para conferir: Tradução igual ao original, sem termo da lore que a justifique. Tradução: "Ah, Take.". Original: "Ah, Take.".
Falas revisadas por você e mantidas como estão: 1. Para o programa refazer uma delas, apague a tradução dela no cache.
```

- A fala mantida não conta como problema, correção nem pendência. No relatório ela tem linha própria, e na auditoria (`cache/auditoria/correcao_cache.jsonl`) entra como `MANTIDA_REVISAO`. O ensaio do reforço mostra o aviso, mas não escreve na auditoria.
- A fala revisada em que a tela não vê problema não aparece.
- Apagar a tradução (`"traduzido" : ""`) devolve a fala ao programa, mesmo com a marca. O texto que ele puser leva a assinatura dele, e a marca sai.
- Cache antigo, sem assinatura e sem marca, continua como antes: a tela não tem como saber que a fala foi revisada e pode trocá-la. A versão anterior fica no backup e na auditoria. Para marcar de uma vez as revisões antigas, há [uma ferramenta](ref-solucao-problemas.md#marcar-de-uma-vez-as-revisões-antigas-do-cache).

As colunas `humanas_antes` e `humanas_depois` de `backups/traducao-cache/MANIFESTO.tsv` mostram se uma gravação tirou revisões.

## Cache que não abre

Nos quatro fluxos acima, um `.cache.json` que não pode ser entendido conta como falha **daquele arquivo**: a tela mostra `[CACHE ILEGÍVEL]` com a linha, a coluna e o motivo, o arquivo não é alterado e os outros seguem. A partir de 15/12/2026 isso inclui o arquivo com texto depois do fim do documento (uma chave fechada cedo demais) ou com campo repetido: antes ele era aceito pela metade e a correção regravava só o pedaço lido. Campo que esta versão não conhece continua aceito aqui, porque a correção regrava o arquivo inteiro e o preserva. O significado de cada motivo está na [2.1 Tradução Local](etapa-2.1-traducao-llm.md#quando-o-console-mostra-cache-ilegível).

## Cache que mudou durante a correção

Entre abrir um `.cache.json` e gravá-lo, estas telas podem levar minutos (o Google e o modelo respondem fala a fala). A partir de 15/12/2026, se o arquivo mudar nesse intervalo, porque alguém o corrigiu no editor ou porque outra execução gravou nele, a correção **não grava por cima**: conta como falha **daquele arquivo**, com `[CACHE EM CONFLITO]`, e os outros seguem. O cache fica com a versão de quem mexeu, e o resultado desta correção fica ao lado, em `<arquivo>.cache.json.conflito_<instante UTC>.json`.

1. Se foi você que mexeu, salve e feche o editor.
2. Rode a correção de novo: ela parte do cache de agora, com a sua alteração.
3. Não ponha o arquivo de conflito no lugar do cache: isso apaga o que mudou nele.

Na revisão gramatical, a tela mostra cada proposta como `[PROPOSTA ACEITA n/m]` enquanto o modelo trabalha; o cache só é gravado no fim do arquivo. Por isso a fala só conta como corrigida (no resumo, no relatório e na auditoria) depois da gravação, e a limpeza faz o mesmo com as entradas invalidadas. Se a gravação falhar, por conflito ou outro motivo, o arquivo conta como falha e nenhuma fala dele conta como corrigida.

Se o cache foi apagado ou movido, ele não é recriado: devolva-o ao lugar e rode de novo. Os detalhes estão na [2.1 Tradução Local](etapa-2.1-traducao-llm.md#quando-o-console-mostra-cache-em-conflito).

---

## Fluxos de arquivo — mudaram de lugar (e por quê)

Esta página já descreveu também dois fluxos que atuam **direto no arquivo `.ass` entregue**. Eles
cresceram, ganharam tela própria numerada no menu e **página própria** — manter a descrição aqui
criaria duas fontes de verdade sobre o mesmo assunto, que é o que a invariante de fonte única
proíbe.

| era aqui | mora agora em | atua sobre |
|---|---|---|
| revisão de concordância PT-BR via LLM, no `.ass` | **[3.1 Revisão de Legendas](etapa-3.1-revisao-legendas.md)** | os `.ass` PT-BR entregues, com o inglês de referência |
| concordância de gênero determinística | **[3.3 Revisão de Concordância](etapa-3.3-revisao-concordancia.md)** | só o `.ass` PT-BR, sem inglês, sem cache e sem LLM |

A diferença que decide qual usar:

```mermaid
graph LR
    Q{"o que você tem<br/>em mãos?"}
    Q -->|"o CACHE do projeto"| C["2.3 — esta página<br/>corrigir-cache · corrigir-scraping · revisar-cache"]
    Q -->|"o .ass entregue<br/>E o inglês"| A["3.1 Revisão de Legendas"]
    Q -->|"só o .ass em português"| B["3.3 Revisão de Concordância"]
    Q -->|"o .ass e a lore da obra"| D["3.2 Revisão de Lore"]

    classDef cache fill:#78350f,stroke:#FBBF24,color:#F9FAFB
    classDef ass fill:#1e3a5f,stroke:#3B82F6,color:#F9FAFB
    classDef det fill:#14532d,stroke:#4ADE80,color:#F9FAFB
    classDef lore fill:#4c1d95,stroke:#C4B5FD,color:#F9FAFB
    classDef neutro fill:#1e293b,stroke:#6B7280,color:#F9FAFB
    class C cache
    class A ass
    class B det
    class D lore
    class Q neutro
```

> **Regra prática:** o cache alimenta as próximas traduções; o `.ass` é a entrega. Corrigir o cache
> não conserta a legenda que já saiu, e corrigir a legenda não impede o erro de voltar na próxima
> tradução. Por isso os dois lados existem.

---

## Endpoints REST desta tela

| Endpoint | Payload | Canal SSE |
|----------|---------|-----------|
| `GET /api/corrigir-cache/pendentes` | `?entrada=&contextoId=` — a lista das falas sem tradução; só lê | nenhum |
| `POST /api/corrigir-cache/pendentes` | `{entrada?, cache, versao, falas}` — guarda as falas de um episódio | `correcao` |
| `POST /api/traduzir/publicar-do-cache` | `{entrada?, cache}` — gera a legenda final de um episódio | `correcao` |
| `POST /api/corrigir-cache` | `{entrada?, contextoId?}` (padrão: pasta `cache`) | `correcao` |
| `POST /api/corrigir-scraping` | `{entrada?, contextoId?}` | `correcao` |
| `POST /api/revisar-cache` | `{entrada?, contextoId?}` | `correcao` |
| `POST /api/reforcar-terminologia-ensaio` | `{entrada?, contextoId?}` | `correcao` |
| `POST /api/reforcar-terminologia-aplicar` | `{entrada?, contextoId?}` — `409` com a escrita desligada | `correcao` |

Em todas, `entrada` vazia usa a pasta `cache`, e `contextoId` desconhecido responde `400`.

Os endpoints que atuam no `.ass` (`/api/revisar-legendas`, `/api/revisar-legendas-concordancia`,
`/api/revisar-concordancia`) estão documentados nas páginas 3.1 e 3.3.

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← 2.2 Tradução sem Lore](etapa-2.2-traducao-sem-lore.md) | [3.1 Revisão de Legendas →](etapa-3.1-revisao-legendas.md) |

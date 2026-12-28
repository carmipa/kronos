# 🌐 Módulo: Tradução Local (LLM)

[← Ler Legenda em Imagem](etapa-1.5-legendas-em-imagem.md) | [Tradução sem Lore →](etapa-2.2-traducao-sem-lore.md)

---

## Para que serve

O núcleo do pipeline: traduz cada fala de uma legenda `.ass`/`.ssa`/`.srt` do inglês para PT-BR usando um **LLM rodando 100% localmente** via [LM Studio](https://lmstudio.ai/), com **cache persistente** (evita retraduzir falas já processadas) e **contexto/lore por anime** (nomes próprios, gênero de personagens, terminologia).

![Painel de Tradução Local](../src/main/resources/static/img/screenshots/traducao-local.webp)

---

## Pacote e classes principais

| Classe | Papel |
|--------|-------|
| `ProcessarArquivoUseCase` (fatia `traducao`, `application`) | Orquestra um arquivo: guarda obra×contexto, lê a legenda, consulta o cache, manda as pendências ao `TradutorLotesService`, aplica as pós-transformações e o portão, publica (mescla de três vias) e grava o cache |
| `GuardaContextoObraTraducao` (`traducao/application`) | Portão de entrada: bloqueia o arquivo cuja pasta é reconhecida como de **outra** obra (ou de várias) — antes de ler a legenda, chamar o LLM ou gravar qualquer coisa |
| `ResolvedorCacheTraducao` (`traducao/application`) | Endereço do cache do episódio e carimbo de proveniência, a partir do contexto congelado do job |
| `RegistrosDaPublicacao` (peer **`cachetraducao`**) | Acha o registro da publicação que gerou a legenda da pasta, [mesmo quando ela veio de outra](#a-legenda-veio-de-outra-publicação) |
| `ConferenciaDoCacheDaObra` (`traducao/application`) | Antes do primeiro arquivo do lote, avisa que o cache destas legendas está em outra pasta, porque [a pasta da obra mudou de nome](#a-pasta-da-obra-mudou-de-nome) |
| `AvaliadorTraducaoCache` (`traducao/application`) | Decide se uma entrada de cache pode ser reaproveitada (ou reparada sem chamar o modelo) e se o resultado final é tradução válida |
| `TradutorLotesService` (`traducao/application`) | Mascara as tags, monta os lotes (inclusive o agrupamento de frase partida) e restaura as tags na resposta |
| `ProcessarEpisodioUseCase` (`traducao/application`) | Envia os lotes ao LLM, com novas tentativas em temperatura maior e segunda opinião opcional, e registra a causa de cada fala em que desiste |
| `LlmClientAdapter` (`traducao/infrastructure/adapters`) | Implementa `LlmPort` (peer **`llm`**) — cliente HTTP OpenAI-compatible para o LM Studio; é o **ponto de composição** do peer `llm` |
| `CacheTraducaoService` / `EntradaCache` / `ProvenienciaCache` (peer **`cachetraducao`**) | **Dono único** do cache: persiste o par original↔traduzido por arquivo e carimba a **proveniência** (ver abaixo) |
| `GerenciadorContexto` / `ProvedorContexto` / `CatalogoLoreSqlite` (peer **`lore`**) | Lore por anime: um arquivo `src/main/resources/lore/obras/<id>.sql` por obra, lido pelo `CatalogoLoreSqlite` — ver [Contextos & Lore](modulo-contextos-lore.md) |
| `LeitorLegendaAss` / `EscritorLegendaAss` / `LeitorLegendaSrt` / `EscritorLegendaSrt` (peer **`legenda`**) | Parser/escritor da legenda — preserva timestamps e formatação **byte a byte**, só troca o texto |
| `MascaradorTags` / `ValidadorTraducaoService` / `DetectorTraducaoIdenticaService` / `CorretorHomografoComOriginal` / `EnforcadorTermosLore` (peer **`qualidadeTraducao`**) | Máscara de tags ASS; detecção de resíduo, alucinação, **recusa ou meta-resposta do modelo** e tradução idêntica ao original (falha silenciosa); correção de homógrafo (`e`/`é`, `esta`/`está`) com prova do original; reforço da terminologia da lore |
| `FronteiraTermoAss`, `dicionarioOrtografia.CorretorOrtograficoLegenda` (`core.texto`) | Fronteira de termo dentro de legenda ASS (respeita a quebra `\N`) e correção de acento pelo dicionário do sistema |

> As classes de cache, legenda, lore, qualidade e LLM vivem em **fatias peer próprias** (`cachetraducao`, `legenda`, `lore`, `qualidadeTraducao`, `llm`), importadas pela Tradução Local por uma fronteira **congelada por ArchUnit** — ver [Arquitetura](arquitetura.md#fatias-verticais-peers-e-fronteiras-congeladas-archunit).

---

## Por que o parser de `.ass` nunca interpreta timestamps

Uma decisão de design deliberada: `LeitorLegendaAss` separa cada linha `Dialogue:`/`Comment:` em **`prefixo`** (tudo até o penúltimo campo do `Format:` — inclui `Start`, `End`, `Style`, posicionamento) e **`texto`** (só o último campo, que vai para tradução). O parser **nunca decompõe `H:MM:SS.cc`** — o prefixo é tratado como string opaca e devolvido bit a bit idêntico na escrita. Isso garante que **a tradução nunca pode introduzir dessincronização de tempo** — se uma legenda sai dessincronizada depois de traduzida, a causa está em outro lugar (ex.: legenda de origem que já veio de um release diferente do vídeo — ver [Solução de Problemas](ref-solucao-problemas.md)).

---

## Fluxo de execução (cache-aware)

```mermaid
sequenceDiagram
    actor Op as Operador
    participant API as TraducaoController
    participant UC as ProcessarArquivoUseCase
    participant Guarda as GuardaContextoObraTraducao
    participant Leitor as LeitorLegendaAss
    participant Cache as CacheTraducaoService
    participant Aval as AvaliadorTraducaoCache
    participant Lotes as TradutorLotesService
    participant LLM as LlmClientAdapter
    participant Escritor as EscritorLegendaAss

    Op->>API: POST /api/traduzir {entrada, contextoId}
    API->>UC: processar(arquivo, contexto congelado do job)
    UC->>Guarda: verificar(arquivo, contexto)
    Guarda-->>UC: obra divergente ou ambígua → [BLOQUEADO], nada lido nem gravado
    UC->>Leitor: ler(arquivo)
    Leitor-->>UC: lista de EventoLegenda (prefixo + texto, timestamps intactos)
    UC->>Cache: carregar(arquivo.cache.json, proveniência)
    Cache-->>UC: traduções do programa + falas revisadas por uma pessoa
    UC->>UC: fala revisada fica como está, sem conferência, modelo, lore nem corretores ([ CACHE ])
    UC->>Aval: cada entrada de fala presente no arquivo — reaproveita, repara ou volta ao modelo (a não reaproveitada como está sai numa linha [ CACHE ])
    UC->>UC: fala que é inteira um termo do glossário ("No." → "Não.") resolve sem o modelo ([ GLOSSARIO ])
    UC->>Lotes: traduzirPendentes(falas sem tradução aproveitável)
    Lotes->>Lotes: mascara tags — {\pos(...)} → [[TAG0]] — e monta os lotes
    Lotes->>LLM: traduzir(lote, prompt da lore congelada)
    LLM-->>Lotes: texto traduzido (ainda mascarado)
    Lotes-->>UC: traduções com as tags restauradas
    UC->>UC: pós-transformações (terminologia, aspas, acentos, dicionário, homógrafo, cartão de data, glossário)
    UC->>UC: portão pós-transformação — reprovou, volta à versão aprovada ([ DESFEITA ])
    UC->>UC: fala do cache que as pós-transformações mudaram — sai numa linha [ CACHE ]
    UC->>Cache: salva o cache do arquivo (uma vez, no fim — ou no parcial, se parar) ANTES de publicar
    UC->>Escritor: publica com mescla de três vias contra cache/obra/.publicado/<pasta de saída>/
    Escritor-->>UC: arquivo_PT-BR.ass
    UC-->>API: resultado do arquivo (SSE canal "traducao")
```

---

## Cache de tradução

- **Formato:** JSON, objeto `{"proveniencia": ProvenienciaCache, "entradas": [EntradaCache(indice, estilo, original, traduzido, idiomaOriginal, idiomaTraduzido, origem, impressao), ...]}` (`CacheDocumento`). Os dois últimos campos são opcionais e dizem quem escreveu a tradução: `origem` marca a [fala que você revisou](#falas-que-você-revisou-no-cache), e `impressao` é a assinatura que o programa põe no texto que ele mesmo gravou. Uma versão anterior a 16/12/2026 não conhece esses campos e não abre o arquivo que os tem. O formato antigo — a lista de entradas solta, sem proveniência — ainda é lido e passa a ser gravado no formato novo.
- **Localização:** `cache/<pasta da obra>/<nomeLegenda>.cache.json` — a pasta da obra é a **avó** do arquivo (`<Obra>/legendas_extraidas_ass/ep.ass` → `cache/<Obra>/ep.cache.json`). Consequência medida em 25/09/2026: duas pastas com o mesmo nome de obra e o mesmo nome de arquivo **compartilham o cache** — uma cópia de teste precisa de nome de obra próprio para não ler nem gravar o cache real. E a obra que troca de nome deixa o cache para trás: a tela [avisa](#a-pasta-da-obra-mudou-de-nome). Exceção: a [Tradução sem Lore (2.2)](etapa-2.2-traducao-sem-lore.md) grava em `cache/<obra>/sem_lore/`, que a 2.1 nunca lê.
- **Gravação:** o cache é gravado **uma vez por arquivo**, no fim — e também quando a execução para no meio, com o que já foi traduzido —, não a cada fala. Desde 28/10/2026 ele é gravado **antes** da publicação da legenda: uma falha ao publicar (disco cheio, arquivo travado pelo player) não joga fora o trabalho do modelo, e a reexecução publica a partir do cache sem retraduzir.
- **Parada no meio (15/12/2026):** a gravação de uma execução que parou (Sair, ou queda do LM Studio) só troca o valor de uma entrada quando há tradução nova e aceita para ela. Sem isso, a entrada que já estava no cache fica como estava: a que o portão recusou e ainda não voltou do modelo, a que voltou reprovada, a que só o modelo de recuperação traduziu e a que estava vazia, esperando tradução. Na próxima execução a recusada é recusada de novo, pelo mesmo motivo, e volta ao modelo. Antes ela sumia do arquivo, e quem parava a tradução para corrigi-la não a encontrava mais. Fala repetida que está com valores diferentes no cache (corrigida à mão só numa das vezes, por exemplo) fica com o de cada evento. O arquivo também fica com a **data de modificação que tinha**: a [Revisão de Legendas (3.1)](etapa-3.1-revisao-legendas.md) leva o cache para a legenda quando ele é o mais novo dos dois, e parar uma tradução não muda o que ela faria com as entradas que já estavam no cache. Se essa data não puder ser mantida, o cache não é trocado: vale o mesmo aviso e a mesma cópia ao lado de uma gravação que falhou, descritos abaixo. A execução completa, a retradução concluída e o episódio sem cache anterior continuam gravando com a data de agora. Na retradução liberada e na troca de lore ou de modelo que param no meio, as entradas antigas não voltam, menos as [que você revisou](#falas-que-você-revisou-no-cache), e a data também se mantém. A cópia de todas está em `backups/traducao-cache/`, e a linha `[ CACHE ] <arquivo>: a execução parou antes de refazer tudo. <n> entrada(s) da versão anterior do cache ainda não têm tradução nova e estão agora só nesta cópia: <caminho>` diz quantas faltam e qual é a cópia.
- **Entrada que sai do cache (16/12/2026):** o cache guarda as falas que a legenda de agora tem para traduzir. A entrada com tradução que deixa de ter fala — a legenda foi refeita, o texto da fonte mudou, o estilo passou a ser ignorado, ou o arquivo é outro com o mesmo nome — sai na gravação, no fim ou na parada, e a linha `[ CACHE ] <arquivo>: <n> entrada(s) do cache saíram na gravação, porque a fala não está mais na legenda, mudou de texto ou deixou de ser traduzida. Elas continuam nesta cópia: <caminho>` diz quantas foram e onde estão. Um número grande é sinal de arquivo errado. A fala que só mudou de número não conta, nem a entrada que já estava vazia. Se a gravação falhar, nada saiu e não há aviso. Não é aviso do episódio: não muda o resultado dele.
- **Cópia antes de cada gravação (14/12/2026):** toda gravação que **muda** o conteúdo de um `.cache.json` primeiro copia a versão que estava no disco para `backups/traducao-cache/<pasta da obra>/<arquivo>.versoes/<instante UTC>_antes-de-<operação>.bak`. Depois troca o arquivo inteiro com um movimento atômico do sistema de arquivos e relê o que ficou gravado. Gravação com o mesmo conteúdo não grava nem copia: reexecutar uma obra sem mudança não mexe na data do cache. Cada gravação, inclusive a que falha, ganha uma linha em `backups/traducao-cache/MANIFESTO.tsv` (instante UTC, operação, resultado, caminhos e SHA-256 do backup, de antes e de depois). Se o manifesto estiver travado por outro programa (uma planilha com ele aberto, por exemplo), a linha vai para `MANIFESTO.pendente.tsv` e entra no manifesto, na ordem, na próxima gravação; para ler o manifesto numa planilha, abra uma cópia. O `LEIA-ME.txt` da mesma pasta explica como escolher uma versão (pelo instante UTC e pela operação, confirmada pelo SHA-256) e restaurá-la à mão. As colunas `humanas_antes` e `humanas_depois` contam as falas revisadas por uma pessoa em cada versão: se o número cai, a versão de antes ainda as tem. `+?` depois do número avisa que há também falas sem registro de quem as escreveu. Se a gravação falhar (disco cheio, arquivo preso por outro programa), o cache ativo não é trocado, a mensagem e o manifesto dizem o que a releitura encontrou no disco e o conteúdo novo é guardado ao lado dele, em `<arquivo>.cache.json.nao-gravado_<instante UTC>.json`. Antes de o modelo traduzir um episódio cujo cache já existe, a pasta `backups/traducao-cache` é conferida: se ela não aceitar arquivos, o episódio para na hora, dizendo a pasta e o motivo, em vez de falhar no fim depois de todo o trabalho. Isso vale para a Tradução Local, o karaokê e a cópia antes de uma retradução. Nas telas de correção do cache, a fotografia da sessão em `backups/correcao-cache/<operação>_<hora local>/` continua sendo a cópia, com a mesma conferência e a mesma linha no manifesto.
- **Cache que existe e não abre: o episódio para (15/12/2026):** um `.cache.json` com vírgula sobrando, cortado no meio, com texto depois do fim, com um campo que esta versão não conhece ou gravado num formato mais novo não é mais tratado como "não existe". O episódio para **antes** de usar o modelo, o arquivo fica no lugar, byte a byte, e os outros episódios da pasta seguem. Antes ele era renomeado para `.corrompido_<data>` e o episódio inteiro era retraduzido sem aviso, sem as revisões feitas à mão. O que fazer está na seção [Quando o console mostra `[CACHE ILEGÍVEL]`](#quando-o-console-mostra-cache-ilegível). Desde 16/12/2026 isso vale também para a retradução liberada: ela mantém as falas que você revisou, e sem abrir o arquivo não dá para saber quais são. Para refazer tudo mesmo assim, tire o arquivo da pasta do cache.
- **Cache que mudou durante a tradução: ninguém grava por cima (15/12/2026):** um episódio leva dezenas de minutos, e é nesse intervalo que alguém corrige uma fala no `.cache.json` ou abre o mesmo episódio noutra janela. Na hora de gravar, o KRONOS compara o arquivo com os bytes que leu no começo. Se mudou, surgiu ou foi apagado nesse meio tempo, o arquivo **não é trocado**: fica a versão de quem mexeu, o que a execução ia gravar vai para `<arquivo>.cache.json.conflito_<instante UTC>.json`, ao lado, e o episódio falha com `[CACHE EM CONFLITO]`, sem gravar a legenda. Os outros episódios seguem. Antes a correção ia para um `.bak` e sumia do cache e da legenda sem aviso. Vale também para a retradução liberada e para a parada no meio (que continua sendo uma parada, e diz que o progresso não foi para o cache). Só a data do arquivo diferente não conta, e gravar duas vezes na mesma execução também não. O aviso confere o cache que está no disco naquele momento e diz se basta rodar de novo. O que fazer está na seção [Quando o console mostra `[CACHE EM CONFLITO]`](#quando-o-console-mostra-cache-em-conflito).
- **Glossário de fala completa:** fala que é inteira um termo do glossário (`No.`, `Roger.`) recebe a tradução sabida sem ir ao modelo (`[ GLOSSARIO ]`, 28/10/2026). Antes ela ia, o modelo era recusado nas três temperaturas e a fala saía em inglês — 49 das 165 falas com esse defeito no acervo de 28/10/2026. A fala que você revisou no cache vence o glossário.
- **Chave de lookup:** o **texto original**, não o índice. A frase que aparece várias vezes vai uma vez só ao modelo, e a resposta vale em todas (cada evento mantém seu próprio timestamp, então isso nunca afeta sincronismo). Há duas exceções, em que a tradução vale só no evento dela: a fala que você revisou e, desde 16/12/2026, a [fala repetida que tem traduções diferentes no cache](#a-mesma-fala-com-traduções-diferentes).
- **Editável manualmente:** o operador pode abrir o `.cache.json` e corrigir uma tradução na mão. O KRONOS reconhece a correção e a publica como você a escreveu: veja [Falas que você revisou no cache](#falas-que-você-revisou-no-cache). A exceção é a entrada antiga, sem assinatura do programa, que precisa da marca. Sem a marca, na próxima execução a correção dela só é reaproveitada se passar no `AvaliadorTraducaoCache` (a mesma régua aplicada à saída do LLM); se não passar, é reparada sem chamar o modelo quando o defeito tem conserto conhecido, ou volta ao modelo. Nos dois casos o console registra a recusa numa linha `[ CACHE ]` (formato abaixo).
- **Entradas de falha:** fala que termina pendente é salva com `traduzido` **vazio** (a legenda publica o original). Na execução seguinte ela volta ao LLM. Apagar você mesmo o texto de `traduzido` tem o mesmo efeito, com ou sem marca de revisão. Caches antigos podem ainda ter `original == traduzido`, que é o "fallback de falha" que os fluxos de [Correção & Revisão](etapa-2.3-correcao-revisao.md) tratam.
- **Segunda opinião não entra no cache:** fala traduzida pelo `modelo-recuperacao` é publicada, mas não gravada — o carimbo de proveniência declara um modelo só. O que o cache já tinha para ela continua lá (16/12/2026); antes a entrada sumia. Quando esse valor antigo é diferente do que foi para a legenda, o cache fica com a data que tinha, para a [Revisão de Legendas (3.1)](etapa-3.1-revisao-legendas.md) não o tomar por mais novo.
- **Entrada com defeito de par consertável é consertada, não retraduzida (09/10/2026):** nome trocado ("Desista, Chuck." para "Give it up, Keith.") ou "Sim..." no lugar de "No..." é desfeito na própria entrada, que passa de novo pelo portão de reaproveitamento antes de ser usada (registro `[ CACHE ] … entrada do cache recusada pelo portão de reaproveitamento (motivo …); etapa que decidiu o destino: reparo do cache; ação: reparada sem chamar o modelo; … Valor reparado: "…"`). Mandar a fala inteira ao modelo trazia o mesmo nome errado e piorava o resto ("Core Fighter" virou "Lutador Central"). Medido no 0083: 64 das 70 entradas recusadas se consertaram assim, e as trocas de nome publicadas caíram de 65 para 0. A linha `[REPARADA]` que continua existindo é de outra etapa: a troca de entidade desfeita na **saída do modelo** ("Troca de entidade DESFEITA").
- **Registro da entrada recusada (14/12/2026):** toda entrada do cache **de uma fala traduzível presente no arquivo** que a 2.1 deixa de reaproveitar como está (recusada, consertada ou descartada porque a fonte já está no idioma-alvo) sai **antes** da ação numa linha `[ CACHE ] <arquivo>, evento <índice> (<início>,<fim>; <n> ocorrência(s)): entrada do cache recusada pelo portão de reaproveitamento (motivo <MOTIVO>); etapa que decidiu o destino: <etapa>; ação: <destino>; detalhe: <detalhe>. Valor do cache: "<valor>". Original: "<original>"`; no conserto, `Valor reparado: "<conserto>"` vem antes do original. Motivo, etapa e ação vêm antes de todo texto citado da legenda: se o texto citado trouxer essas mesmas palavras, vale a primeira ocorrência. A entrada cujo original não é mais fala do arquivo (a legenda foi refeita, o texto da fonte mudou) não é avaliada nem registrada: ela sai do cache na próxima gravação e fica só na cópia em `backups/traducao-cache/`, com aviso e o caminho da cópia. Se ela era uma fala revisada por você, o aviso é outro, no começo da execução. A fala revisada que continua na legenda não passa por essa conferência e não entra nessas contas. Nada disso vira aviso nem pendência do episódio. Caractere de controle ou invisível dentro do texto citado (quebra de linha, tabulação, separador de linha, espaço de largura zero, marca de direção) sai escrito como `\u000A`, `\u0009` etc.; a quebra da legenda (`\N`, `\n`) aparece como está, e a linha nunca se parte. O console a pinta sempre com a mesma cor e o painel não abre alerta por palavra que ela cite. Depois de avaliadas todas as entradas do arquivo e antes de chamar o modelo, sempre que houve entrada avaliada, inclusive com zero recusas, sai o resumo `[ CACHE ] <arquivo>: <n> entrada(s) do cache recusada(s), de <m> avaliada(s) — <MOTIVO>=<n>, …. Destino: <a> reparada(s), <b> descartada(s) porque a fonte já está no idioma-alvo, <c> ao modelo ou ao glossário.` Quando a recusada é só uma das traduções de uma [fala repetida](#a-mesma-fala-com-traduções-diferentes), ela recebe a tradução que o programa usa para o mesmo inglês, e o destino ganha mais uma parcela: `, <d> com a tradução que o programa usa para o mesmo inglês.` "Destino" é a decisão tomada para cada entrada, não o desfecho: a fala que vai ao modelo ainda pode terminar pendente. O painel mostra até 20 registros por arquivo, com cada texto citado cortado em 300 caracteres (o corte diz quantos ficaram de fora); passados os 20, a linha `[ CACHE ] <arquivo>: mais <n> entrada(s) recusada(s) fora do painel, enviada(s) ao log desta execução, em logs/execucoes/ (apagado no boot depois de kronos.log.retencao-dias).` diz quantos não aparecem ali. O log da execução recebe todos os registros, com o texto inteiro, mais o excedente e o resumo, todos com a marca `[ CACHE ]`; ele é apagado depois da retenção (7 dias por padrão), então quem precisar do registro por mais tempo guarda uma cópia. A fonte já em português gravada no cache como ela mesma (só espaços diferem) não gera registro nem conta: descartá-la não muda o texto publicado; se o valor do cache difere da fonte, nem que por aspas, pontuação final ou tag, o registro sai.
- **Fala do cache mudada pelos corretores (16/12/2026):** depois de reaproveitada, a fala do cache ainda passa pela terminologia da lore, pelos acentos, pelo dicionário, pelo homógrafo e pelo glossário, e o resultado é gravado na legenda **e no próprio cache**. Cada fala mudada sai numa linha azul, `[ CACHE ] ajuste automático em <arquivo>, evento <índice> (<início>,<fim>; <n> ocorrência(s)): os corretores mudaram a fala que veio do cache. Antes: "<cache>". Depois: "<publicada>". Original: "<original>"`. Não é recusa nem erro: a fala foi aproveitada, e o episódio termina como terminaria. Serve para quem corrigiu à mão uma entrada antiga, sem marcar a fala, notar quando um corretor mexeu na correção; para desfazer, a versão anterior está em `backups/traducao-cache/`. A fala reconhecida como revisada não passa pelos corretores e nunca aparece aqui. A fala repetida que tem uma tradução para cada vez tem uma linha para cada uma que mudou. Valem as mesmas regras do registro de recusa: até 20 linhas por arquivo no painel, com os textos cortados em 300 caracteres, e todas no log, com o texto inteiro. O resumo `[ CACHE ] ajuste automático em <arquivo>: <n> fala(s) do cache mudada(s) pelos corretores, de <m> conferida(s).` sai também com zero, sempre que o arquivo aproveitou alguma fala do cache. A correção que o portão desfez não aparece aqui, porque a fala publicada continua sendo a do cache.
- **Texto citado nas outras linhas (15/12/2026):** as linhas da tradução que citam a fala, o valor do cache ou a causa devolvida pelo servidor (`[REPARADA]`, `[RESTAURADA]`, `[RECUO]`, `[ WARN ] Fala pendente`, `[ JUNTADA ]`, `[ ALTERNATIVA ]`, `[ DESFEITA ]`, `[ MESCLA ]`, `[ ATENÇÃO ]`, `[CACHE] ATENÇÃO`, entre outras) seguem a mesma regra: a quebra de linha real e os outros caracteres de controle dentro da citação saem como `\u000A`, `\u0009` etc., no painel e no log. O escape é só da exibição: cache, legenda e telemetria recebem o texto como ele é. A cor vem da marca no começo da linha, não das palavras citadas: `[ FAIL ]` vermelho, `[ OK ]` verde, `[ WARN ]` amarelo (e só ele conta no total de avisos), `[ CACHE ]` azul; as demais marcas saem sem cor, menos `[ CONFERENCIA ] NAO VERIFICADO` e `[ MESCLA ] registro da publicação NÃO gravado`, vermelhas. O painel só abre alerta quando `[ERRO]`, `[FAIL]` ou `[SUCESSO]` está no começo da linha.
- **A recusa diz qual é a palavra (16/12/2026):** a fala recusada porque sobrou inglês, ou palavra de outro idioma, cita a palavra: `Resíduo em inglês ("the"): Ele viu the gato.` e `Palavra de outro idioma ("Juste"): Juste um pouco.` E a fala que ficou no original porque o modelo perdeu a formatação diz isso: `[ WARN ] Fala pendente após tentativas do LLM: o modelo perdeu os marcadores de formatação e o sistema manteve o original. Original: …`. Antes ela saía como "modelo devolveu o texto original sem tradução", que não era o caso.
- **Nome que parece inglês (16/12/2026):** "Ah, Take." era recusada como inglês que sobrou, e a fala ia para a tela em inglês. Agora o original decide: "Take", "Under", "Over" e "Down" passam quando estão no inglês com maiúscula no meio da frase, ou com 's, e o nome chega inteiro à tradução ("Under Resort"). "Take uma olhada nisso!", de "Take a look at this!", continua recusada. Também passam a gagueira ("Is-isso é meu.") e a palavra francesa que o próprio inglês usa ("déjà vu"). Para outro nome, a saída continua sendo a lista de termos da lore.
- **O português que o inglês pede (16/12/2026):** quatro formas certas eram recusadas e agora passam, sempre com a prova no inglês.
  - Fala citada: `I was like, "Well, duh."` vira `Eu pensei: "Óbvio, né?"` quando o inglês anuncia a fala antes das aspas, com a mesma pessoa. "Freya disse:" inventado continua recusado.
  - Pergunta que não pergunta: "Like we have time for that?" vira "Até parece que temos tempo!", e "..., so would you stop whining?!" vira "então pare de reclamar!".
  - Sigla: "2307 AD" vira "A.D. 2307", e "(NT-D)" pode vir entre parênteses se está no original e não se repete fora deles. Em letreiro todo em maiúsculas, só vale a sigla que é termo da obra.
  - "Tudo bem." para "No. It's all right.". Para "No. It's too late." continua recusada.
- **Fala que parece já estar em português (16/12/2026):** a 2.1 não manda ao modelo a fala da fonte que já está em português. "Nada. Couldn't really tell." e "Los músicos son mágicos." passavam por português e ficavam como vieram. Agora a contração inglesa, "¿", "¡" e as palavras que só existem em espanhol ou em italiano mandam a fala ao modelo. Nome estrangeiro em frase portuguesa ("até El Goléa", "o Che") não conta.
- **Proveniência (`ProvenienciaCache`):** cada arquivo de cache carrega um hash de proveniência (`contextoHash` = SHA-256 do prompt de sistema/lore, mais modelo e idiomas). Se a **lore ou o modelo mudam**, o cache anterior é **arquivado e não reusado** — a fala é retraduzida sob o contexto atual, em vez de servir uma tradução feita sob outra lore. Só as falas que você revisou continuam valendo. Desde 15/12/2026 essa cópia vai para a mesma pasta das outras, `backups/traducao-cache/<pasta da obra>/<arquivo>.versoes/<instante UTC>_antes-de-troca-de-proveniencia-<começo do hash>.bak`, com linha no manifesto, e se ela não puder ser feita o episódio para antes do modelo; os `.geracao_*.json` que já estão ao lado dos caches ficam onde estão. Exceção opcional: `tradutor.reuso-entre-modelos` (padrão `false`) permite reaproveitar o cache de **outro modelo** com a mesma lore; o cache passa a carimbar `modeloHerdado` para dizer de quem herdou. Lore diferente continua invalidando.

### A mesma fala com traduções diferentes

"You're mine!" pode ser "Você é meu!" numa cena e "Você é minha!" noutra. Desde 16/12/2026, quando o cache tem uma tradução para cada vez, a 2.1 publica cada uma na fala dela e guarda todas no cache. Antes ela escolhia uma e a punha em todas, e a correção feita numa cena sumia ou aparecia onde não devia.

A fala não precisa estar marcada como revisada. A que não está continua sendo do programa: a lore, os acentos, o dicionário e a conferência agem nela, em cada vez. Enquanto houver diferença, o console mostra uma linha azul por frase, que não conta como aviso:

```text
[ CACHE ] ep05.ass: o mesmo inglês tem traduções diferentes, e cada fala fica com a dela: "Você é meu!" no evento 41 (revisada por você); "Você é minha!" nos eventos 97 e 203. Para deixar todas iguais, corrija as outras no cache. Original: "You're mine!"
```

A fala marcada com `REVISAO_INFERIDA` aparece como `(revisão reconhecida pelo histórico do arquivo)`. Se a diferença é de propósito, não há nada a fazer. Se você corrigiu uma e esqueceu as outras, a linha diz em que eventos elas estão. O painel mostra até 20 por arquivo, e o log recebe todas.

| Situação | O que a 2.1 faz |
|---|---|
| A conferência recusa a tradução de uma das vezes | só ela muda: recebe a tradução que o programa usa para o mesmo inglês. Se a recusada é justamente essa, ela vai ao modelo, e as outras ficam como estão |
| A legenda foi refeita e os números dos eventos mudaram | a fala não revisada cujo número mudou recebe a tradução que o programa usa para o mesmo inglês, e as diferenças podem se perder. O programa não tem como saber qual era de qual cena, e não arrisca trocar uma pela outra. A revisada acompanha a fala |
| Você refez com "Liberar proteção", ou trocou a lore ou o modelo | a frase vai uma vez ao modelo, e a resposta vale em todas, menos nas revisadas |

Para que uma tradução resista também a esses dois últimos casos, marque a fala como revisada.

### Falas que você revisou no cache

Desde 16/12/2026 a fala que uma pessoa revisou no cache vence o modelo, a lore e os corretores. A 2.1 publica o texto como você o escreveu e só avisa quando estranha alguma coisa. Antes, uma correção que a conferência recusasse era refeita, e um corretor podia mudar a que passasse.

**Na maioria dos casos, basta corrigir o texto.** O programa assina cada tradução que grava, no campo `impressao`. Se você muda o texto de `traduzido`, a assinatura deixa de bater com ele, e a fala passa a valer como revisada. Não mexa no campo `impressao`.

**Quando marcar.** A entrada gravada antes de 16/12/2026 não tem `impressao`, e nela o programa não tem como saber quem escreveu o texto. Marque também a fala do programa que você conferiu e quer manter exatamente como está. Nos dois casos, acrescente a linha `origem` (repare na vírgula da linha de cima):

```json
{
  "indice" : 41,
  "estilo" : "Default",
  "original" : "Take this!",
  "traduzido" : "Toma essa!",
  "idiomaOriginal" : "en",
  "idiomaTraduzido" : "pt-br",
  "origem" : "REVISAO_HUMANA"
}
```

`REVISAO_INFERIDA` vale o mesmo. Ela marca a revisão antiga, reconhecida depois pela comparação com as cópias do arquivo; para pôr muitas de uma vez, há [uma ferramenta](ref-solucao-problemas.md#marcar-de-uma-vez-as-revisões-antigas-do-cache). A entrada antiga só ganha assinatura quando o programa grava nela um texto novo: o que ele encontrou sem assinatura continua sem.

| Situação | O que a 2.1 faz |
|---|---|
| Rodar de novo, refazer com "Liberar proteção", trocar a lore ou o modelo, parar no meio | a fala revisada continua como está, no cache e na legenda |
| A fala continua na legenda, noutra posição | a revisão acompanha a fala |
| A mesma fala aparece várias vezes e você revisou só uma | a revisão vale só naquela; as outras ficam com a tradução das entradas delas, e uma linha diz [quais são diferentes](#a-mesma-fala-com-traduções-diferentes). Só recebe a revisão a vez que ainda não tem tradução nenhuma no cache. Para mudar todas, corrija todas |
| A fala saiu da legenda, ou o texto em inglês mudou | a revisão não é publicada, porque era de outro texto. O texto novo vai ao modelo, e o aviso traz a revisão e o caminho da cópia do cache em que ela ficou |
| Você apagou o texto de `traduzido` | a fala volta ao modelo, com ou sem a marca |

**O que aparece no console**, antes de o modelo trabalhar:

```text
[ CACHE ] ep05.ass: 12 fala(s) revisada(s) por você mantida(s) como estão no cache, sem passar pelo modelo, pela lore nem pelos corretores; 1 com aviso.
[ CACHE ] ep05.ass, evento 41: a fala revisada por você foi mantida, mas confira: há chave { ou } sem par, e a fala pode sumir ou aparecer com o código na tela. Revisão: "{\i1Toma essa!". Original: "Take this!"
[ CACHE ] ep05.ass: 1 fala(s) revisada(s) por você não têm mais lugar nesta legenda: a fala saiu dela ou o texto original mudou. O que está na legenda agora vai ao modelo, e as revisões continuam nesta cópia do cache: D:/kronos/backups/traducao-cache/Obra/ep05.versoes/20261216T021500000Z_antes-de-revisao-sem-lugar.bak
```

O aviso não muda nada: se a fala está como você quer, deixe. Revisão sem lugar conta como aviso do episódio. O painel mostra até 20 linhas de cada tipo por arquivo, e o log da execução recebe todas.

**O que a revisão não faz:**

- O itálico continua saindo da legenda, como em toda fala da 2.1. No cache ele fica.
- Se a mesma linha foi corrigida direto no `.ass` publicado e também mudou no cache, vale a do arquivo, e a tela [mostra as duas](#o-resumo-da-publicação).
- A revisão vale na 2.1 e na [2.2](etapa-2.2-traducao-sem-lore.md), cada uma no seu cache. A [correção de cache (2.3)](etapa-2.3-correcao-revisao.md#falas-que-você-revisou), a [Revisão de Legendas (3.1)](etapa-3.1-revisao-legendas.md#falas-que-você-revisou) e a [Revisão de Lore (3.2)](etapa-3.2-revisao-lore.md#falas-que-você-revisou) também a respeitam, e o [karaokê (4.1)](etapa-4.1-traducao-karaoke.md#letras-que-você-revisou-no-cache) respeita a letra revisada, com regras próprias para as camadas da música. A [Revisão de Concordância (3.3)](etapa-3.3-revisao-concordancia.md) ainda trata a fala revisada como as outras.
- Todo KRONOS que abre esta pasta de cache precisa ser desta versão em diante. Um mais antigo não conhece os campos novos: conforme a versão, ele para naquele episódio ou põe o arquivo de lado e traduz tudo de novo.

### Quando o console mostra `[CACHE ILEGÍVEL]`

```text
[CACHE ILEGÍVEL] ep05.cache.json não pôde ser entendido, na linha 13, coluna 5: o texto saiu do formato JSON (vírgula, aspas, chave ou colchete faltando ou sobrando).
O episódio parou antes de usar o modelo e o arquivo ficou como estava, no mesmo lugar: D:/kronos/cache/Obra/ep05.cache.json
Para seguir, nesta ordem de preferência:
1) corrija o arquivo nesse ponto, ou logo antes dele, e rode de novo
2) devolva uma versão anterior que esteja boa (o LEIA-ME.txt da pasta de backups explica como). Elas estão em: D:/kronos/backups/traducao-cache/Obra/ep05.versoes
3) para traduzir este episódio do zero, mova o arquivo para fora da pasta do cache: as revisões feitas nele deixam de valer
```

A ordem das saídas é a do prejuízo: a primeira não perde nada, a segunda perde o que mudou depois da cópia e a terceira perde as revisões feitas à mão. **Não apague o arquivo**: nele estão as traduções e as revisões do episódio. A mesma parada se repete a cada execução até alguém escolher uma saída. Sem versão guardada, a saída 2 não aparece (ou aponta a pasta das telas de correção do cache). Quando você pediu para refazer a tradução, o aviso traz uma linha a mais: as falas que você revisou são mantidas, e sem abrir o cache não dá para saber quais são.

| O aviso diz | O que aconteceu | O que fazer |
|---|---|---|
| o texto saiu do formato JSON | faltou ou sobrou uma vírgula, aspa, chave ou colchete numa edição à mão | abrir o arquivo na linha e coluna indicadas e conferir ali e logo antes |
| há texto depois do fim do documento | uma chave foi fechada cedo demais, ou algo foi colado no fim | apagar a sobra ou a chave a mais |
| o arquivo termina antes de fechar o que abriu | a gravação foi cortada | completar o fim, se for só isso, ou devolver uma versão anterior |
| o arquivo não está salvo em UTF-8 | o editor trocou a codificação | salvar de novo em UTF-8 e conferir os acentos |
| o campo "…" aparece duas vezes no mesmo bloco | uma linha foi duplicada na edição | deixar só o valor certo |
| o campo "…" não é conhecido por esta versão | o cache veio de um KRONOS mais novo, ou o campo foi posto à mão | atualizar o KRONOS desta máquina, ou apagar o campo |
| o arquivo está no formato N, mais novo | o cache veio de um KRONOS mais novo | atualizar o KRONOS; **não** mexer no arquivo |
| falta a lista "entradas", o item N está vazio, o arquivo está vazio | o conteúdo não é mais o de um cache | devolver uma versão anterior |

A coluna é contada em caracteres, como nos editores de texto, e não em bytes.

`[CACHE NÃO LIDO]` é outra coisa: o arquivo está bom, mas outro programa (editor, antivírus, sincronizador) não deixou o KRONOS abri-lo, nem depois de algumas tentativas. Feche o programa e rode de novo.

### Quando o console mostra `[CACHE EM CONFLITO]`

O cache mudou depois que a execução o leu, e o KRONOS não gravou por cima. São dois arquivos na pasta, e nenhum se perdeu:

| Arquivo | O que tem |
|---|---|
| `ep05.cache.json` | a versão de quem mexeu: a sua correção, ou o que a outra execução gravou |
| `ep05.cache.json.conflito_….json` | o que esta execução ia gravar no cache (fala que ela deixou fora do cache, como a da segunda opinião, não está nele) |

**Siga os passos do aviso.** Eles mudam porque nem sempre basta rodar de novo: antes de escrever o aviso, o KRONOS confere se o cache que está no disco **agora** serviria para esta mesma execução.

**Caso 1 — o cache de agora serve.** É o comum: uma fala corrigida à mão, ou o mesmo episódio em duas janelas.

```text
[CACHE EM CONFLITO] ep05.cache.json mudou depois que esta execução o leu: foi corrigido à mão, ou outra execução gravou nele.
O KRONOS não gravou por cima: o cache ficou como está agora, no mesmo lugar: D:/kronos/cache/Obra/ep05.cache.json
O que esta execução ia gravar no cache está no arquivo de conflito, na mesma pasta: D:/kronos/cache/Obra/ep05.cache.json.conflito_20261215T153516933Z.json
A legenda deste arquivo não foi gravada nesta execução.
Para seguir:
1) se foi você que mexeu no cache, termine, salve e feche o editor
2) rode este arquivo de novo, sem pedir para refazer o cache (na Tradução Local, deixe "Liberar proteção, refazer o cache" desmarcada: marcada, ela refaz tudo o que o cache não registra como revisão sua). Só vai ao modelo o que não puder ser reaproveitado do cache de agora
3) se quiser uma fala do arquivo de conflito, copie só a fala para o cache. Não ponha o arquivo de conflito no lugar do cache: isso apaga o que mudou nele
```

**Caso 2 — só rodar de novo perderia alguma coisa.** As quatro primeiras linhas são as mesmas. Depois vem o motivo e outro caminho:

```text
Você pediu para refazer este arquivo, e a tradução nova não está no cache. Rodar de novo com "Liberar proteção, refazer o cache" desmarcada publica o que está no cache agora: a tradução ANTIGA com a correção, ou a de outra execução, se foi ela que gravou. Marcada, refaz no modelo tudo o que o cache não registra como revisão sua.
Para ficar com a tradução desta execução e com o que mudou no cache:
1) se foi você que mexeu no cache, termine, salve e feche o editor
2) copie a fala corrigida no cache para a mesma fala do arquivo de conflito e salve (se ninguém corrigiu nada, pule este passo)
3) mova o cache para outra pasta, sem apagar
4) renomeie o arquivo de conflito para ep05.cache.json
5) rode este arquivo de novo, sem pedir para refazer o cache (na Tradução Local, deixe "Liberar proteção, refazer o cache" desmarcada). Só vai ao modelo o que faltar nele
```

| O aviso diz | Por quê | Se você só rodar de novo |
|---|---|---|
| Você pediu para refazer este arquivo | a execução era uma retradução liberada, e o cache de agora tem a tradução anterior | desmarcada, sai a tradução antiga com a correção; marcada, refaz tudo, menos as falas [revisadas por você](#falas-que-você-revisou-no-cache) |
| O cache de agora não registra a mesma lore, o mesmo modelo e os mesmos idiomas | a lore, o prompt ou o modelo mudou desde que aquele cache foi gravado | refaz tudo no modelo, menos as falas que o cache registra como revisadas por você; a correção que ele não registra fica só na pasta de backups |
| O cache de agora não abre | ele foi salvo pela metade, ou com um erro de digitação | o episódio para com `[CACHE ILEGÍVEL]` se ele continuar assim |

Na retradução, se a tradução que você quer é mesmo a antiga com a correção, só rode de novo com a caixa desmarcada.

Com a caixa desmarcada, a legenda que já existe é mesclada, e não substituída: linha que alguém corrigiu direto no `.ass` (Revisão de Lore, Concordância, edição manual) continua como está lá, e a tela [mostra as duas](#o-resumo-da-publicação). Se quiser a tradução nova também nela, troque essa linha no `.ass`.

**Caso 3 — o cache foi apagado ou movido.** Ele não é recriado, e o aviso traz as saídas. Se a execução tinha aproveitado o cache, devolva o arquivo ao lugar; se ele foi apagado sem querer e não há outro ali, renomeie o `.conflito_` para o nome do cache; para traduzir do zero, só rode de novo. Se a execução era uma retradução, ou o cache era de outra lore ou modelo, o aviso pede para **não** devolver o antigo e usar o `.conflito_`.

**Quando apagar os arquivos que sobram:** só apague o `.conflito_`, ou o cache que você moveu, depois de abrir a legenda e conferir que ela está com a tradução que você quer. O KRONOS nunca lê um `.conflito_` como cache, nenhuma tela o corrige, e eles não são apagados sozinhos.

Para não passar por isso: feche o episódio no editor antes de mandar traduzir, e não rode o mesmo episódio em duas janelas. Um editor que reformata o JSON ao salvar também muda o arquivo, mesmo sem mudar nenhuma fala. E o contrário o KRONOS não tem como ver: com o cache aberto no editor desde **antes** da tradução, salvar no fim põe a versão velha por cima do que o KRONOS gravou. Reabra o arquivo antes de corrigir.

### A pasta da obra mudou de nome

O cache fica em `cache/<pasta da obra>/`. Com a pasta em outro nome, o KRONOS não acha o cache, e todas as falas voltam ao
modelo, sem as revisões que você fez nele. Desde 16/12/2026 a tela avisa antes do primeiro arquivo, e de novo no fim do lote:

```text
[ ATENÇÃO ] 24 de 24 legenda(s) sem cache em cache/Obra Nova, e 24 com cache em cache/Obra, com o mesmo nome e as mesmas falas em inglês. A pasta da obra mudou de nome? Assim, todas as falas delas voltam ao modelo. Para aproveitar o que já existe, pare e devolva à pasta o nome "Obra".
[ ATENÇÃO ] 24 legenda(s) em português já estão em D:/animes/Obra Nova/traducao_ptbr, sem cache em cache/Obra Nova: serão trocadas pelas novas, com cópia.
```

| Você quer | O que fazer |
|---|---|
| aproveitar o que já existe | **Sair** antes de o primeiro arquivo terminar, e devolver à pasta da obra o nome do aviso: o cache, as suas revisões e as correções feitas na legenda voltam a valer |
| traduzir tudo de novo com o nome novo | nada: a tradução segue sozinha, o cache antigo não é apagado, cada legenda trocada tem cópia, e o que você corrigiu direto na legenda [fica](#a-legenda-veio-de-outra-publicação) |
| voltar atrás com arquivos já traduzidos | devolver o nome antigo e traduzir de novo: o texto volta a ser o do cache antigo, e o que você corrigiu na legenda nesse meio-tempo fica |

O KRONOS só avisa: não usa, não copia e não muda o cache da outra pasta. Ele reconhece o episódio pelo nome do arquivo e pelas
falas em inglês, com pelo menos dez iguais e oito em cada dez do cache antigo; `01.ass` de outra obra não conta. Se o cache do mesmo
episódio está em mais de uma pasta, vem primeiro a que tem mais legendas deste lote. O segundo aviso sai quando nenhum registro
do que o KRONOS publicou se parece com aquelas legendas, e por isso ele não tem como saber o que alguém corrigiu nelas.

---

## Reexecução, parada e causa das pendências (auditoria de 25/09/2026)

- **Reexecutar sobre uma pasta já traduzida faz mesclagem de três vias**, linha a linha, contra o
  registro do que o cache gerou na publicação anterior **naquela pasta de saída**
  (`cache/<obra>/.publicado/<12 primeiros caracteres do SHA-256 da pasta>/`, com um `ORIGEM.txt`
  dizendo qual pasta é — desde 28/10/2026; antes a base era só pelo nome do arquivo, e publicar o
  mesmo episódio em duas pastas fazia uma usar a base da outra; a legenda que saiu de outra publicação
  é comparada [com a que a gerou](#a-legenda-veio-de-outra-publicação)):
  linha que o arquivo não mudou recebe a do cache (é assim que a correção da
  [2.3](etapa-2.3-correcao-revisao.md) chega); linha **corrigida direto no `.ass`** (Revisão de
  Lore, Concordância, edição manual) e não mudada no cache é **mantida**; mudou dos dois lados é
  conflito: fica a do arquivo, e a tela [mostra as duas](#o-resumo-da-publicação). Conteúdo final idêntico
  ao publicado não é regravado; qualquer substituição tem backup em `backups/traducao/`.
- **O que você mexe na legenda e o que o cache traz são decididos em separado (16/12/2026).** Acertou o
  tempo, o estilo ou a posição de uma fala no editor, e o texto dela foi corrigido no cache: a legenda sai
  com os dois. O mesmo vale entre o estilo, as margens, a camada e o tempo: trocou só o estilo, e a legenda em
  inglês foi sincronizada de novo, a linha sai com o seu estilo e o tempo novo. O começo e o fim da fala andam
  juntos. Salvar no editor também não segura mais nada:

  | O que mudou na legenda publicada | O que sai |
  |---|---|
  | tempo, estilo, margem, camada, nome, efeito, ou a fala escondida como comentário | fica o que você mudou; o resto da linha, inclusive o texto, vem do cache e da legenda em inglês |
  | texto, ou uma marcação `{...}` dentro dele | fica o da legenda; se o cache também mudou, é conflito, com aviso |
  | margem `0000` regravada como `0` pelo editor | é a mesma margem, não conta como mudança |
  | anotação (linha de comentário), seção do editor ou linha vazia, a mais ou a menos | fica como está na legenda, e as falas são comparadas uma a uma |
  | fala incluída ou apagada | a legenda é trocada pela do cache, com cópia e `[ ATENÇÃO ]` |

- **Se a legenda em inglês mudou:** só sincronizada de novo, com as mesmas falas, nenhuma correção se perde e
  vale o tempo novo, menos na fala em que você mesmo acertou o tempo, que fica com o seu. Trocada por outra
  versão, em que naquele trecho mudaram o tempo e as falas, a correção que você tinha feito ali não é levada,
  porque cairia em outra fala. A tela diz quantas são e onde está a cópia:

  ```text
  [ ATENÇÃO ] ep05_PT-BR.ass: 2 fala(s) mudada(s) direto na legenda não foram levadas, porque a legenda em inglês mudou nesse trecho. Elas estão na cópia: D:/kronos/backups/traducao/sobrescrita_123/ep05_PT-BR.ass
  ```
- **Legenda parcial corrigida à mão (16/12/2026):** enquanto falta fala, a legenda sai como
  `<nome>_PT-BR.parcial.ass`, e a final sai em outro arquivo quando a última pendência se resolve. O que
  alguém mudou direto na parcial vai para a final pela mesma mescla: a fala mudada é mantida, e a que
  ninguém tocou, inclusive a que estava em inglês, recebe a tradução nova. Isso vale quando a parcial foi a
  última versão publicada naquela pasta; com a final publicada depois dela, a parcial não é mais
  consultada. Se a mesma fala tinha outra mudança na final, fica a da final, e a tela mostra as duas. A
  parcial nunca é alterada nem apagada. Na tela:

  ```text
  [ MESCLA ] ep05_PT-BR.ass: primeira versão final. 3 fala(s) mudada(s) direto em ep05_PT-BR.parcial.ass vieram para ela.
  ```

  Para traduzir você mesmo o que falta, há o quadro [Falas sem tradução](etapa-2.3-correcao-revisao.md#falas-sem-tradução-terminar-um-episódio-parcial),
  na 2.3: a final sai dali, sem rodar a 2.1 de novo. No fim de cada episódio incompleto a tela lembra disso:

  ```text
  [PARCIAL] ep05.ass: 2 falas sem tradução; a legenda saiu incompleta em D:/obra/traducao_ptbr/ep05_PT-BR.parcial.ass. Escreva a tradução delas na 2.3, em Falas sem tradução.
  ```

  Se não der para saber o que mudou nela (sem o registro, arquivo que não abre, fala incluída ou
  apagada), nada é trazido e um `[ ATENÇÃO ]` diz o motivo e o caminho, para você conferir. Com **refazer
  tudo**, nada é trazido, e a tela conta quantas falas mudadas ficaram só na parcial.
- **Sem o registro** (legendas publicadas antes de 25/09/2026, nenhum registro parecido, ou fala incluída
  ou apagada no arquivo), não dá para separar os dois casos: a reexecução publica a versão do cache, com backup
  obrigatório e `[ ATENÇÃO ]` explicando os dois cenários.
- **Parar:** "Sair" e queda do LM Studio no meio salvam no cache o que já foi traduzido; a próxima
  execução recomeça de onde parou. Só processo morto à força perde o episódio em curso. A parada
  pedida sai como `[PARADO]` / lote `CANCELADO`, não como falha.
- **Causa da pendência:** quando o pipeline desiste de uma fala e mantém o original, o relatório diz
  a causa real (`ESTRUTURA_DIVERGENTE` para contagem de linhas errada, `CONTEUDO_NAO_ANCORADO` para
  entidade trocada, locutor inventado ou tradução desproporcional), e não "o modelo devolveu o
  original". `ECO` fica só para eco de verdade.
- **Quadros de transição:** as cópias de 0,08 s com `\clip` de uma fala (efeito de apagar) são
  excluídas do LLM como letreiro animado; elas recebem a tradução da fala irmã **do mesmo estilo**,
  com as próprias tags — a legenda não pisca mais português → inglês. Verso de música com o mesmo
  texto não herda (outro estilo).
- **Conferência pós-gravação:** relê o arquivo gravado. O itálico removido na saída não é
  divergência; fala mantida porque a fonte já estava em português aparece como NÃO VERIFICADA, com
  exemplos, porque não passou pelo LLM nem pela validação. Também não é divergência o ajuste que a
  gravação faz para não cortar a fala: a quebra de linha de verdade dentro do texto (um Enter no
  cache) vira `\N`, ou sai quando está na ponta, e no `.srt` sai a linha vazia do meio da fala, que
  encerraria a deixa. O log avisa uma vez por arquivo gravado, com o total e os índices ajustados.
- **Portão depois da última transformação (08/10/2026):** a terminologia, as aspas, os acentos, o
  dicionário, o homógrafo, o cartão de data e o glossário mexem na fala DEPOIS do portão. Antes de gravar, cada fala transformada é
  conferida de novo; se a transformação a deixou reprovável e a versão que o portão aprovou passa,
  volta a aprovada (`[ DESFEITA ]`, e o placar `[ PORTAO POS-TRANSFORMACAO ]` sai sempre). Era o que
  a conferência pós-gravação acusava sem poder agir: em 17/09, a troca de termo composto apagava o `\N` de dentro do termo
  ("Quin\NMantha") e duas falas iam ao ar numa linha só. A troca agora devolve a quebra no lugar.
- **Terminologia da lore só na fala (16/12/2026):** o que está entre chaves, marcação de estilo ou
  comentário que o fansub deixou, não aparece na tela. O termo da lore escrito ali não conta como dito
  e não é trocado. Antes a troca entrava também no comentário, o portão desfazia a transformação
  inteira, e "Rumo à Dungeon?{Heading to the Dungeon?}" ficava em inglês em vez de "Rumo à
  Masmorra?", com uma linha `[ DESFEITA ]` a cada execução.
- **O reforço da lore não estraga a fala já certa (16/12/2026):** o termo que a fala já tem na grafia
  certa ocupa um lugar do limite de trocas, que é o número de vezes que o inglês o diz. Com isso "Fa,
  abra fogo!" fica como está (virava "Fa, abra Fa!"), e rodar de novo não muda nada. A palavra que o
  inglês usa como outro nome da obra também fica: "Londo Bell chegou a Londenion." A contagem da linha
  `[ LORE ]` só inclui troca que muda o texto. Vale igual para o reforço da
  [2.3](etapa-2.3-correcao-revisao.md#reforço-de-terminologia-ensaio--aplicar).
- **Dicionário, termos de lore e a quebra `\N`:** o dicionário nunca acentua termo de lore, nem
  palavra de dentro de termo de lore composto — o "Aida" de "Aida Rayhunton" fica sem acento, e
  "o virus" comum continua virando "vírus". Desde 16/12/2026 também não ganham acento, nem pelo
  dicionário nem pela lista de acentos, dois tipos de palavra com inicial maiúscula: a que o inglês da
  fala traz igual ("Gros", "Miura", mesmo fora da lore) e o plural em "s" de termo da lore
  ("Familias"). Antes eles viravam "Grós", "Miúra" e "Famílias" a cada execução, inclusive por cima do
  cache corrigido à mão. Palavra comum continua corrigida: "todas as familias do vilarejo" vira
  "famílias". O limite: nome que o português escreve com acento, como "Austrália", fica sem ele se o
  modelo copiar a forma inglesa. Um termo não casa a partir do `N` da quebra `\N`
  ("informação\Nao controle" não vira "\Não controle"), e o homógrafo lê como coordenador o "and"
  colado na quebra `\N` do inglês. A lista de acentos, o dicionário, o homógrafo, a limpeza de espaço e
  a troca da fala de um termo só ("No." → "Não.") mexem apenas no texto que aparece na tela: nome de
  fonte, nome de estilo e comentário, que ficam dentro de `{...}`, voltam iguais. A palavra logo
  depois da quebra `\N` recebe a mesma correção que receberia no meio da linha: o dicionário lia
  "Nautomatos" e não corrigia "dois\Nautomatos".
- **O dicionário que para de responder no meio (16/12/2026):** o hunspell confere as palavras do
  episódio em partes. Se uma parte falha, demora demais ou o usuário manda parar, só as palavras dela
  ficam sem resposta: as outras continuam valendo, as que faltaram são perguntadas de novo na próxima
  vez, e nenhuma é dada como certa sem resposta. A parada encerra o hunspell na hora. A linha
  `[ ORTOGRAFIA ]` sai sempre, com um de quatro estados: dicionário indisponível, dicionário que
  respondeu só em parte (com o número de falas sem conferir), 0 fala corrigida ou N falas corrigidas.
- **Grito, citação partida e numeral (16/12/2026):** três correções que estragavam fala certa.
  - A fala de um termo só guarda o grito: "NO!" vira "NÃO!", e não "Não!".
  - A citação que começa numa fala e termina em outra fica com a aspa do lado em que o inglês a tem.
    Antes a fala perdia as duas. A fala que já está no cache sem a aspa continua sem ela.
  - "Vinte é uma boa idade" fica como está quando o inglês não diz o número um; "vinte é um anos"
    (`twenty-one`) continua virando "vinte e um anos".
- **Homógrafo (`e`/`é`, `esta`/`está`):** o dicionário não acusa "Ele e o piloto", porque "e" existe.
  Quem responde é o inglês. O `e` vira `é` quando o inglês não tem `and`, vírgula nem outro sinal de
  lista, **e** tem um verbo "to be" que a tradução ainda não escreveu. O mesmo vale para `esta`, quando
  não há `this` nem parecido; antes de gerúndio ("esta saindo") ele é sempre verbo. Até 16/12/2026
  bastava faltar o `and`, e falas certas eram estragadas a cada execução: "Ela é loira por dentro **é**
  por fora". Hoje a conta segura: o inglês tem um verbo, e o português já tem o dele. O `e` também fica
  quando o que está ao lado não aceita o verbo: "sãos e salvos", "e não se aproxima", "e me diga". Na
  dúvida a fala fica como está, e a linha `[ HOMÓGRAFO  ]` conta as duas coisas.
- **Alternativa inventada (08/10/2026):** "cansado(a)", "cansada/o", "Bomba(s)" ou nota do modelo
  ("(com tom sarcástico)") que o original não tem fazem a tentativa pedir outra temperatura. Na
  última tentativa a fala é aceita como veio (`[ ALTERNATIVA ]`) — nunca vira inglês. Medido: o aya
  mantém o "(a)" em boa parte das falas, e dizer a ele o motivo da recusa não ajudou.
  - Se a última resposta vem com outro defeito, sai a primeira que só tinha a alternativa (16/12/2026):
    `[ ALTERNATIVA ] Lote <n>: as outras tentativas falharam (<causa>); mantida a tradução com
    alternativa: "<tradução>"`. Antes a tradução boa era jogada fora, e a fala saía em inglês.
  - No cache, a entrada assim volta ao modelo a cada execução. Se a refação falha, a legenda fica com a
    tradução que já estava no cache, como na fala de dois locutores:
    `[RECUO] A refação não fechou (<causa>); mantida a tradução anterior do cache, recusada antes por:
    <motivo>. Tradução: "<tradução>". Original: <original>`. A fala continua com o defeito do segundo
    motivo na tela até o modelo acertar ou você corrigi-la no cache. Ela não conta como traduzida nesta
    execução e não vai ao tradutor de máquina.
  - Entrada com defeito de verdade (número trocado, tag perdida, resto em inglês) não volta: se a refação
    falha, a fala fica em inglês e pendente.
- **Número trocado (16/12/2026):** "Unit 5" traduzido como "Unidade 7" volta ao modelo em outra
  temperatura, como os outros defeitos. Antes o número só era conferido no fim, e uma resposta errada
  bastava para a fala sair em inglês. Se o modelo trocar o número nas três, a fala continua em inglês,
  com a causa no aviso. Escrever o número do jeito brasileiro não é trocar: "1500 hours" vira "15h00" e
  "10 years" vira "dez anos".

### A legenda veio de outra publicação

Desde 16/12/2026. A legenda que está na pasta pode não ter saído da última publicação registrada para ela: a
[2.2](etapa-2.2-traducao-sem-lore.md) gravou na pasta da 2.1, a pasta das legendas mudou de lugar, ou a obra mudou de
nome. Comparada com o registro errado, a tradução sem lore parecia correção sua e ficava para sempre; sem registro, a sua
correção ia só para a cópia.

Agora a legenda é comparada com o registro mais parecido com ela, entre os que têm o mesmo nome de arquivo:

| Situação | Contra o que ela é comparada |
|---|---|
| um registro tem oito falas iguais em cada dez, ou mais | o mais parecido; no empate, o da própria pasta |
| o registro parecido é mais velho que o da pasta, ou da mesma hora | o da pasta: a legenda foi gravada ali depois dele, ou é cópia dele |
| nenhum chega a oito em dez | o da pasta ou, se ela não tem, o antigo, que é só pelo nome do arquivo; sem nenhum dos dois, vale o [sem o registro](#reexecução-parada-e-causa-das-pendências-auditoria-de-25092026): troca com cópia e aviso |

**Gravou numa pasta nova e havia correção na antiga?** Cada pasta tem a sua versão, e o que você mudou direto na legenda da
outra não vem junto. A tela diz quantas falas são, onde estão, e mostra uma. A tradução com lore e a sem lore são duas
traduções, e uma não avisa da outra:

```text
[ ATENÇÃO ] ep05_PT-BR.ass foi gravada numa pasta nova. Em D:/animes/Obra/traducao_ptbr, a mesma legenda tem 3 fala(s) mudada(s) direto nela, que o cache não tem e que NÃO vieram para cá. Ex.: lá: "Recuem!" | aqui: "Retirada!"
```

Para trazê-las, corrija essas falas no cache, pela [2.3](etapa-2.3-correcao-revisao.md), e traduza de novo: a correção feita
no cache vale para toda pasta.

### O resumo da publicação

Quando a legenda já existia, o console conta o que mudou nela. Cada fala entra numa linha só, e as partes somam o total:

```text
[ MESCLA ] ep05_PT-BR.ass: 12 fala(s) atualizada(s): 1 revisada(s) por você no cache, 2 refeita(s) agora pelo modelo, 9 do cache ou dos corretores.
[ MESCLA ] ep05_PT-BR.ass: 3 fala(s) mudada(s) direto na legenda e mantida(s).
[ MESCLA ] ep05_PT-BR.ass: 1 fala(s) mudada(s) na legenda e também no cache. Ficou o texto da legenda, e este aviso volta até os dois ficarem iguais:
[ MESCLA ] ep05_PT-BR.ass, 0:03:12.40: legenda: "Cuidado!" | cache: "Atenção!"
```

| A linha diz | O que é |
|---|---|
| revisada(s) por você no cache | a correção que você fez no cache chegou à legenda |
| refeita(s) agora pelo modelo, ou pelo tradutor de máquina | texto novo, traduzido nesta execução: vale conferir |
| do cache ou dos corretores | texto que já estava no cache, ou que uma tela de correção pôs lá |
| da legenda de entrada | mudou o tempo ou o estilo na legenda em inglês, ou a fala saiu sem tradução |
| mudada(s) direto na legenda e mantida(s) | a correção está só na legenda, e o cache não a tem: noutra pasta de saída, ou com **refazer tudo**, ela não aparece |
| mudada(s) na legenda e também no cache | há dois textos diferentes para a mesma fala, e vale o da legenda |

**Para o último aviso parar**, deixe os dois iguais. Se o certo é o da legenda, copie-o para a fala no cache e
[marque a revisão](#falas-que-você-revisou-no-cache). Se o certo é o do cache, ponha-o na legenda. Até lá ele volta a
cada execução, porque a correção que está no cache continua fora da legenda. O painel mostra até 20 falas por arquivo, e o log da
execução recebe todas. Para reconhecer essas falas, o KRONOS guarda o texto que elas tinham antes num arquivo `.conflitos`,
ao lado do registro da publicação, e o apaga quando não sobra nenhuma. A [Revisão de Legendas
(3.1)](etapa-3.1-revisao-legendas.md#falas-que-você-corrigiu-direto-na-legenda) lê o mesmo registro e decide igual: uma não
desfaz o que a outra manteve.

Com **refazer tudo**, a legenda é trocada inteira, e a tela conta as correções que ficaram só na cópia:

```text
[ MESCLA ] ep05_PT-BR.ass: refeita do zero, a pedido. 3 fala(s) mudada(s) direto na legenda também foram refeitas, e agora só estão na cópia: D:/kronos/backups/traducao/sobrescrita_123/ep05_PT-BR.ass
```

---

## Proteção de tags ASS (`MascaradorTags`)

Falas de karaokê/efeitos têm prefixos de formatação complexos:

```
{\fad(100,100)\blur2\c&HE8E8E8&\1a&HFF&}Kitto Soba de Hohoendeitai
```

Antes de enviar ao LLM, o `MascaradorTags` substitui blocos `{...}` por marcadores neutros (`[[TAG0]]`, `[[TAG1]]`...), pedindo ao LLM para preservá-los literalmente. Isso evita dois problemas comuns de LLMs com texto estruturado: (1) tentar "traduzir" o conteúdo da tag, e (2) alucinar/corromper a sintaxe da tag. Quando o modelo traduz certo e só esquece o marcador, a etapa o recoloca nos casos em que o lugar é conhecido: no começo ou no fim da fala, ou antes do número que fecha um título (`...in a Dungeon? {cor}IV`). No meio da frase, sem esse apoio, a resposta é recusada e o modelo tenta de novo. Falas de estilos listados em `tradutor.estilos-ignorados` (karaokê romaji, títulos de abertura/encerramento) **nem chegam a ser enviadas ao LLM** — são copiadas como estão.

---

## Prevenção de alucinação: lote de 1 linha

`tradutor.tamanho-lote: 1` — cada requisição ao LLM traduz **uma única fala por vez**, não um lote de N falas. Isso é mais lento (mais chamadas HTTP), mas elimina uma classe inteira de erro: LLMs locais menores frequentemente perdem a contagem de linhas em lotes maiores (retornam menos ou mais linhas que o pedido), desalinhando toda a tradução subsequente do arquivo.

**Exceção — frase partida:** com `tradutor.agrupar-frase-partida: true` (ligado no `application.yml`), as falas vizinhas que formam uma frase partida entre eventos vão juntas numa mesma chamada, para o modelo ver a frase inteira. Se a guarda de deslocamento (`GuardaCorrenteTraduzida`) reprovar o resultado do grupo, cada fala dele é retraduzida individualmente.

---

## Modelo "coringa": `tradutor.llm.model: "current"`

O valor de `tradutor.llm.model` em `application.yml` é **sempre** o literal `"current"`, nunca o id fixo de um modelo (ex. `"mistralai/mistral-nemo-instruct-2407"`). Ao iniciar cada operação, `LlmClientAdapter.verificarDisponibilidade()` consulta o LM Studio para descobrir **qual modelo está de fato carregado em memória** (via a API estendida `/api/v0/models`, que expõe o campo `state: "loaded"`) e adapta o valor em runtime. Isso permite trocar o modelo ativo direto na UI/CLI do LM Studio (`lms load`) sem tocar no `application.yml` nem recompilar — e evita que o app dispare um **auto-load de uma segunda instância de modelo** ao mandar uma requisição para um id que não bate com o que está carregado (ver detalhes técnicos em [Solução de Problemas](ref-solucao-problemas.md#lm-studio-carregando-dois-modelos-simultaneamente)).

---

## Concordância de gênero: limitação conhecida

Em PT-BR, adjetivos e particípios concordam em gênero com quem fala ("Estou cert**o**" vs "Estou cert**a**"). Só que a fonte `.ass` de fansub **não diz quem fala** — a coluna `Name`/Actor vem vazia (no Gundam 08th MS Team, em 325/325 falas). Como o pipeline traduz **linha a linha** (`lote=1`) e dedup/cacheia por texto original puro, o modelo não tem como inferir o gênero e erra: `Thank you, Norris.` — dito pela **Aina** — vira "Obrigad**o**".

A Tradução Local **não** tenta resolver isso: é responsabilidade da [Revisão de Concordância (3.3)](etapa-3.3-revisao-concordancia.md), que atua depois, sobre a legenda já traduzida.

> Um motor experimental de correção por contexto de cena (piloto D) chegou a viver dentro desta fatia e foi **removido**: era tiro único, sem retry, e descartava o motivo da rejeição — esvaziou 22,6% das falas de diálogo em silêncio.

---

## Recuperação de pendências (tradutor de máquina)

Quando o LLM local esgota as tentativas e uma fala de **diálogo** continua pendente, a fatia pode acionar um tradutor de máquina como **último recurso** — opt-in por `tradutor.fallback-online.ativo`. O escopo é estrito: **só as falhas desta execução**, nunca uma varredura de cache antigo.

O contrato é a porta própria `FallbackTraducaoMaquinaPort`, que devolve um `ResultadoFallback` **tipado** — tradução, provedor, status e motivo. O retorno anterior (`Optional<String>`) colapsava nove desfechos num único "vazio" e apagava a razão da recusa; hoje toda tentativa que não recupera é registrada com a causa e contabilizada em `ResultadoRecuperacao`, que o console imprime como `Desfecho por causa: ...`.

**Guarda de terminologia.** Uma candidata só é aceita se preservar o que a obra exige. São exigidos apenas três tipos de token:

| Categoria | Exemplo | Origem |
|---|---|---|
| Termo da obra ativa | `Zaku`, `Rygart Arrow` | `LoreAtivaPort.termosProtegidosAtivos()` |
| Sigla / acrônimo | `MS`, `EFF` | CAIXA ALTA com ≥2 caracteres — exceto quando a linha inteira está em caixa alta (cartela de título), onde caixa alta é estilo |
| Identificador | `RX-78`, `2148` | contém dígito (ordinal inglês exige só os dígitos: `12th` → `12`) |

Palavra capitalizada comum **não** obriga. A regra anterior — qualquer maiúscula no meio da frase era "nome próprio" — tornava impossível traduzir um título em Title Case (`The Battle in Three Dimensions` exigia `Battle` em português) e recusava a resposta de **qualquer** provedor, já que a verificação ocorre depois dela. Medição sobre as 560 pendências reais dos caches versionados: **323 (57,7%)** caíam só por esse falso-positivo; 35 (6,2%) dependem de termo legítimo e seguem protegidas.

*Trade-off declarado:* um nome próprio que a obra não declara deixa de ser protegido por esta guarda — a rede de segurança passa a ser a validação canônica a jusante, a mesma aplicada à saída do LLM.

---

## Freio da rodada

Depois de 3 episódios, se mais de 5% das falas ficaram sem tradução, o KRONOS pausa a rodada em vez de gastar horas com o
resto da temporada. Vale também na [tela 2.2](etapa-2.2-traducao-sem-lore.md).

- **O que já foi traduzido fica salvo.** Os arquivos que faltam saem como `PAUSADO`, que não é falha.
- **A tela mostra** a taxa, a causa principal, até 5 falas de exemplo e o que fazer, e o aviso sonoro toca.
- **Continuar mesmo assim** traduz só os arquivos que faltavam, na mesma rodada e com a mesma lore, sem pausar de novo.
- **Encerrar** desiste do resto. Nada é apagado. A escolha fica no log.
- **Para sair de perto,** desmarque "Pausar a rodada se muitas falas ficarem sem tradução" antes de iniciar.

A conta é refeita depois de cada episódio, e só com os que usaram o modelo: o que veio inteiro do cache, foi bloqueado ou
falhou não entra. Rodada com até 3 arquivos, ou com menos de 150 falas medidas, não é avaliada. Pausado não segura a fila.

A pausa fica na memória. Se o KRONOS for reiniciado, rode a pasta de novo. Rodar a mesma pasta com a mesma obra também
descarta a pausa antiga. A linha de comando não tem freio, porque não há tela para decidir.

Os limites ficam em [`tradutor.freio-*`](ref-configuracao.md). Eles foram escolhidos em 28/12/2026 sobre os mesmos dados
que julgam, e devem ser revistos depois de 20 rodadas novas.

---

## Endpoint REST

### `POST /api/traduzir`

```json
{
  "entrada": "C:/animes/[Sokudo] DanMachi/Season 04/legendas_extraidas",
  "saida": "C:/animes/[Sokudo] DanMachi/Season 04/legendas-ptbr",
  "contextoId": "danmachi_s4",
  "permitirRetraducao": false
}
```

| Campo | Obrigatório | Descrição |
|-------|:-----------:|-----------|
| `entrada` | ✅ | Pasta **existente** com legendas `.ass`/`.ssa`/`.srt` em inglês. Só o nível dela é lido (sem subpastas), e pasta de saída de tradução (ex.: `traducao_ptbr`) é recusada com `400` |
| `saida` | ⚪ | Pasta de saída. Vazia: `traducao_ptbr` ao lado da pasta de entrada. Cada arquivo sai como `<nome sem _ENG>_PT-BR.<extensão>` |
| `contextoId` | ✅ | Id de um dos contextos/lore cadastrados (ver [Contextos & Lore](modulo-contextos-lore.md)). **Não há obra padrão**: vazio ou desconhecido responde `400` |
| `permitirRetraducao` | ⚪ | Retradução integral: o cache anterior é arquivado e não é reaproveitado (menos as falas que você revisou nele), a saída é substituída (com backup) sem mescla, e entrada que parece já traduzida deixa de ser bloqueada |
| `ignorarLoreExistente` | ⚪ | Só vale com `contextoId = sem_lore` ([2.2](etapa-2.2-traducao-sem-lore.md)): dispensa o portão de obra. Com outro contexto é recusado e o portão confere normalmente |
| `pausarSeMuitasFalhas` | ⚪ | `false` desliga o [freio da rodada](#freio-da-rodada) só neste lote. Ausente ou `true`: vale a configuração |

A resposta imediata é `200 OK` (job assíncrono); o progresso e o relatório de cada lote chegam via **SSE** no canal `traducao`. Arquivo cuja pasta é reconhecida como de outra obra sai `[BLOQUEADO]` e o lote segue. No fim do lote, o canal `traducao-finalizada` recebe `<desfecho>|<som>`: a máquina toca 3 bipes, e a tela só toca o próprio aviso se a máquina não conseguiu.

---

## Mensagens da tela

| Mensagem | Quando aparece |
|----------|----------------|
| "Lista de contextos de tradução ainda não carregou. Aguarde ou recarregue a página antes de iniciar." | A lista de obras ainda não chegou do servidor (ou falhou ao carregar) |
| "Escolha a obra (lore) no seletor antes de iniciar a tradução." | A lista carregou, mas nenhuma obra foi escolhida |
| "Rodada pausada: decida no topo da tela 2.1 se ela continua." | O [freio](#freio-da-rodada) pausou o lote |

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← Ler Legenda em Imagem](etapa-1.5-legendas-em-imagem.md) | [Tradução sem Lore →](etapa-2.2-traducao-sem-lore.md) |

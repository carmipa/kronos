# 🎤 Módulo: Karaokê (Traduzir + Achatar — tela única)

[← 3.3 Revisão de Concordância](etapa-3.3-revisao-concordancia.md) | [4.2 Correção de Karaokê →](etapa-4.2-cura-tags.md)

---

> **Tela única desde 21/09/2026.** O antigo **4.3 Karaokê Simples** (achatar/limpar) foi absorvido como o **Passo 2** desta mesma tela. As duas passadas são independentes e se aplicam na ordem **traduzir → achatar**; o backend das duas continua separado (`/api/traducao-karaoke/*` e `/api/novo-karaoke/*`), unido só na interface. Escolher a obra exibe a capa/lore e libera as passadas, no padrão de trava de lore das telas 3.x. **"Sem lore" libera só o Passo 2 (Achatar)**: o Passo 1 exige uma obra real — a lore alimenta o LLM, e o backend recusa contexto vazio ou desconhecido.

## Para que serve

Painel **"4.1 Karaokê"** da SPA (grupo **Karaokê**). Duas passadas:

- **Passo 1 — Traduzir:** traduz as **letras de música** mantendo o japonês original junto na tela — a camada **romaji/japonesa é preservada intacta** e a camada de **tradução em inglês** vai ao LLM, virando PT-BR nos mesmos tempos. Desde 24/09/2026, linha **toda em inglês** na camada original também é traduzida (ver a seção *Inglês cantado na camada original*, abaixo).
- **Passo 2 — Achatar / limpar:** remove a animação de karaokê (KFX) e entrega **uma linha limpa por frase** — romaji em cima, PT-BR embaixo. Existe porque a geometria animada (`\clip`, posição por sílaba) é feita para os glifos originais; a tradução tem tamanho diferente e **quebra nessa geometria**. Achatar depois de traduzir resolve a "zona" de romaji + inglês + PT sobrepostos.

O problema central que o módulo resolve: **cantores japoneses misturam inglês no meio da letra** (*"kimi no heart ni fly away"*). Uma detecção ingênua de "linha em inglês" mandaria a letra original para o LLM e a destruiria. Aqui a classificação é **por evidência**, com viés de preservação.

![Painel de Tradução de Karaokê](../src/main/resources/static/img/screenshots/traducao-karaoke.png)

---

## Pacote e classes principais

| Classe | Papel |
|--------|-------|
| `ClassificadorLetraKaraokeService` (`application`) | O coração do módulo: decide por linha se é letra original (preservar), tradução em inglês (traduzir), já PT-BR ou efeito KFX |
| `TraduzirKaraokeUseCase` (`application`) | Orquestra: classifica, consulta cache, chama o LLM linha a linha, grava a saída |
| `VersosBilingues` (`application`) | Acha os versos com o romaji em cima e o inglês embaixo, e diz o que fazer com a linha de baixo |
| `LetrasRevisadas` (`application`) | Que texto cada letra recebe das correções que uma pessoa fez no cache, e os avisos sobre elas |
| `ClasseLinhaKaraoke` (`domain`) | Enum das 5 classes de linha |
| `ResultadoTraducaoKaraoke` (`domain`) | Métricas por arquivo (preservadas, traduzidas, cache, sem tradução); traduzidas e cache seguem a origem da letra |
| `TraducaoKaraokePersistencia` (`infrastructure`) | Manifesto de auditoria em `logs/traducao-karaoke/manifestos/` |
| `TraducaoKaraokeController` (`presentation`) | Endpoints REST — simulação assíncrona; aplicação via fila do pipeline |

---

## Como uma linha de música é classificada

```mermaid
flowchart TB
    A["🎼 Evento de música<br/>(estilo Song/OP/ED ou tags de karaokê)"] --> B{"Efeito KFX?<br/>(sílaba/frame, alta densidade de tags)"}
    B -->|Sim| KFX["🛡️ EFEITO_KFX<br/>preservado intacto"]
    B -->|Não| C{"Kana/Kanji no texto?"}
    C -->|Sim| JP["🇯🇵 ORIGINAL_JAPONES<br/>preservada"]
    C -->|Não| D{"Nome do estilo?"}
    D -->|"Romaji / JP / ROM"| JP
    D -->|"English / EN"| E{"Já está em PT-BR?"}
    D -->|ambíguo| F["⚖️ Votação por evidência"]
    E -->|Sim| PT["🇧🇷 JA_PORTUGUES<br/>nada a fazer"]
    E -->|Não| EN["🔁 TRADUZIVEL_INGLES<br/>vai ao LLM"]
    F --> G{"Partículas japonesas<br/>(wa, ga, ni, kimi, boku...)<br/>vs gramática inglesa<br/>(the, you, of, with...)"}
    G -->|"romaji vence<br/>('kimi no heart ni fly away')"| JP
    G -->|"inglês vence<br/>('You are the light of my world')"| EN
    G -->|"empate: fração silábica Hepburn<br/>('One more time, one more chance')"| JP
    JP -.->|"plano do arquivo: texto TODO em inglês<br/>(regra de 24/09/2026, com exceções)"| EN

    classDef entrada fill:#831843,stroke:#F472B6,color:#F9FAFB
    classDef decisao fill:#312e81,stroke:#818CF8,color:#F9FAFB
    classDef preserva fill:#14532d,stroke:#4ADE80,color:#F9FAFB
    classDef traduz fill:#0c4a6e,stroke:#38BDF8,color:#F9FAFB
    class A entrada
    class B,C,D,E,F,G decisao
    class KFX,JP,PT preserva
    class EN traduz
```

> ⚖️ **Na dúvida, o viés é PRESERVAR** — deixar uma linha de música sem traduzir custa menos que destruir a letra original. O **dry-run mostra a classificação linha a linha** antes de gastar qualquer chamada de LLM.

### Inglês cantado na camada original (desde 24/09/2026)

Depois do classificador, o plano do arquivo (`PlanoDeClassificacao`) revê as linhas ORIGINAL: a
que tem o texto **todo em inglês** (conferido nos dicionários, por `IdiomaDaLetra`) passa a `TRADUZIVEL_INGLES`. Sem
original preservado no instante, ela é a letra cantada e **empilha `inglês\Nportuguês`**; com romaji
irmão, é a tradução do fansub posta no estilo JP e é trocada no lugar. Linha que **mistura** as duas
línguas (*"Kagayaku my history"*) continua intacta, e sem o dicionário inglês nada muda.

Três exceções mantêm a letra cantada **intacta** em cima e deixam só o português embaixo:

| caso | decisão |
|---|---|
| a **tradução do fansub** está no mesmo momento (as duas pontas dentro da folga de camada) — 12/10/2026 | a linha original em inglês fica intacta |
| verso em inglês, ou misturando inglês e romaji, **na camada do romaji** com a tradução da **camada parceira** no mesmo momento — 12/10/2026, refinado em 22/12/2026 (ver abaixo) | volta a `ORIGINAL_JAPONES` |
| letra cantada num estilo comum, em qualquer língua, com a tradução num estilo que **se declara tradução** (`Insert Song` × `Insert Song - TL`) no mesmo momento, em pelo menos 3 pares no arquivo — 22/12/2026, a música em alemão do Kabaneri E12 | volta a `ORIGINAL_JAPONES` |

**Camada e camada parceira (22/12/2026).** A camada é onde a linha aparece na tela:

- com `\pos`, o estilo mais a altura do `\pos` (Break Blade: romaji em 165, tradução em 930);
- sem `\pos`, o estilo mais a posição que a própria linha declara: o alinhamento `\an` (ou o `\a` antigo) e o
  MarginV do evento, quando não é zero. Especiais do Kabaneri: "ED Top" × "ED Bottom". Reconguista, filme IV:
  o romaji e a tradução ficam no mesmo estilo "OP Top", e só o `\an1` separa a tradução;
- linha com `\move` fica fora da regra.

A camada do romaji precisa ter pelo menos 3 linhas originais. A **parceira** dela é a camada de tradução que
traduz o maior número dessas linhas no mesmo momento, com no mínimo 3; havendo empate, ficam as duas (a cópia
"Glow" do Reconguista). O verso só fica intacto quando a tradução ao lado é da parceira, e o "original
preservado" que ele abre vale só para a parceira. No filme do Macross 7 duas músicas tocam juntas: o verso
inglês de uma, sem tradução própria naquele instante, casava com a tradução da **outra** música e saía intacto,
e a janela aberta pela primeira música fazia o verso da segunda ser trocado no lugar. Com a parceira, esse
verso continua tradução e empilha, preservando a letra.

A tradução do fansub conta para a parceira **esteja ela ainda em inglês ou já em português**. A 4.1 também roda
sobre arquivo já publicado (Macross 7 Encore), onde a camada "PD ENG" está em português; contada só com o inglês,
ela nunca chegava a 3 pares, e o grito em inglês e os versos mistos de romaji com inglês voltavam a ser
tradução. O verso que fica intacto continua tendo de ser uma linha ainda em inglês: linha já em português na
camada do romaji não vira original.

Medido em 22/12/2026 na cópia do acervo publicado (`MedicaoCamadaOriginalNoInstanteIT`, comparação por arquivo e
posição): 1.062 linhas deixaram de ir ao modelo e nenhuma entrou. Todas são letra cantada (inglês, romaji ou verso
misto) na camada da música, com a tradução já em português no mesmo instante em outra camada — 911 na OP e na ED do
Unicorn, 131 no Macross 7, 12 no DanMachi Sword Oratoria, 5 no Break Blade, 2 no Code Geass e 1 no F91. Antes, rodar
a 4.1 de novo sobre o publicado mandava esse inglês ao modelo outra vez, inclusive sílaba solta do efeito de karaokê.
No acervo ainda não publicado, a mudança se limitou às 8 linhas esperadas dos especiais do Kabaneri.

### Romaji em cima e inglês embaixo, na mesma linha da legenda (desde 16/12/2026)

Em alguns fansubs, como o do Gundam 00, o evento traz as duas línguas: o romaji, a quebra, uma cor e a tradução
em inglês. A 4.1 troca só a linha de baixo:

```text
antes:  unmei sae nomikomare\N{\c&H00FF00&}We're sinking into a sea
depois: unmei sae nomikomare\N{\c&H00FF00&}Estamos afundando em um mar
```

Antes, a linha inteira ia ao modelo e saía com quatro linhas na tela, ou ficava em inglês por causa das partículas
do romaji. Agora só o inglês vai ao modelo; o romaji sai igual, com a marcação dele. O cache guarda a linha inteira,
como sempre, e a letra que você corrigir nele sai como você escreveu. A correção vale também para as outras linhas
com o mesmo verso: cada uma recebe o seu texto com a cor e o efeito que já eram dela. Para isso, escreva as duas
linhas, com o `\N` entre elas.

O que separa esta forma do verso comum quebrado em dois é a marcação no começo da linha de baixo. O dicionário diz
em que língua está cada linha, e o cache da mesma legenda vence o dicionário:

| A linha de baixo | O que a 4.1 faz |
|---|---|
| está em inglês | traduz, ou usa o que está no cache |
| é a que esta tela publicou, pelo cache | fica como está, com `[MÚSICA-PT] já traduzida` |
| tem três ou mais palavras, todas portuguesas, ou acento do português | fica como está, com aviso para conferir, e conta como sem tradução, porque só o cache confirma |
| não dá para saber (duas palavras, ou um nome no meio do português) | fica como está, com aviso, e conta como sem tradução |
| parece esta forma, mas o dicionário não respondeu | fica como está, com um aviso por arquivo, e conta como sem tradução |
| é japonês também | nada muda: é um verso só, quebrado em dois |

A resposta do modelo igual ao inglês, ou com menos de 40% do tamanho dele, não entra na legenda nem no cache: a
linha fica em inglês, e o aviso diz por quê.

**O que aparece no console:**

```text
   [MÚSICA-EN] a traduzir, ou a aproveitar do cache, só a linha em inglês: We're sinking into a sea | o romaji fica: unmei sae nomikomare
   [LLM] We're sinking into a sea  =>  Estamos afundando em um mar | romaji mantido
   [AVISO] A linha de baixo desta letra parece já estar em português e ficou como estava. Confira: se for inglês, ela não foi traduzida: Estamos afundando em um mar
   [AVISO] Não deu para saber se a linha de baixo desta letra está em inglês, e ela ficou como estava, sem tradução. Confira: Por favor
   [AVISO] A linha em inglês desta letra ficou sem tradução, porque a resposta do modelo veio igual ao inglês: Countless waves
   [AVISO] O dicionário não respondeu. 18 linha(s) que parecem ter romaji em cima e inglês embaixo ficaram como estavam. Rode de novo com o dicionário no ar.
```

**Qual saída usar nestas obras:** a do Passo 1. Ela já tem uma linha por frase, com a cor e o efeito de aparecer e
sumir do fansub. O Passo 2 mantém as duas linhas, mas tira toda a marcação, e as duas línguas ficam da mesma cor.

---

## A mesma letra sai igual em todos os episódios

A abertura e o encerramento se repetem na temporada, e o modelo nem sempre responde igual quando é perguntado de
novo. Desde 16/12/2026 a letra traduzida numa legenda serve às outras da mesma execução, na marcação de cada linha.
Por isso, traduza a temporada inteira de uma vez.

- **O cache de cada legenda vem antes.** A letra que ela já tem não muda.
- **A letra só passa adiante depois de terminada**: aceita, com os acentos repostos e gravada no cache. Parar no meio e
  rodar de novo não muda o que já estava gravado.
- **Não passam adiante** a letra que você revisou, a que está no cache sem registro de quem a escreveu e a que a tela
  mandou conferir por verso perdido.
- **A execução seguinte começa do zero** e só conhece o que está no cache de cada legenda. Para mudar uma letra na
  temporada inteira, corrija-a no cache de cada episódio.

```text
   [MESMA LETRA] já traduzida em outra legenda desta execução: Estamos afundando em um mar
```

Na mesma legenda, a letra sem marcação também passou a aproveitar a da linha com marcação, e o contrário. E a linha que
não tem nada no cache usa a letra que outra linha da legenda já tem lá. Antes eram duas perguntas, e a mesma letra podia
aparecer com duas traduções ao mesmo tempo na tela.

---

## Fluxo de execução

```mermaid
sequenceDiagram
    actor Op as Operador
    participant UI as Painel Tradução de Karaokê
    participant API as TraducaoKaraokeController
    participant Fila as FilaExecucaoPipeline
    participant UC as TraduzirKaraokeUseCase
    participant LLM as LlmClientAdapter

    Op->>UI: Obra (lore) + pasta das legendas
    UI->>API: POST /api/traducao-karaoke/simular
    API->>UC: simular (assíncrono, sem LLM)
    UC-->>UI: classificação linha a linha via SSE

    Op->>UI: Confere e clica "Traduzir Letras"
    UI->>API: POST /api/traducao-karaoke/aplicar
    API->>Fila: submete o job de LLM
    Fila->>UC: aplicar(pasta, contextoId)
    UC->>UC: congela a lore escolhida em snapshot imutável
    loop Cada linha TRADUZIVEL_INGLES sem cache
        UC->>LLM: traduzir (1 linha, tags mascaradas)
        LLM-->>UC: PT-BR (validado contra alucinação)
    end
    UC-->>UI: [RELATÓRIO FINAL] com contagens e tempo total
```

---

## Garantias de segurança

- **Entrada intocada**: a saída vai para a pasta irmã `<entrada>-karaoke-ptbr`, com o **mesmo nome de arquivo** (o pareamento do [Remuxer](etapa-5.1-remuxer.md) continua funcionando).
- **Cache editável por arquivo, chaveado pelo NOME**: `<dir-cache>/karaoke/<nome sem .ass>.cache.json` — mesmo fluxo de correção manual da [Tradução Local](etapa-2.1-traducao-llm.md); refrão repetido gasta **uma** chamada de LLM. Como a chave é só o nome, arquivos **homônimos de pastas diferentes dividem o mesmo cache**. Proveniência divergente (outra lore, modelo ou idiomas) **arquiva** o cache antigo, sem apagar, e retraduz tudo, menos as [letras que você revisou](#letras-que-você-revisou-no-cache); entrada com **verso perdido** é retraduzida, se não for revisão sua. O simular não lê nem grava cache: por isso lista cada letra como "a traduzir, ou a aproveitar do cache", sem dizer qual já está pronta.
- Recusa, resposta inválida ou alucinação do LLM numa linha **mantém a linha original** com aviso **e a causa** que o adaptador deu (resposta truncada, recusa do pedido). **Servidor fora do ar no meio** (falha que o adaptador não classifica como recusa) **para a execução** (`ABORTADA`) em vez de gravar o resto da pasta em inglês; o que já foi traduzido fica no cache (desde 28/10/2026).
- **"Parar" dentro de um arquivo** fecha a execução `INTERROMPIDA`, **sem gravar** aquele arquivo (sairia meio em inglês) e com o que o LLM já devolveu guardado no cache — antes fechava `COMPLETA` com `[SUCESSO]`. As letras do cache que não estão nesta legenda também ficam, como estavam (16/12/2026): como o cache é achado só pelo nome, parar depois de abrir o arquivo errado esvaziava o cache do certo. As do programa só saem quando a execução termina, com o aviso que diz quantas foram; as que você revisou não saem.
- **Letra de dois ou mais versos que volta numa frase só**: se a tradução tem menos de 80% do tamanho da letra inglesa, a 4.1 desconfia que faltou um verso e refaz a letra verso a verso. A frase enxuta, com tudo dentro, passa de primeira e vem do cache nas próximas vezes. Até 16/12/2026 o corte era 85%, e "Busco aqueles que tentam pisar neles." (Break Blade) voltava ao modelo mesmo inteira. Quando refazer também não dá certo, a letra curta que já estava no cache **continua valendo**, e a nova, também curta, não toma o lugar dela; sem nada no cache, vai a que veio. Quando a mesma letra aparece em mais de uma camada da música e alguma delas já está no cache, vale a tradução que essa camada já tem, a inteira antes da curta: a resposta curta de uma camada não troca a letra boa das outras. Em todos os casos o console e o manifesto dizem `A resposta juntou os versos e ficou curta` e mostram a letra inglesa e a tradução que veio, para você conferir se falta um verso.
- **Barra no lugar da quebra de verso** (desde 16/12/2026): às vezes a letra de dois versos volta numa linha só, com " / " entre eles, e a barra aparecia na tela: "Deus, que julgamento. / Esta é minha punição?" (Unicorn, E13 a E21). A 4.1 troca a barra pela quebra, na resposta do modelo e na letra que já estava no cache, sem nova chamada, e diz no console qual foi. Só troca quando a letra inglesa tem os versos em linhas separadas e nenhuma barra, e quando as barras, com espaço dos dois lados, separam exatamente o mesmo número de versos. "Fortaleza Móvel Neo Zeon / Axis", "irmão/irmã" e a letra que você revisou ficam como estão. A letra sem registro de quem escreveu muda com o aviso que traz o caminho da cópia e como desfazer, igual às outras trocas. Desde 22/12/2026 conta também a barra **colada**, sem espaço, quando vem depois do fim de um verso (letra minúscula ou pontuação) e antes da maiúscula que abre o seguinte: "...atravesso/Leva..." (forma vista no Rhea, Gall Force). "e/ou", "irmão/irmã", "TV/Rádio" e "1/2" continuam como estão. Limite conhecido: palavra dupla com maiúscula depois da barra ("Rock/Pop"), sozinha numa letra de dois versos e no lugar exato da quebra, seria lida como quebra; não apareceu em nenhum dos 149.025 pares dos caches medidos em 22/12/2026.
- **Quebra de verso sem texto** (desde 22/12/2026): às vezes o modelo devolve a letra de dois versos numa frase só e leva a quebra para o fim (ou para o começo) da frase. A quebra estava lá, então nada recusava, e a legenda ganhava uma linha vazia debaixo da letra (Rhea, Gall Force). A 4.1 tira essa quebra, na resposta do modelo e na letra que já estava no cache, e diz no console e no manifesto: `A resposta deixou uma quebra de verso sem texto, que saiu` (no cache, `[CACHE] quebra de verso sem texto retirada da letra`). Se, sem a quebra, a letra fica curta (menos de 80% do tamanho da inglesa), ela não é aceita: vai ao [segundo tiro sem marcador](#5-segundo-tiro-sem-marcador-tagsnomeiodaletra), e no cache volta ao modelo como verso perdido. A letra inglesa que já tem um verso vazio e a letra que você revisou ficam como estão.
- O banner final só diz `[SUCESSO]` quando nenhuma linha de música ficou sem tradução nem sem a conferência de acento; senão é `[ATENÇÃO]`.
- **Letra sem a conferência de acento** (desde 16/12/2026): se o dicionário não responde por uma letra, ela é gravada como o modelo a escreveu, e o console diz em quantas linhas isso aconteceu, por arquivo e no fim (`[SEM CONFERIR]`). Antes, o dicionário que caía no meio e voltava não deixava sinal. Rode de novo com o dicionário no ar: a tradução sai do cache, sem modelo, e só o acento é conferido.
- O **cache é gravado antes** da legenda (falha ao gravar o `.ass` não joga fora o trabalho do LLM), e a pasta `-karaoke-ptbr` só nasce depois de o LLM responder.
- Lore, prompt ou modelo trocados **avisam no console** e marcam `cacheIgnorado` no manifesto (a geração anterior do cache fica copiada em `backups/traducao-cache/`, e o console diz o caminho). Cache que existe e **não abre** para só aquele arquivo, antes do modelo, com `[CACHE ILEGÍVEL]` e [o que fazer](etapa-2.1-traducao-llm.md#quando-o-console-mostra-cache-ilegível); os outros seguem. Cache que **mudou durante a tradução** (letra corrigida à mão, outra janela) não é substituído (15/12/2026): a letra corrigida fica, o que esta execução ia gravar vai para um `.conflito_<instante UTC>.json` ao lado, a legenda daquele arquivo não é gravada e o resumo mostra `[CACHE EM CONFLITO]` com [o que fazer](etapa-2.1-traducao-llm.md#quando-o-console-mostra-cache-em-conflito). Siga os passos do aviso: se o cache ainda serve, rodar de novo aproveita a correção; se ele é de outra lore ou modelo, ou do formato antigo sem lore registrada, a correção vai para o arquivo de conflito, que toma o lugar do cache. Só apague o `.conflito_` depois de conferir a letra na legenda. Entrada suspeita de verso perdido cuja retradução falha **continua valendo** — vale a tradução do cache, não o inglês.
- Letra **já em português** num estilo que se declara inglês (`Eng`) é reconhecida pelos dicionários e não vai ao LLM (F91, 28/10/2026: 37 letras PT reescritas pelo modelo e gravadas como inglês).
- O caminho colado entre aspas ("Copiar como caminho" do Explorer) é aceito nos dois passos.
- **Camada única que é tradução do fansub** (decisão de Paulo, 28/10/2026): música de UMA camada inglesa sem original na tela empilha `inglês\Nportuguês` — certo quando a letra é cantada em inglês (Unicorn E13–22). Quando a camada é a tradução do fansub de uma música japonesa (a letra japonesa está queimada no vídeo), a obra e o estilo entram em `traducao-karaoke.camada-unica-traducao-do-fansub` (`application.yml`, formato `contextoId:estilo`) e ali sai **só o português**. Hoje: `gundam_zz:OP2`, `gundam_0080:OP`, `gundam_zeta:Song ENG`, `macross_anime:songM`, `gall_force_terra:Gall Force Rhea lyrics`, `gall_force_espacial:Style2 (lyrics)`. A lista fica fora da lore: não muda o hash nem invalida cache.
- **Sem o dicionário** (hunspell ausente ou fora do ar), a letra inglesa posta num estilo japonês não é reconhecida como letra a traduzir. Por isso, desde 16/12/2026, a execução que precisou do dicionário e não teve resposta **não tira entrada nenhuma do cache**, e o console diz quantas ficaram. Com o dicionário, a limpeza do fim é a de sempre.
- **Palavra fora do dicionário** na tradução vai ao manifesto e ao console, e a tradução **segue** (refazer não consertava e recusar devolveria a letra ao inglês).
- Diálogos e placas passam **byte a byte** — o módulo só toca música. A exceção é o **KFX palavra a palavra**: a frase pintada por cima por ele sai **só em português**, e as palavras do efeito saem da tela como `Comment:` (ficam no arquivo, reversíveis), para o inglês não ser desenhado em cima do português.
- **Fonte do diálogo quando a da música não desenha o português** (`TipografiaDaLetraPortuguesa`): se a fonte efetiva da linha não tem algum glifo do texto, a linha portuguesa ganha `\fn`/`\fs` do estilo do diálogo — e, desde 28/10/2026 (decisão de Paulo, "música inteira"), **todas as linhas portuguesas da mesma música (estilo)** ganham a mesma troca, para a música não sair metade em Arial e metade na fonte estilizada; a frase de KFX que ficou só em português ganha contorno, sombra e cores do diálogo. As fontes são lidas do **MKV de origem** (`FontesEmbutidasMkvAdapter`: `mkvmerge -J` e `mkvextract attachments`; caminhos em `traducao-karaoke.mkvmerge-path` e `traducao-karaoke.mkvextract-path`). O vídeo é achado pelo **NOME** da legenda (`LocalizadorDoVideoDeOrigem`), nunca por número de episódio; sem vídeo, a fonte fica **NÃO VERIFICADA** e nada é trocado.
- A aplicação roda **na fila única do pipeline**, mas não relê a lore global: o `contextoId` escolhido vira um snapshot imutável e seu prompt é passado explicitamente em todas as chamadas ao LLM.
- Cache, manifesto e telemetria registram o ID e a proveniência do contexto usado; cache legado sem carimbo não é reaproveitado automaticamente.
- Pasta **sem `.ass`/`.ssa`** não cria a pasta de destino e fecha com **"NADA A FAZER"**; se houver `.srt`, o console avisa que SRT não tem camada de karaokê.
- 🚫 **Fonte vietnamita antiga reprova o arquivo** (desde 14/10/2026, Gundam ZZ): `.VnBook-Antiqua`, `VnBook-Antiqua`, `.VnTime`, `VNI-Times` e afins em **qualquer** estilo do cabeçalho (usado ou não) ou em `\fn` de fala ou comentário. A reprovação vem logo depois de ler o arquivo — antes de cache e LLM, sem gravar nada — e vale **também no simular**; no aplicar ela fica registrada no manifesto pedindo a [1.3 Troca Tipo Legenda](etapa-1.3-troca-tipo-legenda.md). A regra é a única do kernel (`FonteVietnamitaLegada`), a mesma do 5.1 e da 1.3.

---

## Letras que você revisou no cache

Desde 16/12/2026 a letra que uma pessoa corrigiu no cache do karaokê vence o programa. Antes ela só valia se estivesse na primeira camada da música, e sumia quando a lore mudava ou quando a 4.1 rodava com outra legenda de mesmo nome.

Corrigir é o mesmo que na 2.1: abra `<dir-cache>/karaoke/<nome sem .ass>.cache.json`, mude o texto de `traduzido` e salve. A entrada gravada antes de 16/12/2026 não tem `impressao`, e nela é preciso acrescentar `"origem" : "REVISAO_HUMANA"`: [como marcar](etapa-2.1-traducao-llm.md#falas-que-você-revisou-no-cache). Se são muitas, dá para [marcar todas de uma vez](ref-solucao-problemas.md#marcar-de-uma-vez-as-revisões-antigas-do-cache).

| Situação | O que a 4.1 faz |
|---|---|
| Rodar de novo, trocar a lore ou o modelo, parar no meio | a letra revisada continua como está, no cache e na legenda. Não passa pelo modelo, pela conferência de verso perdido nem pelo corretor de acento |
| Você corrigiu uma camada só | as outras camadas com a mesma letra recebem a correção, cada uma na marcação dela. No cache elas continuam como do programa, e a próxima correção chega a elas de novo |
| A letra está também em outros episódios | a correção vale só na legenda em que você a fez |
| Duas camadas têm correções suas diferentes | cada uma fica com a dela, e a tela mostra os dois textos. A camada sem correção recebe a primeira do arquivo |
| A letra não está nesta legenda, ou a linha não foi tratada como letra a traduzir | a correção fica guardada no cache, sem uso, e volta a valer quando a linha voltar. A tela diz onde ela está |
| A mesma letra aparece duas vezes no arquivo, com correções diferentes | vale a primeira, com aviso; a outra continua no arquivo |
| Você apagou o texto de `traduzido` | a letra volta ao modelo, com ou sem a marca |

**O que aparece no console:**

```text
   [REVISÃO] mantida: Ó velhos terráqueos
   [REVISÃO] a mesma letra em outra camada recebeu a sua revisão: Ó velhos terráqueos
   [REVISÃO] 12 letra(s) revisada(s) por você mantida(s) como estão no cache, sem passar pelo modelo, pela lore nem pelos corretores.
   [REVISÃO] a letra revisada por você foi mantida, mas confira: o número de versos não é o do original. Revisão: "Faça uma pausa". Original: "Have a little break We're running through the lights"
   [REVISÃO] 1 letra(s) revisada(s) por você não foram usadas nesta legenda: a linha não está nela, ou não foi tratada como letra a traduzir. Se a legenda é outra com o mesmo nome, deixe como está: nada se perde. Se não servem mais, apague essas entradas no arquivo. Elas continuam no cache: D:/kronos/cache/karaoke/ep05.cache.json
```

O aviso não muda nada: se a letra está como você quer, deixe. A tela mostra até 5 avisos de cada tipo por arquivo, e o manifesto recebe todos. O aviso da letra guardada se repete a cada execução até a linha voltar ou você apagar a entrada.

**Cache gravado antes de 16/12/2026.** A entrada não registra quem a escreveu, e o programa não adivinha. Quando ela dá lugar à de outra camada com outro texto, a tela e o manifesto mostram as duas e o caminho da cópia que guarda a antiga. Se era correção sua, ponha-a de volta no cache com `"origem" : "REVISAO_HUMANA"`. Parar no meio não troca essas entradas. A linha que conta as entradas que saem do cache também diz onde ficou a cópia.

A marcação de uma linha às vezes não deixa encaixar o texto corrigido em outra camada: cor no meio da frase junto com quebra de verso, por exemplo. Nesse caso a outra camada segue o caminho comum, e a tela avisa. A correção com uma chave `{` ou `}` sobrando, ou sem texto, vale só na linha dela.

---

## O que mudou entre 07 e 15/08/2026 — quatro consertos, todos medidos

### 1. O gradiente de cor sobrevive à tradução (`GradienteKaraoke`)

Linha pintada **letra a letra** — o gradiente que os fansubs aplicam no OP/ED — tem **uma tag por
letra**. O mascarador produzia 10 a 30 marcadores intercalados, e nenhum LLM os devolve na ordem.

```
Guilty Crown, 07/08/2026: das 31 linhas recusadas numa execucao,
28 cairam por "Marcadores de formatacao ([[TAGn]])"

a unica que passou pelo validador saiu assim:
  So, everything that makes me whole
  -> So, eu e evidentementereithyingthathingthatmakes mea whole wholed
```

Agora **só o texto vai ao LLM** e as **mesmas cores voltam distribuídas** sobre a tradução. Nenhuma
tag viaja.

### 2. A tradução vinha certa e era jogada fora por falta de um marcador

O veto de `\t(` era aplicado ao **texto inteiro**, não ao trecho que importava — e derrubava
proposta correta. Medido numa execução do **86**: **2.987 recusas**, que caíram para **4** depois
do conserto.

### 3. O corretor ortográfico saiu da ORIGEM e foi para a SAÍDA

Ele estava antes do cache; passou para depois, que é por onde a legenda realmente sai. Nasce com
**preservação como padrão** — na dúvida, não mexe.

### 4. O acento tem lista PRÓPRIA, e a razão é o romaji

`AcentosLetraKaraoke` **não** reusa a lista de 162 entradas do diálogo (`NormalizadorAcentosComuns`).
Medido em 14/08/2026 contra o dicionário `ja_ROMAJI` do próprio projeto (129.745 formas): **quatro
daquelas entradas também são romaji válido** —

```
ate    mae    nao    sao
```

No diálogo elas nunca fizeram mal, porque ali não existe camada japonesa. Aqui, `mae` é 前
("antes") e virou **`mãe` 100 vezes** nos 50 episódios do Unicorn.

> **É duplicação declarada, e a medição é o motivo.** A regra que Paulo enunciou em 14/08: a
> camada resolve o problema **dela** e não empurra o próprio dano para as vizinhas. A lista daqui
> é montada do que foi medido **na saída do karaokê** — na tradução do 86, a camada portuguesa
> saiu com `nao` sem acento em 5 falas distintas, presentes em 918 linhas do arquivo (o gradiente
> de `\clip` repete a mesma fala centenas de vezes).

---

## O que mudou em 09/10/2026 — a tag no meio da frase e a linha fatiada

Na 4.1 aplicada ao acervo inteiro em 09/10/2026, **70 das 71 recusas em 12 obras** eram do Guilty
Crown: três frases do OP_S2, em 10 episódios, todas pelo mascarador.

| frase | forma | o que acontecia |
|-------|-------|-----------------|
| `that your eyes were given to you to {\c…}acknowledge others,` | cor trocando no meio da frase | tradução **certa** descartada por marcador perdido |
| `N{\3c…}o{\3c…}t{…}i{…}c{…}e` | gradiente de 6 blocos (o `GradienteKaraoke` exige 10) | o modelo recebia letras soltas entre marcadores e pedia contexto em 3 linhas |
| `r{\3c…}e{…}l{…}y` | gradiente de 4 blocos | "Relatório recebido. Início da transmissão." |

### 5. Segundo tiro sem marcador (`TagsNoMeioDaLetra`)

Quando o mascarador falha por **marcador perdido** ou **linhas a mais**, a frase vai ao modelo
**limpa** e as tags do original voltam recolocadas: posição proporcional, encaixada no mesmo tipo
de fronteira que ocupava (tag que abria palavra volta abrindo palavra — a cor nunca troca no meio
de "pa|ra"). Onde o mascarador acerta, nada muda: a tag continua onde o próprio modelo a pôs.

O portão deste tiro é **mais estrito** que o dos outros caminhos — `validarFala` **e**
`validarPar`. Sem o segundo, a invenção ("Relatório recebido…", 4 → 41 caracteres) e o eco
("rely" → "rely") passariam; as duas mutações foram vistas reprovando. Vetos: `\k`, `\N`, desenho.

**Desde 22/12/2026 o verso que só tem a quebra `\N` também ganha o segundo tiro.** Linha sem
nenhuma tag, mas com dois versos (`Paint the morning sky\Nwith the colors we know.`), não entra no
`TextoSemTags` (que exige tag na borda) e cai no mascarador, que transforma o `\N` em marcador. O
modelo o perdia ou escrevia a quebra literal, e o segundo tiro acima veta `\N` — a letra ficava em
inglês. No Ten Little Gall Force, **5 das 8** linhas da música ficaram assim; no Rhea, 26 das 38 têm
essa forma, e cada episódio de The Revolution, 6. Agora,
quando o texto tem só `\N` (sem `{`, sem `\n` nem `\h`) e 2 versos ou mais (`VersosDaLetra.soQuebraDeVerso`),
ele vai ao modelo limpo, os versos voltam pela quebra (`VersosDaLetra.unirResposta` e
`comQuebraNoLugarDaBarra`) e passam pelo mesmo portão estrito (`validarFala` + `validarPar`). O eco do
inglês nos dois versos continua reprovado, e a linha com `\N` **e** cor no meio continua fora do
recorte.

**Desde 22/12/2026 o verso vazio que deixa a letra curta também ganha o segundo tiro.** No Rhea, o
modelo devolveu o marcador da quebra no fim da frase: o marcador não se perdeu, então o mascarador
aceitava, e a legenda ganhava uma linha vazia. Agora a quebra sem texto sai
(`VersosDaLetra.semVersoVazio`) antes da validação; se a letra que sobra está inteira, ela vai com o
aviso; se ficou curta (`suspeitaDeVersoPerdido`), a recusa `Verso vazio na resposta, e sem ele a letra
ficou curta` vai para o segundo tiro, e o aviso final diz `Refeita sem marcador (Verso vazio na
resposta...)`. O marcador no lugar certo continua sem aviso e sem segundo tiro.

### 6. A linha fatiada dentro do romaji não empilha

O fansub partiu "that your eyes…" em **cinco eventos** dentro de **um** romaji de 5,4 s (o efeito
de pulsar). O pareamento de camadas olhava as duas pontas (folga de 0,5 s, F6 de 24/09) e nenhuma
fatia casava — as cinco empilhariam `inglês\Nportuguês` com o romaji já na tela. Agora o evento
**contido** na janela da camada original também conta como o mesmo momento; o que vaza da janela
continua empilhando.

Desde 12/10/2026 o romaji desenhado **só em sílabas**, sem nenhuma linha inteira (encerramento do
86), também conta como original na tela: a tradução inglesa do fansub vira **só português** e o
inglês deixa de empilhar. O empilhamento `inglês\Nportuguês` fica só para quando **não há original
na tela** — sílaba inglesa não chega ao limiar de romaji, então a letra cantada em inglês sem romaji
continua empilhando.

Medido pelo plano de produção sobre o acervo (`MedicaoCamadaOriginalNoInstanteIT`, foto antes ×
depois por identidade do evento): **50 de 14.375** linhas traduzíveis mudam de decisão — todas as
fatias do Guilty Crown, nenhuma outra.

### Resultado no acervo

Guilty Crown regravado em 09/10/2026 (cache e saída com backup conferido): **inglês restante 70 →
0** em 683 linhas de música; diferença para a saída anterior = exatamente as 70 linhas do OP_S2,
mesmos eventos e tempos. Cada frase saiu igual nos 10 episódios:

```
that your eyes were given to you to acknowledge others,  =>  que os seus olhos foram dados a você para reconhecer os outros,
Notice                                                     =>  Notem.
rely                                                       =>  rely\NConfie.   (sem romaji naquele instante: empilha, como desenhado)
```

> **Leitura do resumo:** "LLM" e "cache" contam **linhas**, pela origem da letra. A linha repetida no
> mesmo arquivo, a de outra camada (`[CAMADA]`) e a de outra legenda (`[MESMA LETRA]`) contam como a que
> as originou: LLM, se o modelo traduziu aquela letra nesta execução; cache, se ela já estava lá. LLM + cache + sem tradução dá o
> total de linhas a traduzir. Não é o número de chamadas ao modelo, que é menor: na rodada do Guilty
> Crown foram 99 linhas = 50 originais distintos que foram ao modelo (cada um em dois tiros: 100
> chamadas; são as 50 entradas novas do cache) + 25 repetições no mesmo arquivo + 24
> reaproveitamentos de camada.
>
> **Mudou em 16/12/2026:** antes, toda linha repetida e toda linha de outra camada contava como LLM,
> mesmo quando a letra vinha do cache. Uma execução inteira pelo cache aparecia com milhares de
> "traduzidas". Os manifestos e a telemetria gravados antes dessa data ficaram como estavam: neles,
> `traduzidas` e `reaproveitadasCache` não se comparam com os de depois. A soma dos dois, sim.

---

## Passo 2 — Achatar / Limpar (KFX → linha limpa; o antigo Karaokê Simples)

Converte karaokê KFX de fansub — **milhares de eventos por sílaba/letra/frame** do Kara Templater do Aegisub — em **uma linha limpa por frase, no mesmo tempo do efeito original**. Sem LLM: só reagrupa e limpa. Na tela única, o Passo 2 aponta automaticamente para a saída do Passo 1 (`<entrada>-karaoke-ptbr`) — traduzir e depois achatar entrega romaji + PT limpo, sem a animação que quebra a tradução.

| Classe | Papel |
|--------|-------|
| `ConversorKaraokeUseCase` (`application`, fatia `novoKaraoke`) | Agrupa fragmentos KFX em frases, reconstrói a linha limpa e reescreve o `.ass` |
| `EventoAss` / `LinhaSimplesKaraoke` (`domain`) | Parse dos eventos ASS e a linha reconstruída (início, fim, texto) |
| `ResultadoConversaoKaraoke` (`domain`) | Métricas por arquivo (eventos removidos, linhas criadas, preservados por segurança) |
| `NovoKaraokePersistencia` (`infrastructure`) | Manifesto de auditoria em `logs/novo-karaoke/manifestos/` |
| `NovoKaraokeController` (`presentation`) | Endpoints REST `/api/novo-karaoke/*` — simular fora da fila; o aplicar entra na **mesma fila FIFO** do Passo 1 |

**Garantias do achatamento:** entrada NUNCA alterada (saída em pasta destino obrigatoriamente diferente, comparada pelo **lugar real** do disco — junção ou `subst` para a origem é recusado; vazia cria `legenda-simplificada` ao lado das legendas da obra); diálogo e `Comment:` byte a byte; placas também, **exceto** a tipografia empilhada de verdade (mesmo texto, mesma janela, **mesma posição e mesmo `\clip`**, layers diferentes), que fica só na camada de cima — placa recortada em faixas ou repetida em outro ponto da tela não perde camada; bloco KFX que não reconstrói com confiança é **mantido intacto** (viés de preservação) — e um evento só é removido como parte de um verso quando o texto dele **pertence** ao verso, não por estar na mesma janela; romaji preservado e empilhado ACIMA das outras camadas com `\N`; variantes divergentes da mesma frase deduplicadas por sobreposição + similaridade, em que **nome próprio em comum não conta** (o romaji e a tradução que dividem "Mobile Suits" ficam os dois) e o **romaji original vence o texto pulverizado** ("k i m i n o..."); desenho vetorial (`\p1`) nunca vira letra; legenda que não é UTF-8, ou com `Format:` de eventos fora da ordem padrão, não é convertida (a primeira falha, a segunda sai intacta); o manifesto registra as camadas achatadas e os arquivos que falharam. Correções de 28/10/2026 (auditoria da 4.1).

---

## Endpoints REST

As duas passadas moram na mesma tela e logam no **mesmo console** (os dois canais SSE apontam para `console-traducao-karaoke`).

| Passo | Endpoint | Payload | Canal SSE |
|-------|----------|---------|-----------|
| 1 Traduzir (dry-run) | `POST /api/traducao-karaoke/simular` | `{caminhoOrigem, contextoId}` | `traducao-karaoke` |
| 1 Traduzir (aplicar) | `POST /api/traducao-karaoke/aplicar` | `{caminhoOrigem, contextoId}` | `traducao-karaoke` |
| 2 Achatar (dry-run) | `POST /api/novo-karaoke/simular` | `{caminhoOrigem, caminhoDestino}` | `novo-karaoke` |
| 2 Achatar (aplicar) | `POST /api/novo-karaoke/aplicar` | `{caminhoOrigem, caminhoDestino}` | `novo-karaoke` |

```json
{ "caminhoOrigem": "C:/animes/86/86 Part 1/traducao_ptbr", "contextoId": "eight_six" }
```

O Passo 1 traduz via fila do pipeline (LLM); o Passo 2 roda local (sem LLM). Os dois "simular" rodam fora da fila; os dois "aplicar" entram na **mesma fila FIFO** — achatar não começa enquanto o Passo 1 ainda escreve a saída — e tocam o aviso sonoro ao terminar.

---

## Pontos de atenção

- O módulo vem **antes da [4.2 Correção de Karaokê](etapa-4.2-cura-tags.md)**. A ordem interna é **traduzir (Passo 1) e depois achatar (Passo 2)**: achatar por último remove a animação e deixa a linha legível.
- Estilos rotulados decidem primeiro (`OP - Romaji` preserva, `OP - English` traduz) — a votação por evidência só entra em estilos ambíguos (`Song`, `Insert`).
- Letra 100% em inglês **cantada no original** (ex.: *"One more time, one more chance"*) passa a ser traduzida desde 24/09/2026 (empilhando `inglês\Nportuguês` quando não há original na tela) — salvo as exceções da seção *Inglês cantado na camada original*. Na camada de tradução com estilo rotulado `English`, é traduzida normalmente.

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← 3.3 Revisão de Concordância](etapa-3.3-revisao-concordancia.md) | [4.2 Correção de Karaokê →](etapa-4.2-cura-tags.md) |

<div align="center">

<img src="src/main/resources/static/img/kronos_logo.png" alt="KRONOS CORE Logo" width="160"/>

# KRONOS CORE

### Pipeline Industrial de Processamento & Tradução de Animes
**Tradução de legendas por IA rodando 100% local — sem nuvem, sem custo por token**

---

[![Java](https://img.shields.io/badge/Java-25-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)](https://openjdk.org/projects/jdk/25/)
[![Quarkus](https://img.shields.io/badge/Quarkus-3.37-4695EB?style=for-the-badge&logo=quarkus&logoColor=white)](https://quarkus.io/)
[![Gradle](https://img.shields.io/badge/Gradle-Wrapper-02303A?style=for-the-badge&logo=gradle&logoColor=white)](https://gradle.org/)
[![LM Studio](https://img.shields.io/badge/LLM-LM_Studio_Local-8B5CF6?style=for-the-badge)](https://lmstudio.ai/)
[![MKVToolNix](https://img.shields.io/badge/MKVToolNix-Remux-3B82F6?style=for-the-badge)](https://mkvtoolnix.download/)
[![FFmpeg](https://img.shields.io/badge/FFmpeg-Analysis-007808?style=for-the-badge&logo=ffmpeg&logoColor=white)](https://ffmpeg.org/)

[![Repository](https://img.shields.io/badge/GitHub-carmipa%2Fkronos-181717?style=flat-square&logo=github&logoColor=white)](https://github.com/carmipa/kronos)
[![Autor](https://img.shields.io/badge/Autor-Paulo_André_Carminati-0A66C2?style=flat-square&logo=linkedin&logoColor=white)](https://www.linkedin.com/in/paulo-andr%C3%A9-carminati-47712340/)
[![GitHub](https://img.shields.io/badge/GitHub-carmipa-181717?style=flat-square&logo=github&logoColor=white)](https://github.com/carmipa?tab=repositories)

</div>

---

## O que é o KRONOS CORE?

O **KRONOS CORE** é uma plataforma de automação para **tradução industrial de legendas de anime**, cobrindo o pipeline completo do fã-sub: da mídia crua ao MKV final remuxado. Ele combina:

- 🔍 **Auditoria técnica de mídia** (ffprobe) com classificação de traduzibilidade das legendas (texto vs. bitmap)
- ✂️ **Extração em lote** de faixas de legenda (ASS/SRT/PGS) de MKV/MP4/qualquer contêiner comum, e da legenda de DVD (VobSub) de MKV
- 🖼️ **Leitura de legenda em imagem** (Blu-ray e DVD) com o leitor de texto do Windows — a tela mostra a imagem ao lado de cada fala em dúvida, e quem decide é você
- 🔎 **Análise de Conteúdo de legendas** — 5 regras de auditoria contra anomalias de LLM, efeitos vazados e karaokê danificado, antes e depois da tradução
- 🌐 **Tradução por LLM 100% local** (LM Studio) com cache persistente e lore por anime (**114 obras**, um arquivo SQL por obra)
- 🩹 **Três fluxos de correção/revisão** (LLM, Google Translate, heurística de concordância PT-BR)
- 🧵 **Restauração estrutural de tags ASS** corrompidas por alucinação de IA (Aegisub/Kara Templater)
- 📖 **Revisão de Lore** pós-tradução — nomes, locais e termos de mundo validados contra a lore oficial da obra, com trilha de auditoria por fala
- 🔤 **Troca de fontes legadas** — detecta e substitui fontes TCVN3/VNI de fansubs (que corrompem a acentuação PT-BR na renderização) por fontes Unicode e, depois de traduzir, muda a cor das falas
- 🎵 **Karaokê Simples** — converte karaokê KFX (milhares de eventos por sílaba/frame) em uma linha limpa por frase, no mesmo tempo do efeito original
- 🎤 **Tradução de Karaokê** — romaji/japonês preservado na tela + camada inglesa da letra traduzida para PT-BR via LLM, tolerante a inglês misturado na letra japonesa
- 📺 **Faixa única para TV** — uma legenda a mais, sem efeitos e com um texto por vez, para o televisor que se atrapalha com karaokê e placas
- 📦 **Remuxagem automatizada** com preservação total de qualidade original
- 🧹 **Renomeação em lote de arquivos** — nomes de tracker viram o padrão `Nome - S01E01`, com dry-run e undo
- 📊 **Telemetria em tempo real** (SSE) de todas as etapas do pipeline
- 📚 **Mangás e Novels** — área à parte, para livro: importa novel em japonês ou em inglês (TXT e EPUB), guarda o glossário da série e traduz por capítulo com o mesmo modelo local, com o original ao lado. O texto não sai do computador
- 🌗 **Tema claro e escuro** no painel inteiro e nas páginas de erro

Tudo rodando sobre **Java 25 + Quarkus** com uma SPA própria (HTML/CSS/JS puro, sem framework de frontend), pensado para operação **desktop-first e 100% offline** — a única dependência de rede é opcional (metadados de anime via Jikan/TMDB).

![Painel Inicial do KRONOS CORE](src/main/resources/static/img/screenshots/painel-inicial.webp)

---

## Navegação da Documentação

> Clique em qualquer seção para ir à documentação detalhada.

[![Arquitetura](https://img.shields.io/badge/Docs-Arquitetura-3B82F6?style=flat-square&logo=readthedocs&logoColor=white)](docs/arquitetura.md)
[![Instalação](https://img.shields.io/badge/Docs-Instalação-10B981?style=flat-square&logo=bookstack&logoColor=white)](docs/instalacao.md)
[![API REST](https://img.shields.io/badge/Docs-API_REST-8B5CF6?style=flat-square&logo=swagger&logoColor=white)](docs/ref-api-endpoints.md)
[![Configuração](https://img.shields.io/badge/Docs-Configuração-F59E0B?style=flat-square&logo=gnometerminal&logoColor=white)](docs/ref-configuracao.md)
[![Troubleshooting](https://img.shields.io/badge/Docs-Solução_de_Problemas-F43F5E?style=flat-square&logo=githubactions&logoColor=white)](docs/ref-solucao-problemas.md)
[![Catracas](https://img.shields.io/badge/Docs-Catracas_&_Fronteiras-FB923C?style=flat-square&logo=shieldsdotio&logoColor=white)](docs/catracas-e-fronteiras.md)

A tabela segue a **ordem de execução do pipeline**, e desde 06/08/2026 o **nome do arquivo
carrega a etapa** (`etapa-1.3-troca-tipo-legenda.md`). O número no nome deixou de ser
histórico justamente porque numeração que não acompanha a ordem vira mentira silenciosa.

| Passo | Módulo | Descrição |
|---|--------|-----------|
| — 📐 | [**Arquitetura**](docs/arquitetura.md) | Visão geral, diagramas de componentes e fluxos de dados |
| — 🧬 | [**Esqueleto do Projeto**](docs/ref-esqueleto-projeto.md) | A árvore completa: todo pacote, toda pasta e o nome de **todas as 1.504 classes**. Gerada do disco e conferida por catraca |
| — 🚦 | [**Catracas & Fronteiras**](docs/catracas-e-fronteiras.md) | As **56** guardas executáveis que reprovam o build — como a regra sobrevive à troca de IA |
| — 🚀 | [**Instalação & Configuração**](docs/instalacao.md) | Pré-requisitos, setup local e primeiros passos |
| **1.1** 🔍 | [**Análise de Mídia**](docs/etapa-1.1-analise-midia.md) | Auditoria ffprobe e classificação de traduzibilidade das legendas (texto/bitmap) |
| **1.2** ✂️ | [**Extração de Legendas**](docs/etapa-1.2-extracao-legendas.md) | Extração em lote ASS/SRT/PGS via MKVToolNix/ffmpeg, e da legenda de DVD (VobSub) via MKVToolNix |
| **1.3** 🔤 | [**Troca de Tipo de Legenda**](docs/etapa-1.3-troca-tipo-legenda.md) | Troca fontes legadas (TCVN3/VNI) por Unicode — **antes** de traduzir, para o texto não chegar corrompido ao LLM. **Depois** de traduzir, muda a cor das falas |
| **1.4** 🔎 | [**Análise de Legenda**](docs/etapa-1.4-analise-conteudo.md) | Auditoria de anomalias: efeitos vazados, karaokê danificado, alucinações de LLM |
| **1.5** 🖼️ | [**Ler Legenda em Imagem**](docs/etapa-1.5-legendas-em-imagem.md) | Lê a legenda de Blu-ray (`.sup`) e de DVD (`.idx`/`.sub`), que é imagem, e grava um `.ass`; as falas em dúvida se conferem na tela, com a imagem ao lado |
| **1.6** 📺 | [**Faixa Única para TV**](docs/etapa-1.6-faixa-unica-tv.md) | Cria, da legenda já pronta, a `pt_br_unica`: uma legenda a mais, sem efeitos e com um texto por vez, para o televisor que se atrapalha com karaokê e placas. Usa-se no fim, antes do 5.1 |
| **2.1** 🌐 | [**Tradução Local (LLM)**](docs/etapa-2.1-traducao-llm.md) | Núcleo: LM Studio, cache, proteção de tags, contextos |
| **2.2** ⚡ | [**Tradução sem Lore**](docs/etapa-2.2-traducao-sem-lore.md) | Para o anime recém-baixado: sai em `traducao_ptbr_sem_lore` e diz o que se perde sem lore |
| **2.3** 🗃️ | [**Correção de Cache**](docs/etapa-2.3-correcao-revisao.md) | Os 3 fluxos sobre o **cache** (limpeza de fallback, Google Translate e LLM) e o quadro **Falas sem tradução**, para terminar à mão um episódio parcial |
| **3.1** 🩹 | [**Revisão de Legendas**](docs/etapa-3.1-revisao-legendas.md) | Sobre o `.ass` entregue: traduz o que ficou em inglês com o LLM local. O Google só entra se você escolher a passada dele |
| **3.2** 📖 | [**Revisão de Lore**](docs/etapa-3.2-revisao-lore.md) | Corrige nomes, locais e termos de lore comparando com o original em inglês. **Desde 18/08/2026 ela escreve na legenda** |
| **3.3** 🔤 | [**Revisão de Concordância**](docs/etapa-3.3-revisao-concordancia.md) | Gênero inequívoco em PT-BR, **sem inglês, sem cache e sem LLM**. Nasce em dry-run |
| **4.1** 🎤 | [**Tradução de Karaokê**](docs/etapa-4.1-traducao-karaoke.md) | Passo 1: romaji preservado e letra em inglês traduzida para PT-BR. Passo 2: achata a animação KFX em linhas simples. **O Passo 2 é destrutivo** |
| **4.2** 🧵 | [**Correção de Karaokê**](docs/etapa-4.2-cura-tags.md) | Restauração estrutural de tags ASS/Kara Templater |
| **5.1** 📦 | [**Remuxer**](docs/etapa-5.1-remuxer.md) | Combina vídeo + legenda em MKV final |
| **5.2** 🧹 | [**Renomear Arquivos**](docs/etapa-5.2-renomear-arquivos.md) | Renomeação em lote para o padrão `Nome - S01E01`, com dry-run e undo |
| 🎭 | [**Contextos & Lore**](docs/modulo-contextos-lore.md) | Sistema de lore por anime — **114 obras**, um arquivo SQL por obra (113 aparecem na lista da UI) |
| 📊 | [**Telemetria**](docs/modulo-telemetria.md) | Rastreamento de operações e métricas de JVM em tempo real |
| ⚡ | [**Desempenho do Pipeline**](docs/ref-desempenho.md) | Onde o tempo é gasto, por operação e por elo — medido sobre o acervo real, com caso-controle do relógio |
| 🎬 | [**Metadados de Anime**](docs/modulo-metadados-anime.md) | Integração Jikan/MAL e TMDB para pôster/sinopse na UI |
| 📖 | [**Mangás e Novels**](docs/modulo-novels.md) | Importa uma novel em japonês ou em inglês (TXT ou EPUB) por capítulo, guarda o glossário da série e traduz com o modelo local, só na sua máquina |
| 🗺️ | [**Mapa do Projeto**](docs/modulo-mapa-projeto.md) | Gerador automático do índice de código-fonte |
| 📋 | [**API REST — Referência**](docs/ref-api-endpoints.md) | Todos os endpoints documentados com exemplos |
| ⚙️ | [**Configuração**](docs/ref-configuracao.md) | Referência completa de `application.yml` |
| 🐳 | [**Docker & Contêineres**](docs/ref-docker.md) | O KRONOS completo em contêiner, para uso local, e a [vitrine pública](docs/ref-docker.md#vitrine-pública-vps), em que as telas abrem e nenhuma função roda |
| 🩺 | [**Solução de Problemas**](docs/ref-solucao-problemas.md) | Diagnósticos reais: dessincronismo, cache, legenda em imagem, LM Studio, SSE |
| 🧠 | [**Memória de Decisões da IA**](docs/ref-memoria-decisoes-ia.md) | Registro das decisões de engenharia tomadas com assistência de IA |

> A mesma navegação está disponível **dentro da aplicação**: botão **Ajuda**, na barra do topo, ou o item **Documentação** do menu.

---

## Início Rápido

### Pré-requisitos

| Ferramenta | Versão mínima |
|------------|---------------|
| Java (JDK) | 25 |
| Gradle | Incluído via Wrapper |
| FFmpeg / FFprobe | Qualquer build recente |
| MKVToolNix | Qualquer build recente |
| LM Studio | Com servidor local ativo |
| hunspell com o dicionário `en_US` | Só para a tela 1.5; recomendado nas outras |
| OCR do Windows em inglês | Só para a tela 1.5 (vem com o idioma inglês do Windows) |

> `.\instalar-pre-requisitos.ps1` instala o hunspell e os dicionários. O passo a passo de cada item
> está em [Instalação & Configuração](docs/instalacao.md#pré-requisitos).

### Executar em modo desenvolvimento

```shell
git clone https://github.com/carmipa/kronos.git
cd kronos

./gradlew quarkusDev
```

> O servidor sobe em **`http://127.0.0.1:8099`** e o navegador abre automaticamente. **Atenção:**
> o live reload vale para `.java`, **não** para os estáticos (`index.html`, `.js`, `.css`) — o
> `quarkusDev` serve o que existia no boot. Detalhes e a guarda que autoriza o reinício em
> [Instalação & Configuração](docs/instalacao.md).

### Antes de alterar qualquer coisa

```powershell
.\checar-portao.ps1
```

Endereço único das guardas, com **três estados**: `0` pode trabalhar · `1` defeito real ·
`2` **não deu para conferir**. O `2` existe porque "não verificou" não é aprovação. O script
força `--rerun-tasks` — verde de cache do Gradle é indistinguível de verde de execução.
Detalhes em [Catracas e Fronteiras](docs/catracas-e-fronteiras.md).

---

## Arquitetura em 30 Segundos

```mermaid
graph TD
    SPA["🖥️ SPA — HTML/CSS/JS puro + SSE<br/>25 telas, sem framework"] --> CTRL["🎮 33 controllers REST<br/>endpoints sob /api"]
    CTRL --> SLICES["🧩 24 fatias verticais<br/>uma responsabilidade cada"]
    SLICES --> PEERS["🧱 5 peers importáveis<br/>legenda · cachetraducao · lore<br/>qualidadeTraducao · llm"]
    SLICES --> CORE["⚙️ core<br/>fila · I/O atômico · SSE · fronteira ASS"]
    PEERS --> CORE
    SLICES --> EXT["🌍 LM Studio (GPU)<br/>MKVToolNix · FFmpeg"]
    PEERS --> EXT
    GUARD["🚦 56 guardas executáveis<br/>13 fronteiras + 43 catracas<br/><i>reprovam o build, não avisam</i>"] -.->|congela as arestas| SLICES

    classDef a fill:#1e293b,stroke:#3B82F6,color:#F9FAFB
    classDef b fill:#312e81,stroke:#818CF8,color:#F9FAFB
    classDef c fill:#14532d,stroke:#4ADE80,color:#F9FAFB
    classDef d fill:#0f172a,stroke:#10B981,color:#F9FAFB
    classDef e fill:#1e293b,stroke:#6B7280,color:#F9FAFB
    classDef g fill:#7c2d12,stroke:#FB923C,color:#F9FAFB
    class SPA,CTRL a
    class SLICES b
    class PEERS c
    class EXT d
    class CORE e
    class GUARD g
```

> **123.391 linhas de Java em 790 classes** em `src/main`, cobertas por **6.368 testes** em 693
> classes de teste (02/01/2027: 0 falhas, 82 pulados) — e o teste já pesa mais
> que o código: 158.014 linhas em `src/test`. Os números acima são contados, não
> estimados; se algum divergir do código, é bug de documentação.

> Diagrama completo com fluxo de dados e decisões de arquitetura em [docs/arquitetura.md](docs/arquitetura.md).

---

## Pipeline de Trabalho

A numeração `GRUPO.POSIÇÃO` é a mesma do menu da aplicação, e a cor de cada bloco aqui é a
cor daquele grupo na tela. O número **é** a ordem de execução — não é rótulo decorativo.

```mermaid
graph LR
    A["📼 Vídeo original"]:::midia

    subgraph P["1 · PREPARAÇÃO"]
        direction LR
        P1["1.1 Análise de Mídia"] --> P2["1.2 Extração"] --> P3["1.3 Troca de Tipo de Legenda"] --> P4["1.4 Análise de Legenda"] --> P5["1.5 Ler Legenda em Imagem"]
        P6["1.6 Faixa Única para TV<br/>usada no fim, antes do 5.1"]
    end

    subgraph T["2 · TRADUÇÃO"]
        direction LR
        T1["2.1 Tradução Local"] --> T3["2.3 Correção de Cache"]
        T2["2.2 Tradução sem Lore"] --> T3
    end

    subgraph Q["3 · QUALIDADE"]
        direction LR
        Q1["3.1 Revisão de Legendas"] --> Q2["3.2 Revisão de Lore"] --> Q3["3.3 Revisão de Concordância"]
    end

    subgraph K["4 · KARAOKÊ"]
        direction LR
        K1["4.1 Karaokê<br/>traduz e depois achata ⚠️"] --> K2["4.2 Correção de Karaokê"]
    end

    subgraph F["5 · FINALIZAÇÃO"]
        direction LR
        F1["5.1 Remuxer"] --> F2["5.2 Renomear Arquivos"]
    end

    A --> P1
    P4 -->|legenda em texto| T1
    P5 -->|legenda em imagem| T1
    T3 --> Q1
    Q3 --> K1
    K2 --> F1
    F2 --> Z["🎬 MKV final"]:::midia

    classDef prep fill:#134e4a,stroke:#2DD4BF,color:#F9FAFB
    classDef trad fill:#064e3b,stroke:#34D399,color:#F9FAFB
    classDef qual fill:#4c1d95,stroke:#A78BFA,color:#F9FAFB
    classDef kara fill:#831843,stroke:#F472B6,color:#F9FAFB
    classDef fin fill:#78350f,stroke:#FBBF24,color:#F9FAFB
    classDef midia fill:#1e293b,stroke:#3B82F6,color:#F9FAFB
    class P1,P2,P3,P4,P5 prep
    class T1,T2,T3 trad
    class Q1,Q2,Q3 qual
    class K1,K2 kara
    class F1,F2 fin
```

> **Por que a troca de fonte é `1.3` e não acabamento.** Fonte legada (`.VnTimes` e afins) não é
> problema de aparência: o arquivo guarda bytes que só viram letra quando renderizados com
> aquela fonte. Se isso chega ao LLM, ele traduz mojibake com toda a confiança e o defeito só
> aparece na tela. É pré-requisito da tradução. Estava em `5.1` até 06/08/2026.

**Novels não passam por aqui.** A área **Mangás e Novels** tem o próprio caminho, `N1 Obras` → `N2 Glossário` → `N3 Tradução`, e divide com os animes só a fila e o modelo. Ver [Mangás e Novels](docs/modulo-novels.md).

Cada etapa é **independente e re-executável** — rode só a que precisar, sem repetir o pipeline
inteiro. O `2.2 Tradução sem Lore` é rota alternativa ao `2.1`, para obra ainda sem lore
declarada; escreve em pasta separada e não disputa a saída.

> ⚠️ **Na `4.1 Karaokê`, o Passo 2 vem depois do Passo 1 de propósito.** Ele achata a animação KFX
> e o arquivo gerado não se desfaz, por isso a letra é traduzida antes. Até 21/09/2026 o Passo 2 era
> uma tela separada, a `4.3 Karaokê Simples`.

Detalhes em [Arquitetura — Pipeline Completo](docs/arquitetura.md#diagrama-de-fluxo--pipeline-completo-visão-de-negócio).

---

## Stack Tecnológica

```
Backend:    Java 25 + Quarkus 3.37 (compatibilidade Spring: DI, Web, Config)
Frontend:   HTML/CSS/JS puro (SPA sem build step), Server-Sent Events (SSE)
IA:         LM Studio (OpenAI-compatible local), qualquer modelo GGUF servido nele
Mídia:      FFmpeg/FFprobe (análise), MKVToolNix (extração + remux)
Metadados:  Jikan (MyAnimeList) + TMDB (opcional, com chave de API)
Build:      Gradle com Quarkus Plugin
```

---

## Estrutura do Projeto

```
kronos/
├── src/main/java/org/traducao/projeto/
│   │   ── Fatias funcionais (não importam umas às outras) ──
│   ├── traducao/                ← NÚCLEO da Tradução Local
│   ├── legendasExtracao/        ← Extração ASS/SRT/PGS/VobSub
│   ├── legendasOcr/             ← Lê a legenda em imagem (Blu-ray e DVD) e grava .ass
│   ├── faixaUnica/              ← Gera a legenda pt_br_unica, de um texto por vez, para TV
│   ├── analisadorMidia/         ← Auditoria ffprobe
│   ├── auditorConteudoLegendas/ ← Análise de Conteúdo (anomalias de LLM/efeitos)
│   ├── revisaoConcordancia/     ← Revisão de concordância de gênero PT-BR
│   ├── revisaoLore/             ← Revisão de nomes/termos vs. lore oficial
│   ├── raspagemCorrecao/        ← Correção de cache via Google Translate
│   ├── raspagemRevisao/         ← Revisão de .ass finais (Google/LLM) + concordância
│   ├── correcaoLegendas/        ← Correção estrutural (original como referência)
│   ├── traducaoCorrige/         ← Limpeza de cache (entradas de fallback)
│   ├── trocaTipoLegenda/        ← Troca de fontes legadas por Unicode e da cor das falas
│   ├── novoKaraoke/             ← Passo 2 da 4.1 (KFX → linha limpa)
│   ├── traducaoKaraoke/         ← Tradução de Karaokê (romaji + PT-BR juntos)
│   ├── remuxer/                 ← Combina vídeo + legenda
│   ├── renomearArquivos/        ← Renomeação em lote (S01E01) com undo
│   ├── telemetria/              ← Painel de telemetria + SSE
│   ├── mapaProjeto/             ← Gerador de mapa_projeto.md
│   ├── apiDadosAnime/           ← Metadados (Jikan/TMDB)
│   ├── mcp/                     ← Ferramentas MCP (Model Context Protocol)
│   ├── sistema/                 ← Encerramento gracioso (menu "Sair")
│   ├── vitrine/                 ← Vitrine pública: as telas abrem, toda função é recusada
│   │   ── Peers (importáveis; superfície congelada por ArchUnit) ──
│   ├── legenda/                 ← Modelo + I/O .ass/.srt
│   ├── cachetraducao/           ← Dono único do cache (+ proveniência)
│   ├── lore/                    ← 114 obras em SQL + terminologia canônica (24 classes)
│   ├── qualidadeTraducao/       ← Máscara de tags + validação anti-alucinação
│   ├── llm/                     ← Contrato neutro do LLM (LlmPort)
│   │   ── Infra transversal ──
│   ├── core/                    ← Fila, I/O atômico, kernel web/SSE, fronteira ASS (46 classes)
│   └── config/                  ← Bootstrap (modo WEB vs CLI)
│
├── src/main/resources/static/   ← SPA (HTML/CSS/JS por painel) + img/screenshots
├── src/main/resources/application.yml  ← Configuração principal
├── src/test/                    ← 6.368 testes em 693 classes, incluindo:
│   ├── **/arquitetura/          ←   catracas (Catraca*Test) — padrão perigoso não voltou
│   ├── **/Fronteira*ArchTest    ←   13 fronteiras: quem pode importar quem
│   └── **/medicao/              ←   harnesses de medição sobre o acervo (desligados por padrão)
├── docs/                        ← Esta documentação
└── build.gradle
```

---

## Navegação Interna (dentro do app)

No centro do topo ficam os três botões que trocam de área. O **Início** não tem menu lateral; ele aparece ao entrar numa das outras duas. Telemetria, Ajuda e Sobre também ocupam a tela toda, sem menu lateral.

| Área | O que tem no menu lateral |
|------|---------------------------|
| 🏠 **Início** | Sem menu lateral: situação do sistema e entrada para as áreas |
| 📺 **Animes** | As etapas do pipeline, nos grupos abaixo |
| 📚 **Mangás e Novels** | `Início da Leitura` · `N1 Obras` · `N2 Glossário` · `N3 Tradução` |

No mesmo grupo, no centro da barra, ficam **Telemetria**, **Ajuda**, que abre a Documentação, e **Sobre**: os três servem em qualquer área, inclusive no Início, e não trocam de área. No celular os seis botões ficam em duas linhas.

No canto direito, o botão de lua ou sol troca entre o **tema escuro** e o **tema claro**, e o navegador lembra a escolha. Enquanto há trabalho rodando, o botão da área dona dele diz `rodando`.

Na área Animes, a barra lateral organiza os painéis em **6 grupos acordeão** (recolhíveis, com estado lembrado entre visitas), espelhando a ordem do pipeline. O grupo **Sistema** aparece também em Mangás e Novels:

| Grupo | Cor | Painéis |
|-------|-----|---------|
| 🎬 **Preparação** | teal | `1.1 Análise de Mídia` · `1.2 Extração` · `1.3 Troca de Tipo de Legenda` · `1.4 Análise de Legenda` · `1.5 Ler Legenda em Imagem` · `1.6 Faixa Única para TV` |
| 🌐 **Tradução** | verde | `2.1 Tradução Local` · `2.2 Tradução sem Lore` · `2.3 Correção de Cache` |
| ✅ **Qualidade** | roxo | `3.1 Revisão de Legendas` · `3.2 Revisão de Lore` · `3.3 Revisão de Concordância` |
| 🎤 **Karaokê** | rosa | `4.1 Karaokê` · `4.2 Correção de Karaokê` |
| 📦 **Finalização** | âmbar | `5.1 Remuxer` · `5.2 Renomear Arquivos` |
| ⚙️ **Sistema** | índigo | `Telemetria` · `Mapa do Projeto` · **`Documentação`** · `Sobre` |

A numeração é `GRUPO.POSIÇÃO`, e a primeira casa identifica o bloco — a cor do cartão na tela
inicial repete essa mesma casa. O grupo **Sistema** não tem número de propósito: são telas de
consulta, não passos a executar, e numerá-las sugeriria um "6." que não existe.

> **Por que mudou (05/08/2026).** A numeração anterior era corrida de `1.` a `14.`, com um `4b.`
> — um item que não coube na régua e ganhou uma letra. Pior: conviviam **quatro** numerações
> diferentes no repositório (rótulos do menu, comentários do HTML com números repetidos,
> comentários do CSS e o mapa de títulos do JS), e nenhuma batia com as outras. Hoje a regra é
> cobrada por teste: no grupo de ordem G, o item de posição N começa com `G.N`.

O botão **Ajuda** do topo e o item **Documentação** do menu abrem a mesma tela: ela renderiza esta mesma pasta `docs/` dentro da própria aplicação (incluindo os diagramas Mermaid), sem precisar sair do app ou abrir o GitHub.

![Painel de Documentação dentro do app](src/main/resources/static/img/screenshots/documentacao.webp)

---

<div align="center">

**[⬆ Voltar ao topo](#kronos-core)**

[![Java](https://img.shields.io/badge/Java-25-ED8B00?style=flat-square&logo=openjdk)](https://openjdk.org/)
[![Quarkus](https://img.shields.io/badge/Quarkus-3.37-4695EB?style=flat-square&logo=quarkus)](https://quarkus.io/)
[![LM Studio](https://img.shields.io/badge/LLM-Local-8B5CF6?style=flat-square)](https://lmstudio.ai/)

</div>

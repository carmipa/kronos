# 🩹 Etapa 3.1 — Revisão de Legendas

[← 2.3 Correção de Cache](etapa-2.3-correcao-revisao.md) | [3.2 Revisão de Lore →](etapa-3.2-revisao-lore.md)

---

## O que ela é

A primeira das três telas de **Qualidade**. Ela varre `.ass`/`.ssa` **já traduzidos** e ataca a
**falta de tradução**: falas que ficaram em **inglês** ou idênticas ao original. Concordância só é
corrigida aqui quando a **regra local, gratuita**, resolve sozinha; o resto fica pendente como
`FORA_DO_ESCOPO_DA_TELA` e pertence à [3.3 Revisão de Concordância](etapa-3.3-revisao-concordancia.md).

Diferente da `2.3 Correção de Cache`, que trabalha o **banco de cache**, a 3.1 lê e grava os
**próprios arquivos `.ass`** — é a legenda entregue que muda.

![Painel 3.1 Revisão de Legendas](../src/main/resources/static/img/screenshots/revisao-legendas.webp)

---

## As duas passadas — independentes, e qual você roda

```mermaid
graph TD
    A["📁 Pasta PT-BR (.ass)<br/>é esta que será reescrita"] --> REF{"De onde vem<br/>o inglês?"}
    REF -->|"Ambos (padrão)"| R1["📄 legenda em inglês na mesma pasta<br/>ou na pasta EN informada<br/>+ cache do próprio episódio"]
    REF -->|"Cache (sem EN)"| R2["🗃️ cache/&lt;obra&gt;/&lt;episódio&gt;.cache.json"]

    R1 --> P1
    R2 --> P1

    P1["🧠 PASSADA 1 — Traduzir o que faltou<br/><b>é esta que você roda</b>"] --> LLM["LLM local (conhece a lore)"]
    LLM --> OK1{"resolveu?"}
    OK1 -->|"sim"| DIC["📚 dicionários ajustam a proposta"]
    OK1 -->|"não"| PEND["fala fica PENDENTE<br/>o Google não é chamado"]
    DIC --> PORT{"🚦 portão de qualidade<br/>melhora a legenda?"}
    PORT -->|"não"| DESC["descartada — fala fica pendente"]
    PORT -->|"sim"| GRAVA["💾 backup + grava no .ass"]

    P2["🌐 PASSADA 2 — Só o Google<br/><i>escolha explícita do operador</i>"] --> GOO2["Google Tradutor"]
    GOO2 --> DIC

    classDef entrada fill:#1e3a5f,stroke:#3B82F6,color:#F9FAFB
    classDef motor fill:#4c1d95,stroke:#C4B5FD,color:#F9FAFB,stroke-width:2px
    classDef web fill:#134e4a,stroke:#2DD4BF,color:#F9FAFB
    classDef ok fill:#14532d,stroke:#4ADE80,color:#F9FAFB
    classDef ruim fill:#7f1d1d,stroke:#F87171,color:#F9FAFB
    classDef neutro fill:#1e293b,stroke:#6B7280,color:#F9FAFB
    class A,R1,R2 entrada
    class P1,LLM,P2 motor
    class GOO2,DIC web
    class GRAVA ok
    class DESC,PEND ruim
    class REF,OK1,PORT neutro
```

| passada | motor | quando usar | endpoint |
|---|---|---|---|
| **1 — Traduzir o que faltou** | LLM local + dicionários (**sem Google**) | é a padrão | `POST /api/revisar-legendas-concordancia` |
| **2 — Só o Google** | Google Tradutor isolado | LM Studio fora do ar, ou por escolha explícita | `POST /api/revisar-legendas` |

> Os nomes dos endpoints são **históricos** e não descrevem mais o que cada botão faz. O que manda
> é a tabela acima — ela foi lida do `revisao.js`, não da memória.

**Não há cascata para o Google.** O que o LLM da passada 1 não resolve fica **pendente**; o Google
só roda na passada 2, quando o operador escolhe. Os dois botões são isolados de propósito: o Google
retraduz o inglês inteiro e substituiria o que já estava traduzido numa fala parcial. No Google,
fala com tag inline (`{\i1}…{\i0}`) pode voltar como `TAG_CORROMPIDA` e também fica pendente.

Os dicionários põem acento na proposta, mas não tocam o nome que a fala em inglês usa, nem o plural de
um termo da lore: `Familias`, do DanMachi, não vira `Famílias`. É a mesma regra da [2.1](etapa-2.1-traducao-llm.md).

As correções locais (acento, "é" e "está", parentesco, "graças a Deus", espaço a mais e quebra antes da
pontuação) só mexem no texto que aparece na tela. O que está dentro de `{...}`, marcação ou nota de quem
fez a legenda, volta igual, e a nota do inglês também não serve de prova: em
`Hello.{my father, again}`, "minha mãe" não vira "meu pai".

Fragmento de frase partida **entre eventos** é preservado sem traduzir (`FRAGMENTO_CROSS_EVENTO`):
traduzido isolado, o modelo completaria a frase com conteúdo inventado.

---

## Qual cache ela usa, e em quais falas

A 3.1 leva para a legenda as correções que você fez no cache. Para isso ela precisa do cache do
**próprio episódio**, e a pasta `cache/` guarda todas as obras, mais as letras de música da 4.1, com
nomes iguais ou quase.

Só o modo **Ambos (EN + cache)** leva a correção: quando o cache é mais novo que a legenda, a fala que
mudou nele é trocada, menos a que foi [mudada direto na legenda](#falas-que-você-corrigiu-direto-na-legenda).
O modo **Cache (sem EN)** só restaura a fala que voltou ao inglês; a que está diferente do cache fica como
está, marcada `SEM_REFERÊNCIA_SEGURA`.

**Onde ela procura, nesta ordem:**

1. `cache/<obra>/`, onde a [2.1](etapa-2.1-traducao-llm.md) grava. `<obra>` é a pasta logo acima da
   pasta da legenda (`<obra>/traducao_ptbr/…`); se ali não houver, vale a própria pasta da legenda.
2. A raiz informada na tela, para quem aponta direto para a pasta da obra.
3. O resto da raiz.

Em cada passo, o nome completo vence o nome parecido, e este vence o código de episódio (`S01E02`).
Código de episódio só vale com o mesmo título, sem contar o que está entre colchetes ou parênteses. A
faixa escrita no nome tem de ser a mesma: `X_Track4_PT-BR.ass` nunca usa o cache `X_Track3`. As
subpastas `karaoke/` e `sem_lore/` nunca servem.

**O nome só aponta o candidato; quem confirma é o texto.** O cache é reconhecido quando pelo menos uma
fala em cada cinco é igual na legenda e nele, na mesma posição. No acervo medido, episódios diferentes
tiveram no máximo uma em oito, e o mesmo episódio sempre passou da metade. Depois, cada fala também é
conferida antes de receber a tradução do cache: pelo próprio texto, pela legenda em inglês (mesmo número
de linhas, mesmo tempo e mesmo texto) ou pelas falas vizinhas, quando a mudança foi só a sua correção.

**O que a tela diz quando há dúvida:**

| mensagem | o que aconteceu | o que fazer |
|---|---|---|
| `há mais de um cache que pode ser o deste episódio` | dois ou mais arquivos com nome igualmente parecido, quase sempre cópias em pastas diferentes; a tela cita todos e não usa nenhum | tire da pasta do cache a cópia que sobra; para manter as duas, deixe a legenda em `<obra>/traducao_ptbr/`, com o nome da obra igual ao da pasta certa do cache |
| `o cache achado pelo nome (…) não parece ser o desta legenda` | o nome bate e as falas não; nada dele foi usado | confira se os dois são do mesmo episódio; se forem, e a legenda mudou muito, informe a pasta com a legenda em inglês |
| `N fala(s) corrigida(s) no cache não foram levadas à legenda` | o cache é o certo, mas a legenda ganhou, perdeu ou trocou linhas depois da tradução, e a posição não garante mais a fala | informe a legenda em inglês que deu origem à tradução; se a legenda ganhou ou perdeu linhas, corrija essas falas nela mesma |
| `a legenda em inglês deste episódio não foi encontrada em …` | a pasta em inglês não tem este episódio, ou tem só outra faixa dele, ou tem mais de uma obra com o mesmo código | confira a pasta e o nome do arquivo |
| `[LINHAS DIFERENTES] A legenda em inglês tem N linhas e esta tem M` | as falas foram ligadas pelo tempo; as que não deu para ligar não foram comparadas e contam como pendentes | confira essas falas na própria legenda, ou informe a legenda em inglês com as mesmas linhas |
| `a legenda em inglês (…) não parece ser a deste episódio` | as quantidades de linhas são diferentes e quase nenhuma fala tem o mesmo tempo; ela não foi usada | confira se a pasta em inglês é a desta obra e se os tempos da tradução não foram mudados |

No modo **Ambos**, a revisão segue sem o que está em dúvida. No modo **Cache**, a legenda fica bloqueada
e não muda.

### Falas que você revisou

Desde 16/12/2026, a fala que uma pessoa [revisou no cache](etapa-2.1-traducao-llm.md#falas-que-você-revisou-no-cache) fica como está: nem a regra local, nem o modelo, nem o Google mudam o texto dela. A 3.1 a reconhece pela dupla inglês e português do cache do episódio; marcação, quebra de linha e espaço não contam. Vale nos dois botões e nos dois modos.

```text
[REVISADA] ep05_PT-BR.ass, evento 12: você revisou esta fala, e ela ficou como está. Para conferir: Tradução parece estar em inglês. Tradução: "Take this!". Original: "Take this!".
Falas revisadas por você e mantidas como estão: 1. Para o programa refazer uma delas, apague a tradução dela no cache.
```

- A fala mantida não conta como problema, correção nem pendência; no relatório ela tem linha própria, `MANTIDA_REVISAO`. A revisada em que a tela não vê problema não aparece.
- A limpeza de formato continua valendo para ela: sai o itálico e a chave aberta é fechada.
- Se o cache do episódio falta, não abre ou está em dúvida, o modo Ambos segue sem ele. Nesse caso a tela avisa que as falas revisadas não puderam ser reconhecidas, e elas podem ser corrigidas como as outras. Para não correr esse risco, conserte o cache antes, ou use o modo Cache, que não mexe na legenda quando o cache não serve.

### Falas que você corrigiu direto na legenda

Até 16/12/2026, bastava o cache ser mais novo que a legenda, por causa de uma fala só, para a 3.1 pôr o texto do
cache em todas as que estavam diferentes. As correções que só a legenda tinha se perdiam, e só se achavam na cópia.
Agora ela compara os dois com o registro da última publicação, o mesmo que a
[2.1](etapa-2.1-traducao-llm.md#reexecução-parada-e-causa-das-pendências-auditoria-de-25092026) usa, e as duas
telas decidem igual:

| Desde a última publicação | O que fica na legenda |
|---|---|
| a fala mudou só no cache | a do cache |
| a fala mudou só na legenda, por você ou por uma revisão | a da legenda |
| a fala mudou nos dois | a da legenda, e a tela mostra as duas |
| a fala da legenda voltou ao inglês | a tradução do cache |
| não há registro desta legenda, ou ele não abre | a do cache, com aviso e cópia |

```text
[CACHE] Evento 7: entrou a correção mais nova do cache.
[LEGENDA MANTIDA] ep05_PT-BR.ass: 2 fala(s) mudada(s) direto na legenda, por você ou por uma revisão, ficaram como estão. Eventos: 3, 12.
[CONFLITO] ep05_PT-BR.ass, evento 31: mudou na legenda e no cache; ficou a da legenda. Legenda: "Cuidado!" | Cache: "Atenção!" (a do cache foi revisada por você). Para usar a do cache, copie o texto dela para a legenda.
[ATENÇÃO] ep05_PT-BR.ass: sem registro da última publicação desta legenda. 4 fala(s) vieram do cache; se alguma da legenda era correção sua, ela está em D:/kronos/backups/revisao-legendas/revisao_20261216_101500_123/ep05_PT-BR.ass.
[CACHE EM INGLÊS] Evento 9: o cache ainda não tem tradução desta fala; a legenda ficou com a que já tinha.
```

- **O conflito não se resolve sozinho.** A 3.1 o mostra quando o cache é mais novo que a legenda, e a 2.1, a cada execução. Para ele parar, deixe os dois iguais: copie o do cache para a legenda, ou o da legenda para o cache.
- Itálico e quebra de linha não contam como mudança. O tempo e o estilo que você acertou na legenda continuam os seus.
- Quando a legenda fica igual ao cache, a 3.1 anota o texto no registro. Assim a próxima correção do cache também chega, por esta tela ou pela 2.1. Se a revisada sai em outra pasta, o registro não muda.
- **Legenda copiada de outra pasta:** a comparação é com a publicação que gerou aquela legenda. O que esta revisão anota fica no registro da pasta de agora; o da outra pasta não muda, e as correções feitas lá continuam valendo lá.
- `a legenda está certa, mas não consegui atualizar o registro da última publicação`: nada se perdeu. Na próxima Tradução Local, uma fala que veio do cache pode aparecer como mudada na legenda; se o cache mudar de novo nela, copie o texto para a legenda.

No fim do lote, a tela e o relatório contam as falas trazidas do cache, as mantidas da legenda e as que ainda estão em inglês no cache.

### Tradução do cache que não entra na legenda

Desde 16/12/2026, a tradução do cache que muda o sentido fica fora da legenda, como já ficava na [2.1](etapa-2.1-traducao-llm.md): a que troca um número do original e a que a validação da tradução recusa, como a pergunta que virou afirmação. Vale para a fala que voltou ao inglês e para o cache mais novo que a legenda.

```text
[CACHE/RECUSADA] ep05_PT-BR.ass, evento 12: a tradução do cache não foi levada à legenda. Motivo: identificador numérico alterado pela tradução: original tem [12], tradução tem [21] (sumiu: [12], surgiu: [21]). Tradução: "A sala 21 fica ali.". Original: "Room 12 is over there.". A fala fica como está na legenda e segue para a correção desta tela.
```

- Defeito de forma não barra: a tradução sem um travessão, com outra quebra de linha ou com itálico continua entrando, porque é melhor que o inglês.
- A fala que você revisou entra sempre. Se a tradução recusada estiver certa, marque-a como [revisada no cache](etapa-2.1-traducao-llm.md#falas-que-você-revisou-no-cache) e rode de novo.
- A proposta do modelo e a do Google passam pela mesma conferência de número: `Correção rejeitada: a proposta troca um número do original`. Hora escrita à nossa moda não é troca: "at 2200" pode virar "às 22h".

### Quando a legenda em inglês tem outra quantidade de linhas

Com a mesma quantidade de linhas, a fala 10 da tradução é a fala 10 do inglês. Com uma linha a mais ou a
menos, não é: dali em diante cada fala seria comparada com o inglês da vizinha, e a tradução da vizinha ia
para o arquivo. Por isso, quando as quantidades são diferentes, a 3.1 liga as falas pelo **tempo**:

- Só vale início e fim iguais, e só quando aquele tempo aparece uma vez em cada arquivo. Duas falas ditas
  juntas ficam sem par.
- A fala sem par de tempo ainda pode achar o original no cache, pelo texto em português, desde que aquele
  texto venha de um original só.
- O que sobrar fica com o mesmo texto, conta como pendente e aparece na tela pelo número. Placa, desenho e
  música não entram nessa conta.
- Se menos de uma fala em cada cinco tiver par, a legenda em inglês é tratada como a de outro episódio e
  fica de fora.

---

## O cartão do alvo — a cicatriz que ele carrega

A tela mantém à vista **qual lore está ativa** e **qual pasta será reescrita**:

```
Lore ativa: DanMachi (Geral). Pasta: ainda não informada.
```

O rótulo *"pasta que será reescrita"* é deliberado. Em 06/08/2026 uma tradução apontou para
`legenda-simplificada`, que é pasta de **saída**, e sobrescreveu **17 arquivos limpos**. O código
fez o que foi mandado; a interface é que permitiu mandar.

Desde 19/08/2026 o cartão tem **dono único** (`js/cartaoAlvoAtivo.js`), importado pelas telas 3.1,
3.2, 3.3 e 4.1. Antes, o mesmo cartão existia copiado em três lugares e as cópias **já tinham
divergido**: a da 3.2 interpolava a pasta no `innerHTML`, a da 3.1 usava `textContent`. A versão
compartilhada é a segura — provada com caso-controle no navegador: a pasta
`C:\animes\<b>injecao</b>\pt` sai como **texto**, não como HTML.

A guarda `CatracaCartaoDoAlvoTemDonoUnicoTest` impede a divergência de voltar.

---

## Backup — a primeira cópia da sessão nunca é sobrescrita

Cada execução cria a sua pasta `backups/revisao-legendas/revisao_<yyyyMMdd_HHmmss_SSS>/`, e cada
arquivo tocado ganha cópia ali **antes** da escrita — só quando origem e destino são o **mesmo
arquivo** (gravar em outra pasta não precisa de backup). Dentro da execução, um arquivo escrito de
novo **não** substitui a cópia já feita: a primeira é a que interessa quando algo dá errado.

---

## Quando uma legenda não abre ou não grava

Ela não para o lote. Nada dela é gravado, a tela mostra `[FALHA]` com o arquivo, o motivo e o que fazer, e as
outras seguem. O resumo e o relatório dizem quantos arquivos falharam, e o quadro final não sai como sucesso:
`CONCLUIDO_COM_FALHAS`, em amarelo, quando foram alguns; `FALHOU`, em vermelho, quando foram todos.

## Quando o lote para antes do fim

Obra desconhecida, ou cache de outra obra, encerra o lote: vale para todos os arquivos. O botão **Parar** também.
Nos dois casos o resumo sai, o relatório é gravado com o que já foi feito, e os arquivos que faltaram aparecem pelo
nome:

| Estado | Cor | Quando |
|---|---|---|
| `PARADO_COM_ERRO` | vermelho | a obra errada encerrou o lote; a linha `[ERRO]` diz o arquivo, o motivo e quantos faltam |
| `PARADO` | amarelo | a pessoa parou; conta os arquivos e as falas do episódio em andamento que ninguém olhou |

O que já estava corrigido no episódio em andamento é gravado. Pedido de parada que chega depois da última fala não
muda nada. Na linha de comando, a obra errada termina com erro.

## O que a pasta tem e a 3.1 não revisa

Tradução incompleta (`.parcial`) e `_PT-BR.srt` não são revisados, e a tela, o quadro e o relatório dizem quantos
há ("Fora do alcance"). Isso não é falha e não muda a cor. Pasta só com tradução incompleta sai como `NÃO
VERIFICADO`, com onde terminá-la: na 2.3, em
[Falas sem tradução](etapa-2.3-correcao-revisao.md#falas-sem-tradução-terminar-um-episódio-parcial).

---

Enquanto uma passada roda, os dois botões ficam desligados e a dica diz por quê. Recarregar a página os
religa: a tela não pergunta ao servidor se já há uma revisão em andamento.

---

## Contrato de tags — o que impede a legenda de quebrar

A revisão herda o mesmo contrato da tradução: toda proposta que **perca, duplique, reordene ou
invente** um marcador `[[TAGn]]` é descartada e provoca nova tentativa. Nenhuma versão
estruturalmente divergente é publicada.

As quebras internas `\N` seguem caminho separado: são retiradas antes da chamada ao LLM e
recolocadas **deterministicamente** no limite textual mais equilibrado depois da resposta. Os
termos canônicos são mascarados pela proteção de lore entre as duas etapas e restaurados antes da
validação final.

O detector de idioma analisa o texto **sem os termos já reconhecidos pela lore**. Assim,
`Mont Blanc` (nave do Zeta) não vira "vazamento de francês" por causa de `blanc`, enquanto francês
real (`aura bleu`) continua sendo rejeitado.

---

## Concordância na 3.1 × concordância na 3.3

O detector da 3.1 **acha** suspeita de gênero, mas a tela só a **corrige** pela regra local
(contradição objetiva com o inglês, sem chamar LLM nem Google). O que a regra local não resolve fica
pendente como `FORA_DO_ESCOPO_DA_TELA` — a fala é preservada e o caso é da 3.3:

| | 3.1 Revisão de Legendas | 3.3 Revisão de Concordância |
|---|---|---|
| precisa do inglês | **sim** (ou do cache) | não |
| usa LLM | sim, só para **falta de tradução** | **não** |
| usa lore | sim | não (a obra é só rótulo) |
| concordância | só a regra local gratuita; o resto fica pendente | cadeia de corretores sem modelo |
| custo | minutos por lote | segundos |

Do corretor da 3.1, apenas **dois** tratamentos são PT-only e puderam ser copiados para a 3.3
(`graças ao deus → graças a Deus` e o possessivo de parentesco `minha pai → meu pai`); todo o
resto exige o original em inglês. Essa cópia foi consciente e medida: ganho **zero** nas 332.545
falas do acervo de hoje — estão lá para a tradução de amanhã, e isso fica escrito em vez de virar
promessa.

> **A exceção do `a`**, que a 3.1 já documentava e a 3.3 teve de reaprender: antes de substantivo
> masculino, `a` é **preposição** e está certo (`"Graças a Deus"`). O detector da 3.1 sempre deixou
> o `a` de fora; o corretor da 3.3 nasceu de uma segunda escrita da mesma ideia e **perdeu a
> exceção** — 14 estragos para 1 acerto no acervo, até ser medido. É a divergência que a regra da
> medição prevê: critério que a produção já implementa é **consultado**, nunca reescrito.

---

## Música e karaokê: **veto absoluto**

Música e karaokê, inclusive em inglês (estilo `Song ENG`), pertencem à
[4.1 Karaokê](etapa-4.1-traducao-karaoke.md), que sabe lidar com KFX, camadas e tempo por sílaba.
A 3.1 **não** audita nem reescreve linha de estilo musical ou efeito de karaokê: a letra fica como
está até a 4.1 tratá-la.

Se mesmo assim uma linha de estilo musical sair alterada, o resumo por estilo no console a marca em
vermelho (`esta tela veta música`) e pede para conferir o backup. A guarda
`CatracaEscritaDeFalaVetaMusicaTest` impede nova porta de escrita sem o veto.

---

## Quanto defeito existe hoje

Medido em 19/08/2026 sobre o acervo entregue:

```
detector 3.1 (com inglês de referência) ..... 60 suspeitas em 122.640 falas   (0,05%)
```

Instrumento saturado perto de zero é sinal de que o alvo está pequeno — e é motivo para **medir
antes de ampliar**, não para ampliar as famílias de correção.

---

## Por dentro — como a suspeita nasce antes de gastar o modelo

`AuditorProblemasLegendaService` agrega **três fontes de suspeita**, todas regex, **antes** de
decidir se vale acionar o LLM:

1. `ValidadorTraducaoService` — resíduo em inglês / alucinação
2. `DetectorTraducaoIdenticaService` — fala idêntica ao original (não traduzida)
3. `DetectorConcordanciaService` — erro de gênero PT-BR: cruza pronomes do original
   (`he/she/him/her`) com artigos, substantivos, particípios e pronomes da tradução, procurando
   incompatibilidade (o inglês usa `"her"`, a tradução diz `"dele"`)

```mermaid
sequenceDiagram
    participant UC as RevisarLegendasUseCase
    participant Aud as AuditorProblemasLegendaService
    participant Det as DetectorConcordanciaService
    participant LLM as LlmPort

    UC->>Aud: auditar(original, traducao)
    Aud->>Aud: ValidadorTraducaoService (resíduo EN?)
    Aud->>Aud: DetectorTraducaoIdenticaService (não traduzida?)
    Aud->>Det: analisar(original, traducao)
    Aud-->>UC: lista de problemas detectados

    alt há suspeita
        UC->>UC: regra local (sem custo) — se resolver, grava
        alt falta de tradução
            UC->>LLM: corrigirTraducao / revisarConcordancia (texto mascarado)
            LLM-->>UC: proposta
            UC->>UC: dicionários + portão de qualidade
        else concordância ou estilo
            UC->>UC: pendente FORA_DO_ESCOPO_DA_TELA (3.3)
        end
    else sem suspeita
        UC->>UC: mantém a fala como está
    end
```

Só falta de tradução com suspeita real vira chamada ao modelo — é o que mantém o custo baixo.

### Texto entre chaves que o inglês não tem

`{texto}` sem `\` ou `=` na frente é nota, e nota não aparece na tela. A 3.1 não a põe na tela: ela pode
ser de quem fez a legenda ou sua. Antes, qualquer nota diferente da do inglês virava texto:
`Bom dia.{rever}` saía com "rever" na segunda linha.

| o que está entre chaves | o que acontece |
|---|---|
| nota igual à do inglês | fica, sem aviso |
| nota do inglês em que o programa mexeu no acento (`{so much}` → `{só much}`) | volta a ser a do inglês |
| outra coisa | fica, e sai um `[AVISO]` com o texto: pode ser um pedaço da fala que o modelo prendeu ali, e só você sabe |

Sem o inglês da fala não há com o que comparar, e a nota fica sem aviso.

### O catálogo de lore que a revisão usa

Uma auditoria dos 50 `.ass` ingleses do Zeta ampliou o catálogo operacional com nomes
**efetivamente usados nos diálogos**: `Dogosse Gier`, `Rosammy`, `Haro`, `Shinta`, `Qum`,
`Green Noa`, `Green Oasis`, `Von Braun City`, `Bosnia`, `Sudori`, `Baund Doc` e o elenco secundário
recorrente.

Dos aliases curtos, só `Four` é protegido sozinho (são 188 usos do nome no Zeta, contra 3 de
`Side Four`); `Fa` e `Bright` não são protegidos isoladamente, porque o casamento ignora caixa — as
formas completas (`Four Murasame`, `Fa Yuiry`, `Bright Noa`) continuam protegidas, e `Fala`/`Fá`
→ `Fa` e `Brilhante` → `Bright` são restaurados pelo mapa de terminologia. Esse mapa é o mesmo
(uma tabela por obra) que a [3.2](etapa-3.2-revisao-lore.md) também lê, e restaura variantes
realmente observadas — `Dogosse Giar → Dogosse Gier`, `Quem → Qum`, `Mancack → Manack`,
`Ramus → Ramsus` — sempre **só quando o inglês original contém o canônico correspondente**.

---

## Contrato REST

| Endpoint | Payload | Canal SSE |
|----------|---------|-----------|
| `POST /api/revisar-legendas-concordancia` | `{entrada, saida?, contextoId, modoReferencia, caminhoCache?}` | `revisao` |
| `POST /api/revisar-legendas` | `{entrada, saida?, contextoId, modoReferencia, caminhoCache?}` | `revisao` |

`entrada` é a pasta PT-BR (**obrigatória**, é a que será reescrita). `saida` é a pasta dos `.ass`
em **inglês** (nome histórico do campo). `modoReferencia` é `AMBOS` (padrão) ou `CACHE`; no modo
`CACHE`, `caminhoCache` aponta a pasta de cache, e pasta inexistente ou sem nenhum `.cache.json`
devolve **HTTP 400**. `contextoId` desconhecido também devolve **HTTP 400**. Indisponibilidade do
LLM aparece no console SSE **sem derrubar a fila**. Cache que existe e não abre aparece como
`[CACHE ILEGÍVEL]`, com linha, coluna e motivo: no modo `CACHE` aquela legenda fica bloqueada, e no
modo `AMBOS` ela é revisada só com a legenda inglesa, sem as correções que estavam no cache. O mesmo
vale para cache em dúvida (ver [Qual cache ela usa](#qual-cache-ela-usa-e-em-quais-falas)).

---

## Guardas que protegem esta tela

| guarda | o que impede |
|---|---|
| `CatracaCartaoDoAlvoTemDonoUnicoTest` | o cartão do alvo divergir entre as telas |
| `CacheCertoNaRevisaoTest` | a legenda receber fala de outra obra, das letras de música ou da linha vizinha |
| `FalaRevisadaNaRevisaoDeLegendasTest` | a fala revisada por uma pessoa ser trocada pela regra, pelo modelo ou pelo Google |
| `LegendaMandaNaRevisaoTest` | o cache mais novo desfazer a correção feita direto na legenda, ou o conflito passar sem aviso |
| `AsDuasTelasDecidemIgualTest` | a 2.1 desfazer o que a 3.1 manteve, ou o contrário, também com a legenda copiada de outra pasta |
| `TraducaoRecusadaNaoVaiParaALegendaTest` | a tradução que a 2.1 recusaria, ou com o número trocado, ir do cache para a legenda |
| `ArquivoComFalhaNaoParaOLoteTest` | uma legenda quebrada deixar as outras sem revisão, o lote com falha ou parado sair como sucesso, e a parada perder o resumo e o relatório do que já foi feito |
| `CatracaBotoesDesligadosNaRevisaoTest` | um segundo clique pôr outra passada na fila no meio da primeira |
| `LegendaComOutraQuantidadeDeLinhasTest` | a fala ser comparada com o inglês da vizinha quando as duas legendas têm quantidades diferentes de linhas |
| `CatracaEscritaDeFalaVetaMusicaTest` | escrita em fala de estilo musical (música é da 4.1) |
| `CatracaTokenDeControleEmTodaPortaLlmTest` | token de template do modelo vazar para a legenda |
| `CatracaBordaAssincronaConfereCaminhoTest` | a borda dizer "iniciada" para pasta inexistente |
| `CatracaAvisoSonoroNasTelasLongasTest` | o lote terminar em silêncio, ou o som de fim tocar sem a tela ter visto a fila livre |

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← 2.3 Correção de Cache](etapa-2.3-correcao-revisao.md) | [3.2 Revisão de Lore →](etapa-3.2-revisao-lore.md) |

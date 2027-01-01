# 📖 Módulo: Mangás e Novels

[← Metadados de Anime](modulo-metadados-anime.md) | [Mapa do Projeto →](modulo-mapa-projeto.md)

---

## Para que serve

A área **Mangás e Novels** cuida de livro, não de legenda. Ela tem botão próprio no topo da página e menu próprio na lateral; o menu dos animes não aparece nela.

Hoje ela faz três coisas:

| Tela | O que faz |
|------|-----------|
| **N1 Obras** | Traz uma novel em japonês ou em inglês (TXT ou EPUB) para dentro do KRONOS, separada em capítulos. No japonês, a furigana é preservada |
| **N2 Glossário** | Guarda, por série, como cada nome e cada termo do original fica em português |
| **N3 Tradução** | Traduz os capítulos escolhidos com o modelo local e mostra o resultado ao lado do original |

Editar e aprovar parágrafos, gerar o EPUB em português e mangá (texto dentro de imagem) ainda não existem.

> **O livro é seu e fica na sua máquina.** O texto vai para a pasta `acervo-novels/`, que está fora do Git, e quem o traduz é o modelo que roda no seu computador. A área não grava telemetria, não envia nada para a internet, não tem função de compartilhar e é recusada inteira na [vitrine pública](ref-docker.md#vitrine-pública-vps). O log guarda o motivo de uma recusa, nunca o título nem um trecho.

![Início da área Mangás e Novels](../src/main/resources/static/img/screenshots/novels-inicio.webp)

> As imagens desta página usam um texto curto escrito para o exemplo, com respostas combinadas. Nenhum livro de terceiro aparece aqui.

---

## Pacote e classes principais

Fatia `novels` (`org.traducao.projeto.novels`), no mesmo desenho das outras ([Arquitetura](arquitetura.md)):

| Classe | Papel |
|--------|-------|
| `ExaminarLivroUseCase` (`application`) | Lê o arquivo e devolve a divisão sugerida em capítulos. **Não grava nada**; devolve o SHA-256 do que foi lido |
| `ImportarObraUseCase` (`application`) | Relê o arquivo, confere que ele é o mesmo do exame e guarda o volume com os capítulos que a pessoa conferiu |
| `EstanteUseCase` (`application`) | A estante, a retirada de um volume e o glossário da série, com a versão que impede uma aba de apagar o trabalho da outra |
| `TraduzirNovelUseCase` (`application`) | A rodada: um parágrafo por vez, gravado assim que fica pronto |
| `RodadaDeNovel` (`application`) | Sabe se há tradução na fila ou rodando. No máximo uma por vez |
| `AndamentoDaTraducaoUseCase` (`application`) | Conta o estado de cada capítulo e monta a leitura lado a lado. Só lê |
| `DivisorDeCapitulos`, `Paragrafo`, `Capitulo`, `Obra`, `Estante`, `Glossario`, `Termo`, `NomeDePasta` (`domain`) | O livro, a divisão e o glossário, sem framework |
| `IdiomaDeOrigem` (`domain`) | Japonês ou inglês, descoberto no texto do livro. É ele que escolhe as regras e as conferências |
| `PromptDeNovel` (`domain/traducao`) | O pedido ao modelo: regras do idioma, nomes do parágrafo e contexto |
| `AvaliadorDeTraducao`, `NumerosDoTexto`, `NumerosDoIngles`, `SentidoDoIngles`, `TermosDoTexto` (`domain/traducao`) | Decidem se a resposta serve e o que a pessoa deve conferir |
| `CapituloEmTraducao` (`domain/traducao`) | O estado de cada parágrafo, calculado na hora e nunca gravado |
| `Acabamento` (`domain/traducao`) | Travessão, aspas e o resto da pontuação |
| `LeitorTxt`, `LeitorEpub`, `ZipDoLivro`, `XmlSeguro` (`infrastructure`) | Leem o arquivo de fora sem confiar no que ele diz: limites de tamanho, caminho que não sai do livro, entidade externa desligada |
| `AcervoEmJson` (`infrastructure`) | Dono da pasta `acervo-novels/` |
| `TradutorLocal`, `ConferenciaDasLegendas`, `GrafiasOficiaisLore` (`infrastructure`) | Ligam a fatia ao modelo, às suspeitas de texto que as legendas também usam e às grafias da lore, que ela apenas lê |
| `NovelsController`, `TraducaoDeNovelController` (`presentation/web`) | As [rotas `/api/novels`](#endpoints-rest) |

A fatia não usa a lore ativa nem o prompt dos animes. O pedido ao modelo vai marcado como **reservado**, e por isso o texto do livro não aparece no log nem quando o modelo falha. As guardas `FronteiraNovelsArchTest` e `CatracaAcervoDeNovelsForaDoGitTest` reprovam o build se ela passar a usar a telemetria ou se o acervo sair do `.gitignore` ([Catracas e Fronteiras](catracas-e-fronteiras.md)).

---

## Fluxo de execução

**Importar (N1).** O exame não grava. A importação relê o arquivo e recusa se ele mudou.

```mermaid
sequenceDiagram
    actor Op as Operador
    participant UI as N1 Obras
    participant API as NovelsController
    participant UC as Casos de uso
    participant AC as acervo-novels/

    Op->>UI: Escolhe o TXT ou o EPUB
    UI->>API: POST /api/novels/examinar
    API->>UC: ExaminarLivroUseCase
    UC-->>UI: Capítulos sugeridos + SHA-256 (nada gravado)
    Op->>UI: Confere títulos e divisão, dá nome à série e ao volume
    UI->>API: POST /api/novels/importar
    API->>UC: ImportarObraUseCase relê e compara o SHA-256
    UC->>AC: Monta em .montagem, relê, compara e só então põe na estante
    AC-->>UI: Volume na estante
```

**Traduzir (N3).** A rodada entra na fila única do KRONOS, a mesma dos animes.

```mermaid
sequenceDiagram
    actor Op as Operador
    participant UI as N3 Tradução
    participant API as TraducaoDeNovelController
    participant UC as TraduzirNovelUseCase
    participant LLM as LM Studio
    participant AC as acervo-novels/

    Op->>UI: Marca os capítulos e clica em Traduzir
    UI->>API: POST /api/novels/traducao/iniciar
    API->>UC: Entra na fila
    loop cada parágrafo que falta
        UC->>LLM: Regras + nomes do parágrafo + trechos anteriores
        LLM-->>UC: Resposta
        UC->>UC: Avalia: serve, serve com aviso ou não serve
        Note over UC,LLM: Até três tentativas
        UC->>AC: Grava o parágrafo
        UC-->>UI: Andamento (SSE novels-traducao)
    end
    UC-->>UI: Quantos ficaram prontos e quantos pendentes
```

### Os estados de um parágrafo

```mermaid
stateDiagram-v2
    [*] --> Falta
    Falta --> Vale: resposta sem aviso
    Falta --> ComAviso: resposta com aviso
    Falta --> Pendente: nenhuma tentativa serviu
    Pendente --> Vale: traduzir de novo
    Vale --> OutraVersao: mudou o modelo, uma regra ou um nome
    ComAviso --> OutraVersao: mudou o modelo, uma regra ou um nome
    OutraVersao --> Vale: você confirma o refazer
    state "Traduzido" as Vale
    state "Traduzido, com aviso" as ComAviso
    state "De outra versão" as OutraVersao
```

O estado é calculado quando a tela abre. Guardado, ele mentiria assim que o glossário mudasse.

---

## Importar um volume

1. **Escolha o arquivo** e clique em **Examinar o livro**. Nada é gravado.
2. **Se a tela mostrar duas amostras do texto**, escolha a que dá para ler. Isso acontece com TXT antigo, quando a codificação (UTF-8 ou Shift_JIS) é duvidosa.
3. **Confira o idioma e os capítulos.** A tela diz em que idioma o texto está. Mude o título, junte uma parte à anterior, divida uma parte no parágrafo certo ou deixe de fora o que não é história (capa, índice, propaganda).
4. **Preencha a série e o título do volume** e importe. Volumes da mesma série usam o mesmo glossário; `Hathaway` e `hathaway` são a mesma série.

![N1 Obras: a divisão sugerida, para conferir antes de importar](../src/main/resources/static/img/screenshots/novels-obras.webp)

### Como os capítulos são achados

- **EPUB:** pelo índice do próprio livro.
- **TXT:** pela linha que é só título, como `第三章 出撃`, `プロローグ`, `あとがき`, `Chapter 3` ou `Prologue`. `第三章が終わった。` é narração e não corta. Linha só com número vale apenas se o livro não tem nenhum título escrito e os números seguem em ordem a partir de 1.
- **Nada reconhecido:** o livro vem como uma parte só, e você divide.

### O idioma do livro

O KRONOS lê o texto inteiro e reconhece **japonês** ou **inglês**. A etiqueta de idioma do EPUB não conta, porque costuma vir errada. Um livro em inglês que cita palavras em japonês continua sendo em inglês.

O idioma fica guardado no volume e escolhe as regras que o modelo recebe e o que se confere na resposta. Volume importado antes de isso existir é tratado como japonês. Se a mesma série tiver volumes nos dois idiomas, o glossário dela serve aos dois: escreva uma linha para cada forma do nome.

### O que se conserva do texto

- Cada linha com texto do TXT, ou cada bloco do EPUB, é um **parágrafo**.
- A **furigana** (a leitura escrita ao lado do kanji) fica guardada junto do parágrafo. No TXT ela vem como `漢字《かんじ》`; no EPUB, na marca `<ruby>`.
- As anotações de diagramação `［＃…］` do TXT saem, e a tela diz quantas saíram. A que descreve uma letra rara, com `※` antes, fica.
- Nos arquivos da Aozora Bunko, a legenda de símbolos do começo sai, e a ficha do fim (edição, quem digitou, quem revisou) vira uma parte separada, **Créditos do arquivo**, que você pode deixar de fora.
- Letra que o EPUB traz como imagem vira `〓`, para a falta ficar à vista.

### O que é recusado

| Situação | O que a tela diz |
|----------|------------------|
| TXT acima de 20 MB, vazio ou em UTF-16 | O motivo e, no UTF-16, como salvar em UTF-8 |
| EPUB protegido contra cópia | Que o arquivo está protegido. O KRONOS não tira proteção |
| Livro em outro idioma | Que o KRONOS traduz novels do japonês e do inglês. O exame mostra o livro, mas a importação não aceita |
| O mesmo arquivo já importado | Em que série e volume ele está |
| O arquivo mudou depois de examinado | Que é preciso examinar de novo |

---

## Tirar um volume da estante

O volume vai para `acervo-novels/.removidas/`, com a data no nome da pasta. **Nada é apagado.** Para trazer de volta, mova a pasta para dentro da série.

---

## Glossário da série

Cada linha tem o termo como está no livro, a forma em português e o tipo: pessoa, máquina, facção, lugar, patente ou termo geral. Pessoa tem também o gênero, que o português precisa e o original muitas vezes não diz.

![N2 Glossário: o original, a forma em português, o tipo e o gênero](../src/main/resources/static/img/screenshots/novels-glossario.webp)

- **Trazer nomes** copia as grafias oficiais que o KRONOS já usa numa obra de anime, como *Mobile Suit Gundam Hathaway*. Só o português vem preenchido: a forma do original é com você. A lore da obra não é alterada.
- **Original repetido** é recusado, e a tela diz em quais linhas.
- **Linha em branco** não é salva.
- **Duas abas abertas:** quem salva por último é avisado de que o glossário mudou. O que você digitou continua na tela, e um botão descarta isso e carrega o salvo. Nada é trocado em silêncio.
- O glossário anterior fica em `glossario.anterior.json`, na mesma pasta.

---

## Traduzir

Abra o LM Studio com o modelo carregado e entre na **N3 Tradução**. O botão **Traduzir ou ler**, na estante, leva direto ao volume.

1. **Marque os capítulos.** A tela já vem com o primeiro que falta marcado. Traduza um, leia e só então siga com o resto.
2. **Clique em Traduzir.** Cada parágrafo vai ao modelo com os termos do glossário que aparecem nele e os três parágrafos anteriores já traduzidos.
3. **Leia ao lado do original.** O filtro **Mostrar só o que pede conferência** deixa na tela os pendentes, os avisos e os de outra versão.

Cada parágrafo é gravado assim que fica pronto. Se você parar, fechar o KRONOS ou o modelo cair, traduzir de novo continua de onde parou.

A tradução de novel entra na mesma fila dos animes, porque as duas usam o mesmo modelo. O botão **Parar** daqui para só a novel.

![N3 Tradução: o original com furigana ao lado da tradução, um aviso e um pendente](../src/main/resources/static/img/screenshots/novels-traducao.webp)

### O que o KRONOS confere

Ninguém precisa saber o idioma do livro para achar estes problemas:

| Resultado | Quando acontece |
|-----------|-----------------|
| **Pendente** (não serve; o motivo aparece) | O modelo não respondeu, parou no meio, recusou o pedido, devolveu o original sem traduzir, deixou japonês (mesmo escrito com as nossas letras, como *Minato ni fune ga kimashita*) ou palavra de outro idioma, comentou o pedido, repetiu o parágrafo anterior ou não usou a grafia do glossário |
| **Aviso** (serve; confira) | Número que não aparece, pergunta ou negação que sumiu, tamanho estranho, frases a menos, asterisco a mais, trecho repetido de um parágrafo anterior, narração dentro das aspas da fala, aspas de fala que sumiram ou, em livro em inglês, parágrafo igual ao original que pode ser só um nome |

O modelo tem até três chances por parágrafo antes de ele ficar pendente. **Aviso não é erro:** a regra compara sinais do texto, não o sentido. Uma tradução sem aviso ainda pode estar errada.

Em livro em inglês, o modelo às vezes escreve a tradução e, na linha seguinte, outra versão dela ou uma nota. O KRONOS fica com a primeira quando ela tem todas as frases do original e o tamanho mais próximo do dele. O console diz em quais parágrafos isso aconteceu. Se não der para ter certeza, as linhas são juntadas e o parágrafo ganha um aviso. No japonês, as linhas são sempre juntadas, com aviso.

### Quando a tradução fica velha

Trocou o modelo, mudou no glossário um nome que aparece no parágrafo ou atualizou o KRONOS para uma versão com outras regras de tradução? A tela conta quantos são **de outra versão** e pergunta o que fazer. Refazer só acontece quando você confirma, e a versão de antes é copiada para `traducao/anteriores/`.

Se a tradução nova for recusada, a antiga continua no lugar, e o fim da rodada diz quantas ficaram e por quê.

### Fala e pontuação

Parágrafo que é uma fala inteira (`「…」`) sai com travessão. Fala no meio da narração sai entre aspas curvas. Aspas que o modelo põe em volta de um parágrafo só de narração são tiradas. O resto da pontuação japonesa vira a nossa.

No inglês vale o mesmo: parágrafo que é uma fala inteira (`“…”`) sai com travessão. Alguns EPUBs abrem a fala com a aspa virada (`”`); o KRONOS entende e não deixa isso passar para a tradução.

---

## Onde fica cada coisa

```text
acervo-novels/
├── <série>/
│   ├── serie.json                  ← o nome da série como você escreveu
│   ├── glossario.json              ← os termos da série
│   ├── glossario.anterior.json     ← o glossário de antes do último salvar
│   └── <volume>/
│       ├── obra.json               ← título, arquivo de origem e lista de capítulos
│       ├── capitulos/001.json …    ← os parágrafos, com a furigana
│       └── traducao/
│           ├── 001.json …          ← a tradução, com o motivo de cada pendência e os avisos
│           └── anteriores/         ← cópia de antes de refazer, com a data no nome
├── .montagem/                      ← volume sendo importado; sobra de queda é limpa na próxima importação
└── .removidas/                     ← o que você tirou da estante
```

O volume é montado em `.montagem`, relido, comparado e só então aparece na estante. Se a luz cair no meio, não fica volume pela metade.

No [Docker](ref-docker.md) a pasta é montada do computador, como o `cache/`, e fica fora da imagem.

A pasta mora na raiz do KRONOS ([`kronos.dir.base`](ref-configuracao.md)). **Faça cópia dela:** como está fora do Git, ela só existe neste computador.

---

---

## Especificações

| O quê | Valor |
|-------|-------|
| Formatos | `.txt` em UTF-8 ou Shift_JIS; `.epub` sem proteção contra cópia |
| Tamanho do TXT | até 20 MB |
| Tamanho do EPUB, já aberto | até 100 MB no total, 20 MB por arquivo de dentro e 20.000 arquivos |
| Nome da série, título do volume e do capítulo | até 200 letras |
| Glossário | até 5.000 termos por série, cada nome com até 100 letras |
| Contexto que acompanha cada pedido | até 3 parágrafos anteriores já traduzidos, somando no máximo 1.200 letras |
| Parágrafo muito comprido | vai ao modelo em pedaços de até 600 letras no japonês e 1.000 no inglês, e volta como um só |
| Tentativas | até 3 por pedaço, com temperaturas 0,3, 0,15 e 0,6. Resposta com aviso ganha mais uma tentativa e fica a que tiver menos avisos. Pedido que o modelo recusou não é repetido |
| Aviso de tamanho | japonês: menos de 1 ou mais de 6 letras em português para cada letra do original, em parágrafo de 15 letras ou mais. Inglês: menos de 0,6 ou mais de 2, em parágrafo de 40 letras ou mais |
| Trabalhos ao mesmo tempo | uma tradução de novel por vez, na fila única do KRONOS |
| Internet | nenhuma. O modelo é o do LM Studio, neste computador |

Estes limites estão no código, e não no `application.yml`. O endereço do modelo é o mesmo das legendas ([Configuração](ref-configuracao.md)).

---

## O que a tela mostra

| Onde | O que aparece |
|------|---------------|
| **N1**, depois do exame | Capítulos com título, quantidade de parágrafos e começo do texto; quantas anotações de diagramação saíram e quantas letras vieram como imagem |
| **N1**, estante | As séries, os volumes e os botões **Traduzir ou ler** e **Tirar da estante**. Ficha que não abre vira aviso, e os outros volumes continuam na tela |
| **N3**, lista de capítulos | Quantos parágrafos estão traduzidos, pendentes, com aviso e de outra versão |
| **N3**, console | Capítulo, contagem e **motivo** de cada pendência. Nunca o título nem um trecho do livro |
| **N3**, fim do capítulo no console | `Letras em português para cada letra do original`: o valor do meio, o menor e o maior. Um valor muito fora do comum aponta trecho faltando ou sobrando |
| **Topo da página** | O botão **Mangás e Novels** diz `rodando` enquanto a tradução anda, mesmo em outra tela |

---

## Endpoints REST

Todas as rotas começam com `/api/novels` e respondem na hora; só a tradução entra na fila. O detalhe de cada uma está em [API REST — Mangás e Novels](ref-api-endpoints.md#mangás-e-novels-apinovels).

| Grupo | Rotas |
|-------|-------|
| Obras | `GET /obras` · `POST /examinar` · `POST /importar` · `POST /remover` |
| Glossário | `GET /glossario` · `POST /glossario` · `GET /grafias` · `GET /grafias/nomes` |
| Tradução | `GET /traducao/modelo` · `GET /traducao/volume` · `GET /traducao/capitulo` · `POST /traducao/iniciar` · `GET /traducao/rodada` · `POST /traducao/parar` |

O andamento chega pelo canal SSE `novels-traducao`.

---

## Problemas comuns

| Sintoma | O que fazer |
|---------|-------------|
| A tela mostra duas amostras do texto | Escolha a que dá para ler. O arquivo é antigo e não diz a própria codificação |
| `O EPUB não tem texto, só imagens.` | O livro é digitalizado. O KRONOS ainda não lê texto dentro de imagem |
| O livro veio como uma parte só | Os títulos não foram reconhecidos. Divida nos parágrafos certos antes de importar |
| Muitos parágrafos pendentes com o mesmo motivo | Leia o motivo. Se for a grafia de um nome, confira o glossário; nos outros casos, teste um modelo que leia melhor o idioma do livro |
| `O modelo carregado agora é outro` | O LM Studio trocou de modelo no meio. Volte ao escolhido ou comece uma rodada nova |

A lista completa, com causa e solução, está em [Solução de Problemas](ref-solucao-problemas.md#mangás-e-novels).

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← Metadados de Anime](modulo-metadados-anime.md) | [Mapa do Projeto →](modulo-mapa-projeto.md) |

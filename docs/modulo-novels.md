# 📖 Módulo: Mangás e Novels

[← Metadados de Anime](modulo-metadados-anime.md) | [Mapa do Projeto →](modulo-mapa-projeto.md)

---

## Para que serve

A área **Mangás e Novels** cuida de livro, não de legenda. Ela tem botão próprio no topo da página e menu próprio na lateral; o menu dos animes não aparece nela.

Hoje ela faz três coisas:

| Tela | O que faz |
|------|-----------|
| **N1 Obras** | Traz uma novel em japonês (TXT ou EPUB) para dentro do KRONOS, separada em capítulos, com a furigana preservada |
| **N2 Glossário** | Guarda, por série, como cada nome e cada termo japonês fica em português |
| **N3 Tradução** | Traduz os capítulos escolhidos com o modelo local e mostra o resultado ao lado do japonês |

Editar e aprovar parágrafos, gerar o EPUB em português e mangá (texto dentro de imagem) ainda não existem.

> **O livro é seu e fica na sua máquina.** O texto vai para a pasta `acervo-novels/`, que está fora do Git, e quem o traduz é o modelo que roda no seu computador. A área não grava telemetria, não envia nada para a internet, não tem função de compartilhar e é recusada inteira na [vitrine pública](ref-docker.md#vitrine-pública-vps). O log guarda o motivo de uma recusa, nunca o título nem um trecho.

---

## Importar um volume

1. **Escolha o arquivo** e clique em **Examinar o livro**. Nada é gravado.
2. **Se a tela mostrar duas amostras do texto**, escolha a que dá para ler. Isso acontece com TXT antigo, quando a codificação (UTF-8 ou Shift_JIS) é duvidosa.
3. **Confira os capítulos.** Mude o título, junte uma parte à anterior, divida uma parte no parágrafo certo ou deixe de fora o que não é história (capa, índice, propaganda).
4. **Preencha a série e o título do volume** e importe. Volumes da mesma série usam o mesmo glossário; `Hathaway` e `hathaway` são a mesma série.

### Como os capítulos são achados

- **EPUB:** pelo índice do próprio livro.
- **TXT:** pela linha que é só título, como `第三章 出撃`, `プロローグ` ou `あとがき`. `第三章が終わった。` é narração e não corta. Linha só com número vale apenas se o livro não tem nenhum título escrito e os números seguem em ordem a partir de 1.
- **Nada reconhecido:** o livro vem como uma parte só, e você divide.

### O que se conserva do texto

- Cada linha com texto do TXT, ou cada bloco do EPUB, é um **parágrafo**.
- A **furigana** (a leitura escrita ao lado do kanji) fica guardada junto do parágrafo. No TXT ela vem como `漢字《かんじ》`; no EPUB, na marca `<ruby>`.
- As anotações de diagramação `［＃…］` do TXT saem, e a tela diz quantas saíram. A que descreve uma letra rara, com `※` antes, fica.
- Letra que o EPUB traz como imagem vira `〓`, para a falta ficar à vista.

### O que é recusado

| Situação | O que a tela diz |
|----------|------------------|
| TXT acima de 20 MB, vazio ou em UTF-16 | O motivo e, no UTF-16, como salvar em UTF-8 |
| EPUB protegido contra cópia | Que o arquivo está protegido. O KRONOS não tira proteção |
| O mesmo arquivo já importado | Em que série e volume ele está |
| O arquivo mudou depois de examinado | Que é preciso examinar de novo |

---

## Tirar um volume da estante

O volume vai para `acervo-novels/.removidas/`, com a data no nome da pasta. **Nada é apagado.** Para trazer de volta, mova a pasta para dentro da série.

---

## Glossário da série

Cada linha tem o termo em japonês, a forma em português e o tipo: pessoa, máquina, facção, lugar, patente ou termo geral. Pessoa tem também o gênero, que o português precisa e o japonês quase nunca diz.

- **Trazer nomes** copia as grafias oficiais que o KRONOS já usa numa obra de anime, como *Mobile Suit Gundam Hathaway*. Só o português vem preenchido: a escrita japonesa é com você. A lore da obra não é alterada.
- **Japonês repetido** é recusado, e a tela diz em quais linhas.
- **Linha em branco** não é salva.
- **Duas abas abertas:** quem salva por último é avisado de que o glossário mudou. O que você digitou continua na tela, e um botão descarta isso e carrega o salvo. Nada é trocado em silêncio.
- O glossário anterior fica em `glossario.anterior.json`, na mesma pasta.

---

## Traduzir

Abra o LM Studio com o modelo carregado e entre na **N3 Tradução**. O botão **Traduzir ou ler**, na estante, leva direto ao volume.

1. **Marque os capítulos.** A tela já vem com o primeiro que falta marcado. Traduza um, leia e só então siga com o resto.
2. **Clique em Traduzir.** Cada parágrafo vai ao modelo com os termos do glossário que aparecem nele e os três parágrafos anteriores já traduzidos.
3. **Leia ao lado do japonês.** O filtro **Mostrar só o que pede conferência** deixa na tela os pendentes, os avisos e os de outra versão.

Cada parágrafo é gravado assim que fica pronto. Se você parar, fechar o KRONOS ou o modelo cair, traduzir de novo continua de onde parou.

A tradução de novel entra na mesma fila dos animes, porque as duas usam o mesmo modelo. O botão **Parar** daqui para só a novel.

### O que o KRONOS confere

Ninguém precisa saber japonês para achar estes problemas:

| Resultado | Quando acontece |
|-----------|-----------------|
| **Pendente** (não serve; o motivo aparece) | O modelo não respondeu, parou no meio, recusou o pedido, devolveu o japonês, deixou japonês ou palavra de outro idioma, comentou o pedido, repetiu o parágrafo anterior ou não usou a grafia do glossário |
| **Aviso** (serve; confira) | Número que não aparece, pergunta ou negação que sumiu, tamanho estranho, frases a menos, asterisco a mais |

O modelo tem até três chances por parágrafo antes de ele ficar pendente. **Aviso não é erro:** a regra compara sinais do texto, não o sentido. Uma tradução sem aviso ainda pode estar errada.

### Quando a tradução fica velha

Trocou o modelo ou mudou no glossário um nome que aparece no parágrafo? A tela conta quantos são **de outra versão** e pergunta o que fazer. Refazer só acontece quando você confirma, e a versão de antes é copiada para `traducao/anteriores/`.

Se a tradução nova for recusada, a antiga continua no lugar, e o fim da rodada diz quantas ficaram e por quê.

### Fala e pontuação

Parágrafo que é uma fala inteira (`「…」`) sai com travessão. Fala no meio da narração sai entre aspas curvas. O resto da pontuação japonesa vira a nossa.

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

## Arquitetura

Fatia `novels`, no mesmo desenho das outras ([Arquitetura](arquitetura.md)):

| Camada | O que tem |
|--------|-----------|
| `domain` | `Paragrafo`, `Capitulo`, `Obra`, `Estante`, `Glossario`, `Termo`, `DivisorDeCapitulos`, `NomeDePasta` |
| `domain/traducao` | `CapituloEmTraducao`, `TraducaoDoCapitulo`, `PromptDeNovel`, `AvaliadorDeTraducao`, `Acabamento` |
| `domain/ports` | `AcervoPort`, `LeitorDeLivroPort`, `GrafiasOficiaisPort`, `TradutorPort`, `ConferenciaPort` |
| `application` | `ExaminarLivroUseCase`, `ImportarObraUseCase`, `EstanteUseCase`, `TraduzirNovelUseCase`, `AndamentoDaTraducaoUseCase`, `RodadaDeNovel` |
| `infrastructure` | `AcervoEmJson`, `LeitorTxt`, `LeitorEpub`, `GrafiasOficiaisLore`, `TradutorLocal`, `ConferenciaDasLegendas` |
| `presentation/web` | `NovelsController` e `TraducaoDeNovelController`: [rotas `/api/novels`](ref-api-endpoints.md) |

A fatia conversa com o `core`, com o catálogo da `lore`, que ela apenas lê, com o `llm`, que fala com o modelo, e com a `qualidadeTraducao`, de onde vêm as suspeitas de texto que as legendas também usam. Ela não usa a lore ativa nem o prompt dos animes. O pedido ao modelo vai marcado como **reservado**, e por isso o texto do livro não aparece no log nem quando o modelo falha. As guardas `FronteiraNovelsArchTest` e `CatracaAcervoDeNovelsForaDoGitTest` reprovam o build se ela passar a usar a telemetria ou se o acervo sair do `.gitignore` ([Catracas e Fronteiras](catracas-e-fronteiras.md)).

---

[← Metadados de Anime](modulo-metadados-anime.md) | [Mapa do Projeto →](modulo-mapa-projeto.md)

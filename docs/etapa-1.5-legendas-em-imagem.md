# 🖼️ Módulo: Ler Legenda em Imagem

[← Análise de Legenda](etapa-1.4-analise-conteudo.md) | [Faixa Única para TV →](etapa-1.6-faixa-unica-tv.md)

---

## Para que serve

Painel **"1.5 Ler Legenda em Imagem"** (grupo **Preparação**). A legenda de Blu-ray (`.sup`) e a de DVD (`.idx` com o `.sub` ao lado) não têm texto: cada fala é uma **imagem**, e imagem não se traduz. Esta tela lê as imagens e grava uma legenda `.ass` com texto, pronta para a [2.1 Tradução Local](etapa-2.1-traducao-llm.md).

Leitura de imagem erra: um `I` vira `l`, um nome sai com uma letra trocada. Por isso a tela tem duas partes: **converter**, que o KRONOS faz sozinho, e **conferir**, em que você olha só as falas em que ele ficou em dúvida, com a imagem ao lado do texto.

![Painel Ler Legenda em Imagem](../src/main/resources/static/img/screenshots/legendas-em-imagem.webp)

---

## Como usar

1. **Tire a legenda do vídeo**, se ela ainda estiver dentro dele: [1.2 Extração](etapa-1.2-extracao-legendas.md), formato PGS no Blu-ray e VobSub no DVD. A de DVD são dois arquivos, `.idx` e `.sub`: deixe os dois na mesma pasta, com o mesmo nome.
2. **Escolha a obra e a pasta.** Os nomes da obra deixam de ser dúvida. "Sem obra" também funciona, mas mais palavras ficam para você conferir. A pasta onde gravar já vem com a mesma das imagens.
3. **Marque "As falas do alto da tela são letra de música"** só se for esse o caso na sua legenda. Elas saem com o estilo de música.
4. **Clique em Procurar legendas.** Nada é gravado: a tela lista cada arquivo e diz o que vai acontecer com ele.
5. **Marque o que quer e clique em Converter.** O andamento aparece no console da tela. No fim toca o aviso sonoro e a lista se atualiza.
6. **Clique em Revisar** no arquivo que ficou com falas para conferir, decida e **salve**. Quando não falta nenhuma, a legenda perde o `.parcial` do nome e pode ir para a 2.1.

### O que cada situação da lista quer dizer

| Situação | O que é | O que dá para fazer |
|----------|---------|---------------------|
| **Ainda não convertida** | Não há legenda deste arquivo na pasta onde gravar | Já vem marcada para converter |
| **Pronta** | Convertida e sem dúvida | Abrir para procurar uma fala, ou marcar para converter de novo |
| **Convertida, com N falas para conferir** | Existe `nome.parcial.ass`, que a 2.1 não aceita | Revisar, ou marcar para converter de novo |
| **Mudada fora do KRONOS** | Alguém editou a legenda em outro programa | Nada aqui, para não apagar esse trabalho. Termine no mesmo programa e tire o `.parcial` do nome |
| **Não dá para converter** | Nome repetido ou com um final reservado | A frase do arquivo diz o que renomear |

Converter de novo troca a legenda e guarda uma cópia da anterior.

---

## Conferir as falas

Cada cartão mostra a **imagem**, o **texto lido**, **por que há dúvida** e o que falta. A legenda não vai para o tradutor da página.

- **Está certo** confirma o texto como está. Mudar o texto já conta como decisão.
- **Não é fala** tira da legenda um desenho, um logotipo ou um risco lido como texto. Antes de salvar, **Desfazer** traz a fala de volta. Depois de salvar ela sai de vez, mesmo se você converter de novo; mais abaixo está como recuperar.
- **Fim da fala** aparece quando o arquivo não diz direito a hora de a fala sair da tela. Escreva hora, minuto, segundo e centésimo: `0:01:03,50`. Quem mudou só o texto ainda precisa confirmar o tempo.
- **Voltar ao texto lido** desfaz tudo o que foi feito naquela fala. **Desfazer** volta um passo de cada vez, inclusive uma troca em 40 falas.

### Palavras desconhecidas

Uma palavra que se repete se decide **uma vez**:

- **Está certa em todas** confirma as falas em que essa era a única dúvida. Fala com outra dúvida continua na lista.
- **Trocar em todas por...** troca a palavra **inteira**, escrita exatamente assim: trocar `Zor` não mexe em `Zorvath`, e muda `Zor's`.

O KRONOS nunca sugere a palavra certa: ele mostra a dúvida, e quem decide é você.

### Lida duas vezes

Cada imagem é lida duas vezes, a segunda num tamanho menor. Quando os dois textos não batem, a fala fica em dúvida com o motivo **lida de novo em outro tamanho**. O segundo texto não aparece na tela e nunca entra na legenda: ele só diz que vale comparar a imagem com o texto letra por letra. Diferença só de espaço, de pontuação miúda, entre `I`, `l` e `1` ou entre maiúscula e minúscula de mesmo desenho (`o` e `O`) não vira dúvida, porque o leitor a faz mesmo quando acerta.

Ler duas vezes custa tempo: num DVD de 1.213 imagens, no notebook de teste, o leitor levou 15 segundos em vez de 7. Nesse DVD, que não entrou no acerto desta regra, a segunda leitura pôs dúvida em 5 falas que nada mais apontava, e uma delas estava errada. Quando as duas leituras erram igual, ela não avisa: confira os nomes da obra mesmo sem dúvida.

### Nomes aceitos por se repetirem

Palavra desconhecida que aparece muitas vezes costuma ser um nome, e o KRONOS a aceita sem perguntar. Só que um nome **lido errado sempre do mesmo jeito** também se repete. Abra essa lista uma vez por legenda: se um nome parecer estranho, **Ver as falas** mostra onde ele está, e ali mesmo dá para trocar em todas.

**Procurar fala com...** acha qualquer fala da legenda, inclusive nas que não têm dúvida e na legenda já pronta. A busca mostra até 200 falas e diz quantas ficaram de fora.

### Pelo teclado

Tudo se alcança com <kbd>Tab</kbd>. No texto de uma fala, <kbd>Ctrl</kbd>+<kbd>Enter</kbd> confirma e vai para a próxima sem decisão.

---

## Seu trabalho não se perde

| O que aconteceu | O que a tela faz |
|-----------------|------------------|
| Fechou ou recarregou a página sem salvar | O navegador avisa antes. O que foi decidido fica num rascunho **neste navegador** e volta quando a legenda é aberta de novo |
| Abriu outra legenda no meio | Pergunta antes; o rascunho da primeira continua guardado |
| A legenda mudou no disco enquanto você revisava | Não salva por cima. **Abrir de novo** traz as decisões das falas que continuam iguais e lista as outras, com o que você tinha escrito |
| Mandou converter de novo um arquivo com decisões sem salvar | Pergunta antes |
| O KRONOS caiu ao salvar | As decisões continuam na tela e no rascunho |
| Converteu de novo uma legenda já revisada | As correções salvas ficam presas à imagem de cada fala e voltam sozinhas |

O rascunho só é apagado depois que o KRONOS confirma que salvou, ou quando você clica em **Descartar decisões**.

### Salvou "Não é fala" por engano

A tela não traz de volta uma fala que já saiu da legenda. Para recuperá-la:

1. Em `backups/legendas-ocr`, abra a pasta `correcoes_` com a data e a hora em que você salvou o engano.
2. Copie o `correcoes.json` dela para `cache/legendas-ocr`, por cima do que está lá. Se foi a primeira vez que você salvou, não há essa pasta: tire o `correcoes.json` de `cache/legendas-ocr`.
3. Converta o arquivo de novo.

A fala volta. O que você decidiu daquele salvar em diante, em qualquer legenda, precisa ser decidido outra vez quando ela for convertida de novo.

---

## Onde está no código

| Parte | Papel |
|-------|-------|
| `static/legendasOcr/legendasOcr.js` | Formulário, lista de arquivos, conversão |
| `static/legendasOcr/revisaoOcr.js` | Cartões, palavras, busca, salvar |
| `static/legendasOcr/decisoesOcr.js` | O que foi decidido, desfazer e troca de palavra inteira, sem tocar na página |
| `static/legendasOcr/rascunhoOcr.js` | Rascunho no navegador |
| `LegendasOcrController` (`legendasOcr/presentation/web`) | As quatro rotas; só a conversão entra na fila |
| `ExaminarPastaUseCase` (`legendasOcr/application`) | A situação de cada arquivo da pasta, sem gravar nada |
| `ConverterPastaUseCase` e `ConversorDeLegendaEmImagem` | Conversão da pasta e de cada arquivo |
| `RevisarLegendaUseCase` | Abre as falas com a imagem de cada uma e grava o que foi decidido |
| `infrastructure/pgs`, `infrastructure/vobsub`, `infrastructure/windows` | Leitura do Blu-ray, do DVD e o leitor de texto do Windows |

```mermaid
flowchart LR
    A["🖼️ .sup ou .idx + .sub"] --> C["⚙️ Converter"]
    C -->|"sem dúvida"| P["📄 nome.ass"]
    C -->|"com dúvida"| D["📄 nome.parcial.ass"]
    D --> R["👁️ Conferir na tela"]
    R -->|"falta conferir"| D
    R -->|"tudo decidido"| P
    P --> T["🌐 2.1 Tradução"]

    classDef entrada fill:#0c4a6e,stroke:#38BDF8,color:#F9FAFB
    classDef meio fill:#312e81,stroke:#818CF8,color:#F9FAFB
    classDef saida fill:#14532d,stroke:#4ADE80,color:#F9FAFB
    class A entrada
    class C,D,R meio
    class P,T saida
```

---

## Endpoints REST

| Endpoint | Corpo | Retorno |
|----------|-------|---------|
| `POST /api/legendas-ocr/examinar` | `{entrada, saida, contexto}` | A lista de arquivos, com a situação de cada um. Não grava nada |
| `POST /api/legendas-ocr/converter` | `{entrada, saida, contexto, topoEhMusica, arquivos}` | Entra na fila. Canal SSE `ocr` |
| `POST /api/legendas-ocr/revisao/abrir` | `{entrada, saida, contexto, arquivo, busca}` | As falas com dúvida, ou as da busca, com a imagem de cada uma |
| `POST /api/legendas-ocr/revisao/salvar` | `{entrada, saida, contexto, arquivo, versao, correcoes}` | Quantas faltam e se a legenda ficou pronta. `409` se ela mudou no disco |

`contexto` vazio quer dizer "sem obra". Os campos de cada resposta estão na [Referência de API](ref-api-endpoints.md).

---

## Pontos de atenção

- **Só legenda em inglês**, e só no Windows: a leitura usa o leitor de texto do próprio Windows, com o idioma inglês instalado (Configurações > Hora e idioma > Idioma e região). Nada vai para a internet. Faltando isso, a tela diz o motivo e não oferece o botão de converter. É o caso do [contêiner](ref-docker.md), que é Linux: converta no KRONOS que roda direto no Windows.
- **O hunspell com o dicionário de inglês (`en_US`) também é obrigatório** aqui: é ele que aponta a palavra lida errado. Como instalar os dois está em [Instalação](instalacao.md#pré-requisitos).
- **A legenda sai em dois lugares só: embaixo ou no alto, sempre no centro.** Quem decide é a linha de cima do desenho: se ela começa acima da metade da tela, a fala vai para o alto. Um letreiro no meio ou no canto da tela muda de lugar. No DVD, um letreiro e uma fala que aparecem juntos vêm num desenho só e saem como uma fala só, no lugar do de cima; no Blu-ray eles vêm separados e saem como duas falas.
- **As pastas de dentro não entram.** Se houver uma pasta por temporada, escolha uma de cada vez.
- **O rascunho é do navegador.** Em outro navegador ou outra máquina ele não aparece: salve antes de trocar.
- **"Não achei a imagem desta fala"**: a correção entra na legenda, mas não volta sozinha se o arquivo for convertido de novo.
- **Onde as coisas ficam:** as correções salvas, as cópias de segurança e os registros estão listados em [Configuração](ref-configuracao.md#o-que-a-tela-15-grava). As mensagens de erro, com o que fazer em cada uma, em [Solução de Problemas](ref-solucao-problemas.md#a-legenda-em-imagem-não-converte).

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← Análise de Legenda](etapa-1.4-analise-conteudo.md) | [Faixa Única para TV →](etapa-1.6-faixa-unica-tv.md) |

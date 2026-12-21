# ✂️ Módulo: Extração de Legendas

[← Análise de Mídia](etapa-1.1-analise-midia.md) | [Troca de Tipo de Legenda →](etapa-1.3-troca-tipo-legenda.md)

---

## Para que serve

Extrai a faixa de legenda embutida de um vídeo para um arquivo independente (`.ass`, `.srt`, `.sup` ou o par `.idx` + `.sub`), no formato solicitado pelo operador, para que ela possa ser traduzida e depois remuxada de volta. A legenda de Blu-ray (`.sup`) e a de DVD (`.idx` + `.sub`) são imagem: antes da tradução passam pela 1.5, "Ler Legenda em Imagem", e o quadro final lembra disso. Suporta lote (varredura recursiva de pasta) e dois motores conforme o contêiner do vídeo.

![Painel de Extração de Legendas](../src/main/resources/static/img/screenshots/extracao.webp)

---

## Pacote e classes principais

| Classe | Papel |
|--------|-------|
| `ExtrairLegendaUseCase` (`application`) | Orquestra: varre vídeos, identifica faixas, seleciona a estratégia certa por formato, chama o adapter de extração |
| `FormatoLegenda` (`domain`) — enum `ASS` / `PGS` / `SRT` / `VOBSUB` | Formato solicitado; cada um mapeia para uma extensão de saída (`.ass`, `.sup`, `.srt`, `.idx` com o `.sub` ao lado) |
| `ExtratorAssStrategy`, `ExtratorPgsStrategy`, `ExtratorSrtStrategy`, `ExtratorVobSubStrategy` (`application/strategy`) | Uma estratégia por formato — cada uma filtra as faixas candidatas **estritamente pelo próprio codec**, sem fallback cruzado entre formatos |
| `MkvToolNixAdapter` (`infrastructure/adapters`) | Para contêineres `.mkv`/`.webm` — usa `mkvmerge --identify` + `mkvextract` |
| `FfmpegAdapter` (`infrastructure/adapters`) | Para os demais contêineres (`.mp4`, `.m4v`, `.mov`, `.avi`, `.ts`, `.m2ts`, `.flv`, `.wmv`) — usa `ffprobe` + `ffmpeg -map`. Não grava VobSub: o vídeo é recusado com o pedido de juntá-lo num MKV |
| `ParVobSub` (`application`) | Os dois arquivos da legenda de DVD: chegam juntos à pasta de saída, ou nenhum chega |
| `ValidadorSaidaExtracao` (`application`) | Confere a legenda recém-extraída antes de ela ganhar o nome final; na VobSub, os dois arquivos |
| `FaixaDeLetreiro` (`application/strategy`) | Regra única, usada pelas quatro estratégias: tira da disputa a faixa reduzida (letreiros, músicas, comentário) e, havendo inglesa completa, deixa só as inglesas. A escolha final de PGS e VobSub também é uma só, e mora aqui |
| `ConferenciaDeFalas` (`application`) | Compara as falas da legenda (na VobSub, as imagens) com o número que o vídeo declara para a faixa |
| `FechamentoExtracaoRenderer` (`presentation/ui`) | O quadro final do lote, na tela e no terminal |
| `TextoDaFaixa` (`application`) | As frases do console sobre as faixas: qual saiu, o que conferir nela e o que o vídeo tem quando falta o formato pedido |
| `FormatoLegendaInvalidoException` (`domain/exceptions`) | Lançada quando o formato solicitado é vazio/inválido — o endpoint responde `400` em vez de silenciosamente assumir ASS |

---

## Como o motor escolhe a faixa certa

Cada estratégia filtra as faixas do vídeo **apenas pelo codec compatível com o formato pedido** — não existe fallback que troque de formato silenciosamente (ex.: pedir ASS e receber PGS). Se nenhuma faixa do formato pedido existir no vídeo, ele é contabilizado como **"sem legenda"** no relatório final, e o console diz o que o vídeo tem, para trocar o formato: `[SEM FAIXA SRT] ep.mkv: este vídeo tem 2 faixas ASS (inglês) e 1 faixa PGS (japonês). Escolha outro formato.` Legenda de **texto** num formato que a extração ainda não grava (`mov_text` do MP4, WebVTT) também aparece aí, com esse aviso.

```mermaid
graph TD
    A["Vídeo + Formato solicitado (ASS/SRT/PGS/VOBSUB)"] --> B["Identifica todas as faixas<br/>(mkvmerge --identify / ffprobe)"]
    B --> C{"Alguma faixa bate<br/>com o codec do formato pedido?"}
    C -->|Não| D["Marca 'sem legenda'<br/>para esse formato — NÃO tenta outro formato"]
    C -->|Sim, 1 faixa| E["Extrai essa faixa"]
    C -->|Sim, várias faixas| F["Heurística de seleção<br/>(ver abaixo)"]
```

### Heurística quando há múltiplas faixas do mesmo formato

Antes de tudo, nos quatro formatos, duas regras reduzem a disputa (`FaixaDeLetreiro`), sempre pelo que a faixa declara, nunca pelo tamanho ou pela posição:

1. **Sai a reduzida**: flag `forced`, comentário, ou nome com `sign`, `song`, `forced`, `letreiro` ou `s&s`. "Full Signs & Songs" é reduzida, porque o "full" fala dos letreiros; "Full Subtitles + Songs" e "Dialogue, Signs & Songs" são completas com as músicas junto. Se todas forem reduzidas, elas voltam à disputa.
2. **Fica só a inglesa**, se houver: idioma `eng`, `en` ou `en-US`, ou o nome, quando a faixa não informa idioma. A tradução parte do inglês. Se o inglês só existe na reduzida, sai a completa em outra língua, porque a reduzida não tem o diálogo.

Entre as que sobram:

| Formato | Critério de seleção |
|---------|----------------------|
| **ASS** | 1) Palavras-chave no nome da faixa (`dialogue`, `full`, `complete`, `legendado`, `gcs8`, `english`); 2) senão, a **última** candidata da lista |
| **PGS / SRT / VobSub** | Faixa marcada `default` ou idioma `por`/`eng`; senão, a **primeira** candidata |

> Essa heurística escolhe a faixa certa *dentro do formato correto* — mas não é uma verificação de conteúdo real. Se o relatório de [Análise de Mídia](etapa-1.1-analise-midia.md) mostrar múltiplas faixas ASS com títulos ambíguos, vale conferir manualmente qual foi extraída.

O console diz o idioma, o nome e o número da faixa que saiu, o mesmo número que a Análise de Mídia mostra. Quando ela não é a completa em inglês, vem um aviso: `[ATENÇÃO] ep.mkv: não há legenda completa em inglês em ASS; saiu a faixa em francês "FR Complets".` Quem quer a faixa em português de um MKV já publicado, que também traz a inglesa, não a obtém mais por aqui: use a legenda da pasta de traduções, ou extraia a faixa no próprio MKVToolNix.

---

## O que a varredura pula

- **Pastas de trabalho `_kronos_*`** abaixo da entrada (cópias e backups gerados pelo próprio sistema). A própria pasta de entrada pode se chamar `_kronos_*` e é percorrida.
- **MKVs publicados pelo remux (`*_PTBR.mkv`)** quando a mesma pasta também tem os originais: a saída do remux não é legenda de origem. O console mostra `[IGNORADOS]` com a contagem, e o banner final traz a linha "MKVs publicados ignorados".
- Pasta que **só** tem MKVs publicados continua extraindo deles.
- **Subpasta que o sistema não deixa abrir**, como a `System Volume Information` na raiz de um disco. O console diz o nome dela, e o resto segue.
- O caso de uso processaria sempre um arquivo escolhido diretamente, mas a rota web (e a CLI) só aceitam **pasta** — para extrair de um `_PTBR.mkv` específico, ele precisa estar numa pasta sem os originais.

---

## Fluxo de execução

```mermaid
sequenceDiagram
    actor Op as Operador
    participant UI as Painel Extração
    participant API as ExtracaoLegendaController
    participant UC as ExtrairLegendaUseCase
    participant STR as ExtratorXxxStrategy
    participant AD as MkvToolNixAdapter / FfmpegAdapter

    Op->>UI: Pasta de vídeos + formato (ASS/SRT/PGS/VOBSUB)
    UI->>API: POST /api/extrair {entrada, saida, formato}
    API->>API: FormatoLegenda.fromString(formato) e pasta existente — 400 se inválido
    API-->>UI: 200 "Extração iniciada" (job assíncrono)
    loop Para cada vídeo encontrado (recursivo)
        UC->>AD: identificarFaixas(video)
        AD-->>UC: lista de faixas com codec/idioma/título
        UC->>STR: selecionarMelhorFaixa(faixas)
        STR-->>UC: faixa escolhida (ou vazio)
        alt Faixa encontrada, mas o destino já existe
            UC->>UC: [JÁ EXISTE] — nada é gravado, nunca sobrescreve
        else Faixa encontrada
            UC->>AD: extrairTrilha(video, trackId, arquivo temporário)
            AD-->>UC: temporário gravado (.part; na VobSub, o par em _kronos_extraindo)
            UC->>UC: valida (existe, não vazio, formato) e move para o nome final
        else Nenhuma faixa do formato
            UC->>UC: registrarSemLegenda()
        end
    end
    UC-->>API: RelatorioExtracao (detectados, extraídos, sem legenda, falhas)
    API->>UI: tabela por vídeo + banner final no console
```

O banner final (`FechamentoExtracaoRenderer`, o mesmo na tela e no terminal) diz o desfecho real, e as linhas dele somam os vídeos analisados: extraídas, já existentes, sem faixa, falhas e tempo esgotado:

| Banner | Quando |
|--------|--------|
| `[SUCESSO]` | Houve extração, sem falha, sem timeout e sem legenda a conferir |
| `[ATENÇÃO] ... COM FALHA` | Houve extração, mas algum vídeo falhou ou estourou o tempo |
| `[ATENÇÃO] ... COM LEGENDA A CONFERIR` | Tudo saiu, mas alguma legenda não é a completa em inglês ou tem menos falas do que o vídeo declara |
| `[JÁ EXTRAÍDAS]` | Todas as legendas já estavam na pasta; nada foi regravado |
| `[PARADO]` | O operador interrompeu; o que já foi extraído fica e aparece como `[JÁ EXISTE]` na próxima execução |
| `[AVISO]` | Nenhum arquivo de vídeo suportado foi encontrado |
| `[ALERTA]` | Havia vídeos, mas nenhuma legenda do formato pedido foi extraída |

A sugestão de legenda queimada na imagem (hardsub) só aparece para vídeo sem faixa de legenda nenhuma.

`[CONFIRA] ep_Track3.ass tem 2.534 falas e o vídeo declara 3.740` acusa a legenda que ficou curta, na que já estava na pasta e na que acabou de sair (`ConferenciaDeFalas`). É só um aviso: quem edita a legenda, ou a passa pela [1.3](etapa-1.3-troca-tipo-legenda.md), também a encurta. Vale para ASS, SRT e VobSub (contada em imagens) de MKV que declara o número; sem ele, nada é dito.

`[CONFIRA] a pasta também tem ep_Track5.ass, de vídeo com o mesmo nome` aparece quando a pasta de saída já tinha outra faixa do mesmo vídeo, no mesmo formato. Acontece ao extrair de novo depois que a faixa escolhida mudou: a legenda antiga não é apagada, e a tradução pegaria as duas. Tire da pasta a que não serve.

---

## Nomenclatura do arquivo de saída

```
<nomeOriginalDoVideoSemExtensao>_Track<idDaFaixa>.<extensão>
```

Exemplo: `Episodio01_Track3.ass`. A pasta de saída padrão é `<pastaVideos>/legendas_extraidas_<formato>/` — uma pasta **plana** (não replica subpastas), criada **só quando há legenda para gravar**. Arquivo que já existe nunca é sobrescrito (`[JÁ EXISTE]`); a extração grava primeiro um `.part`, valida (existe, não vazio, formato certo) e só então o move, de forma atômica, para o nome final. Se a varredura recursiva encontrar dois vídeos com o **mesmo nome** em subpastas diferentes (ex.: `Season01/Episodio01.mkv` e `Season02/Episodio01.mkv`), o segundo **não é extraído**: o console marca `[COLISÃO]` e conta como falha (antes de 08/10/2026 ele aparecia como "Já existe (preservado)", que soava como reexecução inofensiva). Nomeie os episódios de forma única entre temporadas, ou extraia temporada por temporada em pastas de saída separadas.

### A legenda de DVD são dois arquivos

`Episodio01_Track4.idx` tem os tempos e as cores, e `Episodio01_Track4.sub`, os desenhos. Um sem o outro não serve, e a 1.5 lê os dois da mesma pasta. Por isso:

- Os dois são gravados primeiro em `_kronos_extraindo`, dentro da pasta de saída, e conferidos ali. Depois vão para a pasta de saída, o `.sub` primeiro e o `.idx` por último. A pasta de trabalho some no fim, também em falha, tempo esgotado e parada; só fica se tiver outra coisa dentro.
- `[JÁ EXISTE]` só quando os dois estão na pasta.
- Se só um está lá, a legenda é extraída e comparada. Se ele for idêntico ao do vídeo, o par é completado: é o que sobra quando o programa cai no meio da entrega. Se for diferente, nada muda, e a mensagem diz qual arquivo tirar da pasta antes de extrair de novo.

---

## Endpoint REST

### `POST /api/extrair`

```json
{
  "entrada": "C:/animes/[Sokudo] DanMachi/Season 04",
  "saida": "C:/animes/[Sokudo] DanMachi/legendas_extraidas",
  "formato": "ASS"
}
```

| Campo | Obrigatório | Valores aceitos |
|-------|:-----------:|-------------------|
| `entrada` | ✅ | Caminho de **pasta** existente (varrida recursivamente). Arquivo avulso ou pasta inexistente retorna `400` |
| `saida` | ⚪ | Se omitido, usa `<entrada>/legendas_extraidas_<formato>/` |
| `formato` | ✅ | `ASS`, `SRT`, `PGS` ou `VOBSUB` (case-insensitive) — vazio/inválido retorna `400` |

**Formatos de vídeo suportados:** `.mkv`/`.webm` (via MKVToolNix) e `.mp4`/`.m4v`/`.mov`/`.avi`/`.ts`/`.m2ts`/`.flv`/`.wmv` (via ffmpeg). VobSub só sai de `.mkv`.

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← Análise de Mídia](etapa-1.1-analise-midia.md) | [Troca de Tipo de Legenda →](etapa-1.3-troca-tipo-legenda.md) |

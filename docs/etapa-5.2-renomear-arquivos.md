# 🧹 Módulo: Renomear Arquivos

[← 5.1 Remuxer](etapa-5.1-remuxer.md) | [Contextos & Lore →](modulo-contextos-lore.md)

---

## Para que serve

Painel **"5.2 Renomear Arquivos"** da SPA (grupo **Finalização**). Renomeia em lote arquivos de vídeo — e as legendas da mesma pasta (`.ass`, `.ssa`, `.srt`, `.vtt`, `.sub`, `.idx`, `.sup`) — com nomes confusos de release groups de tracker (ex.: `[DB]86_-_01_(Dual Audio_10bit_BD1080p_x265)_PTBR.mkv`) para um padrão limpo `Nome do Anime - S01E01.mkv`, extraindo o número do episódio por **regex** — com simulação prévia (dry-run) e **reversão completa (undo)**.

![Painel de Renomear Arquivos](../src/main/resources/static/img/screenshots/renomear-arquivos.png)

---

## Pacote e classes principais

| Classe | Papel |
|--------|-------|
| `RenomeadorUseCase` (`application`) | Simula, aplica e reverte a renomeação; salva o manifesto de reversão dentro do projeto |
| `EpisodioNoNome` (`application`) | Lê do nome do arquivo o episódio e a temporada escrita, por regex |
| `NumeroSoltoDisputado` (`application`) | Acha os arquivos de número solto repetido na pasta, que ficam com o nome que têm |
| `ConfirmacaoDaRenomeacao` (`application`) | Escreve a pergunta que a tela faz antes de renomear |
| `OperacaoRenomeacao` (`domain`) | Record da operação (id, data, pasta, lista de `ItemRenomeado` original → novo) |
| `RenomearArquivosController` (`presentation/web`) | Endpoints REST (JAX-RS) — simular, aplicar e reverter **síncronos**: a resposta só sai com o resultado final |
| `RenomearArquivosRequest` (`presentation/web`) | Record do payload `{caminhoOrigem, nomePadrao, temporada}` |

---

## Como o episódio é extraído

1. Tags entre colchetes (`[SubsPlease]`, `[ABCD1234]`) são removidas antes da análise.
2. **`SxxEyy` e `1x02` têm prioridade** sobre tudo.
3. **Padrão de separador ou rótulo**: `- 01`, `Ep 03`, `Episódio 03`, `E04`, `Episode 12`.
4. **Número solto**: sem marcador, vale o **último** número de 1 a 4 dígitos que não esteja colado em letra. `H264`, `480p`, `60fps` e `ED1` não contam; `05v2` conta como 05. Codec de áudio (`AAC2.0`) e ano saem antes.
5. Sem número identificável → o arquivo é **mantido intacto** (nunca renomeia no chute).

**Número solto repetido não vale.** Quando dois vídeos da pasta têm o mesmo número e um deles só o traz solto, esse fica com o nome que tem: `CM 01` ao lado de `Anime - 01` não vira episódio, e entre `CM 01` e `Tactical Forecast 01` nenhum muda. A legenda segue o vídeo dela.

**Meio episódio e arquivo duplo** (`S01E03-5`, `- 05.5`, `S01E03-E04`) não são renomeados: tomariam o nome do episódio inteiro.

**Conteúdo especial é ignorado**: `NCOP`, `NCED`, `OVA`, `OAD`, `SP`, `PV`, `Menu`, `Preview`, `Special` e a temporada `S00Eyy`.

**Filme**: pasta com **um só vídeo sem marcador explícito de episódio** é tratada como filme e vira `<Nome Novo Padrão><extensão>`, sem `SxxEyy` (o ano ou número do título não vira episódio).

Na série, o nome final é `"<Nome Novo Padrão> - S<TT>E<NN><extensão original>"`, com a temporada do pedido ou, sem ela, inferida do nome padrão (`Season 4`, `Temporada 2`, `Temp1`); sem indicação, `S01`.

---

## Fluxo com segurança de reversão

```mermaid
sequenceDiagram
    actor Op as Operador
    participant UI as Painel Renomear Arquivos
    participant API as RenomearArquivosController
    participant UC as RenomeadorUseCase

    Op->>UI: Pasta + nome padrão + temporada
    UI->>API: POST /api/renomear-arquivos/simular
    API->>UC: simularComResultado (síncrono)
    UC-->>UI: [DRY-RUN] antes → depois via SSE (canal renomear-arquivos)
    API-->>UI: resultado final

    Op->>UI: Confere e clica "Aplicar Renomeação"
    UI->>API: POST /api/renomear-arquivos/simular
    UI->>Op: Pergunta com exemplos, avisos e totais
    Op->>UI: Confirma
    UI->>API: POST /api/renomear-arquivos/aplicar
    API->>UC: aplicarRenomeacao (síncrono)
    UC->>UC: Files.move ATOMIC_MOVE por arquivo
    UC->>UC: grava manifesto em logs/renomear-arquivos/undo/
    UC-->>UI: [OK]/[ERRO] por arquivo via SSE
    API-->>UI: contagens finais

    Op->>UI: (se necessário) "Reverter (Undo)"
    UI->>API: POST /api/renomear-arquivos/reverter
    API->>UC: reverterRenomeacao — lê o .json e desfaz
    API-->>UI: resultado final
```

- **Dry-run primeiro, sempre**: a simulação lista cada `antes → depois` sem tocar em nada, e a tecla Enter nos campos só simula.
- **Aplicar pergunta antes**: a tela simula de novo e mostra quantos arquivos mudam, em que pasta, até cinco exemplos (os duvidosos primeiro) e os avisos: quantos têm outra temporada no nome (`12 arquivos têm S02 no nome e vão virar S01`), quantos só têm número solto e quantos ficam com o nome de hoje. Sem a confirmação nada é renomeado.
- **Undo garantido sem sujar a mídia**: ao aplicar, um manifesto `kronos_undo_renomeacao_<hash>.json` é salvo em `logs/renomear-arquivos/undo/` dentro do projeto; "Reverter" o lê e desfaz os `move` (o manifesto só é apagado quando todos os arquivos voltaram ao nome original). Aplicar de novo na mesma pasta **não apaga** o desfazer anterior: ele vai para uma pilha (`kronos_undo_renomeacao_<hash>.pilha-NNNN.json`), e cada "Reverter" completo devolve o anterior — reverter duas vezes volta ao nome de antes da primeira aplicação (antes de 08/10/2026 a segunda aplicação sobrescrevia o manifesto e o nome original se perdia).
- **Arquivo que saiu da pasta não prende o desfazer**: "Reverter" devolve o nome dos que estão lá e avisa `1 arquivo não está mais na pasta. Clique em Reverter de novo para seguir sem ele.` O segundo clique encerra essa aplicação sem ele, e a anterior volta a poder ser desfeita. O nome original aparece no console e o manifesto não é apagado: fica guardado como `kronos_undo_renomeacao_<hash>.ausentes-NNNN.json`.
- **Pasta vazia, trocada ou em unidade desligada não é "todos sumiram"**: se nenhum arquivo conhecido está na pasta, nada é descartado; ponha a pasta no lugar e reverta de novo. Arquivo que não pode voltar porque o nome original está ocupado também nunca é deixado para trás.
- Conflitos (destino já existe) são **pulados com erro logado** — nunca sobrescreve.
- Cada arquivo renomeado incrementa a métrica `arquivosSanitizados` na [Telemetria](modulo-telemetria.md).

---

## Endpoints REST

| Endpoint | Payload | Canal SSE |
|----------|---------|-----------|
| `POST /api/renomear-arquivos/simular` | `{caminhoOrigem, nomePadrao, temporada}` | `renomear-arquivos` |
| `POST /api/renomear-arquivos/aplicar` | `{caminhoOrigem, nomePadrao, temporada}` | `renomear-arquivos` |
| `POST /api/renomear-arquivos/reverter` | `{caminhoOrigem}` | `renomear-arquivos` |

```json
{ "caminhoOrigem": "C:/animes/[SubsPlease] Nome Anime", "nomePadrao": "Nome Anime", "temporada": 1 }
```

`caminhoOrigem` é **obrigatório** (`400` se ausente) e pode vir entre aspas, como o "Copiar como caminho" do Explorer cola. A tela exige `temporada` entre **1 e 99**; o backend aceita `temporada` ausente (infere do nome padrão) e recusa valor fora da faixa com `400`. Os três endpoints são **síncronos**: a resposta `200` só sai com o resultado final da operação. Pasta já ocupada por outra operação de renomeação responde `409`; erro inesperado, `500`. O console do painel mostra o detalhe por arquivo.

---

## Pontos de atenção

- A temporada vale para a pasta inteira, mesmo quando o nome traz outra — para várias temporadas, renomeie uma pasta por temporada, informando o número de cada uma. O campo começa em 1; leia o aviso da pergunta.
- Extra sozinho com número solto (`Tactical Forecast 03` numa pasta só de extras) ainda vira episódio. Quem segura é o aviso de número solto: se não for episódio, cancele.
- Renomear vídeos **depois** de traduzir/remuxar quebra o pareamento vídeo ↔ legenda do [Remuxer](etapa-5.1-remuxer.md) — o lugar natural do Renomear Arquivos é **antes** da Análise de Mídia ou **após o remux final**, na coleção pronta.
- A pasta alvo de mídia não recebe manifesto, backup ou arquivo operacional do KRONOS. O undo fica em `logs/renomear-arquivos/undo/` dentro do projeto.

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← 5.1 Remuxer](etapa-5.1-remuxer.md) | [Contextos & Lore →](modulo-contextos-lore.md) |

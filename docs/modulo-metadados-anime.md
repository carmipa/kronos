# 🎬 Módulo: Metadados de Anime

[← Módulo Telemetria](modulo-telemetria.md) | [Mapa do Projeto →](modulo-mapa-projeto.md)

---

## Para que serve

Módulo **decorativo/informativo** — não afeta tradução, cache ou lore. Busca pôster, título, sinopse, ano, episódios e score de um anime a partir do caminho da pasta informada em qualquer painel, para que o operador confirme visualmente que está prestes a processar o anime certo antes de disparar uma operação em lote.

![Cartão de metadados exibido ao selecionar uma obra (exemplo: Guilty Crown)](../src/main/resources/static/img/screenshots/metadados-anime.webp)

---

## Fluxo de resolução

```mermaid
graph TD
    O["Obra escolhida no seletor<br/>ex: macross_anime"] --> T{"Linha em<br/>capa-por-obra.tsv?"}
    T -->|"termo '-'"| Z["Sem capa — nenhuma consulta"]
    T -->|Sim| K["termo + ano curados<br/>Super Dimension Fortress Macross · 1982"]
    T -->|Não| B
    A["Caminho da pasta<br/>ex: E:/animes/[Sokudo] DanMachi/Season 05"] --> B["extrairNomeTermoBusca()<br/>remove tags de release, temporada, idioma"]
    K --> C
    B --> C{"Cache local em<br/>cache/metadata/&lt;slug&gt;.json<br/>que CONFERE (nome e ano)?"}
    C -->|Sim| D["Retorna direto — sem chamar API externa"]
    C -->|"Não existe ou não confere"| E{"tmdb.api-key<br/>configurada?"}
    E -->|Sim| F["TmdbApiClientAdapter<br/>/search/tv → /search/movie (pt-BR)"]
    E -->|Não| G["AniListApiClientAdapter<br/>graphql.anilist.co (sem chave)"]
    F -->|Falhou/sem resultado| G
    G -->|Falhou/sem resultado| I["JikanApiClientAdapter<br/>api.jikan.moe (último fallback)"]
    F --> H["Salva em cache/metadata/&lt;slug&gt;.json"]
    G --> H
    I --> H
    H --> D
```

- **Tabela curada por obra** (`src/main/resources/apiDadosAnime/capa-por-obra.tsv`): quando a tela manda a obra escolhida no seletor (`&obra=<id>`), a busca usa o **termo e o ano** desta tabela, e o nome exibido é ignorado. Existe porque o nome exibido trazia a obra errada — na varredura de 21/12/2026 (165 buscas reais), "The Super Dimension Fortress Macross" virava Macross II (1992), "Under the Dog" virava um filme de 2024 e o SEED Astray virava a "Side Story" de outra franquia. Três colunas separadas por TAB: `obra`, `termo` (`-` = obra sem capa, como `sem_lore`) e `ano` (`-` = não conferir). **Toda obra do `lore/obras.lst` precisa de uma linha**: a guarda `CatalogoCapaPorObraTest` reprova o build listando as que faltam e as que sobram. O termo evita palavra acentuada, porque a conferência de nome compara sem dobrar acento (dobrar faria "traducao" casar com "Amor em Tradução").
- **Conferência de ano:** com ano curado, resultado com diferença de **mais de 1 ano** é recusado (um ano de folga para OVA de dezembro que a outra base data de janeiro). Resultado **sem ano** passa — a AniList não data certos OVAs, e recusá-los deixaria sem capa obras cujo resultado está certo. A AniList devolve o ano da temporada e, sem ele, o da estreia (`startDate.year`).
- **O cache também é conferido:** arquivo gravado antes destas conferências (como o "It", de 1990, que estava sob `obra.json`) é recusado na leitura e procurado de novo; o arquivo só é sobrescrito quando a nova busca acha uma capa que confere.
- **Normalização do nome** (obra fora da tabela, ou caminho sem obra escolhida): remove tags de release (`[1080p]`, `(BD)`, `S01E01`, `ENG`, `PTBR` etc.) e extrai o segmento de pasta mais provável como nome do anime.
- **TMDB** é tentado primeiro (melhor cobertura de sinopse em português), só se `tmdb.api-key` estiver configurada — ver [Configuração](ref-configuracao.md).
- **AniList** é o fallback público principal, sem chave ou autenticação, e fornece capa, títulos, ano, episódios, nota, sinopse e gêneros.
- **Jikan/MyAnimeList** permanece como último fallback quando TMDB e AniList não retornam resultado.
- **Conferência de obra:** o resultado de um provedor só é aceito se **toda palavra de 3+ letras** do termo buscado aparece em algum dos títulos devolvidos (original, inglês ou japonês). Resultado que não confere conta como ausência e a busca segue para o próximo provedor; se nenhum confere, a tela fica **sem cartão** — melhor do que exibir (e gravar no cache) outra obra.
- **Cache negativo de 5 minutos:** termo que nenhuma fonte resolveu não é buscado de novo nesse intervalo.
- **Buscas concorrentes deduplicadas:** pedidos simultâneos do mesmo termo esperam a mesma busca, em vez de cada um chamar as APIs.

---

## Onde aparece na UI

Catorze painéis possuem `.anime-meta-banner`: 1.1 Análise de Mídia, 1.2 Extração, 1.3 Troca de Tipo de Legenda, 1.4 Análise de Legenda (auditor), 1.5 Ler Legenda em Imagem, 2.1 Tradução Local, 2.3 Correção de Cache, 3.1 Revisão de Legendas, 3.2 Revisão de Lore, 3.3 Revisão de Concordância, 4.1 Karaokê, 4.2 Correção de Karaokê, 5.1 Remuxer e 5.2 Renomear Arquivos. Ao digitar/selecionar um caminho ou mudar o select de obra, o frontend (`inicializarMetadadosDinamicos()` em `js/app.js`) chama `GET /api/metadata?caminho=...&obra=<id da obra>` e renderiza o banner (pôster, título, sinopse, score) acima do formulário. Só a resposta do pedido **mais recente** de cada banner é pintada: trocar de obra depressa não deixa na tela a capa da anterior que respondeu por último. Se todas as fontes falharem, o banner fica oculto e nunca bloqueia a operação.

---

## Endpoint REST

### `GET /api/metadata?caminho=<pasta_ou_nome>&obra=<id_da_obra>`

`obra` é opcional: é o `id` do seletor (`/api/contextos`). Com ela, vale a tabela curada; sem ela, ou com obra fora da tabela, a busca parte de `caminho`. `404` quando nenhuma fonte devolve capa que confira.

```json
{
  "titulo": "DanMachi: Is It Wrong to Try to Pick Up Girls in a Dungeon?",
  "tituloIngles": "DanMachi",
  "tituloJapones": "ダンジョンに出会いを求めるのは間違っているだろうか",
  "posterUrl": "https://...",
  "ano": 2015,
  "episodios": 13,
  "score": 7.8,
  "sinopse": "...",
  "generos": ["Ação", "Aventura", "Fantasia"]
}
```

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← Módulo Telemetria](modulo-telemetria.md) | [Mapa do Projeto →](modulo-mapa-projeto.md) |

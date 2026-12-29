# Execução em contêiner

> Estado em 11/08/2026: **imagem construída e aplicação no ar dentro do
> contêiner** — `kronos-core:local`, 1,32 GB, boot em 1,4 s, `healthy`, tela
> conferida no navegador. As provas estão em "O que já foi verificado". A
> conversão de caminho do Windows na borda, que constava como pendente, foi
> **recusada por decisão** — o motivo está em "Caminho na borda".

## Por que existe

O KRONOS invoca três binários que não são Java — `ffmpeg`, `ffprobe` e
`mkvextract`. Sem contêiner, quem for usar o projeto precisa instalar ffmpeg e
mkvtoolnix à mão e acertar o PATH. **Esse é o ganho principal da imagem**, acima
de qualquer questão de portabilidade de JVM.

O KRONOS **não vai para VPS**. Roda na máquina de quem usa, ao lado de um
LM Studio local. A porta é publicada apenas em `127.0.0.1` porque a aplicação lê
e escreve no acervo de legendas e não tem autenticação nenhuma na frente dela.

## Como rodar

```bash
cp .env.example .env      # confira KRONOS_ACERVO
KRONOS_VERSAO=$(git rev-parse --short=10 HEAD) docker compose build
docker compose up -d
docker compose logs -f kronos
```

A interface fica em <http://127.0.0.1:8099>.

`KRONOS_VERSAO` diz ao programa de qual commit ele nasceu, e esse código sai em cada registro de
telemetria. O Git não entra na imagem, então sem a variável os registros saem com a versão
`desconhecida`. No PowerShell: `$env:KRONOS_VERSAO = git rev-parse --short=10 HEAD` antes do build.

Uma tela não converte aqui dentro: a [1.5 Ler Legenda em Imagem](etapa-1.5-legendas-em-imagem.md) usa o
leitor de texto do Windows, e o contêiner é Linux.

## O Redis liga sozinho com o KRONOS aberto no Windows

Vale para o KRONOS aberto direto no computador (`gradlew quarkusDev`, VS Code ou jar). Ao abrir, ele
liga o Docker Desktop, se estiver fechado, e sobe o Redis do acompanhamento ao vivo. Quem faz é
`telemetria/infrastructure/redislocal/LigadorRedisLocal`, com o arquivo `docker-compose.redis-local.yml`.

- **A abertura não espera.** O trabalho corre em segundo plano; a tela abre na hora e o cartão
  "Fluxo de Telemetria" mostra "Ligando o Redis…" até terminar.
- **Se falhar, o KRONOS abre do mesmo jeito**, sem o Redis. O motivo aparece no cartão e no log: Docker
  não instalado, Docker que não ficou pronto em 4 minutos, porta ocupada.
- **O Docker é ligado uma vez por abertura.** Quem fechar o Docker depois não o vê voltar sozinho.
- **Fechar o KRONOS não desliga o Docker nem o Redis.** O Docker Desktop ocupa memória que o LM Studio
  também usa; para desligá-lo, feche-o pelo ícone dele.

O Redis tem uma porta só desta máquina (`127.0.0.1:36379`), um usuário próprio (`kronos`) e uma senha
sorteada na primeira abertura, guardada em `chaves/redis-local.senha`, fora do Git e das imagens. O
usuário padrão do Redis fica desligado.

O usuário próprio existe por um motivo medido em 29/12/2026: **só a senha não bastava**. Um Redis de outro
projeto, sem senha e na mesma porta, ignorava a senha enviada e aceitava a conexão, e o KRONOS se dizia
"conectado" nele. Um usuário que o outro Redis não tem é recusado sempre.

**Trocar de modo.** O Redis é o mesmo do `docker-compose.yml`: mesmo contêiner (`kronos-redis`) e mesmo
volume. `docker compose up -d` recria o contêiner sem porta e sem senha; abrir o KRONOS no Windows recria
com as duas. Os eventos guardados continuam nos dois sentidos. Com o contêiner `kronos` rodando, o KRONOS do
Windows não mexe no Redis e diz isso no cartão.

**Desligar.** `KRONOS_REDIS_AUTOMATICO=false` no ambiente. Também não age quando `KRONOS_REDIS_URL` está
definida (é o caso do contêiner) nem na vitrine. Numa **cópia** do KRONOS aberta em outra pasta, desligue:
a cópia sorteia outra senha e recriaria o Redis do KRONOS principal com ela.

| Verificação (29/12/2026, notebook, Docker 29.3.1) | Resultado |
|---|---|
| Abrir com o Docker ligado | "conectado" em 1 a 2 s; 5 eventos antigos preservados |
| Acesso sem senha, com senha errada e com a certa | `NOAUTH`, `WRONGPASS` e `PONG` |
| Redis alheio na porta, sem senha e com outra senha | recusados os dois; nada gravado neles |
| Docker que não responde, e computador sem Docker | a tela abre (200) e o cartão diz o motivo |
| Ir para o modo contêiner e voltar | os 5 eventos continuam |

**Não verificado:** a ligação a partir do Docker Desktop realmente fechado. O comando de ligar foi exercitado
só com um Docker simulado como inacessível, porque fechá-lo derrubaria o que estivesse rodando nele.

## Decisões de desenho

**Base Ubuntu, não UBI.** O projeto irmão `framework-net-java-quarkus` roda em
`ubi9/openjdk-25-runtime`. Aqui isso seria um erro: `ffmpeg` não existe nos
repositórios do RHEL e chegar nele pela UBI exige RPM Fusion de terceiro. No
Ubuntu é um `apt-get`. A divergência do padrão é deliberada, e o motivo é o
ffmpeg.

**Bind mount, não volume nomeado.** `cache/`, `logs/`, `relatorios/`,
`backups/` e `acervo-novels/` são conferidos, editados e copiados à mão com frequência — foi
editando o JSON do cache que se corrigiu 53 cartões de data em 06/08/2026.
Volume nomeado esconderia esses arquivos dentro do Docker e tornaria a inspeção
um exercício de arqueologia.

**`LANG=C.UTF-8` no runtime.** O acervo tem obra com acento e colchete no nome
(`[Sokudo]`, `[Coalgirls]`, `[Joseki]`) e legenda em PT-BR. Sob locale POSIX
esses nomes viram mojibake já na leitura de diretório — é o mesmo defeito que o
`build.gradle` combate no console do Windows, entrando por outra porta.

**Teto de memória de 4 GB.** O pipeline é pesado em CPU e o LM Studio disputa a
mesma máquina. Sem teto, o contêiner competiria justamente com aquilo de que ele
depende.

**`.dockerignore` reescrito.** O arquivo anterior era o scaffold do Quarkus para
copiar um runner já construído no host: `*` seguido de exceções em `build/`. Com
build multi-stage isso excluiria `src/` e o `COPY src src` falharia.

## Falha fechada nos caminhos do host

As duas variáveis que apontam para pasta do HOST são declaradas com `:?`, não
com `:-`:

```yaml
- "${KRONOS_ACERVO:?defina KRONOS_ACERVO no .env com a raiz do acervo no host}:/acervo"
- "${KRONOS_DATASET_REPO_HOST:?...}:/dataset"
```

**O `:?` não é estilo.** Até 11/08/2026 as duas linhas traziam `:-` com um
default. **Medido:** `docker compose --env-file /dev/null config` saía **0** e
imprimia `source: C:/animes` — quem esquecesse o `.env` montava em silêncio um
caminho que ninguém configurou. Um `C:/animes` que exista e não seja o acervo
entra sem um aviso; no dataset, uma pasta que não é o repositório real recebe
`git init/add/commit` do botão "Publicar Dataset" — publicação que reporta
sucesso sem publicar.

**E caminho errado nunca vira erro — medido em 11/08/2026, com o Docker no ar:**

```bash
$ docker run --rm -v "D:/caminho/que/nao/existe:/x" alpine ls -la /x
total 4
drwxrwxrwx 1 root root 4096 ...  .
drwxr-xr-x 1 root root 4096 ...  ..
# a pasta passou a EXISTIR no host, vazia, e o que se escreve nela cai lá
```

O bind mount para caminho ausente **não é recusado**: o Docker cria a pasta e o
contêiner a enxerga vazia. Com o default silencioso, portanto, apontar para o
lugar errado não produzia erro — produzia **acervo vazio**, e o KRONOS reporta
"nada a traduzir", que é o mesmo sinal de "acervo não montado".

É a mesma regra de falha fechada que a recusa de caminho na borda segue
(abaixo), aplicada uma camada antes.

**Custo assumido:** `down`, `logs` e `ps` também interpolam o arquivo, então
também passam a exigir `.env`. É o preço da recusa explícita, e a mensagem diz
qual variável falta. O KRONOS só chama `docker compose` com outro arquivo, o
`docker-compose.redis-local.yml`, que não usa o `.env` e recebe a porta e a senha dele.

Congelado por `CatracaContainerPreparadoTest#volumesNaoTemDefaultSilencioso`,
com caso-controle próprio que cobre as três grafias de default do compose
(`${VAR}`, `${VAR:-x}`, `${VAR-x}`).

## Caminho na borda: recusa com orientação, e por que NÃO se converte

Esta seção substitui a pendência "tradução de caminho na borda". Ela foi
medida em 11/08/2026 contra o contêiner no ar, e o que se achou não era o que
estava escrito aqui.

**O que a pendência dizia:** a borda precisa converter `C:\animes\...` em
`/acervo/...`, e caminho não mapeável tem de dar erro explícito, nunca
"0 arquivos encontrados".

**O que a medição mostrou.** Sondando 9 rotas com uma pasta que não existe em
ambiente nenhum, ninguém devolveu "0 arquivos". O defeito era outro e pior:
**7 rotas responderam HTTP 200/202 "iniciada"** para trabalho impossível, entre
elas as duas que GRAVAM no acervo (`/troca-legenda/aplicar` e
`/troca-legenda/achatar-estilos`). A `correcao-legendas` foi até o fim: criou
`relatorios/<pasta inexistente>/`, gravou o relatório e registrou na telemetria
canônica `{"arquivosProcessados": 1, "itensCorrigidos": 0}`.

O discriminador é **assíncrono**, não fatia nem contêiner: as 3 rotas que já
recusavam com 400 são síncronas, e a exceção do caso de uso ainda alcança a
resposta HTTP. Depois de `filaExecucao.submeter` ou `CompletableFuture.runAsync`
a resposta já saiu, e só o log sabe. **Um caminho digitado errado no Windows
produz exatamente o mesmo silêncio** — nunca foi um problema de Docker.

**Correção:** `core.io.GuardaCaminhoEntrada` recusa na porta, ANTES do
enfileiramento, com HTTP 400 e o rótulo do campo errado. Congelado por
`CatracaBordaAssincronaConfereCaminhoTest`.

**A conversão NÃO foi feita, e é decisão, não esquecimento.** O navegador de
pastas já resolve o caso normal: `navegador.raizes` traz `C:/animes` e `/acervo`,
raiz inexistente é ignorada, e dentro do contêiner os botões "Procurar" listam
`/acervo`. Sobra apenas o caminho digitado ou colado à mão — exatamente onde
converter seria mais perigoso, porque a segunda parte de `C:/animes/86` só é o
acervo por causa da montagem de hoje, e `D:/PROJETOS/x` viraria `/acervo/x`, um
palpite com cara de resposta. A guarda diz onde o acervo está montado e devolve
a escolha a quem sabe: **orienta, não adivinha.**

*(A outra pendência desta lista — `application.yml` ler o endereço do LM Studio —
foi FEITA: `application.yml:179` e `:198` trazem
`${KRONOS_LLM_BASE_URL:http://127.0.0.1:1234/v1}`, e
`CatracaContainerPreparadoTest#enderecoDoLlmSegueConfiguravel` impede a volta do
valor fixo.)*

## Construir não é publicar

`docker compose build` cria a imagem. **O contêiner continua rodando a anterior**
até `docker compose up -d`. Nada no log, nos testes ou na imagem denuncia a
diferença — a tela simplesmente segue com o código velho, e a pergunta que vem é
"cadê a correção?".

O que responde é comparar o que está SERVIDO com o que foi construído:

```powershell
docker inspect --format '{{.Image}}' kronos      # o que o contêiner roda
docker image inspect kronos-core:local --format '{{.Id}}'   # o que foi construído
```

Iguais, o que está no ar é o que você construiu. Diferentes, faltou o `up -d`.

**E não se edita o fonte durante um build.** O `Dockerfile` faz `COPY src src` no
começo e compila depois: editar no meio faz a imagem sair com a versão anterior,
e **nenhum teste pega** — o teste roda no fonte, e o defeito mora na distância
entre o fonte e a imagem.

## A suíte NÃO roda no `docker build`

`Dockerfile:33` compila com `./gradlew build -x test`. **Uma imagem verde não
prova nada sobre os testes** — a suíte pode estar vermelha há semanas e o
`docker compose build` continuaria terminando com sucesso.

Quem roda os testes é o host, antes:

```powershell
.\checar-portao.ps1        # guardas com --rerun-tasks, três estados
```

Declarado aqui, e não consertado dentro do Dockerfile, porque rodar a suíte no
build multiplicaria o tempo de imagem e ainda assim rodaria num ambiente que não
é onde se trabalha.

## O que já foi verificado

Tudo abaixo em 11/08/2026, Docker 29.3.1, notebook (32 CPU, 39,7 GB).

| Verificação | Resultado |
|---|---|
| `docker compose config` com `.env` | válido, resolve `source: C:/animes` e o repo do dataset |
| `docker compose --env-file /dev/null config` | **recusa**, saída 1: `required variable KRONOS_ACERVO is missing a value` |
| Bind mount para caminho ausente | **cria a pasta no host e o contêiner a vê vazia** — não recusa |
| Instrumento calibrado (compose) | compose doente é **reprovado** ("volumes must be a array") |
| Instrumento calibrado (catraca) | `:-` reinjetado no arquivo REAL ⇒ catraca vermelha em `CatracaContainerPreparadoTest.java:262`; restaurado e conferido por SHA-256 |
| Porta presa no loopback | `host_ip: 127.0.0.1` no config resolvido |
| `docker compose build` | ✅ `kronos-core:local`, **1,32 GB** |
| Binários externos na imagem | `/usr/bin/ffmpeg` · `/usr/bin/ffprobe` · `/usr/bin/mkvextract` · `git` · `curl` |
| Base e JVM | `eclipse-temurin:25-jre-noble` existe; `openjdk 25.0.3 LTS` dentro do contêiner |
| Usuário não-root | `uid=999(kronos) gid=999(kronos)` |
| UTF-8 no runtime | `LANG=C.UTF-8`; `[Sokudo] Pós-operatório ぼくらの` sai íntegro do `echo` no contêiner |
| Boot | `started in 1.408s. Listening on: http://0.0.0.0:8099`, `HEALTHCHECK` = **healthy** |
| Acervo montado | 25 entrada(s) em `/acervo`; painel lê **455 arquivos** do cache pelo bind mount |
| HTTP | `GET http://127.0.0.1:8099/` ⇒ **200** |
| **Tela** (bytes não provam tela) | conferida no navegador: barra lateral, menu numerado, cartões de estado, hero e CSS aplicados; **0 erro e 0 aviso** no console |

**Conferido de novo em 28/12/2026**, com uma imagem de teste feita do mesmo `Dockerfile` e pastas de teste, sem o `docker-compose.yml`:

| Verificação | Resultado |
|---|---|
| `docker build` | concluído; imagem de **1,6 GB** |
| Subida | tela no ar em cerca de 3 s; `HEALTHCHECK` = **healthy** em 20 s |
| Usuário e programas | sem root; `ffmpeg` e `ffprobe` 6.1.1, `mkvextract` 82.0, `git` 2.43.0, Java 25.0.5.1 |
| LM Studio | alcançado de dentro do contêiner |
| Novels | livro importado; continuou lá depois de `docker restart` |
| Legenda | extraída de um vídeo de teste, com os acentos certos |

**Não verificado:** nenhum episódio foi traduzido de dentro do contêiner. O
painel exibe o LLM como "conectado" via `host.docker.internal`, mas *exibir
conectado* não é *ter traduzido*. Dentro do contêiner o caminho é o de lá
(`/acervo/...`), escolhido pelo navegador de pastas — ver "Caminho na borda",
acima.

**O build NÃO tem teto próprio.** Aqui ele é limitado pela VM do WSL2
(≈19,4 GB dos 39,7 GB da máquina), então o host sempre sobra. Num Docker Engine
sobre Linux, onde o daemon divide a RAM com todo o resto, esse teto não existe e
o `docker build` precisaria de `--memory`. Fica declarado, sem mecanismo: o
KRONOS completo não sai desta máquina — o que vai à VPS é só a vitrine (abaixo),
que não executa nada.

## Vitrine pública (VPS)

Decisão de Paulo em 14/10/2026: o KRONOS sobe na VPS como **vitrine** — as telas
abrem e se mostram, mas **nenhuma função roda fora da máquina de quem usa**. É
outra imagem, `Dockerfile.vitrine`, com o compose `docker-compose.vitrine.yml`.

```powershell
docker compose -f docker-compose.vitrine.yml up -d --build   # prova local em http://127.0.0.1:18099/
```

### Cinco camadas, cada uma recusa sozinha

| camada | onde | o que impede |
|---|---|---|
| filtro na frente de **todas** as rotas | `vitrine/presentation/web/GuardaVitrine` (`@Observes Filters`) | roda antes do estático, do JAX-RS, das rotas Spring e do MCP; lista de **permitidos** (`PoliticaVitrine`): rota nova nasce bloqueada |
| fila e processo externo | `core/vitrine/ModoVitrine`, chamado por `FilaExecucaoPipeline` e `ProcessoExternoUtil` | mesmo que uma rota escapasse, nenhum job entra na fila e nenhum processo é criado |
| MCP desligado **no build** | `-Dquarkus.mcp.server.http.enabled=false` no `Dockerfile.vitrine` | o endpoint `/mcp` nem existe na imagem |
| imagem sem ferramenta | `Dockerfile.vitrine` | sem ffmpeg, mkvtoolnix, git ou hunspell; sem acervo, cache ou dataset montados; disco somente leitura |
| conferência no arranque | `vitrine/presentation/bootstrap/ConferenciaArranqueVitrine` | não sobe com `app.modo` ≠ WEB, navegador automático ou MCP ligados |

### O que a tela recebe

- **Real (só lê memória):** estáticos (`html js css webp png svg ico woff2` — o `woff2` desde que
  fontes e ícones passaram a ser servidos pelo próprio KRONOS; `woff`, `ttf` e `otf` seguem recusados),
  `/api/status`, `/api/pipeline/status`, `/api/contextos`,
  `/api/revisao-lore/contextos` e `/api/docs/*` (as páginas desta pasta).
- **Para os buscadores** (`vitrine/application/IndexacaoVitrine`, fonte única): `/robots.txt` e
  `/sitemap.xml` são respondidos pela própria vitrine; `/index.html` redireciona com 301 para `/`.
  O robots fecha `/api` e os pedaços de tela que o JavaScript encaixa na página, pelo arquivo
  exato, e deixa abertas as páginas de erro (elas levam `noindex`). Revisão e guardas em
  [seo-2026-10-23.md](seo-2026-10-23.md).
- **Demonstração** (`src/main/resources/vitrine/demonstracao/`): telemetria,
  fatias, fluxo, LLM e capacidade do diálogo. A telemetria é um **retrato saneado**
  da real, de 14/10/2026: caminhos encurtados para os dois últimos segmentos e
  listas cortadas nas entradas mais recentes. `VitrineConteudoPublicoTest` reprova
  o build se aparecer caminho, IP, máquina, dono ou chave.
- **Os dois SSE** são substitutos que mantêm a conexão com batimento (a tela
  reconecta a cada 5 s se o fluxo cair) e nunca leem o console nem o cache real.
- **Todo o resto: 403.** Chamada de script recebe JSON `{erro, mensagem, vitrine}`.
  Quem navega (`Accept: text/html`) recebe as [páginas de erro](arquitetura.md#páginas-de-erro)
  do KRONOS, com Request ID no cabeçalho, na página e no log: a página `vitrine` (403,
  "Só na instalação local") ao abrir uma função, um caminho ambíguo ou uma rota de
  `/api`, `/mcp` ou `/q`; e a 404, como no KRONOS local, ao digitar um endereço que o
  KRONOS não tem (fora dessas três famílias e sem extensão de estático público). Até
  15/10/2026 essa navegação caía numa página mínima da vitrine com 403. A faixa amarela
  no topo da tela avisa que é a vitrine.

### Por que o filtro não é JAX-RS

Filtro JAX-RS não alcança arquivo estático (servido antes) nem o MCP (rota do
Vert.x) — cicatriz do binmapper em 02/09/2026. O `Filters` do Quarkus entra no
roteador antes de qualquer rota, e o teste prova com um arquivo plantado só no
classpath de teste (`prova-vitrine/nao-deve-vazar.txt`): 403 com a vitrine ligada
(a página 404 para quem navega, nunca o arquivo), 200 com ela desligada.

### Deploy na VPS

Publicada por Paulo em <https://kronos.carminati.dev.br/>. O contêiner publica só em
`127.0.0.1:18099`; quem expõe é o NPM. **Nunca** publicar a imagem do `Dockerfile`
comum na VPS: ela é o sistema completo.

Para o proxy servir as páginas de erro do KRONOS quando o contêiner estiver fora do
ar (502/503/504), o bloco está em `ferramentas/paginas-de-erro/nginx-kronos-erros.conf`. **Instalado
no proxy da VPS em 15/10/2026**: no deploy daquele dia a troca do contêiner mostrou a 502 do KRONOS.
O proxy guarda uma **cópia** de `errors/`, `dica/` e `i18n/`: quando as páginas de erro mudarem, a
cópia é refeita junto com o deploy, senão a 502 sai na versão antiga.

### O que já foi verificado (14/10/2026, notebook, Docker 29.3.1)

| Verificação | Resultado |
|---|---|
| Imagem `kronos-vitrine:local` | **204 MB** (a completa tem 1,32 GB); boot em ~1,5 s; `[VITRINE] MODO VITRINE ATIVO` no log |
| Contêiner | `ReadonlyRootfs=true`, `CapDrop=[ALL]`, usuário `kronos`, porta só em `127.0.0.1`; **~165–189 MiB** de 512 MiB |
| Matriz de fora, por socket cru (49 rotas do código + MCP + `/q` + estáticos + caminhos disfarçados) | **83 medidas, 0 divergência**; o contêiner segue vivo depois de `POST /api/sistema/sair` |
| Variável `KRONOS_VITRINE_ATIVA` removida do processo | o `config/application.properties` da imagem mantém a vitrine: `POST /api/mapa` e `/api/sistema/sair` = 403 |
| Variável vazia (`KRONOS_VITRINE_ATIVA=`) | a aplicação **recusa subir** (valor booleano inválido) — falha fechada |
| Vitrine desligada de propósito (`=false`) | `/mcp` e `/mcp/sse` = **404**: o endpoint não existe no build; `POST /api/mapa` = 500 (disco somente leitura) |
| Tela no navegador | faixa da vitrine visível; Telemetria com o retrato (9 fatias, 974 operações); Mapa, Tradução e Extração mostram a frase da vitrine; "Sair" avisa e **não** mostra a tela de encerrada; console só com os 403 esperados |
| Testes | 132 da vitrine; **12 mutações** (política, fila, processo externo, arranque, filtro não registrado, contador do SSE) derrubaram os testes pela causa certa; suíte completa 3013/0 |

### O que foi verificado no ar (14/10/2026, <https://kronos.carminati.dev.br/>)

Só leituras e um `POST` numa rota que não existe — nada que pudesse mudar estado em produção.

| Verificação | Resultado |
|---|---|
| `GET /` | 200 atrás do proxy (`Server: openresty`), com `X-Kronos-Vitrine: 1`, `X-Content-Type-Options: nosniff` e `X-Frame-Options: DENY` |
| `GET /api/status` | 200 |
| `POST /api/<rota inexistente>` | **403** — a guarda da vitrine está ativa (sem ela seria 404) |
| `GET /mcp` | 403 |
| SSE `/api/logs/stream` por 17 s | dois batimentos e a mensagem do console chegaram no tempo: **o proxy não bufferiza o SSE** |
| versão no ar | a de `04134cc5` (documentação de 14/10): o `ref-docker` corrigido está servido; a i18n do aviso de falha e as páginas de erro ainda não |

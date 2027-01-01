# 🩺 Solução de Problemas

[← Configuração](ref-configuracao.md) | [Voltar ao README →](../README.md)

---

## Instalação

| Sintoma | Causa provável | Solução |
|---------|------------------|---------|
| `mkvmerge.exe detectado` não aparece no log de boot | MKVToolNix não está no `PATH` nem no caminho padrão do Windows | Configure `remuxer.mkvmerge-path` / `extrator.mkvmerge-path` explicitamente — ver [Configuração](ref-configuracao.md) |
| "Servidor LLM indisponível" ao traduzir | LM Studio não está com o servidor local ligado, ou porta diferente de `1234` | LM Studio → Developer → Start Server; ajuste `tradutor.llm.base-url` se necessário |
| `Não foi possível conectar ao servidor LLM em …: ninguém respondeu nesse endereço.` | O LM Studio está fechado, ou o servidor local dele está desligado | Abra o LM Studio, ligue o servidor local e confira de novo |
| Diálogo de seleção de pasta não abre | SO não é Windows, ou PowerShell bloqueado por política de execução | Sem diálogo nativo (`GET /api/dialogo/capacidade` responde `nativo: false`), o botão "Procurar..." abre o **navegador de pastas do servidor** (`/api/navegador/pastas`), limitado às raízes de `navegador.raizes` — pasta fora delas é recusada com 403. Ou digite o caminho no campo de texto |
| Porta **8099** já em uso ao rodar `quarkusDev` | Outra instância do app já está rodando (ex.: aberta em outra sessão/terminal) | Pergunte à guarda antes: `pwsh -NoProfile -File .\pode-compilar.ps1` (0 pode · 1 não pode · **2 NÃO VERIFICOU, que não é permissão**). Ela existe porque reiniciar durante uma tradução mata o episódio em curso sem erro visível |
| A tradução para com `[ FAIL ] Erro do programa no lote N: …`, ou o arquivo sai com `[FAIL]` e o nome de um erro (`IllegalStateException`, por exemplo) | Defeito do próprio KRONOS, e não do modelo nem do servidor | O que já estava traduzido no episódio fica no cache. Rode de novo; se parar no mesmo ponto, o erro completo está no log da execução, em `logs/execucoes/` — é ele que ajuda a consertar |

---

## Legenda dessincronizada desde o início

**Sintoma:** a legenda traduzida/remuxada aparece adiantada ou atrasada em relação à fala **desde a primeira linha**, não é um desvio que cresce ao longo do vídeo.

**Causa raiz mais comum:** a legenda usada na tradução foi extraída/baixada de um **release diferente** (grupo de fansub/encode distinto) do vídeo usado no remux final. Grupos diferentes frequentemente têm durações de logo/aviso/intro diferentes no início do arquivo, deslocando o "tempo zero" — mesmo que o resto do timing seja consistente internamente.

**Como confirmar:**
1. Rode [Análise de Mídia](etapa-1.1-analise-midia.md) no `.mkv` final — se ele **não tiver faixa de texto** (só PGS/imagem), a legenda `.ass` que você está usando definitivamente não veio desse arquivo.
2. Compare os nomes de release do vídeo e da legenda de origem — grupos diferentes (ex. `[2ndfire]` vs `[U3-Project]`) quase sempre têm timing diferente.

**Como resolver:**
- Ideal: extrair/achar uma legenda timada especificamente para o release do vídeo que você vai usar.
- Alternativa: usar `ffsubsync` ou o "Point Sync" do Subtitle Edit para realinhar a legenda contra o áudio real do vídeo.
- Se o desvio for **constante** do início ao fim, o [relatório de Análise de Mídia](etapa-1.1-analise-midia.md#o-que-é-auditado-por-faixa) já sugere um offset em ms para usar no campo de sincronismo manual do [Remuxer](etapa-5.1-remuxer.md#sincronismo-manual-offset).

> O pipeline de tradução **nunca** é a causa desse tipo de desalinhamento — o parser de `.ass` preserva timestamps byte a byte (ver [Tradução Local](etapa-2.1-traducao-llm.md#por-que-o-parser-de-ass-nunca-interpreta-timestamps)). Se a legenda já estava dessincronizada na entrada, ela sai dessincronizada na saída.

---

## O episódio para com `[CACHE ILEGÍVEL]` ou `[CACHE NÃO LIDO]`

**Sintoma:** a tradução ou o karaokê de um arquivo falha na hora, sem chamar o modelo, e o mesmo arquivo falha de novo em toda execução. Os outros seguem.

**Causa raiz:** o `.cache.json` daquele arquivo existe e não pôde ser entendido (quase sempre uma vírgula ou aspa perdida numa edição à mão), ou outro programa está com ele aberto.

**Como resolver:** o próprio aviso diz a linha, a coluna, o motivo e as saídas, da que não perde nada à que perde as revisões. **Não apague o arquivo.** O passo a passo está em [Tradução Local](etapa-2.1-traducao-llm.md#quando-o-console-mostra-cache-ilegível).

---

## A 2.1 trocou uma fala que eu tinha corrigido no cache

**Sintoma:** você corrigiu uma fala no `.cache.json`, rodou a Tradução Local e a fala voltou ao texto anterior, ou a outro.

**Causa raiz:** a entrada foi gravada antes de 16/12/2026 e não tem o campo `impressao`, a assinatura que o programa põe no que grava. Sem ela, o programa não percebe que o texto mudou e trata a fala como tradução dele: ela passa pela conferência, pela lore e pelos corretores. Na entrada que tem a assinatura, a correção é reconhecida sozinha.

**Como resolver:** na entrada daquela fala, deixe o texto certo em `traduzido` e acrescente `"origem" : "REVISAO_HUMANA"`. A partir daí a 2.1 publica o texto como você o escreveu. Para devolver a fala ao modelo, apague o texto de `traduzido`. Os detalhes estão em [Tradução Local](etapa-2.1-traducao-llm.md#falas-que-você-revisou-no-cache). Se são muitas falas antigas, veja [como marcar todas de uma vez](#marcar-de-uma-vez-as-revisões-antigas-do-cache).

---

## Marcar de uma vez as revisões antigas do cache

**Para que serve:** num acervo revisado antes de 16/12/2026, as entradas do cache não dizem quem as escreveu. A ferramenta `RegistrarRevisoesCLI` lê uma lista das falas que se sabe terem sido revisadas e as marca com `"origem" : "REVISAO_INFERIDA"`. As outras falas dos mesmos arquivos recebem a assinatura do programa, e a partir daí qualquer correção nelas é reconhecida sozinha.

**O que ela não faz:** não muda tradução, original, posição nem ordem, e mantém a data do arquivo, para a [Revisão de Legendas (3.1)](etapa-3.1-revisao-legendas.md) não passar a ver o cache como mais novo que a legenda. Só mexe nos caches que estão na lista, e os de karaokê também podem estar nela.

**Antes de aplicar:**

1. Atualize o KRONOS em todo computador que usa esta pasta de cache. Uma versão anterior a 16/12/2026 não abre os arquivos marcados: conforme a versão, ela para no episódio ou põe o arquivo de lado e traduz tudo de novo.
2. Feche o KRONOS.
3. Gere os arquivos do programa, como na [instalação](instalacao.md): `.\gradlew.bat build -x test`.

**O ensaio**, que não grava nada, na pasta do KRONOS:

```powershell
java "-Dstdout.encoding=UTF-8" "-Djava.util.logging.manager=org.jboss.logmanager.LogManager" -cp "build/quarkus-app/app/*;build/quarkus-app/lib/boot/*;build/quarkus-app/lib/main/*" org.traducao.projeto.traducaoCorrige.RegistrarRevisoesCLI --lista=revisoes.tsv
```

Ele mostra, por obra, quantas falas seriam marcadas e quantas registradas, e lista uma a uma as **divergentes**: falas cuja tradução, original ou posição no cache já não são os da lista. Essas ficam sem registro nenhum, porque ninguém sabe dizer de quem é o texto de agora. Confira-as à mão.

**Para gravar**, repita o comando com `--aplicar`. Cada arquivo que muda ganha antes uma cópia em `backups/traducao-cache/` e é relido depois. Rodar de novo não muda mais nada. Com uma lista maior, marca só o que faltava.

| Código de saída | O que quer dizer |
|---|---|
| 0 | a lista inteira foi atendida |
| 1 | sobrou fala divergente, ou algum arquivo não abriu ou mudou no meio. Os outros foram atendidos |
| 2 | nada foi examinado: argumento, lista ou pasta com problema |

**Para voltar a uma versão anterior do KRONOS**, rode com `--desfazer` (ensaio) e `--desfazer --aplicar`. Isso tira as marcas e as assinaturas de todos os arquivos da lista, inclusive as que você pôs depois, e as falas revisadas perdem a proteção.

**A lista** é uma tabela em UTF-8 separada por tabulação, com o cabeçalho `ARQUIVO`, `SHA256_DO_CACHE`, `INDICE`, `EVIDENCIA`, `ORIGINAL` e `VALOR`. O caminho é relativo à pasta `cache/` (o do karaokê começa com `karaoke/`, e no relatório todos eles somam numa linha só); os dois textos vão entre aspas, como no JSON. Um `-` em `INDICE` diz que o arquivo foi examinado e não tem revisão conhecida. Se o arquivo mudou depois de a lista ser feita, só as falas dela que continuam iguais são marcadas, e as outras ficam sem registro.

---

## Corrigi o cache e a legenda não mudou na Revisão de Legendas

**Sintoma:** a correção está no `.cache.json`, a 3.1 termina sem erro e a fala continua como antes.

**Causa raiz:** o console diz qual foi: o cache não foi encontrado, há mais de um candidato, o cache achado não é o desta legenda, ou a fala não pôde ser confirmada porque a legenda ganhou ou perdeu linhas depois da tradução. Há mais dois casos sem defeito: a legenda foi salva **depois** do cache (a versão mais nova vence), ou a revisão rodou em **Cache (sem EN)**, que não leva correções.

**Como resolver:** rode em **Ambos (EN + cache)** e siga o "O que fazer" do aviso. A tabela com cada mensagem está em [Revisão de Legendas](etapa-3.1-revisao-legendas.md#qual-cache-ela-usa-e-em-quais-falas).

---

## O episódio falha no fim com `[CACHE EM CONFLITO]`

**Sintoma:** o modelo traduziu, mas a legenda daquele arquivo não foi gravada, e apareceu um `.conflito_<instante UTC>.json` ao lado do cache. Os outros arquivos seguem.

**Causa raiz:** o `.cache.json` mudou (ou foi apagado) depois que a execução o leu: alguém corrigiu uma fala no editor, ou o mesmo episódio rodou em duas janelas. O KRONOS não grava por cima do que mudou.

**Como resolver:** siga os passos do aviso, que confere se o cache de agora ainda serve:

- **O aviso manda só rodar de novo:** salve e feche o editor e rode o arquivo **sem** marcar "Liberar proteção, refazer o cache". A correção entra na legenda, e só vai ao modelo o que não puder ser reaproveitado do cache. Não ponha o arquivo de conflito no lugar do cache.
- **O aviso diz que você pediu para refazer, ou que o cache é de outra lore ou modelo, ou que ele não abre:** só rodar de novo publicaria a tradução antiga ou deixaria a correção de fora. Copie a fala corrigida para o arquivo de conflito, mova o cache para outra pasta (sem apagar), renomeie o arquivo de conflito para o nome do cache e rode de novo, também **sem** marcar a caixa.

Só apague o `.conflito_` depois de conferir que a legenda está com a tradução que você quer. O passo a passo está em [Tradução Local](etapa-2.1-traducao-llm.md#quando-o-console-mostra-cache-em-conflito).

---

## LM Studio carregando dois modelos simultaneamente

**Sintoma:** ao rodar uma operação que usa o LLM, o LM Studio sobe uma **segunda instância** de modelo em memória (visível em `lms ps`), mesmo com apenas um modelo configurado como ativo.

**Causa raiz (histórica, já corrigida):** `/v1/models` (endpoint OpenAI-compatible) lista **todo o catálogo de modelos baixados**, não só o que está carregado em memória — não há garantia de ordenação por estado de carregamento. Uma versão anterior do adapter assumia que o primeiro item da lista era o modelo ativo; se essa suposição falhasse, o app enviava uma requisição de tradução para um id diferente do carregado, e o LM Studio fazia **auto-load (JIT)** desse outro modelo para atender o pedido.

**Correção aplicada:** `LlmClientAdapter` agora consulta a API estendida da LM Studio (`GET /api/v0/models`, fora do prefixo `/v1`), que expõe explicitamente o campo `state: "loaded"`/`"not-loaded"` por modelo — a fonte de verdade real. O catálogo `/v1/models` só é usado como fallback de melhor esforço se essa API não estiver disponível (ex.: servidor não é LM Studio).

**Se ainda acontecer:**
1. Confirme que `tradutor.llm.model` em `application.yml` está como `"current"` (nunca um id fixo — ver [Configuração](ref-configuracao.md)).
2. Confira também `tradutor.llm.modelo-recuperacao`: vazio (o padrão) desliga a segunda opinião; preenchido com um id, o LM Studio mantém **dois modelos residentes de propósito** — o de tradução e o de recuperação, consultado só na fala que o principal não conseguiu traduzir.
3. Rode `lms ps` no terminal para ver quantas instâncias estão de fato carregadas.
4. Verifique se duas operações do pipeline que usam o LLM não estão rodando **em paralelo** contra modelos diferentes carregados manualmente entre uma chamada e outra.

---

## Caixa de log mostrando ruído em vez do relatório esperado

**Sintoma:** o painel de [Análise de Mídia](etapa-1.1-analise-midia.md) (ou qualquer outro console da UI) mostra linhas de log de **outra operação** rodando em paralelo, misturadas com o que era esperado.

**Causa raiz (histórica, já corrigida):** o canal SSE ativo (`LogStreamService`) era um campo único compartilhado — quando duas operações em background rodavam ao mesmo tempo (ex.: uma tradução em andamento + uma análise disparada em paralelo), a troca de canal de uma "roubava" o console da outra.

**Correção aplicada:** o canal agora é armazenado em `ThreadLocal`, escopado por thread do executor — cada operação em background mantém seu próprio canal, mesmo com várias rodando simultaneamente.

![Console "Logs do Analisador" — mesma caixa de log de todos os painéis](../src/main/resources/static/img/screenshots/analise-midia.webp)

---

## Extração de legenda com formato inesperado

**Sintoma:** suspeita de que pedir um formato (ex.: ASS) resultou em extração de outro formato (ex.: PGS).

**Diagnóstico:** cada estratégia de extração (`ExtratorAssStrategy`, `ExtratorPgsStrategy`, `ExtratorSrtStrategy`, `ExtratorVobSubStrategy`) filtra as faixas **estritamente pelo codec do próprio formato** — não existe fallback cruzado entre formatos no motor de extração. Se nenhuma faixa do formato pedido existir, o vídeo é marcado como "sem legenda" e pulado, nunca substituído por outro formato. Ver [Extração de Legendas](etapa-1.2-extracao-legendas.md#como-o-motor-escolhe-a-faixa-certa).

O que **de fato** podia acontecer (e foi corrigido): se o campo `formato` da requisição chegasse vazio ou com um valor não reconhecido, o app caía silenciosamente para `ASS` como padrão. Hoje isso lança um erro `400` explícito em vez de mascarar o problema — ver `FormatoLegenda.fromString()`.

---

## A legenda em imagem não converte

Vale para a [1.5 Ler Legenda em Imagem](etapa-1.5-legendas-em-imagem.md). O que falta na máquina aparece ao clicar em **Procurar legendas**; o defeito de um arquivo aparece no console, durante a conversão, e os outros arquivos da pasta seguem.

**Falta algo na máquina.** A frase começa com `Não dá para converter nesta máquina:` e o botão de converter some.

| O que a frase diz | Causa | O que fazer |
|---|---|---|
| `O Windows desta máquina não tem o OCR em inglês (en-US)` | O idioma inglês não está instalado no Windows | Adicione o **Inglês (Estados Unidos)** em Configurações > Hora e idioma > Idioma e região e procure de novo. Como conferir está em [Instalação](instalacao.md#2-instalar-as-ferramentas-externas) |
| `esta máquina não tem o Windows PowerShell 5.1` | O KRONOS está rodando no [contêiner](ref-docker.md) ou em outro sistema que não é Windows | Converta no KRONOS que roda direto no Windows e use a legenda pronta onde quiser |
| `O dicionário de inglês não respondeu` | Falta o hunspell, ou o dicionário `en_US` dele | Rode `.\instalar-pre-requisitos.ps1`, feche o KRONOS e abra de novo |
| `não consegui ler as correções que você já fez` | O `cache/legendas-ocr/correcoes.json` está estragado. O KRONOS não mexe nele | Ponha no lugar a última cópia boa, que está em `backups/legendas-ocr/`. Sem cópia, mova o arquivo para outra pasta: a conversão segue, sem as correções antigas |

**O defeito é de um arquivo.**

| O que a frase diz | Causa | O que fazer |
|---|---|---|
| `Falta o arquivo … .sub ao lado de … .idx` | A legenda de DVD são dois arquivos | Deixe os dois na mesma pasta, com o mesmo nome |
| `tem mais de um idioma` | O `.idx` reúne várias legendas | Separe um arquivo para cada idioma. A [1.2 Extração](etapa-1.2-extracao-legendas.md) já tira do vídeo uma faixa só |
| `tem atraso escrito à mão` | Alguém escreveu um ajuste de tempo dentro do `.idx`, e cada programa soma esse ajuste de um jeito | Extraia a legenda do vídeo de novo |
| `está cortada ou corrompida a partir do byte …` | A extração ou a cópia parou no meio | Extraia de novo |
| `nenhuma imagem tem letra que dê para ver` | O arquivo pode estar sem as cores | Extraia de novo |
| `das N falas, … têm palavra que não é inglesa` | A faixa é de outro idioma | Escolha a faixa em inglês do vídeo |
| `outro arquivo da pasta tem o mesmo nome` | Um `.sup` e um `.idx` de mesmo nome dariam a mesma legenda | Renomeie um deles, ou converta só o que interessa |

**A tela não deixa mexer numa legenda.** `Mudada fora do KRONOS` quer dizer que ela foi editada em outro programa: termine lá e tire o `.parcial` do nome. `A legenda mudou desde que você abriu` quer dizer que o arquivo mudou no disco durante a revisão: clique em **Abrir de novo**, e as decisões das falas que continuam iguais voltam. Para trazer de volta uma fala tirada por engano, siga [este passo a passo](etapa-1.5-legendas-em-imagem.md#salvou-não-é-fala-por-engano).

---

## A tradução recusa a legenda lida de imagens

**Sintoma:** a 2.1 mostra `[ BLOQUEADO ] Legenda lida de imagens ainda com falas para revisar`, ou `ainda com fala por escrever`, e não traduz o arquivo.

**Causa raiz:** a revisão da 1.5 não terminou. No primeiro caso o arquivo ainda se chama `nome.parcial.ass`. No segundo, o `.parcial` foi tirado do nome à mão, mas a legenda ainda tem `[FALA NÃO LIDA]` no lugar de uma fala que o KRONOS viu e não conseguiu ler.

**Como resolver:** termine a revisão na [1.5](etapa-1.5-legendas-em-imagem.md#conferir-as-falas). Quando a última fala é decidida, ela grava `nome.ass`, que é a que se traduz. Se você prefere outro programa, troque cada `[FALA NÃO LIDA]` pela fala que aparece no vídeo e só então tire o `.parcial` do nome.

---

## Arquivo pulado de propósito na extração ou no remux

| Sintoma | Causa | O que fazer |
|---------|-------|-------------|
| A extração avisa `[IGNORADOS] N MKV(s) publicado(s) pelo remux (_PTBR.mkv)` | A pasta tem os vídeos originais **e** os MKVs que o 5.1 publicou; a saída do remux não é legenda de origem. Subpastas `_kronos_*` (cópia de trabalho e backup) também não são percorridas | Nada, se os originais estão lá. Para extrair de um `_PTBR.mkv`, copie-o para uma pasta só com MKVs publicados e extraia dessa pasta (a tela recusa arquivo avulso) |
| O remux deixa o especial `S00Exx` sem legenda | A legenda não traz temporada no nome e o lote tem o episódio regular de mesmo número: ela fica com o regular, nunca com o especial. Com temporada no vídeo e na legenda, as duas têm de ser iguais | Dê à legenda do especial o nome com `S00Exx`; o motivo aparece como aviso no console do remux, e o vídeo conta como "sem legenda" |

---

## Fonte vietnamita legada

**Sintoma:** a **4.1 Karaokê** (na simulação e na aplicação) reprova a legenda com `REPROVADO: fonte vietnamita antiga na legenda (...)`, ou o **5.1 Remuxer** pula o episódio com `fonte vietnamita antiga na legenda (...)` e não gera o MKV dele.

**Causa:** a legenda usa uma fonte de codificação antiga (TCVN3 — `.VnBook-Antiqua`, `.VnTime`, também sem o ponto — ou VNI, como `VNI-Times`), que desenha **outra letra** no lugar de "ç", "ã" e das maiúsculas acentuadas. A regra é única (`core.texto.FonteVietnamitaLegada`) e vale para todo estilo do cabeçalho e todo `\fn` dentro de `Dialogue:` ou `Comment:`.

**Como resolver:** rode a [1.3 Troca de Tipo de Legenda](etapa-1.3-troca-tipo-legenda.md) (Arial) na pasta das legendas e repita a 4.1 ou o remux.

---

## A fala está em bom português, mas diz outra coisa

**Sintoma:** a legenda lê bem e nenhum corretor acusa nada, mas a fala não combina com a cena.

**Causa:** é erro de sentido. Os corretores do KRONOS olham língua, concordância, nomes da obra e marcação. Nenhum deles entende o que o personagem quis dizer. Esse erro só aparece com o original ao lado.

**Como conferir:**

1. **Com a legenda inglesa:** procure primeiro dentro do próprio MKV, porque o [Remuxer](etapa-5.1-remuxer.md#guarde-a-legenda-original-dentro-do-mkv) mantém as faixas de origem. Se ela se perdeu, o texto original de cada fala também fica no cache da obra.
2. **Sem a legenda inglesa:** dá para transcrever o áudio japonês com um programa de reconhecimento de fala e ler o resultado ao lado da legenda. O KRONOS **não faz isso**; é um trabalho por fora.

Medido em 17/12/2026 num filme de 1h40 sem legenda inglesa, com o Whisper `large-v3` rodando na placa de vídeo: a transcrição levou 4 minutos, 949 das 1.282 linhas ganharam o japonês para comparar, e a leitura achou 23 falas com sentido errado. Três cuidados saíram daí:

- as outras 333 linhas, quase todas de batalha, letreiro ou música, ficaram **sem conferência**;
- não passe uma lista de nomes como dica: nos silêncios, o programa repete a lista como se fosse fala;
- a transcrição também erra. Ouça de novo o trecho duvidoso antes de mudar a legenda.

**Depois de corrigir:** faça a mesma mudança no cache da obra e [marque a revisão](#marcar-de-uma-vez-as-revisões-antigas-do-cache). Se a correção ficar só no arquivo, a próxima geração da legenda desfaz.

---

## Mangás e Novels

Os casos abaixo são da área de livros. O passo a passo dela está em [Mangás e Novels](modulo-novels.md).

### O TXT aparece com letras trocadas

**Sintoma:** a **N1 Obras** mostra duas amostras do mesmo trecho e pede para você escolher, ou recusa o arquivo com `O arquivo está em UTF-16`.

**Causa:** TXT antigo não diz como as letras foram gravadas. UTF-8 e Shift_JIS são os dois jeitos que o KRONOS lê.

**Como resolver:** escolha a amostra que dá para ler. No caso do UTF-16, abra no Bloco de Notas, use **Salvar como** e escolha UTF-8.

### O EPUB não abre

**Sintoma e causa:** a frase diz qual é o caso.

| Mensagem | Causa | O que fazer |
|----------|-------|-------------|
| `Este EPUB é protegido contra cópia (DRM).` | A loja vendeu o livro com proteção | O KRONOS não tira proteção. Use um arquivo sem ela |
| `O EPUB não tem texto, só imagens.` | O livro é digitalizado | O KRONOS ainda não lê texto dentro de imagem |
| `O EPUB está estragado` ou `incompleto` | O arquivo veio cortado ou com defeito | Baixe de novo e confira se ele abre em outro leitor |

### O livro é recusado por causa do idioma

**Sintoma:** o exame avisa `Não reconheci a língua do livro`, e a importação não aceita o volume.

**Causa:** o KRONOS traduz novels do japonês e do inglês. Livro em outro idioma, ou com quase nenhum texto, não é reconhecido.

**Como resolver:** use uma edição em japonês ou em inglês.

### O livro já está na estante

**Sintoma:** depois do exame, a tela diz em que série e volume o arquivo já está.

**Causa:** é o mesmo arquivo, byte por byte.

**Como resolver:** abra o volume que já existe. Para importar com outra divisão, use antes **Tirar da estante**: o volume vai para `acervo-novels/.removidas/`, e nada é apagado.

### Parágrafos ficam pendentes

**Sintoma:** a rodada termina com `deixou parágrafos pendentes`.

**Causa:** nenhuma das três tentativas serviu. O motivo aparece em cada parágrafo e, somado, no console.

**Como resolver:**

1. **`um nome do glossário não saiu com a grafia escolhida`**: confira o termo na **N2 Glossário**. Um nome muito curto pode aparecer dentro de outra palavra.
2. **`sobrou japonês na tradução`** ou **`sobrou palavra de outro idioma`**: traduza de novo; só os pendentes são tentados. O primeiro motivo vale também para japonês escrito com as nossas letras. Se voltar, o modelo lê mal esse trecho, e vale testar outro.
3. **`o modelo recusou o pedido`**: a causa é o conteúdo do trecho para aquele modelo. Outro modelo pode aceitar.

### A tela diz que há parágrafos de outra versão

**Sintoma:** a contagem do capítulo traz `de outra versão`, e **Traduzir** pergunta antes de refazer.

**Causa:** o modelo carregado mudou, ou mudou no glossário um nome que aparece naqueles parágrafos.

**Como resolver:** refaça se quiser o capítulo inteiro igual. Se não, continue só com os que faltam. A versão de antes fica copiada em `traducao/anteriores/`.

### O glossário mudou em outra aba

**Sintoma:** ao salvar, a tela avisa que o glossário mudou e não grava.

**Causa:** outra aba salvou depois que esta abriu.

**Como resolver:** copie o que você digitou, carregue o salvo pelo botão do aviso e aplique de novo. O glossário anterior fica em `glossario.anterior.json`.

---

## O tema claro não fica guardado

**Sintoma:** a tela volta ao escuro sempre que é aberta.

**Causa:** o tema fica guardado no navegador. Janela anônima, limpeza de dados ao fechar ou outro navegador começam do escuro. O endereço também conta: `localhost:8099` e `127.0.0.1:8099` guardam escolhas separadas.

**Como resolver:** use sempre o mesmo navegador e o mesmo endereço, com o armazenamento do site permitido.

Os consoles e os visores de texto ficam escuros nos dois temas de propósito: as cores das mensagens foram escolhidas para fundo escuro.

---

## Ainda com problemas?

1. Confira o [relatório de Análise de Mídia](etapa-1.1-analise-midia.md) do arquivo envolvido — ele geralmente aponta a causa raiz antes de qualquer outra etapa.
2. Verifique o log da execução em `logs/execucoes/kronos-<carimbo>.log` — um arquivo por execução, mantido por `kronos.log.retencao-dias` (7 dias) — e `logs/console-web.log`, que guarda o que passou pelo console da tela.
3. Verifique `logs/telemetria_compartilhada.json` (ou o painel [Telemetria](modulo-telemetria.md)) para o histórico de operações já executadas.

![Painel de Telemetria — histórico de operações, hits de cache e tokens](../src/main/resources/static/img/screenshots/telemetria.webp)

---

## Navegação

| Anterior | Próximo |
|----------|---------|
| [← Configuração](ref-configuracao.md) | [Voltar ao README →](../README.md) |

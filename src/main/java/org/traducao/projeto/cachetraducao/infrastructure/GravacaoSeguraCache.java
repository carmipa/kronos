package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * PROPÓSITO DE NEGÓCIO: porta pela qual passam as gravações de conteúdo do cache de tradução — fim
 * e parada no meio da Tradução Local, karaokê, cópia antes da retradução e manutenção do cache. O
 * cache guarda horas de GPU e as revisões feitas à mão; aqui, toda gravação que MUDA bytes deixa
 * antes uma cópia restaurável do que havia, troca o arquivo de forma atômica, relê o que ficou no
 * disco e acrescenta uma linha a um manifesto que só cresce. Nenhuma execução substitui trabalho
 * sem deixar o caminho de volta, e "quem mudou este cache, quando e a partir de quê" tem resposta.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Bytes idênticos aos do disco: não grava, não copia, não registra. Reexecutar uma obra sem
 *       mudança não produz enxurrada de backups nem altera a data do arquivo.</li>
 *   <li>O conteúdo que vai ser substituído é copiado ANTES da troca, a partir dos mesmos bytes
 *       lidos para a comparação, para
 *       {@code backups/traducao-cache/<obra>/<arquivo>.versoes/<UTC>_antes-de-<motivo>.bak}. A
 *       cópia é relida e conferida antes da troca; a criação é exclusiva (nunca sobrescreve um
 *       backup; colisão no mesmo milissegundo ganha sufixo) e o nome final só aparece com a cópia
 *       inteira. A extensão {@code .bak} impede que um varredor de {@code *.cache.json} tome a
 *       cópia por cache.</li>
 *   <li>A leitura que abre a gravação usa a política de tentativas de {@link ArquivoAtomicoUtil}:
 *       a trava passageira de antivírus ou indexador não derruba a gravação.</li>
 *   <li>A troca só acontece se o disco ainda tem exatamente os bytes que a execução leu
 *       ({@link CacheTraducaoService.VersaoLida}), ou se o arquivo continua ausente como estava.
 *       Senão é CONFLITO: o arquivo ativo fica com a versão de quem mexeu, sem nenhuma mudança, e o
 *       que a execução ia gravar vai para {@code <arquivo>.conflito_<UTC>.json}, ao lado dele. A
 *       comparação é pelo conteúdo: só a data de modificação diferente não é conflito. Disco que já
 *       tem o conteúdo pretendido também não é. Só a API antiga, que não carrega essa informação,
 *       grava sem conferência, e então a versão encontrada é copiada antes de ser substituída.</li>
 *   <li>Imediatamente antes de CADA tentativa de troca, o arquivo ativo é relido e comparado com
 *       o conteúdo que o backup da rodada protege: se mudou (outro programa gravou, inclusive
 *       durante as esperas entre tentativas), vale a regra acima. Entre essa conferência e o move
 *       resta uma janela de microssegundos, que só uma trava entre processos fecharia: quem gravar
 *       exatamente nela tem a versão substituída.</li>
 *   <li>A gravação de uma execução que parou no meio mantém a data de modificação que o cache tinha:
 *       a revisão de legendas leva o cache para a legenda quando ele é o mais novo dos dois, e um
 *       cache pela metade não pode passar à frente de uma legenda corrigida depois dele. A data é
 *       posta no temporário, antes da troca: não existe instante com o conteúdo novo e a data
 *       nova.</li>
 *   <li>Cópia já feita por quem chamou só dispensa a nova se for um arquivo comum dentro da raiz
 *       de backups, diferente do próprio cache e com EXATAMENTE os bytes atuais.</li>
 *   <li>Na manutenção, a fotografia da sessão guarda o estado anterior à operação inteira; se ela
 *       não guardar o conteúdo que vai ser substituído (o arquivo foi aberto de novo depois de mudar
 *       por fora, ou o nome da fotografia já estava ocupado por algo que a sessão não criou), esse
 *       conteúdo ganha backup próprio antes da troca.</li>
 *   <li>Temporários são gravados com escrita síncrona no disco antes de ganhar o nome final.
 *       Nome derivado do cache que passaria de 255 caracteres é abreviado (início do nome,
 *       {@code ~} e oito hexadecimais do SHA-256 do nome completo).</li>
 *   <li>Depois da troca, o arquivo é relido (com novas tentativas se a leitura falhar) e
 *       comparado byte a byte com o pretendido.</li>
 *   <li>O manifesto registra também as falhas, com o caminho do backup e a impressão digital
 *       (SHA-256) do backup, do conteúdo anterior e do que ficou no disco — na falha, o que ficou
 *       no disco é MEDIDO por uma releitura, e a leitura que falha vira {@value #NAO_VERIFICADO}.
 *       Uma linha que o manifesto recusa (planilha com o arquivo aberto) vai para
 *       {@value #NOME_MANIFESTO_PENDENTE} e entra no manifesto, na ordem, na próxima gravação. Um
 *       {@code LEIA-ME.txt} na raiz explica a pasta e a restauração à mão.</li>
 *   <li>Carimbos em UTC, vindos do {@link Clock}; nunca hora local.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Conflito lança {@link CacheEmConflito} com o caminho do {@code .conflito_}; se nem ele pôde ser
 * gravado, o sinal diz por quê, e o arquivo ativo continua intacto do mesmo jeito. Falha antes da
 * troca (leitura do cache, temporário, backup, data anterior que não pôde ser mantida, arquivo que
 * não para de mudar, troca recusada) lança
 * {@link IOException}, não troca o arquivo ativo, registra a falha no manifesto e guarda os bytes
 * novos ao lado do cache em {@code <arquivo>.nao-gravado_<UTC>.json}, citado na
 * mensagem — o trabalho feito não se perde. A mensagem e o manifesto dizem o que a releitura
 * encontrou no disco (como estava, já com o conteúdo novo, alterado por outro programa ou
 * ilegível). Uma morte do processo deixa o arquivo antigo ou o novo, nunca um parcial. Na
 * releitura: leitura que continua falhando lança sem restaurar ({@code conferencia_inconclusiva});
 * conteúdo que é JSON válido mas de outra gravação lança sem restaurar, para não desfazer o
 * trabalho alheio; conteúdo inválido devolve o anterior ao caminho ativo, com a data de modificação
 * anterior, e lança; a devolução também confere o disco antes e desiste se ele mudou de novo. As
 * cópias de diagnóstico ficam em {@code divergencias/}. Falha ao escrever no
 * manifesto e no pendente NÃO desfaz uma gravação conferida: vira log ERROR e aviso no console, e
 * o backup segue como evidência.
 */
final class GravacaoSeguraCache {

    private static final Logger log = LoggerFactory.getLogger(GravacaoSeguraCache.class);

    /** Motivo usado quando quem grava não diz qual operação é. */
    static final String MOTIVO_PADRAO = "gravacao";
    static final String NOME_MANIFESTO = "MANIFESTO.tsv";
    /** Linhas que o manifesto recusou (arquivo travado); entram nele na próxima gravação. */
    static final String NOME_MANIFESTO_PENDENTE = "MANIFESTO.pendente.tsv";
    static final String NOME_LEIA_ME = "LEIA-ME.txt";
    static final String EXTENSAO_BACKUP = ".bak";
    static final String SUFIXO_CACHE = ".cache.json";
    static final String SUFIXO_VERSOES = ".versoes";
    static final String PASTA_DIVERGENCIAS = "divergencias";
    static final String PREFIXO_ANTES = "antes-de-";
    static final String MARCA_NAO_GRAVADO = ".nao-gravado_";
    /** O que uma execução ia gravar quando o cache mudou no meio dela. */
    static final String MARCA_CONFLITO = ".conflito_";
    /** Depois de uma contagem de revisões: há também falas sem registro de quem as escreveu. */
    static final String PODE_HAVER_MAIS = "+?";
    static final String AUSENTE = "ausente";
    static final String NAO_VERIFICADO = "nao_verificado";
    static final String CABECALHO_MANIFESTO = String.join("\t", "utc", "motivo", "resultado", "cache",
        "backup", "sha256_backup", "sha256_antes", "sha256_depois", "entradas_antes", "entradas_depois",
        "humanas_antes", "humanas_depois");

    private static final DateTimeFormatter CARIMBO =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS'Z'").withZone(ZoneOffset.UTC);
    private static final int MAX_TENTATIVAS_NOME = 1000;
    private static final int MAX_MOTIVO = 40;
    private static final int MAX_RODADAS_ANTES_DA_TROCA = 3;
    private static final int MAX_LEITURAS_CONFERENCIA = 4;
    private static final long ESPERA_RELEITURA_MS = 50;
    private static final Object TRAVA_MANIFESTO = new Object();
    /** Maior nome de arquivo que o NTFS aceita, em unidades UTF-16 (as de {@link String#length}). */
    static final int MAX_NOME_ARQUIVO = 255;
    /**
     * Prefixo de temporário: {@link Files#createTempFile} acrescenta até 20 dígitos e
     * {@code .tmp}.
     */
    static final int MAX_PREFIXO_TEMPORARIO = MAX_NOME_ARQUIVO - 20 - ".tmp".length();
    /**
     * Parte do nome do cache no {@code .nao-gravado} e no {@code .conflito}, de marca mais curta:
     * sobra para a marca, o carimbo UTC, o sufixo de colisão ({@code _1000}) e {@code .json}.
     */
    static final int MAX_NOME_NO_NAO_GRAVADO = MAX_NOME_ARQUIVO - MARCA_NAO_GRAVADO.length()
        - "yyyyMMddTHHmmssSSSZ".length() - "_1000".length() - ".json".length();
    private static final int HEX_DO_NOME_ABREVIADO = 8;

    private static final String TEXTO_LEIA_ME = """
        Backups do cache de tradução do KRONOS
        ======================================

        Esta pasta guarda as versões anteriores dos arquivos *.cache.json. Toda gravação que muda o
        conteúdo de um cache copia antes, para cá, a versão que estava no disco.

        Onde fica cada coisa
        - <obra>/<arquivo>.versoes/<UTC>_antes-de-<operação>.bak
            a versão do cache que existia ANTES da operação indicada no nome. O nome traz o
            instante da cópia, em UTC; a data de modificação do .bak é a da versão guardada.
        - <obra>/<arquivo>.versoes/divergencias/
            cópias de diagnóstico de uma gravação que não pôde ser conferida (_encontrado = o que
            estava no disco; _pretendido = o que se quis gravar).
        - MANIFESTO.tsv
            uma linha por gravação (inclusive as que falharam), na ordem em que aconteceram:
            instante UTC, operação, resultado, caminho do cache, caminho do backup e as impressões
            digitais SHA-256 do backup (sha256_backup), do conteúdo anterior (sha256_antes) e do
            que ficou no disco (sha256_depois). Para ler numa planilha, abra uma CÓPIA: a planilha
            trava o arquivo aberto e o KRONOS deixa de conseguir escrever nele.
        - MANIFESTO.pendente.tsv
            linhas que não couberam no MANIFESTO.tsv porque ele estava travado (aberto numa
            planilha, por exemplo). Entram no manifesto, na mesma ordem, na próxima gravação.
        - Ao lado do próprio cache: <arquivo>.cache.json.nao-gravado_<UTC>.json
            conteúdo novo que NÃO pôde ser gravado. Guarda o trabalho feito para não se perder. Nome
            que passaria de 255 caracteres é abreviado: início do nome, "~" e oito caracteres de
            controle.
        - Ao lado do próprio cache: <arquivo>.cache.json.conflito_<UTC>.json
            o que uma execução ia gravar quando o cache mudou no meio dela (uma correção à mão, outra
            execução). O cache ficou com a versão de quem mexeu. Nenhuma tela lê este arquivo: veja
            "Quando o KRONOS avisa [CACHE EM CONFLITO]", abaixo.
        - Ao lado do próprio cache: arquivos *.tmp
            conteúdo novo de uma gravação que não chegou a ser trocada (o programa caiu ou foi
            fechado no meio). Trate como um .nao-gravado (confira antes que ele abre como JSON) ou
            apague.
        - Ao lado do próprio cache: arquivos .geracao_*.json e .corrompido_*.json
            cópias de versões antigas do KRONOS. Desde 15/12/2026 a tradução anterior a uma troca de
            lore ou de modelo também vem para cá, com "antes-de-troca-de-proveniencia" no nome, e um
            cache que não abre não é mais renomeado.
        - Na pasta vizinha backups/correcao-cache/<operação>_<hora local>/
            as telas de correção do cache (Google, revisão, limpeza, reforço) guardam ali a versão
            de antes da correção, uma por arquivo e por sessão; a coluna backup do manifesto
            aponta para lá.
        - Pastas sobrescrita_* (versões antigas do KRONOS): cópias feitas antes de uma retradução,
            com o nome original do cache.

        Como escolher a versão
        - Pelo instante UTC e pela operação, no MANIFESTO.tsv: a ordem das linhas é a ordem das
          gravações, e o sha256_antes de uma linha é o conteúdo que aquela gravação substituiu.
        - O SHA-256 confirma que o arquivo é aquele: o Get-FileHash do .bak tem de ser igual ao
          sha256_backup da linha. Nunca escolha só pelo nome ou pela data do arquivo.
        - As colunas humanas_antes e humanas_depois contam as falas revisadas por uma pessoa em cada
          versão. Se o número cai, aquela gravação tirou revisões, e a versão de antes ainda as tem.
          "+?" depois do número avisa que há também falas sem registro de quem escreveu, de um cache
          mais antigo que este registro (16/12/2026): pode haver revisões entre elas.

        Quando o KRONOS avisa [CACHE ILEGÍVEL]
        O episódio parou antes de usar o modelo e o cache ficou como estava, no mesmo lugar. O aviso
        diz a linha, a coluna e o motivo. Da saída que não perde nada à que perde:
        1. Conserte o arquivo no ponto indicado (o defeito costuma estar ali ou logo antes: uma
           vírgula, uma aspa, uma chave) e rode de novo. Nenhuma revisão se perde.
        2. Devolva uma versão desta pasta, como explicado abaixo. Perde-se o que mudou depois dela.
           Abra o .bak num editor antes: se o cache já estava quebrado quando foi copiado, a cópia
           também está, e vale a anterior.
        3. Para traduzir do zero, mova o cache para outra pasta, sem apagar. As revisões feitas nele
           deixam de valer.
        Se o aviso falar em versão mais nova do KRONOS, o arquivo está inteiro: atualize o programa e
        não mexa nele. [CACHE NÃO LIDO] é outra coisa: um programa está com o arquivo aberto.

        Quando o KRONOS avisa [CACHE EM CONFLITO]
        O cache mudou depois que a execução o leu, e o KRONOS não gravou por cima. O cache está com a
        versão de quem mexeu; o que a execução ia gravar está no .conflito_, ao lado dele. Siga os
        passos do aviso, que diz qual é o caso: eles mudam porque nem sempre basta rodar de novo.
        Antes de tudo, se foi você que mexeu, termine, salve e feche o editor. Um editor que fica
        aberto com a versão antiga desfaz o que o KRONOS gravar depois, se você salvar nele mais tarde.
        A) O aviso manda rodar de novo com o cache de agora.
           Rode aquele arquivo sem pedir para refazer o cache: a execução parte do cache como está.
           Para aproveitar uma fala do .conflito_, copie só a fala para o cache. NÃO ponha o .conflito_
           no lugar do cache: isso apaga o que mudou nele.
        B) O aviso manda usar o arquivo de conflito.
           Você tinha pedido para refazer a tradução, ou o cache de agora é de outra lore ou de outro
           modelo, ou não abre. Só rodar de novo publicaria a tradução antiga ou deixaria a correção
           de fora. Nesta ordem:
           1. Copie a fala corrigida no cache para a mesma fala do .conflito_ e salve. Se a fala não
              estiver nele, copie a entrada inteira, das chaves { às chaves }.
           2. Mova o cache para outra pasta, sem apagar.
           3. Renomeie o .conflito_ para o nome do cache.
           4. Rode de novo, sem pedir para refazer o cache.
        C) O aviso diz que o cache foi APAGADO ou movido.
           Se foi sem querer e não há outro no lugar, renomeie o .conflito_ para o nome do cache e
           rode de novo, sem pedir para refazer o cache.
        Só apague o .conflito_, ou o cache que você moveu, depois de conferir que a legenda está com a
        tradução que você quer.

        Como restaurar uma versão à mão
        Use o PowerShell e SEMPRE -LiteralPath: colchetes no caminho (comuns em nome de episódio)
        fazem Get-FileHash e Copy-Item falharem sem avisar. Caminho com mais de 260 caracteres
        também pede o PowerShell; o Explorer pode não abrir.
        1. Espere a fila do KRONOS terminar, ou feche o programa.
        2. Escolha a versão como explicado acima e confira o .bak:
             Get-FileHash -LiteralPath '<arquivo.bak>' -Algorithm SHA256
        3. OBRIGATÓRIO: guarde uma cópia do cache atual antes de restaurar (é o caminho de volta):
             Copy-Item -LiteralPath '<arquivo>.cache.json' -Destination '<arquivo>.cache.json.antes-da-restauracao'
        4. Copie o .bak por cima do cache:
             Copy-Item -LiteralPath '<arquivo.bak>' -Destination '<arquivo>.cache.json' -Force
        5. Confira que o cache restaurado é o .bak (os dois SHA-256 têm de ser iguais):
             Get-FileHash -LiteralPath '<arquivo>.cache.json' -Algorithm SHA256
        6. Atualize a data de modificação do cache e rode o episódio de novo, para a legenda passar
           a usar o cache restaurado:
             (Get-Item -LiteralPath '<arquivo>.cache.json').LastWriteTime = Get-Date
        Um .nao-gravado ou um divergencias/*_pretendido é um documento de cache completo e se
        restaura do mesmo jeito, MAS só quando o SHA-256 do cache atual for o sha256_antes da linha
        correspondente no manifesto (a da falha ou da divergência). Se for outro, o cache mudou
        depois daquela gravação, e copiar por cima perde essa mudança. Se a linha diz
        nao_verificado (o cache não pôde ser lido naquela hora), não há como confirmar: não
        restaure sem comparar o conteúdo à mão. Um .conflito_ NÃO segue esta regra: ele nunca vai por
        cima de um cache que existe, porque o cache é a versão de quem corrigiu. Quando o aviso manda
        usá-lo, o cache sai do lugar antes, movido para outra pasta.
        """;

    /**
     * PROPÓSITO DE NEGÓCIO: lê o arquivo ativo do cache — na carga, na comparação que abre a
     * gravação, na conferência antes de cada tentativa de troca, na medição depois de uma falha e
     * na conferência depois da troca. Existe para o teste simular o disco que muda, trava ou devolve
     * outra coisa, sem depender de corrida real.
     *
     * <p>INVARIANTES DO DOMÍNIO: em produção é {@link Files#readAllBytes}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException}; na carga, na comparação e antes
     * de cada tentativa de troca, a trava passageira é repetida pela política de
     * {@link ArquivoAtomicoUtil}; na medição depois de uma falha, não há nova tentativa; na
     * conferência depois da troca, a leitura é repetida antes de concluir qualquer coisa.
     */
    @FunctionalInterface
    interface LeitorDoArquivo {
        byte[] ler(Path arquivo) throws IOException;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê e aplica a data de modificação na gravação que promete não mudá-la.
     * Existe para o teste simular o volume que recusa a data.
     *
     * <p>INVARIANTES DO DOMÍNIO: em produção é {@link #DATA_DO_DISCO}. Nunca esconde a falha, ao
     * contrário de {@link #definirData}, que serve às cópias: numa cópia a data é informação; aqui
     * ela decide qual dos dois arquivos, cache ou legenda, tem a última palavra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException}, e a gravação não acontece.
     */
    interface DataDoArquivo {
        /**
         * PROPÓSITO DE NEGÓCIO: a data que o cache tem antes da gravação.
         * <p>INVARIANTES DO DOMÍNIO: só lê.
         * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException}.
         */
        FileTime ler(Path arquivo) throws IOException;

        /**
         * PROPÓSITO DE NEGÓCIO: põe a data anterior no temporário que vai tomar o lugar do cache.
         * <p>INVARIANTES DO DOMÍNIO: não muda o conteúdo.
         * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException}.
         */
        void definir(Path arquivo, FileTime data) throws IOException;
    }

    /** A data de verdade, no sistema de arquivos. */
    static final DataDoArquivo DATA_DO_DISCO = new DataDoArquivo() {
        @Override
        public FileTime ler(Path arquivo) throws IOException {
            return Files.getLastModifiedTime(arquivo);
        }

        @Override
        public void definir(Path arquivo, FileTime data) throws IOException {
            Files.setLastModifiedTime(arquivo, data);
        }
    };

    /**
     * PROPÓSITO DE NEGÓCIO: com que data o cache fica depois da gravação, que é o que diz à revisão de
     * legendas se ele pode passar por cima do que está na legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: quem grava escolhe; não há valor implícito.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; só carrega a escolha.
     */
    private enum DataDepoisDaGravacao {
        /** O instante da gravação: a execução terminou, ou alguém corrigiu o cache. */
        DE_AGORA,
        /** A que o arquivo já tinha: a execução parou no meio. Sem arquivo anterior, a de agora. */
        A_ANTERIOR
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a gravação fez, para quem chamou registrar e para o teste
     * conferir.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code gravou} falso só quando o conteúdo era idêntico;
     * {@code backup} nulo quando não havia arquivo anterior ou nada foi gravado; os sha256 são
     * hexadecimais minúsculos ou {@value #AUSENTE}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se constrói em caso de falha — a gravação lança.
     */
    record Resultado(boolean gravou, Path backup, String sha256Antes, String sha256Depois) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um dos lados (antes ou depois) de uma linha do manifesto.
     *
     * <p>INVARIANTES DO DOMÍNIO: impressão digital, contagem de entradas e contagem de falas revisadas do
     * mesmo conteúdo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica — só carrega valores.
     */
    private record Lado(String sha256, String entradas, String humanas) {
        static final Lado NAO_LIDO = new Lado(NAO_VERIFICADO, NAO_VERIFICADO, NAO_VERIFICADO);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que uma releitura do arquivo ativo encontrou depois de uma falha —
     * a base do "o que ficou no disco" da mensagem e do manifesto.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code lida} falso quando a releitura falhou (então
     * {@code bytes} é nulo e nada se afirma sobre o disco); {@code lida} verdadeiro com
     * {@code bytes} nulo quando o arquivo não existe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica — só carrega valores.
     */
    private record Medicao(boolean lida, byte[] bytes) {
        static final Medicao ILEGIVEL = new Medicao(false, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a cópia que protege o conteúdo substituído numa gravação da manutenção
     * e o resultado que o manifesto registra por causa dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code resultado} é {@code gravado} quando a fotografia da sessão
     * protege; {@code gravado_apos_alteracao_externa} quando o cache mudou fora da correção;
     * {@code gravado_com_fotografia_ocupada} quando o nome da fotografia estava ocupado por algo que
     * a sessão não criou e que não guarda o conteúdo atual.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica — só carrega valores.
     */
    private record ProtecaoDaSessao(Path backup, String resultado) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: avisa, de dentro da conferência que antecede cada tentativa de troca,
     * que o arquivo ativo não é mais o que o backup da rodada protege — outro programa gravou.
     * Carrega o que foi encontrado, para a rodada seguinte preservá-lo antes de substituí-lo.
     *
     * <p>INVARIANTES DO DOMÍNIO: é {@link IOException} comum, NUNCA a forma transitória
     * ({@link java.nio.file.FileSystemException} exata ou {@link java.nio.file.AccessDeniedException}):
     * a política de tentativas aborta na hora, sem mover; {@code encontrado} nulo significa arquivo
     * apagado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica — é o próprio sinal; nunca sai da porta
     * (a gravação o trata como conflito; sem conferência, como alteração a preservar).
     */
    private static final class CacheMudouAntesDaTroca extends IOException {
        private static final long serialVersionUID = 1L;
        private final byte[] encontrado;

        /**
         * PROPÓSITO DE NEGÓCIO: monta o sinal com o conteúdo encontrado no disco.
         *
         * <p>INVARIANTES DO DOMÍNIO: guarda a referência recebida, sem copiar — é uso interno.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        CacheMudouAntesDaTroca(Path arquivo, byte[] encontrado) {
            super("o cache " + arquivo + " mudou depois da cópia de segurança e antes da troca");
            this.encontrado = encontrado;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o conteúdo que outro programa deixou no disco.
         *
         * <p>INVARIANTES DO DOMÍNIO: nulo quando o arquivo foi apagado.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        byte[] encontrado() {
            return encontrado;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: avisa que o cache não é mais o que a execução leu, e que por isso nada
     * foi gravado por cima. Leva o que a tela precisa dizer: o que houve com o arquivo, o que há nele
     * agora e onde ficou o que a execução ia gravar.
     *
     * <p>INVARIANTES DO DOMÍNIO: quando sobe, o arquivo ativo não foi tocado; {@code guardado} nulo
     * só quando nem ao lado do cache o resultado pôde ser guardado, e então
     * {@code motivoDeNaoGuardar} diz por quê. Não sai da fatia: cada serviço o converte na mensagem
     * da sua tela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica — é o próprio sinal; as tentativas de guardar
     * que falharam seguem suprimidas nele.
     */
    static final class CacheEmConflito extends IOException {
        private static final long serialVersionUID = 1L;
        private final transient Path arquivo;
        private final transient Path guardado;
        private final String oQueHouve;
        private final String motivoDeNaoGuardar;
        private final transient byte[] noDisco;

        /**
         * PROPÓSITO DE NEGÓCIO: monta o sinal com a frase que descreve a mudança.
         *
         * <p>INVARIANTES DO DOMÍNIO: três casos, pelo que a execução leu e pelo que o disco tem:
         * arquivo que mudou, que foi apagado e que não existia. O caminho fica no fim da mensagem.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        private CacheEmConflito(Path arquivo, boolean existiaNaLeitura, byte[] noDisco, Path guardado,
                String motivoDeNaoGuardar) {
            super(nomeOu(arquivo) + " " + descrever(existiaNaLeitura, noDisco != null) + ". O KRONOS não gravou por "
                + "cima; o resultado desta gravação " + (guardado == null
                    ? "NÃO pôde ser guardado: " + motivoDeNaoGuardar
                    : "foi guardado em: " + paraTela(guardado)));
            this.arquivo = arquivo;
            this.guardado = guardado;
            this.oQueHouve = descrever(existiaNaLeitura, noDisco != null);
            this.motivoDeNaoGuardar = motivoDeNaoGuardar;
            this.noDisco = noDisco;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o que aconteceu com o arquivo, para continuar o nome dele na frase.
         *
         * <p>INVARIANTES DO DOMÍNIO: não afirma quem mexeu, porque isso não é medido.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        private static String descrever(boolean existiaNaLeitura, boolean existeAgora) {
            if (!existeAgora) {
                return "foi apagado ou movido depois que esta execução o leu";
            }
            return existiaNaLeitura
                ? "mudou depois que esta execução o leu: foi corrigido à mão, ou outra execução gravou nele"
                : "não existia quando esta execução começou e agora existe: outra execução o gravou, ou alguém "
                    + "o pôs ali";
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o cache que não foi trocado.
         * <p>INVARIANTES DO DOMÍNIO: caminho absoluto.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        Path arquivo() {
            return arquivo;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: onde ficou o que a execução ia gravar.
         * <p>INVARIANTES DO DOMÍNIO: nulo quando não pôde ser guardado.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        Path guardado() {
            return guardado;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o que houve com o arquivo, em palavras de quem usa.
         * <p>INVARIANTES DO DOMÍNIO: continua a frase começada pelo nome do arquivo, sem ponto final.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        String oQueHouve() {
            return oQueHouve;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: por que o resultado não pôde ser guardado.
         * <p>INVARIANTES DO DOMÍNIO: nulo quando foi guardado.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        String motivoDeNaoGuardar() {
            return motivoDeNaoGuardar;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o conteúdo que provocou o conflito, para a tela dizer se rodar de novo
         * o aproveitaria.
         * <p>INVARIANTES DO DOMÍNIO: os bytes da conferência, sem reler o disco; nulo quando o arquivo
         * foi apagado ou movido, caso em que o resultado guardado pode tomar o lugar sem apagar nada.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        byte[] noDisco() {
            return noDisco;
        }
    }

    private final Supplier<Path> raizBackup;
    private final ObjectMapper leitorJson;
    private final Clock relogio;
    private final LeitorDoArquivo leitor;
    private final DataDoArquivo datas;
    /** Por fotografia de sessão: impressão digital do último conteúdo que esta porta gravou. */
    private final Map<Path, String> ultimoGravadoNaSessao = new ConcurrentHashMap<>();

    /**
     * PROPÓSITO DE NEGÓCIO: monta a porta com a raiz de backups, o relógio, o leitor do arquivo e a
     * data de modificação explícitos, para o teste isolar cada um.
     *
     * <p>INVARIANTES DO DOMÍNIO: nenhuma dependência é opcional; a raiz é resolvida a cada
     * gravação, não capturada aqui.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência nula lança {@link NullPointerException}.
     */
    GravacaoSeguraCache(Supplier<Path> raizBackup, ObjectMapper leitorJson, Clock relogio,
            LeitorDoArquivo leitor, DataDoArquivo datas) {
        this.raizBackup = Objects.requireNonNull(raizBackup, "raizBackup");
        this.leitorJson = Objects.requireNonNull(leitorJson, "leitorJson");
        this.relogio = Objects.requireNonNull(relogio, "relogio");
        this.leitor = Objects.requireNonNull(leitor, "leitor");
        this.datas = Objects.requireNonNull(datas, "datas");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a porta de produção — backups em {@code backups/traducao-cache} sob a
     * raiz operacional do KRONOS, relógio UTC do sistema, leitura e data direto do disco.
     *
     * <p>INVARIANTES DO DOMÍNIO: a raiz vem de {@link DiretorioBaseKronos} a cada gravação, para a
     * suíte de testes (raiz redirecionada) nunca escrever em {@code ./backups} real.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code leitorJson} nulo lança
     * {@link NullPointerException}.
     */
    static GravacaoSeguraCache padrao(ObjectMapper leitorJson) {
        return new GravacaoSeguraCache(
            () -> DiretorioBaseKronos.resolver("backups", "traducao-cache"),
            leitorJson, Clock.systemUTC(), Files::readAllBytes, DATA_DO_DISCO);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava o cache de um episódio deixando a versão anterior restaurável —
     * o caminho do fim da Tradução Local e de todas as gravações do karaokê.
     *
     * <p>INVARIANTES DO DOMÍNIO: conteúdo idêntico não grava; disco que não é mais a versão lida
     * não é trocado; conteúdo diferente copia o anterior antes da troca, salvo quando
     * {@code copiaJaFeita} é uma cópia válida com exatamente os bytes atuais; a troca é atômica,
     * conferida por releitura e registrada no manifesto, e {@code versaoLida} passa a ser a que esta
     * gravação deixou no disco.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que mudou lança {@link CacheEmConflito}; o resto lança
     * {@link IOException}; ver a classe para o estado que fica em cada etapa.
     *
     * @param destino caminho ativo do cache
     * @param novos bytes a gravar
     * @param motivo operação que grava (vai no nome do backup e no manifesto)
     * @param copiaJaFeita cópia do estado atual feita por quem chama, ou {@code null}
     * @param versaoLida a versão do cache que alimentou a execução
     */
    Resultado gravar(Path destino, byte[] novos, String motivo, Path copiaJaFeita,
            CacheTraducaoService.VersaoLida versaoLida) throws IOException {
        return gravarInterno(destino, novos, motivo, copiaJaFeita, false, DataDepoisDaGravacao.DE_AGORA, versaoLida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o que a Tradução Local já tinha quando parou no meio. O conteúdo
     * muda, mas o cache não fica mais novo que a legenda por isso: uma execução interrompida não pode
     * fazer a revisão de legendas trocar o que foi corrigido na legenda pelo que está no cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: as mesmas de {@link #gravar}, e o arquivo fica com a data de modificação
     * que tinha antes desta gravação, inclusive a de um cache já mais novo que a legenda. Não havendo
     * arquivo anterior, não há data a manter: é igual a {@link #gravar}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: as mesmas de {@link #gravar}; data anterior que não pôde ser lida
     * ou posta no temporário também lança {@link IOException} antes da troca, com o cache intacto e o
     * conteúdo novo guardado ao lado dele.
     *
     * @param destino caminho ativo do cache
     * @param novos bytes a gravar
     * @param motivo operação que grava (vai no nome do backup e no manifesto)
     * @param copiaJaFeita cópia do estado atual feita por quem chama, ou {@code null}
     * @param versaoLida a versão do cache que alimentou a execução
     */
    Resultado gravarMantendoAData(Path destino, byte[] novos, String motivo, Path copiaJaFeita,
            CacheTraducaoService.VersaoLida versaoLida) throws IOException {
        return gravarInterno(destino, novos, motivo, copiaJaFeita, false, DataDepoisDaGravacao.A_ANTERIOR, versaoLida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava uma correção da manutenção do cache (revisão, Google, limpeza,
     * reforço), cuja unidade de restauração é a FOTOGRAFIA da sessão: o estado do arquivo antes da
     * primeira gravação daquela operação.
     *
     * <p>INVARIANTES DO DOMÍNIO: mesmas da {@link #gravar}, exceto o backup: na primeira gravação
     * que muda o conteúdo, a fotografia é escrita em {@code backupDaSessao} a partir dos MESMOS
     * bytes lidos para a comparação (criação exclusiva, conferida); se ela já existe, não é
     * tocada. Checkpoint seguinte que encontra no disco o que a própria sessão gravou não cria
     * outra cópia e não é conflito, porque {@code versaoLida} avança a cada gravação; encontrando
     * outra coisa, é conflito e nada é trocado. A manutenção corrige arquivo existente — arquivo
     * ausente não é recriado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que mudou ou sumiu depois de lido lança
     * {@link CacheEmConflito}; o resto lança {@link IOException} — fotografia igual ao próprio cache,
     * fotografia ou backup que não puderam ser escritos (o arquivo ativo fica intacto) ou falha na
     * troca e na conferência.
     */
    Resultado gravarComBackupDaSessao(Path destino, byte[] novos, String motivo, Path backupDaSessao,
            CacheTraducaoService.VersaoLida versaoLida) throws IOException {
        Objects.requireNonNull(backupDaSessao, "backupDaSessao");
        return gravarInterno(destino, novos, motivo, backupDaSessao, true, DataDepoisDaGravacao.DE_AGORA, versaoLida);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda uma cópia do cache SEM gravar nada nele — a geração anterior de
     * um cache cuja lore ou cujo modelo mudou, e a que uma retradução liberada vai ignorar —, a
     * partir dos bytes que quem chama acabou de ler.
     *
     * <p>INVARIANTES DO DOMÍNIO: a cópia tem exatamente {@code conteudo}, sem reler o arquivo: o que
     * se guarda é o que foi lido; o arquivo ativo nunca é removido nem alterado; mesmo lugar, nome em
     * UTC, criação exclusiva e conferência dos backups, e linha {@code copia} no manifesto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} sem tocar no arquivo ativo.
     *
     * @return a cópia criada
     */
    Path preservarCopia(Path destino, byte[] conteudo, String motivoBruto) throws IOException {
        Path arquivo = destino.toAbsolutePath().normalize();
        String motivo = motivoSeguro(motivoBruto);
        Instant agora = relogio.instant();
        Path copia = preservar(arquivo, conteudo, motivo, agora, dataDe(arquivo));
        registrar(agora, motivo, "copia", arquivo, copia, lado(conteudo), lado(conteudo));
        return copia;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a leitura de um cache por quem vai usá-lo (tradução, karaokê,
     * manutenção), com a mesma paciência da gravação: a trava de alguns décimos de segundo de um
     * antivírus ou indexador não pode parar um episódio.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code null} só para arquivo que não existe; os bytes vêm de uma
     * leitura só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} cuja mensagem é o motivo do
     * sistema entre parênteses e, quando houve repetição, quantas tentativas foram feitas.
     */
    byte[] lerComTentativas(Path destino) throws IOException {
        Path arquivo = destino.toAbsolutePath().normalize();
        AtomicInteger tentativas = new AtomicInteger();
        try {
            return ArquivoAtomicoUtil.executarComTentativas(() -> {
                tentativas.incrementAndGet();
                return lerSeExistir(arquivo);
            });
        } catch (IOException e) {
            throw new IOException("(" + motivoDoSistema(e) + ")" + (tentativas.get() > 1
                ? ", mesmo depois de " + tentativas.get() + " tentativas" : ""), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: por que o sistema recusou o arquivo, sem repetir o caminho — a mensagem
     * de {@link AccessDeniedException}, por exemplo, é só o caminho e não diz nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca devolve vazio nem nulo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem motivo conhecido, devolve o nome do erro.
     */
    private static String motivoDoSistema(Throwable e) {
        String motivo = e instanceof FileSystemException f ? f.getReason() : e.getMessage();
        if (motivo != null && !motivo.isBlank()) {
            return motivo.strip();
        }
        return e instanceof AccessDeniedException ? "acesso negado" : e.getClass().getSimpleName();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a saída "devolver uma versão anterior" na mensagem de um cache que não
     * abre, com a pasta onde ela está. Mandar procurar numa pasta vazia faz o operador concluir que
     * perdeu tudo e apagar o arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a pasta é a mesma que a gravação calcula para este arquivo; só conta
     * como cópia um {@value #EXTENSAO_BACKUP}; sem cópia ali, aponta a pasta das telas de correção
     * do cache, que guardam o "antes" em outro lugar, se ela existir. O caminho fica no fim do texto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem cópia em nenhum dos dois lugares devolve
     * {@code null}; pasta que não pode ser consultada vira um pedido para conferi-la.
     */
    String comoDevolverVersaoAnterior(Path destino) {
        try {
            Path raiz = raiz();
            Path pasta = pastaDoArquivo(raiz, destino.toAbsolutePath().normalize());
            if (temCopia(pasta)) {
                return "devolva uma versão anterior que esteja boa (o " + NOME_LEIA_ME + " da pasta de backups "
                    + "explica como). Elas estão em: " + paraTela(pasta);
            }
            Path dasTelas = raiz.resolveSibling("correcao-cache");
            return Files.isDirectory(dasTelas)
                ? "a tradução não guardou nenhuma versão anterior deste arquivo; se ele já passou por uma tela "
                    + "de correção do cache, devolva a cópia de antes dela. Procure em: " + paraTela(dasTelas)
                : null;
        } catch (IOException | RuntimeException e) {
            log.warn("Pasta de versões do cache {} não pôde ser consultada: {}", destino, e.getMessage());
            return "confira se há versão anterior na pasta de backups do cache, que não pôde ser consultada agora";
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: responde se uma pasta de versões tem ao menos uma cópia.
     *
     * <p>INVARIANTES DO DOMÍNIO: pasta ausente não tem cópia; {@code divergencias/} não conta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro ao listar propaga.
     */
    private static boolean temCopia(Path pasta) throws IOException {
        if (!Files.isDirectory(pasta)) {
            return false;
        }
        try (DirectoryStream<Path> copias = Files.newDirectoryStream(pasta, "*" + EXTENSAO_BACKUP)) {
            return copias.iterator().hasNext();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve um caminho do jeito que o operador pode copiar da tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: absoluto e com barras normais, um formato só em toda mensagem que
     * cita cópia do cache. O Windows aceita as duas barras.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para caminho já resolvido.
     */
    static String paraTela(Path caminho) {
        return caminho.toAbsolutePath().normalize().toString().replace('\\', '/');
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a sequência única das três portas de gravação: ler e comparar,
     * preparar o temporário, preservar, acertar a data, conferir e trocar, conferir de novo, registrar.
     *
     * <p>INVARIANTES DO DOMÍNIO: a leitura que abre a gravação usa a política de tentativas de
     * {@link ArquivoAtomicoUtil} (trava passageira não derruba a gravação); os bytes anteriores
     * servem para a comparação, para o backup e para a restauração. Ordem da decisão, na abertura e
     * a cada tentativa de troca: disco já com o conteúdo pretendido não grava; disco que não é mais a
     * {@code versaoLida} é conflito ({@link #emConflito}), sem troca; o resto segue. Imediatamente
     * antes de cada tentativa de troca o disco é relido e comparado com o conteúdo protegido pelo
     * backup da rodada; se mudou, a cópia já feita entra no manifesto
     * ({@code copia_cache_mudou_antes_da_troca}) e, só na gravação sem conferência, a rodada se
     * repete com a versão nova (no máximo {@value #MAX_RODADAS_ANTES_DA_TROCA} rodadas). Um único
     * instante carimba backup e manifesto. {@code versaoLida} só avança depois de o disco ter sido
     * conferido. Etapas, na ordem: {@code na_leitura}, {@code na_preparacao}, {@code no_backup},
     * {@code na_data} (só quando a data anterior se mantém), {@code na_troca} (conferência e move) e
     * {@code cache_mudando_durante_a_gravacao}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o conflito sobe como {@link CacheEmConflito} e não passa
     * pelo tratamento de falha abaixo; falha até a troca, inclusive na leitura inicial esgotada,
     * registra {@code falha_<etapa>} no manifesto — com o lado "antes" {@value #NAO_VERIFICADO}
     * quando a leitura inicial não se completou e o lado "depois" medido por uma releitura —,
     * guarda os bytes novos em {@code .nao-gravado_<UTC>.json} e lança {@link IOException} citando
     * a cópia e dizendo o que a releitura encontrou; falha na conferência depois da troca segue
     * {@link #conferir}.
     */
    private Resultado gravarInterno(Path destino, byte[] novos, String motivoBruto, Path copia,
            boolean modoSessao, DataDepoisDaGravacao data, CacheTraducaoService.VersaoLida versaoLida)
            throws IOException {
        Objects.requireNonNull(destino, "destino");
        Objects.requireNonNull(novos, "novos");
        Objects.requireNonNull(versaoLida, "versaoLida");
        Path arquivo = destino.toAbsolutePath().normalize();
        String motivo = motivoSeguro(motivoBruto);
        Instant agora = relogio.instant();
        String etapa = "na_leitura";
        String resultadoGravado = "gravado";
        byte[] antigos = null;
        boolean antigosLidos = false;
        Path fotografia = null;
        FileTime dataAnterior = null;
        Path backup = null;
        Path temporario = null;
        IOException falha = null;
        try {
            antigos = ArquivoAtomicoUtil.executarComTentativas(() -> lerSeExistir(arquivo));
            antigosLidos = true;
            if (antigos != null && Arrays.equals(antigos, novos)) {
                log.info("Cache {} sem mudança de conteúdo ({}): nada gravado, nenhuma cópia criada.",
                    arquivo, motivo);
                versaoLida.avancarPara(antigos);
                String sha = sha256(antigos);
                return new Resultado(false, null, sha, sha);
            }
            if (!versaoLida.continuaNoDisco(antigos)) {
                throw emConflito(arquivo, novos, antigos, versaoLida, temporario, agora, motivo);
            }
            if (antigos == null && modoSessao) {
                throw new IOException("O cache " + arquivo + " não existe mais: a manutenção corrige um "
                    + "arquivo existente e não o recria.");
            }
            fotografia = modoSessao ? validarFotografia(copia, arquivo) : null;
            Path copiaPrevia = modoSessao ? null : copiaPreviaValida(copia, arquivo);
            dataAnterior = antigos == null ? null : dataDaVersao(arquivo, data);
            etapa = "na_preparacao";
            temporario = gravarTemporario(arquivo.getParent(), nomeOu(arquivo), novos);
            for (int rodada = 1; ; rodada++) {
                etapa = "no_backup";
                if (antigos != null) {
                    if (modoSessao) {
                        ProtecaoDaSessao protecao =
                            protegerNaSessao(arquivo, antigos, fotografia, motivo, agora, dataAnterior);
                        backup = protecao.backup();
                        if (!"gravado".equals(protecao.resultado())) {
                            resultadoGravado = protecao.resultado();
                        }
                    } else if (copiaPrevia != null && mesmoConteudo(copiaPrevia, antigos)) {
                        backup = copiaPrevia;
                    } else {
                        backup = preservar(arquivo, antigos, motivo, agora, dataAnterior);
                        System.out.println("[CACHE] Versão anterior de " + nomeOu(arquivo)
                            + " guardada em " + backup);
                    }
                }
                if (data == DataDepoisDaGravacao.A_ANTERIOR && antigos != null) {
                    etapa = "na_data";
                    manterData(temporario, dataAnterior);
                }
                etapa = "na_troca";
                byte[] protegido = antigos;
                byte[] atual;
                try {
                    ArquivoAtomicoUtil.substituirAtomico(temporario, arquivo,
                        () -> exigirDiscoIgual(arquivo, protegido));
                    break;
                } catch (CacheMudouAntesDaTroca mudou) {
                    atual = mudou.encontrado();
                }
                if (backup != null) {
                    registrar(agora, motivo, "copia_cache_mudou_antes_da_troca", arquivo, backup,
                        lado(antigos), lado(atual));
                }
                if (atual != null && Arrays.equals(atual, novos)) {
                    log.info("O cache {} passou a ter exatamente o conteúdo pretendido: nada gravado.", arquivo);
                    versaoLida.avancarPara(atual);
                    String sha = sha256(atual);
                    return new Resultado(false, null, sha, sha);
                }
                if (!versaoLida.continuaNoDisco(atual)) {
                    throw emConflito(arquivo, novos, atual, versaoLida, temporario, agora, motivo);
                }
                if (rodada >= MAX_RODADAS_ANTES_DA_TROCA) {
                    etapa = "cache_mudando_durante_a_gravacao";
                    throw new IOException("o cache mudou " + rodada + " vezes enquanto era gravado");
                }
                log.warn("O cache {} mudou entre a comparação e a troca (outro programa gravou); a versão "
                    + "nova também será preservada antes de ser substituída.", arquivo);
                antigos = atual;
                dataAnterior = antigos == null ? null : dataDaVersao(arquivo, data);
                if (antigos == null && modoSessao) {
                    throw new IOException("O cache " + arquivo + " foi apagado durante a correção: a "
                        + "manutenção não o recria.");
                }
            }
        } catch (CacheEmConflito conflito) {
            // já guardado, registrado e avisado: não é falha de gravação e não pode virar uma
            falha = conflito;
            throw conflito;
        } catch (IOException | RuntimeException e) {
            Medicao medida = medirDisco(arquivo);
            Path naoGravado = guardarNaoGravado(arquivo, novos, temporario, agora, e);
            String mensagem = "Não foi possível gravar o cache " + arquivo + " (falha " + etapa.replace('_', ' ')
                + ": " + e.getMessage() + "). " + situacaoDoDisco(medida, antigosLidos, antigos, novos)
                + "; o conteúdo novo "
                + (naoGravado == null ? "NÃO pôde ser guardado (veja o log)" : "foi guardado em " + naoGravado)
                + (backup == null ? "." : "; versão anterior em " + backup + ".");
            registrar(agora, motivo, "falha_" + etapa + " nao_gravado=" + (naoGravado == null ? "nenhum" : naoGravado),
                arquivo, backup, antigosLidos ? lado(antigos) : Lado.NAO_LIDO,
                medida.lida() ? lado(medida.bytes()) : Lado.NAO_LIDO);
            log.error(mensagem);
            System.out.println("[CACHE] ERRO: " + mensagem);
            falha = new IOException(mensagem, e);
            throw falha;
        } finally {
            apagarTemporario(temporario, falha);
        }
        conferir(arquivo, novos, antigos, motivo, backup, agora, dataAnterior);
        versaoLida.avancarPara(novos);
        if (modoSessao) {
            ultimoGravadoNaSessao.put(fotografia, sha256(novos));
        }
        registrar(agora, motivo, resultadoGravado, arquivo, backup, lado(antigos), lado(novos));
        return new Resultado(true, backup, antigos == null ? AUSENTE : sha256(antigos), sha256(novos));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: trata o cache que mudou depois de lido sem perder nenhum dos dois lados:
     * a correção de quem mexeu fica onde está, e as horas de modelo desta execução vão para um
     * arquivo ao lado.
     *
     * <p>INVARIANTES DO DOMÍNIO: não toca no arquivo ativo e não faz backup dele, porque ele não vai
     * ser substituído; a linha do manifesto sai com a coluna de backup vazia e os dois lados iguais
     * ao que está no disco. O aviso vai ao console aqui porque há caminho (a queda do servidor no
     * karaokê) em que a exceção segue só suprimida em outra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança — devolve o sinal para quem chama lançar; com o
     * resultado impossível de guardar, o sinal leva o motivo e as tentativas suprimidas.
     *
     * @param encontrado o que está no disco agora; nulo quando o arquivo não existe
     * @param temporario o resultado já escrito em disco, ou {@code null} quando ainda não foi
     */
    private CacheEmConflito emConflito(Path arquivo, byte[] novos, byte[] encontrado,
            CacheTraducaoService.VersaoLida versaoLida, Path temporario, Instant agora, String motivo) {
        IOException recusas = new IOException("o resultado não pôde ser guardado ao lado do cache");
        Path guardado = guardarAoLado(arquivo, novos, temporario, agora, recusas, MARCA_CONFLITO);
        Throwable[] causas = recusas.getSuppressed();
        CacheEmConflito conflito = new CacheEmConflito(arquivo, versaoLida.existia(), encontrado, guardado,
            guardado == null ? motivoDoSistema(causas[causas.length - 1]) : null);
        for (Throwable causa : causas) {
            conflito.addSuppressed(causa);
        }
        registrar(agora, motivo, "conflito_mudou_desde_a_carga conflito=" + (guardado == null ? "nenhum" : guardado),
            arquivo, null, lado(encontrado), lado(encontrado));
        log.warn("Cache em conflito ({}), nada foi trocado: {}", arquivo, conflito.getMessage());
        System.out.println("[CACHE EM CONFLITO] " + conflito.getMessage());
        return conflito;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conferência que antecede cada tentativa de troca — o disco ainda é
     * o conteúdo que o backup desta rodada protege? Sem ela, uma edição feita durante as esperas
     * entre tentativas seria substituída sem cópia e o manifesto registraria o "antes" errado.
     *
     * <p>INVARIANTES DO DOMÍNIO: só lê; arquivo ausente conta como conteúdo nulo (igual ao
     * protegido só quando não havia anterior).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conteúdo diferente lança {@link CacheMudouAntesDaTroca}
     * (não transitória: a troca aborta na hora, sem mover); erro de leitura propaga a
     * {@link IOException} — a trava passageira conta como tentativa e é repetida pela política.
     */
    private void exigirDiscoIgual(Path arquivo, byte[] protegido) throws IOException {
        byte[] atual = lerSeExistir(arquivo);
        if (!Arrays.equals(atual, protegido)) {
            throw new CacheMudouAntesDaTroca(arquivo, atual);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: depois de uma falha, mede o que ficou no disco em vez de supor — é
     * essa medida que o manifesto registra como "depois" e que a mensagem descreve.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma leitura só, sem nova tentativa (a falha já está em curso e
     * não pode ganhar mais esperas); só lê.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança — leitura que falha devolve
     * {@link Medicao#ILEGIVEL} e registra WARN.
     */
    private Medicao medirDisco(Path arquivo) {
        try {
            return new Medicao(true, lerSeExistir(arquivo));
        } catch (IOException | RuntimeException e) {
            log.warn("O cache {} não pôde ser relido depois da falha na gravação: {}", arquivo, e.getMessage());
            return Medicao.ILEGIVEL;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz ao operador, depois de uma falha, o que a releitura encontrou no
     * caminho ativo — sem afirmar o que não foi medido.
     *
     * <p>INVARIANTES DO DOMÍNIO: releitura ilegível ⇒ "não pôde ser relido"; igual ao conteúdo
     * novo ⇒ o disco já o tem, apesar do erro; sem o conteúdo anterior lido, nada se compara com
     * ele (a troca desta gravação não aconteceu); igual ao anterior ⇒ "ficou como estava";
     * diferente dos dois ⇒ outro programa alterou (ou apagou) o cache durante a gravação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String situacaoDoDisco(Medicao medida, boolean antigosLidos, byte[] antigos, byte[] novos) {
        if (!medida.lida()) {
            return "O cache ativo não pôde ser relido para confirmar como ficou";
        }
        if (Arrays.equals(medida.bytes(), novos)) {
            return "O disco já tem o conteúdo novo, apesar do erro";
        }
        if (!antigosLidos) {
            return "O cache ativo não foi trocado por esta gravação (o conteúdo anterior não pôde ser lido "
                + "para comparar)";
        }
        if (Arrays.equals(medida.bytes(), antigos)) {
            return "O cache ativo ficou como estava";
        }
        return medida.bytes() == null
            ? "O cache foi apagado por outro programa durante a gravação"
            : "O cache foi alterado por outro programa durante a gravação";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no modo sessão, decide qual cópia protege o conteúdo que vai ser
     * substituído agora.
     *
     * <p>INVARIANTES DO DOMÍNIO: primeira gravação da sessão cria a fotografia (exclusiva,
     * conferida) e só ela, criada por esta chamada, dispensa conferência; fotografia que já existe
     * — ou nome que esta chamada não conseguiu ocupar porque algo que a sessão não criou já estava
     * lá (junção pendurada, corrida) — só serve se o disco tiver o último conteúdo gravado pela
     * sessão ou se o conteúdo dela for igual ao do disco; qualquer outro caso ganha backup próprio,
     * com aviso no console e resultado próprio no manifesto ({@link ProtecaoDaSessao}).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} antes da troca.
     *
     * @return a fotografia, ou o backup próprio da versão que a fotografia não protege, com o
     *     resultado que o manifesto registra
     */
    private ProtecaoDaSessao protegerNaSessao(Path arquivo, byte[] antigos, Path fotografia, String motivo,
            Instant agora, FileTime dataAnterior) throws IOException {
        boolean nomeOcupado = false;
        if (!Files.exists(fotografia)) {
            if (criarFotografia(fotografia, antigos, dataAnterior)) {
                conferirCopia(fotografia, antigos);
                return new ProtecaoDaSessao(fotografia, "gravado");
            }
            nomeOcupado = true;
        }
        String ultimo = ultimoGravadoNaSessao.get(fotografia);
        if ((ultimo != null && ultimo.equals(sha256(antigos))) || mesmoConteudo(fotografia, antigos)) {
            return new ProtecaoDaSessao(fotografia, "gravado");
        }
        Path extra = preservar(arquivo, antigos, motivo, agora, dataAnterior);
        if (nomeOcupado) {
            log.warn("A fotografia da sessão {} não pôde ser criada: o nome já está ocupado por algo que esta "
                + "correção não criou e que não guarda o conteúdo atual de {}. A versão encontrada foi guardada "
                + "em {} antes de ser substituída.", fotografia, arquivo, extra);
            System.out.println("[CACHE] ATENÇÃO: a fotografia " + fotografia + " não pôde ser criada (nome "
                + "ocupado); a versão atual de " + nomeOu(arquivo) + " foi guardada em " + extra
                + " antes de gravar.");
        } else {
            log.warn("O cache {} mudou fora desta correção desde a última gravação; a versão encontrada foi "
                + "guardada em {} antes de ser substituída.", arquivo, extra);
            System.out.println("[CACHE] ATENÇÃO: " + nomeOu(arquivo) + " mudou fora desta correção; a versão "
                + "encontrada foi guardada em " + extra + " antes de gravar.");
        }
        return new ProtecaoDaSessao(extra, nomeOcupado ? "gravado_com_fotografia_ocupada"
            : "gravado_apos_alteracao_externa");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: copia os bytes anteriores para a pasta de versões do arquivo, antes da
     * troca.
     *
     * <p>INVARIANTES DO DOMÍNIO: nome {@code <UTC>_antes-de-<motivo>.bak}, criação exclusiva, data
     * de modificação da versão guardada, conteúdo relido e conferido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga {@link IOException} — a gravação aborta sem tocar
     * no arquivo ativo; cópia que não confere é apagada antes de lançar.
     */
    private Path preservar(Path arquivo, byte[] antigos, String motivo, Instant agora, FileTime data)
            throws IOException {
        Path backup = gravarCopiaExclusiva(pastaDoArquivo(raiz(), arquivo),
            CARIMBO.format(agora) + "_" + PREFIXO_ANTES + motivo, antigos, data);
        conferirCopia(backup, antigos);
        log.info("Versão anterior do cache {} preservada em {} ({}).", arquivo, backup, motivo);
        return backup;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: garante que a cópia de segurança contém exatamente o que se quis
     * guardar — o backup que "saiu certo" é o relido.
     *
     * <p>INVARIANTES DO DOMÍNIO: comparação byte a byte com o conteúdo de origem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia diferente ou ilegível é apagada (melhor esforço) e
     * lança {@link IOException}.
     */
    private static void conferirCopia(Path copia, byte[] esperado) throws IOException {
        byte[] relido = Files.readAllBytes(copia);
        if (!Arrays.equals(relido, esperado)) {
            try {
                Files.deleteIfExists(copia);
            } catch (IOException e) {
                log.error("Cópia de segurança divergente {} não pôde ser apagada: {}", copia, e.getMessage());
            }
            throw new IOException("A cópia de segurança " + copia + " não confere com o conteúdo copiado");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere a fotografia indicada pela manutenção antes de usá-la.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fotografia nunca pode ser o próprio cache — senão a troca
     * apagaria a única cópia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} antes de qualquer escrita.
     */
    private static Path validarFotografia(Path fotografia, Path arquivo) throws IOException {
        Path alvo = fotografia.toAbsolutePath().normalize();
        if (alvo.equals(arquivo) || (Files.exists(alvo) && Files.isSameFile(alvo, arquivo))) {
            throw new IOException("A fotografia da sessão não pode ser o próprio cache: " + arquivo);
        }
        return alvo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se a cópia feita por quem chamou pode servir de backup.
     *
     * <p>INVARIANTES DO DOMÍNIO: só serve arquivo comum (não atalho) dentro da raiz de backups e
     * diferente do próprio cache; o conteúdo ainda é comparado depois.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; cópia inválida é ignorada com WARN e uma
     * cópia nova é feita — na dúvida, uma cópia a mais, nunca uma a menos.
     */
    private Path copiaPreviaValida(Path copia, Path arquivo) {
        if (copia == null) {
            return null;
        }
        Path alvo = copia.toAbsolutePath().normalize();
        try {
            if (alvo.startsWith(raiz()) && Files.isRegularFile(alvo, LinkOption.NOFOLLOW_LINKS)
                    && !(Files.exists(arquivo) && Files.isSameFile(alvo, arquivo))) {
                return alvo;
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Cópia prévia {} não pôde ser conferida: {}", alvo, e.getMessage());
        }
        log.warn("Cópia prévia {} ignorada: precisa ser um arquivo comum dentro da raiz de backups e "
            + "diferente do cache; uma cópia nova será feita.", alvo);
        return null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira a fotografia da sessão de manutenção uma única vez, antes da
     * primeira troca, para o operador poder desfazer a operação inteira.
     *
     * <p>INVARIANTES DO DOMÍNIO: escreve os bytes recebidos (os mesmos da comparação) num
     * temporário da pasta da sessão e renomeia SEM substituição; fotografia existente nunca é
     * sobrescrita.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} antes da troca; o temporário é
     * removido.
     *
     * @return {@code true} se esta chamada criou a fotografia
     */
    private static boolean criarFotografia(Path fotografia, byte[] antigos, FileTime data) throws IOException {
        Path temporario = gravarTemporario(fotografia.getParent(), nomeOu(fotografia), antigos);
        IOException falha = null;
        try {
            definirData(temporario, data);
            try {
                ArquivoAtomicoUtil.moverSemSobrescrever(temporario, fotografia);
                return true;
            } catch (FileAlreadyExistsException outraGravacao) {
                // a mesma sessão já fotografou este arquivo: a primeira fotografia é a que vale
                return false;
            }
        } catch (IOException e) {
            falha = e;
            throw e;
        } finally {
            apagarTemporario(temporario, falha);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava uma cópia que nunca sobrescreve outra e nunca aparece pela
     * metade com o nome final.
     *
     * <p>INVARIANTES DO DOMÍNIO: temporário da mesma pasta, escrito de forma síncrona, com a data
     * da versão guardada; renomeado SEM substituição; nome ocupado ganha sufixo {@code _2},
     * {@code _3}...; o destino é conferido contra a raiz de backups.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} e remove o temporário.
     */
    private Path gravarCopiaExclusiva(Path pasta, String base, byte[] bytes, FileTime data) throws IOException {
        Path raiz = raiz();
        Path temporario = gravarTemporario(pasta, base, bytes);
        IOException falha = null;
        try {
            definirData(temporario, data);
            return publicarExclusivo(temporario, pasta, base, EXTENSAO_BACKUP, raiz);
        } catch (IOException e) {
            falha = e;
            throw e;
        } finally {
            apagarTemporario(temporario, falha);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: dá o nome final a um temporário completo, sem nunca ocupar o nome de
     * outro arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: move sem substituição; nome ocupado ganha sufixo; destino fora de
     * {@code limite} é recusado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException}; o temporário continua com quem
     * chamou.
     */
    private static Path publicarExclusivo(Path temporario, Path pasta, String base, String extensao, Path limite)
            throws IOException {
        for (int n = 1; n <= MAX_TENTATIVAS_NOME; n++) {
            Path destino = pasta.resolve(base + (n == 1 ? "" : "_" + n) + extensao).normalize();
            if (limite != null && !destino.startsWith(limite)) {
                throw new IOException("Cópia fora da pasta permitida: " + destino);
            }
            try {
                ArquivoAtomicoUtil.moverSemSobrescrever(temporario, destino);
                return destino;
            } catch (FileAlreadyExistsException ocupado) {
                // outro arquivo no mesmo milissegundo: tenta o próximo sufixo, nunca sobrescreve
            }
        }
        throw new IOException("Sem nome livre em " + pasta + " depois de " + MAX_TENTATIVAS_NOME + " tentativas");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve bytes num temporário novo, já forçados ao disco, para depois
     * ganharem um nome final de uma vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: a pasta é criada se faltar; escrita síncrona (os dados chegam ao
     * disco antes do renomear); prefixo que faria o nome passar de {@value #MAX_NOME_ARQUIVO}
     * caracteres é abreviado ({@link #abreviar}).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} e apaga o temporário criado.
     */
    private static Path gravarTemporario(Path pasta, String prefixo, byte[] bytes) throws IOException {
        Files.createDirectories(pasta);
        Path temporario = Files.createTempFile(pasta, abreviar(prefixo, MAX_PREFIXO_TEMPORARIO), ".tmp");
        try {
            Files.write(temporario, bytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.DSYNC);
            return temporario;
        } catch (IOException | RuntimeException e) {
            apagarTemporario(temporario, e);
            throw e;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca o conteúdo do caminho ativo de uma vez — usada para devolver a
     * versão anterior depois de uma divergência.
     *
     * <p>INVARIANTES DO DOMÍNIO: temporário síncrono na mesma pasta e {@link ArquivoAtomicoUtil}; só
     * troca enquanto o disco tiver {@code encontrados}, o conteúdo estragado que a divergência
     * mediu: alguém pode ter consertado o arquivo nesse meio tempo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: disco que mudou lança {@link CacheMudouAntesDaTroca} sem
     * trocar; o resto lança {@link IOException}; o arquivo fica antigo ou novo, e o temporário é
     * removido.
     */
    private void substituirConteudo(Path arquivo, byte[] bytes, byte[] encontrados) throws IOException {
        Path temporario = gravarTemporario(arquivo.getParent(), nomeOu(arquivo), bytes);
        IOException falha = null;
        try {
            ArquivoAtomicoUtil.substituirAtomico(temporario, arquivo, () -> exigirDiscoIgual(arquivo, encontrados));
        } catch (IOException e) {
            falha = e;
            throw e;
        } finally {
            apagarTemporario(temporario, falha);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a gravação falha antes da troca, guarda os bytes novos ao lado
     * do cache para o trabalho feito (horas de GPU) não se perder.
     *
     * <p>INVARIANTES DO DOMÍNIO: nome {@code <arquivo>.nao-gravado_<UTC>.json}; o resto é o de
     * {@link #guardarAoLado}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; ver {@link #guardarAoLado}.
     */
    static Path guardarNaoGravado(Path arquivo, byte[] novos, Path temporario, Instant agora,
            Exception causa) {
        return guardarAoLado(arquivo, novos, temporario, agora, causa, MARCA_NAO_GRAVADO);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda ao lado do cache o que a execução ia gravar e não foi gravado nele:
     * porque a gravação falhou, ou porque o cache mudou no meio.
     *
     * <p>INVARIANTES DO DOMÍNIO: nome {@code <arquivo><marca><UTC>.json}, que nenhum varredor
     * de {@code *.cache.json} confunde com cache, com o nome do cache abreviado quando o total
     * passaria de {@value #MAX_NOME_ARQUIVO} caracteres; criação exclusiva. Primeiro tenta publicar
     * o temporário já escrito (não exige espaço novo); se isso falhar (temporário preso por outro
     * programa, por exemplo), grava os bytes da memória num temporário novo e publica esse. A data do
     * arquivo é a da gravação que não aconteceu, a mesma do nome: o temporário pode já ter recebido a
     * data do cache, e um resultado de hoje pareceria antigo na pasta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança — cada tentativa que falha vira exceção
     * suprimida da causa principal; só devolve {@code null}, com log ERROR, quando a última
     * tentativa também falha. O temporário recebido nunca é apagado aqui (é de quem chamou).
     *
     * @param marca {@value #MARCA_NAO_GRAVADO} ou {@value #MARCA_CONFLITO}
     */
    private static Path guardarAoLado(Path arquivo, byte[] novos, Path temporario, Instant agora,
            Exception causa, String marca) {
        Path pasta = arquivo.getParent();
        String base = abreviar(nomeOu(arquivo), MAX_NOME_NO_NAO_GRAVADO) + marca + CARIMBO.format(agora);
        if (temporario != null && Files.isRegularFile(temporario)) {
            definirData(temporario, FileTime.from(agora));
            try {
                return publicarExclusivo(temporario, pasta, base, ".json", pasta);
            } catch (IOException | RuntimeException e) {
                causa.addSuppressed(e);
                log.warn("O temporário {} não pôde virar o conteúdo não gravado de {} ({}); os bytes novos "
                    + "serão gravados de novo, a partir da memória.", temporario, arquivo, e.getMessage());
            }
        }
        Path novo = null;
        try {
            novo = gravarTemporario(pasta, base, novos);
            return publicarExclusivo(novo, pasta, base, ".json", pasta);
        } catch (IOException | RuntimeException e) {
            causa.addSuppressed(e);
            log.error("O conteúdo novo do cache {} não pôde ser guardado ao lado dele: {}", arquivo, e.getMessage());
            apagarTemporario(novo, causa);
            return null;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mantém dentro do limite do sistema de arquivos um nome derivado do
     * nome do cache — sem isso, um episódio de nome longo perde o {@code .nao-gravado} justamente
     * quando a gravação falha.
     *
     * <p>INVARIANTES DO DOMÍNIO: nome que cabe em {@code limite} volta intacto; o que não cabe vira
     * o início do nome + {@code ~} + {@value #HEX_DO_NOME_ABREVIADO} hexadecimais do SHA-256 do
     * nome completo, com exatamente {@code limite} caracteres no máximo e sem partir um par
     * substituto UTF-16 ao meio. Nomes completos diferentes dão abreviações diferentes, salvo
     * colisão do resumo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança para {@code limite} maior que o sufixo; nulo
     * vira {@code _}.
     */
    static String abreviar(String nome, int limite) {
        String completo = nome == null ? "_" : nome;
        if (completo.length() <= limite) {
            return completo;
        }
        int corte = limite - 1 - HEX_DO_NOME_ABREVIADO;
        if (corte > 0 && Character.isHighSurrogate(completo.charAt(corte - 1))) {
            corte--;
        }
        return completo.substring(0, corte) + "~"
            + sha256(completo.getBytes(StandardCharsets.UTF_8)).substring(0, HEX_DO_NOME_ABREVIADO);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conferência prévia, antes de o modelo gastar GPU num episódio: se o
     * cache dele já existe, a gravação do fim vai precisar guardar antes a versão anterior — e,
     * com a raiz de backups inutilizável, ela falharia DEPOIS de todo o trabalho, a cada
     * reexecução.
     *
     * <p>INVARIANTES DO DOMÍNIO: cache inexistente não exige nada (a primeira gravação não faz
     * backup); com cache existente, cria a raiz se faltar e cria e apaga nela um arquivo de teste.
     * Não toca no cache nem no manifesto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} dizendo qual pasta recusou e
     * por quê; uma sobra do arquivo de teste (apagar que falha) também conta como recusa.
     */
    void conferirRaizDeBackups(Path destino) throws IOException {
        Objects.requireNonNull(destino, "destino");
        Path arquivo = destino.toAbsolutePath().normalize();
        if (!Files.exists(arquivo)) {
            return;
        }
        Path raiz = null;
        try {
            raiz = raiz();
            Files.createDirectories(raiz);
            Files.delete(Files.createTempFile(raiz, "conferencia-", ".tmp"));
        } catch (IOException | RuntimeException e) {
            throw new IOException("a pasta de backups do cache " + (raiz == null ? "(não resolvida)" : raiz)
                + " não aceita arquivos (" + e.getMessage() + ")", e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: remove o temporário sem esconder o erro que realmente importa.
     *
     * <p>INVARIANTES DO DOMÍNIO: temporário já movido não é erro; nunca lança.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a falha ao apagar vira exceção suprimida da causa
     * principal (quando há) e WARN com o caminho do órfão.
     */
    private static void apagarTemporario(Path temporario, Throwable principal) {
        if (temporario == null) {
            return;
        }
        try {
            Files.deleteIfExists(temporario);
        } catch (IOException e) {
            if (principal != null) {
                principal.addSuppressed(e);
            }
            log.warn("Temporário {} não pôde ser apagado e ficou órfão: {}", temporario, e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê o arquivo ativo, se ele existir.
     *
     * <p>INVARIANTES DO DOMÍNIO: arquivo ausente (inclusive apagado entre a checagem e a leitura)
     * devolve {@code null}; arquivo cuja existência o sistema não deixa confirmar NÃO conta como
     * ausente: segue para a leitura, que falha com o motivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: outros erros de leitura propagam {@link IOException}.
     */
    private byte[] lerSeExistir(Path arquivo) throws IOException {
        if (Files.notExists(arquivo)) {
            return null;
        }
        try {
            return leitor.ler(arquivo);
        } catch (NoSuchFileException sumiu) {
            return null;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: data de modificação do cache, para a cópia guardar quando aquela
     * versão foi feita e a restauração devolvê-la.
     *
     * <p>INVARIANTES DO DOMÍNIO: só lê.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code null} e registra WARN; a cópia fica com a
     * data de agora.
     */
    private static FileTime dataDe(Path arquivo) {
        try {
            return Files.getLastModifiedTime(arquivo);
        } catch (IOException e) {
            log.warn("Data do cache {} ilegível; a cópia leva a data de agora: {}", arquivo, e.getMessage());
            return null;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a data da versão que vai ser substituída: para as cópias, sempre; para o
     * próprio cache, quando a gravação a mantém.
     *
     * <p>INVARIANTES DO DOMÍNIO: só lê; a trava passageira é repetida pela política de
     * {@link ArquivoAtomicoUtil} quando a data é indispensável.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação que mantém a data lança {@link IOException}, sem trocar
     * o cache; nas outras, ver {@link #dataDe}.
     */
    private FileTime dataDaVersao(Path arquivo, DataDepoisDaGravacao data) throws IOException {
        if (data == DataDepoisDaGravacao.DE_AGORA) {
            return dataDe(arquivo);
        }
        try {
            return ArquivoAtomicoUtil.executarComTentativas(() -> datas.ler(arquivo));
        } catch (IOException e) {
            throw new IOException("a data de modificação do cache, que tem de ser mantida, não pôde ser lida: "
                + e.getMessage(), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe no temporário a data que o cache tem, para a troca levar conteúdo e data
     * de uma vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: roda antes da troca, nunca depois: o caminho ativo não passa por um
     * instante com o conteúdo novo e a data de agora. A trava passageira é repetida pela política de
     * {@link ArquivoAtomicoUtil}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException}, e a gravação para antes da troca; ao
     * contrário de {@link #definirData}, não segue com outra data.
     */
    private void manterData(Path temporario, FileTime data) throws IOException {
        try {
            ArquivoAtomicoUtil.executarComTentativas(() -> {
                datas.definir(temporario, data);
                return null;
            });
        } catch (IOException e) {
            throw new IOException("a data de modificação que o cache tinha não pôde ser mantida: "
                + e.getMessage(), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: aplica uma data de modificação guardada.
     *
     * <p>INVARIANTES DO DOMÍNIO: data nula não altera nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; registra WARN e o arquivo fica com a data de
     * agora.
     */
    private static void definirData(Path arquivo, FileTime data) {
        if (data == null) {
            return;
        }
        try {
            Files.setLastModifiedTime(arquivo, data);
        } catch (IOException e) {
            log.warn("{} fica com a data de agora: {}", arquivo, e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se uma cópia guarda exatamente o conteúdo indicado.
     *
     * <p>INVARIANTES DO DOMÍNIO: só bytes idênticos contam; cópia ausente ou ilegível não conta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de leitura devolve {@code false} — na dúvida, faz-se
     * uma cópia a mais, nunca uma a menos.
     */
    private static boolean mesmoConteudo(Path copia, byte[] conteudo) {
        if (copia == null || !Files.isRegularFile(copia)) {
            return false;
        }
        try {
            return Arrays.equals(Files.readAllBytes(copia), conteudo);
        } catch (IOException e) {
            log.warn("Cópia {} ilegível; uma cópia nova será feita: {}", copia, e.getMessage());
            return false;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere, relendo o disco, que o cache ficou exatamente como se quis
     * gravar — o arquivo que "saiu certo" é o relido, não o que se mandou escrever.
     *
     * <p>INVARIANTES DO DOMÍNIO: a leitura que falha é repetida (esperas de 50, 100 e 200 ms);
     * igual, segue. Leitura que continua falhando: nada é restaurado (o conteúdo provável é o
     * novo). Diferente: o encontrado e o pretendido vão para {@code divergencias/}; se o disco
     * ainda tem o anterior, a troca não teve efeito; se tem JSON válido de outra origem, outro
     * programa gravou e nada é desfeito; se tem conteúdo inválido, o anterior volta ao caminho
     * ativo com a data de modificação anterior, salvo se o disco mudar de novo antes disso. Sem
     * anterior, nada é apagado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} com o desfecho e os caminhos
     * preservados, depois de registrar no manifesto e avisar no console.
     */
    private void conferir(Path arquivo, byte[] novos, byte[] antigos, String motivo, Path backup, Instant agora,
            FileTime dataAnterior) throws IOException {
        byte[] encontrados = null;
        IOException falhaDeLeitura = null;
        boolean interrompida = false;
        long espera = ESPERA_RELEITURA_MS;
        try {
            for (int tentativa = 1; tentativa <= MAX_LEITURAS_CONFERENCIA; tentativa++) {
                try {
                    encontrados = leitor.ler(arquivo);
                    break;
                } catch (IOException e) {
                    falhaDeLeitura = e;
                    log.warn("Releitura {} do cache {} falhou: {}", tentativa, arquivo, e.getMessage());
                    if (tentativa < MAX_LEITURAS_CONFERENCIA) {
                        interrompida |= esperarSemDesistir(espera);
                        espera *= 2;
                    }
                }
            }
        } finally {
            if (interrompida) {
                Thread.currentThread().interrupt();
            }
        }
        if (encontrados != null && Arrays.equals(encontrados, novos)) {
            return;
        }
        String anterior = backup == null ? "não havia" : backup.toString();
        if (encontrados == null) {
            String mensagem = "O cache " + arquivo + " foi gravado mas não pôde ser relido para conferência ("
                + (falhaDeLeitura == null ? "leitura vazia" : falhaDeLeitura.getMessage())
                + "): a gravação NÃO foi verificada e nada foi restaurado. "
                + "Versão anterior: " + anterior + ".";
            registrar(agora, motivo, "conferencia_inconclusiva", arquivo, backup, lado(antigos), Lado.NAO_LIDO);
            log.error(mensagem);
            System.out.println("[CACHE] ERRO: " + mensagem);
            throw new IOException(mensagem, falhaDeLeitura);
        }
        String base = CARIMBO.format(agora) + "_" + motivo;
        Object copiaEncontrada = copiaDeDiagnostico(arquivo, base + "_encontrado", encontrados);
        Object copiaPretendida = copiaDeDiagnostico(arquivo, base + "_pretendido", novos);
        String desfecho;
        Lado depois = lado(encontrados);
        if (antigos != null && Arrays.equals(encontrados, antigos)) {
            desfecho = "divergente_troca_sem_efeito";
        } else if (jsonValido(encontrados)) {
            desfecho = "divergente_outro_conteudo";
        } else if (antigos == null) {
            desfecho = "divergente_sem_anterior";
        } else {
            desfecho = restaurar(arquivo, antigos, dataAnterior, encontrados);
            if ("divergente_restaurado".equals(desfecho)) {
                depois = lado(antigos);
            } else if ("divergente_restauracao_nao_conferida".equals(desfecho)) {
                depois = Lado.NAO_LIDO;
            } else if ("divergente_restauracao_desistiu".equals(desfecho)) {
                Medicao noDisco = medirDisco(arquivo);
                depois = noDisco.lida() ? lado(noDisco.bytes()) : Lado.NAO_LIDO;
            }
        }
        String mensagem = "A releitura do cache " + arquivo + " não bate com o que foi gravado ("
            + desfecho + "). Encontrado: " + copiaEncontrada + "; pretendido: " + copiaPretendida
            + "; anterior: " + anterior + ".";
        registrar(agora, motivo, desfecho + " encontrado=" + copiaEncontrada + " pretendido=" + copiaPretendida,
            arquivo, backup, lado(antigos), depois);
        log.error(mensagem);
        System.out.println("[CACHE] ERRO: " + mensagem);
        throw new IOException(mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve ao caminho ativo a versão anterior quando a gravação deixou
     * conteúdo estragado, com a data de modificação que ela tinha — a ponte que compara datas de
     * cache e legenda volta a ver o estado de antes.
     *
     * <p>INVARIANTES DO DOMÍNIO: troca atômica, e só por cima do conteúdo estragado que foi medido
     * ({@code encontrados}); o resultado é relido e comparado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; devolve {@code divergente_restauracao_desistiu}
     * (o disco mudou de novo e ficou como está), {@code divergente_restauracao_falhou} (a troca
     * falhou) ou {@code divergente_restauracao_nao_conferida} (a releitura falhou ou não bate).
     */
    private String restaurar(Path arquivo, byte[] antigos, FileTime dataAnterior, byte[] encontrados) {
        try {
            substituirConteudo(arquivo, antigos, encontrados);
        } catch (CacheMudouAntesDaTroca mudou) {
            log.warn("O cache {} mudou de novo antes de a versão anterior ser devolvida; ficou como está.", arquivo);
            return "divergente_restauracao_desistiu";
        } catch (IOException | RuntimeException e) {
            log.error("A versão anterior do cache {} não pôde ser devolvida: {}", arquivo, e.getMessage());
            return "divergente_restauracao_falhou";
        }
        definirData(arquivo, dataAnterior);
        try {
            return Arrays.equals(leitor.ler(arquivo), antigos)
                ? "divergente_restaurado" : "divergente_restauracao_nao_conferida";
        } catch (IOException | RuntimeException e) {
            log.error("A restauração do cache {} não pôde ser relida: {}", arquivo, e.getMessage());
            return "divergente_restauracao_nao_conferida";
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: espera o tempo inteiro entre duas releituras, mesmo que a thread seja
     * interrompida — uma gravação de emergência depois de um "Parar" também precisa ser conferida.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca espera mais que {@code ms}; consome a interrupção e
     * informa que ela houve, para quem chamou devolvê-la à thread.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; devolve {@code true} se houve interrupção.
     */
    private static boolean esperarSemDesistir(long ms) {
        long fim = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms);
        boolean interrompida = false;
        while (true) {
            long resta = fim - System.nanoTime();
            if (resta <= 0) {
                return interrompida;
            }
            try {
                TimeUnit.NANOSECONDS.sleep(resta);
            } catch (InterruptedException e) {
                interrompida = true;
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: distingue o conteúdo gravado por outro programa (JSON válido) do
     * conteúdo estragado (truncado, vazio, ilegível).
     *
     * <p>INVARIANTES DO DOMÍNIO: só analisa os bytes; documento vazio não é válido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; erro de análise devolve {@code false}.
     */
    private boolean jsonValido(byte[] bytes) {
        try {
            JsonNode raiz = leitorJson.readTree(bytes);
            return raiz != null && !raiz.isMissingNode();
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda, na pasta de divergências do arquivo, uma versão envolvida numa
     * divergência (a encontrada no disco ou a pretendida), para o operador ver o que aconteceu.
     *
     * <p>INVARIANTES DO DOMÍNIO: mesma criação exclusiva dos backups, separada deles.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança — devolve o texto do erro no lugar do caminho e
     * registra ERROR, para a decisão sobre a restauração seguir.
     */
    private Object copiaDeDiagnostico(Path arquivo, String base, byte[] bytes) {
        try {
            return gravarCopiaExclusiva(pastaDoArquivo(raiz(), arquivo).resolve(PASTA_DIVERGENCIAS), base, bytes, null);
        } catch (IOException | RuntimeException e) {
            log.error("Não foi possível guardar a cópia de diagnóstico {} de {}: {}", base, arquivo, e.getMessage());
            return "não guardado (" + e.getMessage() + ")";
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acrescenta ao manifesto a linha que responde "quem mudou este cache,
     * quando, a partir de quê, para onde foi a cópia e o que ficou no disco".
     *
     * <p>INVARIANTES DO DOMÍNIO: só acrescenta, com escrita síncrona; cabeçalho quando o arquivo é
     * novo ou vazio, uma vez só; uma linha por chamada, escrita de uma vez sob trava; tabulação e
     * quebras de linha dos campos viram espaço; o {@code LEIA-ME.txt} é criado se faltar. Linhas
     * que o manifesto recusou antes (em {@value #NOME_MANIFESTO_PENDENTE}) entram primeiro, na
     * ordem — ver {@link #anexarAoManifesto}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança — manifesto recusado guarda a linha no pendente
     * com aviso no console; manifesto e pendente recusados viram log ERROR e aviso no console; a
     * gravação já conferida não é desfeita por falta de registro.
     */
    private void registrar(Instant agora, String motivo, String resultado, Path arquivo, Path backup,
            Lado antes, Lado depois) {
        Path manifesto = null;
        try {
            Path raiz = raiz();
            manifesto = raiz.resolve(NOME_MANIFESTO);
            String linha = String.join("\t",
                DateTimeFormatter.ISO_INSTANT.format(agora), motivo, campo(resultado), campo(arquivo.toString()),
                backup == null ? "nenhum" : campo(backup.toString()), shaDoArquivo(backup),
                antes.sha256(), depois.sha256(), antes.entradas(), depois.entradas(), antes.humanas(), depois.humanas())
                + "\n";
            synchronized (TRAVA_MANIFESTO) {
                Files.createDirectories(raiz);
                garantirLeiaMe(raiz);
                anexarAoManifesto(raiz, linha);
            }
        } catch (IOException | RuntimeException e) {
            log.error("NÃO foi possível registrar a gravação do cache {} no manifesto {}: {}. "
                + "O backup {} continua sendo a evidência.", arquivo, manifesto, e.getMessage(), backup);
            System.out.println("[CACHE] ATENÇÃO: manifesto de backups do cache não atualizado ("
                + e.getMessage() + "); backup em " + backup);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acrescenta a linha ao manifesto sem perdê-la quando outro programa o
     * trava — o gatilho medido é a planilha com o {@code MANIFESTO.tsv} aberto, que nega anexar.
     *
     * <p>INVARIANTES DO DOMÍNIO: se existe {@value #NOME_MANIFESTO_PENDENTE} e o manifesto aceita
     * escrita, o conteúdo do pendente entra primeiro, na ordem, e depois a linha atual, numa
     * escrita só; em seguida o pendente é apagado. Se o manifesto recusa, a linha atual vai para o
     * fim do pendente (na mesma raiz, escrita síncrona) e o console avisa que ela entra no
     * manifesto na próxima gravação. Chamado sob a trava do manifesto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pendente que não pôde ser apagado vira WARN (as linhas
     * dele, já no manifesto, podem reaparecer idênticas e reconhecíveis numa próxima gravação);
     * manifesto e pendente recusados lançam a {@link IOException} do manifesto, com a do pendente
     * suprimida.
     */
    private static void anexarAoManifesto(Path raiz, String linha) throws IOException {
        Path manifesto = raiz.resolve(NOME_MANIFESTO);
        Path pendente = raiz.resolve(NOME_MANIFESTO_PENDENTE);
        byte[] atrasadas = null;
        try {
            atrasadas = Files.exists(pendente) ? Files.readAllBytes(pendente) : null;
            String anteriores = atrasadas == null ? "" : new String(atrasadas, StandardCharsets.UTF_8);
            if (!anteriores.isEmpty() && !anteriores.endsWith("\n")) {
                anteriores += "\n";
            }
            acrescentar(manifesto, anteriores + linha, true);
        } catch (IOException recusa) {
            try {
                acrescentar(pendente, linha, false);
            } catch (IOException tambemRecusado) {
                recusa.addSuppressed(tambemRecusado);
                throw recusa;
            }
            log.warn("O manifesto {} recusou a linha ({}); ela foi guardada em {} e entra no manifesto na "
                + "próxima gravação.", manifesto, recusa.getMessage(), pendente);
            System.out.println("[CACHE] ATENÇÃO: o manifesto " + manifesto + " recusou a escrita (" + recusa.getMessage()
                + "; aberto numa planilha?). A linha foi guardada em " + pendente
                + " e entra no manifesto na próxima gravação.");
            return;
        }
        if (atrasadas != null) {
            try {
                Files.delete(pendente);
            } catch (IOException e) {
                log.warn("O pendente {} já foi copiado para o manifesto mas não pôde ser apagado ({}); as linhas "
                    + "dele podem reaparecer, idênticas, numa próxima gravação.", pendente, e.getMessage());
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: anexa linhas inteiras a um arquivo de registro (manifesto ou
     * pendente), sem colar a primeira delas numa linha anterior que ficou sem fim de linha.
     *
     * <p>INVARIANTES DO DOMÍNIO: arquivo inexistente ou vazio recebe o cabeçalho antes, quando
     * pedido; arquivo não vazio cujo último byte não é {@code \n} recebe um {@code \n} antes do
     * texto; uma escrita só, síncrona, em modo de acréscimo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException} da leitura do tamanho, do
     * último byte ou da escrita; nada é escrito quando a falha vem antes da escrita.
     */
    private static void acrescentar(Path alvo, String texto, boolean comCabecalho) throws IOException {
        long tamanho = Files.exists(alvo) ? Files.size(alvo) : 0;
        StringBuilder bloco = new StringBuilder();
        if (tamanho == 0) {
            if (comCabecalho) {
                bloco.append(CABECALHO_MANIFESTO).append('\n');
            }
        } else if (ultimoByte(alvo, tamanho) != '\n') {
            bloco.append('\n');
        }
        bloco.append(texto);
        Files.write(alvo, bloco.toString().getBytes(StandardCharsets.UTF_8),
            StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.DSYNC);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê só o último byte de um arquivo de registro, para saber se a última
     * linha terminou.
     *
     * <p>INVARIANTES DO DOMÍNIO: só lê; {@code tamanho} maior que zero.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a {@link IOException}; leitura vazia devolve
     * {@code -1}.
     */
    private static int ultimoByte(Path alvo, long tamanho) throws IOException {
        try (SeekableByteChannel canal = Files.newByteChannel(alvo, StandardOpenOption.READ)) {
            canal.position(tamanho - 1);
            ByteBuffer um = ByteBuffer.allocate(1);
            return canal.read(um) == 1 ? um.get(0) : -1;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deixa na raiz dos backups a explicação da pasta e da restauração à
     * mão, para quem chegar lá sem conhecer o código.
     *
     * <p>INVARIANTES DO DOMÍNIO: cria só se faltar; nunca sobrescreve.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; registra WARN.
     */
    private static void garantirLeiaMe(Path raiz) {
        Path leiaMe = raiz.resolve(NOME_LEIA_ME);
        if (Files.exists(leiaMe)) {
            return;
        }
        try {
            Files.write(leiaMe, TEXTO_LEIA_ME.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE);
        } catch (FileAlreadyExistsException outraGravacao) {
            // criado ao mesmo tempo por outra gravação: o primeiro vale
        } catch (IOException e) {
            log.warn("{} não pôde ser criado: {}", leiaMe, e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impressão digital do backup como está no disco, para o manifesto
     * provar o que a cópia guarda.
     *
     * <p>INVARIANTES DO DOMÍNIO: relê o arquivo; nada é alterado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem backup devolve {@value #AUSENTE}, erro de
     * leitura devolve {@code ilegivel}.
     */
    private static String shaDoArquivo(Path backup) {
        if (backup == null) {
            return AUSENTE;
        }
        try {
            return sha256(Files.readAllBytes(backup));
        } catch (IOException e) {
            return "ilegivel";
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um lado da linha do manifesto a partir do conteúdo.
     *
     * <p>INVARIANTES DO DOMÍNIO: conteúdo nulo é {@value #AUSENTE} nas três colunas; lista legada conta os
     * itens e documento versionado conta {@code entradas}; nada é alterado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança — as contagens saem {@code formato_desconhecido} ou
     * {@code ilegivel}.
     */
    private Lado lado(byte[] bytes) {
        if (bytes == null) {
            return new Lado(AUSENTE, AUSENTE, AUSENTE);
        }
        String sha256 = sha256(bytes);
        try {
            JsonNode raiz = leitorJson.readTree(bytes);
            JsonNode entradas = raiz == null || raiz.isArray() ? raiz : raiz.path("entradas");
            return entradas == null || !entradas.isArray()
                ? new Lado(sha256, "formato_desconhecido", "formato_desconhecido")
                : new Lado(sha256, String.valueOf(entradas.size()), contarRevisoes(entradas));
        } catch (IOException | RuntimeException e) {
            return new Lado(sha256, "ilegivel", "ilegivel");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta as falas revisadas por uma pessoa, para o manifesto mostrar qual cópia ainda
     * tem as revisões.
     *
     * <p>INVARIANTES DO DOMÍNIO: quem diz o que é revisão é {@link AutoriaDaFala}; havendo fala traduzida sem
     * registro de autoria, a contagem leva {@value #PODE_HAVER_MAIS}, porque zero ali não quer dizer nenhuma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo ausente ou de outro tipo conta como ausente; não lança.
     */
    private static String contarRevisoes(JsonNode entradas) {
        int revisoes = 0;
        boolean semRegistro = false;
        for (JsonNode entrada : entradas) {
            AutoriaDaFala autoria = AutoriaDaFala.de(entrada.path("original").textValue(),
                entrada.path("traduzido").textValue(), entrada.path("origem").textValue(),
                entrada.path("impressao").textValue());
            revisoes += autoria.revisao() ? 1 : 0;
            semRegistro |= autoria == AutoriaDaFala.NAO_REGISTRADA;
        }
        return revisoes + (semRegistro ? PODE_HAVER_MAIS : "");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a raiz de backups do cache, absoluta e normalizada.
     *
     * <p>INVARIANTES DO DOMÍNIO: resolvida a cada chamada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga o erro do fornecedor da raiz.
     */
    private Path raiz() {
        return raizBackup.get().toAbsolutePath().normalize();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impressão digital dos bytes, para o manifesto provar o que havia antes
     * e o que ficou depois.
     *
     * <p>INVARIANTES DO DOMÍNIO: SHA-256 em hexadecimal minúsculo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: JVM sem SHA-256 lança {@link IllegalStateException}.
     */
    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 ausente nesta JVM", e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o motivo vai no nome do arquivo de backup e numa coluna do manifesto;
     * precisa ser curto e inofensivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: só {@code [a-z0-9-]}, no máximo 40 caracteres; vazio vira
     * {@value #MOTIVO_PADRAO}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; nulo vira {@value #MOTIVO_PADRAO}.
     */
    static String motivoSeguro(String motivo) {
        String limpo = motivo == null ? "" : motivo.toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9-]+", "-").replaceAll("^-+|-+$", "");
        if (limpo.isEmpty()) {
            return MOTIVO_PADRAO;
        }
        return limpo.length() > MAX_MOTIVO ? limpo.substring(0, MAX_MOTIVO) : limpo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta onde ficam as versões de UM arquivo de cache:
     * {@code <raiz>/<obra>/<arquivo sem .cache.json>.versoes/}, com um nome que não se confunde
     * com o próprio cache. Ali ficam as versões guardadas pela Tradução Local, pelo karaokê, pela
     * cópia antes da retradução e pelas alterações por fora durante uma correção. Não são TODAS as
     * versões do episódio: as telas de correção do cache (Google, revisão, limpeza, reforço)
     * guardam o "antes" na fotografia da sessão, em
     * {@code backups/correcao-cache/<operação>_<hora local>/...}, e a coluna {@code backup} do
     * manifesto aponta para lá — o manifesto é o índice que junta as duas.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code <obra>} é a pasta do cache; no cache sem lore, que mora em
     * {@code <obra>/sem_lore/}, vira {@code <obra>_sem_lore} para não misturar obras. Os dois
     * nomes são saneados e o resultado fica exatamente dois níveis abaixo da raiz.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho fora da raiz lança {@link IOException}.
     */
    static Path pastaDoArquivo(Path raiz, Path arquivo) throws IOException {
        Path pai = arquivo.getParent();
        String obra = nomeOu(pai);
        if (ProvenienciaCache.SUBPASTA_SEM_LORE.equalsIgnoreCase(obra) && pai != null) {
            obra = nomeOu(pai.getParent()) + "_" + ProvenienciaCache.SUBPASTA_SEM_LORE;
        }
        Path pasta = raiz.resolve(segmentoSeguro(obra))
            .resolve(segmentoSeguro(semSufixoDeCache(nomeOu(arquivo))) + SUFIXO_VERSOES).normalize();
        if (!pasta.startsWith(raiz) || pasta.getNameCount() != raiz.getNameCount() + 2) {
            throw new IOException("Pasta de backup fora da raiz de backups: " + pasta);
        }
        return pasta;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nome do episódio sem a extensão do cache, para a pasta de versões.
     *
     * <p>INVARIANTES DO DOMÍNIO: tira {@code .cache.json} do fim (sem diferenciar maiúsculas);
     * outro nome fica como está.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static String semSufixoDeCache(String nome) {
        int corte = nome.length() - SUFIXO_CACHE.length();
        return corte > 0 && nome.regionMatches(true, corte, SUFIXO_CACHE, 0, SUFIXO_CACHE.length())
            ? nome.substring(0, corte) : nome;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: último nome de um caminho, com valor neutro quando não há.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca devolve nulo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho nulo ou raiz de disco devolve {@code _}.
     */
    private static String nomeOu(Path caminho) {
        return caminho == null || caminho.getFileName() == null ? "_" : caminho.getFileName().toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transforma um nome de pasta ou arquivo num segmento que não muda de
     * diretório nem quebra no Windows.
     *
     * <p>INVARIANTES DO DOMÍNIO: separadores, caracteres proibidos no Windows e de controle viram
     * {@code _}; pontos e espaços finais saem; vazio, {@code .} e {@code ..} viram {@code _}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; nulo vira {@code _}.
     */
    static String segmentoSeguro(String nome) {
        String limpo = nome == null ? "" : nome.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
        while (limpo.endsWith(".") || limpo.endsWith(" ")) {
            limpo = limpo.substring(0, limpo.length() - 1);
        }
        return limpo.isEmpty() ? "_" : limpo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um valor por coluna no manifesto separado por tabulação, uma linha por
     * registro.
     *
     * <p>INVARIANTES DO DOMÍNIO: tabulação, quebras de linha (inclusive as de Unicode), tabulação
     * vertical e avanço de página viram espaço.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo vira texto vazio.
     */
    static String campo(String texto) {
        return texto == null ? "" : texto.replaceAll("[\\t\\r\\n\\u000B\\u000C\\u0085\\u2028\\u2029]", " ");
    }
}

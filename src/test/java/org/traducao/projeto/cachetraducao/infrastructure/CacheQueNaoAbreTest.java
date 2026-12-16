package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.nio.file.ExtendedOpenOption;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.TimeZone;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que um cache que existe e não pode ser entendido para o episódio com o
 * arquivo intacto e uma explicação útil, e que o cache legítimo parecido com o quebrado continua
 * servindo. O cache guarda horas de tradução e as revisões feitas à mão no JSON: tratá-lo como
 * ausente as apaga, e recusar o que está bom pararia o acervo.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada teste tem os dois lados, o que passa e o que para, com o mesmo sinal
 * em comum. O esperado (linha, coluna, motivo) sai do texto que o próprio teste escreveu, nunca da
 * resposta do leitor. Os caches ficam numa pasta temporária com nome único, que é também o nome da
 * obra na pasta de backups.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova dizendo se o arquivo mudou, se algo foi criado ao lado
 * dele, se a carga passou quando devia parar ou se a mensagem não aponta o defeito.
 */
class CacheQueNaoAbreTest {

    private static final ProvenienciaCache ATUAL = new ProvenienciaCache(
        ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "0123456789abcdef", "gemma", "en", "pt-BR");
    private static final String CABECALHO = """
        {
          "proveniencia" : { "schemaVersion" : 1, "contextoId" : "danmachi", "contextoHash" : "0123456789abcdef", "modeloLlm" : "gemma", "idiomaOrigem" : "en", "idiomaDestino" : "pt-BR" },
          "entradas" : [
        """;
    private static final String OI = """
            { "indice" : 0, "estilo" : "Default", "original" : "Hi", "traduzido" : "Oi", "idiomaOriginal" : "en", "idiomaTraduzido" : "pt-BR" }""";
    private static final String TCHAU = """
            { "indice" : 1, "estilo" : "Default", "original" : "Bye", "traduzido" : "Tchau", "idiomaOriginal" : "en", "idiomaTraduzido" : "pt-BR" }""";
    private static final String FIM = "\n  ]\n}\n";
    /** Documento inteiro: cabeçalho nas linhas 1 a 3, "Oi" na 4, "Tchau" na 5, fechamento na 6 e na 7. */
    private static final String INTEIRO = CABECALHO + OI + ",\n" + TCHAU + FIM;

    @TempDir
    Path dir;

    private final CacheTraducaoService servico = new CacheTraducaoService(new ObjectMapper());

    /**
     * PROPÓSITO DE NEGÓCIO: põe no lugar do cache do episódio o conteúdo que o teste quer abrir.
     *
     * <p>INVARIANTES DO DOMÍNIO: sempre {@code ep.cache.json}, em UTF-8 sem marca de ordem de bytes.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita propaga e reprova o teste.
     */
    private Path cache(String conteudo) throws IOException {
        return Files.writeString(dir.resolve("ep.cache.json"), conteudo, StandardCharsets.UTF_8);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta onde a versão anterior deste cache tem de estar, escrita como o
     * operador a procuraria.
     *
     * <p>INVARIANTES DO DOMÍNIO: montada à mão, sem perguntar o caminho à gravação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só calcula.
     */
    private Path versoes() {
        return DiretorioBaseKronos.resolver("backups", "traducao-cache", dir.getFileName().toString(), "ep.versoes");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nomes dos arquivos de uma pasta, para o teste ver se algo apareceu ou sumiu.
     *
     * <p>INVARIANTES DO DOMÍNIO: ordem alfabética; só lê.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta ausente devolve lista vazia.
     */
    private static List<String> nomes(Path pasta) throws IOException {
        if (!Files.isDirectory(pasta)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(pasta)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que toda parada por cache ilegível tem de garantir, seja qual for o
     * defeito.
     *
     * <p>INVARIANTES DO DOMÍNIO: lança a exceção do cache ilegível; os bytes do arquivo não mudam; nada é
     * criado nem renomeado ao lado dele nem na pasta de versões; a mensagem começa pelo aviso e o nome do
     * arquivo e diz que o modelo não foi usado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova na primeira garantia quebrada.
     *
     * @return a mensagem, para o teste conferir o motivo
     */
    private String exigirParada(CacheTraducaoService quemAbre, Path arquivo) throws IOException {
        byte[] antes = Files.readAllBytes(arquivo);
        List<String> vizinhos = nomes(dir);
        List<String> copias = nomes(versoes());

        String mensagem = assertThrows(CacheTraducaoService.CacheIlegivelException.class,
            () -> quemAbre.carregar(arquivo, ATUAL), "cache ilegível não pode virar cache ausente").getMessage();

        assertArrayEquals(antes, Files.readAllBytes(arquivo), "o cache fica no lugar, byte a byte");
        assertEquals(vizinhos, nomes(dir), "nada é criado nem renomeado ao lado do cache");
        assertEquals(copias, nomes(versoes()), "a parada não grava cópia");
        assertTrue(mensagem.startsWith("[CACHE ILEGÍVEL] ep.cache.json não pôde ser entendido"), mensagem);
        assertTrue(mensagem.contains("parou antes de usar o modelo"), mensagem);
        return mensagem;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caso mais comum dos testes desta classe: grava o conteúdo no lugar do cache e
     * exige a parada do serviço como ele é usado em produção.
     *
     * <p>INVARIANTES DO DOMÍNIO: os de {@link #exigirParada(CacheTraducaoService, Path)}; o conteúdo vai
     * para o disco em UTF-8.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova na primeira garantia quebrada.
     *
     * @return a mensagem, para o teste conferir o motivo
     */
    private String exigirParada(String conteudo) throws IOException {
        return exigirParada(servico, cache(conteudo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere que o cache legítimo devolve as duas falas de {@link #INTEIRO}.
     *
     * <p>INVARIANTES DO DOMÍNIO: duas falas, nenhuma invalidada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: parada ou fala a menos reprova.
     */
    private void exigirAsDuasFalas(Path arquivo) {
        CacheTraducaoService.ResultadoCarga carga = servico.carregar(arquivo, ATUAL);
        assertEquals(java.util.Map.of("Hi", "Oi", "Bye", "Tchau"), carga.mapa(), "as duas falas são reaproveitadas");
        assertEquals(0, carga.invalidadas());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa os dois casos sem nenhuma fala para ler: o episódio que nunca foi
     * traduzido e o arquivo que ficou vazio.
     *
     * <p>INVARIANTES DO DOMÍNIO: ausente segue como execução nova; vazio, ou só com espaços, para.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ausente que para, ou vazio que segue, reprova.
     */
    @Test
    @DisplayName("arquivo ausente segue; arquivo vazio para")
    void ausenteSegueVazioPara() throws IOException {
        assertTrue(servico.carregar(dir.resolve("ep.cache.json"), ATUAL).mapa().isEmpty(), "ausente é execução nova");

        assertTrue(exigirParada("").contains(": o arquivo está vazio."));
        assertTrue(exigirParada(" \n\n ").contains(": o arquivo está vazio."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma chave fechada cedo demais fazia o leitor aceitar o começo do arquivo e
     * esquecer o resto das falas.
     *
     * <p>INVARIANTES DO DOMÍNIO: linhas em branco no fim não são sobra; qualquer outro texto é, e a
     * mensagem diz onde ele começa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache bom recusado, ou sobra aceita, reprova.
     */
    @Test
    @DisplayName("linhas em branco no fim passam; texto depois do fim do documento para")
    void brancosNoFimPassamSobraPara() throws IOException {
        exigirAsDuasFalas(cache(INTEIRO + "\n   \n\n"));

        // O documento fecha na linha 6 e a fala "Tchau" fica de fora, a partir da vírgula da linha 7.
        String fechadoCedo = CABECALHO + OI + FIM + "    ,\n" + TCHAU + FIM;
        String mensagem = exigirParada(fechadoCedo);
        assertTrue(mensagem.contains("na linha 7, coluna 5: há texto depois do fim do documento"), mensagem);

        String doisDocumentos = exigirParada(INTEIRO + INTEIRO);
        assertTrue(doisDocumentos.contains("na linha 8, coluna 1: há texto depois do fim do documento"), doisDocumentos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução reescreve o arquivo inteiro, então um campo que ela não conhece
     * sumiria na gravação seguinte, sem aviso.
     *
     * <p>INVARIANTES DO DOMÍNIO: os campos opcionais que o programa conhece ({@code modeloHerdado} no
     * cabeçalho, {@code origem} e {@code impressao} na fala) passam; o desconhecido para, com o nome e a
     * linha, mesmo com o mapper do projeto configurado para tolerar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo conhecido recusado, ou desconhecido ignorado, reprova.
     */
    @Test
    @DisplayName("campo opcional conhecido passa; campo desconhecido para")
    void campoConhecidoPassaDesconhecidoPara() throws IOException {
        exigirAsDuasFalas(cache(INTEIRO.replace("\"idiomaDestino\" : \"pt-BR\" }",
            "\"idiomaDestino\" : \"pt-BR\", \"modeloHerdado\" : \"mistral\" }")));

        exigirAsDuasFalas(cache(INTEIRO.replace("\"Tchau\",",
            "\"Tchau\", \"origem\" : \"REVISAO_HUMANA\", \"impressao\" : \"c49946baf1c3\",")));

        String comNota = INTEIRO.replace("\"Tchau\",", "\"Tchau\", \"nota\" : \"conferir\",");
        String mensagem = exigirParada(comNota);
        assertTrue(mensagem.contains("na linha 5, coluna "), mensagem);
        assertTrue(mensagem.contains(": o campo \"nota\" não é conhecido por esta versão do KRONOS."), mensagem);

        CacheTraducaoService tolerante = new CacheTraducaoService(
            new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES));
        assertTrue(exigirParada(tolerante, dir.resolve("ep.cache.json")).contains("o campo \"nota\""));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: bytes estranhos nas pontas do arquivo podem ser a marca que o Bloco de Notas
     * põe no começo ou uma gravação cortada no fim.
     *
     * <p>INVARIANTES DO DOMÍNIO: a marca de ordem de bytes passa; o arquivo cortado para e é descrito como
     * cortado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca recusada, ou corte aceito, reprova.
     */
    @Test
    @DisplayName("marca de ordem de bytes no começo passa; arquivo cortado para")
    void marcaNoComecoPassaCortadoPara() throws IOException {
        exigirAsDuasFalas(cache((char) 0xFEFF + INTEIRO));

        for (int corte : new int[] {INTEIRO.indexOf("Tchau") + 2, INTEIRO.lastIndexOf('}'), INTEIRO.indexOf(TCHAU)}) {
            String mensagem = exigirParada(INTEIRO.substring(0, corte));
            assertTrue(mensagem.contains("o arquivo termina antes de fechar o que abriu (parece cortado)"),
                "corte em " + corte + ": " + mensagem);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um cache de formato mais antigo é uma geração a refazer; o de formato mais
     * novo foi gravado por outra versão do programa, e rebaixá-lo apagaria o que ela acrescentou.
     *
     * <p>INVARIANTES DO DOMÍNIO: o antigo é guardado na pasta de versões e refeito; o novo para sem cópia
     * e a única saída oferecida é atualizar o programa, porque o arquivo está inteiro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: antigo que para, ou novo refeito, reprova.
     */
    @Test
    @DisplayName("formato antigo guarda a geração e refaz; formato mais novo para")
    void formatoAntigoRefazMaisNovoPara() throws IOException {
        Path arquivo = cache(INTEIRO.replace("\"schemaVersion\" : 1", "\"schemaVersion\" : 0"));
        CacheTraducaoService.ResultadoCarga carga = servico.carregar(arquivo, ATUAL);
        assertEquals(2, carga.invalidadas());
        assertEquals(1, nomes(versoes()).size(), "a geração antiga foi guardada");

        String mensagem = exigirParada(INTEIRO.replace("\"schemaVersion\" : 1", "\"schemaVersion\" : 2"));
        assertTrue(mensagem.contains("o arquivo está no formato 2, mais novo que o formato que esta versão do "
            + "KRONOS lê (1)."), mensagem);
        assertTrue(mensagem.contains("atualize o KRONOS desta máquina"), mensagem);
        assertFalse(mensagem.contains("mova o arquivo"), "o arquivo está inteiro: " + mensagem);
        assertFalse(mensagem.contains("devolva"), "o arquivo está inteiro: " + mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um cache sem nenhuma fala pode ser um episódio sem falas ou um arquivo que
     * perdeu a lista.
     *
     * <p>INVARIANTES DO DOMÍNIO: lista presente e vazia passa; objeto sem a lista, texto solto e
     * {@code null} param.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia recusada, ou ausência aceita, reprova.
     */
    @Test
    @DisplayName("lista de entradas vazia passa; falta da lista para")
    void listaVaziaPassaListaAusentePara() throws IOException {
        assertTrue(servico.carregar(cache(CABECALHO + FIM), ATUAL).mapa().isEmpty());

        assertTrue(exigirParada("{ \"proveniencia\" : { \"schemaVersion\" : 1 } }")
            .contains(": falta a lista \"entradas\"."));
        assertTrue(exigirParada("{ \"entradas\" : { \"Hi\" : \"Oi\" } }").contains(": falta a lista \"entradas\"."));
        assertTrue(exigirParada("\"Hi\"").contains(": o conteúdo não é um cache de tradução."));
        assertTrue(exigirParada("null").contains(": o conteúdo não é um cache de tradução."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala pendente é gravada sem tradução de propósito; o item inteiro vazio na
     * lista é defeito e derrubava a leitura com um erro sem explicação.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code "traduzido": null} é pulado; item {@code null} para, com a posição
     * contada a partir de 1, nos dois formatos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pendência recusada, ou item vazio aceito, reprova.
     */
    @Test
    @DisplayName("fala sem tradução é pulada; item nulo na lista para")
    void falaPendentePassaItemNuloPara() throws IOException {
        Path arquivo = cache(INTEIRO.replace("\"Tchau\"", "null"));
        assertEquals(java.util.Map.of("Hi", "Oi"), servico.carregar(arquivo, ATUAL).mapa());

        assertTrue(exigirParada(CABECALHO + OI + ",\n    null" + FIM)
            .contains(": o item 2 da lista de entradas está vazio (null)."));
        assertTrue(exigirParada("[" + OI + ",\n" + TCHAU + ",\nnull]")
            .contains(": o item 3 da lista de entradas está vazio (null)."));
        assertTrue(exigirParada(CABECALHO + OI + ",\n    \"Tchau\"" + FIM)
            .contains("o item 2 da lista não é uma entrada de cache."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o leitor JSON conta a coluna em bytes, e cada letra acentuada antes do defeito
     * empurrava a indicação uma casa para a direita do lugar certo no editor.
     *
     * <p>INVARIANTES DO DOMÍNIO: duas falas do mesmo comprimento, uma sem acento e outra com cinco letras
     * acentuadas, têm o defeito na mesma coluna, contada aqui em caracteres no próprio texto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: coluna diferente da contada reprova.
     */
    @Test
    @DisplayName("a coluna do defeito é contada em caracteres, com ou sem acento antes dele")
    void colunaContadaEmCaracteres() throws IOException {
        for (String fala : List.of("Nao, e a atracao!", "Não, é a atração!", "Ação é não, só!!!")) {
            String linha = "    { \"indice\" : 0, \"original\" : \"No\", \"traduzido\" : \"" + fala + "\" @ }";
            int coluna = linha.indexOf('@') + 1;

            String mensagem = exigirParada(CABECALHO + linha + FIM);

            assertTrue(mensagem.contains("na linha 4, coluna " + coluna + ": o texto saiu do formato JSON"),
                "esperada a coluna " + coluna + ": " + mensagem);
        }
        // Na primeira linha, a marca de ordem de bytes não é um caractere que o editor conte.
        String primeira = (char) 0xFEFF + "{ \"entradas\" @ }";
        assertTrue(exigirParada(primeira).contains("na linha 1, coluna 14: "), "a marca não conta como coluna");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma fala em dois eventos é normal; o mesmo campo duas vezes no mesmo bloco
     * é engano de edição, e o leitor comum ficava com o último valor, que pode não ser o corrigido.
     *
     * <p>INVARIANTES DO DOMÍNIO: entradas repetidas passam; campo repetido para, com o nome do campo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: repetição legítima recusada, ou campo repetido aceito, reprova.
     */
    @Test
    @DisplayName("fala repetida passa; campo repetido no mesmo bloco para")
    void falaRepetidaPassaCampoRepetidoPara() throws IOException {
        exigirAsDuasFalas(cache(CABECALHO + OI + ",\n" + OI + ",\n" + TCHAU + FIM));

        String mensagem = exigirParada(
            INTEIRO.replace("\"traduzido\" : \"Tchau\",", "\"traduzido\" : \"Adeus\", \"traduzido\" : \"Tchau\","));
        assertTrue(mensagem.contains("na linha 5, coluna "), mensagem);
        assertTrue(mensagem.contains(": o campo \"traduzido\" aparece duas vezes no mesmo bloco."), mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um editor que salva em ANSI troca os acentos por bytes que não são UTF-8;
     * mandar procurar uma vírgula ali não levaria a nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: o mesmo texto com acento passa em UTF-8 e para em ISO-8859-1, com o motivo
     * da codificação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: UTF-8 recusado, ou motivo errado, reprova.
     */
    @Test
    @DisplayName("acento em UTF-8 passa; o mesmo acento em ANSI para dizendo a codificação")
    void acentoEmUtf8PassaEmAnsiPara() throws IOException {
        String comAcento = INTEIRO.replace("Tchau", "Até amanhã");
        assertEquals("Até amanhã", servico.carregar(cache(comAcento), ATUAL).mapa().get("Bye"));

        Path arquivo = Files.write(dir.resolve("ep.cache.json"), comAcento.getBytes(StandardCharsets.ISO_8859_1));
        String mensagem = exigirParada(servico, arquivo);
        assertTrue(mensagem.contains("na linha 5, coluna "), mensagem);
        assertTrue(mensagem.contains(": o arquivo não está salvo em UTF-8."), mensagem);
        assertTrue(mensagem.contains("salve o arquivo com a codificação UTF-8"), mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um número onde devia haver outro tipo de valor é dito pelo nome do campo.
     *
     * <p>INVARIANTES DO DOMÍNIO: número no campo numérico passa; texto no campo numérico para, com o nome
     * do campo e a linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tipo errado aceito ou sem o nome do campo reprova.
     */
    @Test
    @DisplayName("valor do tipo errado para dizendo o campo")
    void valorDoTipoErradoPara() throws IOException {
        exigirAsDuasFalas(cache(INTEIRO));

        String mensagem = exigirParada(INTEIRO.replace("\"indice\" : 1", "\"indice\" : \"um\""));
        assertTrue(mensagem.contains("na linha 5, coluna "), mensagem);
        assertTrue(mensagem.contains(": o campo \"indice\" tem um valor do tipo errado."), mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o operador decide pela mensagem o que fazer com horas de tradução. Ela não
     * pode mandar restaurar de uma pasta vazia nem esconder a pasta que tem cópia.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem cópia deste arquivo, nenhuma pasta de versões é citada; com cópia, a
     * pasta citada é a que a contém, com barras normais; consertar vem antes de devolver, e devolver antes
     * de recomeçar do zero.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta inexistente citada, pasta real omitida ou ordem trocada
     * reprova.
     */
    @Test
    @DisplayName("a mensagem só manda devolver versão anterior de uma pasta que tem cópia")
    void mensagemCitaAPastaDeVersoesSoQuandoHaCopia() throws IOException {
        String pasta = versoes().toAbsolutePath().normalize().toString().replace('\\', '/');
        String semCopia = exigirParada(INTEIRO.replace("\"Tchau\",", "\"Tchau\""));
        assertFalse(semCopia.contains("ep.versoes"), semCopia);

        Path arquivo = cache(INTEIRO);
        servico.preservarAntesDaRetraducao(arquivo, false);
        String comCopia = exigirParada(INTEIRO.replace("\"Tchau\",", "\"Tchau\""));

        assertEquals(1, nomes(versoes()).size(), "pré-condição: há uma cópia na pasta");
        int conserto = comCopia.indexOf("\n1) corrija o arquivo nesse ponto");
        int devolver = comCopia.indexOf("\n2) devolva uma versão anterior");
        int doZero = comCopia.indexOf("\n3) para traduzir este episódio do zero");
        assertTrue(conserto > 0 && devolver > conserto && doZero > devolver, comCopia);
        assertTrue(comCopia.contains("Elas estão em: " + pasta + "\n"), comCopia);
        assertTrue(comCopia.contains("as revisões feitas nele deixam de valer"), comCopia);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: arquivo preso por outro programa não é arquivo estragado. Chamar de ilegível
     * mandaria o operador consertar um cache que está bom.
     *
     * <p>INVARIANTES DO DOMÍNIO: com a trava, para com {@code [CACHE NÃO LIDO]} depois das tentativas, sem
     * ser {@code CacheIlegivelException}; solta a trava, o mesmo arquivo serve.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: trava tratada como ausente ou como defeito do conteúdo reprova.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    @DisplayName("arquivo preso por outro programa: não lido, e não ilegível")
    void arquivoPresoNaoEhIlegivel() throws IOException {
        Path arquivo = cache(INTEIRO);

        ArquivoLegendaException preso;
        try (FileChannel trava = FileChannel.open(arquivo, StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_READ)) {
            assertTrue(trava.isOpen());
            preso = assertThrows(ArquivoLegendaException.class, () -> servico.carregar(arquivo, ATUAL),
                "arquivo que existe e não pode ser lido não pode virar cache ausente");
        }

        assertFalse(preso instanceof CacheTraducaoService.CacheIlegivelException, preso.getMessage());
        assertTrue(preso.getMessage().startsWith("[CACHE NÃO LIDO] ep.cache.json existe mas não pôde ser lido ("),
            preso.getMessage());
        assertTrue(preso.getMessage().contains("), mesmo depois de 6 tentativas."), preso.getMessage());
        assertFalse(preso.getMessage().contains("corrija"), preso.getMessage());
        exigirAsDuasFalas(arquivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a geração anterior à troca de lore vai para o mesmo lugar das outras cópias,
     * com a hora em UTC. Com a hora local, uma cópia feita depois de mudar o fuso aparecia antes das
     * outras, e a restauração pegava a versão errada.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o fuso da máquina a 14 horas do UTC, o nome da cópia traz o instante
     * UTC da chamada e o começo do hash anterior; a cópia tem os bytes do cache; o cache continua no lugar;
     * a mesma lore não copia nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia fora do lugar, em hora local ou com outros bytes reprova. O
     * fuso anterior volta no fim, com ou sem falha.
     */
    @Test
    @DisplayName("troca de lore guarda a geração na pasta de versões, com a hora em UTC")
    void geracaoAnteriorVaiParaAPastaDeVersoesEmUtc() throws IOException {
        Path arquivo = cache(INTEIRO);
        assertNull(servico.carregar(arquivo, ATUAL).copiaDaGeracao(), "a mesma lore não copia nada");
        assertEquals(List.of(), nomes(versoes()));

        ProvenienciaCache outraLore = new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "fedcba9876543210", "gemma", "en", "pt-BR");
        TimeZone fuso = TimeZone.getDefault();
        Instant antes = Instant.now();
        Path copia;
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"));
            copia = servico.carregar(arquivo, outraLore).copiaDaGeracao();
        } finally {
            TimeZone.setDefault(fuso);
        }
        Instant depois = Instant.now();

        assertEquals(versoes().toAbsolutePath().normalize(), copia.getParent());
        String nome = copia.getFileName().toString();
        assertTrue(nome.endsWith("_antes-de-troca-de-proveniencia-01234567.bak"), nome);
        Instant carimbo = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS'Z'").withZone(ZoneOffset.UTC)
            .parse(nome.substring(0, nome.indexOf('_')), Instant::from);
        assertFalse(carimbo.isBefore(antes.minusMillis(1)) || carimbo.isAfter(depois),
            carimbo + " fora de " + antes + " a " + depois);
        assertArrayEquals(Files.readAllBytes(arquivo), Files.readAllBytes(copia), "a cópia tem os bytes analisados");
        assertEquals(List.of("ep.cache.json"), nomes(dir), "nada ao lado do cache");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem a cópia da geração anterior, a gravação do fim apagaria a única versão com
     * as revisões daquela lore; antes, a falha só aparecia no log e o episódio seguia.
     *
     * <p>INVARIANTES DO DOMÍNIO: com a pasta de versões inutilizável, a troca de lore para, com o cache
     * igual e o caminho dele na mensagem, escrito com barras normais; a mesma lore, que não precisa de
     * cópia, segue; com a pasta liberada, a troca de lore volta a passar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: carga que segue sem a cópia, cache mexido ou parada da mesma lore
     * reprova.
     */
    @Test
    @DisplayName("geração anterior que não pôde ser copiada para a troca de lore; a mesma lore segue")
    void geracaoQueNaoPodeSerCopiadaPara() throws IOException {
        Path arquivo = cache(INTEIRO);
        byte[] antes = Files.readAllBytes(arquivo);
        ProvenienciaCache outraLore = new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "fedcba9876543210", "gemma", "en", "pt-BR");
        Files.createDirectories(versoes().getParent());
        Files.writeString(versoes(), "um arquivo no lugar da pasta");

        String mensagem = assertThrows(ArquivoLegendaException.class, () -> servico.carregar(arquivo, outraLore),
            "sem a cópia, a geração anterior se perderia na gravação do fim").getMessage();

        assertArrayEquals(antes, Files.readAllBytes(arquivo), "o cache fica como estava");
        assertEquals(List.of("ep.cache.json"), nomes(dir), "nada ao lado do cache");
        assertTrue(mensagem.startsWith("A geração anterior do cache "
            + arquivo.toAbsolutePath().toString().replace('\\', '/') + " não pôde ser guardada"), mensagem);
        assertTrue(mensagem.contains("parou antes de usar o modelo"), mensagem);
        exigirAsDuasFalas(arquivo);

        Files.delete(versoes());
        assertEquals(2, servico.carregar(arquivo, outraLore).invalidadas(), "com a pasta livre, a troca passa");
        assertEquals(1, nomes(versoes()).size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a geração anterior entra uma vez só na pasta de backups: a cópia da carga vale
     * como o backup da gravação do fim.
     *
     * <p>INVARIANTES DO DOMÍNIO: com a cópia da carga entregue, uma cópia ao todo; com o cache mudado por
     * fora entre a carga e a gravação, ela não autoriza a troca: a alteração fica no cache.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: geração duplicada, ou alteração por fora substituída, reprova.
     */
    @Test
    @DisplayName("a cópia da carga vale como backup da gravação do fim, e não autoriza trocar um cache que mudou")
    void copiaDaCargaNaoDuplicaNaGravacaoDoFim() throws IOException {
        Path arquivo = cache(INTEIRO);
        ProvenienciaCache outraLore = new ProvenienciaCache(
            ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "fedcba9876543210", "gemma", "en", "pt-BR");
        List<EntradaCache> novas = List.of(new EntradaCache(0, "Default", "Hi", "Olá", "en", "pt-BR"));

        CacheTraducaoService.ResultadoCarga carga = servico.carregar(arquivo, outraLore);
        Path copia = carga.copiaDaGeracao();
        servico.salvar(arquivo, outraLore, novas, "traducao-fim", copia, carga.versaoLida());
        assertEquals(List.of(copia.getFileName().toString()), nomes(versoes()), "uma cópia da geração, não duas");

        cache(INTEIRO);
        CacheTraducaoService.ResultadoCarga segunda = servico.carregar(arquivo, outraLore);
        String corrigido = INTEIRO.replace("Tchau", "Adeus");
        cache(corrigido);
        assertThrows(CacheTraducaoService.CacheEmConflitoException.class, () -> servico.salvar(
            arquivo, outraLore, novas, "traducao-fim", segunda.copiaDaGeracao(), segunda.versaoLida()));
        assertEquals(corrigido, Files.readString(arquivo), "a alteração feita por fora ficou no cache");
        assertEquals(2, nomes(versoes()).size(), "uma cópia por carga; nada foi substituído na segunda");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a retradução liberada mantém as falas revisadas por uma pessoa, e por isso
     * precisa abrir o cache. Se ele não abre, para como as outras cargas; tirado do caminho, como a mensagem
     * ensina, ela refaz tudo.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o cache quebrado, nada muda nem é copiado, e o texto é o mesmo da carga
     * comum com a frase que explica a parada; sem o arquivo no lugar, a execução segue sem nada a aproveitar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache quebrado ignorado, ou execução presa depois de ele sair do
     * lugar, reprova.
     */
    @Test
    @DisplayName("retradução liberada para com o cache ilegível; com ele fora da pasta, refaz tudo")
    void retraducaoParaComOCacheIlegivel() throws IOException {
        Path arquivo = cache("{ \"entradas\" : [ quebrado");
        byte[] antes = Files.readAllBytes(arquivo);
        String daCarga = exigirParada(servico, arquivo);

        String mensagem = assertThrows(CacheTraducaoService.CacheIlegivelException.class,
            () -> servico.preservarAntesDaRetraducao(arquivo, false)).getMessage();

        assertEquals(daCarga, mensagem.replace("\nVocê pediu para refazer este arquivo, mas as falas que você revisou "
            + "são mantidas, e sem abrir o cache não dá para saber quais são.", ""));
        assertFalse(mensagem.equals(daCarga), "a mensagem explica por que parou mesmo com o pedido de refazer");
        assertArrayEquals(antes, Files.readAllBytes(arquivo));
        assertEquals(List.of(), nomes(versoes()));

        Files.move(arquivo, Files.createDirectory(dir.resolve("fora")).resolve("ep.cache.json"));
        CacheTraducaoService.ResultadoCarga carga = servico.preservarAntesDaRetraducao(arquivo, false);
        assertTrue(carga.mapa().isEmpty() && carga.revisoes().isEmpty());
        assertNull(carga.copiaDaGeracao());
    }
}

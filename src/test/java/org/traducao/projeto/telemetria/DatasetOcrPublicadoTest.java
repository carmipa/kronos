package org.traducao.projeto.telemetria;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta;
import org.traducao.projeto.legendasOcr.domain.Conserto;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Desfecho;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Leitura;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Tempos;
import org.traducao.projeto.legendasOcr.domain.RevisaoDaLegenda;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.infrastructure.TelemetriaOcrAdapter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.telemetria.FixtureCaminhoWindows.c;
import static org.traducao.projeto.telemetria.FixtureCaminhoWindows.marcadorDrive;

/**
 * PROPÓSITO DE NEGÓCIO: percorre o caminho da leitura de legendas em imagem até o dataset: a fatia grava em
 * {@code logs/}, o publicador lê, e aqui se confere o que ficou nos arquivos públicos.
 *
 * <p>INVARIANTES DO DOMÍNIO: nada do que foi publicado some nem se repete; vazio é o que não foi medido e zero é o
 * que deu zero; fala e caminho não saem em arquivo nenhum.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando a linha. Só a pasta temporária é escrita; git e rede
 * não são tocados.
 */
class DatasetOcrPublicadoTest {

    /** SHA-256 de "abc", do exemplo publicado no padrão FIPS 180-2. */
    private static final String SHA_DE_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    /** SHA-256 de arquivo sem nenhum byte, também publicado. */
    private static final String SHA_DE_VAZIO = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private static final String NOME_COM_VIRGULA = "Ação - 02, parte 1.sup";

    @TempDir
    Path raiz;

    private final ObjectMapper json = new ObjectMapper();
    private String baseAnterior;
    private TelemetriaOcrAdapter fatia;
    private TelemetriaDatasetService publicador;
    private Path metrics;
    private Path acervo;
    private Path acervoDeRevisoes;

    @BeforeEach
    void usarPastaTemporaria() throws IOException {
        baseAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, raiz.toString());
        fatia = new TelemetriaOcrAdapter(json, new TelemetriaService());
        publicador = new TelemetriaDatasetService(null, null, null, null);
        metrics = Files.createDirectories(raiz.resolve("metrics"));
        Path logs = Files.createDirectories(raiz.resolve("logs"));
        acervo = logs.resolve(TelemetriaDatasetService.NOME_ARQUIVO_OCR_LOCAL);
        acervoDeRevisoes = logs.resolve(TelemetriaDatasetService.NOME_ARQUIVO_OCR_REVISOES_LOCAL);
    }

    @AfterEach
    void devolverBase() {
        if (baseAnterior == null) {
            System.clearProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        } else {
            System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, baseAnterior);
        }
    }

    @Test
    @DisplayName("o que a fatia gravou chega inteiro ao JSONL e à tabela, com a mesma soma de falas")
    void doAcervoATabela() throws IOException {
        gravarQuatroArquivos();
        fatia.registrarRevisao(new RevisaoDaLegenda("obra_x", 9, 5, 3, 2, 1, 4, false), arquivo("ep1.sup", "abc"));
        fatia.registrarRevisao(new RevisaoDaLegenda("obra_x", 4, 1, 1, 0, 2, 0, false), arquivo("ep1.sup", "abc"));
        umaPorSegundo(acervoDeRevisoes);

        assertEquals(4, publicador.acumularExecucoesOcr(metrics));
        assertEquals(2, publicador.acumularRevisoesOcr(metrics));
        // Quatro arquivos, duas revisões e as linhas únicas das tabelas de resumo e de ambiente.
        assertEquals(4 + 2 + 2, publicador.publicarCsv(metrics, json.createObjectNode()));

        mesmasMedidas(acervo, publicadas(), "leitura", "tempos", "desfecho", "imagens");
        mesmasMedidas(acervoDeRevisoes, revisoesPublicadas(), "revisadas", "textoMudado", "pronta");
        List<Map<String, String>> revisoes = tabela("kronos-ocr-revisoes.csv");
        assertEquals(tabela("kronos-ocr.csv").getFirst().get("idArquivo").length(), 16);
        assertTrue(tabela("kronos-ocr.csv").stream().anyMatch(
            linha -> linha.get("idArquivo").equals(revisoes.getFirst().get("idArquivo"))),
            "a revisão se liga à conversão pelo código do arquivo");
        assertEquals(4, tabela("kronos-ocr.csv").size());
        assertEquals(2, tabela("kronos-ocr-revisoes.csv").size());
        int falasNoAcervo = 0;
        for (String linha : Files.readAllLines(acervo)) {
            falasNoAcervo += json.readTree(linha).at("/leitura/falas").asInt();
        }
        assertEquals(90 + 35, falasNoAcervo);
        assertEquals(falasNoAcervo, tabela("kronos-ocr.csv").stream().map(linha -> linha.get("falas"))
            .filter(celula -> !celula.isEmpty()).mapToInt(Integer::parseInt).sum());
    }

    @Test
    @DisplayName("cada célula na sua coluna: vazio é o que não foi medido, zero é o que deu zero")
    void cadaCelulaNaSuaColuna() throws IOException {
        gravarQuatroArquivos();
        publicador.acumularExecucoesOcr(metrics);
        publicador.publicarCsv(metrics, json.createObjectNode());

        List<Map<String, String>> linhas = tabela("kronos-ocr.csv");
        linhas.forEach(DatasetOcrPublicadoTest::tirarIdentificacao);
        assertEquals("{schemaVersion=2, tipoImagem=PGS, motor=Windows.Media.Ocr, idioma=en-US, contextoId=obra_x"
            + ", topoComoMusica=true, desfecho=COM_PENDENCIA, causa=, imagens=101"
            + ", falas=90, vazias=11, noTopo=5, emItalico=6, falasComDuvida=8"
            + ", duvidaNaoLida=1, duvidaPalavra=7, duvidaSimbolo=0, duvidaLetraSolta=2, duvidaTinta=3, duvidaReleitura=5"
            + ", duvidaTempo=4"
            + ", falasConsertadas=60, consertoPonto=13, consertoSeta=14, consertoIOuL=15, consertoNomeDaObra=16"
            + ", consertoExclamacao=17, consertoReticencias=0, consertoEspaco=18, consertoApostrofo=26, consertoDigito=27"
            + ", tinta=NOS_DOIS_SENTIDOS, nomesAceitos=19, correcoesReaproveitadas=20"
            + ", leituraMs=21, ocrMs=22, conferenciaMs=23, escritaMs=24, totalMs=95}", linhas.get(0).toString());
        assertEquals("{schemaVersion=2, tipoImagem=VOBSUB, motor=Windows.Media.Ocr, idioma=en-US, contextoId=sem_lore"
            + ", topoComoMusica=false, desfecho=CONCLUIDA, causa=, imagens=35"
            + ", falas=35, vazias=0, noTopo=0, emItalico=0, falasComDuvida=0"
            + ", duvidaNaoLida=0, duvidaPalavra=0, duvidaSimbolo=0, duvidaLetraSolta=0, duvidaTinta=0, duvidaReleitura=0"
            + ", duvidaTempo=0"
            + ", falasConsertadas=0, consertoPonto=0, consertoSeta=0, consertoIOuL=0, consertoNomeDaObra=0"
            + ", consertoExclamacao=0, consertoReticencias=0, consertoEspaco=0, consertoApostrofo=, consertoDigito="
            + ", tinta=DESLIGADA, nomesAceitos=0, correcoesReaproveitadas=0"
            + ", leituraMs=0, ocrMs=2, conferenciaMs=3, escritaMs=4, totalMs=9}", linhas.get(1).toString());
        String semLeitura = ", falas=, vazias=, noTopo=, emItalico=, falasComDuvida=, duvidaNaoLida=, duvidaPalavra="
            + ", duvidaSimbolo=, duvidaLetraSolta=, duvidaTinta=, duvidaReleitura=, duvidaTempo=, falasConsertadas="
            + ", consertoPonto="
            + ", consertoSeta=, consertoIOuL=, consertoNomeDaObra=, consertoExclamacao=, consertoReticencias="
            + ", consertoEspaco=, consertoApostrofo=, consertoDigito=, tinta=, nomesAceitos=, correcoesReaproveitadas=";
        assertEquals("{schemaVersion=2, tipoImagem=PGS, motor=Windows.Media.Ocr, idioma=en-US, contextoId=obra_x"
            + ", topoComoMusica=false, desfecho=FALHOU, causa=OCR_PRAZO_ESGOTADO, imagens=12" + semLeitura
            + ", leituraMs=6, ocrMs=, conferenciaMs=, escritaMs=, totalMs=7}", linhas.get(2).toString());
        assertEquals("{schemaVersion=2, tipoImagem=PGS, motor=Windows.Media.Ocr, idioma=en-US, contextoId=obra_x"
            + ", topoComoMusica=false, desfecho=NAO_ALCANCADA, causa=PARADA_PEDIDA, imagens=" + semLeitura
            + ", leituraMs=, ocrMs=, conferenciaMs=, escritaMs=, totalMs=}", linhas.get(3).toString());
    }

    @Test
    @DisplayName("linha de antes da segunda leitura: o motivo novo fica vazio, o que ela já media continua zero")
    void linhaDeAntesDaSegundaLeitura() throws IOException {
        ObjectNode antiga = umaExecucao();
        antiga.put("schemaVersion", 1);
        ObjectNode duvidas = (ObjectNode) antiga.at("/leitura/duvidas");
        duvidas.remove("RELEITURA");
        duvidas.remove("TINTA");
        Files.writeString(acervo, antiga + "\n");

        publicador.acumularExecucoesOcr(metrics);
        publicador.publicarCsv(metrics, json.createObjectNode());

        Map<String, String> linha = tabela("kronos-ocr.csv").getFirst();
        assertEquals("1", linha.get("schemaVersion"));
        assertEquals("", linha.get("duvidaReleitura"), "a versao 1 nao relia a imagem: nao medido nao e zero");
        assertEquals("0", linha.get("duvidaTinta"), "o mesmo motivo ausente, numa conta que a versao 1 ja fazia");
        assertEquals("7", linha.get("duvidaPalavra"));
    }

    @Test
    @DisplayName("conserto que nasceu sem mudar a versão da linha: ausente é vazio, contado e zerado é zero")
    void linhaDeAntesDoApostrofoEDoDigito() throws IOException {
        ObjectNode antiga = umaExecucao();
        ((ObjectNode) antiga.at("/leitura/consertos")).remove("APOSTROFO");
        ((ObjectNode) antiga.at("/leitura/consertos")).put("DIGITO", 0);
        Files.writeString(acervo, antiga + "\n");

        publicador.acumularExecucoesOcr(metrics);
        publicador.publicarCsv(metrics, json.createObjectNode());

        Map<String, String> linha = tabela("kronos-ocr.csv").getFirst();
        assertEquals("", linha.get("consertoApostrofo"), "não medido não é zero");
        assertEquals("0", linha.get("consertoDigito"));
    }

    @Test
    @DisplayName("a revisão salva tem a tabela dela, uma coluna por número")
    void tabelaDasRevisoes() throws IOException {
        fatia.registrarRevisao(new RevisaoDaLegenda("obra_x", 9, 5, 3, 2, 1, 4, false), arquivo("ep1.sup", "abc"));
        publicador.acumularRevisoesOcr(metrics);
        publicador.publicarCsv(metrics, json.createObjectNode());

        Map<String, String> linha = tabela("kronos-ocr-revisoes.csv").getFirst();
        tirarIdentificacao(linha);
        assertEquals("{schemaVersion=1, contextoId=obra_x, revisadas=9, textoMudado=5"
            + ", confirmadasSemMudar=3, tempoCorrigido=2, naoEramFala=1, pendentesRestantes=4, pronta=false}",
            linha.toString());
    }

    @Test
    @DisplayName("publicar de novo não repete linha, e acervo local podado não encolhe o publicado")
    void soCresce() throws IOException {
        gravarQuatroArquivos();
        publicador.acumularExecucoesOcr(metrics);
        List<String> antes = Files.readAllLines(publicadas());

        FileTime antigo = FileTime.fromMillis(0);
        Files.setLastModifiedTime(publicadas(), antigo);
        assertEquals(0, publicador.acumularExecucoesOcr(metrics));
        assertEquals(antes, Files.readAllLines(publicadas()));
        assertEquals(antigo, Files.getLastModifiedTime(publicadas()), "sem nada novo o arquivo nem é tocado");

        Files.write(acervo, antes.subList(3, 4));
        fatia.registrarArquivo(boa(), arquivo("ep5.sup", "abc"));
        assertEquals(1, publicador.acumularExecucoesOcr(metrics));
        List<String> depois = Files.readAllLines(publicadas());
        assertEquals(antes, depois.subList(0, 4), "as linhas que o acervo local perdeu continuam publicadas");
        assertEquals(5, depois.size());
        assertFalse(depois.getLast().contains("ep5"), "o nome do arquivo não sai: " + depois.getLast());
    }

    @Test
    @DisplayName("dois arquivos gravados no mesmo instante são duas linhas")
    void mesmoInstante() throws IOException {
        ObjectNode linha = umaExecucao();
        ObjectNode outroArquivo = linha.deepCopy().put("arquivo", "outro.sup").put("sha256Entrada", SHA_DE_VAZIO);
        Files.writeString(acervo, linha + "\n" + outroArquivo + "\n" + linha + "\n");
        assertEquals(2, publicador.acumularExecucoesOcr(metrics), "o terceiro é o primeiro repetido");

        ObjectNode revisao = umaRevisao();
        ObjectNode deOutraLegenda = revisao.deepCopy().put("sha256Entrada", SHA_DE_VAZIO);
        Files.writeString(acervoDeRevisoes, revisao + "\n" + deOutraLegenda + "\n" + revisao + "\n");
        assertEquals(2, publicador.acumularRevisoesOcr(metrics));
    }

    @Test
    @DisplayName("revisão de arquivo que não deu para identificar também é publicada")
    void revisaoSemImpressao() throws IOException {
        Path sumiu = raiz.resolve("sumiu.sup");
        fatia.registrarRevisao(new RevisaoDaLegenda("obra_x", 3, 3, 0, 0, 0, 4, false), sumiu);
        fatia.registrarRevisao(new RevisaoDaLegenda("obra_x", 2, 1, 1, 0, 0, 2, false), sumiu);
        umaPorSegundo(acervoDeRevisoes);

        assertEquals(2, publicador.acumularRevisoesOcr(metrics));
        assertEquals(0, publicador.acumularRevisoesOcr(metrics));
        publicador.publicarCsv(metrics, json.createObjectNode());
        List<Map<String, String>> linhas = tabela("kronos-ocr-revisoes.csv");
        assertEquals(List.of("", ""), linhas.stream().map(linha -> linha.get("idArquivo")).toList());
        assertEquals(List.of("3", "2"), linhas.stream().map(linha -> linha.get("revisadas")).toList());
    }

    @Test
    @DisplayName("linha que não dá para ler, ou que não diz de quem é, não leva as outras junto")
    void linhaIlegivel() throws IOException {
        ObjectNode boa = umaExecucao();
        ObjectNode semArquivo = boa.deepCopy();
        semArquivo.remove("arquivo");
        ObjectNode semData = boa.deepCopy();
        semData.remove("registradoEm");
        ObjectNode ultima = boa.deepCopy().put("arquivo", "ultima.sup").put("sha256Entrada", SHA_DE_VAZIO);
        Files.writeString(acervo, String.join("\n", boa.toString(), "{\"registradoEm\":\"2026", "[1,2]", "",
            semArquivo.toString(), semData.toString(), ultima.toString()) + "\n");

        assertEquals(2, publicador.acumularExecucoesOcr(metrics));
        assertEquals(2, Files.readAllLines(publicadas()).size());
    }

    @Test
    @DisplayName("fala e caminho não saem em arquivo nenhum, nem os que já estavam publicados")
    void soOQueEstaDeclarado() throws IOException {
        String caminho = c("animes", "pasta reconhecivel", "ep1.sup");
        ObjectNode limpa = umaExecucao();
        ObjectNode suja = limpa.deepCopy().put("texto", "uma fala").put("caminho", caminho)
            .put("arquivo", caminho).put("motor", caminho).put("idioma", "uma fala");
        suja.putObject("causa").put("texto", "uma fala");
        ((ObjectNode) suja.get("leitura")).put("texto", "uma fala").put("falas", "uma fala");
        ((ObjectNode) suja.at("/leitura/duvidas")).put("uma fala", 1).put("PALAVRA", "uma fala");
        ObjectNode semObjeto = limpa.deepCopy().put("arquivo", "ep2.sup").put("sha256Entrada", "s2").put("leitura", "uma fala");
        ObjectNode jaPublicada = suja.deepCopy().put("arquivo", "ep0.sup").put("sha256Entrada", "s0").put("motor", "ok");
        Files.writeString(publicadas(), jaPublicada + "\n");
        Files.writeString(acervo, limpa.put("arquivo", "limpa.sup").put("sha256Entrada", "s1") + "\n" + suja + "\n" + semObjeto + " uma fala\n");
        ObjectNode revisao = umaRevisao().put("texto", "uma fala").put("caminho", caminho).put("contextoId", caminho);
        Files.writeString(acervoDeRevisoes, revisao + "\n");

        assertEquals(3, publicador.acumularExecucoesOcr(metrics));
        assertEquals(1, publicador.acumularRevisoesOcr(metrics));
        publicador.publicarCsv(metrics, json.createObjectNode());

        int lidos = 0;
        try (Stream<Path> arquivos = Files.walk(metrics)) {
            for (Path publicado : arquivos.filter(Files::isRegularFile).toList()) {
                String texto = Files.readString(publicado);
                lidos++;
                for (String proibido : List.of("uma fala", "\"texto\"", "caminho", "reconhecivel", ".sup", marcadorDrive('C'))) {
                    assertFalse(texto.contains(proibido), publicado.getFileName() + " traz " + proibido + ": " + texto);
                }
            }
        }
        assertTrue(lidos >= 17, "dois acervos, quatorze tabelas e a conferência da chave; li " + lidos);
        Map<String, String> daSuja = tabela("kronos-ocr.csv").stream()
            .filter(linha -> linha.get("motor").isEmpty()).findFirst().orElseThrow();
        assertEquals("", daSuja.get("motor"));
        assertEquals("", daSuja.get("falas"));
        assertEquals("", daSuja.get("duvidaPalavra"), "valor recusado não é zero");
        assertEquals("0", daSuja.get("duvidaSimbolo"));
        assertEquals("11", daSuja.get("vazias"), "o que é número continua lá");
    }

    @Test
    @DisplayName("sem nenhuma conversão, as tabelas saem só com o cabeçalho")
    void semAcervo() throws IOException {
        assertEquals(0, publicador.acumularExecucoesOcr(metrics));
        assertEquals(0, publicador.acumularRevisoesOcr(metrics));
        publicador.publicarCsv(metrics, json.createObjectNode());

        assertFalse(Files.exists(publicadas()) || Files.exists(revisoesPublicadas()));
        assertEquals(1, Files.readAllLines(metrics.resolve("csv").resolve("kronos-ocr.csv")).size());
        assertEquals(1, Files.readAllLines(metrics.resolve("csv").resolve("kronos-ocr-revisoes.csv")).size());
    }

    /** Leitura inteira, leitura que deu zero, arquivo que falhou no meio e arquivo que nem foi aberto. */
    /** A identificação muda a cada chave sorteada: confere a forma dela e deixa só as medidas para comparar. */
    private static void tirarIdentificacao(Map<String, String> linha) {
        assertFalse(linha.remove("registradoEm").isBlank());
        assertEquals("3", linha.remove("formatoPublico"));
        assertTrue(linha.remove("idArquivo").matches("[0-9a-f]{16}"), linha.toString());
        List.of("idMidia", "temporada", "episodio", "faixa", "resolucaoDeclarada", "codecDeclarado")
            .forEach(linha::remove);
        assertFalse(linha.remove("versao").isBlank());
        assertEquals("", linha.remove("rodada"), "estes testes gravam fora de um pedido");
    }

    private void mesmasMedidas(Path local, Path publicado, String... campos) throws IOException {
        List<String> locais = Files.readAllLines(local);
        List<String> publicadas = Files.readAllLines(publicado);
        assertEquals(locais.size(), publicadas.size());
        for (int i = 0; i < locais.size(); i++) {
            for (String campo : campos) {
                assertEquals(json.readTree(locais.get(i)).get(campo), json.readTree(publicadas.get(i)).get(campo), campo);
            }
        }
    }

    private void gravarQuatroArquivos() throws IOException {
        fatia.registrarArquivo(boa(), arquivo(NOME_COM_VIRGULA, "abc"));
        arquivo("ep2.sub", "");
        fatia.registrarArquivo(new ExecucaoOcr(TipoImagem.VOBSUB, "Windows.Media.Ocr", "en-US", "sem_lore", false, 35,
            new Leitura(35, 0, 0, 0, 0, Map.of(), 0, Map.of(), ConferenciaDeTinta.DESLIGADA, 0, 0),
            new Tempos(0L, 2L, 3L, 4L, 9), Desfecho.CONCLUIDA, null), arquivo("ep2.idx", "abc"));
        fatia.registrarArquivo(new ExecucaoOcr(TipoImagem.PGS, "Windows.Media.Ocr", "en-US", "obra_x", false, 12,
            null, new Tempos(6L, null, null, null, 7), Desfecho.FALHOU, CausaFalha.OCR_PRAZO_ESGOTADO),
            arquivo("ep3.sup", ""));
        fatia.registrarArquivo(new ExecucaoOcr(TipoImagem.PGS, "Windows.Media.Ocr", "en-US", "obra_x", false, null,
            null, null, Desfecho.NAO_ALCANCADA, CausaFalha.PARADA_PEDIDA), arquivo("ep4.sup", "abc"));
        umaPorSegundo(acervo);
    }

    /** O acervo publicado sai na ordem do relógio, e aqui as linhas são gravadas no mesmo milésimo. */
    private void umaPorSegundo(Path arquivo) throws IOException {
        List<String> linhas = new ArrayList<>();
        for (String linha : Files.readAllLines(arquivo)) {
            linhas.add(((ObjectNode) json.readTree(linha))
                .put("registradoEm", "2026-01-01T10:00:0" + linhas.size() + "Z").toString());
        }
        Files.write(arquivo, linhas);
    }

    private static ExecucaoOcr boa() {
        return new ExecucaoOcr(TipoImagem.PGS, "Windows.Media.Ocr", "en-US", "obra_x", true, 101,
            new Leitura(90, 11, 5, 6, 8,
                Map.of(Duvida.NAO_LIDA, 1, Duvida.PALAVRA, 7, Duvida.LETRA_SOLTA, 2, Duvida.TINTA, 3,
                    Duvida.RELEITURA, 5, Duvida.TEMPO, 4),
                60, Map.of(Conserto.PONTO, 13, Conserto.SETA, 14, Conserto.I_OU_L, 15, Conserto.NOME_DA_OBRA, 16,
                    Conserto.EXCLAMACAO, 17, Conserto.ESPACO, 18,
                    Conserto.APOSTROFO, 26, Conserto.DIGITO, 27), ConferenciaDeTinta.NOS_DOIS_SENTIDOS, 19, 20),
            new Tempos(21L, 22L, 23L, 24L, 95), Desfecho.COM_PENDENCIA, null);
    }

    private ObjectNode umaExecucao() throws IOException {
        fatia.registrarArquivo(boa(), arquivo("ep1.sup", "abc"));
        return (ObjectNode) json.readTree(Files.readAllLines(acervo).getLast());
    }

    private ObjectNode umaRevisao() throws IOException {
        fatia.registrarRevisao(new RevisaoDaLegenda("obra_x", 9, 5, 3, 2, 1, 4, false), arquivo("ep1.sup", "abc"));
        return (ObjectNode) json.readTree(Files.readAllLines(acervoDeRevisoes).getLast());
    }

    private Path arquivo(String nome, String conteudo) throws IOException {
        return Files.writeString(raiz.resolve(nome), conteudo);
    }

    private Path publicadas() {
        return metrics.resolve(TelemetriaDatasetService.NOME_ARQUIVO_OCR);
    }

    private Path revisoesPublicadas() {
        return metrics.resolve(TelemetriaDatasetService.NOME_ARQUIVO_OCR_REVISOES);
    }

    /** As linhas da tabela, cada célula pelo nome da coluna. */
    private List<Map<String, String>> tabela(String nome) throws IOException {
        List<String> linhas = Files.readAllLines(metrics.resolve("csv").resolve(nome));
        List<String> colunas = celulas(linhas.getFirst());
        List<Map<String, String>> tabela = new ArrayList<>();
        for (String linha : linhas.subList(1, linhas.size())) {
            List<String> celulas = celulas(linha);
            assertEquals(colunas.size(), celulas.size(), linha);
            Map<String, String> porColuna = new LinkedHashMap<>();
            for (int i = 0; i < colunas.size(); i++) {
                porColuna.put(colunas.get(i), celulas.get(i));
            }
            tabela.add(porColuna);
        }
        return tabela;
    }

    private static List<String> celulas(String linha) {
        List<String> celulas = new ArrayList<>();
        for (String celula : linha.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)", -1)) {
            celulas.add(celula.startsWith("\"") ? celula.substring(1, celula.length() - 1) : celula);
        }
        return celulas;
    }
}

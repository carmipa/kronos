package org.traducao.projeto.legendasExtracao.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.PastaNegada;
import org.traducao.projeto.core.io.VideosDeTeste;
import org.traducao.projeto.legendasExtracao.application.strategy.ExtratorAssStrategy;
import org.traducao.projeto.legendasExtracao.application.strategy.ExtratorPgsStrategy;
import org.traducao.projeto.legendasExtracao.application.strategy.ExtratorSrtStrategy;
import org.traducao.projeto.legendasExtracao.domain.ExtratorException;
import org.traducao.projeto.legendasExtracao.domain.FaixaLegenda;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;
import org.traducao.projeto.legendasExtracao.domain.ItemExtracao;
import org.traducao.projeto.legendasExtracao.domain.RelatorioExtracao;
import org.traducao.projeto.legendasExtracao.domain.StatusExtracao;
import org.traducao.projeto.legendasExtracao.domain.exceptions.ExtracaoTimeoutException;
import org.traducao.projeto.legendasExtracao.domain.ports.ExtratorVideoPort;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cobre a orquestração do extrator sem ferramentas externas: seleção de faixa
 * pela strategy real, extração para arquivo temporário, validação de saída,
 * guarda anti-sobrescrita, cleanup de parcial, classificação de timeout e o
 * mapeamento da telemetria.
 */
class ExtrairLegendaUseCaseTest {

    private enum Modo { SUCESSO, VAZIO, CONTEUDO_SRT, TIMEOUT, FALHA }

    /** Adaptador de vídeo fake: suporta .mkv e simula a extração conforme o modo. */
    private static final class FakeAdapter implements ExtratorVideoPort {
        private final List<FaixaLegenda> faixas;
        private final Modo modo;

        FakeAdapter(List<FaixaLegenda> faixas, Modo modo) {
            this.faixas = faixas;
            this.modo = modo;
        }

        @Override public boolean suporta(Path v) { return v.toString().toLowerCase().endsWith(".mkv"); }
        @Override public void validarInfraestrutura() { }
        @Override public List<FaixaLegenda> identificarFaixas(Path v) { return faixas; }

        @Override
        public void extrairTrilha(Path v, int trackId, Path caminhoSaida) {
            switch (modo) {
                case TIMEOUT -> throw new ExtracaoTimeoutException("timeout simulado");
                case FALHA -> throw new ExtratorException("falha simulada");
                case VAZIO -> escrever(caminhoSaida, "");
                case CONTEUDO_SRT -> escrever(caminhoSaida, "1\n00:00:01,000 --> 00:00:02,000\nOi\n");
                case SUCESSO -> escrever(caminhoSaida,
                    "[Script Info]\n[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Oi");
            }
        }

        private void escrever(Path out, String conteudo) {
            try {
                Files.writeString(out, conteudo, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new ExtratorException("io", e);
            }
        }
    }

    /** Captura a operação registrada sem tocar em disco (não chama super). */
    private static final class TelemetriaSpy extends TelemetriaService {
        OperacaoTelemetria ultima;
        @Override public void registrarOperacao(OperacaoTelemetria op) { this.ultima = op; }
    }

    private static FaixaLegenda faixaAss() {
        return new FaixaLegenda(2, "subtitles", "SubStationAlpha", "S_TEXT/ASS", "eng", "Full", true, false);
    }

    private static FaixaLegenda faixaPgs() {
        return new FaixaLegenda(3, "subtitles", "HDMV PGS", "S_HDMV/PGS", "por", "Sem Titulo", false, true);
    }

    private static ExtrairLegendaUseCase useCase(List<FaixaLegenda> faixas, Modo modo, TelemetriaService tel) {
        return new ExtrairLegendaUseCase(
            List.of(new FakeAdapter(faixas, modo)),
            List.of(new ExtratorAssStrategy()),
            tel);
    }

    private static Path prepararVideo(Path base) throws IOException {
        Path videos = Files.createDirectory(base.resolve("videos"));
        Files.writeString(videos.resolve("Ep01.mkv"), "fake");
        return videos;
    }

    /** Adaptador que no 2º vídeo falha como o MkvToolNixAdapter real: com ou sem a parada religando a flag. */
    private static final class AdaptadorQueFalhaNoSegundo implements ExtratorVideoPort {
        private final boolean comParada;
        private int chamadas = 0;

        AdaptadorQueFalhaNoSegundo(boolean comParada) { this.comParada = comParada; }

        @Override public boolean suporta(Path v) { return v.toString().endsWith(".mkv"); }
        @Override public void validarInfraestrutura() { }
        @Override public List<FaixaLegenda> identificarFaixas(Path v) {
            if (++chamadas == 2) {
                if (comParada) {
                    Thread.currentThread().interrupt();
                }
                throw new ExtratorException("Falha ao invocar mkvmerge para identificar: " + v);
            }
            return List.of(faixaAss());
        }
        @Override public void extrairTrilha(Path v, int trackId, Path caminhoSaida) {
            try {
                Files.writeString(caminhoSaida, "[Script Info]\n[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Oi");
            } catch (IOException e) {
                throw new ExtratorException("io", e);
            }
        }
    }

    private static Path prepararVideos(Path base, int n) throws IOException {
        Path videos = Files.createDirectory(base.resolve("lote"));
        for (int i = 1; i <= n; i++) {
            Files.writeString(videos.resolve(String.format("Ep%02d.mkv", i)), "fake");
        }
        return videos;
    }

    /**
     * E4 da auditoria de 08/10/2026 (reproduzido: 400 MKV, Parar aos 6 s -> 66 OK, 334 "FALHA"
     * e banner SUCESSO): a parada do operador não é falha. O CONTROLE é a MESMA exceção sem
     * a parada: aí é falha de verdade e o lote segue.
     */
    @Test
    void paradaDoOperadorNaoViraFalhaEmCascata(@TempDir Path base) throws IOException {
        Path videos = prepararVideos(base, 5);
        try {
            RelatorioExtracao rel = new ExtrairLegendaUseCase(
                List.of(new AdaptadorQueFalhaNoSegundo(true)), List.of(new ExtratorAssStrategy()), new TelemetriaSpy())
                .executar(videos, base.resolve("out"), FormatoLegenda.ASS);

            assertEquals(0, rel.getFalhasInesperadas(), "parada contada como falha");
            assertTrue(rel.isInterrompidoPeloOperador(), "a parada tem de ficar registrada");
            assertEquals(1, rel.getLegendasExtraidas());
            assertEquals(4, rel.getNaoProcessadosPorParada(), "o 2o (interrompido) e os 3 seguintes");
        } finally {
            Thread.interrupted();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: vídeo sem faixa do formato pedido (o filme de Macross Delta, só PGS, no
     * teste ponta a ponta de 09/10/2026) não deixa pasta de saída VAZIA para trás. O contra-teste no
     * mesmo método: com faixa, a pasta nasce e recebe a legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta vazia criada, ou pasta ausente quando há legenda, reprova.
     */
    @Test
    void semFaixaDoFormatoNaoCriaPastaVazia(@TempDir Path base) throws IOException {
        Path videos = prepararVideo(base);
        Path saida = base.resolve("legendas_extraidas_ass");

        RelatorioExtracao semFaixa = useCase(List.of(faixaPgs()), Modo.SUCESSO, new TelemetriaSpy())
            .executar(videos, saida, FormatoLegenda.ASS);
        assertEquals(0, semFaixa.getLegendasExtraidas());
        assertFalse(Files.exists(saida), "sem legenda para gravar, a pasta de saida nao pode nascer");

        RelatorioExtracao comFaixa = useCase(List.of(faixaAss()), Modo.SUCESSO, new TelemetriaSpy())
            .executar(videos, saida, FormatoLegenda.ASS);
        assertEquals(1, comFaixa.getLegendasExtraidas());
        assertTrue(Files.exists(saida.resolve("Ep01_Track2.ass")), "com faixa, a legenda tem de estar na pasta");
    }

    @Test
    void controleFalhaSemParadaContinuaSendoFalhaEOLoteSegue(@TempDir Path base) throws IOException {
        Path videos = prepararVideos(base, 5);

        RelatorioExtracao rel = new ExtrairLegendaUseCase(
            List.of(new AdaptadorQueFalhaNoSegundo(false)), List.of(new ExtratorAssStrategy()), new TelemetriaSpy())
            .executar(videos, base.resolve("out"), FormatoLegenda.ASS);

        assertEquals(1, rel.getFalhasInesperadas(), "falha real continua sendo falha");
        assertFalse(rel.isInterrompidoPeloOperador());
        assertEquals(4, rel.getLegendasExtraidas(), "o lote segue depois de uma falha real");
    }

    /**
     * E6 da auditoria de 08/10/2026 (reproduzido): S01/Ep01.mkv e S02/Ep01.mkv dão o mesmo destino
     * na saída plana; o segundo aparecia como "Já existe (preservado)" e o lote dizia SUCESSO 1 de 2.
     * A colisão desta execução é falha nomeada. (O arquivo que já existia ANTES continua sendo
     * "Já existe" — controle em naoSobrescreveArquivoExistente.)
     */
    @Test
    void colisaoDeNomeNaMesmaExecucaoEFalhaNomeada(@TempDir Path base) throws IOException {
        Path videos = Files.createDirectory(base.resolve("serie"));
        Files.createDirectories(videos.resolve("S01"));
        Files.createDirectories(videos.resolve("S02"));
        Files.writeString(videos.resolve("S01").resolve("Ep01.mkv"), "fake");
        Files.writeString(videos.resolve("S02").resolve("Ep01.mkv"), "fake");

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.SUCESSO, new TelemetriaSpy())
            .executar(videos, base.resolve("out"), FormatoLegenda.ASS);

        assertEquals(1, rel.getLegendasExtraidas());
        assertEquals(0, rel.getArquivosJaExistentes(), "a colisao nao pode aparecer como 'ja existe (preservado)'");
        assertEquals(1, rel.getFalhasInesperadas(), "a legenda do 2o video NAO foi extraida: e falha");
        assertTrue(rel.getItens().stream().anyMatch(i -> i.detalhe() != null && i.detalhe().startsWith("Colisão")),
            "o item tem de nomear a colisao: " + rel.getItens());
    }

    /**
     * Gundam ZZ, 14/10/2026: a pasta da obra tinha os originais em {@code en/} e os MKVs publicados
     * ({@code _PTBR.mkv}, saída do remux 5.1) na raiz. A extração percorreu os dois: 95 vídeos para
     * 48 originais, 47 legendas duplicadas e, nos dois PTBR sem faixa inglesa, a faixa PORTUGUESA
     * extraída como se fosse origem. Com os originais na mesma pasta, a saída do remux não é origem.
     */
    @Test
    void pastaComOriginaisESaidasDoRemuxNaoExtraiAsSaidas(@TempDir Path base) throws IOException {
        Path obra = Files.createDirectory(base.resolve("obra"));
        Files.createDirectory(obra.resolve("en"));
        Files.writeString(obra.resolve("en").resolve("Obra - S01E01.mkv"), "fake");
        Files.writeString(obra.resolve("en").resolve("Obra - S01E02.mkv"), "fake");
        Files.writeString(obra.resolve("Obra.S01E01_PTBR.mkv"), "fake");
        Files.writeString(obra.resolve("Obra.S01E02_PTBR.mkv"), "fake");
        TelemetriaSpy tel = new TelemetriaSpy();

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.SUCESSO, tel)
            .executar(obra, base.resolve("out"), FormatoLegenda.ASS);

        assertEquals(2, rel.getArquivosDetectados(), "so os originais entram: " + rel.getItens());
        assertEquals(2, rel.getLegendasExtraidas());
        assertFalse(Files.exists(base.resolve("out").resolve("Obra.S01E01_PTBR_Track2.ass")),
            "a saida do remux nao pode virar legenda de origem");
        assertEquals(2, rel.getSaidasDoRemuxIgnoradas());
        assertTrue(tel.ultima.detalhe().contains("saídas do remux ignoradas: 2"), tel.ultima.detalhe());
    }

    /**
     * CASO-CONTROLE: pasta SÓ com MKVs publicados continua extraindo — é como o acervo do
     * notebook foi regenerado em 12/10, a partir do publicado, quando a pasta de origem não existia.
     */
    @Test
    void pastaSoComSaidasDoRemuxContinuaExtraindo(@TempDir Path base) throws IOException {
        Path obra = Files.createDirectory(base.resolve("obra"));
        Files.writeString(obra.resolve("Obra.S01E01_PTBR.mkv"), "fake");

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.SUCESSO, new TelemetriaSpy())
            .executar(obra, base.resolve("out"), FormatoLegenda.ASS);

        assertEquals(1, rel.getLegendasExtraidas());
        assertEquals(0, rel.getSaidasDoRemuxIgnoradas());
    }

    /** CASO-CONTROLE: o MKV publicado escolhido DIRETAMENTE é extraído — o operador pediu aquele. */
    @Test
    void saidaDoRemuxEscolhidaDiretamenteContinuaExtraindo(@TempDir Path base) throws IOException {
        Path obra = Files.createDirectory(base.resolve("obra"));
        Files.writeString(obra.resolve("Obra - S01E01.mkv"), "fake");
        Path publicado = obra.resolve("Obra.S01E01_PTBR.mkv");
        Files.writeString(publicado, "fake");

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.SUCESSO, new TelemetriaSpy())
            .executar(publicado, base.resolve("out"), FormatoLegenda.ASS);

        assertEquals(1, rel.getLegendasExtraidas());
    }

    /**
     * Cópia de trabalho e backup do KRONOS ({@code _kronos_regen_*}, {@code _kronos_backup_*}) dentro
     * da pasta da obra não são origem: com o mesmo nome do original, viravam colisão no lote. O
     * controle é a pasta {@code kronos} sem o sublinhado, que é do operador e é percorrida.
     */
    @Test
    void pastaDeTrabalhoDoKronosNaoEhOrigem(@TempDir Path base) throws IOException {
        Path obra = Files.createDirectory(base.resolve("obra"));
        Files.writeString(obra.resolve("Ep01.mkv"), "fake");
        Files.createDirectory(obra.resolve("_kronos_backup_20261014"));
        Files.writeString(obra.resolve("_kronos_backup_20261014").resolve("Ep01.mkv"), "fake");
        Files.createDirectory(obra.resolve("kronos"));
        Files.writeString(obra.resolve("kronos").resolve("Ep02.mkv"), "fake");

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.SUCESSO, new TelemetriaSpy())
            .executar(obra, base.resolve("out"), FormatoLegenda.ASS);

        assertEquals(2, rel.getArquivosDetectados(), "Ep01 da obra e Ep02 da pasta kronos: " + rel.getItens());
        assertEquals(2, rel.getLegendasExtraidas());
        assertEquals(0, rel.getFalhasInesperadas(), "a copia de backup nao pode colidir com o original");
    }

    /** E5: vídeo com legenda de TEXTO em mov_text não é "sem legenda/hardsub". Controle: só PGS (imagem). */
    @Test
    void legendaDeTextoNaoConvertidaEContadaAParte(@TempDir Path base) throws IOException {
        FaixaLegenda movText = new FaixaLegenda(2, "subtitle", "mov_text", "mov_text", "eng", "", true, false);
        RelatorioExtracao rel = useCase(List.of(movText), Modo.SUCESSO, new TelemetriaSpy())
            .executar(prepararVideo(base), base.resolve("out"), FormatoLegenda.ASS);
        assertEquals(1, rel.getArquivosSemLegenda());
        assertEquals(1, rel.getSemFaixaComTextoNaoSuportado(), "mov_text e legenda de texto, nao hardsub");

        RelatorioExtracao controle = useCase(List.of(faixaPgs()), Modo.SUCESSO, new TelemetriaSpy())
            .executar(prepararVideos(base, 1), base.resolve("out2"), FormatoLegenda.ASS);
        assertEquals(0, controle.getSemFaixaComTextoNaoSuportado(), "CONTROLE: PGS e imagem, nao conta como texto");
    }

    @Test
    void extraiValidaEMoveParaFinal(@TempDir Path base) throws IOException {
        Path videos = prepararVideo(base);
        Path saida = base.resolve("out");
        TelemetriaSpy tel = new TelemetriaSpy();

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.SUCESSO, tel)
            .executar(videos, saida, FormatoLegenda.ASS);

        assertEquals(1, rel.getLegendasExtraidas());
        assertEquals(1, rel.getFaixasEncontradas());
        assertTrue(Files.exists(saida.resolve("Ep01_Track2.ass")));
        assertFalse(Files.exists(saida.resolve("Ep01_Track2.ass.part")), "parcial não deve sobrar");

        ItemExtracao item = rel.getItens().get(0);
        assertEquals(StatusExtracao.SUCESSO, item.status());
        assertEquals(2, item.trackId());
        assertEquals("Ep01_Track2.ass", item.arquivoGerado());

        assertNotNull(tel.ultima);
        assertEquals(1, tel.ultima.arquivosProcessados());
        assertEquals(1, tel.ultima.itensDetectados()); // faixas encontradas
        assertEquals(1, tel.ultima.itensCorrigidos()); // extraídas
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda que cabe num arquivo só não passa pelo caminho da de DVD, que são dois.
     *
     * <p>INVARIANTES DO DOMÍNIO: o programa recebe o nome final com {@code .part}, que é o sufixo que o ffmpeg
     * espera ver para acertar o formato; a pasta termina só com a legenda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o caminho pedido ao programa ou o que ficou na pasta.
     */
    @Test
    void formatosDeUmArquivoContinuamSaindoPeloPart(@TempDir Path base) throws IOException {
        java.util.Map<FormatoLegenda, String> conteudos = java.util.Map.of(FormatoLegenda.ASS, "[Script Info]\n",
            FormatoLegenda.SRT, "00:00:01,000 --> 00:00:02,000\n", FormatoLegenda.PGS, "PG");
        Path videos = prepararVideo(base);
        for (var esperado : conteudos.entrySet()) {
            List<Path> pedidos = new java.util.ArrayList<>();
            ExtratorVideoPort adaptador = new ExtratorVideoPort() {
                @Override public boolean suporta(Path v) { return true; }
                @Override public void validarInfraestrutura() { }
                @Override public List<FaixaLegenda> identificarFaixas(Path v) {
                    return List.of(faixa(3, "ass subrip pgs", "eng", ""));
                }
                @Override public void extrairTrilha(Path v, int trackId, Path caminhoSaida) {
                    pedidos.add(caminhoSaida);
                    assertFalse(Files.exists(caminhoSaida), "sobra de queda passaria por saída do programa");
                    try {
                        Files.writeString(caminhoSaida, esperado.getValue());
                    } catch (IOException e) {
                        throw new ExtratorException("io", e);
                    }
                }
            };
            Path saida = Files.createDirectory(base.resolve(esperado.getKey().name()));
            Path legenda = saida.resolve("Ep01_Track3." + esperado.getKey().getExtensaoSaida());
            Files.writeString(Path.of(legenda + ".part"), "sobra de queda");
            new ExtrairLegendaUseCase(List.of(adaptador),
                List.of(new ExtratorAssStrategy(), new ExtratorSrtStrategy(), new ExtratorPgsStrategy()),
                new TelemetriaSpy()).executar(videos, saida, esperado.getKey());

            assertEquals(List.of(Path.of(legenda + ".part")), pedidos);
            assertEquals(esperado.getValue(), Files.readString(legenda));
            try (var naPasta = Files.list(saida)) {
                assertEquals(List.of(legenda), naPasta.toList());
            }
        }
    }

    @Test
    void semFaixaDoFormatoNaoCaiEmOutroFormato(@TempDir Path base) throws IOException {
        Path videos = prepararVideo(base);

        RelatorioExtracao rel = useCase(List.of(faixaPgs()), Modo.SUCESSO, new TelemetriaSpy())
            .executar(videos, base.resolve("out"), FormatoLegenda.ASS);

        assertEquals(0, rel.getLegendasExtraidas());
        assertEquals(1, rel.getArquivosSemLegenda());
        assertEquals(1, rel.getFaixasEncontradas()); // achou a faixa PGS, só não do formato pedido
        assertEquals(StatusExtracao.FAIXA_NAO_ENCONTRADA, rel.getItens().get(0).status());
    }

    @Test
    void naoSobrescreveArquivoExistente(@TempDir Path base) throws IOException {
        Path videos = prepararVideo(base);
        Path saida = Files.createDirectory(base.resolve("out"));
        Path existente = saida.resolve("Ep01_Track2.ass");
        Files.writeString(existente, "CONTEUDO ORIGINAL");

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.SUCESSO, new TelemetriaSpy())
            .executar(videos, saida, FormatoLegenda.ASS);

        assertEquals(0, rel.getLegendasExtraidas());
        assertEquals(1, rel.getArquivosJaExistentes());
        assertEquals("CONTEUDO ORIGINAL", Files.readString(existente), "arquivo deve ser preservado");
        assertEquals(StatusExtracao.JA_EXISTE, rel.getItens().get(0).status());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: vídeo que o download não terminou não entrega meia legenda como sucesso, nem
     * vira "vídeo sem legenda": é falha, com o que fazer, e os outros vídeos da pasta seguem.
     *
     * <p>INVARIANTES DO DOMÍNIO: o adaptador daqui extrai qualquer um; quem recusa é a conferência do
     * tamanho que o arquivo declara. Conteúdo que não é MKV ("fake") segue para o adaptador, como antes.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda gravada do incompleto, ou inteiro recusado, reprova.
     */
    @Test
    void videoIncompletoEFalhaENaoGravaLegenda(@TempDir Path base) throws IOException {
        Path videos = Files.createDirectory(base.resolve("videos"));
        VideosDeTeste.inteiro(videos.resolve("Ep01.mkv"));
        VideosDeTeste.cortado(videos.resolve("Ep02.mkv"));
        VideosDeTeste.semConteudo(videos.resolve("Ep03.mkv"));
        Files.writeString(videos.resolve("Ep04.mkv"), "fake");
        Path saida = base.resolve("out");

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.SUCESSO, new TelemetriaSpy())
            .executar(videos, saida, FormatoLegenda.ASS);

        assertEquals(List.of(StatusExtracao.SUCESSO, StatusExtracao.FALHA, StatusExtracao.FALHA, StatusExtracao.SUCESSO),
            rel.getItens().stream().map(ItemExtracao::status).toList());
        assertEquals(2, rel.getFalhasInesperadas());
        assertEquals(0, rel.getArquivosSemLegenda());
        assertTrue(rel.getItens().get(1).detalhe().startsWith("Vídeo incompleto: faltam 3 MB dos 5 MB"),
            rel.getItens().get(1).detalhe());
        assertFalse(Files.exists(saida.resolve("Ep02_Track2.ass")));
        assertFalse(Files.exists(saida.resolve("Ep03_Track2.ass")));
    }

    private static FaixaLegenda faixa(int id, String codec, String idioma, String nome) {
        return new FaixaLegenda(id, "subtitles", codec, "", idioma, nome, false, false);
    }

    /** O que a tela mostra ao extrair {@code Ep01.mkv} com estas faixas, sem a linha de progresso. */
    private static String tela(Path base, RelatorioExtracao[] saida, FormatoLegenda formato, FaixaLegenda... faixas)
            throws IOException {
        Path videos = Files.createDirectories(base.resolve("videos"));
        Files.writeString(videos.resolve("Ep01.mkv"), "fake");
        PrintStream antes = System.out;
        ByteArrayOutputStream ouvido = new ByteArrayOutputStream();
        System.setOut(new PrintStream(ouvido, true, StandardCharsets.UTF_8));
        try {
            saida[0] = new ExtrairLegendaUseCase(List.of(new FakeAdapter(List.of(faixas), Modo.SUCESSO)),
                List.of(new ExtratorAssStrategy(), new ExtratorSrtStrategy(), new ExtratorPgsStrategy()),
                new TelemetriaSpy()).executar(videos, base.resolve("out"), formato);
        } finally {
            System.setOut(antes);
        }
        return ouvido.toString(StandardCharsets.UTF_8).lines().filter(l -> !l.startsWith(">>"))
            .map(String::strip).collect(Collectors.joining("\n"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escolher a raiz de um disco extrai os vídeos dela, e a tela diz qual pasta o
     * sistema não deixou abrir; antes a extração inteira parava em {@code AccessDeniedException}.
     *
     * <p>INVARIANTES DO DOMÍNIO: o vídeo ao lado da pasta negada sai como sempre.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o texto da tela.
     */
    @Test
    void subpastaNegadaNaoDerrubaAExtracao(@TempDir Path base) throws IOException {
        Path negada = Files.createDirectories(base.resolve("videos").resolve("fechada"));
        RelatorioExtracao[] rel = new RelatorioExtracao[1];
        try (PastaNegada ignorada = new PastaNegada(negada)) {
            assertEquals("[AVISO] 1 pasta não abriu e ficou de fora: fechada\n"
                    + "[OK] Ep01.mkv -> Ep01_Track3.ass (inglês, faixa 3)",
                tela(base, rel, FormatoLegenda.ASS, faixa(3, "ass", "eng", "")));
        }
        assertEquals(1, rel[0].getLegendasExtraidas());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela diz qual faixa saiu, e avisa quando ela não é a legenda completa em
     * inglês; sem isso, francês e italiano saíam com o mesmo [OK] do inglês.
     *
     * <p>INVARIANTES DO DOMÍNIO: a inglesa completa sai sem aviso nenhum. O aviso vale também para a legenda
     * que já estava na pasta, e conta uma vez por vídeo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o texto da tela.
     */
    @Test
    void telaDizQualFaixaSaiuEAvisaQuandoNaoEAInglesa(@TempDir Path base) throws IOException {
        RelatorioExtracao[] rel = new RelatorioExtracao[1];
        assertEquals("[OK] Ep01.mkv -> Ep01_Track3.ass (inglês, \"Full Subtitles\", faixa 3)",
            tela(base.resolve("a"), rel, FormatoLegenda.ASS, faixa(3, "ass", "eng", "Full Subtitles")));
        assertEquals(0, rel[0].getFaixasParaConferir());
        assertEquals("[OK] Ep01.mkv -> Ep01_Track3.ass (inglês, faixa 3)",
            tela(base.resolve("b"), rel, FormatoLegenda.ASS, faixa(3, "ass", "eng", "")));

        String frances = "[ATENÇÃO] Ep01.mkv: não há legenda completa em inglês em ASS; saiu a faixa em francês "
            + "\"FR Complets\".";
        assertEquals("[OK] Ep01.mkv -> Ep01_Track2.ass (francês, \"FR Complets\", faixa 2)\n" + frances,
            tela(base.resolve("c"), rel, FormatoLegenda.ASS, faixa(2, "ass", "fre", "FR Complets")));
        assertEquals(1, rel[0].getFaixasParaConferir());
        assertEquals("[JÁ EXISTE] Ep01.mkv -> Ep01_Track2.ass\n" + frances,
            tela(base.resolve("c"), rel, FormatoLegenda.ASS, faixa(2, "ass", "fre", "FR Complets")));
        assertEquals(1, rel[0].getFaixasParaConferir());

        assertEquals("[OK] Ep01.mkv -> Ep01_Track4.ass (português, \"Completa\", faixa 4)\n[ATENÇÃO] Ep01.mkv: não há "
            + "legenda completa em inglês em ASS; saiu a faixa em português \"Completa\". A inglesa \"Signs\" tem só "
            + "placas, músicas ou comentário.", tela(base.resolve("d"), rel, FormatoLegenda.ASS,
            faixa(3, "ass", "eng", "Signs"), faixa(4, "ass", "por", "Completa")));
        assertEquals("[OK] Ep01.mkv -> Ep01_Track4.ass (espanhol, faixa 4)\n[ATENÇÃO] Ep01.mkv: não há legenda completa "
            + "em inglês em ASS; saiu a faixa em espanhol. Há uma em inglês em SRT.",
            tela(base.resolve("e"), rel, FormatoLegenda.ASS, faixa(3, "subrip", "eng", ""), faixa(4, "ass", "spa", "")));
        assertEquals("[OK] Ep01.mkv -> Ep01_Track4.ass (espanhol, faixa 4)\n[ATENÇÃO] Ep01.mkv: não há legenda completa "
            + "em inglês em ASS; saiu a faixa em espanhol.", tela(base.resolve("h"), rel, FormatoLegenda.ASS,
            faixa(3, "subrip", "eng", "Signs"), faixa(4, "ass", "spa", "")));
        assertEquals("[OK] Ep01.mkv -> Ep01_Track3.ass (inglês, \"Signs\", faixa 3)\n[ATENÇÃO] Ep01.mkv: a faixa que saiu "
            + "se diz só de placas, músicas ou comentário; confira se o diálogo está nela.",
            tela(base.resolve("f"), rel, FormatoLegenda.ASS, faixa(3, "ass", "eng", "Signs")));
        assertEquals("[OK] Ep01.mkv -> Ep01_Track3.ass (idioma não informado, faixa 3)\n[ATENÇÃO] Ep01.mkv: a faixa que "
            + "saiu não informa o idioma; confira se ela está em inglês.",
            tela(base.resolve("g"), rel, FormatoLegenda.ASS, faixa(3, "ass", "und", "")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: legenda com menos falas do que o vídeo declara ganha aviso, tenha saído agora ou
     * já estivesse na pasta.
     *
     * <p>INVARIANTES DO DOMÍNIO: só conta ASS (com comentários) e SRT; mais falas que o declarado, número não
     * declarado e PGS ficam em silêncio. A legenda nunca é apagada nem regravada. Uma fala a menos já avisa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o texto da tela.
     */
    @Test
    void menosFalasQueOVideoDeclaraGanhaAviso(@TempDir Path base) throws IOException {
        RelatorioExtracao[] rel = new RelatorioExtracao[1];
        FaixaLegenda declaraDuas = declarando(2);
        assertEquals("[OK] Ep01.mkv -> Ep01_Track3.ass (inglês, faixa 3)\n[CONFIRA] Ep01_Track3.ass tem 1 fala e o vídeo "
            + "declara 2. O vídeo pode estar danificado: confira o fim do episódio e, se faltar fala, baixe-o de novo.",
            tela(base, rel, FormatoLegenda.ASS, declaraDuas));
        assertEquals(1, rel[0].getFaixasParaConferir());

        Path legenda = base.resolve("out").resolve("Ep01_Track3.ass");
        assertEquals("[JÁ EXISTE] Ep01.mkv -> Ep01_Track3.ass\n[CONFIRA] Ep01_Track3.ass tem 1 fala e o vídeo declara "
            + "3.740. Se ela não foi editada nem passou pela 1.3, apague-a e extraia de novo.",
            tela(base, rel, FormatoLegenda.ASS, declarando(3740)));
        assertEquals(1, rel[0].getArquivosJaExistentes());
        assertTrue(Files.readString(legenda).endsWith("Oi"), "a legenda nunca é tocada");

        for (String completa : List.of("[Events]\nDialogue: a\nDialogue: b", "[Events]\r\nComment: a\r\nDialogue: b",
                "[Events]\nDialogue: a\nDialogue: b\nDialogue: c")) {
            Files.writeString(legenda, completa);
            assertEquals("[JÁ EXISTE] Ep01.mkv -> Ep01_Track3.ass", tela(base, rel, FormatoLegenda.ASS, declaraDuas));
            assertEquals(0, rel[0].getFaixasParaConferir());
        }
        Files.writeString(legenda, "\uFEFF[Events]\nDialogue: a\nDialogue: b", StandardCharsets.UTF_16LE);
        assertEquals("[JÁ EXISTE] Ep01.mkv -> Ep01_Track3.ass", tela(base, rel, FormatoLegenda.ASS, declaraDuas));
        Files.writeString(legenda, "[Events]\nDialogue: uma fala que cita Dialogue: e Comment: no meio");
        assertTrue(tela(base, rel, FormatoLegenda.ASS, declaraDuas).contains("tem 1 fala"));
        assertEquals("[JÁ EXISTE] Ep01.mkv -> Ep01_Track3.ass", tela(base, rel, FormatoLegenda.ASS, declarando(0)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o SRT conta pelos tempos, e a imagem do PGS não se conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso em PGS, ou SRT curto sem aviso, reprova.
     */
    @Test
    void falasDoSrtSaoContadasEAsDoPgsNao(@TempDir Path base) throws IOException {
        RelatorioExtracao[] rel = new RelatorioExtracao[1];
        Path saida = Files.createDirectories(base.resolve("out"));
        Files.writeString(saida.resolve("Ep01_Track3.srt"), "1\n00:00:01,000 --> 00:00:02,000\nOi\n");
        Files.writeString(saida.resolve("Ep01_Track3.sup"), "PG");
        FaixaLegenda srt = new FaixaLegenda(3, "subtitles", "subrip", "", "eng", "", false, false, 2);
        FaixaLegenda pgs = new FaixaLegenda(3, "subtitles", "HDMV PGS", "", "eng", "", false, false, 2);
        assertTrue(tela(base, rel, FormatoLegenda.SRT, srt).contains("[CONFIRA] Ep01_Track3.srt tem 1 fala"));
        assertEquals("[JÁ EXISTE] Ep01.mkv -> Ep01_Track3.sup", tela(base, rel, FormatoLegenda.PGS, pgs));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a faixa que sobrou de uma extração anterior é apontada. Ela ficava calada ao lado
     * da nova, e a tradução traduzia as duas.
     *
     * <p>INVARIANTES DO DOMÍNIO: só conta a legenda do mesmo formato tirada de vídeo com o mesmo nome; a
     * tradução dela, o arquivo renomeado à mão e a legenda de outro episódio não contam. Nada é apagado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o texto da tela.
     */
    @Test
    void outraFaixaDoMesmoVideoNaPastaEApontada(@TempDir Path base) throws IOException {
        RelatorioExtracao[] rel = new RelatorioExtracao[1];
        Path saida = Files.createDirectories(base.resolve("out"));
        for (String vizinha : List.of("Ep01_Track5_PT-BR.ass", "Ep01_Track5.srt", "Ep02_Track5.ass", "Ep01_Tracklist.ass",
                "Ep01_Track5.ass.part", "Outro Ep01_Track5.ass")) {
            Files.writeString(saida.resolve(vizinha), "x");
        }
        FaixaLegenda inglesa = faixa(3, "ass", "eng", "");
        assertEquals("[OK] Ep01.mkv -> Ep01_Track3.ass (inglês, faixa 3)", tela(base, rel, FormatoLegenda.ASS, inglesa));
        assertEquals(0, rel[0].getFaixasParaConferir());

        Files.writeString(saida.resolve("Ep01_Track5.ass"), "x");
        Files.writeString(saida.resolve("Ep01_Track12.ass"), "x");
        assertEquals("[JÁ EXISTE] Ep01.mkv -> Ep01_Track3.ass\n[CONFIRA] a pasta também tem Ep01_Track12.ass, "
            + "Ep01_Track5.ass, de vídeo com o mesmo nome. Se sobrou de outra extração, tire da pasta: a "
            + "tradução pega todas.", tela(base, rel, FormatoLegenda.ASS, inglesa));
        assertEquals(1, rel[0].getFaixasParaConferir());
        assertTrue(Files.exists(saida.resolve("Ep01_Track5.ass")));
    }

    private static FaixaLegenda declarando(int falas) {
        return new FaixaLegenda(3, "subtitles", "ass", "", "eng", "", false, false, falas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: "confira a legenda" só vale para legenda que está na pasta.
     *
     * <p>INVARIANTES DO DOMÍNIO: o vídeo que falhou e o que colidiu com outro de mesmo nome já têm o seu
     * aviso. A telemetria só cita a conferência quando há alguma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conta de conferências maior do que a de legendas na pasta reprova.
     */
    @Test
    void soMandaConferirALegendaQueSaiu(@TempDir Path base) throws IOException {
        FaixaLegenda francesa = faixa(2, "ass", "fre", "");
        TelemetriaSpy tel = new TelemetriaSpy();
        Path videos = prepararVideo(base);
        assertEquals(0, useCase(List.of(francesa), Modo.VAZIO, tel)
            .executar(videos, base.resolve("vazia"), FormatoLegenda.ASS).getFaixasParaConferir());
        assertFalse(tel.ultima.detalhe().contains("conferir"), tel.ultima.detalhe());

        Files.createDirectory(videos.resolve("S02"));
        Files.writeString(videos.resolve("S02").resolve("Ep01.mkv"), "fake");
        assertEquals(1, useCase(List.of(francesa), Modo.SUCESSO, tel)
            .executar(videos, base.resolve("out"), FormatoLegenda.ASS).getFaixasParaConferir());
        assertTrue(tel.ultima.detalhe().contains("faixas a conferir: 1"), tel.ultima.detalhe());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem faixa do formato pedido, a tela diz o que o vídeo tem, para a pessoa trocar
     * o formato em vez de procurar legenda queimada na imagem.
     *
     * <p>INVARIANTES DO DOMÍNIO: só manda escolher outro formato quando há um que a extração grava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o texto da tela.
     */
    @Test
    void semFaixaDoFormatoDizOQueOVideoTem(@TempDir Path base) throws IOException {
        RelatorioExtracao[] rel = new RelatorioExtracao[1];
        assertEquals("[SEM FAIXA SRT] Ep01.mkv: este vídeo tem 3 faixas ASS (inglês, espanhol) e 1 faixa PGS (japonês). "
            + "Escolha outro formato.", tela(base.resolve("a"), rel, FormatoLegenda.SRT, faixa(2, "ass", "eng", "Full"),
            faixa(3, "ass", "eng", "Signs"), faixa(4, "ass", "spa", ""), faixa(5, "HDMV PGS", "jpn", "")));
        assertEquals("[SEM FAIXA SRT] Ep01.mkv: este vídeo tem 1 faixa PGS (japonês), 1 faixa ASS (inglês) e 1 faixa "
            + "mov_text (idioma não informado). Escolha outro formato.", tela(base.resolve("d"), rel, FormatoLegenda.SRT,
            faixa(2, "HDMV PGS", "jpn", ""), faixa(3, "ass", "eng", ""), faixa(4, "mov_text", "und", "")));
        assertEquals("[SEM FAIXA ASS] Ep01.mkv: este vídeo tem 1 faixa mov_text (inglês). A extração ainda não grava este "
            + "formato.", tela(base.resolve("b"), rel, FormatoLegenda.ASS, faixa(2, "mov_text", "eng", "")));
        assertEquals(0, rel[0].getSemFaixaNenhuma());
        assertEquals("[SEM FAIXA ASS] Ep01.mkv: este vídeo não tem faixa de legenda.",
            tela(base.resolve("c"), rel, FormatoLegenda.ASS));
        assertEquals(1, rel[0].getSemFaixaNenhuma());
    }

    @Test
    void conteudoVazioViraFalhaERemoveParcial(@TempDir Path base) throws IOException {
        Path videos = prepararVideo(base);
        Path saida = base.resolve("out");

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.VAZIO, new TelemetriaSpy())
            .executar(videos, saida, FormatoLegenda.ASS);

        assertEquals(0, rel.getLegendasExtraidas());
        assertEquals(1, rel.getFalhasInesperadas());
        assertFalse(Files.exists(saida.resolve("Ep01_Track2.ass")));
        assertFalse(Files.exists(saida.resolve("Ep01_Track2.ass.part")));
        assertEquals(StatusExtracao.FALHA, rel.getItens().get(0).status());
    }

    @Test
    void conteudoDeOutroFormatoViraFalha(@TempDir Path base) throws IOException {
        Path videos = prepararVideo(base);
        Path saida = base.resolve("out");

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.CONTEUDO_SRT, new TelemetriaSpy())
            .executar(videos, saida, FormatoLegenda.ASS);

        assertEquals(0, rel.getLegendasExtraidas());
        assertEquals(1, rel.getFalhasInesperadas());
        assertFalse(Files.exists(saida.resolve("Ep01_Track2.ass.part")));
        assertEquals(StatusExtracao.FALHA, rel.getItens().get(0).status());
    }

    @Test
    void timeoutClassificadoSeparadoDeFalha(@TempDir Path base) throws IOException {
        Path videos = prepararVideo(base);
        Path saida = base.resolve("out");

        RelatorioExtracao rel = useCase(List.of(faixaAss()), Modo.TIMEOUT, new TelemetriaSpy())
            .executar(videos, saida, FormatoLegenda.ASS);

        assertEquals(0, rel.getLegendasExtraidas());
        assertEquals(1, rel.getTimeouts());
        assertEquals(0, rel.getFalhasInesperadas());
        assertFalse(Files.exists(saida.resolve("Ep01_Track2.ass.part")));
        assertEquals(StatusExtracao.TIMEOUT, rel.getItens().get(0).status());
    }
}

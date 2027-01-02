package org.traducao.projeto.remuxer.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.remuxer.domain.RemuxTarefa;
import org.traducao.projeto.remuxer.domain.PlanoRemux;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapeadorMidiaServiceTest {

    private final MapeadorMidiaService mapeador = new MapeadorMidiaService();

    @Test
    void pareiaCorretamenteVideosELegendasComNomesDeAnime(@TempDir Path tempDir) throws IOException {
        Path pastaVideos = tempDir.resolve("videos");
        Path pastaLegendas = tempDir.resolve("legendas");
        Path pastaSaida = tempDir.resolve("saida");

        Files.createDirectories(pastaVideos);
        Files.createDirectories(pastaLegendas);
        Files.createDirectories(pastaSaida);

        // Criar arquivos de vídeo MKV com padrão "EpsXX" (como nos arquivos de 86 do usuário)
        Files.createFile(pastaVideos.resolve("86-Eighty-Six-Eps01-Ptbr_PTBR.mkv"));
        Files.createFile(pastaVideos.resolve("86-Eighty-Six-Eps02-Ptbr_PTBR.mkv"));

        // Criar arquivos de legenda ASS com padrão "_-_XX" e colchetes
        Files.createFile(pastaLegendas.resolve("[DB]86_-_01_(Dual Audio_10bit_BD1080p_x265)_PTBR_PT-BR.ass"));
        Files.createFile(pastaLegendas.resolve("[DB]86_-_02_(Dual Audio_10bit_BD1080p_x265)_PTBR_PT-BR.ass"));

        List<RemuxTarefa> fila = mapeador.construirFilaProcessamento(pastaVideos, pastaLegendas, pastaSaida);

        assertNotNull(fila);
        assertEquals(2, fila.size());

        // Validar pareamento do episódio 1
        RemuxTarefa tarefa1 = fila.stream()
            .filter(t -> t.nomeVideo().contains("Eps01"))
            .findFirst()
            .orElse(null);
        assertNotNull(tarefa1);
        assertEquals("[DB]86_-_01_(Dual Audio_10bit_BD1080p_x265)_PTBR_PT-BR.ass", tarefa1.caminhoLegenda().getFileName().toString());
        assertEquals("86-Eighty-Six-Eps01-Ptbr_PTBR.mkv", tarefa1.caminhoVideo().getFileName().toString());

        // Validar pareamento do episódio 2
        RemuxTarefa tarefa2 = fila.stream()
            .filter(t -> t.nomeVideo().contains("Eps02"))
            .findFirst()
            .orElse(null);
        assertNotNull(tarefa2);
        assertEquals("[DB]86_-_02_(Dual Audio_10bit_BD1080p_x265)_PTBR_PT-BR.ass", tarefa2.caminhoLegenda().getFileName().toString());
        assertEquals("86-Eighty-Six-Eps02-Ptbr_PTBR.mkv", tarefa2.caminhoVideo().getFileName().toString());
    }

    @Test
    void pareiaPorArquivoUnicoQuandoHouverApenasUmDeCada(@TempDir Path tempDir) throws IOException {
        Path pastaVideos = tempDir.resolve("videos");
        Path pastaLegendas = tempDir.resolve("legendas");
        Path pastaSaida = tempDir.resolve("saida");

        Files.createDirectories(pastaVideos);
        Files.createDirectories(pastaLegendas);
        Files.createDirectories(pastaSaida);

        // Nomes completamente diferentes, mas apenas 1 de cada na pasta
        Files.createFile(pastaVideos.resolve("Mobile_Suit_Gundam_Narrative_720p.mkv"));
        Files.createFile(pastaLegendas.resolve("[Pinkusub]Gundam_Narrative_PT-BR.ass"));

        List<RemuxTarefa> fila = mapeador.construirFilaProcessamento(pastaVideos, pastaLegendas, pastaSaida);

        assertNotNull(fila);
        assertEquals(1, fila.size());
        assertEquals("[Pinkusub]Gundam_Narrative_PT-BR.ass", fila.get(0).caminhoLegenda().getFileName().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confirma que o filme real do Gundam usa como saída o
     * nome editorial limpo da legenda, não as tags técnicas do vídeo.
     * INVARIANTES DO DOMÍNIO: release group, BD, resolução, codec, bit depth e CRC
     * não aparecem no destino.
     * COMPORTAMENTO EM CASO DE FALHA: o teste expõe regressão no nome final.
     */
    @Test
    void geraNomeFinalLimpoAPartirDaLegendaDoFilme(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve("[2ndfire]Mobile_Suit_Gundam_Narrative[BD][1080p][AV1][10bit][981A36A1].mkv"));
        Files.createFile(legendas.resolve("Mobile Suit Gundam NT (Narrative).ass"));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertEquals(1, plano.tarefas().size());
        assertEquals("Mobile Suit Gundam NT (Narrative)_PTBR.mkv",
            plano.tarefas().get(0).caminhoSaida().getFileName().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede que comparação por prefixo associe episódio 01
     * à legenda do episódio 010.
     * INVARIANTES DO DOMÍNIO: tags episódicas são comparadas integralmente.
     * COMPORTAMENTO EM CASO DE FALHA: qualquer troca entre legendas falha o teste.
     */
    @Test
    void naoConfundeEpisodio01Com010(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve("Anime - S01E01.mkv"));
        Files.createFile(videos.resolve("Anime - S01E010.mkv"));
        Files.createFile(legendas.resolve("Anime - S01E010_PT-BR.ass"));
        Files.createFile(legendas.resolve("Anime - S01E01_PT-BR.ass"));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertEquals(2, plano.tarefas().size());
        assertTrue(plano.tarefas().stream().allMatch(t ->
            t.nomeVideo().contains("E010") == t.caminhoLegenda().getFileName().toString().contains("E010")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transforma empate entre duas legendas completas de
     * mesma prioridade em pendência explícita.
     * INVARIANTES DO DOMÍNIO: nenhuma candidata é escolhida pela ordem do disco.
     * COMPORTAMENTO EM CASO DE FALHA: tarefa criada silenciosamente falha o teste.
     */
    @Test
    void bloqueiaPareamentoAmbiguoEmVezDeEscolherPrimeira(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve("Anime - S01E01.mkv"));
        Files.createFile(legendas.resolve("Release A - S01E01_PT-BR.ass"));
        Files.createFile(legendas.resolve("Release B - S01E01_PT-BR.ass"));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertTrue(plano.tarefas().isEmpty());
        assertEquals(1, plano.pareamentosAmbiguos());
        assertEquals(1, plano.avisos().size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prefere diálogo completo PT-BR a faixa auxiliar
     * Forced/Signs quando ambas têm o mesmo episódio.
     * INVARIANTES DO DOMÍNIO: faixa auxiliar nunca vence a completa.
     * COMPORTAMENTO EM CASO DE FALHA: escolha da faixa Forced falha o teste.
     */
    @Test
    void priorizaLegendaCompletaSobreForced(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve("Anime - S01E01.mkv"));
        Files.createFile(legendas.resolve("Anime - S01E01_PT-BR_Forced.ass"));
        Files.createFile(legendas.resolve("Anime - S01E01_PT-BR_Full.ass"));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertEquals(1, plano.tarefas().size());
        assertTrue(plano.tarefas().get(0).caminhoLegenda().getFileName().toString().contains("Full"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede que o atalho de filme transforme uma única
     * faixa Forced em legenda completa PT-BR.
     * INVARIANTES DO DOMÍNIO: nenhuma tarefa é gerada e a ausência é didática.
     * COMPORTAMENTO EM CASO DE FALHA: pareamento indevido falha o teste.
     */
    @Test
    void bloqueiaUnicaLegendaForcedNoModoFilme(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.writeString(videos.resolve("Filme.mkv"), "video");
        Files.writeString(legendas.resolve("Filme Forced.ass"), "forced");

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertTrue(plano.tarefas().isEmpty());
        assertEquals(1, plano.videosSemLegenda());
        assertTrue(plano.avisos().get(0).contains("auxiliar"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o título do episódio não faz da legenda completa uma faixa auxiliar. O episódio 08 do
     * Gundam SEED, "The Songstress of the Enemy Forces", ficou sem MKV em 02/01/2027 porque "songs" está dentro de
     * "Songstress".
     * INVARIANTES DO DOMÍNIO: marca só conta como palavra inteira e quando não vem do nome do vídeo; vale no lote, com
     * nome igual ou só o episódio igual, e na pasta com um arquivo só.
     * COMPORTAMENTO EM CASO DE FALHA: legenda completa recusada falha o teste.
     */
    @ParameterizedTest
    @CsvSource({
        "Obra - 08 - The Songstress of the Enemy Forces.mkv, Obra - 08 - The Songstress of the Enemy Forces_Track4_PT-BR.ass",
        "Obra - 08.mkv, Obra - 08 - The Songstress_PT-BR.ass",
        "Obra - 08 - Signs of Life.mkv, Obra - 08 - Signs of Life_PT-BR.ass",
        "Obra - 08 - Designs Reinforced.mkv, Obra - 08 - Designs Reinforced_PT-BR.ass"
    })
    void tituloDoEpisodioNaoFazALegendaAuxiliar(String video, String legenda, @TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve(video));
        Files.createFile(legendas.resolve(legenda));

        assertEquals(legenda, unicaLegenda(mapeador.construirPlano(videos, legendas, saida)));

        Files.createFile(videos.resolve("Obra - 09 - Outro.mkv"));
        Files.createFile(legendas.resolve("Obra - 09 - Outro_PT-BR.ass"));
        PlanoRemux lote = mapeador.construirPlano(videos, legendas, saida);
        assertEquals(2, lote.tarefas().size(), () -> lote.avisos().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a faixa que é mesmo de letreiros, músicas ou falas forçadas continua fora do remux.
     * INVARIANTES DO DOMÍNIO: vale também quando o título do episódio traz a mesma palavra da marca.
     * COMPORTAMENTO EM CASO DE FALHA: faixa auxiliar aceita como completa falha o teste.
     */
    @ParameterizedTest
    @CsvSource({
        "Obra - 08 - The Songstress.mkv, Obra - 08 - The Songstress_Songs_PT-BR.ass",
        "Obra - 08 - Signs of Life.mkv, Obra - 08 - Signs of Life_Signs_PT-BR.ass",
        "Obra - 08.mkv, Obra - 08 [Signs & Songs]_PT-BR.ass",
        "Obra - 08.mkv, Obra - 08.SignsSongs.ass",
        "Obra - 08.mkv, Obra - 08_ForcedSubs.ass",
        "Obra - 08.mkv, Obra - 08_forced.ass"
    })
    void faixaDeLetreirosOuMusicasContinuaAuxiliar(String video, String legenda, @TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve(video));
        Files.createFile(legendas.resolve(legenda));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertTrue(plano.tarefas().isEmpty());
        assertTrue(plano.avisos().get(0).contains("auxiliar"));
    }

    private static String unicaLegenda(PlanoRemux plano) {
        assertEquals(1, plano.tarefas().size(), () -> plano.avisos().toString());
        return plano.tarefas().get(0).caminhoLegenda().getFileName().toString();
    }

    /**
     * Auditoria da 2.1 (25/09/2026): reexecução com pendência grava o ".parcial" AO LADO do final.
     * Com a mesma pontuação o episódio ficava ambíguo e fora do remux. O final tem de vencer.
     */
    @Test
    void finalVenceParcialDoMesmoEpisodio(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        // Nomes DIFERENTES do vídeo, como no acervo: o pareamento cai no do episódio, que é onde o
        // final e o parcial empatavam. Com nomes iguais ao vídeo o parcial nem vira candidato, e o
        // teste passaria sem a correção (medido: a primeira versão deste teste passava).
        Files.createFile(videos.resolve("86-Eighty-Six-Eps01-Ptbr_PTBR.mkv"));
        Files.createFile(videos.resolve("86-Eighty-Six-Eps02-Ptbr_PTBR.mkv"));
        Files.createFile(legendas.resolve("[DB]86_-_01_(Dual Audio_10bit_BD1080p_x265)_Track6_PT-BR.ass"));
        Files.createFile(legendas.resolve("[DB]86_-_01_(Dual Audio_10bit_BD1080p_x265)_Track6_PT-BR.parcial.ass"));
        Files.createFile(legendas.resolve("[DB]86_-_02_(Dual Audio_10bit_BD1080p_x265)_Track6_PT-BR.ass"));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        RemuxTarefa e01 = plano.tarefas().stream()
            .filter(t -> t.caminhoVideo().getFileName().toString().contains("Eps01")).findFirst()
            .orElseThrow(() -> new AssertionError("Eps01 ficou fora do plano: " + plano));
        assertEquals("[DB]86_-_01_(Dual Audio_10bit_BD1080p_x265)_Track6_PT-BR.ass",
            e01.caminhoLegenda().getFileName().toString());
    }

    /**
     * O 5.1 de 09/10/2026 no Gundam ZZ, com os nomes reais: o especial S00E01 (abertura sem créditos,
     * 4 minutos) vinha antes na ordem dos nomes, caía no pareamento por episódio ("01" = "01") e
     * levava a legenda do episódio 1. O episódio real ficou "sem legenda" e o MKV publicado tinha o
     * vídeo do especial com a legenda de 24 minutos. Temporada explícita dos dois lados tem de bater.
     */
    @Test
    void especialS00NaoLevaALegendaDoEpisodioRegular(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve("Mobile.Suit.Gundam.ZZ.S00E01.mkv"));
        Files.createFile(videos.resolve("Mobile.Suit.Gundam.ZZ.S00E02.mkv"));
        Files.createFile(videos.resolve("UC 0088 - Mobile Suit Gundam ZZ - S01E01.mkv"));
        Files.createFile(videos.resolve("UC 0088 - Mobile Suit Gundam ZZ - S01E02.mkv"));
        Files.createFile(legendas.resolve("Mobile.Suit.Gundam.ZZ.S01E01_Track2_PT-BR.ass"));
        Files.createFile(legendas.resolve("Mobile.Suit.Gundam.ZZ.S01E02_Track2_PT-BR.ass"));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertEquals(2, plano.tarefas().size(), "os dois episodios regulares entram: " + plano);
        assertTrue(plano.tarefas().stream().allMatch(t -> t.nomeVideo().startsWith("UC 0088")),
            "nenhum especial S00 pode levar legenda do S01: " + plano.tarefas());
        assertTrue(plano.tarefas().stream().allMatch(t -> t.caminhoLegenda().getFileName().toString()
            .contains(t.nomeVideo().substring(t.nomeVideo().length() - 10, t.nomeVideo().length() - 4))),
            "cada episodio com a legenda do mesmo SxxEyy: " + plano.tarefas());
        assertEquals(2, plano.videosSemLegenda(), "os dois especiais ficam sem legenda, com aviso");
    }

    /**
     * A legenda sem temporada ("- 01") é do episódio regular quando o lote tem o regular e o especial
     * de mesmo número. Antes, quem vinha primeiro na ordem dos nomes levava — e o especial costuma vir.
     */
    @Test
    void legendaSemTemporadaFicaComORegularENaoComOEspecial(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve("Anime - S00E01.mkv"));
        Files.createFile(videos.resolve("Anime - S01E01.mkv"));
        Files.createFile(legendas.resolve("[Grupo] Anime - 01_PT-BR.ass"));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertEquals(1, plano.tarefas().size(), "so o regular entra: " + plano);
        assertEquals("Anime - S01E01.mkv", plano.tarefas().get(0).nomeVideo());
        assertEquals(1, plano.videosSemLegenda());
        assertTrue(plano.avisos().get(0).contains("S00E01"), "o aviso nomeia o especial: " + plano.avisos());
    }

    /** CASO-CONTROLE: especial com legenda S00 EXPLÍCITA continua pareando, ao lado do regular. */
    @Test
    void especialComLegendaS00ExplicitaContinuaPareando(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve("UC 0088 - Mobile Suit Gundam ZZ - S00E01.mkv"));
        Files.createFile(videos.resolve("UC 0088 - Mobile Suit Gundam ZZ - S01E01.mkv"));
        Files.createFile(legendas.resolve("Mobile.Suit.Gundam.ZZ.S00E01_Track2_PT-BR.ass"));
        Files.createFile(legendas.resolve("Mobile.Suit.Gundam.ZZ.S01E01_Track2_PT-BR.ass"));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertEquals(2, plano.tarefas().size(), "os dois entram: " + plano);
        for (RemuxTarefa t : plano.tarefas()) {
            String sxe = t.nomeVideo().contains("S00E01") ? "S00E01" : "S01E01";
            assertTrue(t.caminhoLegenda().getFileName().toString().contains(sxe), t.toString());
        }
    }

    /**
     * CASO-CONTROLE: pasta só de especiais, com legenda sem temporada, continua pareando — sem
     * episódio regular de mesmo número não há com quem confundir.
     */
    @Test
    void soEspeciaisComLegendaSemTemporadaContinuamPareando(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve("Anime OVA - S00E01.mkv"));
        Files.createFile(videos.resolve("Anime OVA - S00E02.mkv"));
        Files.createFile(legendas.resolve("[Grupo] Anime OVA - 01_PT-BR.ass"));
        Files.createFile(legendas.resolve("[Grupo] Anime OVA - 02_PT-BR.ass"));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertEquals(2, plano.tarefas().size(), "os dois especiais entram: " + plano);
    }

    /** CASO-CONTROLE: o parcial SOZINHO continua sendo usado — a penalidade só desempata. */
    @Test
    void parcialSozinhoContinuaUsado(@TempDir Path tempDir) throws IOException {
        Path videos = Files.createDirectory(tempDir.resolve("videos"));
        Path legendas = Files.createDirectory(tempDir.resolve("legendas"));
        Path saida = Files.createDirectory(tempDir.resolve("saida"));
        Files.createFile(videos.resolve("86-Eighty-Six-Eps01-Ptbr_PTBR.mkv"));
        Files.createFile(videos.resolve("86-Eighty-Six-Eps02-Ptbr_PTBR.mkv"));
        Files.createFile(legendas.resolve("[DB]86_-_01_(Dual Audio_10bit_BD1080p_x265)_Track6_PT-BR.parcial.ass"));
        Files.createFile(legendas.resolve("[DB]86_-_02_(Dual Audio_10bit_BD1080p_x265)_Track6_PT-BR.ass"));

        PlanoRemux plano = mapeador.construirPlano(videos, legendas, saida);

        assertEquals(2, plano.tarefas().size(), "os dois episodios entram no plano: " + plano);
    }

    // ---- a legenda parcial e o vídeo a que ela pertence ----

    private static final String PV = "[AnimeRG] Mobile Suit Gundam 00 - PV Mission ";
    private static final String PV_FIM = " [1080p] [x265] [pseudo]";

    /**
     * PROPÓSITO DE NEGÓCIO: os sete PV do Gundam 00, com os nomes reais, na mesma pasta. Quatro só têm a legenda
     * parcial: o 04 levava a legenda do 05 e saía com o nome do 05, e quatro ficavam fora do lote.
     * <p>INVARIANTES DO DOMÍNIO: cada vídeo fica com a própria legenda, completa ou parcial, e o MKV tem o nome
     * do vídeo, sem a palavra "parcial"; cada parcial usada é avisada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda trocada, vídeo de fora ou nome com "parcial" reprova.
     */
    @Test
    void cadaVideoFicaComAPropriaLegendaMesmoQuandoElaEParcial(@TempDir Path tempDir) throws IOException {
        List<String> videos = new ArrayList<>();
        List<String> legendas = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            videos.add(PV + "0" + i + PV_FIM + ".mkv");
            legendas.add(PV + "0" + i + PV_FIM + "_Track2_PT-BR" + (i % 2 == 0 ? ".parcial" : "") + ".ass");
        }

        PlanoRemux plano = planejar(tempDir, videos, legendas);

        assertEquals(7, plano.tarefas().size(), plano.toString());
        for (int i = 0; i < 7; i++) {
            RemuxTarefa tarefa = plano.tarefas().get(i);
            assertEquals(videos.get(i), tarefa.nomeVideo());
            assertEquals(legendas.get(i), tarefa.caminhoLegenda().getFileName().toString());
            assertEquals("Mobile Suit Gundam 00 - PV Mission 0" + i + "_PTBR.mkv",
                tarefa.caminhoSaida().getFileName().toString());
            assertEquals(i % 2 == 0, tarefa.legendaParcial());
        }
        assertEquals(4, plano.avisos().size(), plano.avisos().toString());
        assertTrue(plano.avisos().stream().allMatch(a -> a.contains("sem tradução")), plano.avisos().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o vídeo sem legenda nenhuma não leva a do vizinho. O "265" de "x265" passava por
     * número de episódio, igual em todos, e a primeira legenda que sobrasse servia.
     * <p>INVARIANTES DO DOMÍNIO: legenda com o nome de outro vídeo da pasta é dele; codec, resolução, cor, áudio
     * e CRC não são episódio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pareamento com a legenda do outro reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "[A] Filme Dois [x265].mkv|[A] Filme Um [x265].mkv|[A] Filme Um [x265]_Track2_PT-BR.ass",
        "Obra OVA - 01.mkv|Obra TV - 01.mkv|Obra TV - 01_Track3_PT-BR.ass",
        "Obra Bastidores [10bit].mkv|Obra Entrevista [10bit].mkv|Obra Entrevista [10bit]_PT-BR.parcial.ass",
        "Obra Bastidores [AAC 2.0][CE12BFEF].mkv|Obra Entrevista.mkv|Obra - 12_PT-BR.ass"
    })
    void videoSemLegendaNaoLevaADoVizinho(String semLegenda, String vizinho, String legenda,
                                          @TempDir Path tempDir) throws IOException {
        PlanoRemux plano = planejar(tempDir, List.of(semLegenda, vizinho), List.of(legenda));

        assertTrue(plano.tarefas().stream().noneMatch(t -> t.nomeVideo().equals(semLegenda)), plano.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os nomes diferentes que o número do episódio sempre juntou continuam juntos.
     * <p>INVARIANTES DO DOMÍNIO: o número vale com traço, rótulo, colchete ou no fim do nome, com ou sem codec,
     * cor, áudio e CRC depois dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio que ficar de fora reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "[G] Obra - 0%d [1080p][x265].mkv|Obra legendada Ep 0%d_PT-BR.ass",
        "[G] Obra [0%d][1080p][10bit].mkv|Obra Nova 0%d_PT-BR.ass",
        "Obra.Nova.0%d.x265.AAC2.0.mkv|Obra - S01E0%d_Track2_PT-BR.ass",
        "Obra Nova 0%d [FLAC 5.1][AE45F3B1].mkv|Obra - 0%d_PT-BR.parcial.ass",
        "[G] Obra 0%d [1080p].mkv|Obra Nova 0%d_Track12_PT-BR.ass"
    })
    void oNumeroDoEpisodioContinuaJuntandoNomesDiferentes(String video, String legenda,
                                                          @TempDir Path tempDir) throws IOException {
        PlanoRemux plano = planejar(tempDir, List.of(video.formatted(1), video.formatted(2)),
            List.of(legenda.formatted(1), legenda.formatted(2)));

        assertEquals(2, plano.tarefas().size(), plano.toString());
        for (int i = 0; i < 2; i++) {
            assertEquals(video.formatted(i + 1), plano.tarefas().get(i).nomeVideo());
            assertEquals(legenda.formatted(i + 1), plano.tarefas().get(i).caminhoLegenda().getFileName().toString());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a mesma legenda serve a dois vídeos, quem decide é a pessoa, e não a ordem
     * alfabética.
     * <p>INVARIANTES DO DOMÍNIO: nenhum dos dois entra no lote, e o aviso diz qual é o outro; o vídeo que já tem a
     * própria legenda não entra na disputa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: escolha calada reprova.
     */
    @Test
    void legendaQueServeADoisVideosEsperaAPessoa(@TempDir Path tempDir) throws IOException {
        PlanoRemux plano = planejar(tempDir, List.of("Obra OVA - 01.mkv", "Obra TV - 01.mkv"),
            List.of("[G] Obra - 01_PT-BR.ass"));

        assertEquals(0, plano.tarefas().size(), plano.toString());
        assertEquals(2, plano.pareamentosAmbiguos());
        assertTrue(plano.avisos().get(0).contains("Obra OVA - 01.mkv")
            && plano.avisos().get(0).contains("Obra TV - 01.mkv"), plano.avisos().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta tem duas versões do mesmo episódio, de grupos e resoluções diferentes. O nome
     * limpo das duas é igual, e a primeira da lista levava a legenda da segunda: tempo de um vídeo no outro.
     * <p>INVARIANTES DO DOMÍNIO: a legenda com o nome inteiro de uma versão é dela, em qualquer ordem; a que não diz
     * de qual é espera a pessoa; a genérica serve à versão que sobrou quando a outra tem a própria.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda na versão errada, ou escolha calada, reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "[B] Obra - 01 [1080p]_Track2_PT-BR.ass||[B] Obra - 01 [1080p]|0",
        "[A] Obra - 01 [720p]_Track2_PT-BR.ass||[A] Obra - 01 [720p]|0",
        "[b] obra - 01 [1080P]_PT-BR.parcial.ass||[B] Obra - 01 [1080p]|0",
        "Obra - 01_PT-BR.ass|||2",
        "[B] Obra - 01 [1080p]_PT-BR.ass|Obra - 01_PT-BR.ass|[A] Obra - 01 [720p]|1"
    })
    void cadaVersaoDoEpisodioFicaComASuaLegenda(String legenda, String outra, String primeiroDoLote, int ambiguos,
                                                @TempDir Path tempDir) throws IOException {
        PlanoRemux plano = planejar(tempDir, List.of("[A] Obra - 01 [720p].mkv", "[B] Obra - 01 [1080p].mkv"),
            outra == null ? List.of(legenda) : List.of(legenda, outra));

        assertEquals(primeiroDoLote == null ? List.of() : List.of(primeiroDoLote + ".mkv"),
            plano.tarefas().stream().map(RemuxTarefa::nomeVideo).toList(), plano.toString());
        assertEquals(ambiguos, plano.pareamentosAmbiguos(), plano.toString());
        if (outra != null) {
            assertEquals(outra, plano.tarefas().get(0).caminhoLegenda().getFileName().toString());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: CASO-CONTROLE das versões — "Obra 1" não é outra versão de "Obra 10", embora o nome de um
     * comece igual ao do outro.
     * <p>INVARIANTES DO DOMÍNIO: vale quando o vídeo traz o idioma no nome e a legenda não ("_ENG").
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio de fora reprova.
     */
    @Test
    void oNomeQueComecaIgualNaoEOutraVersao(@TempDir Path tempDir) throws IOException {
        PlanoRemux plano = planejar(tempDir, List.of("Obra 1.mkv", "Obra 10_ENG.mkv"),
            List.of("Obra 1_PT-BR.ass", "Obra 10_PT-BR.ass"));

        assertEquals(List.of("Obra 1_PT-BR.ass", "Obra 10_PT-BR.ass"), plano.tarefas().stream()
            .map(tarefa -> tarefa.caminhoLegenda().getFileName().toString()).toList(), plano.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: CASO-CONTROLE da disputa — o vizinho de mesmo número que tem a própria legenda não
     * impede o outro de usar a que sobrou.
     * <p>INVARIANTES DO DOMÍNIO: vale também quando a legenda do vizinho já foi entregue a ele, e quando só o
     * vizinho traz o número sem marca de episódio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: vídeo de fora reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Obra OVA - 01|Obra TV - 01",
        "Obra Bastidores 01|Obra TV - 01"
    })
    void vizinhoComAPropriaLegendaNaoDisputa(String vizinho, String video, @TempDir Path tempDir) throws IOException {
        PlanoRemux plano = planejar(tempDir, List.of(vizinho + ".mkv", video + ".mkv"),
            List.of(vizinho + "_PT-BR.ass", "[G] Obra - 01_PT-BR.ass"));

        assertEquals(List.of(vizinho + "_PT-BR.ass", "[G] Obra - 01_PT-BR.ass"), plano.tarefas().stream()
            .map(tarefa -> tarefa.caminhoLegenda().getFileName().toString()).toList(), plano.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a abertura e o encerramento sem créditos do Gundam 00 não têm legenda. O "00" do
     * título os juntava com qualquer legenda que sobrasse na pasta.
     * <p>INVARIANTES DO DOMÍNIO: eles ficam sem legenda, e não ambíguos, e o aviso diz o motivo; só o vídeo com a
     * legenda do seu nome entra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda de outro extra ou pergunta sem resposta possível reprova.
     */
    @Test
    void numeroDoTituloNaoEEpisodio(@TempDir Path tempDir) throws IOException {
        PlanoRemux plano = planejar(tempDir,
            List.of("Gundam 00 - ED1 Clean.mkv", "Gundam 00 - OP1 Clean.mkv", "Gundam 00 - Recap.mkv"),
            List.of("Gundam 00 - Recap_PT-BR.ass", "Gundam 00 - Trailer_PT-BR.ass", "Gundam 00 - PV_PT-BR.ass"));

        assertEquals(List.of("Gundam 00 - Recap.mkv"),
            plano.tarefas().stream().map(RemuxTarefa::nomeVideo).toList(), plano.toString());
        assertEquals(2, plano.videosSemLegenda());
        assertEquals(0, plano.pareamentosAmbiguos());
        assertTrue(plano.avisos().stream().allMatch(a -> a.contains("O número 00 se repete")), plano.avisos().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: ao lado de uma legenda completa sem "PT-BR" no nome, a parcial não é escolhida nem
     * descartada calada: a completa pode ser a original em inglês ou a revisada à mão.
     * <p>INVARIANTES DO DOMÍNIO: vale com o nome do vídeo e com nome diferente, inclusive a "PT-BR" do mesmo
     * episódio com outro nome; a completa "PT-BR" com o mesmo nome continua vencendo a parcial.
     * <p>COMPORTAMENTO EM CASO DE FALHA: escolha calada, ou pergunta quando há final "PT-BR", reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Obra - 01.ass|1",
        "Obra - 01_Track3.ass|1",
        "Outro nome 01.ass|1",
        "Outra obra - 01_PT-BR.ass|1",
        "Obra - 01_PT-BR.ass|0",
        "Obra - 01_PT-BR.srt|0"
    })
    void parcialAoLadoDeOutraCompletaEsperaAPessoa(String completa, int ambiguos,
                                                       @TempDir Path tempDir) throws IOException {
        String parcial = completa.startsWith("Outro") ? "Outro nome 01_PT-BR.parcial.ass" : "Obra - 01_PT-BR.parcial.ass";
        PlanoRemux plano = planejar(tempDir, List.of("Obra - 01.mkv", "Obra - 02.mkv"),
            List.of(completa, parcial, "Obra - 02_PT-BR.ass"));

        assertEquals(ambiguos, plano.pareamentosAmbiguos(), plano.toString());
        assertEquals(2 - ambiguos, plano.tarefas().size(), plano.toString());
        if (ambiguos == 0) {
            assertEquals(completa, plano.tarefas().get(0).caminhoLegenda().getFileName().toString());
        } else {
            assertTrue(plano.avisos().get(0).contains(completa) && plano.avisos().get(0).contains(parcial),
                plano.avisos().toString());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a parcial com o nome do vídeo não é posta em dúvida pela legenda de outro extra que só
     * divide com ela o número do título.
     * <p>INVARIANTES DO DOMÍNIO: "Gundam 00" não é o episódio 00.
     * <p>COMPORTAMENTO EM CASO DE FALHA: vídeo de fora, ou com a legenda do trailer, reprova.
     */
    @Test
    void parcialComONomeDoVideoNaoEPostaEmDuvidaPeloNumeroDoTitulo(@TempDir Path tempDir) throws IOException {
        PlanoRemux plano = planejar(tempDir, List.of("Gundam 00 Bastidores.mkv"),
            List.of("Gundam 00 Bastidores_PT-BR.parcial.ass", "Gundam 00 Trailer_PT-BR.ass"));

        assertEquals(1, plano.tarefas().size(), plano.toString());
        assertEquals("Gundam 00 Bastidores_PT-BR.parcial.ass",
            plano.tarefas().get(0).caminhoLegenda().getFileName().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o plano a partir dos nomes dos arquivos.
     * <p>INVARIANTES DO DOMÍNIO: arquivos vazios em pastas temporárias; a tarefa sai na ordem dos nomes dos vídeos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private PlanoRemux planejar(Path raiz, List<String> videos, List<String> legendas) throws IOException {
        Path pastaVideos = Files.createDirectory(raiz.resolve("videos"));
        Path pastaLegendas = Files.createDirectory(raiz.resolve("legendas"));
        Path pastaSaida = Files.createDirectory(raiz.resolve("saida"));
        for (String video : videos) Files.createFile(pastaVideos.resolve(video));
        for (String legenda : legendas) Files.createFile(pastaLegendas.resolve(legenda));
        return mapeador.construirPlano(pastaVideos, pastaLegendas, pastaSaida);
    }
}

package org.traducao.projeto.renomearArquivos.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.presentation.web.LogStreamService;
import org.traducao.projeto.renomearArquivos.domain.OperacaoRenomeacao;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a 5.2 promete nunca renomear no chute. Aqui ficam os nomes em que ela
 * chutava (resolução, codec, versão, abertura) e os nomes parecidos que têm de continuar valendo.
 *
 * <p>INVARIANTES DO DOMÍNIO: número colado em letra não é episódio; número solto que dois vídeos
 * disputam não vale para nenhum; temporada trocada aparece na tela antes de qualquer renomeação.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada reprovação mostra o plano inteiro da pasta.
 */
class NumeroETemporadaNoNomeTest {

    @TempDir
    Path pasta;

    private final List<String> console = new ArrayList<>();
    private RenomeadorUseCase renomeador;

    /**
     * PROPÓSITO DE NEGÓCIO: monta a etapa com o console guardado em memória.
     * INVARIANTES DO DOMÍNIO: só simula; nenhuma telemetria é gravada.
     * COMPORTAMENTO EM CASO DE FALHA: não há dependência externa que possa faltar.
     */
    @BeforeEach
    void montar() {
        renomeador = new RenomeadorUseCase();
        renomeador.objectMapper = new ObjectMapper();
        renomeador.telemetriaService = new TelemetriaService();
        renomeador.logStream = new LogStreamService() {
            @Override
            public void publicarLog(String canal, String mensagem) {
                console.add(mensagem);
            }
        };
    }

    private Map<String, String> plano(int temporada, String... nomes) throws IOException {
        for (String nome : nomes) {
            Files.createFile(pasta.resolve(nome));
        }
        Map<String, String> plano = new TreeMap<>();
        for (OperacaoRenomeacao.ItemRenomeado item
            : renomeador.simularComResultado(pasta, "Obra", temporada).itens()) {
            plano.put(item.nomeOriginal(), item.nomeNovo());
        }
        return plano;
    }

    private String linhaDoConsole(String trecho) {
        return console.stream().filter(linha -> linha.contains(trecho)).findFirst().orElse("(nada) " + console);
    }

    @Test
    void resolucaoCodecEQuadrosNaoSaoONumeroDoEpisodio() throws IOException {
        Map<String, String> plano = plano(1, "Anime 02 H264.mkv", "Anime 03 1920x1080.mkv", "Anime 04 480p.mkv",
            "Anime 05 60fps.mkv", "Anime 06 576p.mkv", "Anime 07 1440p.mkv", "Anime 08v2.mkv", "Anime_09v2_[A1B2C3D4].mkv",
            "Anime 10 x264.mkv", "Anime 11 (1440p).mkv", "Anime 12 AAC2.0.mkv", "Anime 13 640x480.mkv",
            "Anime 14 [BD 1080].mkv", "Anime 15 (BD 1080).mkv", "Anime_16_2023.mkv", "Anime 17 Track 3.mkv");

        assertEquals("Obra - S01E02.mkv", plano.get("Anime 02 H264.mkv"), "plano: " + plano);
        assertEquals("Obra - S01E03.mkv", plano.get("Anime 03 1920x1080.mkv"), "plano: " + plano);
        assertEquals("Obra - S01E04.mkv", plano.get("Anime 04 480p.mkv"), "plano: " + plano);
        assertEquals("Obra - S01E05.mkv", plano.get("Anime 05 60fps.mkv"), "plano: " + plano);
        assertEquals("Obra - S01E06.mkv", plano.get("Anime 06 576p.mkv"), "plano: " + plano);
        assertEquals("Obra - S01E07.mkv", plano.get("Anime 07 1440p.mkv"), "plano: " + plano);
        assertEquals("Obra - S01E08.mkv", plano.get("Anime 08v2.mkv"), "plano: " + plano);
        assertEquals("Obra - S01E09.mkv", plano.get("Anime_09v2_[A1B2C3D4].mkv"), "plano: " + plano);
        assertEquals("Obra - S01E10.mkv", plano.get("Anime 10 x264.mkv"), "CONTROLE: " + plano);
        assertEquals("Obra - S01E11.mkv", plano.get("Anime 11 (1440p).mkv"), "CONTROLE: " + plano);
        assertEquals("Obra - S01E12.mkv", plano.get("Anime 12 AAC2.0.mkv"), "CONTROLE: " + plano);
        assertEquals("Obra - S01E13.mkv", plano.get("Anime 13 640x480.mkv"), "plano: " + plano);
        assertEquals("Obra - S01E14.mkv", plano.get("Anime 14 [BD 1080].mkv"), "CONTROLE: " + plano);
        assertEquals("Obra - S01E15.mkv", plano.get("Anime 15 (BD 1080).mkv"), "CONTROLE: " + plano);
        assertEquals("Obra - S01E16.mkv", plano.get("Anime_16_2023.mkv"), "CONTROLE: " + plano);
        assertEquals("Obra - S01E17.mkv", plano.get("Anime 17 Track 3.mkv"), "CONTROLE: " + plano);
    }

    @Test
    void numeroDeEpisodioLegitimoContinuaValendoMesmoColadoEmSinalOuLetraDeTemporada() throws IOException {
        Map<String, String> plano = plano(2, "[Grupo] アニメ 第07話.mkv", "Anime 08.mkv", "Anime - 09v2 [1080p].mkv",
            "Anime_S02E10_[x].mkv", "Anime_Ep11_[x].mkv", "Anime 2x12.mkv", "86 - 13.mkv", "Anime#14.mkv",
            "Anime.S02E15.mkv", "Anime - 16_10bit.mkv", "Anime 2x1017.mkv", "Anime S02 E18 - 10 Dias.mkv");

        assertEquals("Obra - S02E07.mkv", plano.get("[Grupo] アニメ 第07話.mkv"), "plano: " + plano);
        assertEquals("Obra - S02E08.mkv", plano.get("Anime 08.mkv"), "plano: " + plano);
        assertEquals("Obra - S02E09.mkv", plano.get("Anime - 09v2 [1080p].mkv"), "plano: " + plano);
        assertEquals("Obra - S02E10.mkv", plano.get("Anime_S02E10_[x].mkv"), "plano: " + plano);
        assertEquals("Obra - S02E11.mkv", plano.get("Anime_Ep11_[x].mkv"), "plano: " + plano);
        assertEquals("Obra - S02E12.mkv", plano.get("Anime 2x12.mkv"), "plano: " + plano);
        assertEquals("Obra - S02E13.mkv", plano.get("86 - 13.mkv"), "plano: " + plano);
        assertEquals("Obra - S02E14.mkv", plano.get("Anime#14.mkv"), "plano: " + plano);
        assertEquals("Obra - S02E15.mkv", plano.get("Anime.S02E15.mkv"), "plano: " + plano);
        assertEquals("Obra - S02E16.mkv", plano.get("Anime - 16_10bit.mkv"), "plano: " + plano);
        assertEquals("Obra - S02E1017.mkv", plano.get("Anime 2x1017.mkv"), "plano: " + plano);
        assertEquals("Obra - S02E18.mkv", plano.get("Anime S02 E18 - 10 Dias.mkv"), "plano: " + plano);
        assertFalse(console.stream().anyMatch(l -> l.contains("ATENÇÃO") && l.contains("temporada")),
            "a temporada do nome e a pedida sao a mesma: " + console);
    }

    @Test
    void meioEpisodioComTracoNaoTomaONomeDoEpisodioInteiro() throws IOException {
        Map<String, String> plano = plano(1, "Anime - 05.5.mkv", "Anime - 05.mkv", "Anime Ep 06-07.mkv", "Anime Ep 06.mkv",
            "Anime S01E07.5v2.mkv");

        assertEquals(Map.of("Anime - 05.mkv", "Obra - S01E05.mkv", "Anime Ep 06.mkv", "Obra - S01E06.mkv"), plano);
    }

    @Test
    void meioEpisodioSozinhoNaPastaNaoEhFilme() throws IOException {
        assertEquals(Map.of(), plano(1, "Anime - 05.5.mkv"));
    }

    @Test
    void dezBitsDepoisDoEpisodioNaoEhMeioEpisodio() throws IOException {
        assertEquals(Map.of("Anime.S01E05.10bit.mkv", "Obra - S01E05.mkv", "Anime.S01E06.10bit.mkv", "Obra - S01E06.mkv"),
            plano(1, "Anime.S01E05.10bit.mkv", "Anime.S01E06.10bit.mkv"));
    }

    /** Os 16 extras reais de três pastas do acervo que viravam episódio, ao lado dos episódios. */
    @Test
    void extrasAoLadoDosEpisodiosNaoViramEpisodio() throws IOException {
        List<String> nomes = new ArrayList<>(EXTRAS);
        for (int episodio = 1; episodio <= 6; episodio++) {
            nomes.add(String.format("[AnimeRG] Mobile Suit Gundam 00 - %02d [1080p] [x265] [pseudo].mkv", episodio));
        }

        Map<String, String> plano = plano(1, nomes.toArray(String[]::new));

        assertEquals(6, plano.size(), "so os seis episodios: " + plano);
        for (int episodio = 1; episodio <= 6; episodio++) {
            assertEquals(String.format("Obra - S01E%02d.mkv", episodio), plano.get(
                String.format("[AnimeRG] Mobile Suit Gundam 00 - %02d [1080p] [x265] [pseudo].mkv", episodio)));
        }
        String linha = linhaDoConsole("CM 01");
        assertTrue(linha.startsWith("[IGNORADO]") && linha.contains("01"), linha);
    }

    @Test
    void numeroSoltoQueDoisVideosDisputamNaoValeParaNenhum() throws IOException {
        Map<String, String> plano = plano(1, "Filme - CM 01.mkv", "Filme - Stage Greetings 01.mkv",
            "Filme - Stage Greetings 01_Track3.ass", "Filme 01.srt", "Filme Ep 01.vtt", "Filme - Stage Greetings 03.mkv",
            "Filme - Stage Greetings 03_Track3.ass");

        assertEquals(Map.of("Filme - Stage Greetings 03.mkv", "Obra - S01E03.mkv",
            "Filme - Stage Greetings 03_Track3.ass", "Obra - S01E03.ass", "Filme Ep 01.vtt", "Obra - S01E01.vtt"), plano);
        assertTrue(renomeador.simularComResultado(pasta, "Obra", 1).confirmacao()
            .contains("4 arquivos ficam com o nome de hoje"));
    }

    @Test
    void legendaComNumeroSoltoContinuaNoVideoQueTemMarcador() throws IOException {
        Map<String, String> plano = plano(1, "Anime - 01.mkv", "Anime 01.ass", "Anime - 02.mkv",
            "Bonus 02.mkv", "Bonus 02_Track3.ass", "Anime 02.srt", "02.vtt");

        assertEquals(Map.of("Anime - 01.mkv", "Obra - S01E01.mkv", "Anime 01.ass", "Obra - S01E01.ass",
            "Anime - 02.mkv", "Obra - S01E02.mkv", "Anime 02.srt", "Obra - S01E02.srt",
            "02.vtt", "Obra - S01E02.vtt"), plano);
    }

    @Test
    void soLegendasNaPastaTambemNaoMisturaExtrasComOMesmoNumero() throws IOException {
        Map<String, String> plano = plano(1, "Filme - CM 01_Track3.ass", "Filme - Stage Greetings 01_Track3.ass",
            "Anime 02.por.ass", "[Grupo] Anime 02.eng.ass", "Anime 04.srt", "Anime - 04.ass");

        assertEquals(java.util.Set.of("Anime 02.por.ass", "[Grupo] Anime 02.eng.ass", "Anime 04.srt", "Anime - 04.ass"),
            plano.keySet(), "legendas do mesmo episodio nao disputam entre si");
    }

    @Test
    void temporadaTrocadaENumeroSoltoSaoAvisadosEmNumero() throws IOException {
        plano(1, "Anime S02E05 [1080p].mkv", "Anime S02E06 [1080p].mkv", "Anime S01E07 [1080p].mkv", "Anime 08.mkv");

        assertTrue(linhaDoConsole("Temporada").contains("2 arquivos têm S02 no nome e vão virar S01"), console.toString());
        assertTrue(linhaDoConsole("número solto").contains("1 arquivo tem só um número solto"), console.toString());
    }

    @Test
    void aPerguntaMostraCincoTrocasPrimeiroAsDuvidosasEOsNumerosDoPlano() throws IOException {
        for (int episodio = 1; episodio <= 6; episodio++) {
            Files.createFile(pasta.resolve(String.format("Anime - %02d.mkv", episodio)));
        }
        for (String nome : List.of("Anime S2 - 07.mkv", "Anime S03E08.mkv", "Anime 09.mkv", "Anime - PV 01.mkv")) {
            Files.createFile(pasta.resolve(nome));
        }

        String pergunta = renomeador.simularComResultado(pasta, "Obra", 1).confirmacao();

        assertEquals("""
            Renomear 9 arquivos em %s?

            Anime 09.mkv
              -> Obra - S01E09.mkv
            Anime S03E08.mkv
              -> Obra - S01E08.mkv
            Anime S2 - 07.mkv
              -> Obra - S01E07.mkv
            Anime - 01.mkv
              -> Obra - S01E01.mkv
            Anime - 02.mkv
              -> Obra - S01E02.mkv

            ... e mais 4.

            ATENÇÃO: 2 arquivos têm S02, S03 no nome e vão virar S01. Confira o campo Temporada.

            ATENÇÃO: 1 arquivo tem só um número solto no nome, sem "- 01", "Ep 01" ou "S01E01". Confira se é mesmo o episódio.

            1 arquivo fica com o nome de hoje. O relatório da tela diz o motivo.""".formatted(pasta), pergunta);
    }

    @Test
    void planoSemDuvidaPerguntaSemAlarmeEPlanoVazioNaoPergunta() throws IOException {
        plano(2, "Anime 2nd Season - 01.mkv", "Anime S02E02v2.mkv", "Anime Season 2 - 03v2.mkv", "Anime Temporada 2 - 04.mkv",
            "Anime S100 - 05.mkv");

        String pergunta = renomeador.simularComResultado(pasta, "Obra", 2).confirmacao();
        assertFalse(pergunta.contains("ATENÇÃO") || pergunta.contains("e mais") || pergunta.contains("nome de hoje"), pergunta);
        assertTrue(renomeador.simularComResultado(pasta, "Obra", 1).confirmacao()
            .contains("4 arquivos têm S02 no nome e vão virar S01"));
        assertEquals("", renomeador.simularComResultado(Files.createDirectory(pasta.resolve("vazia")), "Obra", 1).confirmacao());
    }

    @Test
    void filmeNaoTemTemporadaNemNumeroParaConferir() throws IOException {
        assertEquals(Map.of("Anime Season 2 1999 07.mkv", "Obra.mkv", "Anime 3.ass", "Obra.ass", "Movie 3.srt", "Obra.srt"),
            plano(1, "Anime Season 2 1999 07.mkv", "Anime 3.ass", "Movie 3.srt"));
        assertFalse(console.stream().anyMatch(linha -> linha.contains("ATENÇÃO")), console.toString());
    }

    @Test
    void aPerguntaConcordaComAQuantidade() throws IOException {
        for (String nome : List.of("Anime S02E01.mkv", "Anime 02.mkv", "Anime 03.mkv", "Anime - 04.mkv", "Anime - 05.mkv",
            "Anime Ep 05.mkv", "Anime - PV 01.mkv")) {
            Files.createFile(pasta.resolve(nome));
        }

        String pergunta = renomeador.simularComResultado(pasta, "Obra", 1).confirmacao();

        assertTrue(pergunta.startsWith("Renomear 5 arquivos em "), pergunta);
        assertFalse(pergunta.contains("e mais"), "os cinco ja estao na pergunta: " + pergunta);
        assertTrue(pergunta.contains("1 arquivo tem S02 no nome e vai virar S01."), pergunta);
        assertTrue(pergunta.contains("2 arquivos têm só um número solto no nome"), pergunta);
        assertTrue(pergunta.contains("2 arquivos ficam com o nome de hoje."), "um conflito e um especial: " + pergunta);
    }

    static final List<String> EXTRAS = List.of(
        "[Shiniori-Raws] Gekijouban Macross Delta Zettai Live - CM 01 (BD 1920x1080 x264 10bit FLAC).mkv",
        "[Shiniori-Raws] Gekijouban Macross Delta Zettai Live - CM 02 (BD 1920x1080 x264 10bit FLAC).mkv",
        "[Shiniori-Raws] Gekijouban Macross Delta Zettai Live - Stage Greetings 03 (BD 1920x1080 x264 10bit FLAC).mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - Director's Interview - Prologue to 2nd Season [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - ED1 Clean Version [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - Tactical Forecast 03 [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - Tactical Forecast 04 [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - Tactical Forecast 05 [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - Tactical Forecast 06 [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - Flash-like Short 'CB Characters Theatrical Trailer' [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - S1 Recap 'Trajectory of Angels' [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - S2 ED2 Clean Version [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - S2 Tactical Forecast 03 [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - S2 Tactical Forecast 04 [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - S2 Tactical Forecast 05 [1080p] [x265] [pseudo].mkv",
        "[AnimeRG] Mobile Suit Gundam 00 - S2 Tactical Forecast 06 [1080p] [x265] [pseudo].mkv");
}

package org.traducao.projeto.legendasOcr.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.ProtecaoCamadasMusicaisService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legendasOcr.application.ConversorDeLegendaEmImagem.Escolhas;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Desfecho;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;
import org.traducao.projeto.legendasOcr.domain.RevisaoDaLegenda;
import org.traducao.projeto.legendasOcr.domain.ports.TelemetriaOcrPort;
import org.traducao.projeto.legendasOcr.infrastructure.CorrecoesEmJson;
import org.traducao.projeto.legendasOcr.infrastructure.DicionarioInglesHunspell;
import org.traducao.projeto.legendasOcr.infrastructure.GravadorAss;
import org.traducao.projeto.legendasOcr.infrastructure.NomesDaObraLore;
import org.traducao.projeto.legendasOcr.infrastructure.pgs.LeitorPgs;
import org.traducao.projeto.legendasOcr.infrastructure.vobsub.LeitorVobSub;
import org.traducao.projeto.legendasOcr.infrastructure.windows.OcrWindows;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.traducao.application.SeletorEventosTraduziveis;
import org.traducao.projeto.traducaoKaraoke.application.ClassificadorLetraKaraokeService;
import org.traducao.projeto.traducaoKaraoke.application.PlanoDeClassificacao;
import org.traducao.projeto.traducaoKaraoke.domain.ClasseLinhaKaraoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: mede a conversão inteira numa faixa real, do arquivo de imagens até o {@code .ass}
 * lido de volta do disco pelas mesmas peças que as telas de tradução e de música usam.
 *
 * <p>INVARIANTES DO DOMÍNIO: limites escritos antes da primeira medição: nenhuma fala a mais, a menos ou
 * fora de ordem; tempo igual ao da referência a menos de {@value #FOLGA_MS} ms; o estilo de música só nas
 * falas que a referência marca no alto da tela; pelo menos 99% dos diálogos aceitos pela tradução; toda
 * letra de música aceita pela tela de música e nenhuma pela de diálogo; nenhum diálogo aceito pela de
 * música; no Blu-ray, no máximo {@value #ERRADAS_NO_BLU_RAY} falas erradas, o que a conferência já tinha
 * medido. O esperado vem de fora do código medido: a legenda de referência e, no DVD, os instantes do ffprobe.
 * A saída só traz números.
 *
 * <p>Um limite mudou depois da primeira medição: três letras do Blu-ray não vão à tela de música, e estão
 * nomeadas em {@link #LETRAS_SEM_INGLES}. São idioma inventado e som de tiro; a tela as deixa como estão.
 * E um entrou depois: cada fala com dúvida tem um comentário, que nenhuma das duas telas aceita.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem as referências ou sem o OCR, o teste é pulado dizendo NAO
 * VERIFICADO.
 */
@EnabledIfSystemProperty(named = "kronos.medicao", matches = "true")
class MedicaoConversaoOcrIT {

    private static final int FOLGA_MS = 10;
    private static final int ERRADAS_NO_BLU_RAY = 32;
    private static final double DIALOGOS_ACEITOS = 0.99;
    private static final String MUSICA = "Song - English";
    private static final List<String> LETRAS_SEM_INGLES =
        List.of("64 JA_PORTUGUES", "1548 JA_PORTUGUES", "1610 JA_PORTUGUES");

    private static final String PROGRAMA = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);

    @TempDir
    Path saida;
    @TempDir
    Path programa;

    private final List<ExecucaoOcr> medidas = new ArrayList<>();

    /** Correção de verdade mudaria a medição, e a medição não pode gravar no que é de verdade. */
    @BeforeEach
    void programaVazio() {
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programa.toString());
    }

    @AfterEach
    void programaDeVolta() {
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, PROGRAMA);
    }

    @Test
    @DisplayName("Blu-ray: tempo, lugar, estilo e texto do .ass gravado; a faixa em japones e recusada")
    void bluRay() throws Exception {
        Path pasta = referencia("kronos.ocr.referencia", "eng.sup", "jpn.sup", "eng.srt", "correcoes_do_gabarito.tsv");
        List<Fala> esperadas = doSrt(pasta.resolve("eng.srt"), pasta.resolve("correcoes_do_gabarito.tsv"));
        assertTrue(esperadas.size() > 1000, "NAO VERIFICADO: referencia pequena demais");
        conferirInstrumento();

        ResumoDaRodada japones = converter(pasta.resolve("jpn.sup"), "macross_delta_filme1", true);
        assertEquals(1, japones.falharam());
        assertEquals(CausaFalha.FAIXA_EM_OUTRO_IDIOMA, medidas.getFirst().causa());
        assertEquals(List.of(), nomesNaPasta());

        converter(pasta.resolve("eng.sup"), "macross_delta_filme1", true);
        assertEquals(List.of("eng.parcial.ass"), nomesNaPasta());
        DocumentoLegenda legenda = new LeitorLegendaAss().ler(saida.resolve("eng.parcial.ass"));
        List<Fala> gravadas = gravadas(legenda);
        int erradas = 0;
        for (int i = 0; i < Math.min(gravadas.size(), esperadas.size()); i++) {
            String esperado = esperadas.get(i).texto();
            String gravado = gravadas.get(i).texto();
            erradas += gravado.equals(esperado) || gravado.equals(esperado.replace("Vár", "Var")) ? 0 : 1;
        }
        assertEquals(List.of(), diferencas(gravadas, esperadas, true));
        contarNasTelas("Blu-ray", legenda, erradas, LETRAS_SEM_INGLES);
        assertTrue(erradas <= ERRADAS_NO_BLU_RAY, "falas erradas no arquivo gravado: " + erradas);
    }

    @Test
    @DisplayName("DVD: uma fala por imagem, no instante que o ffprobe le do arquivo")
    void dvd() throws Exception {
        Path pasta = referencia("kronos.ocr.referencia.dvd", "gf1.idx", "gf1.sub", "gf1_pkts.csv");
        List<Fala> esperadas = new ArrayList<>();
        for (String linha : Files.readAllLines(pasta.resolve("gf1_pkts.csv"))) {
            esperadas.add(new Fala(Math.round(Double.parseDouble(linha.split(",")[0]) * 1000), 0, false, ""));
        }
        assertTrue(esperadas.size() > 500, "NAO VERIFICADO: referencia pequena demais");
        conferirInstrumento();

        converter(pasta.resolve("gf1.idx"), "gall_force_espacial", false);
        assertEquals(List.of("gf1.parcial.ass"), nomesNaPasta());
        DocumentoLegenda legenda = new LeitorLegendaAss().ler(saida.resolve("gf1.parcial.ass"));
        assertEquals(List.of(), diferencas(gravadas(legenda), esperadas, false));
        contarNasTelas("DVD", legenda, -1, List.of());
    }

    private static Path referencia(String propriedade, String... arquivos) throws InterruptedException {
        Path pasta = Path.of(System.getProperty(propriedade, "referencia-ausente"));
        for (String arquivo : arquivos) {
            Assumptions.assumeTrue(Files.isRegularFile(pasta.resolve(arquivo)),
                "NAO VERIFICADO: sem " + arquivo + " em " + pasta + " (use -D" + propriedade + ")");
        }
        Optional<String> motivo = new OcrWindows().motivoIndisponivel();
        Assumptions.assumeTrue(motivo.isEmpty(), "NAO VERIFICADO: " + motivo.orElse(""));
        return pasta;
    }

    private ResumoDaRodada converter(Path entrada, String obra, boolean topoEhMusica) {
        TelemetriaOcrPort telemetria = new TelemetriaOcrPort() {
            @Override
            public void registrarArquivo(ExecucaoOcr execucao, Path arquivo) {
                medidas.add(execucao);
            }

            @Override
            public void registrarRodada(ResumoDaRodada resumo, Path pastaEntrada) {
                // A medição não pode entrar na telemetria de verdade.
            }

            @Override
            public void registrarRevisao(RevisaoDaLegenda revisao, Path arquivo) {
                throw new UnsupportedOperationException();
            }
        };
        GerenciadorContexto lore = new GerenciadorContexto(List.of(LoreDeTeste.obra(obra)));
        OcrWindows motor = new OcrWindows();
        ConversorDeLegendaEmImagem conversor = new ConversorDeLegendaEmImagem(
            new LeituraDeImagens(List.of(new LeitorPgs(), new LeitorVobSub())), motor, new LeitorEmLotes(new LeitorDeTexto(motor)),
            new ConferenteDeTexto(new DicionarioInglesHunspell(), new NomesDaObraLore(lore)),
            new CorrecoesEmJson(new ObjectMapper()), new UmaGravacaoPorVez(), telemetria);
        ResumoDaRodada resumo = new ConverterPastaUseCase(conversor,
            new GravadorAss(new EscritorLegendaAss(), new LeitorLegendaAss()), telemetria)
            .converter(entrada, List.of(entrada.getFileName().toString()),
                new Escolhas(saida, obra, topoEhMusica), linha -> { });
        assertEquals(1, resumo.arquivos());
        return resumo;
    }

    private List<String> nomesNaPasta() throws IOException {
        try (Stream<Path> arquivos = Files.list(saida)) {
            return arquivos.map(arquivo -> arquivo.getFileName().toString()).sorted().toList();
        }
    }

    /** Pergunta às peças de produção das telas 2.1 e 4.1 o que elas fariam com cada linha gravada. */
    private void contarNasTelas(String nome, DocumentoLegenda legenda, int erradas, List<String> semIngles) {
        DetectorEfeitoKaraokeService detector = new DetectorEfeitoKaraokeService();
        SeletorEventosTraduziveis daTraducao = new SeletorEventosTraduziveis(new PoliticaEstiloMusical(List.of()),
            detector, new ProtecaoLegendaAssService(), new MascaradorTags(),
            new ProtecaoCamadasMusicaisService(detector));
        Map<String, Long> frequencia = daTraducao.calcularFrequenciaTextoLimpo(legenda);
        var protecao = daTraducao.calcularProtecaoCamadas(legenda);
        PlanoDeClassificacao daMusica = PlanoDeClassificacao.montar(legenda,
            new ClassificadorLetraKaraokeService(detector), new CorretorOrtograficoLegenda());
        int dialogos = 0;
        int musicas = 0;
        List<String> comentariosNasTelas = new ArrayList<>();
        List<Integer> dialogosForaDaTraducao = new ArrayList<>();
        List<Integer> musicasNaTraducao = new ArrayList<>();
        List<String> musicasForaDaTela = new ArrayList<>();
        List<Integer> dialogosNaTelaDeMusica = new ArrayList<>();
        for (int i = 0; i < legenda.eventos().size(); i++) {
            EventoLegenda evento = legenda.eventos().get(i);
            int numero = dialogos + musicas + 1;
            ClasseLinhaKaraoke classe = daMusica.classeNaPosicao(i);
            boolean traduz = daTraducao.isTraduzivel(evento, frequencia, protecao);
            if (!evento.isDialogo()) {
                if (traduz || classe != ClasseLinhaKaraoke.FORA_DE_MUSICA) {
                    comentariosNasTelas.add(numero + " " + classe);
                }
            } else if (evento.estilo().equals(MUSICA)) {
                musicas++;
                if (traduz) {
                    musicasNaTraducao.add(numero);
                }
                if (classe != ClasseLinhaKaraoke.TRADUZIVEL_INGLES) {
                    musicasForaDaTela.add(numero + " " + classe);
                }
            } else {
                dialogos++;
                if (!traduz) {
                    dialogosForaDaTraducao.add(numero);
                }
                if (classe != ClasseLinhaKaraoke.FORA_DE_MUSICA) {
                    dialogosNaTelaDeMusica.add(numero);
                }
            }
        }
        ExecucaoOcr medida = medidas.getLast();
        System.out.printf("CONVERSAO %s: %d linhas gravadas, %d para revisar, %d erradas, %d dialogos (fora da "
                + "traducao %s, na tela de musica %s), %d de musica (na traducao %s, fora da tela de musica %s), "
                + "tempos %s%n",
            nome, dialogos + musicas, medida.leitura().falasComDuvida(), erradas, dialogos,
            dialogosForaDaTraducao, dialogosNaTelaDeMusica, musicas, musicasNaTraducao, musicasForaDaTela,
            medida.tempos());
        assertEquals(Desfecho.COM_PENDENCIA, medida.desfecho());
        assertEquals(dialogos + musicas, medida.leitura().falas());
        assertEquals(legenda.eventos().size() - dialogos - musicas, medida.leitura().falasComDuvida(),
            "um comentario por fala com duvida");
        assertEquals(List.of(), comentariosNasTelas);
        assertEquals(List.of(), musicasNaTraducao);
        assertEquals(semIngles, musicasForaDaTela);
        assertEquals(List.of(), dialogosNaTelaDeMusica);
        assertTrue(dialogos - dialogosForaDaTraducao.size() >= dialogos * DIALOGOS_ACEITOS,
            "dialogos que a traducao nao aceita: " + dialogosForaDaTraducao);
    }

    private record Fala(long inicioMs, long fimMs, boolean musica, String texto) {
    }

    private static List<Fala> gravadas(DocumentoLegenda legenda) {
        return legenda.eventos().stream().filter(EventoLegenda::isDialogo).map(evento -> {
            String[] campos = evento.prefixo().split(",");
            return new Fala(emMs(campos[1]), emMs(campos[2]), evento.estilo().equals(MUSICA),
                emUmaLinha(evento.texto().replace("\\N", " ")));
        }).toList();
    }

    private static List<Fala> doSrt(Path srt, Path correcoes) throws IOException {
        List<Fala> falas = new ArrayList<>();
        for (String bloco : Files.readString(srt).replace("\r", "").strip().split("\n\n")) {
            String[] linhas = bloco.split("\n", 3);
            String[] tempos = linhas[1].split(" --> ");
            falas.add(new Fala(emMs(tempos[0]), emMs(tempos[1]), linhas[2].contains("{\\an8}"),
                emUmaLinha(linhas[2])));
        }
        Set<Integer> corrigidas = new HashSet<>();
        for (String linha : Files.readAllLines(correcoes)) {
            String[] partes = linha.split("\t", 2);
            int i = Integer.parseInt(partes[0]) - 1;
            assertTrue(corrigidas.add(i), "fala corrigida duas vezes");
            Fala antes = falas.get(i);
            falas.set(i, new Fala(antes.inicioMs(), antes.fimMs(), antes.musica(), emUmaLinha(partes[1])));
        }
        return falas;
    }

    private static long emMs(String tempo) {
        String[] partes = tempo.strip().replace(',', '.').split(":");
        return Math.round((Integer.parseInt(partes[0]) * 3600 + Integer.parseInt(partes[1]) * 60
            + Double.parseDouble(partes[2])) * 1000);
    }

    private static String emUmaLinha(String texto) {
        return texto.replaceAll("\\{[^}]*}", "").replaceAll("(?U)\\s+", " ").strip();
    }

    private static List<String> diferencas(List<Fala> gravadas, List<Fala> esperadas, boolean fimEEstilo) {
        List<String> achadas = new ArrayList<>();
        if (gravadas.size() != esperadas.size()) {
            achadas.add(gravadas.size() + " linhas em vez de " + esperadas.size());
        }
        for (int i = 0; i < Math.min(gravadas.size(), esperadas.size()); i++) {
            Fala gravada = gravadas.get(i);
            Fala esperada = esperadas.get(i);
            if (Math.abs(gravada.inicioMs() - esperada.inicioMs()) >= FOLGA_MS) {
                achadas.add("comeco da fala " + (i + 1));
            }
            if (fimEEstilo && Math.abs(gravada.fimMs() - esperada.fimMs()) >= FOLGA_MS) {
                achadas.add("fim da fala " + (i + 1));
            }
            if (fimEEstilo && gravada.musica() != esperada.musica()) {
                achadas.add("estilo da fala " + (i + 1));
            }
        }
        return achadas;
    }

    /** Caso-controle: a comparação precisa acusar cada defeito plantado e calar no arredondamento do formato. */
    private static void conferirInstrumento() {
        Fala certa = new Fala(emMs("0:00:26,944"), emMs("0:00:31,573"), false, "a");
        Fala arredondada = new Fala(emMs("0:00:26.94"), emMs("0:00:31.57"), false, "a");
        assertEquals(List.of(), diferencas(List.of(arredondada), List.of(certa), true), "instrumento cego");
        Fala torta = new Fala(certa.inicioMs() + 20, certa.fimMs() - 20, true, "a");
        assertEquals(List.of("1 linhas em vez de 2", "comeco da fala 1", "fim da fala 1", "estilo da fala 1"),
            diferencas(List.of(torta), List.of(certa, certa), true), "instrumento cego");
    }
}

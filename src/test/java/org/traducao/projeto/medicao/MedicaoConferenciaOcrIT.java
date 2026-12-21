package org.traducao.projeto.medicao;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.traducao.projeto.legendasOcr.application.ConferenteDeTexto;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta;
import org.traducao.projeto.legendasOcr.domain.Conserto;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;
import org.traducao.projeto.legendasOcr.domain.TextoConferido;
import org.traducao.projeto.legendasOcr.domain.TextoLido;
import org.traducao.projeto.legendasOcr.infrastructure.DicionarioInglesHunspell;
import org.traducao.projeto.legendasOcr.infrastructure.NomesDaObraLore;
import org.traducao.projeto.legendasOcr.infrastructure.pgs.LeitorPgs;
import org.traducao.projeto.legendasOcr.infrastructure.vobsub.LeitorVobSub;
import org.traducao.projeto.legendasOcr.infrastructure.windows.OcrWindows;
import org.traducao.projeto.lore.LoreDeTeste;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: mede, em duas faixas reais inteiras, uma de Blu-ray e uma de DVD, quantas
 * leituras erradas passam sem aviso, quantas falas Paulo teria de olhar e se algum conserto automático
 * estragou texto.
 *
 * <p>INVARIANTES DO DOMÍNIO: no Blu-ray os limites foram escritos antes da regra: até
 * {@value #SEM_AVISO_MAXIMO} falas erradas sem aviso, até 20% de falas com aviso e nenhum conserto que
 * afaste o texto do esperado. No DVD, {@value #SEM_AVISO_NO_DVD} é o que a regra alcança depois que cada
 * imagem passou a ser lida duas vezes (eram 9 antes); o número existe para não piorar. O disco escreve "Vár" e a lore ensina
 * "Var"; com a lore, as duas grafias valem. A regra foi acertada nestas duas faixas, então os números
 * daqui não são taxa geral: quem dá essa taxa é outra obra, medida depois de a regra parar de mudar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem a pasta, sem as correções ou sem o OCR, o teste é pulado
 * dizendo NAO VERIFICADO. A saída traz números e o número da fala, nunca a fala.
 */
@EnabledIfSystemProperty(named = "kronos.medicao", matches = "true")
class MedicaoConferenciaOcrIT {

    private static final int SEM_AVISO_MAXIMO = 14;
    private static final int SEM_AVISO_NO_DVD = 6;
    private static final double AVISOS_MAXIMO = 0.20;
    private static final String OBRA = "macross_delta_filme1";
    private static final String OBRA_DO_DVD = "gall_force_espacial";

    @Test
    @DisplayName("Blu-ray: erro sem aviso, falas a olhar e conserto que estraga")
    void contraOTextoConferido() throws Exception {
        Path pasta = Path.of(System.getProperty("kronos.ocr.referencia", "referencia-ausente"));
        Assumptions.assumeTrue(Files.isRegularFile(pasta.resolve("eng.sup"))
                && Files.isRegularFile(pasta.resolve("correcoes_do_gabarito.tsv")),
            "NAO VERIFICADO: sem eng.sup ou sem correcoes_do_gabarito.tsv em " + pasta
                + " (use -Dkronos.ocr.referencia)");
        Optional<String> motivo = new OcrWindows().motivoIndisponivel();
        Assumptions.assumeTrue(motivo.isEmpty(), "NAO VERIFICADO: " + motivo.orElse(""));

        List<ImagemLegenda> imagens = new ArrayList<>();
        new LeitorPgs().ler(pasta.resolve("eng.sup"), imagens::add);
        imagens.sort(Comparator.comparingLong(ImagemLegenda::inicioMs).thenComparingInt(ImagemLegenda::y));
        List<String> esperados = MedicaoOcrWindowsIT.textosDoSrt(pasta.resolve("eng.srt"));
        MedicaoOcrWindowsIT.corrigir(esperados, pasta.resolve("correcoes_do_gabarito.tsv"));
        List<TextoLido> lidos = MedicaoOcrWindowsIT.ler(imagens);
        assertEquals(esperados.size(), lidos.size());

        GerenciadorContexto lore = new GerenciadorContexto(List.of(LoreDeTeste.obra(OBRA)));
        List<String> comGrafiaDaLore = esperados.stream().map(texto -> texto.replace("Vár", "Var")).toList();
        ConferenteDeTexto comLore = new ConferenteDeTexto(new DicionarioInglesHunspell(), new NomesDaObraLore(lore));
        ConferenteDeTexto semObra = new ConferenteDeTexto(new DicionarioInglesHunspell(), obra -> Set.of());
        assertEquals(ConferenciaDeTinta.NOS_DOIS_SENTIDOS,
            medir("com a lore", comLore, OBRA, lidos, esperados, comGrafiaDaLore, SEM_AVISO_MAXIMO));
        medir("sem obra", semObra, OBRA, lidos, esperados, esperados, SEM_AVISO_MAXIMO);
    }

    @Test
    @DisplayName("DVD: os mesmos tres numeros, com a letra pequena que encosta uma na outra")
    void dvdContraOTextoConferido() throws Exception {
        Path pasta = Path.of(System.getProperty("kronos.ocr.referencia.dvd", "referencia-ausente"));
        Assumptions.assumeTrue(Files.isRegularFile(pasta.resolve("gf1.idx"))
                && Files.isRegularFile(pasta.resolve("gf1_texto.tsv")),
            "NAO VERIFICADO: sem gf1.idx ou sem gf1_texto.tsv em " + pasta + " (use -Dkronos.ocr.referencia.dvd)");
        Optional<String> motivo = new OcrWindows().motivoIndisponivel();
        Assumptions.assumeTrue(motivo.isEmpty(), "NAO VERIFICADO: " + motivo.orElse(""));

        List<ImagemLegenda> imagens = new ArrayList<>();
        new LeitorVobSub().ler(pasta.resolve("gf1.idx"), imagens::add);
        List<String> esperados = new ArrayList<>();
        for (String linha : Files.readAllLines(pasta.resolve("gf1_texto.tsv"))) {
            String[] partes = linha.split("\t", 2);
            esperados.add(partes[1]);
            assertEquals(esperados.size(), Integer.parseInt(partes[0]), "texto conferido fora de ordem");
        }
        assertTrue(esperados.size() > 500, "NAO VERIFICADO: referencia pequena demais");
        assertEquals(esperados.size(), imagens.size());

        GerenciadorContexto lore = new GerenciadorContexto(List.of(LoreDeTeste.obra(OBRA_DO_DVD)));
        medir("do DVD", new ConferenteDeTexto(new DicionarioInglesHunspell(), new NomesDaObraLore(lore)),
            OBRA_DO_DVD, MedicaoOcrWindowsIT.ler(imagens), esperados, esperados, SEM_AVISO_NO_DVD);
    }

    private static ConferenciaDeTinta medir(String nome, ConferenteDeTexto conferente, String obra,
                                            List<TextoLido> lidos, List<String> esperados,
                                            List<String> tambemServe, int semAvisoMaximo) throws InterruptedException {
        long antes = System.nanoTime();
        ConferenteDeTexto.Conferencia conferencia = conferente.conferir(lidos, obra);
        long ms = (System.nanoTime() - antes) / 1_000_000;
        assertEquals(lidos.size(), conferencia.falas().size());
        conferirPlacar();
        Placar placar = contar(conferencia.falas(), esperados, tambemServe);
        double fracao = (double) placar.comAviso() / lidos.size();
        System.out.printf("CONFERENCIA %s: %d falas, %d erradas do OCR, consertos %s, %d erradas depois, "
                + "%d com aviso (%.1f%%) %s, sem aviso %s, estragadas %s, tinta %s, %d nomes aceitos, %d ms%n",
            nome, lidos.size(), placar.errosDoOcr(), placar.porConserto(), placar.errosQueFicaram(),
            placar.comAviso(), 100 * fracao, placar.porMotivo(), placar.semAviso(), placar.estragadas(),
            conferencia.tinta(), conferencia.nomesAceitos().size(), ms);

        assertTrue(placar.errosDoOcr() > semAvisoMaximo, "NAO VERIFICADO: leitura sem erro nao mede aviso");
        assertEquals(List.of(), placar.estragadas(), "conserto que afastou o texto do esperado");
        assertTrue(placar.semAviso().size() <= semAvisoMaximo, "erradas sem aviso: " + placar.semAviso());
        assertTrue(fracao <= AVISOS_MAXIMO, "falas com aviso: " + fracao);
        return conferencia.tinta();
    }

    /** Caso-controle: o placar precisa acusar o defeito plantado e calar na fala certa. */
    private static void conferirPlacar() {
        ImagemLegenda imagem = new ImagemLegenda(0, 1000, 0, 0, 1920, 1080,
            new BitmapCinza(1, 1, new byte[] {0}), ProblemaImagem.NENHUM);
        Placar plantado = contar(List.of(
                fala(imagem, "It is", "It is", Set.of(), Set.of()),
                fala(imagem, "It ls", "It is!", Set.of(Conserto.I_OU_L), Set.of()),
                fala(imagem, "lt is", "It is", Set.of(Conserto.I_OU_L), Set.of()),
                fala(imagem, "It xs", "It xs", Set.of(), Set.of(Duvida.PALAVRA))),
            List.of("It is", "It is", "It is", "It is"), List.of("It is", "It is", "It is", "It is"));
        assertEquals(new Placar(3, 2, 1, List.of(2), List.of(2),
                Map.of(Duvida.PALAVRA, 1), Map.of(Conserto.I_OU_L, 2)), plantado,
            "instrumento cego: o placar nao acusou o defeito plantado");
    }

    private static TextoConferido fala(ImagemLegenda imagem, String lido, String texto,
                                       Set<Conserto> consertos, Set<Duvida> duvidas) {
        return new TextoConferido(new TextoLido(imagem, lido, false), texto, consertos, duvidas);
    }

    private record Placar(int errosDoOcr, int errosQueFicaram, int comAviso, List<Integer> semAviso,
                          List<Integer> estragadas, Map<Duvida, Integer> porMotivo,
                          Map<Conserto, Integer> porConserto) {
    }

    private static Placar contar(List<TextoConferido> falas, List<String> esperados, List<String> tambemServe) {
        int errosDoOcr = 0;
        int errosQueFicaram = 0;
        int comAviso = 0;
        List<Integer> semAviso = new ArrayList<>();
        List<Integer> estragadas = new ArrayList<>();
        Map<Duvida, Integer> porMotivo = new EnumMap<>(Duvida.class);
        Map<Conserto, Integer> porConserto = new EnumMap<>(Conserto.class);
        for (int i = 0; i < falas.size(); i++) {
            TextoConferido fala = falas.get(i);
            int depois = erro(fala.texto(), esperados.get(i), tambemServe.get(i));
            errosDoOcr += erro(fala.lido().texto(), esperados.get(i), tambemServe.get(i)) > 0 ? 1 : 0;
            errosQueFicaram += depois > 0 ? 1 : 0;
            comAviso += fala.duvidas().isEmpty() ? 0 : 1;
            if (depois > 0 && fala.duvidas().isEmpty()) {
                semAviso.add(i + 1);
            }
            if (!fala.consertos().isEmpty()
                && depois >= erro(fala.lido().texto(), tambemServe.get(i), tambemServe.get(i))) {
                estragadas.add(i + 1);
            }
            fala.duvidas().forEach(duvida -> porMotivo.merge(duvida, 1, Integer::sum));
            fala.consertos().forEach(conserto -> porConserto.merge(conserto, 1, Integer::sum));
        }
        return new Placar(errosDoOcr, errosQueFicaram, comAviso, semAviso, estragadas, porMotivo, porConserto);
    }

    private static int erro(String texto, String esperado, String tambemServe) {
        String linha = MedicaoOcrWindowsIT.emUmaLinha(texto);
        return Math.min(MedicaoOcrWindowsIT.distancia(linha, esperado),
            MedicaoOcrWindowsIT.distancia(linha, tambemServe));
    }
}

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
 * PROPÓSITO DE NEGÓCIO: mede, numa faixa real inteira, quantas leituras erradas passam sem aviso,
 * quantas falas Paulo teria de olhar e se algum conserto automático estragou texto.
 *
 * <p>INVARIANTES DO DOMÍNIO: os limites foram escritos antes da regra: até {@value #SEM_AVISO_MAXIMO}
 * falas erradas sem aviso, até 20% de falas com aviso e nenhum conserto que afaste o texto do esperado.
 * O disco escreve "Vár" e a lore ensina "Var"; com a lore, as duas grafias valem. A regra foi acertada
 * nesta mesma faixa, então o número daqui não é taxa geral: quem dá essa taxa é outra obra, medida
 * depois de a regra parar de mudar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem a pasta, sem as correções ou sem o OCR, o teste é pulado
 * dizendo NAO VERIFICADO. A saída traz números e o número da fala, nunca a fala.
 */
@EnabledIfSystemProperty(named = "kronos.medicao", matches = "true")
class MedicaoConferenciaOcrIT {

    private static final int SEM_AVISO_MAXIMO = 14;
    private static final double AVISOS_MAXIMO = 0.20;
    private static final String OBRA = "macross_delta_filme1";

    @Test
    @DisplayName("faixa real: erro sem aviso, falas a olhar e conserto que estraga")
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
        medir("com a lore", new ConferenteDeTexto(new DicionarioInglesHunspell(), new NomesDaObraLore(lore)),
            lidos, esperados, comGrafiaDaLore);
        medir("sem obra", new ConferenteDeTexto(new DicionarioInglesHunspell(), obra -> Set.of()),
            lidos, esperados, esperados);
    }

    private static void medir(String nome, ConferenteDeTexto conferente, List<TextoLido> lidos,
                              List<String> esperados, List<String> tambemServe) throws InterruptedException {
        long antes = System.nanoTime();
        ConferenteDeTexto.Conferencia conferencia = conferente.conferir(lidos, OBRA);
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

        assertTrue(placar.errosDoOcr() > SEM_AVISO_MAXIMO, "NAO VERIFICADO: leitura sem erro nao mede aviso");
        assertEquals(ConferenciaDeTinta.NOS_DOIS_SENTIDOS, conferencia.tinta());
        assertEquals(List.of(), placar.estragadas(), "conserto que afastou o texto do esperado");
        assertTrue(placar.semAviso().size() <= SEM_AVISO_MAXIMO, "erradas sem aviso: " + placar.semAviso());
        assertTrue(fracao <= AVISOS_MAXIMO, "falas com aviso: " + fracao);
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

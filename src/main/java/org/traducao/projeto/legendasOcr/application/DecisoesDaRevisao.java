package org.traducao.projeto.legendasOcr.application;

import org.traducao.projeto.legenda.domain.LegendaDeOcrPendente;
import org.traducao.projeto.legendasOcr.application.LegendaEscrita.Fala;
import org.traducao.projeto.legendasOcr.application.RevisarLegendaUseCase.Decisao;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.Correcao;
import org.traducao.projeto.legendasOcr.domain.LegendaMudouException;
import org.traducao.projeto.legendasOcr.domain.TempoDaLegenda;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: o que a pessoa decidiu numa revisão, conferido com a legenda que está na pasta e pronto
 * para guardar e para aplicar.
 *
 * <p>INVARIANTES DO DOMÍNIO: a decisão é do desenho: vale para todas as falas da legenda com o mesmo desenho,
 * como valeria ao converter de novo. O fim corrigido vale só para a fala que entra naquele instante. Fala cujo
 * desenho não foi achado é corrigida na legenda e não é guardada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: decisão sobre fala que não está na legenda, ou com outro desenho, lança
 * {@link LegendaMudouException}. Texto vazio, fim antes do começo e decisões que se contradizem lançam
 * {@code ConversaoOcrException}. Nada foi gravado até aí.
 */
final class DecisoesDaRevisao {

    /** Mais que um dia é erro de digitação. */
    private static final long LIMITE_MS = 24 * 3_600_000L;

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda depois das decisões, com a conta do que mudou.
     *
     * <p>INVARIANTES DO DOMÍNIO: conta falas da legenda, inclusive as que só mudaram por terem o mesmo desenho.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     */
    record Aplicadas(LegendaEscrita legenda, int textoMudado, int confirmadas, int tempoCorrigido, int naoEramFala) {

        int revisadas() {
            return textoMudado + confirmadas + naoEramFala;
        }
    }

    private final LegendaEscrita legenda;
    private final List<Optional<String>> desenhos;
    private final Map<String, Correcao> porDesenho = new HashMap<>();
    private final Map<Integer, Correcao> semDesenho = new HashMap<>();

    /**
     * PROPÓSITO DE NEGÓCIO: confere cada decisão antes de qualquer gravação.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     *
     * @param desenhos a impressão do desenho de cada fala da legenda, ou vazio quando não foi achado
     */
    DecisoesDaRevisao(LegendaEscrita legenda, List<Optional<String>> desenhos, List<Decisao> decisoes) {
        this.legenda = legenda;
        this.desenhos = desenhos;
        Map<Integer, Correcao> porFala = new HashMap<>();
        Map<String, Integer> primeiraDoDesenho = new HashMap<>();
        for (Decisao decisao : decisoes) {
            int lugar = decisao.numero() - 1;
            exigirMesmaFala(decisao, lugar);
            Correcao correcao = correcao(decisao);
            if (porFala.putIfAbsent(lugar, correcao) != null) {
                throw recusa("A fala " + decisao.numero() + " veio com duas decisões. Abra de novo");
            }
            if (desenhos.get(lugar).isEmpty()) {
                semDesenho.put(lugar, correcao);
                continue;
            }
            String desenho = desenhos.get(lugar).get();
            int primeira = primeiraDoDesenho.computeIfAbsent(desenho, _ -> lugar);
            if (!porFala.get(primeira).texto().equals(correcao.texto())) {
                throw recusa("As falas " + (primeira + 1) + " e " + decisao.numero()
                    + " têm a mesma imagem e ficaram diferentes. Deixe as duas iguais");
            }
            porDesenho.merge(desenho, correcao, Correcao::com);
        }
    }

    private void exigirMesmaFala(Decisao decisao, int lugar) {
        if (lugar < 0 || lugar >= legenda.falas().size()
            || legenda.falas().get(lugar).inicio() * 10 != decisao.inicioMs()
            || !desenhos.get(lugar).equals(Optional.ofNullable(decisao.imagem()))) {
            throw new LegendaMudouException();
        }
    }

    private static Correcao correcao(Decisao decisao) {
        if (decisao.naoEhFala()) {
            return new Correcao("", true, Map.of());
        }
        String texto = LegendaEscrita.limpo(decisao.texto() == null ? "" : decisao.texto());
        if (texto.isEmpty() || texto.contains(LegendaDeOcrPendente.FALA_NAO_LIDA)) {
            throw recusa("A fala " + decisao.numero() + " está sem texto. Escreva o que a imagem diz ou marque que "
                + "não é fala");
        }
        if (decisao.fimMs() == null) {
            return new Correcao(texto, false, Map.of());
        }
        long fim = TempoDaLegenda.centesimos(decisao.fimMs()) * 10;
        if (fim <= decisao.inicioMs() || fim > LIMITE_MS) {
            throw recusa("O fim da fala " + decisao.numero() + " tem de vir depois do começo dela, "
                + TempoDaLegenda.escrever(decisao.inicioMs() / 10));
        }
        return new Correcao(texto, false, Map.of(decisao.inicioMs(), fim));
    }

    private static ConversaoOcrException recusa(String motivo) {
        return new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO, motivo);
    }

    /** As decisões que valem para uma próxima conversão. */
    Map<String, Correcao> paraGuardar() {
        return Map.copyOf(porDesenho);
    }

    /** Quantas falas foram decididas sem que se achasse o desenho delas. */
    int semDesenho() {
        return semDesenho.size();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda com as decisões, como a conversão a escreveria com elas já guardadas.
     *
     * <p>INVARIANTES DO DOMÍNIO: junta cada decisão com a que já existia para o mesmo desenho, do mesmo jeito
     * que o arquivo de correções junta. As outras falas saem como estavam.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se não sobrar fala nenhuma, lança com {@code SEM_FALA}.
     */
    Aplicadas aplicar(Map<String, Correcao> guardadas) {
        Map<String, Correcao> juntas = new HashMap<>(guardadas);
        juntas.keySet().retainAll(porDesenho.keySet());
        porDesenho.forEach((desenho, nova) -> juntas.merge(desenho, nova, Correcao::com));
        List<Fala> falas = new ArrayList<>();
        int textoMudado = 0;
        int confirmadas = 0;
        int tempoCorrigido = 0;
        int naoEramFala = 0;
        for (int lugar = 0; lugar < legenda.falas().size(); lugar++) {
            Fala antes = legenda.falas().get(lugar);
            Correcao correcao = desenhos.get(lugar).map(juntas::get).orElse(semDesenho.get(lugar));
            if (correcao == null) {
                falas.add(antes);
            } else if (correcao.naoEhFala()) {
                naoEramFala++;
            } else {
                Fala depois = antes.com(correcao);
                falas.add(depois);
                textoMudado += depois.texto().equals(antes.texto()) ? 0 : 1;
                confirmadas += depois.texto().equals(antes.texto()) ? 1 : 0;
                tempoCorrigido += depois.fim() == antes.fim() ? 0 : 1;
            }
        }
        if (falas.isEmpty()) {
            throw new ConversaoOcrException(CausaFalha.SEM_FALA,
                "Todas as falas foram marcadas como \"não é fala\", e a legenda ficaria vazia");
        }
        return new Aplicadas(legenda.com(falas), textoMudado, confirmadas, tempoCorrigido, naoEramFala);
    }
}

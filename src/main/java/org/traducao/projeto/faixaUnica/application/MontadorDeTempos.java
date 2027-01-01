package org.traducao.projeto.faixaUnica.application;

import org.traducao.projeto.faixaUnica.domain.FalaNoTempo;
import org.traducao.projeto.faixaUnica.domain.FatiaDaFaixa;
import org.traducao.projeto.faixaUnica.domain.PapelDaFala;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * PROPÓSITO DE NEGÓCIO: transforma textos que aparecem juntos numa fila de legendas, uma de cada vez. Quando duas pessoas
 * falam ao mesmo tempo, a legenda daquele momento traz as duas falas.
 *
 * <p>INVARIANTES DO DOMÍNIO: duas legendas nunca se cruzam e nenhum texto some. A tela lê, de cima para baixo, placas,
 * falas e música.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia dá faixa vazia.
 */
public class MontadorDeTempos {

    private static final long INTERVALO_DO_MESMO_TEXTO_MS = 120;
    private static final long PISCA_MS = 100;
    private static final int LARGURA_DAS_PLACAS = 60;
    private static final int FAIXA_DE_ALTURA = 50;
    private static final String ENTRE_PLACAS = " \u2022 ";

    /**
     * PROPÓSITO DE NEGÓCIO: monta a faixa.
     * <p>INVARIANTES DO DOMÍNIO: a saída está em ordem de tempo e não tem duas legendas encostadas com o mesmo texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public List<FatiaDaFaixa> montar(List<FalaNoTempo> falas) {
        List<Momento> momentos = semPiscar(momentos(semRepeticao(falas)));
        List<FatiaDaFaixa> faixa = new ArrayList<>();
        for (Momento m : momentos) {
            String texto = escrever(m.falas);
            FatiaDaFaixa ultima = faixa.isEmpty() ? null : faixa.getLast();
            if (ultima != null && ultima.fimMs() == m.inicio && ultima.texto().equals(texto)) {
                faixa.set(faixa.size() - 1, new FatiaDaFaixa(ultima.inicioMs(), m.fim, texto));
            } else {
                faixa.add(new FatiaDaFaixa(m.inicio, m.fim, texto));
            }
        }
        return faixa;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: junta as camadas e os quadros do mesmo texto.
     * <p>INVARIANTES DO DOMÍNIO: o lugar e o papel são os da primeira aparição, para o texto não trocar de ordem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: textos diferentes, ainda que parecidos, não se juntam.
     */
    private static List<FalaNoTempo> semRepeticao(List<FalaNoTempo> falas) {
        List<FalaNoTempo> emOrdem = new ArrayList<>(falas);
        emOrdem.sort(Comparator.comparingLong(FalaNoTempo::inicioMs));
        List<FalaNoTempo> saida = new ArrayList<>();
        Map<String, Integer> ultimaCom = new HashMap<>();
        for (FalaNoTempo f : emOrdem) {
            Integer onde = ultimaCom.get(f.texto());
            FalaNoTempo antes = onde == null ? null : saida.get(onde);
            if (antes != null && f.inicioMs() - antes.fimMs() <= INTERVALO_DO_MESMO_TEXTO_MS) {
                saida.set(onde, antes.noTempo(antes.inicioMs(), Math.max(antes.fimMs(), f.fimMs())));
            } else {
                ultimaCom.put(f.texto(), saida.size());
                saida.add(f);
            }
        }
        return saida;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: corta o tempo em cada entrada e saída de texto.
     * <p>INVARIANTES DO DOMÍNIO: dentro de um momento, o que está na tela não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: intervalo sem texto não vira momento.
     */
    private static List<Momento> momentos(List<FalaNoTempo> falas) {
        TreeSet<Long> cortes = new TreeSet<>();
        for (FalaNoTempo f : falas) {
            cortes.add(f.inicioMs());
            cortes.add(f.fimMs());
        }
        List<Momento> saida = new ArrayList<>();
        List<FalaNoTempo> naTela = new ArrayList<>();
        int proxima = 0;
        Long inicio = null;
        for (long corte : cortes) {
            if (inicio != null && !naTela.isEmpty()) {
                saida.add(new Momento(inicio, corte, List.copyOf(naTela)));
            }
            naTela.removeIf(f -> f.fimMs() <= corte);
            while (proxima < falas.size() && falas.get(proxima).inicioMs() == corte) {
                naTela.add(falas.get(proxima++));
            }
            inicio = corte;
        }
        return saida;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira os momentos curtos demais para ler, que só fariam a tela piscar.
     * <p>INVARIANTES DO DOMÍNIO: o tempo passa a um vizinho encostado que já mostra o mesmo texto; sem vizinho assim, o
     * momento fica como está.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static List<Momento> semPiscar(List<Momento> momentos) {
        List<Momento> saida = new ArrayList<>();
        for (int i = 0; i < momentos.size(); i++) {
            Momento m = momentos.get(i);
            Momento antes = !saida.isEmpty() && saida.getLast().fim == m.inicio ? saida.getLast() : null;
            Momento depois = i + 1 < momentos.size() && momentos.get(i + 1).inicio == m.fim ? momentos.get(i + 1) : null;
            if (m.fim - m.inicio >= PISCA_MS) {
                saida.add(m);
            } else if (antes != null && m.cabeEm(antes.falas)) {
                saida.set(saida.size() - 1, new Momento(antes.inicio, m.fim, antes.falas));
            } else if (depois != null && m.cabeEm(antes == null ? depois.falas : juntas(antes.falas, depois.falas))) {
                momentos.set(i + 1, new Momento(m.inicio, depois.fim, depois.falas));
            } else {
                saida.add(m);
            }
        }
        return saida;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas de dois momentos vizinhos.
     * <p>INVARIANTES DO DOMÍNIO: não altera as listas recebidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private static List<FalaNoTempo> juntas(List<FalaNoTempo> a, List<FalaNoTempo> b) {
        List<FalaNoTempo> todas = new ArrayList<>(a);
        todas.addAll(b);
        return todas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto de um momento, na ordem da tela.
     * <p>INVARIANTES DO DOMÍNIO: entre falas, quem começou antes fica em cima.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private static String escrever(List<FalaNoTempo> falas) {
        List<String> partes = new ArrayList<>();
        List<String> placas = falas.stream().filter(f -> f.papel() == PapelDaFala.PLACA)
            .sorted(Comparator.comparingInt((FalaNoTempo f) -> f.altura() / FAIXA_DE_ALTURA)
                .thenComparingInt(FalaNoTempo::lado)).map(FalaNoTempo::texto).toList();
        if (placas.size() == 1) {
            partes.add(placas.getFirst());
        } else if (!placas.isEmpty()) {
            partes.add(numaLinha(placas));
        }
        falas.stream().filter(f -> f.papel() != PapelDaFala.PLACA)
            .sorted(Comparator.comparing(FalaNoTempo::papel).thenComparingLong(FalaNoTempo::inicioMs)
                .thenComparingInt(FalaNoTempo::altura)).map(FalaNoTempo::texto).forEach(partes::add);
        return String.join("\\N", partes);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: várias placas numa linha, para não cobrir a imagem.
     * <p>INVARIANTES DO DOMÍNIO: a quebra, quando a linha fica comprida, cai entre duas placas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: placa mais comprida que a linha fica inteira.
     */
    private static String numaLinha(List<String> placas) {
        StringBuilder saida = new StringBuilder();
        int naLinha = 0;
        for (String placa : placas) {
            String texto = placa.replace("\\N", " ");
            if (naLinha > 0 && naLinha + ENTRE_PLACAS.length() + texto.length() > LARGURA_DAS_PLACAS) {
                saida.append("\\N");
                naLinha = 0;
            } else if (naLinha > 0) {
                saida.append(ENTRE_PLACAS);
                naLinha += ENTRE_PLACAS.length();
            }
            saida.append(texto);
            naLinha += texto.length();
        }
        return saida.toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um intervalo em que a tela não muda.
     * <p>INVARIANTES DO DOMÍNIO: tem ao menos uma fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida; só é criado aqui.
     */
    private record Momento(long inicio, long fim, List<FalaNoTempo> falas) {

        /**
         * PROPÓSITO DE NEGÓCIO: se tudo o que este momento mostra também se lê nas outras falas.
         * <p>INVARIANTES DO DOMÍNIO: um texto escrito aos poucos cabe no texto mais completo que vem depois.
         * <p>COMPORTAMENTO EM CASO DE FALHA: falta de um texto só já devolve {@code false}.
         */
        private boolean cabeEm(List<FalaNoTempo> outras) {
            return falas.stream().allMatch(f -> outras.stream().anyMatch(o -> o.texto().contains(f.texto())));
        }
    }
}

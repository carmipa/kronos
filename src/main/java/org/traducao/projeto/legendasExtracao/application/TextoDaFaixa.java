package org.traducao.projeto.legendasExtracao.application;

import org.traducao.projeto.legendasExtracao.application.strategy.ExtratorStrategy;
import org.traducao.projeto.legendasExtracao.application.strategy.FaixaDeLetreiro;
import org.traducao.projeto.legendasExtracao.domain.FaixaLegenda;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: as frases da extração sobre as faixas do vídeo: qual saiu, o que conferir nela e o
 * que o vídeo tem quando falta o formato pedido. Sem elas, a faixa em francês saía com o mesmo [OK] da inglesa.
 *
 * <p>INVARIANTES DO DOMÍNIO: só descreve a escolha, nunca a muda. O formato de cada faixa é o que as próprias
 * estratégias reconhecem, para a frase não mandar escolher um formato que a extração não acha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: formato que nenhuma estratégia reconhece sai com o nome do codec; nunca lança.
 */
final class TextoDaFaixa {

    private final List<ExtratorStrategy> strategies;

    TextoDaFaixa(List<ExtratorStrategy> strategies) {
        this.strategies = strategies;
    }

    /** Idioma, nome entre aspas (se houver) e número da faixa: {@code inglês, "Full Subtitles", faixa 3}. */
    String descrever(FaixaLegenda faixa) {
        return faixa.idiomaPorExtenso() + nome(faixa, ", ") + ", faixa " + faixa.id();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a pessoa precisa conferir na faixa que saiu, de onde a tradução vai partir.
     *
     * <p>INVARIANTES DO DOMÍNIO: a completa em inglês não gera aviso. Saindo outra língua, diz por que não foi
     * a inglesa: ela só tem placas e músicas, ou está em outro formato.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada a conferir é {@link Optional#empty()}; nunca lança.
     */
    Optional<String> aviso(FaixaLegenda escolhida, List<FaixaLegenda> todas, FormatoLegenda formato) {
        if (FaixaDeLetreiro.reconhece(escolhida)) {
            return Optional.of("a faixa que saiu se diz só de placas, músicas ou comentário; confira se o diálogo está nela.");
        }
        if (escolhida.ehIngles()) {
            return Optional.empty();
        }
        if (escolhida.semIdioma()) {
            return Optional.of("a faixa que saiu não informa o idioma; confira se ela está em inglês.");
        }
        return Optional.of("não há legenda completa em inglês em " + formato.name() + "; saiu a faixa em "
            + escolhida.idiomaPorExtenso() + nome(escolhida, " ") + "." + porQueNaoAInglesa(todas, formato));
    }

    private String porQueNaoAInglesa(List<FaixaLegenda> todas, FormatoLegenda formato) {
        for (FaixaLegenda faixa : todas) {
            if (faixa.ehIngles() && !FaixaDeLetreiro.reconhece(faixa)) {
                return " Há uma em inglês em " + formatoDe(faixa) + ".";
            }
        }
        for (FaixaLegenda faixa : todas) {
            if (faixa.ehIngles() && formatoDe(faixa).equals(formato.name())) {
                return " A inglesa" + nome(faixa, " ") + " tem só placas, músicas ou comentário.";
            }
        }
        return "";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz o que o vídeo tem quando falta o formato pedido, para a pessoa trocar o
     * formato em vez de procurar legenda queimada na imagem.
     *
     * <p>INVARIANTES DO DOMÍNIO: agrupa por formato, com os idiomas de cada um; só manda escolher outro
     * formato quando a extração grava algum deles.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: vídeo sem faixa nenhuma é dito assim; nunca lança.
     */
    String oQueOVideoTem(List<FaixaLegenda> faixas) {
        if (faixas.isEmpty()) {
            return "este vídeo não tem faixa de legenda.";
        }
        Map<String, List<FaixaLegenda>> porFormato =
            faixas.stream().collect(Collectors.groupingBy(this::formatoDe, LinkedHashMap::new, Collectors.toList()));
        List<String> partes = porFormato.entrySet().stream().map(e -> e.getValue().size()
            + (e.getValue().size() == 1 ? " faixa " : " faixas ") + e.getKey() + " ("
            + e.getValue().stream().map(FaixaLegenda::idiomaPorExtenso).distinct().collect(Collectors.joining(", "))
            + ")").toList();
        int ultima = partes.size() - 1;
        return "este vídeo tem " + (ultima == 0 ? "" : String.join(", ", partes.subList(0, ultima)) + " e ")
            + partes.get(ultima) + (faixas.stream().anyMatch(f -> formatoQueAExtracaoGrava(f).isPresent())
                ? ". Escolha outro formato." : ". A extração ainda não grava este formato.");
    }

    private String formatoDe(FaixaLegenda faixa) {
        return formatoQueAExtracaoGrava(faixa).map(FormatoLegenda::name).orElse(faixa.codec());
    }

    private Optional<FormatoLegenda> formatoQueAExtracaoGrava(FaixaLegenda faixa) {
        return Stream.of(FormatoLegenda.values()).filter(formato -> strategies.stream()
            .anyMatch(s -> s.suporta(formato) && s.selecionarMelhorFaixa(List.of(faixa)).isPresent())).findFirst();
    }

    private static String nome(FaixaLegenda faixa, String antes) {
        return faixa.nomeParaExibir().isEmpty() ? "" : antes + '"' + faixa.nomeParaExibir() + '"';
    }
}

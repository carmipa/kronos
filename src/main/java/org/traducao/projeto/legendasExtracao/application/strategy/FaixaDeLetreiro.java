package org.traducao.projeto.legendasExtracao.application.strategy;

import org.traducao.projeto.legendasExtracao.domain.FaixaLegenda;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: decide quais faixas do vídeo podem ser a legenda de origem, para que nenhum
 * formato entregue só as placas e músicas, o comentário do diretor ou outra língua quando o vídeo tem o
 * diálogo inteiro em inglês.
 *
 * <h2>Por que é uma classe só</h2>
 * Até 08/10/2026 o filtro existia apenas na estratégia ASS (consertada em 06/08 no Break Blade).
 * As estratégias SRT e PGS escolhiam "a primeira default/eng/por": um MKV com a faixa "Signs &
 * Songs" (default + forced) antes da "Full Subtitles" extraía só os letreiros, com status de
 * sucesso. Uma regra, um lugar.
 *
 * <ul>
 *   <li>INVARIANTES DO DOMÍNIO: decide pelo que a faixa DECLARA (marca {@code forced}, nome e idioma),
 *       nunca pelo tamanho ou pela posição. Ser completa vem antes do idioma: o diálogo em outra língua
 *       vale mais do que as placas em inglês. Se TODAS as candidatas forem reduzidas, elas voltam.</li>
 *   <li>COMPORTAMENTO EM CASO DE FALHA: nome nulo conta como vazio (a faixa continua candidata;
 *       excluir demais é o defeito pior aqui); lista vazia devolve lista vazia.</li>
 * </ul>
 */
public final class FaixaDeLetreiro {

    private static final Pattern COMENTARIO = Pattern.compile("comment|coment");
    private static final Pattern PLACAS_E_MUSICAS = Pattern.compile("sign|song|forced|letreiro|s&s");
    private static final Pattern DIALOGO_JUNTO =
        Pattern.compile("(full|complete)\\s+sub|(?<!no |non-|without |sem )di[aá]log");

    private FaixaDeLetreiro() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a faixa se declara sem o diálogo do episódio: placas, músicas,
     * forçada ou comentário.
     *
     * <p>INVARIANTES DO DOMÍNIO: "Full Signs &amp; Songs" é reduzida, porque o "full" fala das placas;
     * "Full Subtitles + Songs" e "Dialogue, Signs &amp; Songs" são completas com as músicas junto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: faixa sem nome e sem marca não é reduzida; nunca lança.
     */
    public static boolean reconhece(FaixaLegenda faixa) {
        String nome = faixa.nomeParaExibir().toLowerCase();
        return faixa.isForced() || COMENTARIO.matcher(nome).find()
            || PLACAS_E_MUSICAS.matcher(nome).find() && !DIALOGO_JUNTO.matcher(nome).find();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as faixas entre as quais cada formato escolhe a sua.
     *
     * <p>INVARIANTES DO DOMÍNIO: primeiro saem as reduzidas; entre as que ficam, havendo inglesa, só as
     * inglesas disputam. Nunca devolve vazio para lista com faixa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia devolve lista vazia; nunca lança.
     */
    static List<FaixaLegenda> queDisputam(List<FaixaLegenda> candidatas) {
        List<FaixaLegenda> completas = candidatas.stream().filter(f -> !reconhece(f)).toList();
        List<FaixaLegenda> restantes = completas.isEmpty() ? candidatas : completas;
        List<FaixaLegenda> inglesas = restantes.stream().filter(FaixaLegenda::ehIngles).toList();
        return inglesas.isEmpty() ? restantes : inglesas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a faixa que sai quando a legenda é imagem, a mesma escolha para a do Blu-ray (PGS) e
     * a do DVD (VobSub).
     *
     * <p>INVARIANTES DO DOMÍNIO: entre as que {@link #queDisputam}, a primeira marcada como padrão ou em
     * português ou inglês; sem nenhuma assim, a primeira.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia devolve {@link Optional#empty()}; nunca lança.
     */
    static Optional<FaixaLegenda> melhorImagem(List<FaixaLegenda> candidatas) {
        List<FaixaLegenda> disputam = queDisputam(candidatas);
        return disputam.stream()
            .filter(f -> f.isDefault() || "por".equalsIgnoreCase(f.idioma()) || "eng".equalsIgnoreCase(f.idioma()))
            .findFirst()
            .or(() -> disputam.stream().findFirst());
    }
}

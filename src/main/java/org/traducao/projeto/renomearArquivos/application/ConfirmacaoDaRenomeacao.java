package org.traducao.projeto.renomearArquivos.application;

import org.traducao.projeto.renomearArquivos.domain.OperacaoRenomeacao;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: escreve a pergunta que a tela faz antes de renomear, para a pessoa ver o que
 * vai mudar e perceber a tempo um campo Temporada esquecido em 1 ou um extra virando episódio.
 *
 * <p>INVARIANTES DO DOMÍNIO: no máximo cinco exemplos, e os duvidosos vêm primeiro; todo aviso diz
 * quantos arquivos atinge.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: função pura; sem troca para fazer não há pergunta.
 */
final class ConfirmacaoDaRenomeacao {

    private static final int EXEMPLOS = 5;

    private ConfirmacaoDaRenomeacao() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma troca do plano com o que o nome atual dizia.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code temporadaTrocada} só vem preenchida quando o nome tem uma
     * temporada diferente da pedida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro simples, sem falha própria.
     */
    record Troca(OperacaoRenomeacao.ItemRenomeado item, Integer temporadaTrocada, boolean numeroSolto) {
        /**
         * PROPÓSITO DE NEGÓCIO: separa as trocas que a pessoa precisa olhar.
         * INVARIANTES DO DOMÍNIO: temporada trocada ou número solto.
         * COMPORTAMENTO EM CASO DE FALHA: função pura.
         */
        private boolean duvidosa() {
            return temporadaTrocada != null || numeroSolto;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as frases de atenção do plano, usadas na pergunta e no console.
     *
     * <p>INVARIANTES DO DOMÍNIO: plano sem dúvida não gera frase nenhuma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve lista vazia quando não há o que avisar.
     */
    static List<String> avisos(List<Troca> trocas, int temporada) {
        List<String> avisos = new ArrayList<>();
        List<Integer> trocadas = trocas.stream().map(Troca::temporadaTrocada).filter(Objects::nonNull).toList();
        if (!trocadas.isEmpty()) {
            String noNome = trocadas.stream().distinct().sorted().map(ConfirmacaoDaRenomeacao::sigla)
                .collect(Collectors.joining(", "));
            avisos.add(arquivos(trocadas.size()) + (trocadas.size() == 1 ? " tem " : " têm ") + noNome
                + " no nome e " + (trocadas.size() == 1 ? "vai" : "vão") + " virar " + sigla(temporada)
                + ". Confira o campo Temporada.");
        }
        long soltos = trocas.stream().filter(Troca::numeroSolto).count();
        if (soltos > 0) {
            avisos.add(arquivos(soltos) + (soltos == 1 ? " tem" : " têm") + " só um número solto no nome, sem"
                + " \"- 01\", \"Ep 01\" ou \"S01E01\". Confira se é mesmo o episódio.");
        }
        return avisos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta a pergunta inteira: quantos arquivos, em que pasta, exemplos de
     * antes e depois, avisos e quantos ficam de fora.
     *
     * <p>INVARIANTES DO DOMÍNIO: o total da primeira linha é o do plano, não o dos exemplos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: plano sem troca devolve texto vazio, e a tela não pergunta.
     */
    static String pergunta(Path pasta, List<Troca> trocas, int temporada, int ficamDeFora) {
        if (trocas.isEmpty()) {
            return "";
        }
        List<String> blocos = new ArrayList<>();
        blocos.add("Renomear " + arquivos(trocas.size()) + " em " + pasta + "?");
        blocos.add(trocas.stream().sorted(Comparator.comparing(troca -> !troca.duvidosa())).limit(EXEMPLOS)
            .map(troca -> troca.item().nomeOriginal() + "\n  -> " + troca.item().nomeNovo())
            .collect(Collectors.joining("\n")));
        if (trocas.size() > EXEMPLOS) {
            blocos.add("... e mais " + (trocas.size() - EXEMPLOS) + ".");
        }
        avisos(trocas, temporada).forEach(aviso -> blocos.add("ATENÇÃO: " + aviso));
        if (ficamDeFora > 0) {
            blocos.add(arquivos(ficamDeFora) + (ficamDeFora == 1 ? " fica" : " ficam")
                + " com o nome de hoje. O relatório da tela diz o motivo.");
        }
        return String.join("\n\n", blocos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve a quantidade com a palavra no singular ou no plural.
     * INVARIANTES DO DOMÍNIO: só 1 fica no singular.
     * COMPORTAMENTO EM CASO DE FALHA: função pura.
     */
    private static String arquivos(long quantidade) {
        return quantidade + (quantidade == 1 ? " arquivo" : " arquivos");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve a temporada como aparece no nome do arquivo.
     * INVARIANTES DO DOMÍNIO: dois dígitos.
     * COMPORTAMENTO EM CASO DE FALHA: função pura.
     */
    private static String sigla(int temporada) {
        return String.format("S%02d", temporada);
    }
}

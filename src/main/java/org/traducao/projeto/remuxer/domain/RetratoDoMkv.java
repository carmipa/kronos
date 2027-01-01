package org.traducao.projeto.remuxer.domain;

import org.traducao.projeto.legenda.domain.FaixaUnicaPtBr;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * PROPÓSITO DE NEGÓCIO: o que há dentro de um MKV, para provar que a montagem não perdeu nada do vídeo original.
 *
 * <p>INVARIANTES DO DOMÍNIO: as trilhas ficam na ordem do arquivo. Fontes são comparadas pelo nome, porque o mkvmerge junta
 * duas cópias iguais numa só. Codec e idioma ficam de fora: o mkvmerge reescreve os identificadores antigos dos dois.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: carrega dados; a conferência devolve o motivo, sem lançar.
 */
public record RetratoDoMkv(List<Trilha> trilhas, Set<String> anexos, int capitulos) {

    /**
     * PROPÓSITO DE NEGÓCIO: uma trilha de vídeo, áudio ou legenda.
     * <p>INVARIANTES DO DOMÍNIO: nome ausente é texto vazio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda os dados.
     */
    public record Trilha(int id, String tipo, String nome, boolean emPortugues, boolean padrao) {

        /**
         * PROPÓSITO DE NEGÓCIO: separa a legenda das outras trilhas.
         * <p>INVARIANTES DO DOMÍNIO: vale o tipo que o mkvmerge informa.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        public boolean legenda() {
            return "subtitles".equals(tipo);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: reconhece a faixa pt_br_unica que já está no vídeo.
         * <p>INVARIANTES DO DOMÍNIO: só legenda, e pelo nome exato da faixa.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        public boolean faixaUnica() {
            return legenda() && nome.strip().equals(FaixaUnicaPtBr.NOME_DA_FAIXA);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: como a trilha aparece na mensagem para a pessoa.
         * <p>INVARIANTES DO DOMÍNIO: tipo e nome, que são o que a conferência compara.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        private String descricao() {
            String rotulo = switch (tipo) {
                case "video" -> "vídeo";
                case "audio" -> "áudio";
                case "subtitles" -> "legenda";
                default -> tipo;
            };
            return rotulo + (nome.isBlank() ? " sem nome" : " \"" + nome + "\"");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere o MKV montado com a faixa única contra o vídeo de origem.
     *
     * <p>INVARIANTES DO DOMÍNIO: entram só a faixa única e, na montagem completa, a legenda em português; a faixa única
     * antiga é a única trilha que pode sair. A faixa é uma só, é a primeira legenda da lista, está em português e não é a
     * padrão; a legenda completa que entrou é a padrão. Nenhuma fonte nem capítulo some.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve o primeiro problema, em português; vazio quer dizer que está tudo lá.
     */
    public Optional<String> problemaDe(RetratoDoMkv montado, boolean entrouLegendaCompleta) {
        List<String> esperadas = new ArrayList<>(trilhas.stream().filter(t -> !t.faixaUnica()).map(Trilha::descricao).toList());
        esperadas.add(new Trilha(0, "subtitles", FaixaUnicaPtBr.NOME_DA_FAIXA, true, false).descricao());
        if (entrouLegendaCompleta) {
            esperadas.add(new Trilha(0, "subtitles", FaixaUnicaPtBr.NOME_DA_LEGENDA_COMPLETA, true, true).descricao());
        }
        List<String> aMais = new ArrayList<>();
        for (Trilha trilha : montado.trilhas) {
            if (!esperadas.remove(trilha.descricao())) {
                aMais.add(trilha.descricao());
            }
        }
        if (!esperadas.isEmpty()) {
            return Optional.of("faltou no MKV montado: " + String.join(", ", esperadas));
        }
        if (!aMais.isEmpty()) {
            return Optional.of("entrou trilha que não devia no MKV montado: " + String.join(", ", aMais));
        }
        Set<String> fontesPerdidas = new TreeSet<>(anexos);
        fontesPerdidas.removeAll(montado.anexos);
        if (!fontesPerdidas.isEmpty()) {
            return Optional.of("o MKV montado perdeu arquivo anexo (fonte): " + String.join(", ", fontesPerdidas));
        }
        if (montado.capitulos < capitulos) {
            return Optional.of("o MKV montado ficou com " + montado.capitulos + " capítulos, e a origem tem " + capitulos);
        }
        if (entrouLegendaCompleta && montado.trilhas.stream().noneMatch(t -> t.legenda() && t.padrao() && t.emPortugues()
            && FaixaUnicaPtBr.NOME_DA_LEGENDA_COMPLETA.equals(t.nome()))) {
            return Optional.of("a legenda \"" + FaixaUnicaPtBr.NOME_DA_LEGENDA_COMPLETA + "\" tinha de ser a padrão");
        }
        Trilha primeira = montado.trilhas.stream().filter(Trilha::legenda).findFirst().orElseThrow();
        return primeira.faixaUnica() && primeira.emPortugues() && !primeira.padrao() ? Optional.empty()
            : Optional.of("a faixa " + FaixaUnicaPtBr.NOME_DA_FAIXA
                + " tinha de ser a primeira legenda, em português e sem ser a padrão; a primeira é " + primeira.descricao());
    }
}

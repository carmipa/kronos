package org.traducao.projeto.legendasOcr.infrastructure;

import org.traducao.projeto.legenda.domain.CarimboCabecalhoLegenda;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: deixa dentro da própria legenda a marca de que ela está como o programa gravou. É por
 * ela que uma nova conversão sabe se pode trocar o arquivo ou se alguém já trabalhou nele.
 *
 * <p>INVARIANTES DO DOMÍNIO: a marca é o SHA-256 do cabeçalho, sem a linha da marca, e de todas as linhas da
 * legenda. Mudar uma letra, um tempo ou um comentário desfaz a marca. Fim de linha, BOM e codificação ficam
 * de fora: um editor que só troca isso não mexeu em fala nenhuma, e a legenda continua podendo ser trocada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: legenda sem a marca, ou com mais de uma, não confere.
 */
final class AssinaturaDaLegenda {

    private static final String MARCA = CarimboCabecalhoLegenda.PREFIXO + "Conferência: ";

    private AssinaturaDaLegenda() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a legenda com a marca, pronta para gravar.
     *
     * <p>INVARIANTES DO DOMÍNIO: a marca entra no fim do carimbo que a legenda já tem; o resto não muda. A
     * mesma legenda ganha sempre a mesma marca.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link IllegalStateException} se o Java não tiver SHA-256, que é
     * obrigatório na plataforma.
     */
    static DocumentoLegenda assinar(DocumentoLegenda legenda) {
        List<String> carimbo = new ArrayList<>(linhas(legenda.cabecalho())
            .filter(linha -> linha.startsWith(CarimboCabecalhoLegenda.PREFIXO)).toList());
        String semMarca = CarimboCabecalhoLegenda.aplicar(legenda.cabecalho(), carimbo);
        carimbo.add(MARCA + impressao(semMarca, legenda.eventos()));
        return new DocumentoLegenda(CarimboCabecalhoLegenda.aplicar(semMarca, carimbo),
            legenda.eventos(), legenda.quebraDeLinha(), legenda.comBom());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a legenda lida do disco ainda é a que o programa gravou.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida devolve {@code false}.
     */
    static boolean confere(DocumentoLegenda legenda) {
        return linhas(legenda.cabecalho()).filter(linha -> linha.startsWith(MARCA)).toList()
            .equals(List.of(MARCA + impressao(legenda.cabecalho(), legenda.eventos())));
    }

    private static String impressao(String cabecalho, List<EventoLegenda> eventos) {
        try {
            MessageDigest resumo = MessageDigest.getInstance("SHA-256");
            Stream.concat(
                linhas(cabecalho).filter(linha -> !linha.startsWith(MARCA)),
                eventos.stream().map(AssinaturaDaLegenda::linha))
                .forEach(linha -> resumo.update((linha + "\n").getBytes(StandardCharsets.UTF_8)));
            return HexFormat.of().formatHex(resumo.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Stream<String> linhas(String cabecalho) {
        return Stream.of(cabecalho.split("\r\n|\n", -1));
    }

    private static String linha(EventoLegenda evento) {
        return evento.prefixo() + (evento.temTexto() ? evento.texto() : "");
    }
}

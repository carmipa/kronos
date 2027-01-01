package org.traducao.projeto.legenda.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: uma impressão digital do que a legenda mostra e quando mostra. A faixa única guarda a impressão
 * da legenda de que nasceu; se a legenda for corrigida depois, a impressão muda e a faixa velha não entra no vídeo.
 *
 * <p>INVARIANTES DO DOMÍNIO: só contam as falas exibidas, com o tempo e o texto. Cabeçalho, camada, ordem das linhas e
 * comentários não contam, porque o vídeo os reescreve ou descarta.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: legenda sem falas tem a impressão do vazio, igual para todas.
 */
public final class ImpressaoDasFalas {

    /**
     * PROPÓSITO DE NEGÓCIO: impede criar a classe, que só tem uma função.
     * <p>INVARIANTES DO DOMÍNIO: nunca há instância.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; ninguém o chama.
     */
    private ImpressaoDasFalas() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: calcula a impressão da legenda.
     * <p>INVARIANTES DO DOMÍNIO: 64 dígitos hexadecimais; a mesma legenda dá sempre a mesma impressão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem tempo legível entra com o prefixo inteiro no lugar do tempo, para uma
     * mudança nela também aparecer.
     */
    public static String de(DocumentoLegenda documento) {
        List<String> falas = documento.eventos().stream().filter(e -> e.isDialogo() && e.temTexto())
            .map(ImpressaoDasFalas::linha).sorted().toList();
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (String fala : falas) {
                sha.update(fala.getBytes(StandardCharsets.UTF_8));
                sha.update((byte) '\n');
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("toda instalação do Java tem SHA-256", e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala reduzida ao que se vê.
     * <p>INVARIANTES DO DOMÍNIO: espaço no começo e no fim não conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem tempo legível, usa o prefixo.
     */
    private static String linha(EventoLegenda e) {
        String tempo = JanelaDoEvento.de(e).map(j -> j.inicioMs() + "|" + j.fimMs()).orElse(e.prefixo());
        return tempo + "|" + e.texto().strip();
    }
}

package org.traducao.projeto.trocaTipoLegenda.infrastructure;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: separa a legenda antiga em português da antiga em japonês, russo, coreano ou chinês.
 * O leitor trata tudo o que não é UTF-8 como Windows-1252, e regravar uma legenda russa lida assim troca
 * todas as letras dela.
 *
 * <p>INVARIANTES DO DOMÍNIO: só há dúvida fora do UTF-8 e do UTF-16 com marca. No Windows-1252 de verdade a
 * letra acentuada vem no meio de letras comuns ("não"); nas outras, a palavra inteira é de bytes altos, ou há
 * byte que o Windows-1252 nem define. Não distingue o polonês e o tcheco antigos, que também misturam.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: só examina bytes; não lança.
 */
final class CodificacaoDaLegenda {

    /** Bytes sem letra no Windows-1252; o primeiro abre a vírgula e o ponto japoneses. */
    private static final Pattern BYTE_INDEFINIDO = Pattern.compile("[\\x81\\x8D\\x8F\\x90\\x9D]");
    private static final Pattern PALAVRA = Pattern.compile("[A-Za-z\\x80-\\xFF]+");
    private static final Pattern LETRA_COMUM = Pattern.compile("[A-Za-z]");
    private static final Pattern DUAS_ACENTUADAS = Pattern.compile("[\\xC0-\\xFF].*[\\xC0-\\xFF]");

    private CodificacaoDaLegenda() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se gravar esta legenda arrisca trocar as letras dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: palavras só de bytes altos em maior número que as misturadas são dúvida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    static boolean duvidosa(byte[] bytes) {
        String cru = new String(bytes, StandardCharsets.ISO_8859_1);
        if (cru.startsWith("\u00FF\u00FE") || cru.startsWith("\u00FE\u00FF") || ehUtf8(bytes)) {
            return false;
        }
        if (BYTE_INDEFINIDO.matcher(cru).find()) {
            return true;
        }
        int misturadas = 0;
        int soAltos = 0;
        Matcher palavra = PALAVRA.matcher(cru.replace("\\N", " "));
        while (palavra.find()) {
            if (LETRA_COMUM.matcher(palavra.group()).find()) {
                misturadas += palavra.group().chars().anyMatch(c -> c >= 0xC0) ? 1 : 0;
            } else if (DUAS_ACENTUADAS.matcher(palavra.group()).find()) {
                soAltos++;
            }
        }
        return soAltos > misturadas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece a legenda que já está na codificação certa.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma leitura estrita do leitor de legendas; texto sem acento passa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: byte inválido devolve {@code false}.
     */
    private static boolean ehUtf8(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }
}

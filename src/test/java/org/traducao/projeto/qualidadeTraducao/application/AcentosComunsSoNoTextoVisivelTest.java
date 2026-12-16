package org.traducao.projeto.qualidadeTraducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: a reposição dos acentos comuns, usada na tradução e nas revisões, mexe no texto que
 * aparece na tela e deixa como está o que fica dentro de {@code {...}}.
 *
 * <p>INVARIANTES DO DOMÍNIO: vale para as três regras do normalizador (lista de palavras, terminação "ção" e
 * "quê" no fim da pergunta). A palavra igual, fora da marcação, continua sendo corrigida.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada fala reprova sozinha, com o texto que saiu.
 */
class AcentosComunsSoNoTextoVisivelTest {

    private final NormalizadorAcentosComuns normalizador = new NormalizadorAcentosComuns();

    /**
     * PROPÓSITO DE NEGÓCIO: as três regras, com a mesma palavra dentro e fora da marcação.
     * <p>INVARIANTES DO DOMÍNIO: a palavra cortada por uma marca sai como sempre saiu, sem piorar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: bloco alterado, ou palavra visível sem acento, reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("os acentos comuns entram só no texto que aparece na tela")
    @CsvSource(delimiter = '|', textBlock = """
        {nao sei}nao sei                     | {nao sei}não sei
        {\\fnSera Nao}Voce vem?              | {\\fnSera Nao}Você vem?
        {\\rLegendas Nao}nao                 | {\\rLegendas Nao}não
        {traducao}A traducao {situacao}      | {traducao}A tradução {situacao}
        {Por que?}Por que?                   | {Por que?}Por quê?
        {o que?!}Por que{\\i0}?{por que?}    | {o que?!}Por quê{\\i0}?{por que?}
        n{\\i1}ao                            | n{\\i1}ao
        {\\i1}voce{\\i0}                     | {\\i1}você{\\i0}
        voce {sem fim                        | você {sem fim
        """)
    void acentosSoNoTextoVisivel(String fala, String esperada) {
        assertEquals(esperada, normalizador.normalizar(fala));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome da obra continua protegido na fala que também tem comentário.
     * <p>INVARIANTES DO DOMÍNIO: o nome visível e o do comentário ficam; a palavra comum é corrigida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome acentuado reprova.
     */
    @Test
    @DisplayName("o termo protegido da obra continua intacto ao lado de um comentário")
    void termoProtegidoContinuaIntacto() {
        assertEquals("{Hestia Familia, nao}A Hestia Familia não voltou à família.",
            normalizador.normalizar("{Hestia Familia, nao}A Hestia Familia nao voltou à familia.",
                Set.of("Hestia Familia")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a regra do "quê" é chamada direto pela revisão da legenda pronta.
     * <p>INVARIANTES DO DOMÍNIO: a pergunta do comentário fica; a visível ganha o acento, mesmo com a marca no meio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: comentário alterado reprova.
     */
    @Test
    @DisplayName("o \"quê\" da revisão também não entra no comentário")
    void queDaRevisaoNaoEntraNoComentario() {
        assertEquals("{O que?}O {\\i1}quê{\\i0}?",
            NormalizadorAcentosComuns.acentuarQueTonico("{O que?}O {\\i1}que{\\i0}?"));
    }
}

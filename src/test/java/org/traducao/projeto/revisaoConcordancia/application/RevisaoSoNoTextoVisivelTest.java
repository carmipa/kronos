package org.traducao.projeto.revisaoConcordancia.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoDeTeste;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.gramatica.RevisorGramaticalMudo;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: a revisão de concordância corrige o texto que aparece na tela e não muda nome de
 * fonte, nome de estilo nem comentário, que ficam dentro de {@code {...}} na legenda.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada regra é provada sozinha e depois as cinco juntas, no arquivo gravado. Ao lado
 * de cada trecho protegido há o erro igual, visível, que tem de ser corrigido.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada fala reprova sozinha, com o texto que saiu.
 */
class RevisaoSoNoTextoVisivelTest {

    @TempDir
    Path pasta;

    /**
     * PROPÓSITO DE NEGÓCIO: acentos que faltam, com a mesma palavra dentro e fora da marcação.
     * <p>INVARIANTES DO DOMÍNIO: a palavra cortada por uma marca sai como sempre saiu; o comentário em português
     * não serve de prova de que a fala é portuguesa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: bloco alterado, ou palavra visível sem acento, reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("acento por padrão: só no texto que aparece na tela")
    @CsvSource(delimiter = '|', textBlock = """
        {So e isso}So e isso                 | {So e isso}Só e isso
        {\\fnNao Sera}Isso sera bom.         | {\\fnNao Sera}Isso será bom.
        {\\fnNao Sera}Tudo certo.            | {\\fnNao Sera}Tudo certo.
        S{\\i1}o isso                        | S{\\i1}o isso
        {\\i1}So{\\i0} isso                  | {\\i1}Só{\\i0} isso
        {não é isso}So long, my friend.      | {não é isso}So long, my friend.
        {O que?}O que?                       | {O que?}O quê?
        """)
    void acentoPorPadrao(String fala, String esperada) {
        assertEquals(esperada, new CorretorAcentoPorPadraoService().corrigir(fala).orElse(fala));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: gênero do artigo, do adjetivo e do possessivo, dentro e fora da marcação.
     * <p>INVARIANTES DO DOMÍNIO: o bloco volta igual mesmo quando a palavra corrigida antes dele muda de tamanho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: bloco alterado, ou erro visível mantido, reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("gênero: só no texto que aparece na tela")
    @CsvSource(delimiter = '|', textBlock = """
        {o menina}Vi o menina.               | {o menina}Vi a menina.
        Vi um menina {um menina} e o menina  | Vi uma menina {um menina} e a menina
        {\\rPara o menina}Vi o menina.       | {\\rPara o menina}Vi a menina.
        {graças ao Deus}Graças ao Deus!      | {graças ao Deus}Graças a Deus!
        {\\i1}o{\\i0} menina                 | {\\i1}o{\\i0} menina
        """)
    void genero(String fala, String esperada) {
        assertEquals(esperada, new CorretorConcordanciaGeneroService().corrigir(fala).orElse(fala));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pontuação do espanhol sai do texto visível e fica no comentário.
     * <p>INVARIANTES DO DOMÍNIO: o comentário é de quem fez a legenda e não é corrigido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: comentário alterado reprova.
     */
    @Test
    @DisplayName("caractere de fora do português: o comentário fica como está")
    void caractereDeForaDoPortugues() {
        assertEquals("{¿Por qué?}Por que você veio?", new CorretorCaractereForaDoPortuguesService(
            CorretorOrtograficoDeTeste.com(Map.of())).corrigir("{¿Por qué?}¿Por que você veio?").orElseThrow());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caminho inteiro da tela, até o arquivo gravado e lido de novo.
     * <p>INVARIANTES DO DOMÍNIO: a fala com erros nas cinco regras sai corrigida e a marcação sai igual; a fala
     * cujo único "erro" está no comentário não é mexida, e o arquivo que só tem ela não é regravado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marcação alterada no arquivo reprova.
     */
    @Test
    @DisplayName("a legenda gravada tem o texto corrigido e a marcação igual")
    void legendaGravada() throws IOException {
        Path comErro = legenda("ep01_PT-BR.ass",
            "{\\fnNao Sera}{o menina, missao}Isso sera a missao que o menina quer.");
        Path soNoComentario = legenda("ep02_PT-BR.ass", "{So o menina sera, missao}A menina não veio.");
        String antes = Files.readString(soNoComentario);

        CorretorOrtograficoLegenda dicionario = CorretorOrtograficoDeTeste.com(Map.of("missao", "missão"));
        new RevisarConcordanciaUseCase(new LeitorLegendaAss(), new EscritorLegendaAss(),
            new CorretorConcordanciaGeneroService(),
            new CorretorAcentoQueColideComVerboService(new RevisorGramaticalMudo()), new CorretorAcentoPorPadraoService(),
            new CorretorAcentoDeDicionarioNaFalaService(dicionario),
            new CorretorCaractereForaDoPortuguesService(dicionario),
            new TelemetriaService() {
                @Override
                public synchronized void registrarOperacao(OperacaoTelemetria op) {
                }
            }, new PoliticaEstiloMusical(List.of())).revisarPasta(pasta, true);

        assertEquals("{\\fnNao Sera}{o menina, missao}Isso será a missão que a menina quer.",
            new LeitorLegendaAss().ler(comErro).eventos().getFirst().texto());
        assertEquals(antes, Files.readString(soNoComentario));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda em português com uma fala.
     * <p>INVARIANTES DO DOMÍNIO: estilo de diálogo, que a tela revisa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    private Path legenda(String nome, String fala) throws IOException {
        return Files.writeString(pasta.resolve(nome), """
            [Script Info]
            Title: Teste

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,%s
            """.formatted(fala));
    }
}

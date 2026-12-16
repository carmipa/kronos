package org.traducao.projeto.traducaoKaraoke.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.core.texto.dicionarioOrtografia.DicionarioDeIdiomas;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.LetraTraduzidaService;
import org.traducao.projeto.legenda.application.LetraTraduzidaService.Destino;
import org.traducao.projeto.legenda.application.LetraTraduzidaService.Letra;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.traducaoKaraoke.domain.ClasseLinhaKaraoke;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: a Tradução de Karaokê (4.1) decide que letra do estilo do japonês é inglesa e a
 * traduz; a Correção de Karaokê (4.2) e a Análise de Legenda (1.4) decidem se a diferença é essa tradução ou
 * dano. Com réguas diferentes, uma tela desfaz o que a outra fez.
 *
 * <p>INVARIANTES DO DOMÍNIO: a letra que a 4.1 traduz é a que as outras duas deixam, e nenhuma outra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a letra em que as telas discordam sai na reprovação.
 */
class MesmaReguaDaLetraInglesaTest {

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma letra pelas duas perguntas.
     * <p>INVARIANTES DO DOMÍNIO: o mesmo dicionário e o mesmo detector dos dois lados.
     * <p>COMPORTAMENTO EM CASO DE FALHA: discordância reprova com a letra.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("a letra que a 4.1 traduz é a que a 4.2 e a 1.4 deixam")
    @CsvSource(delimiter = '¦', textBlock = """
        You trembled before me¦true
        Take me home¦true
        Dreamer...¦true
        Take me\\Nhome¦true
        kimi no koe¦false
        mugen no Energy yobisamasu¦false
        ai suru anata ni sou yo¦false
        夢 Dreamer¦false
        """)
    void aMesmaLetraNasDuas(String letra, boolean inglesa) {
        DicionarioDeIdiomas dicionario = new DicionarioDeIdiomas();
        DetectorEfeitoKaraokeService detector = new DetectorEfeitoKaraokeService();
        Letra alterada = new Letra("Song JP", letra, "texto diferente");

        PlanoDeClassificacao plano = PlanoDeClassificacao.montar(new DocumentoLegenda("[Events]",
            List.of(new EventoLegenda(0, "Dialogue", "Song JP", "0,0:01:10.00,0:01:14.00,Song JP,,0,0,0,,", letra)),
            "\n", false), new ClassificadorLetraKaraokeService(detector), dicionario);
        Destino destino = new LetraTraduzidaService(detector, dicionario).julgar(List.of(alterada)).get(alterada);

        assertEquals(inglesa, plano.classeNaPosicao(0) == ClasseLinhaKaraoke.TRADUZIVEL_INGLES, "4.1: " + letra);
        assertEquals(inglesa ? Destino.TRADUZIDA : Destino.ESTRAGADA, destino, "4.2 e 1.4: " + letra);
    }
}

package org.traducao.projeto.legenda.domain;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a faixa se reconhece pela marca do cabeçalho, e não pelo nome do arquivo.
 *
 * <p>INVARIANTES DO DOMÍNIO: outra marca do KRONOS no cabeçalho não transforma a legenda em faixa única.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção mostra a impressão lida.
 */
class FaixaUnicaPtBrTest {

    private static final String CABECALHO = "[Script Info]\nScriptType: v4.00+\n\n[V4+ Styles]\n";

    @Test
    void oCarimboVoltaIgualDoCabecalho() {
        String marcado = CarimboCabecalhoLegenda.aplicar(CABECALHO, FaixaUnicaPtBr.carimbo("abc123"));
        assertTrue(FaixaUnicaPtBr.temCarimbo(marcado));
        assertEquals(Optional.of("abc123"), FaixaUnicaPtBr.impressaoDaOrigem(marcado));
        assertEquals(Optional.of("abc123"), FaixaUnicaPtBr.impressaoDaOrigem(marcado.replace("\n", "\r\n")));
    }

    @Test
    void regraAntigaEFaixaMasNaoEstaEmDia() {
        String antigo = CarimboCabecalhoLegenda.aplicar(CABECALHO, FaixaUnicaPtBr.carimbo("abc123"))
            .replace("regras=1", "regras=0");
        assertTrue(FaixaUnicaPtBr.temCarimbo(antigo));
        assertEquals(Optional.empty(), FaixaUnicaPtBr.impressaoDaOrigem(antigo));
    }

    @Test
    void outraMarcaDoKronosNaoContaComoFaixa() {
        String outra = CarimboCabecalhoLegenda.aplicar(CABECALHO, java.util.List.of("falas=10 origem=abc123"));
        assertFalse(FaixaUnicaPtBr.temCarimbo(outra));
        assertFalse(FaixaUnicaPtBr.temCarimbo(null));
        assertEquals(Optional.empty(), FaixaUnicaPtBr.impressaoDaOrigem(outra));
        assertEquals("ep01_PT-BR.unica.ass", FaixaUnicaPtBr.nomeDoArquivo("ep01_PT-BR.ass"));
    }
}

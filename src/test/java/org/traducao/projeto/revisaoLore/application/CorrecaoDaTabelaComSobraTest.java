package org.traducao.projeto.revisaoLore.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.revisaoLore.domain.StatusRevisaoLore;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a tabela da obra conserta um nome da fala e outro nome continua para conferir. A
 * correção era jogada fora por causa do que sobrou. Agora ela é gravada, e a fala continua na lista do que falta
 * conferir.
 *
 * <p>INVARIANTES DO DOMÍNIO: falas reais de Gundam ZZ; a legenda é relida do disco; a correção que estraga outro
 * nome da fala continua recusada, e a fala que uma pessoa revisou não muda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a tela inteira aparece na mensagem.
 */
@DisplayName("a correção da tabela é gravada mesmo quando outro nome da fala ainda precisa de conferência")
class CorrecaoDaTabelaComSobraTest {

    private static final String ENDRA_EN = "Mobile suits from the Endra Corps.";
    private static final String ENDRA_PT = "Mechas do Corpo Endra.";
    private static final String ENDRA_DA_TABELA = "Mobile Suits do Corpo Endra.";
    private static final String MOTIVO_DA_SOBRA = "conferir se algum trecho foi traduzido: \"Endra Corps\"";

    @TempDir
    Path pasta;

    private CenaDaRevisaoDeLore cena;

    @AfterEach
    void fechar() {
        cena.close();
    }

    @Test
    @DisplayName("grava o que a tabela consertou e diz o que ainda falta conferir")
    void gravaOqueAtabelaConsertou() throws IOException {
        cena = new CenaDaRevisaoDeLore(pasta, "gundam_zz", Map.of("Mechas", "Mobile Suits"));

        assertEquals(List.of(ENDRA_DA_TABELA), cena.revisar(ENDRA_EN, ENDRA_PT), () -> cena.tela);

        String linha = cena.linha(" corrigida por regra de lore | ");
        assertTrue(linha.contains("| Antes: " + ENDRA_PT + " | Depois: " + ENDRA_DA_TABELA + " | Ainda para conferir: "),
            linha);
        assertTrue(linha.endsWith(MOTIVO_DA_SOBRA), linha);
        assertEquals(1, cena.resultado.arquivosAlterados(), cena.tela);
        assertEquals(1, cena.resultado.falasCorrigidas(), cena.tela);
        assertEquals(1, cena.resultado.falasPendentes(), cena.tela);
        assertEquals(0, cena.resultado.falasDescartadas(), cena.tela);
        assertEquals(StatusRevisaoLore.CONCLUIDO_COM_PENDENCIAS, cena.resultado.status(), cena.tela);
        assertEquals("Falas corrigidas com nome ainda para conferir: 1",
            cena.linha("Falas corrigidas com nome").replaceFirst("^\\[[^]]*] ", ""));
        assertTrue(cena.linha("[Revisado]").endsWith("(1 fala(s) corrigida(s), 1 pendente(s))"), cena.tela);
        assertEquals(List.of("CORRIGIDA_REGRA_LORE"), cena.desfechos());
        assertTrue(cena.auditoria.getFirst().detalhe().startsWith("Ainda para conferir: "),
            cena.auditoria.getFirst().detalhe());
        assertEquals(ENDRA_DA_TABELA, cena.auditoria.getFirst().traducaoDepois());
    }

    @Test
    @DisplayName("o mesmo nome, antes trocado e agora certo em parte, não é outra diferença")
    void oMesmoNomeEmOutraFraseNaoEhOutraDiferenca() throws IOException {
        cena = new CenaDaRevisaoDeLore(pasta, "gundam_0083", Map.of("Salomão", "Solomon"));

        assertEquals(List.of("Com as tensões aumentando\\Nno setor do Mar de Solomon,"), cena.revisar(
            "With tensions rising in the\\NSolomon Sea Sector,",
            "Com as tensões aumentando\\Nno setor do Mar de Salomão,"), () -> cena.tela);

        assertTrue(cena.linha("corrigida por regra de lore").contains("preservado apenas em parte"), cena.tela);
        assertEquals(1, cena.resultado.falasPendentes(), cena.tela);
    }

    @Test
    @DisplayName("a correção que resolve tudo não deixa pendência")
    void correcaoInteiraNaoDeixaPendencia() throws IOException {
        cena = new CenaDaRevisaoDeLore(pasta, "gundam_zz", Map.of("Mechas", "Mobile Suits"));

        assertEquals(List.of("Os Mobile Suits chegaram."),
            cena.revisar("The Mobile Suits are here.", "Os Mechas chegaram."), () -> cena.tela);

        assertFalse(cena.linha("corrigida por regra de lore").contains("Ainda para conferir"), cena.tela);
        assertFalse(cena.tela.contains("Falas corrigidas com nome"), cena.tela);
        assertEquals(0, cena.resultado.falasPendentes(), cena.tela);
        assertEquals(StatusRevisaoLore.CONCLUIDO, cena.resultado.status(), cena.tela);
        assertEquals(null, cena.auditoria.getFirst().detalhe());
    }

    @Test
    @DisplayName("a correção que estraga outro nome da fala não é gravada")
    void correcaoQueEstragaOutroNomeNaoEgravada() throws IOException {
        cena = new CenaDaRevisaoDeLore(pasta, "gundam_zeta", Map.of("Federação", "Titans"));
        String portugues = "A Federação avança.";

        assertEquals(List.of(portugues),
            cena.revisar("We see the Titans and the Federation advancing.", portugues), () -> cena.tela);

        assertTrue(cena.linha(" pendente: a correção da tabela criaria outra diferença de nome e não foi usada | motivos: ")
            .contains("\"Federation\""), cena.tela);
        assertEquals(0, cena.resultado.falasCorrigidas(), cena.tela);
        assertEquals(1, cena.resultado.falasPendentes(), cena.tela);
        assertEquals(List.of("PENDENTE_REGRA_LORE_INCOMPLETA"), cena.desfechos());
    }

    @Test
    @DisplayName("a fala que uma pessoa revisou não muda, e a mesma fala sem revisão é corrigida")
    void falaRevisadaNaoMuda() throws IOException {
        cena = new CenaDaRevisaoDeLore(pasta, "gundam_zz", Map.of("Mechas", "Mobile Suits"))
            .comFalaRevisada(ENDRA_EN, ENDRA_PT);

        assertEquals(List.of(ENDRA_PT, "Os Mobile Suits chegaram."),
            cena.revisar(ENDRA_EN, ENDRA_PT, "The Mobile Suits are here.", "Os Mechas chegaram."), () -> cena.tela);

        assertEquals(List.of("MANTIDA_REVISAO", "CORRIGIDA_REGRA_LORE"), cena.desfechos());
        assertEquals(0, cena.resultado.falasPendentes(), cena.tela);
    }
}

package org.traducao.projeto.revisaoLore.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a Revisão de Lore só respeita a fala que está marcada como revisada. Quem corrigiu a obra
 * à mão antes de existir a marca precisa saber disso antes de a tabela trocar as escolhas dele.
 *
 * <p>INVARIANTES DO DOMÍNIO: o aviso sai quando há cache da obra e nenhuma fala marcada; sem cache, já existe um
 * aviso próprio. Ele não muda o resultado da revisão.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a tela inteira aparece na mensagem.
 */
@DisplayName("obra com cache e sem nenhuma fala revisada: a tela avisa antes de começar")
class AvisoDeObraSemRevisaoMarcadaTest {

    private static final String AVISO = "Nenhuma fala desta obra está marcada como revisada por você. Se você já "
        + "corrigiu esta obra à mão, registre as revisões antes de continuar (página Solução de problemas).";
    private static final String INGLES = "The Titans are here.";
    private static final String PORTUGUES = "Os Titans estão aqui.";

    @TempDir
    Path pasta;

    private CenaDaRevisaoDeLore cena;

    @BeforeEach
    void abrir() {
        cena = new CenaDaRevisaoDeLore(pasta, "gundam_zeta", Map.of());
    }

    @AfterEach
    void fechar() {
        cena.close();
    }

    @Test
    @DisplayName("nenhuma fala marcada: avisa antes da primeira legenda, e o título continua verde")
    void nenhumaFalaMarcada() throws IOException {
        cena.comFalaSemRevisao(INGLES, PORTUGUES).revisar(INGLES, PORTUGUES);

        assertTrue(cena.linha("[Aviso] Nenhuma fala").endsWith(AVISO), cena.tela);
        assertTrue(cena.tela.indexOf(AVISO) < cena.tela.indexOf("[Arquivo] Analisando"), cena.tela);
        assertEquals(0, cena.resultado.totalErros(), cena.tela);
    }

    @Test
    @DisplayName("com uma fala marcada, o aviso não aparece")
    void umaFalaMarcada() throws IOException {
        cena.comFalaRevisada(INGLES, PORTUGUES).revisar(INGLES, PORTUGUES);

        assertFalse(cena.tela.contains(AVISO), cena.tela);
    }

    @Test
    @DisplayName("sem cache da obra, só sai o aviso de que não há cache")
    void semCache() throws IOException {
        cena.revisar(INGLES, PORTUGUES);

        assertTrue(cena.tela.contains("Não há cache desta obra"), cena.tela);
        assertFalse(cena.tela.contains(AVISO), cena.tela);
    }
}

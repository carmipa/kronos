package org.traducao.projeto.revisaoLore.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.traducao.projeto.revisaoLore.domain.StatusRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.StatusRevisaoLoreLlm;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a tabela da obra conserta nomes sozinha, mas a tela se recusava a começar sem o modelo, que
 * só serve para o que a tabela não resolve.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem modelo, a tabela trabalha, o modelo não é chamado e a tela diz quantas falas ficaram
 * esperando por ele. A revisão só fecha verde quando nenhuma fala ficou.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a tela inteira aparece na mensagem.
 */
@DisplayName("Revisão de Lore sem modelo carregado")
class RevisaoDeLoreSemModeloTest {

    private static final String DA_TABELA = "The Titans are here.";
    private static final String DO_MODELO = "Kamille Bidan is here.";
    private static final String SEM_O_NOME = "O rapaz está aqui.";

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

    @ParameterizedTest(name = "servidor no ar: {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("a tabela conserta o que sabe, e o resto espera pelo modelo")
    void soComATabela(boolean servidorNoAr) throws IOException {
        cena.modelo = new StatusRevisaoLoreLlm(servidorNoAr, false, "motivo do servidor\u2028de mentira");

        assertEquals(List.of("Os Titans estão aqui.", SEM_O_NOME),
            cena.revisar(DA_TABELA, "Os Titãs estão aqui.", DO_MODELO, SEM_O_NOME));

        assertEquals(List.of(), cena.pedidosAoModelo);
        assertFalse(cena.tela.contains("enviada ao LLM"), cena.tela);
        String aviso = cena.linha("[Aviso] Sem modelo carregado");
        assertTrue(aviso.contains("só com a tabela de nomes da obra") && aviso.contains("motivo do servidor"), aviso);
        assertFalse(aviso.contains("\u2028"), aviso);
        String fala = cena.linha(" pendente: ");
        assertTrue(fala.contains(" pendente: nenhum modelo carregado para conferir esta fala."
            + " A fala ficou como estava. | motivos: ") && fala.contains("Kamille Bidan"), fala);
        assertEquals("Revisão sem modelo, só com a tabela da obra. Falas esperando por um modelo: 1",
            cena.linha("esperando por um modelo").strip());
        assertEquals(List.of("CORRIGIDA_REGRA_LORE", "SEM_RESPOSTA"), cena.desfechos());
        assertEquals("nenhum modelo carregado para conferir esta fala.", cena.auditoria.getLast().detalhe());
        assertEquals(1, cena.resultado.falasCorrigidas(), cena.tela);
        assertEquals(1, cena.resultado.falasPendentes(), cena.tela);
        assertEquals(StatusRevisaoLore.CONCLUIDO_COM_PENDENCIAS, cena.resultado.status(), cena.tela);
    }

    @Test
    @DisplayName("fecha verde quando a tabela resolveu tudo, e ainda diz que rodou sem modelo")
    void nadaEsperando() throws IOException {
        cena.modelo = new StatusRevisaoLoreLlm(false, false, "fechado");

        assertEquals(List.of("Os Titans estão aqui."), cena.revisar(DA_TABELA, "Os Titãs estão aqui."));

        assertEquals("Revisão sem modelo, só com a tabela da obra. Falas esperando por um modelo: 0",
            cena.linha("esperando por um modelo").strip());
        assertEquals(StatusRevisaoLore.CONCLUIDO, cena.resultado.status(), cena.tela);
    }

    @Test
    @DisplayName("com o modelo carregado, nada muda: a fala vai a ele e a tela não fala em falta de modelo")
    void comModelo() throws IOException {
        cena.revisar(DO_MODELO, SEM_O_NOME);

        assertEquals(List.of(DO_MODELO), cena.pedidosAoModelo);
        assertFalse(cena.tela.toLowerCase().contains("sem modelo"), cena.tela);
        assertEquals("Falas em que a resposta do modelo não pôde ser usada: 1 (o modelo não respondeu: 1)",
            cena.linha("não pôde ser usada").strip());
    }
}

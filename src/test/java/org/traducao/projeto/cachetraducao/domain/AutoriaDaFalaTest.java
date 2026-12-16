package org.traducao.projeto.cachetraducao.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que o programa reconhece a fala que uma pessoa revisou sem ela precisar
 * marcar nada, e que não toma por revisão a fala que ele mesmo gravou. Errar para um lado apaga a revisão;
 * errar para o outro congela a fala do modelo.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada regra aparece ao lado do caso parecido que tem a resposta oposta. As
 * impressões esperadas são literais calculados fora do programa, com outra linguagem, sobre o original, um
 * caractere nulo e a tradução em UTF-8.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova dizendo qual texto teve a autoria trocada.
 */
class AutoriaDaFalaTest {

    private static final String ORIGINAL = "Let's go!";
    private static final String TRADUZIDO = "Vamos!";
    private static final String IMPRESSAO = "59d6f4eefdad";

    /**
     * PROPÓSITO DE NEGÓCIO: a conta da impressão não pode mudar: mudando, toda fala já gravada pareceria
     * revisada por uma pessoa, em todo o acervo.
     *
     * <p>INVARIANTES DO DOMÍNIO: valores de referência de fora do programa, com acento, quebra de linha do
     * formato e tradução vazia; nulo vale como vazio.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer dígito diferente reprova.
     */
    @Test
    @DisplayName("a impressão é a mesma conta, dígito por dígito, feita fora do programa")
    void impressaoConfereComReferenciaExterna() {
        assertEquals(IMPRESSAO, AutoriaDaFala.impressaoDe(ORIGINAL, TRADUZIDO));
        assertEquals("8ccbf2877ade", AutoriaDaFala.impressaoDe("Wait,\\Nstop!", "Espere,\\Npare! Ção"));
        assertEquals("56ebfdeba985", AutoriaDaFala.impressaoDe("Hi", ""));
        assertEquals("1003774c3d10", AutoriaDaFala.impressaoDe("{\\i1}No.{\\i0}", "Não."));
        assertEquals("6e340b9cffb3", AutoriaDaFala.impressaoDe(null, null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa só edita a tradução no arquivo; é essa edição que tem de ser
     * percebida.
     *
     * <p>INVARIANTES DO DOMÍNIO: o texto que o programa gravou é do programa; um caractere a mais já é
     * revisão; desfazer a edição devolve a fala ao programa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: edição não percebida, ou fala do programa tomada por revisão,
     * reprova.
     */
    @Test
    @DisplayName("texto igual ao gravado é do programa; texto mudado por fora é revisão")
    void textoMudadoPorForaERevisao() {
        assertEquals(AutoriaDaFala.PROGRAMA, AutoriaDaFala.de(ORIGINAL, TRADUZIDO, null, IMPRESSAO));
        assertEquals(AutoriaDaFala.REVISAO_HUMANA, AutoriaDaFala.de(ORIGINAL, "Vamos lá!", null, IMPRESSAO));
        assertEquals(AutoriaDaFala.REVISAO_HUMANA, AutoriaDaFala.de(ORIGINAL, TRADUZIDO + " ", null, IMPRESSAO));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: copiar a tradução e a impressão de outra entrada também é trabalho de uma
     * pessoa, e o original entra na conta para isso aparecer.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma tradução com a mesma impressão em outro original é revisão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia tomada por fala do programa reprova.
     */
    @Test
    @DisplayName("tradução e impressão copiadas de outra fala contam como revisão")
    void copiaDeOutraFalaERevisao() {
        assertNotEquals(IMPRESSAO, AutoriaDaFala.impressaoDe("Come on!", TRADUZIDO));
        assertEquals(AutoriaDaFala.REVISAO_HUMANA, AutoriaDaFala.de("Come on!", TRADUZIDO, null, IMPRESSAO));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a marca explícita vale mesmo quando a impressão diz outra coisa, e uma marca
     * de versão futura não pode derrubar a proteção.
     *
     * <p>INVARIANTES DO DOMÍNIO: origem preenchida é revisão; só a inferida tem nome próprio; origem em
     * branco é como se não existisse.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca ignorada, ou branco tomado por marca, reprova.
     */
    @Test
    @DisplayName("origem preenchida é revisão, inclusive com valor desconhecido; em branco não é nada")
    void origemPreenchidaVence() {
        assertEquals(AutoriaDaFala.REVISAO_HUMANA,
            AutoriaDaFala.de(ORIGINAL, TRADUZIDO, "REVISAO_HUMANA", IMPRESSAO));
        assertEquals(AutoriaDaFala.REVISAO_INFERIDA,
            AutoriaDaFala.de(ORIGINAL, TRADUZIDO, "REVISAO_INFERIDA", null));
        assertEquals(AutoriaDaFala.REVISAO_HUMANA, AutoriaDaFala.de(ORIGINAL, TRADUZIDO, "OUTRA_COISA", null));
        assertEquals(AutoriaDaFala.PROGRAMA, AutoriaDaFala.de(ORIGINAL, TRADUZIDO, "  ", IMPRESSAO));
        assertEquals(AutoriaDaFala.NAO_REGISTRADA, AutoriaDaFala.de(ORIGINAL, TRADUZIDO, "", " "));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: apagar a tradução é o jeito de pedir ao modelo que a refaça. Tem de funcionar
     * também na fala marcada, senão a marca prende um vazio.
     *
     * <p>INVARIANTES DO DOMÍNIO: vazio, espaços e nulo não têm autor, com marca e com impressão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: vazio tratado como revisão reprova.
     */
    @Test
    @DisplayName("tradução apagada volta ao modelo, mesmo com marca de revisão")
    void traducaoVaziaNaoTemAutor() {
        assertEquals(AutoriaDaFala.SEM_TRADUCAO, AutoriaDaFala.de(ORIGINAL, "", "REVISAO_HUMANA", IMPRESSAO));
        assertEquals(AutoriaDaFala.SEM_TRADUCAO, AutoriaDaFala.de(ORIGINAL, "   ", null, IMPRESSAO));
        assertEquals(AutoriaDaFala.SEM_TRADUCAO, AutoriaDaFala.de(ORIGINAL, null, null, null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa precisa saber que fala ficou como ela deixou, o que o programa estranhou e
     * como pedir que ele a refaça.
     *
     * <p>INVARIANTES DO DOMÍNIO: a frase sai numa linha só, mesmo com quebra dentro do texto citado; o motivo
     * que já termina em ponto não ganha outro; a quebra da legenda aparece como ela é.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha partida, ponto dobrado ou informação a menos reprova.
     */
    @Test
    @DisplayName("o aviso da fala mantida diz onde, por quê e os dois textos, numa linha só")
    void avisoDaFalaMantida() {
        assertEquals("[REVISADA] ep05.ass, evento 12: você revisou esta fala, e ela ficou como está. Para conferir: "
                + "igual ao inglês. Tradução: \"Ah,\\NTake.\". Original: \"Oh, Take.\".",
            AutoriaDaFala.avisoDeMantida("ep05.ass, evento 12", "igual ao inglês.", "Oh, Take.", "Ah,\\NTake."));
        String comQuebra = AutoriaDaFala.avisoDeMantida("ep05.ass", "motivo", "a" + (char) 10 + "b", "c");
        assertFalse(comQuebra.contains(String.valueOf((char) 10)), comQuebra);
        assertEquals("Falas revisadas por você e mantidas como estão: 3. Para o programa refazer uma delas, apague a "
            + "tradução dela no cache.", AutoriaDaFala.resumoDeMantidas(3));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os caches gravados antes deste registro não dizem quem escreveu, e continuam
     * se comportando como antes: ninguém é presumido autor.
     *
     * <p>INVARIANTES DO DOMÍNIO: a entrada criada com seis campos não tem os dois novos e não é revisão; as
     * duas formas de revisão têm a mesma força.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada antiga tomada por revisão reprova.
     */
    @Test
    @DisplayName("entrada antiga, sem registro, não é tomada por revisão")
    void entradaAntigaNaoERevisao() {
        EntradaCache antiga = new EntradaCache(3, "Default", ORIGINAL, TRADUZIDO, "en", "pt-BR");
        assertNull(antiga.origem());
        assertNull(antiga.impressao());
        assertEquals(AutoriaDaFala.NAO_REGISTRADA, AutoriaDaFala.de(antiga));
        assertFalse(AutoriaDaFala.NAO_REGISTRADA.revisao());
        assertFalse(AutoriaDaFala.PROGRAMA.revisao());
        assertFalse(AutoriaDaFala.SEM_TRADUCAO.revisao());
        assertTrue(AutoriaDaFala.REVISAO_HUMANA.revisao());
        assertTrue(AutoriaDaFala.REVISAO_INFERIDA.revisao());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela separa a revisão que a pessoa fez da que o programa só reconheceu depois.
     *
     * <p>INVARIANTES DO DOMÍNIO: têm rótulo as duas revisões, e só elas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: rótulo trocado, ou fala do programa chamada de revisada, reprova.
     */
    @Test
    @DisplayName("cada revisão tem o nome dela na tela, e o que não é revisão não tem nenhum")
    void rotuloSeparaARevisaoDeclaradaDaReconhecida() {
        assertEquals("revisada por você", AutoriaDaFala.REVISAO_HUMANA.rotuloDaRevisao());
        assertEquals("revisão reconhecida pelo histórico do arquivo", AutoriaDaFala.REVISAO_INFERIDA.rotuloDaRevisao());
        for (AutoriaDaFala autoria : AutoriaDaFala.values()) {
            assertEquals(autoria.revisao(), !autoria.rotuloDaRevisao().isEmpty(), autoria::name);
        }
    }
}

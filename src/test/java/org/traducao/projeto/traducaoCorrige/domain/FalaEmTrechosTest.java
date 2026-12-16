package org.traducao.projeto.traducaoCorrige.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a pessoa escreve só o texto, e a formatação da fala tem de voltar inteira e no lugar.
 *
 * <p>INVARIANTES DO DOMÍNIO: as falas são das que ficaram sem tradução no acervo, com o resultado escrito à mão.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: comando perdido, trocado de lugar ou inventado reprova.
 */
@DisplayName("a fala separada em trechos")
class FalaEmTrechosTest {

    private static void confere(String original, List<String> trechos, List<String> escritos, String esperado) {
        FalaEmTrechos fala = FalaEmTrechos.de(original);
        assertTrue(fala.daParaEscrever(), original);
        assertEquals(trechos, fala.trechos(), original);
        assertEquals(Optional.empty(), fala.problema(escritos), original);
        assertEquals(esperado, fala.recompor(escritos), original);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as formas de fala que a tela recebe.
     * <p>INVARIANTES DO DOMÍNIO: sem comando, com ele só nas pontas, com ele no meio, com quebra de linha, com pontuação ou
     * quebra sozinha entre dois comandos e com espaço na ponta do trecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a primeira fala errada reprova.
     */
    @Test
    void aFormatacaoVoltaNoLugar() {
        confere("No.", List.of("No."), List.of("Não."), "Não.");
        confere("{\\i1}Just a little more...{\\i0}", List.of("Just a little more..."), List.of("Só mais um pouco..."),
            "{\\i1}Só mais um pouco...{\\i0}");
        confere("- Outstanding, Silvie.\\N- Wait a second.", List.of("- Outstanding, Silvie.\n- Wait a second."),
            List.of(" - Excelente, Silvie. \r\n\n- Espere um pouco.\n"), "- Excelente, Silvie.\\N- Espere um pouco.");
        confere("What exactly {\\i1}is{\\i0} this?", List.of("What exactly", "is", "this?"), List.of("O que", "é", "isto?"),
            "O que {\\i1}é{\\i0} isto?");
        confere("{\\fs40}Little Sister{\\fs20}!", List.of("Little Sister"), List.of("Irmãzinha"), "{\\fs40}Irmãzinha{\\fs20}!");
        confere("She has the scent of a woman,{\\fs10}\\N{\\r}different from Four.",
            List.of("She has the scent of a woman,", "different from Four."), List.of("Ela tem cheiro de mulher,", "diferente da Four."),
            "Ela tem cheiro de mulher,{\\fs10}\\N{\\r}diferente da Four.");
        confere("\\h\\hMOBILE SUIT \\N\\N{\\fs90}GUNDAM", List.of("MOBILE SUIT", "GUNDAM"), List.of("TRAJE", "GUNDAM"),
            "\\h\\hTRAJE \\N\\N{\\fs90}GUNDAM");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o título montado letra a letra não tem frase para a pessoa escrever; a fala com poucas mudanças de
     * cor tem.
     * <p>INVARIANTES DO DOMÍNIO: o limite fica entre as 4 partes e as 5; sem letra nem número também não há o que escrever.
     * <p>COMPORTAMENTO EM CASO DE FALHA: limite trocado reprova.
     */
    @Test
    void letraALetraNaoTemCampo() {
        assertTrue(FalaEmTrechos.de("{\\c1}a{\\c2}b{\\c3}c{\\c4}d").daParaEscrever());
        assertFalse(FalaEmTrechos.de("{\\c1}a{\\c2}b{\\c3}c{\\c4}d{\\c5}e").daParaEscrever());
        assertFalse(FalaEmTrechos.de("{\\c1}...{\\c2}").daParaEscrever());
        assertFalse(FalaEmTrechos.de(null).daParaEscrever());
        assertTrue(FalaEmTrechos.de("{\\c1}...{\\c2}").problema(List.of()).isPresent());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a pessoa escreveu não pode virar comando de legenda, nem sair pela metade, nem ser o próprio
     * inglês sem ela perceber.
     * <p>INVARIANTES DO DOMÍNIO: cada recusa está ao lado do texto parecido que serve.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto perigoso aceito, ou texto bom recusado, reprova.
     */
    @Test
    void oQueNaoPodeSerGuardado() {
        FalaEmTrechos uma = FalaEmTrechos.de("{\\i1}Wait \\Nhere.{\\i0}");
        FalaEmTrechos duas = FalaEmTrechos.de("Well {\\i1}then{\\i0}");
        String comando = "A tradução não pode ter chaves nem barra invertida.";
        assertEquals(Optional.of(comando), uma.problema(List.of("Espere{\\b1}")));
        assertEquals(Optional.of(comando), uma.problema(List.of("Espere\\Naqui")));
        assertEquals(Optional.of(comando), uma.problema(List.of("Espere\n}aqui")));
        assertEquals(Optional.empty(), uma.problema(List.of("Espere (aqui) / [já]")));
        assertEquals(Optional.of("Faltou escrever a tradução."), uma.problema(List.of(" \n ")));
        assertEquals(Optional.of("Faltou traduzir o trecho 2."), duas.problema(List.of("Bem", "")));
        assertEquals(Optional.of("A fala tem 2 trecho(s), e vieram 1."), duas.problema(List.of("Bem então")));
        assertEquals(Optional.of("A fala tem 2 trecho(s), e vieram 0."), duas.problema(null));
        String igual = "Está igual ao inglês. Se é isso mesmo, marque Manter em inglês.";
        assertEquals(Optional.of(igual), uma.problema(List.of("Wait\nhere.")));
        assertEquals(Optional.of(igual), duas.problema(List.of("Well", "then ")));
        assertEquals(Optional.empty(), duas.problema(List.of("Well", "então")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto de leitura não traz comando nenhum.
     * <p>INVARIANTES DO DOMÍNIO: a quebra da legenda aparece como quebra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: comando à mostra reprova.
     */
    @Test
    void oTextoDeLeitura() {
        assertEquals("Wait\nhere, now", FalaEmTrechos.visivel("{\\i1}Wait\\Nhere,\\hnow{\\i0} "));
        assertEquals("Wait here", FalaEmTrechos.visivel("Wait\\nhere"), "a quebra que o vídeo só usa quando precisa é um espaço");
        assertEquals("", FalaEmTrechos.visivel(null));
    }
}

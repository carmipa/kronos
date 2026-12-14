package org.traducao.projeto.qualidadeTraducao.application;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que cache reutilizado não danifique estilo,
 * posicionamento nem quebras estruturais das legendas ASS/SSA.
 *
 * <p>INVARIANTES DO DOMÍNIO: somente o texto visível pode mudar; perda, criação,
 * alteração ou reordenação de tags invalida a tradução armazenada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada divergência produz uma asserção falsa
 * explícita, impedindo regressões que aceitariam cache estruturalmente corrompido.
 */
class MascaradorTagsTest {

    private final MascaradorTags mascarador = new MascaradorTags();

    /**
     * PROPÓSITO DE NEGÓCIO: valida a checagem de marcadores no texto MASCARADO, usada
     * dentro do retry para rejeitar resposta com {@code [[TAGn]]} corrompido.
     * <p>INVARIANTES DO DOMÍNIO: preservado só quando o multiconjunto de marcadores bate;
     * perder, duplicar ou inventar marcador reprova; nulo é falso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer divergência aceita reprova.
     */
    @Test
    void marcadoresPreservadosDetectaPerdaDuplicacaoEInvencao() {
        assertTrue(mascarador.marcadoresPreservados("[[TAG0]]A flower", "[[TAG0]]Uma flor"));
        assertFalse(mascarador.marcadoresPreservados("[[TAG0]]A flower", "Uma flor"), "marcador perdido");
        assertFalse(mascarador.marcadoresPreservados("[[TAG0]]A flower", "[[TAG0]][[TAG0]]Uma flor"), "marcador duplicado");
        assertFalse(mascarador.marcadoresPreservados("[[TAG0]]A flower", "[[TAG0]]Uma flor[[TAG1]]"), "marcador inventado");
        assertFalse(mascarador.marcadoresPreservados("[[TAG0]]x", null), "nulo é falso");
        assertTrue(mascarador.marcadoresPreservados("[[TAG1]]x[[TAG0]]y", "[[TAG0]]a[[TAG1]]b"),
            "ordem diferente com o mesmo conjunto é preservado");
    }

    @Test
    void aceitaTraducaoQuePreservaTagsEQuebras() {
        String original = "{\\i1}We have to leave.\\NNow!{\\i0}";
        String traduzido = "{\\i1}Temos que partir.\\NAgora!{\\i0}";

        assertTrue(mascarador.preservaEstruturaOriginal(original, traduzido));
    }

    @Test
    void rejeitaCacheQuePerdeOuAlteraTags() {
        String original = "{\\fad(0,300)}A mobile suit...\\NRun!";

        assertFalse(mascarador.preservaEstruturaOriginal(
            original, "Um mobile suit...\\NCorra!"));
        assertFalse(mascarador.preservaEstruturaOriginal(
            original, "{\\fad(0,900)}Um mobile suit...\\NCorra!"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o comentário do fansub ({@code Bell{-kun}}) é invisível na tela e
     * sai da fala que vai ao modelo; a tag de verdade fica.
     *
     * <p>INVARIANTES DO DOMÍNIO: comentário é o bloco SEM barra invertida. O sinal é o mesmo
     * dos dois lados da fronteira (um par de chaves); o que separa é a barra (A1).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tag com barra apagada, ou comentário que sobra,
     * reprova; {@code null} entra e sai.
     */
    @Test
    void removerComentariosTiraSoOBlocoSemBarra() {
        assertEquals("Are you even listening, Bell?",
            mascarador.removerComentarios("Are you even listening, Bell{-kun}?"));
        assertEquals("Bell, can I tell you later tonight?",
            mascarador.removerComentarios("Bell{-kun}, can I tell you later tonight{, no papers}?"));
        assertEquals("{\\i1}for accepting something",
            mascarador.removerComentarios("{\\i1}for accepting{expecting?} something"),
            "a tag de itálico tem barra e fica; só o comentário sai");
        assertEquals("{\\pos(10,20)}Run!", mascarador.removerComentarios("{\\pos(10,20)}Run!{}"),
            "chave vazia também é bloco sem efeito");
        assertEquals("{\\i1 nota}Wait", mascarador.removerComentarios("{\\i1 nota}Wait"),
            "bloco com barra é override, mesmo com texto solto dentro");
        assertEquals("Run!\\NNow!", mascarador.removerComentarios("Run!\\NNow!"));
        assertNull(mascarador.removerComentarios(null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução que larga o comentário do original é aceita — sem isto
     * a fala inteira volta em inglês. Medido na DanMachi S01 (13/12/2026): das 403 falas de
     * diálogo com comentário, 291 ficaram em inglês.
     *
     * <p>INVARIANTES DO DOMÍNIO: o comentário do ORIGINAL pode ficar ou sair; comentário
     * INVENTADO na tradução reprova (esconderia texto na tela); tag com barra perdida
     * continua reprovando, com o mesmo sinal de chaves ao lado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aceitar a invenção ou a tag perdida reprova.
     */
    @Test
    void comentarioDoOriginalPodeSairMasNaoPodeSerInventado() {
        assertTrue(mascarador.preservaEstruturaOriginal(
            "Are you even listening, Bell{-kun}?", "Você está me ouvindo, Bell?"));
        assertTrue(mascarador.preservaEstruturaOriginal(
            "Are you even listening, Bell{-kun}?", "Você está me ouvindo, Bell{-kun}?"),
            "manter o comentário do original continua aceito (cache antigo)");
        assertFalse(mascarador.preservaEstruturaOriginal(
            "Thank you, Eina{-san}!", "Obrigado, {Eina}!"),
            "comentário inventado esconde o nome na tela");
        assertFalse(mascarador.preservaEstruturaOriginal(
            "{\\i1}I can't believe Bell{-kun}.", "Não acredito no Bell."),
            "a tag de itálico tem barra: perdê-la continua reprovando");
        assertTrue(mascarador.preservaEstruturaOriginal(
            "{\\i1}I can't believe Bell{-kun}.", "{\\i1}Não acredito no Bell."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o espaçador invisível do fansub — reticências transparentes depois
     * da quebra, {@code \N{\fscx60\alpha&HFF&}...{\r}}, só para recuar a segunda linha — sai
     * antes do modelo. Na DanMachi S03 (13/12/2026), 31 das 40 falas com ele ficaram em inglês.
     *
     * <p>INVARIANTES DO DOMÍNIO: só sai o par transparente seguido de {@code {\r}} cujo miolo é
     * pontuação ou espaço, e só em fala sem outra tag de override (o {@code \r} desfaria a
     * formatação dela). Texto transparente com LETRAS (efeito de digitação
     * {@code M{\alpha&HFF&}iach}) fica intacto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tirar texto, tirar espaçador de fala formatada ou
     * deixar o par, reprova; {@code null} entra e sai.
     */
    @Test
    void removerEspacadorInvisivelTiraSoOParTransparenteDePontuacao() {
        assertEquals("When we got separated, we worried \\Nabout what might happen, but...",
            mascarador.removerEspacadorInvisivel(
                "When we got separated, we worried \\N{\\fscx60\\alpha&HFF&}...{\\r}about what might happen, but..."));
        assertEquals("I do have my \\Nduties here—",
            mascarador.removerEspacadorInvisivel("I do have my \\N{\\fscx90\\alpha&HFF&}—{\\r}duties here—"));
        assertEquals("M{\\alpha&HFF&}iach Maf-",
            mascarador.removerEspacadorInvisivel("M{\\alpha&HFF&}iach Maf-"),
            "efeito de digitação: o miolo tem letras e não fecha com \\r");
        assertEquals("{\\alpha&HFF&}secret{\\r} text",
            mascarador.removerEspacadorInvisivel("{\\alpha&HFF&}secret{\\r} text"),
            "texto transparente com letras não é espaçador");
        assertEquals("{\\i1}Wait \\N{\\fscx60\\alpha&HFF&}...{\\r}now",
            mascarador.removerEspacadorInvisivel("{\\i1}Wait \\N{\\fscx60\\alpha&HFF&}...{\\r}now"),
            "com outra tag o \\r desfaria o itálico: fica como está");
        assertNull(mascarador.removerEspacadorInvisivel(null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução sem o espaçador invisível passa no portão de estrutura;
     * sem isto a fala volta em inglês.
     *
     * <p>INVARIANTES DO DOMÍNIO: aceitar o original inteiro OU o original sem o par; nunca a
     * metade — manter o {@code \alpha&HFF&} sem o {@code {\r}} deixaria o resto da fala
     * invisível. A quebra {@code \N} continua obrigatória.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: aceitar meio par ou quebra perdida reprova.
     */
    @Test
    void espacadorInvisivelPodeSairMasNuncaPelaMetade() {
        String original = "When we got separated, we worried \\N{\\fscx60\\alpha&HFF&}...{\\r}about it...";
        assertTrue(mascarador.preservaEstruturaOriginal(original,
            "Quando nos separamos, ficamos \\Npreocupados..."));
        assertTrue(mascarador.preservaEstruturaOriginal(original,
            "Quando nos separamos, ficamos \\N{\\fscx60\\alpha&HFF&}...{\\r}preocupados..."));
        assertFalse(mascarador.preservaEstruturaOriginal(original,
            "Quando nos separamos, ficamos \\N{\\fscx60\\alpha&HFF&}...preocupados..."),
            "sem o \\r o resto da fala some da tela");
        assertFalse(mascarador.preservaEstruturaOriginal(original,
            "Quando nos separamos, ficamos preocupados..."),
            "a quebra continua sendo estrutura");
    }

    @Test
    void rejeitaCacheQueCriaOuReordenaEstrutura() {
        String original = "{\\i1}Wait!{\\i0}";

        assertFalse(mascarador.preservaEstruturaOriginal(
            original, "{\\i0}Espere!{\\i1}"));
        assertFalse(mascarador.preservaEstruturaOriginal(
            original, "{\\i1}Espere!\\NAgora!{\\i0}"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede que desenhos vetoriais ASS sejam enviados
     * ao revisor linguístico como se fossem falas em inglês.
     * <p>INVARIANTES DO DOMÍNIO: modo de desenho {@code \\p1} não contém texto
     * traduzível, mesmo quando seus comandos usam letras ASCII.
     * <p>COMPORTAMENTO EM CASO DE FALHA: classificação verdadeira reprova o teste.
     */
    @Test
    void ignoraDesenhoVetorialAss() {
        assertFalse(mascarador.contemTextoTraduzivel(
            "{\\blur2\\p1\\c&H161414&}m 0 0 l 1440 0 1440 1080 0 1080"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um índice de marcador absurdo alucinado pelo LLM
     * ({@code [[TAG9999999999999]]}) não pode estourar {@code NumberFormatException} e
     * abortar o episódio/arquivo inteiro — deve cair no caminho gracioso de alucinação.
     */
    @Test
    void desmascararComIndiceGiganteTrataComoAlucinacao() {
        assertThrows(AlucinacaoDetectadaException.class,
            () -> mascarador.desmascarar("Ola [[TAG9999999999999]]", List.of("{\\i1}")),
            "indice fora do range deve virar AlucinacaoDetectadaException, nao NumberFormatException");
    }

    @Test
    void marcadoresPreservadosComIndiceGiganteRetornaFalseSemLancar() {
        assertFalse(mascarador.marcadoresPreservados("[[TAG0]]x", "[[TAG9999999999999]]x"),
            "indice absurdo deve reprovar retornando false, sem lancar");
    }
}

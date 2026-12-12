package org.traducao.projeto.qualidadeTraducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: fixa por regressão o contrato do {@link IsoladorQuebraDialogo} —
 * isolar o {@code \N} mid-sentence do diálogo antes do LLM e reaplicá-lo depois — sem
 * depender de rede, LLM ou legenda real.
 *
 * <p>INVARIANTES DO DOMÍNIO: só quebra mid-sentence é isolada; borda é preservada; a
 * reaplicação reinsere a mesma quantidade de quebras; ambos os métodos são puros.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer desvio de contagem, de gate de borda ou de
 * reaplicação reprova a suíte.
 */
class IsoladorQuebraDialogoTest {

    private final IsoladorQuebraDialogo isolador = new IsoladorQuebraDialogo();

    @Test
    @DisplayName("\\N no meio da frase vira espaço e conta 1 quebra")
    void quebraNoMeioViraEspacoEConta() {
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("put up \\Nwith this");

        assertEquals("put up with this", r.textoSemQuebra());
        assertEquals(1, r.quebras());
    }

    @Test
    @DisplayName("\\N mid-sentence preservando a tag {\\q2} de estilo no início")
    void quebraNoMeioComTagDeEstiloNoInicio() {
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("{\\q2}give \\Nhim the classic");

        assertEquals("{\\q2}give him the classic", r.textoSemQuebra());
        assertEquals(1, r.quebras());
    }

    @Test
    @DisplayName("texto sem \\N é devolvido intacto com zero quebras")
    void semQuebraDevolveIntacto() {
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("{\\i1}Ola mundo");

        assertEquals("{\\i1}Ola mundo", r.textoSemQuebra());
        assertEquals(0, r.quebras());
    }

    @Test
    @DisplayName("\\N de borda (sem texto depois) é estrutural e não é isolado")
    void quebraDeBordaNaoEhIsolada() {
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("A flor floresce\\N");

        assertEquals("A flor floresce\\N", r.textoSemQuebra());
        assertEquals(0, r.quebras());
    }

    @Test
    @DisplayName("dois \\N mid-sentence contam 2 quebras")
    void doisMidSentenceContamDois() {
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("um \\Ndois \\Ntres");

        assertEquals("um dois tres", r.textoSemQuebra());
        assertEquals(2, r.quebras());
    }

    @Test
    @DisplayName("reaplicar insere 1 \\N perto do meio, em fronteira de palavra")
    void reaplicarInsereUmaQuebraNoMeio() {
        String r = isolador.reaplicar("Por que temos que aguentar isso", 1);

        assertEquals(1, contarQuebras(r), "deve ter exatamente uma quebra");
        assertFalse(r.contains("  "), "não deve deixar espaço duplo");
        assertTrue(r.replace("\\N", " ").equals("Por que temos que aguentar isso"),
            "removendo a quebra deve voltar ao texto original");
    }

    @Test
    @DisplayName("reaplicar com zero quebras é no-op")
    void reaplicarZeroEhNoOp() {
        assertEquals("texto qualquer", isolador.reaplicar("texto qualquer", 0));
    }

    @Test
    @DisplayName("reaplicar sem espaço disponível devolve o texto inalterado")
    void reaplicarSemEspacoDevolveInalterado() {
        assertEquals("palavraunica", isolador.reaplicar("palavraunica", 1));
    }

    @Test
    @DisplayName("isolar preserva espaço duplo pré-existente ao isolar quebra mid-sentence")
    void isolarPreservaEspacoDuploPreExistente() {
        // O espaço duplo em "A  B" é do original, não foi criado pela remoção do \N;
        // isolar a quebra não pode colapsar espaçamento não relacionado.
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("A  B \\Ncontinua");

        assertEquals("A  B continua", r.textoSemQuebra());
        assertEquals(1, r.quebras());
    }

    @Test
    @DisplayName("isolar+reaplicar preserva o texto visível (round-trip da quebra)")
    void roundTripPreservaTextoVisivel() {
        String original = "Why do we have to put up \\Nwith this";
        IsoladorQuebraDialogo.FalaIsolada isolada = isolador.isolar(original);
        String reaplicado = isolador.reaplicar(isolada.textoSemQuebra(), isolada.quebras());

        assertEquals(1, contarQuebras(reaplicado));
        assertEquals("Why do we have to put up with this", reaplicado.replace("\\N", " "));
    }

    @Test
    @DisplayName("#10: \\N ladeado por espaço nos dois lados não cria espaço duplo")
    void quebraComEspacoDosDoisLadosNaoDobra() {
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("Oi \\N tchau");

        assertEquals("Oi tchau", r.textoSemQuebra());
        assertEquals(1, r.quebras());
        assertFalse(r.textoSemQuebra().contains("  "), "não pode criar espaço duplo no ponto da quebra");
    }

    @Test
    @DisplayName("#8: escape estrutural (\\h) antes do \\N inicial não é contado como texto (quebra de borda preservada)")
    void escapeEstruturalNaoContaComoTexto() {
        // '\h' é espaço rígido estrutural; o 'h' NÃO pode contar como texto humano, senão o
        // \N inicial vira mid-sentence e é removido indevidamente.
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("\\h\\NOla mundo bonito");

        assertEquals("\\h\\NOla mundo bonito", r.textoSemQuebra());
        assertEquals(0, r.quebras());
    }

    @Test
    @DisplayName("#9: reaplicar não insere \\N dentro de uma tag {...} com espaço interno")
    void reaplicarNaoQuebraDentroDeTag() {
        String r = isolador.reaplicar("{\\pos(20 50)}Oi ai", 1);

        assertEquals(1, contarQuebras(r));
        assertTrue(r.contains("{\\pos(20 50)}"), "a tag com espaço interno deve permanecer intacta");
        assertEquals("{\\pos(20 50)}Oi\\Nai", r);
    }

    @Test
    @DisplayName("reaplicar não escolhe espaço logo antes de pontuação (evita \\N órfão: 'aaaa\\N,')")
    void reaplicarNaoQuebraAntesDePontuacao() {
        // O LLM às vezes emite 'palavra , resto' (espaço antes da vírgula). reaplicar não pode
        // escolher esse espaço e produzir 'palavra\N,' — vírgula órfã no início da próxima linha.
        // Deve preferir o espaço DEPOIS da vírgula, mantendo a pontuação colada à palavra.
        String r = isolador.reaplicar("aaaa , bbbb", 1);

        assertEquals(1, contarQuebras(r));
        assertFalse(r.contains("\\N,"), "não pode deixar a vírgula órfã no início da linha");
        assertEquals("aaaa ,\\Nbbbb", r);
    }

    @Test
    @DisplayName("\\n (quebra suave) no meio da frase também é isolada e lembra que era suave")
    void quebraSuaveNoMeioEhIsoladaComMarcaSuave() {
        // Caso real do Endless Waltz (12/12/2026): 425 falas ficaram em inglês por este \n.
        IsoladorQuebraDialogo.FalaIsolada r =
            isolador.isolar("A group of Colony citizens\\nhostile toward the Alliance");

        assertEquals("A group of Colony citizens hostile toward the Alliance", r.textoSemQuebra());
        assertEquals(1, r.quebras());
        assertEquals(IsoladorQuebraDialogo.QUEBRA_SUAVE, r.marca());
    }

    @Test
    @DisplayName("\\n de borda é estrutural e fica intocado (mesma fronteira do \\N)")
    void quebraSuaveDeBordaNaoEhIsolada() {
        IsoladorQuebraDialogo.FalaIsolada fim = isolador.isolar("A flor floresce\\n");
        IsoladorQuebraDialogo.FalaIsolada inicio = isolador.isolar("{\\i1}\\nA flor");

        assertEquals("A flor floresce\\n", fim.textoSemQuebra());
        assertEquals(0, fim.quebras());
        assertEquals("{\\i1}\\nA flor", inicio.textoSemQuebra());
        assertEquals(0, inicio.quebras());
    }

    @Test
    @DisplayName("\\h (espaço rígido) não é quebra e não é isolado")
    void espacoRigidoNaoEhQuebra() {
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("Mobile\\hSuit");

        assertEquals("Mobile\\hSuit", r.textoSemQuebra());
        assertEquals(0, r.quebras());
    }

    @Test
    @DisplayName("fala mista \\N + \\n volta com quebra dura (comportamento anterior)")
    void falaMistaVoltaComQuebraDura() {
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("um dois\\ntres quatro\\Ncinco seis");

        assertEquals(2, r.quebras());
        assertEquals(IsoladorQuebraDialogo.QUEBRA_DURA, r.marca());
    }

    @Test
    @DisplayName("borda \\n mantida e \\N do meio isolado: a borda conserva o seu tipo")
    void bordaSuaveConservaOTipoQuandoOMeioEhDuro() {
        IsoladorQuebraDialogo.FalaIsolada r = isolador.isolar("um dois\\Ntres\\n");

        assertEquals("um dois tres\\n", r.textoSemQuebra());
        assertEquals(1, r.quebras());
        assertEquals(IsoladorQuebraDialogo.QUEBRA_DURA, r.marca());
    }

    @Test
    @DisplayName("reaplicar com a fala isolada suave insere \\n, nunca \\N")
    void reaplicarSuaveInsereQuebraSuave() {
        IsoladorQuebraDialogo.FalaIsolada isolada = isolador.isolar("aaaa bbbb\\ncccc dddd");

        String r = isolador.reaplicar("xxxx yyyy zzzz wwww", isolada);

        assertEquals("xxxx yyyy\\nzzzz wwww", r);
        assertEquals(0, contarQuebras(r));
    }

    @Test
    @DisplayName("reaplicar suave não duplica quando o episódio já juntou as partes com \\N")
    void reaplicarSuaveNaoDuplicaQuebraDaJuncao() {
        IsoladorQuebraDialogo.FalaIsolada isolada = isolador.isolar("aaaa bbbb\\ncccc dddd");

        String r = isolador.reaplicar("xxxx yyyy\\Nzzzz wwww", isolada);

        assertEquals("xxxx yyyy\\Nzzzz wwww", r);
    }

    @Test
    @DisplayName("reaplicar sem tipo continua inserindo \\N (contrato antigo intacto)")
    void reaplicarSemTipoContinuaDuro() {
        assertEquals("xxxx yyyy\\Nzzzz wwww", isolador.reaplicar("xxxx yyyy zzzz wwww", 1));
        assertEquals("xxxx yyyy\\Nzzzz wwww",
            isolador.reaplicar("xxxx yyyy zzzz wwww", new IsoladorQuebraDialogo.FalaIsolada("x", 1)));
    }

    private static int contarQuebras(String texto) {
        int n = 0;
        int i = texto.indexOf("\\N");
        while (i >= 0) {
            n++;
            i = texto.indexOf("\\N", i + 2);
        }
        return n;
    }
}

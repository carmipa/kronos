package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.traducao.application.AvaliadorTraducaoCache.MotivoRecusa;
import org.traducao.projeto.traducao.application.AvaliadorTraducaoCache.Veredicto;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que cada fala revisada no cache encontra o lugar dela na legenda, também depois
 * de a legenda mudar de numeração, e que a fala do programa continua no caminho comum.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem disco e sem modelo; ao lado de cada regra está o caso parecido que não pode
 * ser pego por ela.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: revisão perdida, trocada de fala ou sem aviso reprova.
 */
class RevisoesDoCacheTest {

    private static final BiFunction<String, String, Veredicto> ACEITA_TUDO = (original, traduzido) -> Veredicto.ACEITA;

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão vale na fala dela, com o texto exato, e quem escreveu fica registrado.
     * <p>INVARIANTES DO DOMÍNIO: vale até no evento que o seletor não manda traduzir; a entrada do programa, a
     * sem registro e a apagada não são revisão, e o evento delas segue para o reaproveitamento ou o modelo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão ignorada, ou fala comum tomada por revisão, reprova.
     */
    @Test
    @DisplayName("a revisão fica na fala dela; fala do programa, sem registro e apagada seguem o caminho comum")
    void revisaoFicaNaFalaDela() {
        List<EntradaCache> falas = List.of(revisao(1, "Run!", "{\\i1}Corre,  cara!"), doPrograma(2, "Hi", "Oi"),
            new EntradaCache(3, "Default", "Bye", "Tchau", "en", "pt-br"),
            new EntradaCache(4, "Default", "Wait", "", "en", "pt-br", AutoriaDaFala.REVISAO_HUMANA.name(), null),
            revisao(5, "♪ la", "♪ lá"));
        List<EventoLegenda> eventos = List.of(evento(1, "Run!"), evento(2, "Hi"), evento(3, "Bye"), evento(4, "Wait"),
            evento(5, "♪ la"));

        RevisoesDoCache revisoes = RevisoesDoCache.casar(falas, eventos, e -> e.indice() != 5, "pt-br");

        assertEquals("{\\i1}Corre,  cara!", revisoes.para(eventos.get(0)).traduzido());
        assertEquals(AutoriaDaFala.REVISAO_HUMANA, AutoriaDaFala.de(revisoes.para(eventos.get(0))));
        assertEquals("♪ lá", revisoes.para(eventos.get(4)).traduzido());
        for (int i : new int[] {1, 2, 3}) {
            assertNull(revisoes.para(eventos.get(i)), eventos.get(i).texto());
        }
        assertEquals(2, revisoes.mantidas().size());
        assertTrue(revisoes.semLugar().isEmpty());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: numa legenda SRT montada de pedaços, o número do bloco se repete. A revisão de uma
     * fala não pode sair em outra só porque as duas têm o mesmo número.
     * <p>INVARIANTES DO DOMÍNIO: o lugar da revisão é o número com o texto original, na primeira ou na segunda
     * vez em que o número aparece.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão publicada na fala errada, ou dada como sem lugar, reprova.
     */
    @Test
    @DisplayName("com o número do bloco repetido, cada revisão fica na fala do texto dela")
    void numeroRepetidoNaoTrocaAFala() {
        List<EventoLegenda> eventos = List.of(evento(5, "Hi"), evento(5, "Go away."), evento(7, "Wait"),
            evento(7, "Stop"));
        List<EntradaCache> falas = List.of(revisao(5, "Hi", "E aí"), doPrograma(5, "Go away.", "Vá embora."),
            revisao(7, "Stop", "Pare aí"));

        RevisoesDoCache revisoes = RevisoesDoCache.casar(falas, eventos, e -> true, "pt-br");

        assertEquals("E aí", revisoes.para(eventos.get(0)).traduzido());
        assertNull(revisoes.para(eventos.get(1)), "o número é o mesmo, a fala não");
        assertNull(revisoes.para(eventos.get(2)));
        assertEquals("Pare aí", revisoes.para(eventos.get(3)).traduzido());
        assertTrue(revisoes.semLugar().isEmpty());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que a pessoa mudou sem preencher a autoria também é dela.
     * <p>INVARIANTES DO DOMÍNIO: a impressão gravada pelo programa não bate mais com o texto; a mesma entrada
     * sem a mudança continua do programa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: edição à mão ignorada reprova.
     */
    @Test
    @DisplayName("a fala editada à mão, sem marcar a autoria, é revisão")
    void falaEditadaAMaoEhRevisao() {
        EntradaCache intacta = doPrograma(1, "Hi", "Oi");
        EntradaCache editada = new EntradaCache(2, "Default", "Bye", "Até!", "en", "pt-br", null,
            AutoriaDaFala.impressaoDe("Bye", "Tchau"));
        List<EventoLegenda> eventos = List.of(evento(1, "Hi"), evento(2, "Bye"));

        RevisoesDoCache revisoes = RevisoesDoCache.casar(List.of(intacta, editada), eventos, e -> true, "pt-br");

        assertNull(revisoes.para(eventos.get(0)));
        assertEquals("Até!", revisoes.para(eventos.get(1)).traduzido());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda ganhou linhas no começo e todos os números andaram; a revisão acompanha a
     * fala.
     * <p>INVARIANTES DO DOMÍNIO: procura o mesmo original no evento mais próximo que ainda não tem tradução
     * própria, e o que tem não é trocado, mesmo mais perto; posição e estilo passam a ser os do evento, e a
     * revisão que já está no lugar não é deslocada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão presa ao número antigo, ou em cima de outra fala, reprova.
     */
    @Test
    @DisplayName("com a legenda renumerada, a revisão acompanha a fala e leva a posição e o estilo novos")
    void revisaoAcompanhaAFalaRenumerada() {
        List<EntradaCache> falas = List.of(revisao(1, "Run!", "Corre!"), revisao(9, "Stop", "Pare aí"),
            revisao(10, "Hey", "Ei, você"), doPrograma(11, "Stop", "Pare"));
        EventoLegenda comTraducao = evento(11, "Stop");
        EventoLegenda longe = evento(2, "Stop");
        EventoLegenda perto = new EventoLegenda(12, "Dialogue", "Italico", "", "Stop");
        List<EventoLegenda> eventos = List.of(evento(1, "Another line"), longe, evento(3, "Run!"), evento(10, "Hey"),
            comTraducao, perto);

        RevisoesDoCache revisoes = RevisoesDoCache.casar(falas, eventos, e -> true, "pt-br");

        assertNull(revisoes.para(eventos.get(0)), "outro texto no mesmo número é outra fala");
        assertEquals("Corre!", revisoes.para(eventos.get(2)).traduzido());
        assertEquals("Ei, você", revisoes.para(eventos.get(3)).traduzido());
        assertNull(revisoes.para(comTraducao), "a vez que o programa já traduziu fica com a tradução dela");
        EntradaCache mudou = revisoes.para(perto);
        assertEquals(new EntradaCache(12, "Italico", "Stop", "Pare aí", "en", "pt-br",
            AutoriaDaFala.REVISAO_HUMANA.name(), null), mudou);
        assertTrue(revisoes.semLugar().isEmpty());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma fala dita duas vezes sai igual quando só existe a revisão dela, mas a vez
     * que o programa traduziu por conta própria não é trocada.
     * <p>INVARIANTES DO DOMÍNIO: a tradução do programa para o mesmo original, em qualquer posição, devolve ao
     * caminho comum o evento sem tradução própria; o evento que o seletor não traduz não recebe nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: repetição inconsistente, ou tradução do programa trocada, reprova.
     */
    @Test
    @DisplayName("a fala repetida recebe a revisão quando só ela existe; com tradução do programa, segue o caminho comum")
    void falaRepetidaRecebeARevisao() {
        List<EventoLegenda> eventos = List.of(evento(1, "Run!"), evento(2, "Run!"), evento(3, "Run!"), evento(4, "Hi"),
            evento(5, "Hi"), evento(6, "Hi"));
        List<EntradaCache> falas = List.of(revisao(1, "Run!", "Corre!"), revisao(4, "Hi", "E aí"),
            doPrograma(5, "Hi", "Oi"));

        RevisoesDoCache revisoes = RevisoesDoCache.casar(falas, eventos, e -> e.indice() != 3, "pt-br");

        assertEquals("Corre!", revisoes.para(eventos.get(1)).traduzido());
        assertNull(revisoes.para(eventos.get(2)), "o seletor não traduz este evento");
        assertEquals("E aí", revisoes.para(eventos.get(3)).traduzido());
        assertNull(revisoes.para(eventos.get(4)), "esta vez tem tradução própria do programa");
        assertNull(revisoes.para(eventos.get(5)), "há tradução do programa para este original");
        assertEquals(3, revisoes.textosDistintosCom(Set.of("Hi", "Bye")), "Run!, Hi e Bye, uma vez cada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão que não serve mais à legenda não é publicada em outra fala nem some
     * calada.
     * <p>INVARIANTES DO DOMÍNIO: original mudado, fala retirada e idioma diferente ficam sem lugar; maiúsculas
     * no idioma não contam; a repetição retirada cujo texto continua em outro evento não é perda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão publicada no idioma errado, ou sumida sem aviso, reprova.
     */
    @Test
    @DisplayName("original mudado e outro idioma ficam sem lugar; maiúsculas no idioma não contam")
    void revisaoSemLugarNaoEhPublicada() {
        EntradaCache mudou = revisao(1, "Run!", "Corre!");
        EntradaCache espanhol = new EntradaCache(2, "Default", "Hi", "Hola", "en", "es",
            AutoriaDaFala.REVISAO_HUMANA.name(), null);
        EntradaCache maiusculas = new EntradaCache(3, "Default", "Bye", "Até!", "en", "PT-BR",
            AutoriaDaFala.REVISAO_HUMANA.name(), null);
        EntradaCache repetida = revisao(8, "Bye", "Até!");
        List<EventoLegenda> eventos = List.of(evento(1, "Run, now!"), evento(2, "Hi"), evento(3, "Bye"));

        RevisoesDoCache revisoes = RevisoesDoCache.casar(List.of(mudou, espanhol, maiusculas, repetida), eventos,
            e -> true, "pt-br");

        assertNull(revisoes.para(eventos.get(0)));
        assertNull(revisoes.para(eventos.get(1)));
        assertEquals("Até!", revisoes.para(eventos.get(2)).traduzido());
        assertEquals(List.of(espanhol, mudou), revisoes.semLugar().stream()
            .sorted((a, b) -> b.indice() - a.indice()).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa fica sabendo do que foi feito com as revisões dela e do que convém
     * conferir.
     * <p>INVARIANTES DO DOMÍNIO: avisa a chave sem par e o que a conferência recusaria; não avisa a fala aceita
     * nem a mantida no original de propósito. A quebra de linha do texto citado sai escapada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso faltando, a mais ou partido em duas linhas reprova.
     */
    @Test
    @DisplayName("os avisos dizem quantas ficaram, o que conferir e onde está a cópia das que perderam o lugar")
    void avisosDizemOQueConferir() {
        BiFunction<String, String, Veredicto> conferencia = (original, traduzido) -> switch (original) {
            case "Numbers" -> new Veredicto(false, MotivoRecusa.NUMERO_DIVERGENTE, "12 virou 21");
            case "Sayla" -> new Veredicto(false, MotivoRecusa.IGUAL_AO_ORIGINAL, "igual");
            default -> Veredicto.ACEITA;
        };
        EntradaCache inferida = new EntradaCache(5, "Default", "Fine", "Tudo bem", "en", "pt-br",
            AutoriaDaFala.REVISAO_INFERIDA.name(), null);
        List<EntradaCache> falas = List.of(revisao(1, "Numbers", "Vinte\ne um"), revisao(2, "Sayla", "Sayla"),
            revisao(3, "Go", "{\\i1Vai"), revisao(4, "Old", "Velha"), inferida);
        List<EventoLegenda> eventos = List.of(evento(1, "Numbers"), evento(2, "Sayla"), evento(3, "Go"),
            evento(5, "Fine"));
        List<String> log = new ArrayList<>();
        List<String> painel = new ArrayList<>();

        RevisoesDoCache.casar(falas, eventos, e -> true, "pt-br").avisar("Ep 01.ass", conferencia,
            Path.of("kronos", "copia.json"), (linha, curta) -> {
                log.add(linha);
                painel.add(curta);
            });

        assertEquals(log, painel);
        assertEquals(5, log.size(), log.toString());
        assertTrue(log.get(0).startsWith("Ep 01.ass: 4 fala(s) revisada(s) por você mantida(s) como estão no cache "
            + "(1 reconhecida(s) pelo histórico do arquivo)"), log.get(0));
        assertTrue(log.get(0).endsWith("; 2 com aviso."), log.get(0));
        assertTrue(log.get(1).contains("evento 1:") && log.get(1).contains("motivo NUMERO_DIVERGENTE (12 virou 21)")
            && log.get(1).contains("Revisão: \"Vinte\\u" + "000Ae um\""), log.get(1));
        assertTrue(log.get(2).contains("evento 3:") && log.get(2).contains("sem par"), log.get(2));
        assertTrue(log.get(3).contains("1 fala(s) revisada(s) por você não têm mais lugar")
            && log.get(3).endsWith(": kronos/copia.json"), log.get(3));
        assertTrue(log.get(4).contains("antigo evento 4") && log.get(4).contains("Revisão: \"Velha\". Original: \"Old\""),
            log.get(4));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um arquivo com muitos avisos não empurra os outros episódios para fora do painel.
     * <p>INVARIANTES DO DOMÍNIO: o log recebe todos; o painel, até o teto, e depois quantos faltaram. Cache sem
     * revisões não escreve nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso perdido do log, ou painel sem teto, reprova.
     */
    @Test
    @DisplayName("o painel recebe até o teto de avisos e o log recebe todos")
    void painelTemTeto() {
        int teto = ProcessarArquivoUseCase.MAX_REGISTROS_DO_CACHE_NO_PAINEL;
        List<EntradaCache> falas = new ArrayList<>();
        for (int i = 1; i <= teto + 3; i++) {
            falas.add(revisao(i, "Fala " + i, "Texto " + i));
        }
        List<String> log = new ArrayList<>();
        List<String> painel = new ArrayList<>();

        RevisoesDoCache.casar(falas, List.of(), e -> true, "pt-br").avisar("Ep 01.ass", ACEITA_TUDO, Path.of("copia"),
            (linha, curta) -> {
                log.add(linha);
                painel.add(curta);
            });
        RevisoesDoCache.casar(List.of(doPrograma(1, "Hi", "Oi")), List.of(evento(1, "Hi")), e -> true, "pt-br")
            .avisar("Ep 02.ass", ACEITA_TUDO, null, (linha, curta) -> log.add("não devia: " + linha));

        assertEquals(1 + teto + 3 + 1, log.size());
        assertEquals(1 + teto + 1, painel.stream().filter(Objects::nonNull).count());
        assertTrue(log.getLast().contains("mais 3 aviso(s)"), log.getLast());
        assertFalse(log.getLast().contains("não devia"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala que a pessoa escreveu e marcou no cache.
     * <p>INVARIANTES DO DOMÍNIO: autoria preenchida e sem impressão, como fica quem edita o arquivo à mão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static EntradaCache revisao(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "Default", original, traduzido, "en", "pt-br",
            AutoriaDaFala.REVISAO_HUMANA.name(), null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala que o programa gravou e ninguém mudou.
     * <p>INVARIANTES DO DOMÍNIO: a impressão bate com os dois textos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static EntradaCache doPrograma(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "Default", original, traduzido, "en", "pt-br", null,
            AutoriaDaFala.impressaoDe(original, traduzido));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um evento de diálogo da legenda.
     * <p>INVARIANTES DO DOMÍNIO: estilo Default e prefixo vazio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static EventoLegenda evento(int indice, String texto) {
        return new EventoLegenda(indice, "Dialogue", "Default", "", texto);
    }
}

package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.application.VerificadorIdentificadorNumerico;
import org.traducao.projeto.qualidadeTraducao.domain.LoreAtivaPort;
import org.traducao.projeto.traducao.application.AvaliadorTraducaoCache.MotivoRecusa;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;

/**
 * PROPÓSITO DE NEGÓCIO: fixa por regressão a política de reuso de cache e a validação
 * final do {@link AvaliadorTraducaoCache} (FASE F, R5), garantindo que a decomposição não
 * altere quando uma tradução pode ser reusada ou por que uma fala permanece pendente.
 *
 * <p>INVARIANTES DO DOMÍNIO: usa os colaboradores reais ({@link MascaradorTags},
 * {@link DetectorTraducaoIdenticaService} sobre uma lore vazia, {@link ValidadorTraducaoService})
 * com entradas escolhidas para exercitar cada ramo; sem rede, LM Studio, sleep ou dependência
 * temporal.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer desvio de reuso/motivo reprova a suíte.
 */
class AvaliadorTraducaoCacheTest {

    private static final class LoreVazia implements LoreAtivaPort {
        @Override public Set<String> termosProtegidosAtivos() { return Set.of(); }
        @Override public String obterLoreAtiva() { return ""; }
    }

    private final AvaliadorTraducaoCache avaliador = new AvaliadorTraducaoCache(
        new MascaradorTags(),
        new DetectorTraducaoIdenticaService(new LoreVazia()),
        new ValidadorTraducaoService(LoreAtivaFake.vazia()),
        new VerificadorIdentificadorNumerico(LoreAtivaFake.vazia()),
                new RemovedorItalico(),
        new RestauradorFalaIdenticaSemItalico(new MascaradorTags(),
            new DetectorTraducaoIdenticaService(new LoreVazia()),
            new DescarteItalicoUltimoRecurso(), new LoreVazia()));

    /**
     * PROPÓSITO DE NEGÓCIO: tradução ausente nunca é reaproveitada.
     * <p>INVARIANTES DO DOMÍNIO: {@code null} e branco degradam para não-reuso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reuso de vazio reprova.
     */
    @Test
    void traducaoNulaOuVaziaNaoEhReaproveitavel() {
        assertFalse(avaliador.isCacheReaproveitavel("Hello", null));
        assertFalse(avaliador.isCacheReaproveitavel("Hello", "   "));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a régua estrita da identidade, que o caso de uso usa para saber quando
     * descartar a entrada do cache não muda o texto publicado, só deixa passar diferença de espaços.
     * <p>INVARIANTES DO DOMÍNIO: espaço nas pontas, espaço repetido e tabulação no meio não contam;
     * pontuação final, aspas de envelope e tag contam; {@code null} vale texto vazio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tratar como igual o valor que muda a pontuação, ganha aspas
     * ou tag, ou como diferente o que só muda espaços, reprova.
     */
    @Test
    void reguaEstritaDaIdentidadeSoIgnoraEspacos() {
        String fonte = "Você não vai sair daqui agora.";
        assertTrue(avaliador.igualAoOriginalSemContarEspacos(fonte, "  Você não  vai sair daqui agora. "));
        assertTrue(avaliador.igualAoOriginalSemContarEspacos(fonte, "Você não vai\tsair daqui agora."));
        assertFalse(avaliador.igualAoOriginalSemContarEspacos(fonte, "Você não vai sair daqui agora!"));
        assertFalse(avaliador.igualAoOriginalSemContarEspacos(fonte, "\"Você não vai sair daqui agora.\""));
        assertFalse(avaliador.igualAoOriginalSemContarEspacos(fonte, "{\\an8}Você não vai sair daqui agora."));
        assertTrue(avaliador.igualAoOriginalSemContarEspacos(null, ""));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tradução que perdeu/alterou tags do original não é reusada.
     * <p>INVARIANTES DO DOMÍNIO: divergência estrutural de tags invalida o cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reuso com tags divergentes reprova.
     */
    @Test
    void tagsDivergentesNaoSaoReaproveitaveis() {
        // VEICULO trocado em 22/08/2026: o itálico deixou de ser divergência por decisão de
        // produto (RemovedorItalico). A posição continua sendo, e é o que este teste guarda.
        assertFalse(avaliador.isCacheReaproveitavel("{\\pos(10,20)}Oi", "Oi"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tradução PT-BR bem-formada e distinta do original é reusável.
     * <p>INVARIANTES DO DOMÍNIO: estrutura preservada + validação limpa habilitam o reuso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: negar reuso de tradução válida reprova.
     */
    @Test
    void traducaoValidaEhReaproveitavel() {
        assertTrue(avaliador.isCacheReaproveitavel("Hello", "Olá"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: entrada de cache com parêntese que o original não tem ("cansado(a)", glosa
     * do modelo) volta ao modelo em vez de ser reaproveitada — é o caminho que conserta as 95 entradas
     * medidas em 08/10/2026 na próxima execução.
     * <p>INVARIANTES DO DOMÍNIO: parêntese que o original já tinha não é invenção e segue reaproveitado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reaproveitar a entrada com parêntese inventado reprova.
     */
    @Test
    void parenteseInventadoNoCacheVoltaAoModelo() {
        assertFalse(avaliador.isCacheReaproveitavel("I'm relieved.", "Estou aliviado(a)."));
        assertFalse(avaliador.isCacheReaproveitavel("A pursuer?!", "A pursuer?! (Perseguidor?!)"));
        assertTrue(avaliador.isCacheReaproveitavel("Ready (for real)?", "Pronto (de verdade)?"));
        assertTrue(avaliador.isCacheReaproveitavel("I'm relieved.", "Que alívio."));
        // a barra de gênero é a mesma alternativa; a barra que não é alternativa segue reaproveitada
        assertFalse(avaliador.isCacheReaproveitavel("I'm just tired.", "Estou só cansada/o."));
        assertTrue(avaliador.isCacheReaproveitavel("We're going 300 kph!", "Estamos a 300 km/h!"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a tradução é idêntica ao original, o reuso só ocorre se o
     * {@link DetectorTraducaoIdenticaService} autorizar (nome próprio) — não para palavra
     * conversacional em inglês.
     * <p>INVARIANTES DO DOMÍNIO: "Naruto" idêntico é mantido; "hello" idêntico é rejeitado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: inverter qualquer um dos casos reprova.
     */
    @Test
    void originalIdenticoReaproveitavelSomenteQuandoDetectorAutoriza() {
        assertTrue(avaliador.isCacheReaproveitavel("Naruto", "Naruto"),
            "nome próprio idêntico deve ser mantido");
        assertFalse(avaliador.isCacheReaproveitavel("hello", "hello"),
            "palavra inglesa comum idêntica não é tradução");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tradução que o validador acusa como resíduo em inglês não é reusada.
     * <p>INVARIANTES DO DOMÍNIO: {@code AlucinacaoDetectadaException} do validador vira não-reuso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reusar resíduo reprova.
     */
    @Test
    void residuoDetectadoPeloValidadorNaoEhReaproveitado() {
        assertFalse(avaliador.isCacheReaproveitavel("algo", "the same"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: {@code motivoFalhaFinal} devolve a justificativa correta para cada
     * classe de falha e {@code null} para uma tradução válida.
     * <p>INVARIANTES DO DOMÍNIO: vazio, tags divergentes, texto não traduzido e resíduo têm
     * motivos distintos e estáveis.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer motivo divergente reprova.
     */
    @Test
    void motivoFalhaFinalRetornaMotivosEsperados() {
        assertEquals("resposta vazia", avaliador.motivoFalhaFinal("Hello", ""));
        assertEquals("tags ASS/SSA ou quebras de linha divergentes do original",
            avaliador.motivoFalhaFinal("{\\pos(10,20)}Oi", "Oi"));
        assertEquals("modelo devolveu o texto original sem tradução",
            avaliador.motivoFalhaFinal("hello", "hello"));
        assertTrue(avaliador.motivoFalhaFinal("algo", "the same").startsWith("Resíduo"),
            "resíduo em inglês deve devolver o diagnóstico do validador");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma tradução válida não tem motivo de falha.
     * <p>INVARIANTES DO DOMÍNIO: estrutura preservada + validação limpa devolvem {@code null}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: motivo não-nulo para tradução válida reprova.
     */
    @Test
    void traducaoValidaRetornaNullComoMotivo() {
        assertNull(avaliador.motivoFalhaFinal("Hello", "Olá"));
        // Comentário do fansub (bloco sem barra) é invisível: a tradução sem ele passa no portão
        // final. Antes, 291 falas da DanMachi S01 caíam para o inglês aqui (13/12/2026).
        assertNull(avaliador.motivoFalhaFinal("Thank you so much, Eina{-san}!", "Muito obrigado, Eina!"));
        // Espaçador invisível (recuo da 2ª linha) também pode sair: 31 de 40 na S03 caíam aqui.
        assertNull(avaliador.motivoFalhaFinal(
            "When we got separated, we worried \\N{\\fscx60\\alpha&HFF&}...{\\r}about it.",
            "Quando nos separamos, ficamos \\Npreocupados com isso."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o portão de estrutura não pode reprovar a tradução por ela não ter
     * o itálico que a regra de 22/08/2026 mandou tirar.
     *
     * <p>INVARIANTES DO DOMÍNIO: a comparação de tags entre original e tradução ignora o token
     * de itálico dos DOIS lados. Qualquer outra tag continua exigida na íntegra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprovando aqui, a fala é descartada e PUBLICADA EM
     * INGLÊS — foi o que aconteceu com 8 falas do 08th MS Team em 31/07/2026 e o que fez
     * nascer o {@link RestauradorFalaIdenticaSemItalico}. Com o itálico eliminado na origem,
     * seriam as 9.678 falas de diálogo em itálico do acervo.
     */
    @Test
    @DisplayName("Itálico removido na origem não conta como tag divergente")
    void italicoRemovidoNaoContaComoTagDivergente() {
        assertNull(avaliador.motivoFalhaFinal("{\\i1}Space.", "Espaço."),
            "a fala perdeu SÓ o itálico, que a regra manda tirar — não é estrutura divergente");
        assertNull(avaliador.motivoFalhaFinal("there's {\\i1}no love{\\i0} in this",
                "não há amor neste"),
            "o par de ênfase inteiro sai; a tradução não pode ser recusada por isso");
        assertNull(avaliador.motivoFalhaFinal("{\\q2\\i1}Hello", "{\\q2}Olá"),
            "bloco misto: sai o itálico, fica o \\q2 — e o portão aceita");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: CONTRA-CASO. Afrouxar o portão para o itálico não pode afrouxá-lo
     * para o resto — perder {@code \pos} ou {@code \N} muda o que se vê na tela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se este teste passar a devolver null, o portão parou
     * de guardar a formatação e a legenda sai corrompida sem ninguém perceber.
     */
    @Test
    @DisplayName("Perder tag que NÃO é itálico continua reprovando")
    void perderTagNaoItalicaContinuaReprovando() {
        assertNotNull(avaliador.motivoFalhaFinal("{\\pos(10,20)}Space.", "Espaço."),
            "posição perdida tem de reprovar");
        assertNotNull(avaliador.motivoFalhaFinal("Linha A\\NLinha B", "Linha A Linha B"),
            "quebra de linha perdida tem de reprovar");
        assertNotNull(avaliador.motivoFalhaFinal("{\\i1}Space.", "{\\i1}{\\b1}Espaço."),
            "tag INVENTADA pelo modelo tem de reprovar");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a entrada de cache da fala de dois locutores que perdeu a separação
     * (141 de 165 no cache real em 09/10/2026) não é reaproveitada — volta ao modelo por locutor.
     * <p>INVARIANTES DO DOMÍNIO: a certa continua reaproveitada; o portão FINAL não recusa a torta,
     * porque recusar ali devolveria a fala ao inglês (mesmo desenho da alternativa inventada).
     * <p>COMPORTAMENTO EM CASO DE FALHA: reaproveitar a torta, recusar a certa, ou o portão final
     * passar a recusar a torta, reprova.
     */
    @Test
    void falaDeLocutoresTortaNaoEhReaproveitadaMasNaoViraIngles() {
        String original = "- Why did you dodge?\\N- Yes.";
        assertFalse(avaliador.isCacheReaproveitavel(original, "Por que você\\Ndesviou? - Sim."),
            "a entrada torta do Reconguista foi reaproveitada");
        assertTrue(avaliador.isCacheReaproveitavel(original, "- Por que você desviou?\\N- Sim."),
            "CONTROLE: a tradução que manteve os locutores tem de ser reaproveitada");
        assertNull(avaliador.motivoFalhaFinal(original, "Por que você\\Ndesviou? - Sim."),
            "o portão final não pode recusar por isto: a fala voltaria ao inglês");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o veredicto diz o MOTIVO de cada recusa, para a 2.1 registrar a causa
     * antes de agir; a entrada legítima continua aceita, e o mesmo número com a unidade traduzida
     * também (controle de fronteira da divergência numérica).
     * <p>INVARIANTES DO DOMÍNIO: um código por regra; aceita não tem motivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: motivo trocado ou ausente reprova.
     */
    @Test
    void veredictoDizOMotivoDeCadaRecusa() {
        assertEquals(AvaliadorTraducaoCache.MotivoRecusa.VAZIA,
            avaliador.avaliarEntradaDoCache("Hello", null).motivo());
        assertEquals(AvaliadorTraducaoCache.MotivoRecusa.VAZIA,
            avaliador.avaliarEntradaDoCache("Hello", "   ").motivo());
        assertEquals(AvaliadorTraducaoCache.MotivoRecusa.TAGS_DIVERGENTES,
            avaliador.avaliarEntradaDoCache("{\\pos(10,20)}Oi", "Oi").motivo());
        assertEquals(AvaliadorTraducaoCache.MotivoRecusa.LOCUTORES_PERDIDOS,
            avaliador.avaliarEntradaDoCache("- Why did you dodge?\\N- Yes.", "Por que você\\Ndesviou? - Sim.").motivo());
        assertEquals(AvaliadorTraducaoCache.MotivoRecusa.IGUAL_AO_ORIGINAL,
            avaliador.avaliarEntradaDoCache("hello", "hello").motivo());
        assertEquals(AvaliadorTraducaoCache.MotivoRecusa.NUMERO_DIVERGENTE,
            avaliador.avaliarEntradaDoCache("We have 10 miles left.", "Faltam 16 km.").motivo());
        assertEquals(AvaliadorTraducaoCache.MotivoRecusa.ALTERNATIVA_INVENTADA,
            avaliador.avaliarEntradaDoCache("I'm just tired.", "Estou só cansada/o.").motivo());
        assertTrue(avaliador.avaliarEntradaDoCache("Naruto", "Naruto").aceita());
        assertTrue(avaliador.avaliarEntradaDoCache("We have 10 miles left.", "Faltam 10 milhas.").aceita(),
            "CONTROLE: o mesmo numero com a unidade traduzida e aceito");
        assertNull(avaliador.avaliarEntradaDoCache("Hello", "Olá").motivo());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o motivo da entrada igual ao original não diz que o modelo a devolveu:
     * a entrada pode ter sido revisada à mão.
     * <p>INVARIANTES DO DOMÍNIO: detalhe neutro quanto à autoria, com qualquer nome que se dê ao
     * modelo ("modelo", "LLM"), tanto na cópia exata quanto na cópia que só difere em aspas de envelope.
     * <p>COMPORTAMENTO EM CASO DE FALHA: detalhe que cita o modelo ou o LLM, em qualquer caixa, reprova.
     */
    @Test
    void motivoDaEntradaIgualAoOriginalNaoAtribuiAutoria() {
        for (String[] par : List.of(new String[] {"hello", "hello"},
                new String[] {"Hello there.", "\"Hello there.\""})) {
            String detalhe = avaliador.avaliarEntradaDoCache(par[0], par[1]).detalhe();
            assertNotNull(detalhe);
            String minusculo = detalhe.toLowerCase(Locale.ROOT);
            assertFalse(minusculo.contains("modelo") || minusculo.contains("llm"), detalhe);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha da tabela de decisão do reaproveitamento do cache: a entrada, a
     * decisão e o motivo esperados, e o porquê, escritos à mão a partir da regra, nunca copiados de
     * uma execução.
     * <p>INVARIANTES DO DOMÍNIO: aceita não tem motivo; recusada tem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: record sem validação própria; linha incoerente aparece como
     * divergência na comparação.
     */
    private record Caso(String original, String cache, boolean aceita, MotivoRecusa motivo, String porque) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tabela de decisão do reaproveitamento do cache, escrita à mão a partir das
     * regras: para cada entrada do cache, se ela é aceita e, se recusada, por qual motivo. A fala que
     * só difere do original em tags, aspas de envelope, pontuação final ou comentário do fansub é o
     * próprio original na régua do detector de fala idêntica, e sai como IGUAL_AO_ORIGINAL, não como
     * VALIDACAO; do outro lado da fronteira, nome, sigla e número iguais ao original continuam aceitos.
     * <p>INVARIANTES DO DOMÍNIO: a decisão de aceitar ou recusar é a mesma de antes; só o motivo da
     * fala igual ao original muda. O booleano de {@link AvaliadorTraducaoCache#isCacheReaproveitavel}
     * é conferido contra a mesma tabela, nunca contra o próprio avaliador.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova listando cada linha divergente com o esperado, o porquê
     * e o obtido.
     */
    @Test
    void tabelaDeDecisaoDoReaproveitamentoDoCache() {
        List<Caso> tabela = List.of(
            new Caso("Hello", null, false, MotivoRecusa.VAZIA, "entrada nula não é tradução"),
            new Caso("Hello", "   ", false, MotivoRecusa.VAZIA, "entrada só de espaços não é tradução"),
            new Caso("{\\pos(10,20)}Oi", "Oi", false, MotivoRecusa.TAGS_DIVERGENTES,
                "a posição perdida muda o que se vê na tela"),
            new Caso("- Why did you dodge?\\N- Yes.", "Por que você\\Ndesviou? - Sim.", false,
                MotivoRecusa.LOCUTORES_PERDIDOS, "a fala de dois locutores perdeu o travessão e a linha do primeiro"),
            new Caso("- Why did you dodge?\\N- Yes.", "- Por que você desviou?\\N- Sim.", true, null,
                "um travessão e uma linha por locutor, como no original"),
            new Caso("Hello there.", "Hello there.", false, MotivoRecusa.IGUAL_AO_ORIGINAL,
                "cópia exata de uma frase em inglês, que não é nome, sigla nem número"),
            new Caso("hello", "hello", false, MotivoRecusa.IGUAL_AO_ORIGINAL,
                "palavra inglesa comum não é nome próprio"),
            new Caso("Hello there.", "\"Hello there.\"", false, MotivoRecusa.IGUAL_AO_ORIGINAL,
                "o par de aspas que o original não tem não conta: é a mesma frase em inglês"),
            new Caso("A pursuer?!", "A pursuer?!!", false, MotivoRecusa.IGUAL_AO_ORIGINAL,
                "a pontuação final não conta: \"A pursuer?!!\" é o eco que o detector descreve"),
            new Caso("{\\i1}Hello there.{\\i0}", "Hello there.", false, MotivoRecusa.IGUAL_AO_ORIGINAL,
                "o itálico não conta: a fala sem ele é o mesmo inglês"),
            new Caso("Thank you, Bell{-kun}.", "Thank you, Bell.", false, MotivoRecusa.IGUAL_AO_ORIGINAL,
                "o comentário do fansub não conta: a fala sem ele é o mesmo inglês"),
            new Caso("Lieutenant Sanders", "Lieutenant Sanders", false, MotivoRecusa.IGUAL_AO_ORIGINAL,
                "\"lieutenant\" é palavra inglesa que a legenda tem de traduzir"),
            new Caso("Naruto", "Naruto", true, null, "nome próprio fica igual ao original"),
            new Caso("{\\i1}Naruto{\\i0}", "Naruto", true, null,
                "nome próprio que só perdeu o itálico continua igual e legítimo"),
            new Caso("GHQ", "GHQ", true, null, "sigla fica igual ao original"),
            new Caso("98! 97!", "98! 97!", true, null, "fala só de números não se traduz"),
            new Caso("We have 10 miles left.", "Faltam 16 km.", false, MotivoRecusa.NUMERO_DIVERGENTE,
                "o 10 do original sumiu e surgiu um 16"),
            new Caso("We have 10 miles left.", "Faltam 10 milhas.", true, null,
                "o mesmo número, com a unidade traduzida"),
            new Caso("algo", "the same", false, MotivoRecusa.VALIDACAO,
                "resíduo em inglês que não é cópia do original"),
            new Caso("No, sir!", "Sem tradução.", false, MotivoRecusa.VALIDACAO,
                "meta-resposta no lugar da fala"),
            new Caso("No... it's too late.", "Sim... é tarde demais.", false, MotivoRecusa.VALIDACAO,
                "polaridade invertida: o original responde que não"),
            new Caso("I'm relieved.", "Estou aliviado(a).", false, MotivoRecusa.ALTERNATIVA_INVENTADA,
                "alternativa de gênero entre parênteses que o original não tem"),
            new Caso("A pursuer?!", "A pursuer?! (Perseguidor?!)", false, MotivoRecusa.ALTERNATIVA_INVENTADA,
                "glosa entre parênteses que o original não tem"),
            new Caso("I'm just tired.", "Estou só cansada/o.", false, MotivoRecusa.ALTERNATIVA_INVENTADA,
                "alternativa de gênero com barra"),
            new Caso("Ready (for real)?", "Pronto (de verdade)?", true, null,
                "o parêntese já estava no original"),
            new Caso("We're going 300 kph!", "Estamos a 300 km/h!", true, null,
                "a barra da unidade não é alternativa de gênero"),
            new Caso("Hello", "Olá", true, null, "tradução de verdade"),
            new Caso("I'm relieved.", "Que alívio.", true, null, "tradução de verdade"));

        List<String> divergencias = new ArrayList<>();
        for (Caso caso : tabela) {
            AvaliadorTraducaoCache.Veredicto obtido = avaliador.avaliarEntradaDoCache(caso.original(), caso.cache());
            boolean booleano = avaliador.isCacheReaproveitavel(caso.original(), caso.cache());
            if (obtido.aceita() != caso.aceita() || obtido.motivo() != caso.motivo() || booleano != caso.aceita()) {
                divergencias.add("[" + caso.original() + "] -> [" + caso.cache() + "]: esperado "
                    + (caso.aceita() ? "aceita" : "recusa " + caso.motivo()) + " (" + caso.porque()
                    + "); obtido " + (obtido.aceita() ? "aceita" : "recusa " + obtido.motivo())
                    + ", booleano " + booleano);
            }
        }
        assertTrue(divergencias.isEmpty(), () -> divergencias.size() + " linha(s) divergente(s):\n"
            + String.join("\n", divergencias));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a recusa pela validação diz que a regra, escrita para a saída do modelo,
     * recusou o VALOR DO CACHE, que pode ter sido revisado à mão. A mensagem da regra continua no
     * detalhe para o diagnóstico, mas emoldurada: o "do LLM" que ela traz não vira autoria.
     * <p>INVARIANTES DO DOMÍNIO: motivo VALIDACAO; o detalhe começa pela moldura e traz a mensagem da
     * regra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: motivo trocado, ou mensagem da regra sem a moldura, reprova.
     */
    @Test
    void recusaPelaValidacaoDizQueARegraRecusouOValorDoCache() {
        String moldura = "regra de validação (escrita para a saída do modelo) recusou o valor do cache: ";
        AvaliadorTraducaoCache.Veredicto residuo = avaliador.avaliarEntradaDoCache("algo", "the same");
        assertEquals(MotivoRecusa.VALIDACAO, residuo.motivo());
        assertTrue(residuo.detalhe().startsWith(moldura) && residuo.detalhe().contains("Resíduo em inglês (\"the\"): "),
            residuo.detalhe());
        AvaliadorTraducaoCache.Veredicto meta = avaliador.avaliarEntradaDoCache("No, sir!", "Sem tradução.");
        assertEquals(MotivoRecusa.VALIDACAO, meta.motivo());
        assertTrue(meta.detalhe().startsWith(moldura) && meta.detalhe().contains("Recusa/meta-resposta"),
            meta.detalhe());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o detalhe da recusa por igualdade diz só o que o detector de fala idêntica
     * concluiu: que não classifica a fala como nome, sigla, número ou termo da lore. Não afirma o que a
     * fala é: "Lieutenant Sanders" é recusado porque "lieutenant" é palavra que a legenda tem de
     * traduzir, e "a fala não é nome" levaria o operador a cadastrar na lore um nome que já é nome.
     * <p>INVARIANTES DO DOMÍNIO: vale para a palavra inglesa comum, para o nome com patente e para a
     * cópia que só difere do original em aspas de envelope.
     * <p>COMPORTAMENTO EM CASO DE FALHA: detalhe que afirma o que a fala é, ou que não diz o que o
     * detector concluiu, reprova.
     */
    @Test
    void detalheDaRecusaPorIgualdadeDizOQueODetectorConcluiu() {
        for (String[] par : List.of(new String[] {"hello", "hello"},
                new String[] {"Lieutenant Sanders", "Lieutenant Sanders"},
                new String[] {"Hello there.", "\"Hello there.\""})) {
            String detalhe = avaliador.avaliarEntradaDoCache(par[0], par[1]).detalhe();
            assertNotNull(detalhe, () -> "sem recusa para " + par[0]);
            assertTrue(detalhe.contains("o detector de fala idêntica não a classifica como nome, sigla, "
                + "número ou termo que a lore manda manter"), detalhe);
            assertFalse(detalhe.contains("a fala não é nome"), detalhe);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o veredicto não admite combinação contraditória (aceita com motivo, recusa
     * sem motivo, aceita com detalhe), para que quem registra a recusa nunca receba um motivo que não
     * existe nem perca um que existe.
     * <p>INVARIANTES DO DOMÍNIO: aceita se e só se não há motivo; detalhe só acompanha recusa; recusa
     * sem detalhe é válida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: combinação contraditória construída, ou válida recusada, reprova.
     */
    @Test
    void veredictoContraditorioNaoEhConstruido() {
        assertThrows(IllegalArgumentException.class,
            () -> new AvaliadorTraducaoCache.Veredicto(true, MotivoRecusa.VAZIA, null), "aceita com motivo");
        assertThrows(IllegalArgumentException.class,
            () -> new AvaliadorTraducaoCache.Veredicto(false, null, "detalhe"), "recusa sem motivo");
        assertThrows(IllegalArgumentException.class,
            () -> new AvaliadorTraducaoCache.Veredicto(true, null, "detalhe"), "aceita com detalhe");
        assertThrows(IllegalArgumentException.class,
            () -> AvaliadorTraducaoCache.Veredicto.recusa(null, "detalhe"), "recusa sem motivo pela fábrica");
        assertTrue(new AvaliadorTraducaoCache.Veredicto(true, null, null).aceita());
        assertEquals(MotivoRecusa.VAZIA, new AvaliadorTraducaoCache.Veredicto(false, MotivoRecusa.VAZIA, null).motivo());
        assertEquals("x", AvaliadorTraducaoCache.Veredicto.recusa(MotivoRecusa.TAGS_DIVERGENTES, "x").detalhe());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os motivos estão na ordem em que a avaliação aplica as regras, e é nessa ordem
     * que o resumo do console os conta. A entrada que duas regras recusariam sai com o motivo da que
     * roda antes: resíduo em inglês com parêntese inventado é VALIDACAO, porque a validação roda antes
     * da alternativa inventada.
     * <p>INVARIANTES DO DOMÍNIO: ordem das constantes igual à ordem de avaliação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: constante fora de ordem, ou motivo de uma regra posterior,
     * reprova.
     */
    @Test
    void motivosSeguemAOrdemDeAvaliacao() {
        assertEquals(List.of(MotivoRecusa.VAZIA, MotivoRecusa.TAGS_DIVERGENTES, MotivoRecusa.LOCUTORES_PERDIDOS,
                MotivoRecusa.IGUAL_AO_ORIGINAL, MotivoRecusa.NUMERO_DIVERGENTE, MotivoRecusa.VALIDACAO,
                MotivoRecusa.ALTERNATIVA_INVENTADA),
            List.of(MotivoRecusa.values()));
        assertEquals(MotivoRecusa.VALIDACAO, avaliador.avaliarEntradaDoCache("algo", "the same (o mesmo)").motivo(),
            "resíduo e parêntese inventado: a validação roda antes da alternativa inventada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala de duas linhas cuja tradução, no cache, traz a quebra como
     * caractere de verdade (Enter digitado no JSON) tem a mesma estrutura do original: a gravação
     * troca essa quebra pela marca {@code \N}. Recusá-la jogaria fora uma tradução boa.
     * <p>INVARIANTES DO DOMÍNIO: LF, CR e CRLF contam como uma marca {@code \N}; a quebra na ponta do
     * texto não conta, porque a gravação a descarta. Vale no reaproveitamento e na validação final.
     * <p>COMPORTAMENTO EM CASO DE FALHA: recusa por estrutura diferente reprova.
     */
    @Test
    void quebraCruaNoCacheContaComoAQuebraDoOriginal() {
        String original = "He is coming.\\NHe is near.";
        for (String quebra : List.of("\n", "\r", "\r\n")) {
            String doCache = "Ele está chegando." + quebra + "Ele está perto.";
            assertEquals(AvaliadorTraducaoCache.Veredicto.ACEITA, avaliador.avaliarEntradaDoCache(original, doCache));
            assertNull(avaliador.motivoFalhaFinal(original, doCache));
        }
        assertEquals(AvaliadorTraducaoCache.Veredicto.ACEITA,
            avaliador.avaliarEntradaDoCache("He is near.", "Ele está perto.\n"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o outro lado da mesma fronteira. A fala de uma linha cuja tradução traz
     * quebra crua no meio sairia em duas linhas na tela; ela é recusada como já era a que traz a
     * marca {@code \N} a mais.
     * <p>INVARIANTES DO DOMÍNIO: mesmo motivo nos dois jeitos de escrever a quebra, no
     * reaproveitamento e na validação final.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada aceita, ou recusada por outro motivo, reprova.
     */
    @Test
    void quebraCruaQueOOriginalNaoTemEhRecusada() {
        String original = "He is coming and he is near.";
        for (String quebra : List.of("\\N", "\n", "\r", "\r\n")) {
            String doCache = "Ele está chegando" + quebra + "e está perto.";
            assertEquals(MotivoRecusa.TAGS_DIVERGENTES, avaliador.avaliarEntradaDoCache(original, doCache).motivo());
            assertEquals("tags ASS/SSA ou quebras de linha divergentes do original",
                avaliador.motivoFalhaFinal(original, doCache));
        }
    }
}
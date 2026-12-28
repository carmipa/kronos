package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.llm.domain.FalhaDaFala;
import org.traducao.projeto.llm.domain.MotivoDaRecusa;
import org.traducao.projeto.qualidadeTraducao.application.LoreAtivaFake;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;
import org.traducao.projeto.qualidadeTraducao.domain.MotivoReprovacao;
import org.traducao.projeto.traducao.domain.CategoriaConteudo;
import org.traducao.projeto.traducao.domain.CausaRaizPendencia;
import org.traducao.projeto.traducao.domain.ResumoPendencia;
import org.traducao.projeto.traducao.domain.exceptions.DivergenciaLinhasException;
import org.traducao.projeto.traducao.domain.exceptions.RequisicaoRecusadaPeloLlmException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: caracteriza a classificação estruturada de pendências que
 * alimenta o KPI da telemetria — causa-raiz (com precedência), balde de conteúdo e
 * consolidação —, travando o comportamento contra o texto livre ambíguo anterior.
 * <p>INVARIANTES DO DOMÍNIO: marcador corrompido vence eco; o balde vem do detector de
 * karaokê real; a consolidação soma falas por (categoria, causa).
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer classificação divergente reprova o teste.
 */
class ClassificadorPendenciaTelemetriaTest {

    private final ClassificadorPendenciaTelemetria classificador =
        new ClassificadorPendenciaTelemetria(new DetectorEfeitoKaraokeService());

    @Test
    void precedenciaMarcadoresVenceEco() {
        // O caso do overlap 2167 em 86: tag corrompida devolve o original e seria
        // contada também como eco. A causa-raiz real é o marcador corrompido.
        assertEquals(CausaRaizPendencia.MARCADORES_CORROMPIDOS,
            CausaRaizPendencia.maisGrave(CausaRaizPendencia.MARCADORES_CORROMPIDOS, CausaRaizPendencia.ECO));
        assertEquals(CausaRaizPendencia.MARCADORES_CORROMPIDOS,
            CausaRaizPendencia.maisGrave(CausaRaizPendencia.ECO, CausaRaizPendencia.MARCADORES_CORROMPIDOS));
        assertEquals(CausaRaizPendencia.ECO,
            CausaRaizPendencia.maisGrave(CausaRaizPendencia.ECO, null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cada reprovação do validador de verdade chega ao indicador com a causa certa, sem
     * ninguém ler a frase da mensagem.
     *
     * <p>INVARIANTES DO DOMÍNIO: recusa e resíduo ficam separados (um se conserta no prompt, o outro na cobertura
     * de idioma); sentido invertido, pergunta perdida e exemplo copiado são conteúdo que o original não sustenta,
     * nunca eco.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala aprovada ou causa trocada reprova.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "The Legion?|The Legion?|ECO",
        "It's a bit unfair.|Juste um pouco.|RESIDUO",
        "Take the bag, now.|Take a bolsa agora.|RESIDUO",
        "Good morning.|Sem tradução.|RECUSA_DO_MODELO",
        "Good morning.|Aqui está a tradução:|RECUSA_DO_MODELO",
        "No.|Sim.|CONTEUDO_NAO_ANCORADO",
    })
    void reprovacaoDoValidadorChegaComACausa(String original, String traduzido, CausaRaizPendencia esperada) {
        ValidadorTraducaoService validador = new ValidadorTraducaoService(LoreAtivaFake.vazia());

        AlucinacaoDetectadaException falha = assertThrows(AlucinacaoDetectadaException.class, () -> {
            validador.conferirEco(original, traduzido);
            validador.validarFala(traduzido, original);
            validador.validarPar(original, traduzido);
        });

        assertEquals(esperada, ClassificadorPendenciaTelemetria.causaDaFalha(falha), falha::getMessage);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mensagem pode ser reescrita à vontade sem mudar a estatística.
     *
     * <p>INVARIANTES DO DOMÍNIO: com a frase de um eco, vale o código; falha sem código é {@code OUTRA}, e não eco.
     * Truncamento e resposta vazia, que vêm do servidor, têm causa própria.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: causa deduzida do texto reprova.
     */
    @Test
    void valeOCodigoENaoAFrase() {
        String fraseDeEco = "modelo devolveu o texto original sem tradução";
        Map<RuntimeException, CausaRaizPendencia> casos = new LinkedHashMap<>();
        casos.put(new AlucinacaoDetectadaException(MotivoReprovacao.NUMERO, fraseDeEco),
            CausaRaizPendencia.IDENTIFICADOR_NUMERICO_ALTERADO);
        casos.put(new AlucinacaoDetectadaException(MotivoReprovacao.MARCADOR, fraseDeEco),
            CausaRaizPendencia.MARCADORES_CORROMPIDOS);
        casos.put(new AlucinacaoDetectadaException(fraseDeEco), CausaRaizPendencia.OUTRA);
        casos.put(new DivergenciaLinhasException(fraseDeEco), CausaRaizPendencia.ESTRUTURA_DIVERGENTE);
        casos.put(new RequisicaoRecusadaPeloLlmException(fraseDeEco, MotivoDaRecusa.RESPOSTA_TRUNCADA),
            CausaRaizPendencia.RESPOSTA_TRUNCADA);
        casos.put(new RequisicaoRecusadaPeloLlmException(fraseDeEco, MotivoDaRecusa.RESPOSTA_VAZIA),
            CausaRaizPendencia.VAZIA);
        casos.put(new RequisicaoRecusadaPeloLlmException(fraseDeEco, MotivoDaRecusa.PEDIDO_RECUSADO),
            CausaRaizPendencia.OUTRA);
        casos.put(new IllegalStateException(fraseDeEco), CausaRaizPendencia.OUTRA);

        casos.forEach((falha, causa) -> assertEquals(causa, ClassificadorPendenciaTelemetria.causaDaFalha(falha),
            falha::toString));
        assertEquals(CausaRaizPendencia.OUTRA, ClassificadorPendenciaTelemetria.causaDaFalha(null));
        assertEquals(CausaRaizPendencia.OUTRA, CausaRaizPendencia.doCodigo("CAUSA_QUE_NAO_EXISTE"));
        assertEquals(CausaRaizPendencia.ECO, CausaRaizPendencia.doCodigo("ECO"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que falhou de vários jeitos conta uma vez, pela causa principal.
     *
     * <p>INVARIANTES DO DOMÍNIO: marcador perdido vence eco em qualquer ordem; entre causas iguais fica a mensagem
     * da última; todas as tentativas são contadas; causa desconhecida perde para qualquer conhecida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: causa da última tentativa no lugar da principal reprova.
     */
    @Test
    void tagQuebradaEEcoContamUmaVezComoMarcador() {
        AlucinacaoDetectadaException eco = new AlucinacaoDetectadaException(MotivoReprovacao.ECO, "eco");
        AlucinacaoDetectadaException tag = new AlucinacaoDetectadaException(MotivoReprovacao.MARCADOR, "tag");
        for (List<AlucinacaoDetectadaException> ordem : List.of(List.of(tag, eco, eco), List.of(eco, eco, tag))) {
            FalhaMaisGrave falha = new FalhaMaisGrave();
            ordem.forEach(falha::registrar);
            assertEquals(new FalhaDaFala("MARCADORES_CORROMPIDOS", 3, "tag", true), falha.daFala(true));
        }

        FalhaMaisGrave iguais = new FalhaMaisGrave();
        iguais.registrar(new IllegalStateException("sem causa"));
        iguais.registrar(eco);
        iguais.registrar(new AlucinacaoDetectadaException(MotivoReprovacao.ECO, "eco da última"));
        assertEquals(new FalhaDaFala("ECO", 3, "eco da última", true), iguais.daFala(true));
    }

    @Test
    void classificaBaldeDeConteudoPeloDetectorReal() {
        // Romaji preservado (86: topo MarginV=0)
        assertEquals(CategoriaConteudo.ROMAJI_PRESERVADO,
            classificador.categoria("Opening", "fuminijirareru dake no hana"));
        // Glosa inglesa traduzível (86: base MarginV=910)
        assertEquals(CategoriaConteudo.MUSICA_LATINA,
            classificador.categoria("Opening", "A flower blooms only to be crushed"));
        // Efeito KFX cru
        assertEquals(CategoriaConteudo.KFX,
            classificador.categoria("Opening", "{\\k30}fu"));
        // Diálogo comum
        assertEquals(CategoriaConteudo.DIALOGO,
            classificador.categoria("Default", "Bom dia, major."));
        // Letreiro
        assertEquals(CategoriaConteudo.LETREIRO,
            classificador.categoria("Signs", "Gran Mur"));
    }

    @Test
    void consolidaSomandoPorCategoriaECausa() {
        List<ResumoPendencia> unitarios = List.of(
            new ResumoPendencia("DIALOGO", "ECO", 1),
            new ResumoPendencia("DIALOGO", "ECO", 1),
            new ResumoPendencia("DIALOGO", "MARCADORES_CORROMPIDOS", 1),
            new ResumoPendencia("MUSICA_LATINA", "MARCADORES_CORROMPIDOS", 1));
        List<ResumoPendencia> resumo = classificador.consolidar(unitarios);
        assertEquals(3, resumo.size());
        assertEquals(2, resumo.stream()
            .filter(r -> r.categoria().equals("DIALOGO") && r.causaRaiz().equals("ECO"))
            .findFirst().orElseThrow().quantidade());
        assertEquals(1, resumo.stream()
            .filter(r -> r.categoria().equals("MUSICA_LATINA") && r.causaRaiz().equals("MARCADORES_CORROMPIDOS"))
            .findFirst().orElseThrow().quantidade());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o resumo separa quem percebeu a falha e quantas vezes a fala foi tentada.
     *
     * <p>INVARIANTES DO DOMÍNIO: a soma das quantidades é o número de falas; registro sem etapa (anterior a
     * 28/12/2026) não se mistura com o medido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala perdida ou somada na linha errada reprova.
     */
    @Test
    void consolidaSeparandoEtapaETentativas() {
        ResumoPendencia medida = new ResumoPendencia("DIALOGO", "ECO", 1, "TENTATIVA_DO_MODELO", 3);
        List<ResumoPendencia> resumo = classificador.consolidar(List.of(medida, medida,
            new ResumoPendencia("DIALOGO", "ECO", 1, "CONFERENCIA_FINAL", null),
            new ResumoPendencia("DIALOGO", "ECO", 1)));

        assertEquals(List.of(new ResumoPendencia("DIALOGO", "ECO", 2, "TENTATIVA_DO_MODELO", 3),
            new ResumoPendencia("DIALOGO", "ECO", 1, "CONFERENCIA_FINAL", null),
            new ResumoPendencia("DIALOGO", "ECO", 1)), resumo);
    }

    @Test
    void consolidaListaVaziaDevolveVazia() {
        assertEquals(List.of(), classificador.consolidar(List.of()));
        assertEquals(List.of(), classificador.consolidar(null));
    }
}

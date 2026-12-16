package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.traducao.domain.CategoriaConteudo;
import org.traducao.projeto.traducao.domain.CausaRaizPendencia;
import org.traducao.projeto.traducao.domain.ResumoPendencia;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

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

    @Test
    void mapeiaMotivoFinalParaCausaRaiz() {
        assertEquals(CausaRaizPendencia.ECO,
            classificador.causaDeMotivoFinal("modelo devolveu o texto original sem tradução"));
        assertEquals(CausaRaizPendencia.ESTRUTURA_DIVERGENTE,
            classificador.causaDeMotivoFinal("tags ASS/SSA ou quebras de linha divergentes do original"));
        assertEquals(CausaRaizPendencia.VAZIA,
            classificador.causaDeMotivoFinal("resposta vazia"));
        assertEquals(CausaRaizPendencia.RESIDUO,
            classificador.causaDeMotivoFinal("Resíduo em inglês (\"The\"): The Legion?"));
        assertEquals(CausaRaizPendencia.ECO, classificador.causaDeMotivoFinal(null));
        // Bug 3: a mensagem do verificador numérico é específica e NÃO pode ser absorvida
        // pela regra genérica de "divergente" — a causa da pendência é o número alterado.
        assertEquals(CausaRaizPendencia.IDENTIFICADOR_NUMERICO_ALTERADO,
            classificador.causaDeMotivoFinal(
                "identificador numérico alterado pela tradução: original tem [04], "
                    + "tradução tem [08] (sumiu: [04], surgiu: [08])"));
    }

    /**
     * Auditoria de 2026-09-09, item 6: o painel atribuía ao MODELO falhas do software, porque
     * causas de natureza diferente chegavam com o mesmo rótulo. Duas separações entraram.
     */
    @Test
    void separaTruncamentoERecusaDoRotuloGenerico() {
        // TRUNCAMENTO: só passou a existir quando o adaptador começou a ler finish_reason.
        // Vem antes de "divergente" de propósito — a resposta cortada CHEGA parecendo
        // estrutura quebrada, e classificar assim manda procurar o defeito na formatação.
        assertEquals(CausaRaizPendencia.RESPOSTA_TRUNCADA,
            classificador.causaDeMotivoFinal(
                "Resposta truncada pelo teto de tokens (finish_reason=length) no lote 3"));

        // RECUSA: o modelo falando SOBRE a tarefa. Antes caía em RESIDUO, junto com inglês
        // vazado — e as duas se consertam em lugares opostos, prompt contra cobertura de idioma.
        assertEquals(CausaRaizPendencia.RECUSA_DO_MODELO,
            classificador.causaDeMotivoFinal("Recusa/meta-resposta do LLM detectada: Sem tradução."));
        assertEquals(CausaRaizPendencia.RECUSA_DO_MODELO,
            classificador.causaDeMotivoFinal("Preâmbulo detectado: Aqui está a tradução:"));
        assertEquals(CausaRaizPendencia.RECUSA_DO_MODELO,
            classificador.causaDeMotivoFinal("Meta-resposta sobre a tarefa de traduzir: Minha tradução é..."));

        // CASO-CONTROLE: resíduo continua resíduo. Sem esta linha, a separação poderia ter
        // levado tudo junto e o teste ficaria verde igual.
        assertEquals(CausaRaizPendencia.RESIDUO,
            classificador.causaDeMotivoFinal("Palavra de outro idioma (\"Juste\"): Juste um pouco."));

        // A precedência tem de valer: truncamento é causa-raiz, eco é sintoma dele.
        assertEquals(CausaRaizPendencia.RESPOSTA_TRUNCADA,
            CausaRaizPendencia.maisGrave(CausaRaizPendencia.ECO, CausaRaizPendencia.RESPOSTA_TRUNCADA));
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
     * As duas reprovações de SENTIDO de 08/10/2026 são conteúdo não ancorado (português limpo que
     * o original desmente), nunca eco: sem a palavra-chave no classificador, uma fala com a
     * polaridade invertida apareceria na telemetria como "o modelo devolveu o original" — a causa
     * oposta, que manda procurar o defeito no lugar errado.
     */
    @Test
    void sentidoInvertidoEPerguntaPerdidaSaoConteudoNaoAncorado() {
        assertEquals(CausaRaizPendencia.CONTEUDO_NAO_ANCORADO, classificador.causaDeMotivoFinal(
            "Polaridade invertida: o original responde que não e a tradução responde que sim: \"Sim.\" (original: \"No.\")"));
        assertEquals(CausaRaizPendencia.CONTEUDO_NAO_ANCORADO, classificador.causaDeMotivoFinal(
            "Pergunta perdida: o original pergunta e a tradução afirma: \"Nosso\" (original: \"'Our\"?\")"));
        assertEquals(CausaRaizPendencia.CONTEUDO_NAO_ANCORADO, classificador.causaDeMotivoFinal(
            "Exemplo do prompt copiado: a tradução repete um exemplo da lore e traz \"Gundam\", que o original não"
                + " tem: \"Psyco Gundam?\" (original: \"G3?!\")"));
    }

    @Test
    void consolidaListaVaziaDevolveVazia() {
        assertEquals(List.of(), classificador.consolidar(List.of()));
        assertEquals(List.of(), classificador.consolidar(null));
    }
}

package org.traducao.projeto.legendasExtracao.presentation.ui;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;
import org.traducao.projeto.legendasExtracao.domain.RelatorioExtracao;

import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** O título é o que a pessoa lê e o que dispara o aviso verde da tela: cada desfecho tem o seu. */
class FechamentoExtracaoRendererTest {

    private static RelatorioExtracao lote(int videos, Consumer<RelatorioExtracao> desfechos) {
        return lote(FormatoLegenda.ASS, videos, desfechos);
    }

    private static RelatorioExtracao lote(FormatoLegenda formato, int videos, Consumer<RelatorioExtracao> desfechos) {
        RelatorioExtracao rel = new RelatorioExtracao(formato);
        IntStream.range(0, videos).forEach(i -> rel.registrarDetectado());
        desfechos.accept(rel);
        return rel;
    }

    private static void vezes(int n, Runnable acao) {
        IntStream.range(0, n).forEach(i -> acao.run());
    }

    /** O fechamento sem as cores, uma linha por linha da tela. */
    private static String tela(RelatorioExtracao rel) {
        return FechamentoExtracaoRenderer.render(rel, Path.of("videos")).replaceAll("\u001B\\[\\d+m", "");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: rodar de novo na mesma pasta é normal, e dizia "NENHUMA LEGENDA FOI EXTRAÍDA",
     * com a dica de legenda queimada na imagem, para 12 legendas que estavam lá.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale quando todas já existiam; um vídeo sem faixa no meio tira o título.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o fechamento.
     */
    @Test
    void rodarDeNovoDizQueAsLegendasJaEstavamLa() {
        String todas = tela(lote(12, r -> vezes(12, r::registrarJaExiste)));
        assertTrue(todas.contains("[JÁ EXTRAÍDAS] As 12 legendas já estavam na pasta; nada foi regravado."), todas);
        assertFalse(todas.contains("NENHUMA LEGENDA") || todas.contains("Hardsub"), todas);
        assertTrue(FechamentoExtracaoRenderer.render(lote(1, RelatorioExtracao::registrarJaExiste), Path.of("videos"))
            .contains("\u001B[36m  [JÁ EXTRAÍDAS]"), "nem verde nem amarelo: não houve nada");
        String uma = tela(lote(1, RelatorioExtracao::registrarJaExiste));
        assertTrue(uma.contains("[JÁ EXTRAÍDAS] A legenda já estava na pasta; nada foi regravado."), uma);

        String falta = tela(lote(3, r -> {
            vezes(2, r::registrarJaExiste);
            r.registrarSemLegenda();
        }));
        assertFalse(falta.contains("JÁ EXTRAÍDAS"), falta);
        assertTrue(falta.contains("Já existiam (mantidas)       : 2"), falta);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a conta fecha: vídeos analisados são os extraídos mais os que já existiam, os
     * sem faixa e as falhas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: parcela que falte em qualquer desfecho reprova, com a tela.
     */
    @Test
    void todoDesfechoContaAsQueJaExistiam() {
        String sucesso = tela(lote(3, r -> {
            r.registrarExtraido();
            vezes(2, r::registrarJaExiste);
        }));
        assertTrue(sucesso.contains("[SUCESSO]"), sucesso);
        assertTrue(sucesso.contains("Já existiam (mantidas)       : 2"), sucesso);
        String parado = tela(lote(3, r -> {
            vezes(2, r::registrarJaExiste);
            r.registrarParada(1);
        }));
        assertTrue(parado.contains("[PARADO]") && parado.contains("Já existiam (mantidas)       : 2"), parado);
        String paradoNoInicio = tela(lote(0, r -> r.registrarParada(5)));
        assertTrue(paradoNoInicio.contains("Vídeos não processados       : 5"), paradoNoInicio);
        String comPublicados = tela(lote(1, r -> {
            r.registrarExtraido();
            r.registrarSaidasDoRemuxIgnoradas(7);
        }));
        assertTrue(comPublicados.contains("MKVs publicados ignorados    : 7"), comPublicados);
        String semNenhuma = tela(lote(1, RelatorioExtracao::registrarExtraido));
        assertFalse(semNenhuma.contains("Já existiam"), semNenhuma);
        String soEstouro = tela(lote(1, RelatorioExtracao::registrarTimeout));
        assertTrue(soEstouro.contains("[ALERTA]") && soEstouro.contains("Tempo Esgotado               : 1"), soEstouro);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: "a legenda pode estar queimada na imagem" é pista para o vídeo sem faixa
     * nenhuma; para o que tem legenda em outro formato, o caminho é trocar o formato.
     *
     * <p>INVARIANTES DO DOMÍNIO: vídeo sem faixa nenhuma mantém a dica de antes.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: dica de um caso no outro reprova, com a tela.
     */
    @Test
    void dicaDeLegendaQueimadaSoSemFaixaNenhuma() {
        String outroFormato = tela(lote(2, r -> vezes(2, r::registrarSemLegenda)));
        assertFalse(outroFormato.contains("imagem"), outroFormato);
        assertTrue(outroFormato.contains("Há legenda em outro formato: veja as linhas [SEM FAIXA ASS]"), outroFormato);
        String nenhuma = tela(lote(2, r -> vezes(2, () -> {
            r.registrarSemLegenda();
            r.registrarSemFaixaNenhuma();
        })));
        assertTrue(nenhuma.contains("2 vídeo(s) sem faixa de legenda: ela pode estar queimada na imagem (hardsub)"), nenhuma);
        assertFalse(nenhuma.contains("outro formato"), nenhuma);
        String soFalha = tela(lote(1, RelatorioExtracao::registrarFalha));
        assertFalse(soFalha.contains("💡"), soFalha);
        assertTrue(soFalha.contains("Falhas de Processamento      : 1"), soFalha);

        String movText = tela(lote(3, r -> vezes(3, () -> {
            r.registrarSemLegenda();
            r.registrarSemFaixaComTextoNaoSuportado();
        })));
        assertTrue(movText.contains("3 vídeo(s) têm legenda de texto, mas em formato que a extração ainda não grava"), movText);
        assertFalse(movText.contains("outro formato") || movText.contains("queimada"), movText);
        assertTrue(movText.contains("Vídeos sem Faixa ASS         : 3"), movText);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o título verde só sai quando não há nada a olhar: falha e legenda a conferir
     * tiram o verde, e cada uma diz quantas são.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: "[SUCESSO]" com falha ou com legenda a conferir reprova.
     */
    @Test
    void verdeSoSemNadaAOlhar() {
        assertTrue(tela(lote(2, r -> vezes(2, r::registrarExtraido))).contains("[SUCESSO]"));
        String falha = tela(lote(2, r -> {
            r.registrarExtraido();
            r.registrarFalha();
        }));
        assertTrue(falha.contains("[ATENÇÃO] EXTRAÇÃO FINALIZADA COM FALHA"), falha);
        assertFalse(falha.contains("[SUCESSO]"), falha);
        String estouro = tela(lote(2, r -> {
            r.registrarExtraido();
            r.registrarTimeout();
        }));
        assertTrue(estouro.contains("[ATENÇÃO] EXTRAÇÃO FINALIZADA COM FALHA"), estouro);
        String conferir = tela(lote(2, r -> {
            vezes(2, r::registrarExtraido);
            r.registrarFaixaParaConferir();
        }));
        assertTrue(conferir.contains("[ATENÇÃO] EXTRAÇÃO FINALIZADA, COM LEGENDA A CONFERIR"), conferir);
        assertTrue(conferir.contains("Legendas a conferir          : 1"), conferir);
        assertFalse(conferir.contains("[SUCESSO]"), conferir);
        String jaExistiaRuim = tela(lote(1, r -> {
            r.registrarJaExiste();
            r.registrarFaixaParaConferir();
        }));
        assertTrue(jaExistiaRuim.contains("[JÁ EXTRAÍDAS]") && jaExistiaRuim.contains("a conferir          : 1"), jaExistiaRuim);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem extraiu a legenda de imagem precisa saber que ela ainda não vai para a tradução.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma linha por lote, extraída agora ou já na pasta; sem legenda na pasta não há o
     * que ler. Legenda de texto nunca recebe a linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra o fechamento.
     */
    @Test
    void legendaDeImagemMandaPassarPelaLeitura() {
        String linha = "  💡 Esta legenda é imagem, não texto: antes de traduzir, passe pela 1.5, \"Ler Legenda em Imagem\".";
        for (FormatoLegenda formato : FormatoLegenda.values()) {
            boolean imagem = formato == FormatoLegenda.PGS || formato == FormatoLegenda.VOBSUB;
            String extraidas = tela(lote(formato, 3, r -> vezes(3, r::registrarExtraido)));
            assertEquals(imagem ? 1 : 0, extraidas.lines().filter(linha::equals).count(), extraidas);
            assertTrue(extraidas.contains("[SUCESSO]"), extraidas);
            String jaEstavam = tela(lote(formato, 2, r -> vezes(2, r::registrarJaExiste)));
            assertEquals(imagem ? 1 : 0, jaEstavam.lines().filter(linha::equals).count(), jaEstavam);
            String nenhuma = tela(lote(formato, 2, r -> {
                r.registrarFalha();
                r.registrarSemLegenda();
            }));
            assertFalse(nenhuma.contains("1.5"), nenhuma);
        }
    }

    @Test
    void pastaSemVideoContinuaDizendoOCaminho() {
        String vazia = tela(new RelatorioExtracao(FormatoLegenda.SRT));
        assertTrue(vazia.contains("[AVISO] NENHUM ARQUIVO DE VÍDEO SUPORTADO") && vazia.contains("videos"), vazia);
        assertEquals(-1, vazia.indexOf("Já existiam"), vazia);
    }
}

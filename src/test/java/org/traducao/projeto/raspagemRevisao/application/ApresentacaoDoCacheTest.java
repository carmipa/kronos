package org.traducao.projeto.raspagemRevisao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.raspagemRevisao.domain.DetalheRevisao;
import org.traducao.projeto.raspagemRevisao.domain.FalaComparada;
import org.traducao.projeto.raspagemRevisao.domain.FalaComparada.Desfecho;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova o que a pessoa lê sobre as falas em que a legenda e o cache tinham textos diferentes.
 *
 * <p>INVARIANTES DO DOMÍNIO: compara as linhas inteiras, sem as cores.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer palavra diferente reprova com a linha que saiu.
 */
class ApresentacaoDoCacheTest {

    /**
     * PROPÓSITO DE NEGÓCIO: cada desfecho tem a sua linha, e a do conflito traz os dois textos e o que fazer.
     * <p>INVARIANTES DO DOMÍNIO: a quebra de linha do texto citado não parte o aviso em dois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha a mais, a menos ou diferente reprova.
     */
    @Test
    @DisplayName("a tela conta cada fala e mostra os dois textos do conflito")
    void linhasDaTela() {
        List<FalaComparada> falas = List.of(
            fala(0, Desfecho.TRAZIDA_DO_CACHE, AutoriaDaFala.PROGRAMA),
            fala(1, Desfecho.MANTIDA_DA_LEGENDA, AutoriaDaFala.PROGRAMA),
            fala(2, Desfecho.MANTIDA_DA_LEGENDA, AutoriaDaFala.PROGRAMA),
            fala(3, Desfecho.CONFLITO_COM_O_CACHE, AutoriaDaFala.PROGRAMA),
            fala(4, Desfecho.CONFLITO_COM_O_CACHE, AutoriaDaFala.REVISAO_HUMANA),
            fala(5, Desfecho.CONFLITO_COM_O_CACHE, AutoriaDaFala.REVISAO_INFERIDA),
            fala(6, Desfecho.CACHE_EM_INGLES, AutoriaDaFala.NAO_REGISTRADA));

        assertEquals(List.of(
            "  Cache corrigido é mais novo que a legenda; sincronizando traduções antes da revisão.",
            "  [CACHE] Evento 0: entrou a correção mais nova do cache.",
            "  [LEGENDA MANTIDA] ep.ass: 2 fala(s) mudada(s) direto na legenda, por você ou por uma revisão, ficaram como"
                + " estão. Eventos: 1, 2.",
            conflito(3, ""),
            conflito(4, " (a do cache foi revisada por você)"),
            conflito(5, " (a do cache é revisão reconhecida pelo histórico do arquivo)"),
            "  [CACHE EM INGLÊS] Evento 6: o cache ainda não tem tradução desta fala; a legenda ficou com a que já tinha."),
            semCores(ApresentacaoDoCache.linhas("ep.ass", falas, true)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: "sincronizando" não pode sair quando nada entrou, nem repetir o aviso da fala que voltou ao
     * inglês e foi recuperada com o cache antigo.
     * <p>INVARIANTES DO DOMÍNIO: sem fala comparada não há linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha a mais reprova.
     */
    @Test
    @DisplayName("a tela só diz que sincronizou quando algo entrou")
    void soDizQueSincronizouQuandoEntrou() {
        FalaComparada trazida = fala(0, Desfecho.TRAZIDA_DO_CACHE, AutoriaDaFala.PROGRAMA);
        assertEquals(List.of(), ApresentacaoDoCache.linhas("ep.ass", List.of(), true));
        assertEquals(List.of(), ApresentacaoDoCache.linhas("ep.ass", List.of(trazida), false));
        assertEquals(1, ApresentacaoDoCache.linhas("ep.ass",
            List.of(fala(1, Desfecho.MANTIDA_DA_LEGENDA, AutoriaDaFala.PROGRAMA)), true).size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem registro, a pessoa precisa saber onde está a legenda de antes.
     * <p>INVARIANTES DO DOMÍNIO: é a cópia ou, com outra pasta de saída, a própria legenda, que não mudou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso sem o caminho, ou sem motivo para sair, reprova.
     */
    @Test
    @DisplayName("sem registro, a tela diz onde está a legenda de antes")
    void semRegistroDizOndeEstaADeAntes() {
        Path legenda = Path.of("pt", "ep.ass");
        Path copia = Path.of("backups", "ep.ass");
        List<FalaComparada> falas = List.of(fala(0, Desfecho.TRAZIDA_SEM_REGISTRO, AutoriaDaFala.PROGRAMA),
            fala(1, Desfecho.TRAZIDA_DO_CACHE, AutoriaDaFala.PROGRAMA));
        String aviso = "  [ATENÇÃO] ep.ass: sem registro da última publicação desta legenda. 1 fala(s) vieram do cache; se"
            + " alguma da legenda era correção sua, ela está em ";

        assertEquals(List.of(aviso + copia + "."), semCores(ApresentacaoDoCache.semRegistro(legenda, falas, copia)));
        assertEquals(List.of(aviso + legenda + "."), semCores(ApresentacaoDoCache.semRegistro(legenda, falas, null)));
        assertEquals(List.of(), ApresentacaoDoCache.semRegistro(legenda, falas.subList(1, 2), copia));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o placar do lote e o relatório dizem quanto veio do cache e quanto ficou da legenda.
     * <p>INVARIANTES DO DOMÍNIO: a fala ainda em inglês no cache não conta como mantida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número trocado ou detalhe sem os dois textos reprova.
     */
    @Test
    @DisplayName("o placar e o relatório contam as falas e trazem os dois textos")
    void placarERelatorio() {
        List<FalaComparada> falas = List.of(
            fala(0, Desfecho.TRAZIDA_DO_CACHE, AutoriaDaFala.PROGRAMA),
            fala(1, Desfecho.TRAZIDA_SEM_REGISTRO, AutoriaDaFala.PROGRAMA),
            fala(2, Desfecho.MANTIDA_DA_LEGENDA, AutoriaDaFala.PROGRAMA),
            fala(3, Desfecho.CONFLITO_COM_O_CACHE, AutoriaDaFala.REVISAO_HUMANA),
            fala(4, Desfecho.CACHE_EM_INGLES, AutoriaDaFala.PROGRAMA));

        FalasDoCache conta = FalasDoCache.de(falas);
        assertEquals(new FalasDoCache(2, 2, 1, 1), conta);
        assertEquals(List.of("Falas trazidas do cache: 2", "Falas mantidas da legenda: 2 (1 em conflito)",
            "Falas ainda em inglês no cache: 1"), semCores(ApresentacaoDoCache.placar(conta)));
        assertEquals(List.of("Falas trazidas do cache: 0"), semCores(ApresentacaoDoCache.placar(FalasDoCache.NENHUMA)));

        List<DetalheRevisao> detalhes = ApresentacaoDoCache.detalhes("ep.ass", falas);
        assertEquals(List.of("TRAZIDA_DO_CACHE", "TRAZIDA_SEM_REGISTRO", "MANTIDA_DA_LEGENDA", "CONFLITO_COM_O_CACHE",
            "CACHE_EM_INGLES"), detalhes.stream().map(DetalheRevisao::resultado).toList());
        assertEquals("da legenda", detalhes.get(3).antes());
        assertEquals("do\ncache", detalhes.get(3).depois());
        assertEquals("Ficou a da legenda: as duas mudaram desde a última publicação (a do cache foi revisada por você).",
            detalhes.get(3).diagnostico());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registro que não gravou vira aviso com a causa, e sem assustar: a legenda está certa.
     * <p>INVARIANTES DO DOMÍNIO: sai numa linha só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso sem a causa reprova.
     */
    @Test
    @DisplayName("registro que não gravou sai com a causa")
    void registroNaoAcertado() {
        String aviso = ApresentacaoDoCache.registroNaoAcertado("ep.ass", "disco\ncheio");

        assertEquals(1, aviso.lines().count(), aviso);
        assertTrue(aviso.contains("ep.ass: a legenda está certa") && aviso.contains("disco") && aviso.contains("cheio"), aviso);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala com os mesmos textos e o desfecho do caso.
     * <p>INVARIANTES DO DOMÍNIO: o texto do cache tem uma quebra de linha crua.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static FalaComparada fala(int indice, Desfecho desfecho, AutoriaDaFala autoria) {
        return new FalaComparada(indice, "Default", "Original.", "da legenda", "do\ncache", autoria, desfecho);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha de conflito esperada.
     * <p>INVARIANTES DO DOMÍNIO: só o evento e a autoria mudam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static String conflito(int evento, String autoria) {
        return "  [CONFLITO] ep.ass, evento " + evento + ": mudou na legenda e no cache; ficou a da legenda. Legenda: \"da"
            + " legenda\" | Cache: \"do" + (char) 92 + "u000Acache\"" + autoria + ". Para usar a do cache, copie o texto dela para a legenda.";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas sem os códigos de cor.
     * <p>INVARIANTES DO DOMÍNIO: só os códigos de cor saem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static List<String> semCores(List<String> linhas) {
        return linhas.stream().map(linha -> linha.replaceAll((char) 27 + "\\[[0-9;]*m", "")).toList();
    }
}

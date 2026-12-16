package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que valor fica no cache quando a execução não resolve a fala, e o que conta como
 * entrada que saiu dele.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem disco e sem modelo; o caminho completo, com o arquivo relido, está nos testes de
 * {@link ProcessarArquivoUseCase}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: valor trocado, entrada inventada ou contagem errada reprova.
 */
class EntradasDeAntesTest {

    private static final Path COPIA = Path.of("backups", "ep.bak");

    /** "Hi." só tem tradução na segunda vez; "Wait." tem uma em cada vez, e a do texto é a primeira. */
    private static final List<EntradaCache> REPETIDAS = List.of(entrada(0, "Hi.", ""), entrada(1, "Hi.", "Oi."),
        entrada(2, "Bye.", ""), entrada(3, "Wait.", "Espere."), entrada(4, "Wait.", "Aguarde."));

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma fala dita duas vezes pode ter uma entrada vazia e uma cheia, ou duas traduções
     * diferentes. Parar a tradução não iguala nem apaga nenhuma, e a tradução nova entra onde é nova.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code -} é fala sem tradução nova, ou sem entrada no resultado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer valor diferente do esperado reprova.
     */
    @ParameterizedTest
    @CsvSource(nullValues = "-", emptyValue = "", value = {
        "0, Hi.,   -,       ''",
        "0, Hi.,   Oi.,     Oi.",
        "1, Hi.,   '',      Oi.",
        "9, Hi.,   -,       Oi.",
        "4, Wait., -,       Aguarde.",
        "4, Wait., Espere., Aguarde.",
        "4, Wait., Calma.,  Calma.",
        "3, Hi.,   -,       Oi.",
        "2, Bye.,  -,       ''",
        "9, Bye.,  Tchau.,  Tchau.",
        "9, New.,  -,       -",
        "9, New.,  '',      ''",
    })
    @DisplayName("sem tradução nova, a entrada fica como estava; fala sem entrada continua sem")
    void valorDaFalaQueNaoFoiResolvida(int indice, String original, String nova, String esperado) {
        EntradasDeAntes deAntes = deAntes(REPETIDAS, REPETIDAS);

        assertEquals(esperado, deAntes.valorPara(indice, original, nova));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um aviso por fato. A revisão que perdeu o lugar já tem o dela, e a tradução recusada
     * cuja fala continua na legenda já foi mostrada quando o programa a recusou.
     *
     * <p>INVARIANTES DO DOMÍNIO: das quatro entradas que não ficaram como estavam, só a do programa que perdeu a
     * fala conta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: número diferente de um, ou falta de aviso, reprova.
     */
    @Test
    @DisplayName("só conta a tradução do programa que perdeu a fala")
    void soContaATraducaoDoProgramaQuePerdeuAFala() {
        EntradaCache revisada = revisada(0, "Old one.", "Antiga.");
        List<EntradaCache> arquivo = List.of(revisada, entrada(1, "Old two.", "Outra antiga."),
            entrada(2, "Old three.", " "), entrada(3, "Room 12.", "Sala 21."));
        List<EntradaCache> gravadas = List.of(entrada(0, "Room 12.", ""));

        Optional<String> aviso = deAntes(arquivo, arquivo).avisoDoQueSaiu("ep.ass", gravadas, COPIA, false);

        assertTrue(aviso.orElseThrow().startsWith("ep.ass: 1 entrada(s) do cache saíram"), aviso::toString);
        assertTrue(aviso.get().endsWith(": backups/ep.bak"), aviso::toString);
        assertEquals(Optional.empty(), deAntes(List.of(revisada), List.of(revisada))
            .avisoDoQueSaiu("ep.ass", gravadas, COPIA, false), "a revisão sem lugar tem o aviso dela");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que o modelo de recuperação traduziu volta, no cache, ao que ele já tinha. A
     * mesma frase revisada por uma pessoa noutra vez não é dele, e a numeração da legenda pode ter mudado.
     *
     * <p>INVARIANTES DO DOMÍNIO: a revisada, a vez com tradução própria e a fala do modelo principal passam como
     * vieram, na mesma ordem; a do modelo de recuperação sem entrada anterior não ganha uma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: revisão trocada, entrada perdida ou inventada reprova.
     */
    @Test
    @DisplayName("modelo de recuperação: só a fala dele volta ao valor antigo, e a revisada não é tocada")
    void soAFalaDoModeloDeRecuperacaoVoltaAoValorAntigo() {
        List<EntradaCache> arquivo = List.of(revisada(0, "Keep.", "Guarde."), entrada(1, "Keep.", "Keep."));
        List<EntradaCache> naLegenda = List.of(revisada(4, "Keep.", "Guarde."), entrada(5, "Keep.", "Mantenha."),
            entrada(6, "Room 12.", "Sala 12."), entrada(7, "Hi.", "Oi."), entrada(8, "Keep.", "Fique."));

        List<EntradaCache> noCache = deAntes(arquivo, arquivo)
            .semOModeloDeRecuperacao(naLegenda, Set.of("Keep.", "Room 12."), Set.of(naLegenda.getLast()));

        assertEquals(List.of(revisada(4, "Keep.", "Guarde."), entrada(5, "Keep.", "Keep."), entrada(7, "Hi.", "Oi."),
            entrada(8, "Keep.", "Fique.")), noCache);
        assertTrue(EntradasDeAntes.temValorForaDaLegenda(noCache, naLegenda));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o que a carga entrega, com a mesma regra dela para índice repetido.
     * <p>INVARIANTES DO DOMÍNIO: a tradução de cada texto é a primeira não vazia, sem as revisadas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static EntradasDeAntes deAntes(List<EntradaCache> aproveitadas, List<EntradaCache> noArquivo) {
        Map<String, String> porTexto = aproveitadas.stream()
            .filter(e -> e.origem() == null && !e.traduzido().isBlank())
            .collect(Collectors.toMap(EntradaCache::original, EntradaCache::traduzido, (primeira, outra) -> primeira));
        return new EntradasDeAntes(aproveitadas, aproveitadas.stream()
            .collect(Collectors.toMap(EntradaCache::indice, Function.identity(), (primeira, outra) -> primeira)),
            porTexto, noArquivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma entrada do programa, como o cache a guarda.
     * <p>INVARIANTES DO DOMÍNIO: sem marca de revisão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static EntradaCache entrada(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "Default", original, traduzido, "en", "pt-BR");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala que uma pessoa revisou no cache.
     * <p>INVARIANTES DO DOMÍNIO: com a marca que a pessoa põe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static EntradaCache revisada(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "Default", original, traduzido, "en", "pt-BR", "REVISAO_HUMANA", null);
    }
}

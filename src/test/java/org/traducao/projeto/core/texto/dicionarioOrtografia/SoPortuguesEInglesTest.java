package org.traducao.projeto.core.texto.dicionarioOrtografia;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: quem só quer separar português de inglês não espera alemão, francês, romaji e espanhol.
 *
 * <p>INVARIANTES DO DOMÍNIO: o que é português ou inglês sai igual à consulta completa; o resto sai desconhecido.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova com a palavra que mudou de idioma ou com a consulta a mais.
 */
@DisplayName("consulta só ao português e ao inglês")
class SoPortuguesEInglesTest {

    /**
     * PROPÓSITO DE NEGÓCIO: um dicionário de lista, que anota o que lhe perguntaram.
     * <p>INVARIANTES DO DOMÍNIO: palavra fora da lista é desconhecida; fora do ar, nenhuma tem resposta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private record Lista(Set<String> conhecidas, Map<String, Set<String>> sugestoes, boolean disponivel,
            List<String> perguntadas) implements DicionarioOrtograficoPort {

        /**
         * PROPÓSITO DE NEGÓCIO: uma lista no ar e sem sugestões.
         * <p>INVARIANTES DO DOMÍNIO: só as palavras dadas são conhecidas.
         * <p>COMPORTAMENTO EM CASO DE FALHA: palavra repetida lança.
         */
        static Lista com(String... palavras) {
            return new Lista(Set.of(palavras), Map.of(), true, new ArrayList<>());
        }

        @Override
        public Resposta consultar(Collection<String> palavras) {
            perguntadas.addAll(palavras);
            if (!disponivel) {
                return new Resposta(Map.of(), Set.copyOf(palavras));
            }
            Map<String, Set<String>> acusadas = new LinkedHashMap<>();
            palavras.stream().filter(p -> !conhecidas.contains(p))
                .forEach(p -> acusadas.put(p, sugestoes.getOrDefault(p, Set.of())));
            return new Resposta(acusadas, Set.of());
        }

        @Override
        public String descricao() {
            return "lista";
        }
    }

    private final Lista portugues = new Lista(Set.of("casa"), Map.of("fatidico", Set.of("fatídico")), true, new ArrayList<>());
    private final Lista ingles = Lista.com("home");

    /**
     * PROPÓSITO DE NEGÓCIO: cada palavra sai com a língua certa.
     * <p>INVARIANTES DO DOMÍNIO: o esperado vem das listas do teste; idioma de fora é desconhecido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra com outra língua reprova.
     */
    @Test
    void separaPortuguesInglesEODeFora() {
        var r = new CorretorOrtograficoLegenda(portugues, ingles)
            .classificarSoPortuguesEIngles(List.of("casa", "fatidico", "home", "Nordlicht", "\u307E"));
        assertEquals(Map.of("casa", VeredictoPalavra.PORTUGUES_OK, "fatidico", VeredictoPalavra.ACENTO_FALTANDO,
            "home", VeredictoPalavra.RESIDUO_INGLES, "Nordlicht", VeredictoPalavra.DESCONHECIDA,
            "\u307E", VeredictoPalavra.JAPONES), r);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nenhuma palavra é perguntada à toa.
     * <p>INVARIANTES DO DOMÍNIO: o inglês só recebe o que o português recusou e não soube corrigir.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pergunta a mais reprova.
     */
    @Test
    void oInglesSoRecebeOQueOPortuguesRecusou() {
        new CorretorOrtograficoLegenda(portugues, ingles).classificarSoPortuguesEIngles(List.of("casa", "fatidico", "home"));
        assertEquals(List.of("home"), ingles.perguntadas());
        assertEquals(List.of("casa", "fatidico", "home"), portugues.perguntadas());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem o dicionário de português não há conclusão.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma palavra sai como verificada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra classificada reprova.
     */
    @Test
    void semOPortuguesNadaEVerificado() {
        Lista foraDoAr = new Lista(Set.of(), Map.of(), false, new ArrayList<>());
        var r = new CorretorOrtograficoLegenda(foraDoAr, ingles).classificarSoPortuguesEIngles(List.of("casa", "home"));
        assertTrue(r.values().stream().allMatch(v -> v == VeredictoPalavra.NAO_VERIFICADO), r.toString());
    }
}

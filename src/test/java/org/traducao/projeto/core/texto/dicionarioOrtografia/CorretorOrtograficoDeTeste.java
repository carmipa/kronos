package org.traducao.projeto.core.texto.dicionarioOrtografia;

import java.text.Normalizer;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * PROPÓSITO DE NEGÓCIO: entrega aos testes de outras fatias o corretor ortográfico de produção com um
 * dicionário de respostas fixas, para o resultado não depender de haver hunspell na máquina.
 *
 * <p>INVARIANTES DO DOMÍNIO: só o dicionário é trocado; a escolha das palavras, os termos intocáveis e a troca
 * no texto são os de produção.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; palavra sem resposta é tratada como conhecida.
 */
public final class CorretorOrtograficoDeTeste {

    /**
     * PROPÓSITO DE NEGÓCIO: impede criar a classe, que só tem métodos estáticos.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca há instância.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; ninguém o chama.
     */
    private CorretorOrtograficoDeTeste() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: corretor cujo dicionário só conhece as correções dadas, anotadas do hunspell pt_BR.
     *
     * <p>INVARIANTES DO DOMÍNIO: a chave vale com a caixa em que foi escrita, como no hunspell.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra fora do mapa fica sem sugestão.
     */
    public static CorretorOrtograficoLegenda com(Map<String, String> correcoes) {
        return com(correcoes, Set.of(), () -> true);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo corretor, com um dicionário que deixa algumas palavras sem resposta.
     *
     * <p>INVARIANTES DO DOMÍNIO: as outras palavras são respondidas na mesma consulta. {@code respondeu} faz o
     * papel da última consulta: no hunspell é ela que diz se o dicionário está disponível.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra das duas listas fica sem resposta.
     */
    public static CorretorOrtograficoLegenda com(Map<String, String> correcoes, Set<String> semResposta,
                                                 BooleanSupplier respondeu) {
        return new CorretorOrtograficoLegenda(new Dicionario(correcoes::get, semResposta, respondeu));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: corretor com o pior dicionário possível, o que acentuaria toda palavra. Com ele, a
     * palavra que sai sem acento foi protegida, e não apenas ignorada pelo dicionário.
     *
     * <p>INVARIANTES DO DOMÍNIO: a sugestão é a própria palavra com acento agudo na primeira vogal.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra sem vogal fica sem sugestão.
     */
    public static CorretorOrtograficoLegenda queAcentuaTudo() {
        return new CorretorOrtograficoLegenda(new Dicionario(CorretorOrtograficoDeTeste::comAcentoNaPrimeiraVogal,
            Set.of(), () -> true));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a forma que o dicionário de {@link #queAcentuaTudo()} sugere para a palavra.
     *
     * <p>INVARIANTES DO DOMÍNIO: muda uma letra só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem vogal devolve {@code null}.
     */
    public static String comAcentoNaPrimeiraVogal(String palavra) {
        for (int i = 0; i < palavra.length(); i++) {
            if ("aeiouAEIOU".indexOf(palavra.charAt(i)) >= 0) {
                return Normalizer.normalize(palavra.substring(0, i + 1) + (char) 0x0301 + palavra.substring(i + 1),
                    Normalizer.Form.NFC);
            }
        }
        return null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: dicionário sem processo externo, que responde pela função recebida.
     *
     * <p>INVARIANTES DO DOMÍNIO: palavra com sugestão é desconhecida; sem sugestão, é conhecida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private record Dicionario(Function<String, String> correcao, Set<String> mudas,
                              BooleanSupplier respondeu) implements DicionarioOrtograficoPort {

        /**
         * PROPÓSITO DE NEGÓCIO: a correção anotada de cada palavra acusada.
         *
         * <p>INVARIANTES DO DOMÍNIO: uma sugestão por palavra; só as mudas ficam sem resposta.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: palavra sem correção volta como conhecida.
         */
        @Override
        public Resposta consultar(Collection<String> palavras) {
            Map<String, Set<String>> respostas = new LinkedHashMap<>();
            Set<String> semResposta = new LinkedHashSet<>(mudas);
            semResposta.retainAll(palavras);
            for (String palavra : palavras) {
                String certa = correcao.apply(palavra);
                if (certa != null && !mudas.contains(palavra)) {
                    respostas.put(palavra, Set.of(certa));
                }
            }
            return new Resposta(respostas, semResposta);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: se a última consulta teve resposta.
         *
         * <p>INVARIANTES DO DOMÍNIO: quem decide é o teste, porque não há processo externo.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não falha.
         */
        @Override
        public boolean disponivel() {
            return respondeu.getAsBoolean();
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o nome que aparece no console do teste.
         *
         * <p>INVARIANTES DO DOMÍNIO: diz que o dicionário é de teste.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: não falha.
         */
        @Override
        public String descricao() {
            return "dicionário de respostas fixas do teste";
        }
    }
}

package org.traducao.projeto.qualidadeTraducao.application;

import org.traducao.projeto.core.texto.FronteiraTermoAss;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: reforça DETERMINISTICAMENTE a terminologia oficial de uma obra
 * na legenda já traduzida. Quando o LLM traduz um termo de mundo que a lore manda manter
 * no idioma original (ex.: "Legion" virou "Legião", "Undertaker" virou "Coveiro"), este
 * serviço restaura a grafia canônica — sem marcador, sem rede e sem depender do modelo.
 * É o complemento pós-tradução do prompt de lore: o prompt PEDE ao LLM; este serviço
 * GARANTE nas formas-ruim conhecidas.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Só restaura uma forma-ruim quando o texto ORIGINAL (EN) contém o termo canônico
 *       correspondente — nunca altera uma tradução legítima que não veio daquele termo.</li>
 *   <li>Comparações por fronteira de palavra, ignorando caixa; o termo canônico é inserido
 *       exatamente como definido na lore.</li>
 *   <li>Aplica entradas do mapa da frase mais longa para a mais curta — evita que
 *       "Vazio"→"Void" destrua "Genoma do Vazio"→"Void Genome" antes da frase completa.</li>
 *   <li><b>O TETO VALE SÓ PARA AS MINÚSCULAS.</b> Uma forma-ruim CAPITALIZADA é restaurada
 *       sempre, sem limite; só as minúsculas disputam o orçamento "quantas vezes o canônico
 *       aparece no original". A razão é que capitalizada no meio da frase já é nome próprio,
 *       e não há homógrafo comum a proteger ali — o teto existe para o par
 *       "Vazio"(Void) vs "vazio"(empty), não para "Char Aznable".
 *       <p>Exemplo do que o teto FAZ: "O Vazio deixou tudo vazio." → "O Void deixou tudo
 *       vazio.", nunca "tudo Void".
 *       <p>Exemplo do que ele NÃO faz mais, e por quê: limitar as capitalizadas produzia
 *       falas MEIO corrigidas — "Precisamos deter o Eixo antes que o Eixo caia!" com "Axis"
 *       uma vez no inglês saía "...deter o Axis antes que o Eixo caia!", e a auditoria
 *       seguinte APROVAVA a linha (basta uma ocorrência canônica para o detector parar de
 *       acusar). Defeito invisível, gravado no .ass e logado em verde.
 *       <p>Selado por {@code EnforcadorTermosLoreTest.capitalizadasNaoSaoLimitadasPeloTeto} e
 *       {@code CorretorLoreDeterministicoTest.tetoDeOcorrenciasNaoCorrompeONumeroQuatro}.
 *       Uma auditoria de 2026-07-27 descreveu o teto como se fosse geral e recomendou
 *       "criar um teste" que já existia duas vezes — daí esta nota estar aqui e não só
 *       no método.</li>
 *   <li>O termo que a fala já tem na grafia certa ocupa um lugar do teto: "Fa, abra fogo!" não vira "Fa, abra
 *       Fa!", e reforçar duas vezes dá o mesmo texto que reforçar uma.</li>
 *   <li>A forma-ruim que o inglês também diz, fora do próprio termo, é outro nome da obra e não é trocada:
 *       "Londo Bell chegou a Londenion." fica como está.</li>
 *   <li>A forma-ruim que também é nome da obra ("Neo Zeon" por "Axis") só é trocada quando o nome do inglês falta
 *       na fala, tantas vezes quantas ela aparece. Sobrando uma, não dá para saber qual é a trocada, e a fala fica
 *       como está: "Neo Zeon ou Axis" não vira "Axis ou Axis".</li>
 *   <li>Só a fala conta: o que está entre chaves é marcação de estilo ou comentário do fansub, não
 *       aparece na tela, e não é contado nem trocado em nenhum dos dois sentidos.</li>
 *   <li>Nunca pode deixar a linha PIOR: mapa vazio ou sem casamento devolve o texto
 *       traduzido inalterado (pior caso = comportamento de hoje). Classe sem estado.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Argumentos nulos ou mapa vazio devolvem o texto traduzido como recebido; não lança.
 */
@Component
public class EnforcadorTermosLore {

    // A quebra de linha do ASS é a sequência literal "\N" — DOIS caracteres, e o segundo é a
    // LETRA N. Isso envenena toda fronteira de palavra por lookbehind: em "attack\NAxis" o
    // caractere imediatamente antes de "Axis" é 'N', então {@code (?<![\p{L}\p{N}])} falha e o
    // termo canônico fica INVISÍVEL para a restauração — que por isso nunca dispara.
    //
    // Medido no run completo de Gundam ZZ (47 episódios, 16.716 pares): 21,5% das falas têm a
    // quebra, 74 trazem um termo canônico colado nela, e entre elas estão 5 dos 8 casos de
    // "Axis -> Eixo" que escaparam. A separação é exata: termo colado na quebra NUNCA foi
    // corrigido; termo solto SEMPRE foi.
    //
    // Só o lado ESQUERDO precisa da alternativa: à direita do termo o caractere da quebra é a
    // barra invertida, que já não é letra nem dígito e portanto não quebra a asserção.
    private static final String INICIO_DE_TERMO = FronteiraTermoAss.INICIO;

    private static final String FIM_DE_TERMO = FronteiraTermoAss.FIM;

    /** Marcação de estilo ou comentário do fansub. A chave que não fecha aparece na tela, e é fala. */
    private static final Pattern ENTRE_CHAVES = Pattern.compile("\\{[^}]*}");

    /**
     * PROPÓSITO DE NEGÓCIO: restaura os termos canônicos da lore na fala traduzida.
     *
     * <p>INVARIANTES DO DOMÍNIO: para cada par (forma-ruim → canônico), só substitui se o
     * original contém o canônico e a tradução contém a forma-ruim; substituição por
     * fronteira de palavra, ignorando caixa; chamar de novo com o resultado devolve o mesmo texto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code original}, {@code traduzido} ou {@code correcoes}
     * nulos/vazios devolvem {@code traduzido} inalterado.
     *
     * @param original o texto original (EN) da fala
     * @param traduzido a fala já traduzida (PT)
     * @param correcoes mapa forma-ruim (PT) → termo canônico a restaurar
     * @param nomesDaObra nomes e termos que a obra declara; vazio quando ela não declara nenhum
     * @return a fala traduzida com os termos canônicos restaurados quando aplicável
     */
    public String reforcar(
        String original, String traduzido, Map<String, String> correcoes, Set<String> nomesDaObra
    ) {
        return reforcarContando(original, traduzido, correcoes, nomesDaObra).texto();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mesmo reforço, informando QUANTAS restaurações foram feitas por termo
     * canônico. Só quem executa a substituição sabe contá-la: qualquer tentativa de deduzir o
     * número de fora, comparando o texto antes e depois, é uma segunda implementação da regra e
     * erra onde a regra é sutil.
     *
     * <p>Foi medido: um contador externo que comparava ocorrências do canônico não creditava nada
     * quando a forma-ruim CONTÉM o canônico — {@code "Plee"→"Ple"} (Gundam ZZ),
     * {@code "Gouf Customizado"→"Gouf Custom"} (08th MS Team), {@code "Gundam Alexandre"→"Gundam
     * Alex"} (War in the Pocket), três obras distintas —, porque o canônico já aparecia no texto
     * antes da troca e o delta dava zero. O relatório saía "nenhuma alteração" tendo reescrito o
     * arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: o texto devolvido é IDÊNTICO ao de {@link #reforcar}; a contagem
     * é indexada pelo termo CANÔNICO (várias formas-ruim convergem para o mesmo destino) e soma
     * exatamente as substituições que mudam o texto: pôr "Trans-Am" no lugar de "Trans-Am" não conta.
     * Texto inalterado devolve mapa vazio, e mapa vazio com texto alterado é impossível por
     * construção. A forma-ruim que o inglês usa como outro nome não é trocada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: argumentos nulos/vazios devolvem o traduzido com mapa
     * vazio; não lança.
     *
     * @param original o texto original (EN) da fala
     * @param traduzido a fala já traduzida (PT)
     * @param correcoes mapa forma-ruim (PT) → termo canônico a restaurar
     * @param nomesDaObra nomes e termos que a obra declara; vazio quando ela não declara nenhum
     * @return o texto reforçado e quantas restaurações por termo canônico
     */
    public Reforco reforcarContando(
        String original, String traduzido, Map<String, String> correcoes, Set<String> nomesDaObra
    ) {
        if (original == null || traduzido == null || correcoes == null || correcoes.isEmpty()) {
            return new Reforco(traduzido, Map.of());
        }
        String falaOriginal = soAFala(original);
        String resultado = traduzido;
        Map<String, Integer> restauracoes = new LinkedHashMap<>();
        Set<String> nomes = nomesDaObra == null ? Set.of() : nomesDaObra;
        // Os nomes da obra por último: o lugar que "Eixo" ocupa como "Axis" já não é de "Neo Zeon". Em cada
        // grupo, frases longas primeiro: "Genoma do Vazio" antes de "Vazio".
        var pares = correcoes.entrySet().stream()
            .sorted(Comparator.comparing((Map.Entry<String, String> e) -> ehNomeDaObra(e.getKey(), nomes))
                .thenComparing(Comparator.comparingInt((Map.Entry<String, String> e) ->
                    e.getKey() == null ? 0 : e.getKey().length()).reversed()))
            .toList();
        for (Map.Entry<String, String> par : pares) {
            String formaRuim = par.getKey();
            String canonico = par.getValue();
            if (formaRuim == null || formaRuim.isBlank() || canonico == null) {
                continue;
            }
            boolean nomeDaObra = ehNomeDaObra(formaRuim, nomes);
            int ocorrenciasCanonico = nomeDaObra
                ? contarForaDeNomeComHifen(falaOriginal, canonico, nomes) : contarCanonico(falaOriginal, canonico);
            if (ocorrenciasCanonico == 0) {
                continue; // o original não tinha o termo canônico (grafia exata): não mexe
            }
            if (inglesUsaComoOutroNome(falaOriginal, formaRuim, canonico)) {
                continue; // os dois nomes estão na fala em inglês: nenhum é erro do outro
            }
            // Restaura no MÁXIMO tantas formas-ruim quantas o canônico aparece no original,
            // priorizando as capitalizadas — não corrompe o homógrafo comum minúsculo.
            Restauracao passo = restaurarLimitado(
                resultado, padraoFormaRuim(formaRuim), canonico, ocorrenciasCanonico, nomeDaObra);
            resultado = passo.texto();
            if (passo.quantidade() > 0) {
                restauracoes.merge(canonico, passo.quantidade(), Integer::sum);
            }
        }
        return new Reforco(resultado, restauracoes);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: força a forma PORTUGUESA de um termo que a lore manda TRADUZIR.
     * É o inverso de {@link #reforcar}: aquele restaura o termo inglês que o modelo traduziu,
     * este traduz o termo inglês que o modelo manteve.
     *
     * <h2>A cicatriz</h2>
     * {@code "Universal Century"} estava em {@code termosProtegidos} e por isso saía em inglês
     * POR REGRA. A medição de prontidão de 22/08/2026 achou <b>7 falas do Unicorn</b>
     * publicadas como {@code "Universal Century 0096."}, e Paulo decidiu que deviam sair
     * {@code "Século Universal 0096."}. Não havia mecanismo: a lore sabia proteger em inglês e
     * restaurar do inglês, e não sabia mandar traduzir.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>Só age quando o termo inglês está no ORIGINAL <b>e</b> sobreviveu na TRADUÇÃO. Fala
     *       que o modelo já traduziu de outro jeito não é reescrita — o mecanismo conserta o que
     *       ficou em inglês, não impõe estilo sobre tradução legítima. É a mesma disciplina que
     *       fez {@code "móvel de combate"} ficar em paz em 101 falas do ZZ.</li>
     *   <li>Fronteira de termo igual à do reforço, inclusive a alternativa do {@code \N}: sem
     *       ela, termo colado na quebra de linha fica invisível — 74 falas do ZZ nessa forma.</li>
     *   <li>Frases longas primeiro: {@code "Side Four"} antes de {@code "Four"}, senão a troca
     *       curta come a longa.</li>
     *   <li>O termo entre chaves, nos dois textos, não é fala: não autoriza a troca nem é trocado.</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer argumento nulo/vazio devolve {@code traduzido}
     * inalterado; nunca lança.
     *
     * @param original o texto original (EN) da fala
     * @param traduzido a fala já traduzida (PT)
     * @param obrigatorias mapa termo EN → forma obrigatória em PT
     */
    public String traduzirObrigatorios(
        String original, String traduzido, Map<String, String> obrigatorias) {
        if (original == null || traduzido == null || obrigatorias == null || obrigatorias.isEmpty()) {
            return traduzido;
        }
        String falaOriginal = soAFala(original);
        String resultado = traduzido;
        var pares = obrigatorias.entrySet().stream()
            .sorted(Comparator.comparingInt((Map.Entry<String, String> e) ->
                e.getKey() == null ? 0 : e.getKey().length()).reversed())
            .toList();
        for (Map.Entry<String, String> par : pares) {
            String termoEn = par.getKey();
            String formaPt = par.getValue();
            if (termoEn == null || termoEn.isBlank() || formaPt == null || formaPt.isBlank()) {
                continue;
            }
            if (contarCanonico(falaOriginal, termoEn) == 0) {
                continue; // o inglês não trazia o termo: não há o que traduzir
            }
            resultado = trocar(resultado, trechos(padraoFormaRuim(termoEn), soAFala(resultado)), formaPt);
        }
        return resultado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto sem o que está entre chaves, para procurar termos só no que aparece na tela.
     * Um comentário do fansub com o termo em inglês era traduzido junto com a fala, e a conferência seguinte
     * desfazia as duas coisas.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada caractere continua na posição em que estava, e o que foi achado aqui pode
     * ser trocado no texto inteiro; o que ocupa o lugar do trecho apagado separa palavras, como a chave separava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem chaves, ou com chave que não fecha, devolve o texto igual; não lança.
     */
    private static String soAFala(String texto) {
        return ENTRE_CHAVES.matcher(texto).replaceAll(bloco -> "}".repeat(bloco.group().length()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe o termo no lugar de cada trecho achado na fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: os trechos vêm em ordem e não se sobrepõem; o resto do texto não muda. A quebra
     * {@code \N} dentro do trecho volta no mesmo lugar ({@link FronteiraTermoAss}): trocar o trecho inteiro pela
     * forma fixa punha a fala numa linha só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem trechos, devolve o texto igual; não lança.
     */
    private static String trocar(String texto, List<int[]> trechos, String termo) {
        StringBuilder sb = new StringBuilder(texto.length());
        int ultimo = 0;
        for (int[] trecho : trechos) {
            sb.append(texto, ultimo, trecho[0])
                .append(FronteiraTermoAss.substituirPreservandoQuebra(texto.substring(trecho[0], trecho[1]), termo));
            ultimo = trecho[1];
        }
        return sb.append(texto, ultimo, texto.length()).toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: resultado do reforço — o texto e o que foi feito nele.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code restauracoesPorTermo} é imutável e indexado pelo termo
     * CANÔNICO; a soma dos valores é o número de substituições efetivadas nesta fala.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: record puro, sem I/O; nunca lança.
     *
     * @param texto a fala com os termos canônicos restaurados
     * @param restauracoesPorTermo termo canônico → quantas vezes foi restaurado nesta fala
     */
    public record Reforco(String texto, Map<String, Integer> restauracoesPorTermo) {

        /**
         * PROPÓSITO DE NEGÓCIO: congela o mapa na construção.
         * <p>INVARIANTES DO DOMÍNIO: mapa nunca nulo e sempre imutável.
         * <p>COMPORTAMENTO EM CASO DE FALHA: mapa nulo vira vazio em vez de lançar.
         */
        public Reforco {
            restauracoesPorTermo = restauracoesPorTermo == null
                ? Map.of() : Map.copyOf(restauracoesPorTermo);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: total de substituições nesta fala.
         * <p>INVARIANTES DO DOMÍNIO: soma dos valores do mapa.
         * <p>COMPORTAMENTO EM CASO DE FALHA: mapa vazio devolve zero.
         */
        public int total() {
            return restauracoesPorTermo.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    /** Resultado de uma passada de restauração: o texto novo e quantas trocas ocorreram nele. */
    private record Restauracao(String texto, int quantidade) {}

    /**
     * PROPÓSITO DE NEGÓCIO: conta quantas vezes o ORIGINAL (EN) contém o termo canônico na
     * grafia EXATA — os termos de lore são nomes próprios maiúsculos ("Legion"), distinguindo-os
     * da palavra comum minúscula ("legion") que NÃO deve disparar a restauração. A contagem é o
     * TETO de restaurações desta fala, para não corromper um homógrafo comum.
     * <p>INVARIANTES DO DOMÍNIO: fronteira de palavra; comparação SENSÍVEL à caixa para termos
     * de UMA palavra (protege o homógrafo comum: "Void"≠"void", "Titans"≠"titans"), mas
     * INSENSÍVEL à caixa para termos MULTI-PALAVRA (compostos técnicos como "Mobile Suit",
     * "Beam Saber" não colidem com uma palavra comum minúscula do jeito que um nome próprio de
     * uma palavra colide) — assim "Mobile suits" no EN também conta como o canônico "Mobile Suits".
     * <p>COMPORTAMENTO EM CASO DE FALHA: termo vazio devolve {@code 0}.
     */
    private int contarCanonico(String texto, String termo) {
        if (termo.isBlank()) {
            return 0;
        }
        return trechos(padraoNoIngles(termo), texto).size();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta o termo no inglês sem o que é pedaço de um nome maior escrito com hífen.
     * "Ple-Two!" fala de Ple Two, e não de Ple: "Elpeo Ple!" não pode virar "Ple!" por causa dela.
     * <p>INVARIANTES DO DOMÍNIO: o nome maior é um dos que a obra declara, com espaço ou com hífen.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nome maior declarado, conta como {@link #contarCanonico}.
     */
    private int contarForaDeNomeComHifen(String falaOriginal, String canonico, Set<String> nomesDaObra) {
        List<int[]> maiores = nomesDaObra.stream()
            .map(nome -> nome.trim().replace(' ', '-'))
            .filter(nome -> nome.startsWith(canonico + "-"))
            .flatMap(nome -> trechos(FronteiraTermoAss.padrao(nome), falaOriginal).stream())
            .toList();
        return (int) trechos(padraoNoIngles(canonico), falaOriginal).stream()
            .filter(termo -> maiores.stream().noneMatch(maior -> contem(maior, termo))).count();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a forma a trocar é, ela mesma, um nome que a obra declara.
     * <p>INVARIANTES DO DOMÍNIO: compara o nome inteiro na grafia exata; "Trans-AM" é "Trans-Am" mal escrito, e
     * não outro nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: forma nula não é nome; não lança.
     */
    private static boolean ehNomeDaObra(String forma, Set<String> nomesDaObra) {
        return forma != null && nomesDaObra.contains(forma);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a fala em inglês usa a forma-ruim como outro nome, ao lado do termo. O erro
     * conhecido de um termo às vezes é o nome certo de outra coisa: "Londo Bell chegou a Londenion." virava
     * "Londo Bell chegou a Londo Bell.".
     * <p>INVARIANTES DO DOMÍNIO: o que está inteiro dentro do próprio termo não conta ("Suit" em "Mobile Suit"); o
     * que passa dele conta ("Haman Karn" em "Lady Haman Karn", "Elpeo Ple" para "Ple"); a caixa segue a régua de
     * {@link #padraoNoIngles(String)}, e a palavra comum do inglês não é nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o termo na fala, procura a forma-ruim no texto inteiro; não lança.
     */
    private static boolean inglesUsaComoOutroNome(String falaOriginal, String formaRuim, String canonico) {
        List<int[]> termos = trechos(padraoNoIngles(canonico), falaOriginal);
        return trechos(padraoNoIngles(formaRuim), falaOriginal).stream()
            .anyMatch(outro -> termos.stream().noneMatch(termo -> contem(termo, outro)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o padrão com que um nome é procurado na fala em INGLÊS.
     * <p>INVARIANTES DO DOMÍNIO: fronteira de palavra; sensível à caixa no nome de uma palavra ("Void" não é
     * "void") e insensível no composto, que não se confunde com palavra comum.
     * <p>COMPORTAMENTO EM CASO DE FALHA: termo é escapado; não injeta regex.
     */
    private static Pattern padraoNoIngles(String termo) {
        return termo.trim().indexOf(' ') >= 0
            ? FronteiraTermoAss.padraoIgnorandoCaixa(termo) : FronteiraTermoAss.padrao(termo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os trechos da fala que casam com um padrão.
     * <p>INVARIANTES DO DOMÍNIO: pares início e fim, em ordem e sem sobreposição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem casamento, lista vazia; não lança.
     */
    private static List<int[]> trechos(Pattern padrao, String fala) {
        return padrao.matcher(fala).results().map(achado -> new int[]{achado.start(), achado.end()}).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca até {@code limite} ocorrências da forma-ruim pelo canônico,
     * priorizando as capitalizadas (nomes próprios) sobre as minúsculas — assim "Vazio" (Void)
     * é restaurado sem tocar "vazio" (empty) quando o EN traz "Void" apenas uma vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: as minúsculas só são trocadas enquanto sobra lugar no {@code limite}, e cada
     * canônico que a fala já tem na grafia exata ocupa um; a forma-ruim que divide palavra com um canônico certo
     * ("Haman Karn" em "Lady Haman Karn") não é trocada nem contada, e o canônico que está dentro da forma-ruim
     * ("Golems" em "Golems mágicos") não ocupa lugar, porque sai com ela; quando a forma-ruim é nome da obra, ou
     * cabem todas no {@code limite}, ou nenhuma é trocada; fronteira de palavra; o restante do texto, com o que
     * está entre chaves, é preservado verbatim; o canônico é inserido literalmente (sem interpretação de regex).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code limite <= 0} ou ausência de casamento devolve
     * o texto inalterado e quantidade zero.
     *
     * @return o texto após a passada e QUANTAS trocas foram efetivadas — este número é a única
     *         fonte confiável da contagem, porque é medido onde a substituição acontece
     */
    private Restauracao restaurarLimitado(
        String texto, Pattern formaRuimPat, String canonico, int limite, boolean nomeDaObra
    ) {
        if (limite <= 0) {
            return new Restauracao(texto, 0);
        }
        String fala = soAFala(texto);
        List<int[]> certos = trechos(FronteiraTermoAss.padrao(canonico), fala);
        List<int[]> ocorrencias = trechos(formaRuimPat, fala).stream()
            .filter(ruim -> certos.stream().noneMatch(certo -> divideCom(certo, ruim)))
            .map(ruim -> new int[]{ruim[0], ruim[1], maiusculaQueSignificaNomeProprio(fala, ruim[0]) ? 0 : 1})
            .toList();
        if (ocorrencias.isEmpty()) {
            return new Restauracao(texto, 0);
        }
        int jaCertos = (int) certos.stream()
            .filter(certo -> ocorrencias.stream().noneMatch(ruim -> contem(ruim, certo))).count();
        if (nomeDaObra && ocorrencias.size() > limite - jaCertos) {
            return new Restauracao(texto, 0); // sobra uma que é mesmo o outro nome, e não dá para saber qual
        }
        // O TETO vale só para as MINÚSCULAS. Ele existe para proteger o homógrafo comum
        // ("vazio"=empty vs "Vazio"=Void), e uma forma-ruim CAPITALIZADA no meio da frase já é um
        // nome próprio — não há homógrafo comum a proteger ali. Limitar as capitalizadas produzia
        // falas MEIO corrigidas, que é o pior desfecho: medido, "Precisamos deter o Eixo antes que
        // o Eixo caia!" com "Axis" uma vez no inglês saía "...deter o Axis antes que o Eixo caia!",
        // e a auditoria seguinte da revisão de lore aprovava a linha como limpa (basta UMA
        // ocorrência canônica para o detector parar de acusar). Defeito invisível, gravado no .ass
        // e logado em verde.
        List<int[]> capitalizadas = ocorrencias.stream().filter(o -> o[2] == 0).toList();
        int orcamentoMinusculas = Math.max(0, limite - jaCertos - capitalizadas.size());
        List<int[]> minusculas = ocorrencias.stream()
            .filter(o -> o[2] == 1)
            .limit(orcamentoMinusculas)
            .toList();
        List<int[]> escolhidas = Stream.concat(capitalizadas.stream(), minusculas.stream())
            .sorted(Comparator.comparingInt(o -> o[0]))
            .toList();
        return new Restauracao(trocar(texto, escolhidas, canonico), escolhidas.size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se um trecho da fala está inteiro dentro de outro.
     * <p>INVARIANTES DO DOMÍNIO: trechos iguais contêm um ao outro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: função pura; não lança.
     */
    private static boolean contem(int[] fora, int[] dentro) {
        return fora[0] <= dentro[0] && dentro[1] <= fora[1];
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a forma-ruim divide palavra com um termo que já está certo. Trocar "Haman Karn"
     * em "Lady Haman Karn" escrevia "Lady Lady Haman".
     * <p>INVARIANTES DO DOMÍNIO: a forma-ruim maior, com o termo inteiro dentro, não conta: ela é trocada inteira.
     * <p>COMPORTAMENTO EM CASO DE FALHA: trechos separados não dividem nada; não lança.
     */
    private static boolean divideCom(int[] certo, int[] ruim) {
        boolean cruzam = certo[0] < ruim[1] && ruim[0] < certo[1];
        return cruzam && (contem(certo, ruim) || !contem(ruim, certo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se a MAIÚSCULA de uma ocorrência é evidência de nome próprio.
     *
     * <p>INVARIANTES DO DOMÍNIO: só conta a maiúscula que a POSIÇÃO não explica. Em português
     * toda frase começa com maiúscula, então {@code "Vazio"} abrindo período não distingue o
     * nome próprio ({@code Void}) da palavra comum ({@code vazio}=empty) — a caixa ali é
     * obrigatória, não escolhida. Já uma maiúscula no MEIO da frase foi uma decisão de quem
     * escreveu, e é isso que a torna prova.
     *
     * <p>Sem esta distinção o teto vazava: {@code "Vazio é perigoso. Vazio deve ser destruído."}
     * com {@code Void} uma única vez no inglês restaurava as DUAS, porque as duas estavam
     * capitalizadas por início de frase. O teto existe justamente para não converter o homógrafo
     * comum, e a abertura de período era a porta que sobrou. A marcação não muda isso:
     * {@code "{\an8}Quatro naves"} também está abrindo a frase.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: índice fora do texto ou caractere não-letra devolve
     * {@code false} — na dúvida, trata como sem evidência, que é o lado seguro (entra no teto).
     *
     * @param texto a fala inteira, como sai de {@link #soAFala(String)}
     * @param inicio índice onde a ocorrência começa
     * @return {@code true} só quando é maiúscula E não é abertura de período
     */
    private static boolean maiusculaQueSignificaNomeProprio(String texto, int inicio) {
        if (inicio < 0 || inicio >= texto.length() || !Character.isUpperCase(texto.charAt(inicio))) {
            return false;
        }
        for (int i = inicio - 1; i >= 0; i--) {
            char anterior = texto.charAt(i);
            if (Character.isWhitespace(anterior) || anterior == '"' || anterior == '\''
                || anterior == '(' || anterior == '-' || anterior == '—' || anterior == '}') {
                continue;
            }
            // A quebra do ASS é "\N" — dois caracteres — e também abre linha nova.
            if (anterior == 'N' && i > 0 && texto.charAt(i - 1) == '\\') {
                return false;
            }
            return anterior != '.' && anterior != '!' && anterior != '?' && anterior != ':'
                && anterior != ';' && anterior != '…';
        }
        return false; // só espaço/pontuação antes: é abertura da fala
    }

    /**
     * PROPÓSITO DE NEGÓCIO: compila o padrão da forma-ruim em PT — que pode aparecer em
     * qualquer caixa (ex.: "a legião" minúsculo depois de artigo).
     * <p>INVARIANTES DO DOMÍNIO: fronteira de palavra; {@code CASE_INSENSITIVE + UNICODE_CASE}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: termo é escapado; não injeta regex.
     */
    private Pattern padraoFormaRuim(String termo) {
        return Pattern.compile(
            INICIO_DE_TERMO + FronteiraTermoAss.corpo(termo) + FIM_DE_TERMO,
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

}

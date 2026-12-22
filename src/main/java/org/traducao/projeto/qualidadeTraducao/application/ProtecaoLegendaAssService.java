package org.traducao.projeto.qualidadeTraducao.application;

import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: blindagens compartilhadas para linhas ASS/SSA antes e depois
 * de chamadas a IA/serviços externos. Centraliza os casos perigosos encontrados em
 * fansubs — clips vetoriais longos, letras soltas pós-template e preâmbulos alucinados
 * — para que typesetting pesado não seja enviado ao LLM nem sobrescrito por uma
 * resposta que destruiria o efeito visual original.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Só o texto VISÍVEL decide: blocos {@code {...}} de override/comentário ASS são
 *       removidos para a inspeção e o texto recebido nunca é modificado.</li>
 *   <li>Bloqueio antes do LLM exige conjunção de sinais (tags pesadas + alta densidade
 *       de tags + texto curto): uma fala normal com duas camadas de estilo nunca é
 *       bloqueada só por ter tags.</li>
 *   <li>Serviço stateless — só constantes {@code static final}. Qualquer instância é
 *       intercambiável, o que sustenta tanto a injeção Spring quanto o reuso estático
 *       pelos chamadores.</li>
 *   <li>Contrato público do peer são os métodos de INSTÂNCIA; os estáticos permanecem
 *       package-private como detalhe interno de implementação.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Nenhum método lança: entrada {@code null} degrada para o lado seguro — {@code false}
 * nas heurísticas de suspeita/bloqueio (não intervir) e {@code ""} na extração de texto
 * visível. Texto sem conteúdo visível é bloqueado antes do LLM, evitando gastar chamada
 * em linha puramente decorativa.
 */
@Service
public class ProtecaoLegendaAssService {

    private static final Pattern PADRAO_DESENHO_VETORIAL = Pattern.compile("\\\\p[1-9]\\d*");
    private static final Pattern PADRAO_REMOVE_TAGS_ASS = Pattern.compile("\\{[^}]+}");
    private static final Pattern PADRAO_TAG_ASS_PESADA = Pattern.compile(
        "\\\\(?:t\\(|pos\\(|move\\(|i?clip\\(|org\\(|fad\\(|fr[xyz]|blur|bord|[13]c&)",
        Pattern.CASE_INSENSITIVE
    );
    /** Corpo de fonte a partir do qual a linha e letreiro, nao fala. Calibrado no acervo. */
    private static final int CORPO_DE_FONTE_DE_CARTAZ = 100;
    private static final Pattern PADRAO_CORPO_DE_FONTE = Pattern.compile("\\\\fs(\\d+)");
    private static final Pattern PADRAO_CLIP_LONGO = Pattern.compile(
        "\\\\i?clip\\([^)]{300,}\\)",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern PADRAO_ESTILO_TECNICO = Pattern.compile(
        // O PLURAL entrou em 17/08/2026, e a falta dele tinha efeito medido: o estilo real do
        // Gundam 08th MS Team e "Titles", e \btitle\b NAO casa "Titles" — o `s` impede a
        // fronteira. Resultado: 20 letreiros "NEXT EPISODE" seguiam sendo mandados ao modelo
        // pela tela 3.2 mesmo depois do veto de cartaz entrar. E a MESMA cicatriz do \b(op|ed)\b
        // que nao pega "OPL2", ja registrada neste projeto.
        // No acervo tambem existem: "Ep Titles", "Episode Titles".
        "(?i)\\b(signs?|titles?|ep\\s*titles?|next\\s*ep|opening|ending|op|ed|song|karaoke|lyrics?|credits?)\\b"
    );
    /**
     * O subconjunto que e CARTAO DE TITULO DE EPISODIO — nunca fala, em nenhuma obra do acervo.
     * Nomes reais medidos: {@code Titles}, {@code Ep Titles}, {@code Episode Titles},
     * {@code Zeta Episode Title}, {@code Zeta Next Episode Title}, {@code nextep}.
     * <p>Separado de {@link #PADRAO_ESTILO_TECNICO} porque so ele dispensa a prova de corpo de
     * fonte na tag. {@code Signs} continua fora: placa carrega nome de lore em corpo normal.
     */
    private static final Pattern PADRAO_ESTILO_CARTAO_DE_EPISODIO = Pattern.compile(
        "(?i)\\b(titles?|ep\\s*titles?|episode\\s*titles?|next\\s*ep\\w*)\\b"
    );
    private static final Pattern PADRAO_CAMINHO_TRADUZIDO = Pattern.compile(
        "(?i)(?:legendas[_-]?ptbr|traducao[_-]?ptbr|traduzidas|revisao|_pt-?br\\b|\\bpt-?br_)"
    );
    private static final Pattern PADRAO_PREAMBULO_LLM = Pattern.compile(
        "^(?:sa[ií]da|resposta|tradu[çc][ãa]o|translation|output)\\s*:",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS
    );
    private static final int LIMIAR_TEXTO_CURTO_EFEITO = 8;

    /**
     * PROPÓSITO DE NEGÓCIO: identifica a linha que carrega um desenho vetorial do
     * Aegisub ({@code \p1}, {@code \p2}...), onde o "texto" são coordenadas de forma
     * e traduzir significaria destruir o desenho.
     * <p>INVARIANTES DO DOMÍNIO: basta uma ocorrência do modo de desenho em qualquer
     * posição da linha para caracterizar conteúdo vetorial.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto {@code null} retorna {@code false},
     * deixando a decisão para as demais blindagens.
     */
    public boolean temDesenhoVetorial(String texto) {
        return texto != null && PADRAO_DESENHO_VETORIAL.matcher(texto).find();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se a IA deve ficar fora desta linha em fluxos que
     * não sabem quantas vezes o texto visível se repete no documento.
     * <p>INVARIANTES DO DOMÍNIO: assume repetição 2 — o limiar mínimo que caracteriza
     * letreiro animado — mantendo o mesmo critério conjunto de {@code deveBloquearAntesDoLlm}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto {@code null} retorna {@code false}
     * (não bloqueia); texto sem parte visível retorna {@code true}.
     */
    public boolean deveIgnorarIntervencaoIa(String estilo, String texto) {
        return deveBloquearAntesDoLlm(estilo, texto, 2);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: detecta a resposta em que o LLM inflou uma linha de
     * typesetting pesado com texto curto, sinal de que inventou conteúdo em vez de
     * traduzir o pouco que havia.
     * <p>INVARIANTES DO DOMÍNIO: só linhas simultaneamente com tags pesadas, alta
     * densidade de tags e texto original curto são candidatas; fora dessa conjunção
     * nenhuma resposta é considerada suspeita.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer argumento {@code null} ou tradução
     * sem texto visível retorna {@code false}, preservando a resposta.
     */
    /**
     * PROPÓSITO DE NEGÓCIO: reconhece a linha que é LETREIRO — título de episódio, placa, cartaz
     * — e não fala. Existe para a tela 3.2, que corrige lore em DIÁLOGO e não tem o que fazer num
     * letreiro já traduzido.
     *
     * <h2>Por que é um método novo, e não um afrouxamento do bloqueio existente</h2>
     * {@code deveBloquearAntesDoLlm} exige {@code clip} longo na última porta, e por isso deixa
     * passar cartaz posicionado sem clip. A tentação é tirar o {@code clip} de lá — e isso
     * QUEBRARIA A TRADUÇÃO: ela precisa mandar cartaz ao modelo, e é por isso que os letreiros do
     * acervo estão em português. Aquela regra serve a quem TRADUZ; esta serve a quem REVISA LORE.
     * A camada resolve o problema dela.
     *
     * <h2>Medido antes de existir, no acervo (17/08/2026)</h2>
     * <pre>
     *   232 arquivos PT · 76.929 linhas no alcance da 3.2 · 114 delas com s&gt;=100
     *   amostra: [Sign] "Elas chamaram isso de Gundam" · [Sign] "A cacada de Full Frontal."
     *   e no 08th: {s200lur1\pos}NEXT EPISODE -> "Proximo episodio."  (10 acusacoes)
     * </pre>
     * Todas traduzidas CORRETAMENTE — a tela só produzia ruído nelas. O corte por corpo de fonte
     * foi calibrado no acervo inteiro: {@code s>=100} é cartaz, {@code 60-99} é letra de
     * música e {@code <60} é diálogo com fonte customizada ("Not an anime.").
     *
     * <p>INVARIANTES DO DOMÍNIO: exige a CONJUNÇÃO de estilo técnico declarado e typesetting
     * pesado de verdade — estilo sozinho não basta, porque nome de estilo é convenção de fansub e
     * varia; tag pesada sozinha também não, porque diálogo legítimo usa {@code \pos}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto {@code null} devolve {@code false} — na dúvida a
     * linha continua sendo olhada, que é o lado seguro para uma tela que só LÊ.
     */
    public boolean ehLetreiroDeCartaz(String estilo, String texto) {
        if (texto == null) {
            return false;
        }
        boolean estiloTecnico = estilo != null && PADRAO_ESTILO_TECNICO.matcher(estilo).find();
        if (!estiloTecnico) {
            return false;
        }
        if (!PADRAO_TAG_ASS_PESADA.matcher(texto).find()) {
            return false;
        }
        // Cartao de TITULO DE EPISODIO nao precisa provar o corpo da fonte na tag: ele nunca e
        // fala. E precisa mesmo dessa dispensa — no Gundam 0083 o corpo mora na DEFINICAO do
        // estilo, nao na linha:
        //     Style: Titles, Narkisim, 120, ...
        //     Dialogue: ...,Titles,,0,0,0,,{\blur1\c&H141316&\pos(720,610)}NEXT EPISODE
        // Sem isto, 12 letreiros do 0083 seguiam indo ao modelo depois do veto de corpo entrar.
        // "Signs" fica FORA desta dispensa de proposito: placa carrega nome de lore em corpo
        // normal ("Base da Republica de San Magnolia") e tem de continuar sendo conferida.
        if (PADRAO_ESTILO_CARTAO_DE_EPISODIO.matcher(estilo).find()) {
            return true;
        }
        Matcher corpo = PADRAO_CORPO_DE_FONTE.matcher(texto);
        return corpo.find() && Integer.parseInt(corpo.group(1)) >= CORPO_DE_FONTE_DE_CARTAZ;
    }

    public boolean respostaSuspeita(String original, String traduzido) {
        return respostaAssPesadaSuspeita(original, traduzido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede que a linha chegue ao LLM quando é typesetting de
     * alto risco, poupando chamada e evitando dano ao efeito visual.
     * <p>INVARIANTES DO DOMÍNIO: a repetição do texto visível é fornecida pelo chamador
     * e só pesa junto de clip longo e texto curto; estilo técnico substitui a repetição
     * como evidência.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto {@code null} retorna {@code false};
     * texto sem parte visível retorna {@code true}.
     */
    public boolean deveBloquearLinhaAntesDoLlm(String estilo, String texto, long repeticoesTextoVisivel) {
        return deveBloquearAntesDoLlm(estilo, texto, repeticoesTextoVisivel);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma decisão de {@link #deveBloquearLinhaAntesDoLlm}, dizendo
     * também POR QUÊ. Existe para a telemetria contar o que a regra do texto curto barrou e o que
     * a exceção do numeral deixou passar — sem o motivo, as duas contagens precisariam repetir as
     * condições da regra, e uma segunda cópia do critério diverge da primeira.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code decidirLinhaAntesDoLlm(...).bloqueia()} é exatamente
     * {@code deveBloquearLinhaAntesDoLlm(...)} — as duas saem do mesmo núcleo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto {@code null} devolve {@link DecisaoAntesDoLlm#LIBERA};
     * texto sem parte visível devolve {@link DecisaoAntesDoLlm#BLOQUEIA_SEM_TEXTO_VISIVEL}.
     */
    public DecisaoAntesDoLlm decidirLinhaAntesDoLlm(String estilo, String texto, long repeticoesTextoVisivel) {
        return decidirAntesDoLlm(estilo, texto, repeticoesTextoVisivel);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o motivo da decisão pré-LLM sobre uma linha de typesetting.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@link #bloqueia()} é a única leitura de "fica fora do modelo";
     * {@link #LIBERA_NUMERAL_CURTO} é liberação, e só existe para ser contada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: enum sem estado; não falha.
     */
    public enum DecisaoAntesDoLlm {
        /** Não é typesetting de alto risco: segue para as demais regras. */
        LIBERA(false),
        /** Numeral inglês de três letras que a regra do texto curto barraria (21/12/2026). */
        LIBERA_NUMERAL_CURTO(false),
        /** Nada visível: linha puramente decorativa. */
        BLOQUEIA_SEM_TEXTO_VISIVEL(true),
        /** Até três caracteres visíveis sob tags pesadas: pedaço de letreiro fatiado. */
        BLOQUEIA_TEXTO_CURTO(true),
        /** Clip vetorial longo com texto curto, repetido ou em estilo técnico. */
        BLOQUEIA_CLIP_LONGO(true);

        private final boolean bloqueia;

        DecisaoAntesDoLlm(boolean bloqueia) {
            this.bloqueia = bloqueia;
        }

        /** Verdadeiro quando a linha fica fora do modelo. */
        public boolean bloqueia() {
            return bloqueia;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: expõe o texto que o espectador realmente lê, sem tags de
     * override nem quebras/espaços rígidos do ASS.
     * <p>INVARIANTES DO DOMÍNIO: a limpeza é apenas para inspeção e comparação; o texto
     * recebido nunca é modificado nem persistido nesta forma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto {@code null} retorna string vazia.
     */
    public String textoVisivel(String texto) {
        return extrairTextoVisivelAss(texto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: evita retraduzir uma legenda que já é saída PT-BR do próprio
     * pipeline, reconhecendo o caminho do arquivo.
     * <p>INVARIANTES DO DOMÍNIO: a decisão é só pelo caminho — separadores e espaços são
     * normalizados para que a mesma pasta case em Windows e Linux.
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho {@code null} retorna {@code false},
     * tratando a entrada como ainda não traduzida.
     */
    public boolean caminhoPareceTraduzido(Path arquivoEntrada) {
        return caminhoPareceLegendaTraduzida(arquivoEntrada);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: núcleo da suspeita de resposta inflada sobre typesetting
     * pesado, compartilhado pelo contrato público de instância.
     * <p>INVARIANTES DO DOMÍNIO: exige a conjunção tags pesadas + alta densidade + texto
     * original curto; só então preâmbulo ou crescimento desproporcional acusam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: argumentos {@code null} ou tradução sem texto
     * visível retornam {@code false}.
     */
    static boolean respostaAssPesadaSuspeita(String original, String traduzido) {
        if (original == null || traduzido == null) {
            return false;
        }
        String visivelOriginal = extrairTextoVisivelAss(original);
        String visivelTraduzido = extrairTextoVisivelAss(traduzido);
        if (visivelTraduzido.isBlank()) {
            return false;
        }

        boolean originalComTagsPesadas = PADRAO_TAG_ASS_PESADA.matcher(original).find();
        boolean altaDensidadeTags = original.length() > 40
            && Math.max(1, visivelOriginal.length()) * 3 < original.length();
        boolean textoOriginalCurto = visivelOriginal.length() <= LIMIAR_TEXTO_CURTO_EFEITO;
        if (!originalComTagsPesadas || !altaDensidadeTags || !textoOriginalCurto) {
            return false;
        }

        if (PADRAO_PREAMBULO_LLM.matcher(visivelTraduzido).find()) {
            return true;
        }
        if (visivelOriginal.length() <= 3 && visivelTraduzido.length() > visivelOriginal.length() + 8) {
            return true;
        }
        return visivelTraduzido.length() > Math.max(20, visivelOriginal.length() * 3);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: núcleo da extração do texto lido pelo espectador,
     * compartilhado pelo contrato público de instância.
     * <p>INVARIANTES DO DOMÍNIO: remove blocos de override e converte {@code \N},
     * {@code \n} e {@code \h} em espaço, de modo que a comparação de tamanho reflita
     * a fala e não a marcação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto {@code null} retorna string vazia.
     */
    static String extrairTextoVisivelAss(String texto) {
        if (texto == null) {
            return "";
        }
        return PADRAO_REMOVE_TAGS_ASS.matcher(texto)
            .replaceAll("")
            .replace("\\N", " ")
            .replace("\\n", " ")
            .replace("\\h", " ")
            .strip();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: núcleo do bloqueio pré-LLM de typesetting de alto risco,
     * compartilhado pelo contrato público de instância.
     * <p>INVARIANTES DO DOMÍNIO: é {@code decidirAntesDoLlm(...).bloqueia()} — uma fonte só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto {@code null} retorna {@code false};
     * texto sem parte visível retorna {@code true}.
     */
    static boolean deveBloquearAntesDoLlm(String estilo, String texto, long repeticoesTextoVisivel) {
        return decidirAntesDoLlm(estilo, texto, repeticoesTextoVisivel).bloqueia();
    }

    /**
     * Numerais cardinais ingleses de três letras. LISTA FECHADA: são os únicos números por
     * extenso que a regra do texto curto alcança (os demais têm quatro letras ou mais).
     */
    private static final java.util.Set<String> NUMERAIS_INGLESES_CURTOS = java.util.Set.of("one", "two", "six", "ten");

    /**
     * PROPÓSITO DE NEGÓCIO: núcleo da decisão pré-LLM, com o motivo. Sem tags pesadas ou sem alta
     * densidade a linha segue para tradução; texto visível de até 3 caracteres sob tags pesadas é
     * pedaço de letreiro fatiado (uma letra, uma sílaba animada) e fica de fora; acima disso exige
     * clip longo somado a repetição ou estilo técnico.
     *
     * <h2>A exceção do numeral (21/12/2026)</h2>
     * No cartão de título do Kabaneri cada palavra é um evento: "Episode" e o número. "Three",
     * "Four", "Five"… passavam (mais de três letras) e saíram "Três", "Quatro", "Cinco" — 8 de 8
     * corretos na série. "One", "Two", "Six" e "Ten" caíam nesta regra e ficaram em inglês na tela
     * ("Episódio One"), sem rastro, porque o bloqueio só ia para o log de depuração. Numeral por
     * extenso é unidade de sentido completa, não fragmento: com a exceção ele segue o MESMO caminho
     * que "Three" já segue — inclusive a regra do clip longo logo abaixo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a exceção só alcança a forma exata (sem distinção de caixa) dos
     * quatro numerais; letra solta, sílaba e interjeição curta continuam barradas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto {@code null} devolve {@code LIBERA} (não intervir);
     * texto sem parte visível devolve {@code BLOQUEIA_SEM_TEXTO_VISIVEL}.
     */
    static DecisaoAntesDoLlm decidirAntesDoLlm(String estilo, String texto, long repeticoesTextoVisivel) {
        if (texto == null) {
            return DecisaoAntesDoLlm.LIBERA;
        }
        String visivel = extrairTextoVisivelAss(texto);
        if (visivel.isEmpty()) {
            return DecisaoAntesDoLlm.BLOQUEIA_SEM_TEXTO_VISIVEL;
        }

        boolean temTagsPesadas = PADRAO_TAG_ASS_PESADA.matcher(texto).find();
        if (!temTagsPesadas) {
            return DecisaoAntesDoLlm.LIBERA;
        }

        boolean altaDensidadeTags = texto.length() > 40
            && Math.max(1, visivel.length()) * 3 < texto.length();
        if (!altaDensidadeTags) {
            return DecisaoAntesDoLlm.LIBERA;
        }

        boolean numeralCurto = false;
        if (visivel.length() <= 3) {
            if (!NUMERAIS_INGLESES_CURTOS.contains(visivel.toLowerCase(java.util.Locale.ROOT))) {
                return DecisaoAntesDoLlm.BLOQUEIA_TEXTO_CURTO;
            }
            numeralCurto = true;
        }

        boolean clipLongo = PADRAO_CLIP_LONGO.matcher(texto).find();
        boolean estiloTecnico = estilo != null && PADRAO_ESTILO_TECNICO.matcher(estilo).find();
        if (clipLongo && visivel.length() <= 30 && (repeticoesTextoVisivel >= 2 || estiloTecnico)) {
            return DecisaoAntesDoLlm.BLOQUEIA_CLIP_LONGO;
        }
        return numeralCurto ? DecisaoAntesDoLlm.LIBERA_NUMERAL_CURTO : DecisaoAntesDoLlm.LIBERA;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: núcleo do reconhecimento de caminho de legenda já traduzida,
     * compartilhado pelo contrato público de instância.
     * <p>INVARIANTES DO DOMÍNIO: normaliza {@code \} para {@code /} e espaço para
     * {@code _} antes de casar, para que o mesmo diretório seja reconhecido
     * independentemente do sistema de arquivos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho {@code null} retorna {@code false}.
     */
    static boolean caminhoPareceLegendaTraduzida(Path arquivoEntrada) {
        if (arquivoEntrada == null) {
            return false;
        }
        String normalizado = arquivoEntrada.toString()
            .replace('\\', '/')
            .replace(' ', '_');
        return PADRAO_CAMINHO_TRADUZIDO.matcher(normalizado).find();
    }
}

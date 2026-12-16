package org.traducao.projeto.qualidadeTraducao.application;

import org.springframework.stereotype.Component;
import org.traducao.projeto.core.texto.FronteiraTermoAss;
import org.traducao.projeto.core.texto.SoTextoVisivel;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: repõe o acento de {@code é} e {@code está} usando o ORIGINAL INGLÊS
 * como prova — os dois defeitos que Paulo leu na tela assistindo ao Gundam ZZ, e os únicos
 * dessa classe que nenhum dicionário consegue ver.
 *
 * <h2>Por que dicionário não resolve, e por que o inglês resolve</h2>
 * {@code e} e {@code esta} são palavras válidas em português. Nenhum corretor ortográfico as
 * acusa, porque não há nada de errado com elas — está errado o SENTIDO. O
 * {@link NormalizadorAcentosComuns} exclui esses homógrafos de propósito, e o Javadoc dele diz
 * por quê: sem contexto, trocar {@code e} por {@code é} introduz erro em toda coordenação.
 *
 * <p>O contexto que falta está no original. Uma legenda é tradução de uma frase inglesa
 * conhecida, e o inglês responde as duas perguntas de forma verificável:
 * <ul>
 *   <li><b>{@code e} → {@code é}</b>: o original não traz {@code and}, {@code &}, vírgula,
 *       ponto-e-vírgula nem dois-pontos, e tem um verbo {@code to be} que a tradução ainda não
 *       escreveu. O {@code e} solto é esse verbo.</li>
 *   <li><b>{@code esta} → {@code está}</b>: o original não traz demonstrativo ({@code this},
 *       {@code that}, {@code these}, {@code those}) e tem um verbo {@code to be} que a tradução
 *       ainda não escreveu. Antes de gerúndio, {@code esta} é sempre verbo.</li>
 * </ul>
 *
 * <h2>Por que contar os verbos</h2>
 * O português usa {@code e} e {@code esta} por conta própria, sem {@code and} nem {@code this} no
 * inglês: <i>"She's a blonde inside out"</i> vira <i>"Ela é loira por dentro e por fora"</i>. Só a
 * falta do coordenador fazia aquele {@code e} virar {@code é}, e a 2.1 repetia a troca a cada
 * execução, por cima da correção feita à mão no cache. Ali o inglês tem um verbo e o português já
 * tem o dele: não falta nenhum. Medido em 15/12/2026 no cache: das 26 trocas que a regra antiga
 * ainda faria, 1 era certa.
 *
 * <h2>Por que aqui, e não na fatia 3.3</h2>
 * A {@code RevisarConcordanciaUseCase} declara no próprio Javadoc que lê "o {@code .ass} PT-BR,
 * <b>sem inglês e sem cache</b>". Foi essa cegueira que obrigou o
 * {@code CorretorAcentoPorPadraoService} a decidir por LISTA FECHADA da palavra ANTERIOR —
 * {@code Isso|Isto|Essa|Esse|não|Você|Ela|Ele} — e é por isso que
 * <i>"também e motivo de preocupação"</i> passa: {@code também} não está na lista. A ironia está
 * escrita naquele mesmo arquivo, no padrão do {@code so}: <i>"Lista de palavra seguinte é frágil
 * por construção"</i>. A lição foi aprendida para o {@code so} e nunca aplicada ao {@code e}.
 *
 * <p>Este serviço mora no peer de QUALIDADE porque a mecânica é a mesma nas duas pontas: o
 * caminho de tradução tem o original em mãos ao gravar, e a tela 3.1 tem {@code originalEn} por
 * fala. A fatia decide QUANDO aplicar; a mecânica é uma só.
 *
 * <h2>O prejuízo que originou, medido em 03/09/2026</h2>
 * No acervo entregue (76.794 falas de diálogo, música fora, depois de a 3.3 já ter rodado em
 * agosto): <b>371 falas</b> com {@code e} onde cabe {@code é} e <b>195</b> com {@code esta} onde
 * cabe {@code está}. O ZZ sozinho tem 166. No episódio 1 do ZZ a 3.3 corrigiu 4 falas em 705.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li><b>Não escreve mais verbos do que o inglês tem.</b> A conta vale para a fala inteira: se
 *       as trocas passam do que falta, nenhuma é feita, porque não há como saber qual delas é a
 *       certa. O {@code é} é presente, e também não pode passar dos verbos no presente.</li>
 *   <li><b>Na dúvida, NÃO corrige.</b> Quando o inglês tem coordenador, qual {@code e} é o verbo
 *       vira adivinhação, e o serviço se abstém. Medido em 03/09/2026, antes da conta dos verbos:
 *       a regra estrita alcançava 350 das 371 falas e recusava 21. Corretor que estraga texto certo
 *       é pior que corretor nenhum, e as 21 ficam para a rota que consulta o LLM.</li>
 *   <li>Original ausente ou em branco NÃO autoriza palpite: devolve o texto intacto. É a mesma
 *       falha-fechada do resto do projeto — sem a prova, não há correção.</li>
 *   <li>Fronteira de termo pela {@link FronteiraTermoAss}: a quebra {@code \N} do ASS ocupa dois
 *       caracteres e o {@code N} é letra, então sem ela o {@code e} colado à quebra não é visto.
 *       Foi assim que 11 das 12 formas do dicionário sobreviveram no acervo em 04/08.</li>
 *   <li>Não toca em tag: o padrão exige fronteira de palavra, e {@code {\i1}} não a produz.</li>
 *   <li>Sem estado; só JDK e Spring. Não conhece cache, LLM nem legenda.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Texto ou original {@code null}/vazio devolve o texto como veio; nunca lança. Nenhuma troca
 * aplicável devolve a mesma instância.
 */
@Component
public class CorretorHomografoComOriginal {

    /** O que separa duas palavras na legenda: espaço, quebra do ASS e tag. */
    private static final String SEPARADOR = "(?:\\s|\\\\[Nnh]|\\{[^{}]*})+";

    /** {@code \N}, {@code \n} e {@code \h} do ASS no original ingles: separadores para a prova. */
    private static final Pattern QUEBRA_OU_ESPACO_ASS = Pattern.compile("\\\\[Nnh]");

    /** Formas de {@code to be} no original. Sem elas não há verbo para o {@code é} traduzir. */
    private static final Pattern VERBO_SER_INGLES = Pattern.compile(
        "\\b(?:is|are|am|was|were|be|been|isn't|aren't|wasn't|weren't)\\b"
            + "|(?<=\\w)'s\\b|(?<=\\w)'re\\b|(?<=\\w)'m\\b",
        Pattern.CASE_INSENSITIVE);

    /**
     * Verbos {@code to be} do inglês que o português escreve com uma forma conjugada de {@code ser} ou
     * {@code estar}. O {@code be} sozinho fica fora, porque vira infinitivo ({@code "to be an
     * adult"}, {@code "ser adulto"}); conta só depois de {@code will}, {@code would} e parecidos
     * ({@code "It'll be"}, {@code "Será"}) e em {@code seems to be}.
     */
    private static final Pattern SER_CONJUGADO_INGLES = Pattern.compile(
        "\\b(?:is|are|am|was|were|been|isn't|aren't|wasn't|weren't|ain't)\\b"
            + "|(?<=\\w)'s\\b|(?<=\\w)'re\\b|(?<=\\w)'m\\b"
            + "|\\b(?:seems?|appears?|seemed|appeared)\\s+to\\s+be\\b"
            + "|(?:\\b(?:will|shall|would|won't)|'ll|'d)(?:\\s+not)?\\s+be\\b",
        Pattern.CASE_INSENSITIVE);

    /** Os verbos do inglês que {@code é} pode traduzir: presente, fora a primeira pessoa. */
    private static final Pattern SER_PRESENTE_INGLES = Pattern.compile(
        "\\b(?:is|are|isn't|aren't|ain't)\\b|(?<=\\w)'s\\b|(?<=\\w)'re\\b",
        Pattern.CASE_INSENSITIVE);

    /** Formas conjugadas de {@code ser} e {@code estar} já escritas na tradução, com o acento certo. */
    private static final Pattern SER_OU_ESTAR_PORTUGUES = Pattern.compile(
        FronteiraTermoAss.INICIO
            + "(?:é|são|sou|somos|era|eram|éramos|foi|foram|fui|fomos|será|serão|serei|seremos|seria|"
            + "seriam|seja|sejam|fosse|fossem|for|forem|está|estão|estou|estamos|estava|estavam|"
            + "estávamos|esteve|estive|estiveram|estará|estarão|estaria|estariam|esteja|estejam|"
            + "estivesse|estivessem|estiver|estiverem|tá|tô)"
            + FronteiraTermoAss.FIM,
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /**
     * O que pode virar {@code e} em português. A vírgula entra porque o português coordena com
     * {@code e} o que o inglês separa por vírgula — <i>"Come here, sit down"</i> vira
     * <i>"Venha aqui e sente-se"</i>. Contar o lado inglês por CIMA faz a correção sair por
     * BAIXO, que é o lado seguro de errar.
     */
    private static final Pattern COORDENADOR_INGLES =
        Pattern.compile("\\band\\b|&|,|;|:", Pattern.CASE_INSENSITIVE);

    /** Demonstrativo no original: só ele autoriza {@code esta} a ser demonstrativo. */
    private static final Pattern DEMONSTRATIVO_INGLES =
        Pattern.compile("\\b(?:this|that|these|those)\\b", Pattern.CASE_INSENSITIVE);

    /**
     * Conjunção que ABRE a fala, dos dois lados. {@code "And Kamille's condition is..."} vira
     * {@code "E o estado de Kamille..."}: aquele {@code E} coordena com a fala ANTERIOR e é
     * legítimo. Tirá-lo só de um lado desequilibra a conta — foi o primeiro caso-controle a
     * reprovar quando esta regra nasceu.
     */
    private static final Pattern ABERTURA_INGLES =
        Pattern.compile("^(?:And|But|So|Then)\\s+", Pattern.CASE_INSENSITIVE);
    private static final Pattern ABERTURA_PORTUGUES =
        Pattern.compile("^(?:E|Mas|Ent[ãa]o)\\s+", Pattern.CASE_INSENSITIVE);

    private static final Pattern E_SOLTO = Pattern.compile(
        FronteiraTermoAss.INICIO + "(e)" + FronteiraTermoAss.FIM);
    private static final Pattern ESTA_SOLTO = Pattern.compile(
        FronteiraTermoAss.INICIO + "([Ee]sta)" + FronteiraTermoAss.FIM);

    /**
     * Marcador de FUTURO no original. A forma contraída depois de pronome entra sem fronteira à
     * esquerda de propósito: {@code you'll}, {@code We'll}, {@code he'll} são o futuro mais comum
     * na fala, e exigir fronteira ali os perde. <b>Medido:</b> 3 das 4 abstenções da primeira
     * versão desta medição eram exatamente essa forma.
     *
     * <p>{@code 'd} fica FORA: {@code "he'd probably die"} é condicional, não futuro, e a
     * tradução correta é {@code morreria}. A única abstenção que sobra no acervo é essa, e ela
     * está certa.
     */
    private static final Pattern FUTURO_INGLES = Pattern.compile(
        "\\b(?:will|shall|going to|gonna)\\b|won't|shan't|'ll",
        Pattern.CASE_INSENSITIVE);

    /**
     * Marcador de ANTERIORIDADE que obriga a abstenção. Com {@code had} no original, alguma forma
     * do português pode ser mais-que-perfeito legítimo, e não há como saber QUAL — é o mesmo
     * recuo que {@code podeTrocarE} faz diante de um coordenador.
     */
    private static final Pattern ANTERIOR_INGLES =
        Pattern.compile("\\bhad\\b", Pattern.CASE_INSENSITIVE);

    /**
     * Futuro do presente na 3ª pessoa escrito SEM o acento. Lista FECHADA, tirada do acervo
     * publicado, e cada forma tem o par acentuado como futuro do MESMO verbo.
     *
     * <p><b>{@code vira} está FORA de propósito</b>, e é a fronteira desta regra: {@code vira} é
     * presente de <i>virar</i> e {@code virá} é futuro de <i>vir</i> — dois verbos diferentes. As
     * duas ocorrências no acervo estão CORRETAS ({@code "Essa maquina não vira rapidamente"},
     * {@code "Você vira para perseguir"}), e uma delas tem {@code we'll} numa oração vizinha.
     * Incluí-la corromperia tradução boa, que é o dano que esta classe existe para evitar.
     */
    private static final Pattern FUTURO_SEM_ACENTO = Pattern.compile(
        FronteiraTermoAss.INICIO
            + "(durara|chegara|ficara|partira|acabara|voltara|escondera|começara|morrera|virara)"
            + FronteiraTermoAss.FIM,
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a fala com {@code é} e {@code está} acentuados onde o
     * original inglês PROVA que são verbo.
     *
     * <p>INVARIANTES DO DOMÍNIO: só troca o que o original autoriza; preserva a caixa
     * ({@code Esta} vira {@code Está}); não altera mais nada do texto. O que está entre chaves fica
     * fora dos DOIS lados: a regra conta os verbos do inglês e os da tradução, e esconder o
     * comentário só da tradução deixaria um verbo sobrando no inglês, que acentuaria a conjunção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada nula/vazia, ou original sem verbo {@code to
     * be}, devolve o texto como veio.
     *
     * @param originalIngles a fala original; {@code null} ou vazia desliga a correção
     * @param traduzido      a fala traduzida a corrigir
     * @return a fala corrigida, ou a original quando nada se aplica
     */
    public String corrigir(String originalIngles, String traduzido) {
        if (traduzido == null || traduzido.isBlank()
            || originalIngles == null || originalIngles.isBlank()) {
            return traduzido;
        }
        // O INGLES e lido como prova por padroes com \b, e o N da quebra \N do ASS e letra:
        // "losing\Nand is quick" escondia o "and" (14/10/2026, Reconguista I, falas 344 e 1223 —
        // a 2.1 publicou "perder\Né age"). A quebra, o \n e o espaco fixo \h viram espaco SO na
        // copia usada como prova; o texto traduzido nao muda por isso.
        String prova = QUEBRA_OU_ESPACO_ASS.matcher(SoTextoVisivel.semMiolo(originalIngles)).replaceAll(" ");
        return SoTextoVisivel.aplicar(traduzido, visivel -> corrigirVisivel(prova, visivel));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as trocas, sobre a fala com o interior das chaves escondido.
     *
     * <p>INVARIANTES DO DOMÍNIO: o futuro não depende do verbo {@code to be}; o reparo do que versões
     * anteriores escreveram vem antes das trocas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: inglês sem {@code to be} devolve a fala só com o futuro.
     */
    private String corrigirVisivel(String originalIngles, String traduzido) {
        // O FUTURO NAO DEPENDE DO VERBO "to be", entao ele age ANTES do portao abaixo. Amarrar
        // as duas coisas faria "This war will end someday." -> "esta guerra acabara" sair sem
        // correcao, porque nao ha "is/are/was" no original.
        String saida = acentuarFuturo(originalIngles, traduzido);
        if (!VERBO_SER_INGLES.matcher(originalIngles).find()) {
            return saida;
        }
        // O REPARO vem ANTES das trocas, e cada um mora na mesma regra da troca que o desfaz: a
        // 2.1 reaplica este corretor sobre o cache a cada execucao, e o cache guarda o que as
        // versoes anteriores escreveram. Sem o reparo, "Oitenta é Seis" ficava para sempre.
        saida = repararCem(repararNumeralComposto(originalIngles, saida));
        if (podeTrocarE(originalIngles)) {
            saida = acentuarE(originalIngles, saida);
        }
        if (DEMONSTRATIVO_INGLES.matcher(originalIngles).find()) {
            saida = repararDemonstrativoAcentuado(saida);
        } else {
            saida = acentuarEsta(originalIngles, saida);
        }
        return saida;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca {@code e} por {@code é} na fala em que o inglês tem um verbo que a
     * tradução ainda não escreveu.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala não fica com mais verbos do que o inglês, nem com mais {@code
     * é} do que ele tem no presente. Ou todas as trocas cabem, ou nenhuma é feita.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem verbo faltando, devolve a mesma instância.
     */
    private String acentuarE(String originalIngles, String texto) {
        String comVerbo = trocar(texto, E_SOLTO, "é", preservaAbertura(texto), this::eNaoPodeSerVerbo);
        int novos = contar(E_ACENTUADO_SOLTO, comVerbo) - contar(E_ACENTUADO_SOLTO, texto);
        boolean cabem = novos <= verbosQueFaltam(originalIngles, texto)
            && novos <= contar(SER_PRESENTE_INGLES, originalIngles);
        return cabem ? comVerbo : texto;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca {@code esta} por {@code está} quando é o verbo: sempre antes de
     * gerúndio ({@code "quem esta pilotando"}) e, nas outras posições, quando o inglês tem um verbo
     * que a tradução ainda não escreveu.
     *
     * <p>INVARIANTES DO DOMÍNIO: fora do gerúndio, ou todas as trocas cabem no que falta, ou nenhuma é
     * feita. Quem chama já conferiu que o inglês não tem demonstrativo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem verbo faltando, devolve o texto só com as trocas antes de
     * gerúndio; sem nenhuma, a mesma instância.
     */
    private String acentuarEsta(String originalIngles, String texto) {
        String antesDeGerundio = trocar(texto, ESTA_SOLTO, "está", 0,
            (fala, inicio, fim) -> !GERUNDIO.matcher(palavraDepois(fala, fim)).matches());
        String comTodos = trocar(antesDeGerundio, ESTA_SOLTO, "está", 0, this::estaSeguidaDeVerbo);
        int novos = contar(ESTA_SOLTO, antesDeGerundio) - contar(ESTA_SOLTO, comTodos);
        return novos <= verbosQueFaltam(originalIngles, antesDeGerundio) ? comTodos : antesDeGerundio;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantos verbos {@code to be} do inglês a tradução ainda não escreveu.
     *
     * <p>INVARIANTES DO DOMÍNIO: conta formas conjugadas dos dois lados. Na dúvida erra para menos, o
     * que deixa a fala como está: {@code foi} conta mesmo quando é do verbo {@code ir}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução com mais verbos que o inglês dá número negativo, e
     * nenhuma troca cabe.
     */
    private static int verbosQueFaltam(String originalIngles, String texto) {
        return contar(SER_CONJUGADO_INGLES, originalIngles) - contar(SER_OU_ESTAR_PORTUGUES, texto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas vezes o padrão aparece na fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: achados não se sobrepõem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada achado devolve zero.
     */
    private static int contar(Pattern padrao, String texto) {
        return (int) padrao.matcher(texto).results().count();
    }

    /**
     * Numerais por extenso que compõem um número com {@code e}: {@code "oitenta e seis"},
     * {@code "cento e vinte"}, {@code "duas e meia"}, {@code "mil e quinhentos"}.
     *
     * <p>O inglês não coordena número com {@code and} ({@code "Eighty-Six"}, {@code "one hundred
     * twenty"}, {@code "two thirty"}), então a falta do coordenador não prova nada entre dois
     * numerais. Foi assim que a 2.1 publicou {@code "Setor Oitenta é Seis"} no 86 E01 e
     * {@code "Cem é vinte Gardes"} no filme de Sidonia
     * (medido em 28/10/2026 no cache, 4 falas).
     */
    private static final java.util.Set<String> NUMERAL_EXTENSO = java.util.Set.of(
        "um", "uma", "dois", "duas", "três", "tres", "quatro", "cinco", "seis", "sete", "oito",
        "nove", "dez", "onze", "doze", "treze", "catorze", "quatorze", "quinze", "dezesseis",
        "dezessete", "dezoito", "dezenove", "vinte", "trinta", "quarenta", "cinquenta",
        "sessenta", "setenta", "oitenta", "noventa", "cem", "cento", "duzentos", "duzentas",
        "trezentos", "trezentas", "quatrocentos", "quatrocentas", "quinhentos", "quinhentas",
        "seiscentos", "seiscentas", "setecentos", "setecentas", "oitocentos", "oitocentas",
        "novecentos", "novecentas", "mil", "meia");

    private static final java.util.Set<String> DEZENA = java.util.Set.of(
        "vinte", "trinta", "quarenta", "cinquenta", "sessenta", "setenta", "oitenta", "noventa");

    private static final java.util.Set<String> UNIDADE = java.util.Set.of(
        "um", "uma", "dois", "duas", "três", "tres", "quatro", "cinco", "seis", "sete", "oito",
        "nove");

    /** O inglês que diz o número 1, sozinho ou no fim de um composto: {@code twenty-one}, {@code 21st}. */
    private static final Pattern UM_EM_INGLES = Pattern.compile("\\b(?:one|first)\\b|1", Pattern.CASE_INSENSITIVE);

    private static final java.util.Set<String> CENTENA = java.util.Set.of(
        "cento", "duzentos", "duzentas", "trezentos", "trezentas", "quatrocentos", "quatrocentas",
        "quinhentos", "quinhentas", "seiscentos", "seiscentas", "setecentos", "setecentas",
        "oitocentos", "oitocentas", "novecentos", "novecentas", "cem", "mil");

    /** Horas por extenso que admitem {@code "e meia"}. */
    private static final java.util.Set<String> HORA = java.util.Set.of(
        "uma", "duas", "três", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez",
        "onze", "doze", "meio-dia", "meia-noite");

    /**
     * Verbos que só cabem DEPOIS de um sujeito. {@code "Esta será uma missão perigosa"} traduz
     * {@code "It'll be a dangerous mission"}: o {@code esta} é o pronome que faz as vezes do
     * {@code it}, e {@code "Está será"} não é português em lugar nenhum. A regra antiga trocava
     * porque o inglês não tinha demonstrativo — e {@code it} não é demonstrativo, mas o
     * português o traduz por um (Zeta E25, Guilty Crown 21; medido em 28/10/2026).
     */
    private static final Pattern VERBO_FINITO_SEGUINTE = Pattern.compile(
        "(?:é|era|foi|será|seria|vai|ia|pode|podia|poderia|deve|devia|deveria|tem|tinha|fica|"
            + "ficou|parece|parecia|vem|veio|faz|fez|precisa|está|estava|estará)",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** {@code "Está é"} / {@code "Está será"} no começo de oração: o pronome escrito como verbo. */
    private static final Pattern ESTA_ACENTUADA_ABRINDO_ORACAO = Pattern.compile(
        "(^|[.!?…][\"'”»]?\\s*(?:\\\\N)?\\s*|" + FronteiraTermoAss.INICIO + "que\\s+)"
            + "(Está|está)(\\s+(?:é|era|foi|será|seria)"
            + FronteiraTermoAss.FIM + ")");

    /** Gerúndio: depois de {@code esta}, prova que é o verbo; depois de {@code e}, que não é. */
    private static final Pattern GERUNDIO =
        Pattern.compile("\\p{L}+(?:ando|endo|indo|ondo)", Pattern.CASE_INSENSITIVE);

    /**
     * O que vem DEPOIS de um {@code é} verbal nunca é gerúndio nem pretérito na 3ª do plural:
     * {@code "é manipulando"}, {@code "é transferindo-as"} e {@code "é passaram"} não são português.
     * Medido em 28/10/2026 no
     * Unicorn: a fala inglesa da 2.1 é um PEDAÇO da frase ({@code "\Nis conspiring with General
     * Staff HQ"}), o {@code and} ficou no evento seguinte, e a regra concluiu que todo {@code e}
     * era verbo.
     */
    private static final Pattern NAO_SEGUE_VERBO_SER = Pattern.compile(
        "[\\p{L}-]*(?:(?:ando|endo|indo|ondo)(?:-\\p{L}+)?|aram|eram|iram)", Pattern.CASE_INSENSITIVE);

    /**
     * {@code não} ou pronome com verbo conjugado logo depois do {@code e}: {@code "e não se
     * aproxima"}, {@code "e me diga"}. Depois do verbo {@code ser} só cabe o infinitivo ({@code "O
     * segredo é não se aproximar"}), então ali o {@code e} é conjunção. {@code nos} fica fora,
     * porque {@code "é nos fundos"} existe.
     */
    private static final Pattern NEGACAO_OU_PRONOME_COM_VERBO_CONJUGADO = Pattern.compile(
        "^" + SEPARADOR + "(?:não" + SEPARADOR + "(?:(?:se|me|te|nos|lhe|lhes|o|a|os|as)" + SEPARADOR + ")?+"
            + "|(?:me|te|lhe|lhes)" + SEPARADOR + ")(?!\\p{L}*r(?!\\p{L}))\\p{L}",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Palavra interrompida no meio: {@code "Vinte e qua..."}, {@code "Vinte e qua-"}. */
    private static final Pattern PALAVRA_INTERROMPIDA =
        Pattern.compile("^" + SEPARADOR + "(\\p{L}{2,})(?:\\.\\.|…|-(?!\\p{L}))");

    /** Palavras em "s" que não variam: {@code "Menos é mais"} e {@code "Inglês é simples"} existem. */
    private static final java.util.Set<String> INVARIAVEL_EM_S = java.util.Set.of(
        "mais", "menos", "demais", "antes", "depois", "atrás", "simples", "apenas", "jamais");

    /**
     * Binômios fixos: o inglês os diz numa palavra ({@code "Gentlemen!"}), o português com
     * {@code e}. Lista FECHADA, tirada do acervo (0083, {@code "Senhoras é senhores!"}).
     */
    private static final java.util.Set<String> BINOMIO_FIXO = java.util.Set.of(
        "senhoras|senhores", "damas|cavalheiros", "meninas|meninos", "meninos|meninas");

    /**
     * Substantivos de tempo que só o DEMONSTRATIVO precede: {@code "esta noite"} traduz
     * {@code "tonight"}, que não tem {@code this}. Lista fechada; {@code tarde} fica fora porque
     * {@code "Está tarde"} ({@code "It's late"}) é o verbo. Medido em 28/10/2026: 17 versos de
     * karaokê virariam {@code "está noite"}.
     */
    private static final java.util.Set<String> TEMPO_DEMONSTRATIVO = java.util.Set.of(
        "noite", "manhã", "semana", "vez", "madrugada", "época");

    /** {@code "Cem e vinte"} → {@code "Cento e vinte"}: com {@code e} depois, só existe {@code cento}. */
    private static final Pattern CEM_COMPOSTO = Pattern.compile(
        FronteiraTermoAss.INICIO + "([Cc]em)(?=\\s+e\\s+([\\p{L}]+))");

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o {@code e} solto em {@code [inicio, fim)} NÃO pode ser o
     * verbo, pelo que está escrito dos dois lados dele.
     *
     * <p>INVARIANTES DO DOMÍNIO: só regras que valem para qualquer fala. O {@code é} não fica dentro de
     * um número, não encosta em outro {@code é}, não liga dois plurais ({@code "sãos e salvos"} pediria
     * {@code são}) e não vem antes de gerúndio, pretérito no plural ou verbo conjugado com
     * {@code não} ou pronome.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code e} no começo ou no fim da fala é comparado com texto
     * vazio e nenhuma regra o segura.
     */
    private boolean eNaoPodeSerVerbo(String texto, int inicio, int fim) {
        String antes = palavraAntes(texto, inicio);
        String depois = palavraDepois(texto, fim);
        String resto = texto.substring(fim);
        return (NUMERAL_EXTENSO.contains(antes) && NUMERAL_EXTENSO.contains(depois))
            || (DEZENA.contains(antes) && comecaUnidadeInterrompida(resto))
            || BINOMIO_FIXO.contains(antes + "|" + depois)
            || "é".equals(antes) || "é".equals(depois)
            || (plural(antes) && plural(depois))
            || NAO_SEGUE_VERBO_SER.matcher(depois).matches()
            || NEGACAO_OU_PRONOME_COM_VERBO_CONJUGADO.matcher(resto).find();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a fala corta ali o nome de uma unidade, como em {@code "Vinte e
     * qua..."}, quando o personagem é interrompido no meio do número.
     *
     * <p>INVARIANTES DO DOMÍNIO: exige o sinal do corte (reticências ou hífen solto). {@code "O Nível
     * Vinte é do Bell"} não tem corte, e {@code do} não é tomado por {@code dois}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem palavra cortada, ou com começo que não é de número,
     * devolve {@code false}.
     */
    private static boolean comecaUnidadeInterrompida(String resto) {
        Matcher m = PALAVRA_INTERROMPIDA.matcher(resto);
        return m.find() && UNIDADE.stream()
            .anyMatch(unidade -> unidade.startsWith(m.group(1).toLowerCase(java.util.Locale.ROOT)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a palavra, em minúsculas, tem cara de plural.
     *
     * <p>INVARIANTES DO DOMÍNIO: verbo em {@code -mos} não é plural de nome ({@code "O que temos é
     * problemas"}), nem palavra curta ou que não varia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: singular em "s" ({@code inglês}, {@code país}) passa por
     * plural; como os dois lados precisam ser plurais, o efeito é deixar a fala como está.
     */
    private static boolean plural(String palavra) {
        return palavra.length() > 3 && palavra.endsWith("s") && !palavra.endsWith("mos")
            && !INVARIAVEL_EM_S.contains(palavra);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o {@code esta} em {@code [inicio, fim)} é pronome — sujeito
     * de um verbo, ou demonstrativo de um substantivo de tempo.
     */
    private boolean estaSeguidaDeVerbo(String texto, int inicio, int fim) {
        String depois = palavraDepois(texto, fim);
        return VERBO_FINITO_SEGUINTE.matcher(depois).matches() || TEMPO_DEMONSTRATIVO.contains(depois);
    }

    /** PROPÓSITO DE NEGÓCIO: {@code cem} seguido de {@code e} + numeral vira {@code cento}. */
    private String repararCem(String texto) {
        Matcher m = CEM_COMPOSTO.matcher(texto);
        StringBuilder saida = null;
        int ultimo = 0;
        while (m.find()) {
            if (!NUMERAL_EXTENSO.contains(m.group(2).toLowerCase(java.util.Locale.ROOT))) {
                continue;
            }
            if (saida == null) {
                saida = new StringBuilder(texto.length());
            }
            saida.append(texto, ultimo, m.start(1)).append(m.group(1).charAt(0) == 'C' ? "Cento" : "cento");
            ultimo = m.end(1);
        }
        return saida == null ? texto : saida.append(texto, ultimo, texto.length()).toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: desfaz o {@code é} que versões anteriores deste corretor puseram
     * dentro de um numeral composto ({@code "Oitenta é Seis"} → {@code "Oitenta e Seis"}).
     *
     * <p>INVARIANTES DO DOMÍNIO: só a ESTRUTURA do numeral autoriza — dezena seguida de unidade,
     * centena ou {@code mil} seguidos de numeral, hora seguida de {@code meia}. {@code "três é
     * seis"} ({@code "three is six"}) não tem essa estrutura e fica como está. {@code um} e {@code uma}
     * só são número quando o inglês o diz: em {@code "Vinte é uma boa idade"} são artigo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada casando devolve a mesma instância.
     */
    private String repararNumeralComposto(String originalIngles, String texto) {
        boolean umEhNumero = UM_EM_INGLES.matcher(originalIngles).find();
        Matcher m = E_ACENTUADO_SOLTO.matcher(texto);
        StringBuilder saida = null;
        int ultimo = 0;
        while (m.find()) {
            String antes = palavraAntes(texto, m.start(1));
            String depois = palavraDepois(texto, m.end(1));
            boolean composto = (DEZENA.contains(antes) && UNIDADE.contains(depois))
                || (CENTENA.contains(antes) && NUMERAL_EXTENSO.contains(depois)
                    && !"meia".equals(depois))
                || (HORA.contains(antes) && "meia".equals(depois));
            composto &= umEhNumero || !(depois.equals("um") || depois.equals("uma"));
            if (!composto) {
                continue;
            }
            if (saida == null) {
                saida = new StringBuilder(texto.length());
            }
            saida.append(texto, ultimo, m.start(1)).append(m.group(1).equals("É") ? "E" : "e");
            ultimo = m.end(1);
        }
        return saida == null ? texto : saida.append(texto, ultimo, texto.length()).toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: desfaz {@code "Está é a Argama!"} quando o inglês PROVA o
     * demonstrativo ({@code "This is the Argama!"}). É o resíduo de antes de 14/10/2026, quando o
     * {@code \N} colado no {@code This} cegava a prova e a troca acontecia; o cache guardou.
     *
     * <p>INVARIANTES DO DOMÍNIO: só no começo de oração (ou logo depois de {@code que}) e só
     * antes de forma de {@code ser}. {@code "o núcleo que você está é parte"} tem sujeito antes do
     * {@code está} e não casa.
     */
    private String repararDemonstrativoAcentuado(String texto) {
        Matcher m = ESTA_ACENTUADA_ABRINDO_ORACAO.matcher(texto);
        StringBuilder saida = null;
        int ultimo = 0;
        while (m.find()) {
            if (saida == null) {
                saida = new StringBuilder(texto.length());
            }
            saida.append(texto, ultimo, m.start(2)).append(m.group(2).charAt(0) == 'E' ? "Esta" : "esta");
            ultimo = m.end(2);
        }
        return saida == null ? texto : saida.append(texto, ultimo, texto.length()).toString();
    }

    private static final Pattern E_ACENTUADO_SOLTO = Pattern.compile(
        FronteiraTermoAss.INICIO + "([éÉ])" + FronteiraTermoAss.FIM);

    private static final Pattern PALAVRA_FINAL = Pattern.compile("([\\p{L}-]+)$");
    private static final Pattern PALAVRA_INICIAL = Pattern.compile("^([\\p{L}-]+)");
    private static final Pattern SEPARADOR_FINAL = Pattern.compile(SEPARADOR + "$");
    private static final Pattern SEPARADOR_INICIAL = Pattern.compile("^" + SEPARADOR);

    /** A palavra imediatamente antes de {@code pos}, em minúsculas, saltando espaço, quebra e tag. */
    private static String palavraAntes(String texto, int pos) {
        String antes = SEPARADOR_FINAL.matcher(texto.substring(0, pos)).replaceFirst("");
        Matcher m = PALAVRA_FINAL.matcher(antes);
        return m.find() ? m.group(1).toLowerCase(java.util.Locale.ROOT) : "";
    }

    /** A palavra imediatamente depois de {@code pos}, em minúsculas, saltando espaço, quebra e tag. */
    private static String palavraDepois(String texto, int pos) {
        String depois = SEPARADOR_INICIAL.matcher(texto.substring(pos)).replaceFirst("");
        Matcher m = PALAVRA_INICIAL.matcher(depois);
        return m.find() ? m.group(1).toLowerCase(java.util.Locale.ROOT) : "";
    }

    /** Veto de uma troca, olhando o texto ao redor do achado {@code [inicio, fim)}. */
    @FunctionalInterface
    private interface VetoDeTroca {
        boolean veta(String texto, int inicio, int fim);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: repõe o acento do futuro do presente quando o ORIGINAL INGLÊS prova
     * que a fala está no futuro. {@code "This war will end someday."} traduzido como
     * {@code "esta guerra acabara"} fica {@code "acabará"} — e {@code acabara} sem acento é o
     * mais-que-perfeito, palavra válida que nenhum dicionário acusa.
     *
     * <h2>Por que o inglês, e por que não o dicionário</h2>
     * {@code NormalizadorAcentosComuns} só toca forma cuja grafia sem acento NUNCA é palavra em
     * português, e recusa esta classe com razão. O contexto que falta está no original: se o
     * inglês traz marcador de futuro, o português não pode estar no mais-que-perfeito.
     *
     * <h2>O prejuízo MEDIDO — 2026-09-14, acervo publicado</h2>
     * 134 pares casados pela chave completa do evento ASS. Denominador: <b>20</b> falas
     * publicadas com uma das formas da lista. Desfecho da regra:
     * <pre>
     * corrige ........................... 19
     * abstem, sem marcador de futuro ..... 1   ("he'd probably die" e condicional, nao futuro)
     * abstem por "had" ................... 0   (nao existe no acervo)
     * </pre>
     * Exemplos reais: {@code "This war will end someday."} saiu {@code "guerra acabara"};
     * {@code "Fido will stay and hide."} saiu {@code "Fido ficara e se escondera"};
     * {@code "the Albion will set out"} saiu {@code "o Albion partira"}.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>Abstém-se diante de {@code had} no original — anterioridade legítima possível.</li>
     *   <li>A caixa do achado é preservada ({@code Começara} vira {@code Começará}).</li>
     *   <li>O acento entra trocando o ÚLTIMO {@code a} por {@code á}: é a forma do futuro do
     *       presente na 3ª pessoa, e vale para as dez formas da lista sem tabela nenhuma.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Sem marcador de futuro, com {@code had}, ou sem nenhuma forma da lista, devolve o texto
     * exatamente como veio.
     */
    private String acentuarFuturo(String originalIngles, String traduzido) {
        if (!FUTURO_INGLES.matcher(originalIngles).find()
            || ANTERIOR_INGLES.matcher(originalIngles).find()) {
            return traduzido;
        }
        Matcher m = FUTURO_SEM_ACENTO.matcher(traduzido);
        StringBuilder saida = new StringBuilder();
        int ultimo = 0;
        while (m.find()) {
            String achado = m.group(1);
            // Caixa alta existe em legenda ASS: "COMEÇARA" tem de virar "COMEÇARÁ", não
            // "COMEÇARá". O acento herda a caixa da letra que ele substitui.
            int corte = Math.max(achado.lastIndexOf('a'), achado.lastIndexOf('A'));
            if (corte < 0) {
                continue;
            }
            char acentuada = achado.charAt(corte) == 'A' ? 'Á' : 'á';
            saida.append(traduzido, ultimo, m.start(1))
                .append(achado, 0, corte)
                .append(acentuada)
                .append(achado.substring(corte + 1));
            ultimo = m.end(1);
        }
        return ultimo == 0 ? traduzido : saida.append(traduzido.substring(ultimo)).toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o inglês não tem coordenador, que é a primeira condição para
     * um {@code e} solto ser o verbo. A segunda é a conta dos verbos, em {@link #acentuarE}.
     *
     * <p>INVARIANTES DO DOMÍNIO: um único coordenador no inglês já basta para a abstenção — não
     * há como saber QUAL {@code e} do português corresponde a ele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida devolve {@code false}, e nenhum {@code e} muda.
     */
    private boolean podeTrocarE(String originalIngles) {
        String semAbertura = ABERTURA_INGLES.matcher(originalIngles).replaceFirst("");
        return !COORDENADOR_INGLES.matcher(semAbertura).find();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantos caracteres do começo da fala ficam fora da troca, para a
     * conjunção que abre a fala sobreviver.
     */
    private int preservaAbertura(String traduzido) {
        Matcher m = ABERTURA_PORTUGUES.matcher(traduzido);
        return m.lookingAt() ? m.end() : 0;
    }

    /**
     * Troca as ocorrências a partir de {@code desde}, preservando a caixa do achado, exceto as que
     * o {@code veto} recusa pelo contexto.
     */
    private String trocar(String texto, Pattern padrao, String acentuado, int desde, VetoDeTroca veto) {
        Matcher m = padrao.matcher(texto);
        StringBuilder saida = new StringBuilder(texto.length());
        int ultimo = 0;
        boolean achou = false;
        while (m.find()) {
            if (m.start(1) < desde || veto.veta(texto, m.start(1), m.end(1))) {
                continue;
            }
            achou = true;
            String original = m.group(1);
            String troca = Character.isUpperCase(original.charAt(0))
                ? Character.toUpperCase(acentuado.charAt(0)) + acentuado.substring(1)
                : acentuado;
            saida.append(texto, ultimo, m.start(1)).append(troca);
            ultimo = m.end(1);
        }
        if (!achou) {
            return texto;
        }
        return saida.append(texto, ultimo, texto.length()).toString();
    }
}

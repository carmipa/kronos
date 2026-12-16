package org.traducao.projeto.raspagemRevisao.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.raspagemCorrecao.application.ProtetorTermosLoreService;
import org.traducao.projeto.raspagemRevisao.domain.ContextoRevisao;
import org.traducao.projeto.raspagemRevisao.domain.ResultadoDeteccaoConcordancia;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.qualidadeTraducao.application.VerificadorIdentificadorNumerico;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;
import org.traducao.projeto.core.presentation.ui.AnsiCores;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: o portão único por onde passa TODA proposta de correção antes de substituir
 * uma fala já publicada. Não importa de onde a proposta veio — corretor determinístico, memória de
 * correções deste arquivo, LLM ou Google —, ela responde às mesmas perguntas.
 *
 * <h2>Por que é uma peça só</h2>
 * Havia três chamadas ao mesmo método privado dentro do laço de falas. Se cada origem de correção
 * tivesse ganho a sua própria checagem, as regras teriam divergido em silêncio: a proposta do Google
 * passaria por uma régua e a do LLM por outra, e a diferença só apareceria numa legenda estragada.
 * O portão é o lugar onde a régua é única por construção, não por disciplina.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Na dúvida, REJEITA. Rejeitar custa uma correção não aplicada — a fala fica pendente e visível
 *       no relatório. Aceitar errado grava alucinação na legenda, e isso não tem desfazer
 *       automático.</li>
 *   <li>NÃO decide o desfecho da fala (manter/pendente/corrigir) e NÃO conta nada: só diz se a
 *       proposta pode ser gravada. Quem contabiliza é a sessão do arquivo.</li>
 *   <li>NÃO imprime. Devolve os avisos ao operador na ordem em que devem sair, porque a mensagem de
 *       rejeição precisa aparecer ENTRE a narração do problema e a linha seguinte do laço — imprimir
 *       daqui funcionaria hoje e quebraria no dia em que o chamador coletar antes de narrar.</li>
 *   <li>Uma proposta IDÊNTICA à tradução atual é rejeitada: "correção" que não muda nada contaria
 *       como corrigida no relatório e marcaria o arquivo como modificado, forçando regravação e
 *       backup de um arquivo que não mudou.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * {@link AlucinacaoDetectadaException} vinda do validador é desfecho previsto, não erro: vira
 * rejeição silenciosa. Nunca lança.
 */
@Service
public class GuardaCorrecaoSegura {

    private final ProtetorTermosLoreService protetorLore;
    private final ValidadorTraducaoService validador;
    private final ProtecaoLegendaAssService protecaoAss;
    private final AuditorProblemasLegendaService auditor;
    private final VerificadorIdentificadorNumerico numeros;

    /**
     * PROPÓSITO DE NEGÓCIO: reúne as cinco autoridades que podem vetar uma correção.
     * <p>INVARIANTES DO DOMÍNIO: guarda as referências recebidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação do portão.
     */
    public GuardaCorrecaoSegura(
            ProtetorTermosLoreService protetorLore,
            ValidadorTraducaoService validador,
            ProtecaoLegendaAssService protecaoAss,
            AuditorProblemasLegendaService auditor,
            VerificadorIdentificadorNumerico numeros) {
        this.protetorLore = protetorLore;
        this.validador = validador;
        this.protecaoAss = protecaoAss;
        this.auditor = auditor;
        this.numeros = numeros;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o veredicto do portão sobre uma proposta de correção.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code Rejeitada} carrega os avisos que o operador precisa ver, e a
     * lista VAZIA é um estado legítimo — parte das rejeições é silenciosa porque o desfecho
     * já aparece na linha PENDENTE do relatório. Usar {@code null} para "sem aviso" obrigaria todo
     * chamador a lembrar de checar.
     */
    public sealed interface Veredicto {

        /** A proposta pode substituir a fala. */
        record Aprovada() implements Veredicto {
        }

        /**
         * A proposta foi vetada e a fala atual permanece.
         *
         * @param avisosAoOperador mensagens a imprimir, na ordem; vazia quando a rejeição é silenciosa
         * @param motivo QUAL das perguntas barrou, para o relatório dizer mais que "sem melhoria"
         */
        record Rejeitada(List<String> avisosAoOperador, MotivoRecusa motivo) implements Veredicto {

            /** PROPÓSITO DE NEGÓCIO: normaliza a lista para imutável, blindando o chamador. */
            public Rejeitada {
                avisosAoOperador = List.copyOf(avisosAoOperador);
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nomeia a pergunta que vetou a proposta, para o relatório poder dizer
     * POR QUE a fala continua pendente.
     *
     * <h2>Por que existe</h2>
     * O portão sabia disso e jogava fora: toda recusa virava o mesmo
     * {@code LLM_REJEITADO_SEM_MELHORIA} no relatório. Medido em 2026-08-16 no 86 — a guarda de
     * repetição barrou duas propostas e o operador leu "resposta LLM inválida ou sem melhoria",
     * que não distingue alucinação de termo de lore alterado nem de advérbio dobrado. Sem o
     * motivo tipado não há como saber qual pergunta reprova mais, e portanto não há como afinar
     * nenhuma delas com medição.
     *
     * <p>É {@code enum} e não texto porque o relatório e as guardas comparam por identidade; o
     * vocabulário de motivos por substring desta fatia já custou caro
     * ({@code PoliticaRetraducao}, "contrato por SUBSTRING").
     */
    public enum MotivoRecusa {

        /** Proposta vazia, nula ou idêntica à fala atual. */
        VAZIA_OU_IGUAL("REVISAO_PROPOSTA_VAZIA_OU_IGUAL",
            "o provedor devolveu texto vazio ou igual ao que já está na legenda"),

        /** A proposta alteraria um termo canônico da lore. */
        TERMO_CANONICO("REVISAO_TERMO_CANONICO_ALTERADO",
            "a proposta alteraria um termo canônico da lore"),

        /**
         * A proposta traz número que não é o do inglês. Em 18/09/2026, "Universal Century 0001." foi gravada
         * na legenda como "Século Universal 0096."
         */
        NUMERO_TROCADO("REVISAO_NUMERO_TROCADO",
            "a proposta troca um número do original"),

        /** Alucinação detectada ou estrutura ASS suspeita. */
        ALUCINACAO_OU_SUSPEITA("REVISAO_ALUCINACAO_OU_ESTRUTURA",
            "a proposta foi barrada como alucinação ou estrutura ASS suspeita"),

        /** A proposta repete palavra que a fala não repetia. */
        REPETICAO_INTRODUZIDA("REVISAO_REPETICAO_INTRODUZIDA",
            "a proposta repete uma palavra que a fala não repetia"),

        /** A proposta trouxe um problema de auditoria que a fala não tinha. */
        PROBLEMA_NOVO("REVISAO_PROBLEMA_NOVO",
            "a proposta introduziu um problema que a fala não tinha"),

        /**
         * A proposta perdeu quebra de linha {@code \N} que a fala tinha — duas linhas viraram
         * uma, e a legenda deixa de caber na tela como o typesetter desenhou.
         */
        QUEBRA_DE_LINHA_PERDIDA("REVISAO_QUEBRA_DE_LINHA_PERDIDA",
            "a proposta juntou linhas que a fala separava com \\N"),

        /**
         * Um par de tags da proposta deixou de envolver letra alguma — sobrou pontuação órfã
         * ou o par ficou vazio, e o realce que ele carregava morreu.
         */
        TAG_SEM_CONTEUDO("REVISAO_TAG_SEM_CONTEUDO",
            "a proposta deixou um par de tags sem nenhuma letra dentro"),

        /**
         * A proposta MOVEU uma tag do miolo para a borda final, onde ela não tem mais texto para
         * afetar. O texto sai correto e o efeito visual morre em silêncio.
         *
         * <h2>O prejuízo MEDIDO — 2026-08-21, Gundam ZZ ep39</h2>
         * <pre>
         * antes  : I... have... had... {\alpha&amp;HFF&amp;}ENOUGH!
         * depois : Eu... tive... o bastante! {\alpha&amp;HFF&amp;}
         * </pre>
         * A transparência deixou de cair sobre {@code ENOUGH} e passou a não cair sobre nada.
         * NENHUMA regra de texto alcança isto: nenhuma letra ficou errada, nenhuma palavra
         * repetiu, nenhum par de tags esvaziou, e a quebra de linha não se perdeu. O invariante
         * violado é POSICIONAL — tag que tinha texto depois dela não pode terminar a proposta
         * sem nada depois.
         *
         * <p>Foi a segunda das duas corrupções que a corrida da 3.1 gravou no ZZ. A outra, a
         * palavra colada do ep29, já tinha guarda; esta não tinha nenhuma.
         */
        TAG_FICOU_INERTE("REVISAO_TAG_FICOU_INERTE",
            "a proposta moveu uma tag para a borda, onde ela nao afeta mais nenhum texto"),

        /**
         * A proposta traz marcador TÉCNICO — {@code [[...]]} — que o espectador leria na tela.
         * Achado no acervo em 22/08/2026, depois de as 12 obras passarem pela 3.1: duas falas
         * gravadas com marcador cru.
         * <pre>
         * ZZ ep?  : Oh, [[Lady Haman]]. [[Lady Haman]]! [[Lady Haman]]!
         * DanMachi: {\an8}[[]TAG0] Atenção, hóspedes, o Spoon Aqua partirá agora.
         * </pre>
         * O primeiro o MODELO inventou: nem o {@code ProtetorTermosLoreService} (que usa
         * {@code ZXQLORE0QXZ}) nem o {@code MascaradorTags} (que usa {@code [[TAG0]]}) produzem
         * {@code [[Nome]]}. O segundo é um {@code [[TAG0]]} MUTILADO, que escapou por não casar
         * o padrão exato do desmascarador. Nenhuma das validações existentes olhava para isso.
         */
        MARCADOR_TECNICO_VAZADO("REVISAO_MARCADOR_TECNICO",
            "a proposta contém marcador técnico [[...]], que o espectador leria na tela"),

        /** A proposta continua suspeita e não reduziu os motivos. */
        SEM_MELHORIA("REVISAO_SEM_MELHORIA",
            "a proposta continua suspeita e não reduziu os motivos da auditoria");

        private final String codigo;
        private final String descricao;

        MotivoRecusa(String codigo, String descricao) {
            this.codigo = codigo;
            this.descricao = descricao;
        }

        /** PROPÓSITO DE NEGÓCIO: o código que vai para o {@code DetalheRevisao} e para o dataset. */
        public String codigo() {
            return codigo;
        }

        /** PROPÓSITO DE NEGÓCIO: a frase que o operador lê no relatório, em vez do nome da constante. */
        public String descricao() {
            return descricao;
        }
    }

    private static final Veredicto APROVADA = new Veredicto.Aprovada();

    /**
     * PROPÓSITO DE NEGÓCIO: rejeição que não fala com o operador, mas ainda declara o motivo.
     * <p>INVARIANTES DO DOMÍNIO: silenciosa é sobre o CONSOLE, não sobre o relatório — a fala
     * continua sendo contada como pendente, e pendência sem causa registrada é a saída vazia
     * ambígua que este código existe para não produzir.
     */
    private static Veredicto silenciosa(MotivoRecusa motivo) {
        return new Veredicto.Rejeitada(List.of(), motivo);
    }

    /**
     * Piso de letras para uma palavra contar na checagem de repetição introduzida. Abaixo dele estão
     * as palavras que o português repete por gramática — {@code que}, {@code de}, {@code ela} —, cuja
     * repetição não é sinal de defeito nenhum.
     */
    private static final int PISO_PALAVRA_LONGA = 4;

    /** Um bloco {@code {...}} do ASS. */
    private static final java.util.regex.Pattern BLOCO_DE_TAG =
        java.util.regex.Pattern.compile("\\{[^}]*\\}");

    /** Quebra de linha, espaco duro e espaco: separador legitimo entre dois pares de tag. */
    private static final java.util.regex.Pattern SEPARADOR_ESTRUTURAL =
        java.util.regex.Pattern.compile("(?:\\s|\\\\[Nnh])*");

    private static final java.util.regex.Pattern TEM_LETRA =
        java.util.regex.Pattern.compile("\\p{L}");

    /**
     * PROPÓSITO DE NEGÓCIO: submete uma proposta às perguntas do portão, na ordem de custo crescente —
     * é vazia ou igual? mexeu em termo canônico? trocou um número do original? é alucinação ou
     * resposta estruturalmente suspeita? repetiu palavra que a fala não repetia? introduziu um
     * problema que não existia? sobrou problema demais?
     *
     * <p>INVARIANTES DO DOMÍNIO: a última pergunta é a que dá sentido às outras — aceitar exige
     * MELHORA MENSURÁVEL. Uma proposta que continua suspeita só passa se resolveu mais problemas do
     * que a fala original tinha; empatar não basta, porque trocar um defeito por outro do mesmo
     * tamanho gasta uma chamada externa e um backup para não melhorar a legenda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; qualquer exceção prevista vira rejeição.
     *
     * @param original o texto inglês de referência
     * @param traducaoAtual a fala como está hoje na legenda
     * @param candidata a proposta de substituição
     * @param auditoriaAnterior a auditoria da fala ATUAL, base de comparação da melhora
     * @param contexto lore e termos protegidos da obra
     */
    /**
     * Qualquer coisa entre colchetes DUPLOS. É a forma de todo marcador técnico do pipeline
     * ({@code [[TAG0]]}) e também da que o modelo inventa ({@code [[Lady Haman]]}). Legenda de
     * anime não usa colchete duplo: o padrão pode ser largo sem custo.
     */
    private static final java.util.regex.Pattern MARCADOR_TECNICO =
        java.util.regex.Pattern.compile("\\[\\[|]]");

    public Veredicto avaliar(
        String original,
        String traducaoAtual,
        String candidata,
        ResultadoDeteccaoConcordancia auditoriaAnterior,
        ContextoRevisao contexto
    ) {
        if (candidata == null || candidata.isBlank() || candidata.equals(traducaoAtual)) {
            return silenciosa(MotivoRecusa.VAZIA_OU_IGUAL);
        }
        // PRIMEIRA pergunta do portão, e a mais barata: marcador técnico na legenda é defeito
        // que o ESPECTADOR lê. Vem antes das demais porque nenhuma delas olha para isso — as
        // duas falas do acervo passaram por todas e foram gravadas.
        if (MARCADOR_TECNICO.matcher(candidata).find()
            && !MARCADOR_TECNICO.matcher(traducaoAtual == null ? "" : traducaoAtual).find()) {
            return new Veredicto.Rejeitada(List.of("     " + AnsiCores.YELLOW
                + "Correção rejeitada: a proposta traz marcador técnico [[...]]."
                + AnsiCores.RESET),
                MotivoRecusa.MARCADOR_TECNICO_VAZADO);
        }
        List<String> termosAlterados = protetorLore.termosCanonicosAlterados(
            original, candidata, contexto.lore(), contexto.termosProtegidos());
        if (!termosAlterados.isEmpty()) {
            return new Veredicto.Rejeitada(List.of("     " + AnsiCores.YELLOW
                + "[LORE] Correção rejeitada: alteraria termo(s) canônico(s): "
                + String.join(", ", termosAlterados) + AnsiCores.RESET),
                MotivoRecusa.TERMO_CANONICO);
        }
        // Comparativa, como a de repetição: só recusa o número que a PROPOSTA trocou. Se a fala da legenda já
        // diverge do inglês do mesmo jeito, a proposta que conserta outra coisa não é culpada por ele.
        String numeroTrocado = numeros.divergencia(original, candidata);
        if (numeroTrocado != null && !numeroTrocado.equals(numeros.divergencia(original, traducaoAtual))) {
            return new Veredicto.Rejeitada(List.of("     " + AnsiCores.YELLOW
                + "Correção rejeitada: a proposta troca um número do original: " + numeroTrocado
                + AnsiCores.RESET),
                MotivoRecusa.NUMERO_TROCADO);
        }
        try {
            validador.validarFala(candidata);
            if (protecaoAss.respostaSuspeita(original, candidata)) {
                return silenciosa(MotivoRecusa.ALUCINACAO_OU_SUSPEITA);
            }
        } catch (AlucinacaoDetectadaException e) {
            return silenciosa(MotivoRecusa.ALUCINACAO_OU_SUSPEITA);
        }
        // Duas perguntas, e SO a primeira se abstem quando a fala ainda e o ingles: contar
        // palavra portuguesa contra texto ingles nao mede nada, mas "a proposta colou duas
        // palavras iguais?" independe de idioma. Juntas num if so, a abstencao desligava as
        // duas — foi assim que "It is you" virou "E e voce" no ZZ ep29 em 21/08/2026.
        boolean falaAindaEmIngles = aFalaAindaEhOOriginalIngles(original, traducaoAtual);
        if ((!falaAindaEmIngles && repetiuPalavraQueAFalaNaoRepetia(traducaoAtual, candidata))
            || colouPalavrasIguaisQueAFalaNaoColava(traducaoAtual, candidata)) {
            return new Veredicto.Rejeitada(List.of("     " + AnsiCores.YELLOW
                + "Correção rejeitada: a proposta repete uma palavra que a fala não repetia."
                + AnsiCores.RESET),
                MotivoRecusa.REPETICAO_INTRODUZIDA);
        }
        if (perdeuQuebraDeLinha(traducaoAtual, candidata)) {
            return new Veredicto.Rejeitada(List.of("     " + AnsiCores.YELLOW
                + "Correção rejeitada: a proposta juntou linhas que a fala separava com \\N."
                + AnsiCores.RESET),
                MotivoRecusa.QUEBRA_DE_LINHA_PERDIDA);
        }
        if (parDeTagsFicouSemLetra(traducaoAtual, candidata)) {
            return new Veredicto.Rejeitada(List.of("     " + AnsiCores.YELLOW
                + "Correção rejeitada: a proposta deixou um par de tags sem nenhuma letra dentro."
                + AnsiCores.RESET),
                MotivoRecusa.TAG_SEM_CONTEUDO);
        }
        // LOGO DEPOIS da pergunta de par vazio, porque as duas cuidam de tag que perdeu efeito e
        // esta é a que a de par NÃO alcança: aqui o par continua íntegro e é a POSIÇÃO que muda.
        if (tagFicouInerte(traducaoAtual, candidata)) {
            return new Veredicto.Rejeitada(List.of("     " + AnsiCores.YELLOW
                + "Correção rejeitada: a proposta moveu uma tag para a borda, onde ela não afeta mais texto algum."
                + AnsiCores.RESET),
                MotivoRecusa.TAG_FICOU_INERTE);
        }
        ResultadoDeteccaoConcordancia posterior = auditor.auditar(original, candidata);
        // Compara por CATEGORIA do motivo, não pela string inteira. Os motivos de concordância
        // embutem o TRECHO casado da fala (DetectorConcordanciaService: descricao + ": \"" + trecho),
        // então o MESMO defeito reescrito com outras palavras tinha string diferente e era lido como
        // "problema novo". Isso barrava, por PROBLEMA_NOVO antes de o `melhorou` rodar, uma correção
        // que REDUZIA os problemas — remove o inglês residual (escopo da 3.1) e deixa o gênero para a
        // 3.3 —, e o resíduo ficava gravado na legenda. Reproduzido em 2026-09-16 (anterior=4 →
        // posterior=3, ainda rejeitado). Categoria estável faz o defeito reescrito não contar como novo.
        Set<String> categoriasAnteriores = auditoriaAnterior.motivos().stream()
            .map(GuardaCorrecaoSegura::categoriaMotivo)
            .collect(java.util.stream.Collectors.toSet());
        boolean introduziuProblemaNovo = posterior.motivos().stream()
            .map(GuardaCorrecaoSegura::categoriaMotivo)
            .anyMatch(categoria -> !categoriasAnteriores.contains(categoria));
        if (introduziuProblemaNovo) {
            return new Veredicto.Rejeitada(List.of("     " + AnsiCores.YELLOW
                + "Correção rejeitada: a proposta introduziu um problema diferente do original."
                + AnsiCores.RESET),
                MotivoRecusa.PROBLEMA_NOVO);
        }
        boolean melhorou = !posterior.suspeito()
            || posterior.motivos().size() < auditoriaAnterior.motivos().size();
        return melhorou ? APROVADA : silenciosa(MotivoRecusa.SEM_MELHORIA);
    }

    /** A palavra que a mensagem de recusa cita: {@code ("the")} no fim da descrição. */
    private static final java.util.regex.Pattern PALAVRA_CITADA_NO_FIM =
        java.util.regex.Pattern.compile(" \\(\"[^\"]*\"\\)$");

    /**
     * PROPÓSITO DE NEGÓCIO: reduz um motivo de auditoria à sua CATEGORIA estável, descartando o
     * trecho de fala que alguns motivos embutem ({@code descricao: "trecho"}). É o que faz "mesmo
     * defeito reescrito com outras palavras" contar como o MESMO problema na pergunta "introduziu
     * problema novo?", e não como um problema diferente.
     *
     * <p>INVARIANTES DO DOMÍNIO: corta no primeiro {@code ": "} — o separador que todo motivo com
     * texto embutido usa ({@code Resíduo em inglês ("the"): ...}, {@code Sujeito 'ele'...: "..."},
     * {@code Fala não traduzida (...): ...}) — e tira a palavra citada entre parênteses no fim: trocar
     * "the" por "over" é o mesmo defeito. Motivo sem texto (string fixa, como
     * {@code "Original indica masculino, ..."}) não tem esse separador e volta inteiro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo devolve string vazia.
     */
    static String categoriaMotivo(String motivo) {
        if (motivo == null) {
            return "";
        }
        int i = motivo.indexOf(": ");
        return i >= 0 ? PALAVRA_CITADA_NO_FIM.matcher(motivo.substring(0, i)).replaceFirst("") : motivo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: recusa a proposta que conserta o defeito medido e estraga a leitura,
     * repetindo uma palavra que a fala não repetia.
     *
     * <h2>Por que é COMPARATIVA e nunca absoluta</h2>
     * Repetição legítima é comum em fala: medidas <b>197 das 7.022</b> falas de diálogo do 86
     * (2,81%) já repetem uma palavra longa — {@code "Pare, pare!"}, {@code "Certo, certo."},
     * {@code "nossas unidades de combate não tripuladas"} depois de {@code "unidades de tamanho de
     * batalhão"}. Uma régua absoluta reprovaria as 197, e <b>guarda que reprova texto correto ensina
     * a desligar a guarda</b>. Por isso só conta o que a PROPOSTA acrescenta: repetição que já
     * existia na fala atual passa intacta.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>O piso de {@value #PISO_PALAVRA_LONGA} letras exclui o que se repete por gramática
     *       ({@code que}, {@code de}, {@code ela}), não por defeito.</li>
     *   <li>Usa {@code protecaoAss.textoVisivel} em vez de regex própria: o texto entre chaves do ASS
     *       não é fala, e escrever aqui um segundo extrator criaria a divergência que a catraca de
     *       regra duplicada entre fatias existe para impedir.</li>
     * </ul>
     *
     * <h2>O prejuízo que a originou — 2026-08-16, 86 Part 1</h2>
     * O detector acusou CERTO ({@code he} no inglês, {@code ela} na tradução) e o LLM devolveu
     * {@code "Provavelmente, ela provavelmente pensa que ele é uma boa cama."}: gênero corrigido,
     * advérbio dobrado. Rodada a mesma opção de menu outra vez, a via "consertou" apagando o sujeito
     * — {@code "Provavelmente, provavelmente pensa que ele é uma boa cama."} As duas foram gravadas
     * porque este portão media concordância e <b>não media regressão de fluência</b>. Nenhuma outra
     * opção do menu enxergava o defeito: a passada Google reauditou as mesmas 3.469 falas e não
     * tocou nelas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo, vazio ou sem palavra longa devolve
     * {@code false} — na ausência de sinal o portão não inventa veto, e as outras perguntas
     * seguem valendo.
     *
     * @param traducaoAtual a fala como está hoje na legenda
     * @param candidata a proposta de substituição
     * @return {@code true} quando a proposta acrescenta uma repetição inexistente na fala atual
     */
    /**
     * PROPÓSITO DE NEGÓCIO: a fala nunca foi traduzida — o que está na legenda ainda é o inglês.
     * Nesse caso a proposta é uma TRADUÇÃO, não um refinamento, e a pergunta de repetição não se
     * aplica.
     *
     * <h2>O prejuízo MEDIDO que a originou — 2026-08-17, Zeta Gundam</h2>
     * A checagem de repetição é comparativa: mede o que a proposta ACRESCENTA em relação à fala
     * de hoje. Isso pressupõe que a fala de hoje é português. Quando ela é o inglês intacto, a
     * comparação perde o sentido — o inglês
     * {@code "So, you're saying the Titans went to Side Four to prepare a colony drop?"} tem
     * {@code to} duas vezes, e qualquer tradução honesta repete {@code para} duas vezes. Como
     * {@code para} aparecia ZERO vezes no texto inglês, a regra lia repetição introduzida e
     * recusava. <b>Recusou o LLM e recusou o Google</b>, e a fala ficou em inglês.
     *
     * <p>Sobraram assim <b>2 falas de 27.987</b> no Zeta — não é volume, é CLASSE: era exatamente
     * o trabalho que a tela existe para fazer, barrado pela guarda criada um dia antes para conter
     * a degradação do mistral. Guarda que reprova o certo ensina a desligar a guarda.
     *
     * <p>INVARIANTES DO DOMÍNIO: compara TEXTO VISÍVEL, então diferença só de tag não conta como
     * "já traduzida"; as outras perguntas do portão continuam valendo integralmente — esta
     * abstenção é de UMA pergunta, não do portão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer um dos dois nulo devolve {@code false}, e a
     * pergunta de repetição volta a valer — na dúvida, o portão conserva o comportamento estrito.
     */
    /**
     * PROPÓSITO DE NEGÓCIO: a proposta juntou linhas que a fala separava — duas linhas de legenda
     * viraram uma só, e o que o typesetter desenhou para caber em duas deixa de caber.
     *
     * <h2>O prejuízo MEDIDO que a originou — 2026-08-17, Zeta S01E25</h2>
     * Assim que a pergunta de repetição parou de recusar tradução de fala ainda em inglês, esta
     * fala finalmente foi traduzida — e o Google devolveu:
     * <pre>
     * antes : {\i1}So, you're saying the Titans went to{\i0}\N{\i1}Side Four to prepare a colony drop?{\i0}
     * depois: {\i1}Então, você está dizendo que o Titans foi para Side Four se preparar para um lançamento de colônia?
     * </pre>
     * <b>O {@code \N} e três tags sumiram</b>: duas linhas viraram uma linha longa, com itálico
     * que nunca fecha. O portão aprovou porque media concordância e lore, e <b>não media
     * estrutura</b>. As outras cinco perguntas passaram todas — é gap de pergunta, não de rigor.
     *
     * <h2>Por que só {@code \N}, e não as tags</h2>
     * Perder itálico é AUTORIZADO por decisão do Paulo ("pode eliminar o itálico sem problema
     * algum"), e barrar tag aqui reprovaria correção legítima — guarda que reprova o certo ensina
     * a desligar a guarda. Quebra de linha é outra coisa: é LAYOUT, não estilo.
     *
     * <p>INVARIANTES DO DOMÍNIO: só reprova quando a proposta tem MENOS {@code \N} que a fala
     * atual. Acrescentar quebra é permitido; manter é permitido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo devolve {@code false} — na ausência de sinal o
     * portão não inventa veto.
     */
    private boolean perdeuQuebraDeLinha(String traducaoAtual, String candidata) {
        if (traducaoAtual == null || candidata == null) {
            return false;
        }
        return contarQuebras(candidata) < contarQuebras(traducaoAtual);
    }

    private static int contarQuebras(String texto) {
        int total = 0;
        for (int i = 0; i + 1 < texto.length(); i++) {
            if (texto.charAt(i) == '\\' && texto.charAt(i + 1) == 'N') {
                total++;
            }
        }
        return total;
    }

    /**
     * PROPOSITO DE NEGOCIO: a proposta manteve as tags mas moveu o texto, e um par passou a
     * envolver <b>nenhuma letra</b> — sobrou pontuacao orfa ou o par ficou vazio. O realce
     * morre e o que aparece na tela e lixo tipografico.
     *
     * <h2>O prejuizo MEDIDO — acervo inteiro, 2026-08-21</h2>
     * De 401 falas de dialogo cujo ingles tem tag no MIOLO e cuja traducao mudou, <b>385 saem
     * corretas</b>. As 16 restantes sao esta classe, e todas as 16 sao defeito. A pior forma
     * deixa a segunda linha da legenda com um unico sinal de pontuacao:
     * <pre>
     * EN : ...Don't stick pins into him[i0][quebra][i1]any further![i0]
     * PT : ...Nao coloque mais alfinetes nele[i0][quebra][i1]![i0]
     * </pre>
     * Outras formas medidas: par literalmente vazio ({@code amor [i1][i0] neste tipo}), virgula
     * duplicada dentro do par, e ponto orfao depois de tag de typesetting.
     *
     * <h2>Por que esta regra e nao "a tag saiu do miolo"</h2>
     * A POSICAO da tag nao discrimina: das 385 corretas, muitas reorganizam a tag porque a ordem
     * das palavras muda entre os idiomas. O que separa os dois grupos e o que sobra DENTRO do
     * par — nas boas ha palavra, nas 16 ha pontuacao ou nada.
     *
     * <h2>Invariantes do dominio</h2>
     * <ul>
     *   <li>Separador estrutural (quebra de linha, espaco duro, espaco) entre dois pares NAO
     *       conta: e legitimo e aparece nas duas versoes. Sem esta excecao a regra acusaria
     *       toda legenda de duas linhas.</li>
     *   <li>Comparativa: so acusa o que a PROPOSTA acrescenta. Fala que ja tinha par vazio
     *       continua passando — consertar as que ja estao no acervo e outra tarefa.</li>
     *   <li>NAO acusa quando a proposta simplesmente NAO TEM tags: perder o italico e decisao
     *       do Paulo (17/08, "pode eliminar o italico sem problema algum"). Sem par, sem regra.</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo devolve {@code false}; nunca lanca.
     */
    private boolean parDeTagsFicouSemLetra(String traducaoAtual, String candidata) {
        if (traducaoAtual == null || candidata == null) {
            return false;
        }
        return temParSemLetra(candidata) && !temParSemLetra(traducaoAtual);
    }

    /** Existe trecho ENTRE dois blocos de tag com conteudo mas sem nenhuma letra? */
    private static boolean temParSemLetra(String texto) {
        java.util.regex.Matcher m = BLOCO_DE_TAG.matcher(texto);
        int fimAnterior = -1;
        while (m.find()) {
            if (fimAnterior >= 0) {
                String entre = texto.substring(fimAnterior, m.start());
                // VAZIO nao e separador: {i1}{i0} colados sao o par que perdeu a palavra. O
                // padrao estrutural usa *, entao casaria com vazio e deixaria passar justamente
                // a forma mais grave — o teste do Guilty Crown ep14 pegou isso.
                boolean separadorLegitimo = !entre.isEmpty()
                    && SEPARADOR_ESTRUTURAL.matcher(entre).matches();
                if (!separadorLegitimo && !TEM_LETRA.matcher(entre).find()) {
                    return true;
                }
            }
            fimAnterior = m.end();
        }
        return false;
    }

    private boolean aFalaAindaEhOOriginalIngles(String original, String traducaoAtual) {
        if (original == null || traducaoAtual == null) {
            return false;
        }
        String visivelOriginal = protecaoAss.textoVisivel(original);
        String visivelAtual = protecaoAss.textoVisivel(traducaoAtual);
        if (visivelOriginal == null || visivelAtual == null || visivelOriginal.isBlank()) {
            return false;
        }
        return visivelOriginal.trim().equalsIgnoreCase(visivelAtual.trim());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: recusa a proposta que MOVEU uma tag do miolo para a borda final, onde
     * ela deixa de ter texto para afetar. O texto sai correto e o efeito visual morre calado.
     *
     * <h2>O prejuízo MEDIDO — 2026-08-21, Gundam ZZ ep39</h2>
     * <pre>
     * antes  : I... have... had... {\alpha&amp;HFF&amp;}ENOUGH!
     * depois : Eu... tive... o bastante! {\alpha&amp;HFF&amp;}
     * </pre>
     * A transparência caía sobre {@code ENOUGH} e passou a não cair sobre nada. Foi gravado na
     * legenda e só apareceu na conferência a olho.
     *
     * <h2>Por que nenhuma das outras cinco perguntas pega</h2>
     * Nenhuma letra ficou errada, nenhuma palavra repetiu, nenhum PAR de tags esvaziou (o par
     * continua íntegro), a quebra de linha não se perdeu e o auditor não vê problema novo. O
     * invariante violado é POSICIONAL, e posição é a única coisa que nenhuma regra de texto mede.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>Conta tags INERTES — as que não têm nenhuma letra depois de si. Só reprova quando a
     *       proposta tem MAIS inertes do que a fala já tinha, então o que já estava inerte segue
     *       passando.</li>
     *   <li>Tag de FECHAMENTO no fim é o caso normalíssimo do ASS: {@code {\i1}texto{\i0}} tem
     *       uma inerte nos dois lados, e a conta comparativa a ignora. Sem isso a guarda
     *       reprovaria quase toda fala em itálico, e guarda que reprova o correto é pior que
     *       guarda nenhuma.</li>
     *   <li>Separador estrutural depois da tag ({@code \N}, {@code \h}, espaço) NÃO conta como
     *       texto: {@code "...bastante! {\alpha}\N"} continua inerte.</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo devolve {@code false} — na dúvida a guarda
     * não reprova, porque a rejeição custa uma correção legítima. Não lança.
     */
    private boolean tagFicouInerte(String traducaoAtual, String candidata) {
        return contarTagsInertes(candidata) > contarTagsInertes(traducaoAtual);
    }

    /** Tags que não têm nenhuma letra depois de si — logo, não afetam texto nenhum. */
    private int contarTagsInertes(String texto) {
        if (texto == null || texto.isBlank()) {
            return 0;
        }
        int inertes = 0;
        var achado = BLOCO_DE_TAG.matcher(texto);
        while (achado.find()) {
            String depois = texto.substring(achado.end());
            if (!TEM_LETRA.matcher(depois).find()) {
                inertes++;
            }
        }
        return inertes;
    }

    private boolean repetiuPalavraQueAFalaNaoRepetia(String traducaoAtual, String candidata) {
        Map<String, Integer> antes = contarPalavrasLongas(traducaoAtual);
        Map<String, Integer> depois = contarPalavrasLongas(candidata);
        for (Map.Entry<String, Integer> palavra : depois.entrySet()) {
            if (palavra.getValue() >= 2 && palavra.getValue() > antes.getOrDefault(palavra.getKey(), 0)) {
                return true;
            }
        }
        return false;
    }

    /**
     * PROPOSITO DE NEGOCIO: a proposta GRUDOU duas palavras iguais que a fala nao grudava —
     * {@code "E e voce"} onde o original dizia {@code "It is you"}.
     *
     * <h2>Por que esta pergunta NAO se abstem quando a fala esta em ingles</h2>
     * A contagem de palavras longas se abstem, e com razao: comparar quantas vezes uma palavra
     * PORTUGUESA aparece contra um texto INGLES nao mede nada. Esta aqui e outra coisa — ela
     * pergunta se a PROPOSTA colou duas palavras identicas lado a lado, e isso independe do
     * idioma dos dois lados.
     *
     * <h2>O prejuizo MEDIDO — 2026-08-21, Gundam ZZ ep29</h2>
     * A abstencao que entrou em {@code 50ab80ac} desligava as DUAS perguntas de uma vez, porque
     * moravam no mesmo metodo. Resultado, gravado na legenda:
     * <pre>
     * EN : It {\i1}is{\i0} you, Roux Louka!
     * PT : E {\i1}e{\i0} voce, Roux Louka!     &lt;- "It is" virou "E e"
     * </pre>
     * A tag no miolo parte a frase e o tradutor duplica a palavra. O portao tinha a checagem que
     * pegava — {@code colarPalavrasIguais} normaliza caixa e parte em nao-letras, entao
     * {@code "E e voce"} vira {@code [e, e, voce]}, adjacentes e iguais — e ela nao rodou porque
     * eu a desliguei junto com a outra.
     *
     * <p>INVARIANTES DO DOMINIO: so acusa o que a PROPOSTA acrescenta. Fala que ja colava
     * ({@code "Ha ha ha ha ha!"}) passa intacta, e o {@code para ... para} legitimo do Zeta
     * tambem — aqueles dois nao sao adjacentes.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo ou sem palavra colada devolve {@code false}.
     */
    private boolean colouPalavrasIguaisQueAFalaNaoColava(String traducaoAtual, String candidata) {
        return !colarPalavrasIguais(traducaoAtual).containsAll(colarPalavrasIguais(candidata));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras que a fala cola em si mesmas — {@code "Pare, pare!"} —,
     * para a checagem anterior enxergar também o que o piso de {@value #PISO_PALAVRA_LONGA} letras
     * deixa passar.
     *
     * <h2>Por que precisa existir, e por que só na forma ADJACENTE</h2>
     * O piso de 4 letras não é folga: é o que impede a guarda de barrar a correção mais comum desta
     * ferramenta. Uma correção de pronome legitimamente acrescenta o sujeito —
     * {@code "Ele disse que viria"} → {@code "Ele disse que ele viria"} —, e {@code ele} passaria de
     * 1 para 2. Baixar o piso reprovaria exatamente o trabalho que a 3.1 existe para fazer.
     *
     * <p>A adjacência não tem esse problema: pronome acrescentado nunca cola no anterior. E o furo é
     * real, não hipotético — na 2ª rodada o mistral-nemo devolveu
     * {@code "Provavelmente, provavelmente pensa…"}, adjacente; só não escapou porque a palavra é
     * longa. Com palavra curta escaparia.
     *
     * <p>MEDIDO no 86 (2026-08-16): <b>57 das 7.022</b> falas de diálogo (0,81%) já colam palavras
     * iguais, e TODAS legítimas — {@code "Sim, sim."}, {@code "Certo, certo."},
     * {@code "Manhã! Manhã!"}, {@code "Buá! Buá!"}. Elas passam porque a comparação é do que a
     * PROPOSTA acrescenta: o que já estava colado na fala atual continua permitido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo ou sem texto visível devolve conjunto vazio, e
     * conjunto vazio nunca acusa — {@code containsAll(vazio)} é sempre verdadeiro.
     */
    private Set<String> colarPalavrasIguais(String texto) {
        Set<String> coladas = new HashSet<>();
        if (texto == null) {
            return coladas;
        }
        String visivel = protecaoAss.textoVisivel(texto);
        if (visivel == null || visivel.isBlank()) {
            return coladas;
        }
        String[] palavras = visivel.toLowerCase(Locale.ROOT).split("[^\\p{L}]+");
        for (int i = 1; i < palavras.length; i++) {
            if (!palavras[i].isEmpty() && palavras[i].equals(palavras[i - 1])) {
                coladas.add(palavras[i]);
            }
        }
        return coladas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta quantas vezes cada palavra longa aparece no texto visível da fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: compara em minúsculas para que {@code "Provavelmente"} e
     * {@code "provavelmente"} sejam a MESMA palavra — foi exatamente essa a forma do defeito medido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo ou sem texto visível devolve mapa vazio.
     */
    private Map<String, Integer> contarPalavrasLongas(String texto) {
        Map<String, Integer> contagem = new HashMap<>();
        if (texto == null) {
            return contagem;
        }
        String visivel = protecaoAss.textoVisivel(texto);
        if (visivel == null || visivel.isBlank()) {
            return contagem;
        }
        for (String palavra : visivel.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) {
            if (palavra.length() >= PISO_PALAVRA_LONGA) {
                contagem.merge(palavra, 1, Integer::sum);
            }
        }
        return contagem;
    }
}

package org.traducao.projeto.qualidadeTraducao.application;

import org.springframework.stereotype.Component;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;
import org.traducao.projeto.qualidadeTraducao.domain.MarcadorPerdidoException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: protege a INTEGRIDADE da formatação da legenda ao redor da
 * tradução. Isola tags ASS/SSA (ex: {@code {\i1}}, {@code {\pos(...)}}) e códigos de
 * quebra ({@code \N}, {@code \n}, {@code \h}) do texto, trocando-os por marcadores
 * {@code [[TAGn]]} que o LLM é instruído a preservar literalmente — sem isso o modelo
 * tende a "traduzir" ou descartar as tags, corrompendo a legenda renderizada. Regra
 * de qualidade compartilhada, residente no peer {@code qualidadeTraducao}.
 *
 * <p>INVARIANTES DO DOMÍNIO: quantidade, conteúdo e ordem das tags do original são
 * preservados na desmascaração; cada tag vira exatamente um marcador {@code [[TAGn]]}
 * sequencial; a classe é sem estado (stateless), só JDK + Spring. Comentário do fansub
 * (bloco sem barra, {@code Bell{-kun}}) não é estrutura: sai antes do modelo
 * ({@link #removerComentarios}) e o portão aceita a ausência dele — cicatriz da DanMachi
 * S01, 291 de 403 falas com comentário caindo para o inglês (13/12/2026).
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: se o texto retornado pelo LLM perdeu, duplicou
 * ou inventou marcadores, {@link #desmascarar(String, List)} lança
 * {@link AlucinacaoDetectadaException} em vez de gravar formatação corrompida;
 * verificações estruturais nulas/divergentes devolvem {@code false}.
 */
@Component
public class MascaradorTags {

    private static final Pattern PADRAO_TAG = Pattern.compile("\\{[^{}]*}|\\\\[Nnh]");
    private static final Pattern PADRAO_PLACEHOLDER = Pattern.compile("\\[\\[TAG(\\d+)]]");
    private static final Pattern MARCADORES_NO_INICIO = Pattern.compile("^(?:\\[\\[TAG\\d+]])+");
    private static final Pattern MARCADORES_NO_FIM = Pattern.compile("(?:\\[\\[TAG\\d+]])+$");
    private static final Pattern MARCADOR_COM_ENTORNO = Pattern.compile("(\\s+)?\\[\\[TAG\\d+]](\\s+)?");
    /**
     * Bloco de comentário do ASS: chaves SEM barra invertida. O renderizador não desenha nada
     * dele — o fansub usa para nota de tradução ({@code Bell{-kun}}, {@code {sic}}). Toda tag
     * de override começa por barra, e é isso que separa os dois lados da fronteira.
     */
    private static final Pattern PADRAO_COMENTARIO = Pattern.compile("\\{[^{}\\\\]*}");
    /**
     * Espaçador invisível do fansub: bloco transparente ({@code \alpha&HFF&}) com miolo só de
     * pontuação ou espaço, fechado por {@code {\r}} — recua a segunda linha e não desenha nada
     * ({@code \N{\fscx60\alpha&HFF&}...{\r}}). Miolo com letra não casa: é texto escondido.
     */
    private static final Pattern PADRAO_ESPACADOR_INVISIVEL = Pattern.compile(
        "\\{[^{}]*\\\\alpha&H?FF&[^{}]*}[\\s.\\u2026\\u2013\\u2014-]*\\{\\\\r}", Pattern.CASE_INSENSITIVE);
    private static final Pattern PADRAO_OVERRIDE = Pattern.compile("\\{[^{}]*\\\\[^{}]*}");
    private static final Pattern PADRAO_MODO_DESENHO = Pattern.compile(
        "\\{[^}]*\\\\p[1-9]\\d*[^}]*}", Pattern.CASE_INSENSITIVE);
    /** Índice impossível para um marcador legítimo (0..n-1); sinaliza marcador corrompido. */
    private static final int INDICE_MARCADOR_INVALIDO = -1;

    /**
     * PROPÓSITO DE NEGÓCIO: transporta o resultado do mascaramento — o texto pronto
     * para o LLM (com marcadores no lugar das tags) e a lista ordenada das tags
     * originais para posterior restauração.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code tags} está na ordem exata em que os marcadores
     * {@code [[TAG0]]..[[TAGn]]} aparecem em {@code texto}; ambos são imutáveis do ponto
     * de vista do contrato (o registro não copia defensivamente a lista).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: é um portador de dados puro; não valida — a
     * coerência entre {@code texto} e {@code tags} é garantida por quem o cria
     * ({@link #mascarar(String)}).
     *
     * @param texto texto com as tags substituídas por marcadores {@code [[TAGn]]}
     * @param tags tags originais, na ordem dos marcadores
     */
    public record Mascarado(String texto, List<String> tags) {}

    /**
     * PROPÓSITO DE NEGÓCIO: confirma que uma tradução recuperada do cache ainda
     * preserva todas as tags ASS/SSA e quebras de linha estruturais do original.
     *
     * <p>INVARIANTES DO DOMÍNIO: quantidade, conteúdo e ordem das tags de override e das
     * quebras devem ser idênticos; somente o texto visível pode mudar durante a tradução.
     * Exceção única, o comentário do fansub (bloco sem barra, invisível no ASS): o do
     * original pode ser mantido ou largado; o que a tradução INVENTA reprova, porque
     * esconderia texto na tela. Segunda exceção, o espaçador invisível
     * ({@link #removerEspacadorInvisivel}): vale o original inteiro OU o original sem o par,
     * nunca a metade — {@code \alpha&HFF&} sem o {@code {\r}} apagaria o resto da fala.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code false} para argumentos
     * nulos ou qualquer divergência estrutural, fazendo o chamador invalidar e
     * retraduzir a entrada em vez de publicar formatação corrompida.
     */
    public boolean preservaEstruturaOriginal(String original, String traduzido) {
        if (original == null || traduzido == null) {
            return false;
        }
        if (estruturaConfere(original, traduzido)) {
            return true;
        }
        String semEspacador = removerEspacadorInvisivel(original);
        return !semEspacador.equals(original) && estruturaConfere(semEspacador, traduzido);
    }

    private boolean estruturaConfere(String original, String traduzido) {
        List<String> tagsOriginal = mascarar(original).tags();
        // Comentário do ORIGINAL (bloco sem barra) é invisível: a tradução pode mantê-lo ou
        // largá-lo — o caminho de tradução o tira antes do modelo (removerComentarios). Cada
        // comentário do original abona UMA ocorrência igual na tradução; comentário que a
        // tradução INVENTA continua contando como estrutura e reprova, porque esconderia
        // texto na tela ("Obrigado, {Eina}!" sai "Obrigado, !").
        List<String> comentariosDoOriginal = new ArrayList<>();
        List<String> estruturaOriginal = new ArrayList<>();
        for (String tag : tagsOriginal) {
            (isComentario(tag) ? comentariosDoOriginal : estruturaOriginal).add(tag);
        }
        List<String> estruturaTraduzido = new ArrayList<>();
        for (String tag : mascarar(traduzido).tags()) {
            if (isComentario(tag) && comentariosDoOriginal.remove(tag)) {
                continue;
            }
            estruturaTraduzido.add(tag);
        }
        return estruturaOriginal.equals(estruturaTraduzido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira da fala os comentários do fansub antes de ela ir ao modelo.
     * O Sokudo escreve honorífico e nota dentro de chaves ({@code Bell{-kun}},
     * {@code tonight{, no papers}?}); o ASS não desenha nada disso. Mascarado como
     * {@code [[TAGn]]} no meio da frase, o modelo perdia ou movia o marcador e a fala inteira
     * voltava em inglês — 291 de 403 falas assim na DanMachi S01, medido em 13/12/2026.
     *
     * <p>INVARIANTES DO DOMÍNIO: só sai bloco SEM barra invertida; toda tag de override
     * ({@code {\i1}}, {@code {\pos(..)}}, {@code {\q2\i1}}) começa por barra e fica intacta, assim
     * como {@code \N}. O texto visível não muda — o comentário não é visível. Fonte única do
     * critério: {@link #preservaEstruturaOriginal} usa o mesmo padrão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} entra, {@code null} sai; texto sem
     * comentário volta idêntico. Nunca lança.
     *
     * @param texto a fala como está na legenda
     * @return a fala sem os blocos de comentário
     */
    public String removerComentarios(String texto) {
        if (texto == null || texto.indexOf('{') < 0) {
            return texto;
        }
        return PADRAO_COMENTARIO.matcher(texto).replaceAll("");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira da fala o espaçador invisível do fansub antes de ela ir ao
     * modelo. O Sokudo recua a segunda linha com reticências transparentes,
     * {@code \N{\fscx60\alpha&HFF&}...{\r}}; mascarado no meio da frase, o modelo perdia os
     * marcadores e a fala voltava em inglês — 31 de 40 assim na DanMachi S03 (13/12/2026).
     *
     * <p>INVARIANTES DO DOMÍNIO: sai só o par transparente cujo miolo é pontuação ou espaço,
     * fechado por {@code {\r}}; e só em fala SEM outra tag de override, porque o {@code \r}
     * também desfaria a formatação dela. Texto transparente com letras (efeito de digitação)
     * fica. O que se perde é só o recuo da segunda linha; o texto visível não muda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code null} entra, {@code null} sai; fala fora do
     * critério volta idêntica. Nunca lança.
     *
     * @param texto a fala como está na legenda (sem comentários ou com eles)
     * @return a fala sem o espaçador, ou a própria fala quando ele não se aplica
     */
    public String removerEspacadorInvisivel(String texto) {
        if (texto == null || texto.indexOf('{') < 0) {
            return texto;
        }
        String sem = PADRAO_ESPACADOR_INVISIVEL.matcher(texto).replaceAll("");
        if (sem.equals(texto) || PADRAO_OVERRIDE.matcher(sem).find()) {
            return texto;
        }
        return sem;
    }

    private static boolean isComentario(String tag) {
        return PADRAO_COMENTARIO.matcher(tag).matches();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prepara uma fala para o LLM substituindo cada tag/quebra
     * estrutural por um marcador {@code [[TAGn]]}, de modo que o modelo traduza só o
     * texto visível sem tocar na formatação.
     *
     * <p>INVARIANTES DO DOMÍNIO: os marcadores são numerados sequencialmente a partir
     * de 0, na ordem de ocorrência; o texto fora das tags é preservado sem alteração.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: para um texto sem tags, devolve o próprio texto
     * e uma lista de tags vazia; não lança para entradas bem-formadas.
     */
    public Mascarado mascarar(String textoOriginal) {
        List<String> tags = new ArrayList<>();
        Matcher matcher = PADRAO_TAG.matcher(textoOriginal);
        StringBuilder resultado = new StringBuilder();
        int ultimoFim = 0;
        while (matcher.find()) {
            resultado.append(textoOriginal, ultimoFim, matcher.start());
            resultado.append("[[TAG").append(tags.size()).append("]]");
            tags.add(matcher.group());
            ultimoFim = matcher.end();
        }
        resultado.append(textoOriginal, ultimoFim, textoOriginal.length());
        return new Mascarado(resultado.toString(), tags);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se um evento ASS contém texto humano que
     * pode ser enviado à tradução/revisão, excluindo desenhos e typesetting puro.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code \\p1} dentro de qualquer bloco de tags
     * ativa desenho vetorial; letras dos comandos {@code m/l/b} não contam como
     * idioma natural. Exige ao menos uma LETRA: dígito e pontuação não são idioma,
     * e uma linha sem letra não tem tradução possível — só cópia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo, vazio ou apenas estrutural
     * devolve {@code false} e permanece intocado no arquivo.
     */
    public boolean contemTextoTraduzivel(String textoOriginal) {
        if (textoOriginal == null || textoOriginal.isBlank()) return false;

        // Ignora linhas que ativam desenhos vetoriais (ex: {\p1}m 0 0 l ...)
        if (PADRAO_MODO_DESENHO.matcher(textoOriginal).find()) {
            return false;
        }

        String semTags = PADRAO_TAG.matcher(textoOriginal).replaceAll("");
        if (isTypesettingComClipPesado(textoOriginal, semTags)) {
            return false;
        }

        // LETRA, não letra-ou-dígito. Uma contagem regressiva ("45...", "5. 4.", "27%!") é
        // idêntica em qualquer idioma: não há o que traduzir, só o que copiar. Enquanto o
        // dígito contava como texto, essas linhas iam ao LLM e voltavam como INVENÇÃO — sem
        // âncora semântica o modelo devolve a lore do prompt de sistema. Medido no Gundam
        // Unicorn RE:0096 em 2026-07-29: "45..." virou "O Unicorn Gundam, não é?", "8..."
        // virou "Lembranças... são como areia entre os dedos.", "5. 4." virou "Mineva: Eu sou
        // Audrey Burne.". As guardas barravam todas, mas só depois de gastar a chamada, e a
        // fala virava pendência — 23 das 26 pendências dos 22 episódios eram esta classe.
        // Números continuam protegidos a jusante pela guarda de identificador numérico; aqui
        // eles simplesmente não entram no fluxo.
        String apenasLetras = semTags.replaceAll("[^\\p{L}]", "");

        return !apenasLetras.isEmpty();
    }

    private boolean isTypesettingComClipPesado(String textoOriginal, String semTags) {
        String lower = textoOriginal.toLowerCase();
        boolean temClip = lower.contains("\\clip(") || lower.contains("\\iclip(");
        if (!temClip) {
            return false;
        }

        int tamanhoTags = textoOriginal.length() - semTags.length();
        return tamanhoTags > 200 && semTags.trim().length() <= 60;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: verifica, AINDA no texto mascarado, se a tradução do LLM
     * preservou exatamente os marcadores {@code [[TAGn]]} do original — usado dentro do
     * retry para rejeitar uma resposta com marcador corrompido ANTES do desmascaramento,
     * dando ao modelo nova chance (temperatura diferente) em vez de já manter o original.
     *
     * <p>INVARIANTES DO DOMÍNIO: compara o multiconjunto de índices de marcadores do
     * original mascarado com o do traduzido mascarado; perder, duplicar ou inventar
     * qualquer marcador reprova. Não desmascara nem altera texto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer argumento nulo devolve {@code false}
     * (trata como não preservado, forçando nova tentativa/fallback).
     */
    public boolean marcadoresPreservados(String mascaradoOriginal, String mascaradoTraduzido) {
        if (mascaradoOriginal == null || mascaradoTraduzido == null) {
            return false;
        }
        return indicesMarcadores(mascaradoOriginal).equals(indicesMarcadores(mascaradoTraduzido));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve à BORDA a moldura de formatação que o LLM arrastou para o
     * meio ou para o fim da fala. Numa fala cujas tags estão todas no início (ou no fim), o bloco
     * vale para a linha inteira — fonte, tamanho, cor, escala, posição. Se a tradução volta com o
     * marcador fora do lugar, {@link #desmascarar} aceita (o conjunto de marcadores está certo) e a
     * palavra que ficou antes do bloco sai SEM a fonte e o tamanho do cartão.
     *
     * <h2>O prejuízo que originou (2026-12-21)</h2>
     * Kabaneri of the Iron Fortress, cartão de título de cada episódio: {@code [[TAG0]]Episode}
     * voltou como {@code Episódio [[TAG0]]} e a legenda gravou {@code Episódio {\fn..\fs63..}} — a
     * palavra na fonte padrão, no tamanho errado. Medido em 804 caches: 7 falas de 25.605 só-borda
     * traduzidas (Kabaneri 4, Macross II 1 — {@code F{\fscx208..}OGO!!!} —, Memories 1, Gundam 00 1).
     *
     * <p>INVARIANTES DO DOMÍNIO:
     * <ul>
     *   <li>Só age quando o original mascarado tem marcadores SÓ na borda e texto no miolo; tag no
     *       MEIO marca uma palavra e não tem posição recuperável — fica como está.</li>
     *   <li>Tradução que já traz a moldura no lugar sai byte a byte igual (nenhuma fala correta muda).</li>
     *   <li>Só reposiciona; não cria, não descarta nem troca marcador. Conjunto divergente do original
     *       sai intocado, para {@link #desmascarar} reprovar como sempre reprovou.</li>
     *   <li>Marcador colado a letras some sem espaço ({@code F[[TAG0]]OGO} vira {@code FOGO}); com
     *       espaço de qualquer lado vira um espaço só.</li>
     * </ul>
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: argumento nulo, original fora do recorte, conjunto de
     * marcadores divergente ou texto visível vazio devolvem {@code mascaradoTraduzido} inalterado;
     * nunca lança.
     */
    public String reancorarMolduraDeBorda(String mascaradoOriginal, String mascaradoTraduzido) {
        if (mascaradoOriginal == null || mascaradoTraduzido == null) {
            return mascaradoTraduzido;
        }
        String inicio = casarBorda(MARCADORES_NO_INICIO, mascaradoOriginal);
        String resto = mascaradoOriginal.substring(inicio.length());
        String fim = casarBorda(MARCADORES_NO_FIM, resto);
        String miolo = resto.substring(0, resto.length() - fim.length());
        if ((inicio.isEmpty() && fim.isEmpty()) || miolo.isBlank() || PADRAO_PLACEHOLDER.matcher(miolo).find()) {
            return mascaradoTraduzido;
        }
        if (molduraNoLugar(mascaradoTraduzido, inicio, fim)
            || !marcadoresPreservados(mascaradoOriginal, mascaradoTraduzido)) {
            return mascaradoTraduzido;
        }
        String visivel = MARCADOR_COM_ENTORNO.matcher(mascaradoTraduzido)
            .replaceAll(m -> (m.group(1) != null || m.group(2) != null) ? " " : "")
            .strip();
        return visivel.isEmpty() ? mascaradoTraduzido : inicio + visivel + fim;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: aponta a fala que o {@link #reancorarMolduraDeBorda} NÃO alcança e que
     * carrega o mesmo risco — tag no MEIO (itálico, cor ou fonte numa palavra) que o LLM devolveu
     * com os marcadores em outra ordem. Ali não há posição recuperável, então nada é consertado; o
     * número existe para a telemetria mostrar onde a formatação pode ter caído na palavra errada
     * (por exemplo {@code {\i0}vou{\i1}}, itálico invertido) antes de alguém ver na tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: só responde {@code true} quando o original tem marcador no miolo,
     * a tradução preserva o mesmo conjunto de marcadores e a SEQUÊNCIA deles mudou. Mesma ordem
     * com as palavras em outro lugar é tradução legítima e responde {@code false}. Fala só-borda é
     * do re-ancoramento e responde {@code false}. Não altera texto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: argumento nulo ou conjunto de marcadores divergente
     * (caso que {@link #desmascarar} já reprova) devolvem {@code false}; nunca lança.
     */
    public boolean marcadoresDoMeioReordenados(String mascaradoOriginal, String mascaradoTraduzido) {
        if (mascaradoOriginal == null || mascaradoTraduzido == null
            || !marcadoresPreservados(mascaradoOriginal, mascaradoTraduzido)) {
            return false;
        }
        String inicio = casarBorda(MARCADORES_NO_INICIO, mascaradoOriginal);
        String resto = mascaradoOriginal.substring(inicio.length());
        String miolo = resto.substring(0, resto.length() - casarBorda(MARCADORES_NO_FIM, resto).length());
        return PADRAO_PLACEHOLDER.matcher(miolo).find()
            && !sequenciaMarcadores(mascaradoOriginal).equals(sequenciaMarcadores(mascaradoTraduzido));
    }

    private List<Integer> sequenciaMarcadores(String texto) {
        List<Integer> sequencia = new ArrayList<>();
        Matcher matcher = PADRAO_PLACEHOLDER.matcher(texto);
        while (matcher.find()) {
            sequencia.add(parseIndiceMarcador(matcher.group(1)));
        }
        return sequencia;
    }

    private static boolean molduraNoLugar(String traduzido, String inicio, String fim) {
        if (traduzido.length() < inicio.length() + fim.length()
            || !traduzido.startsWith(inicio) || !traduzido.endsWith(fim)) {
            return false;
        }
        String meio = traduzido.substring(inicio.length(), traduzido.length() - fim.length());
        return !PADRAO_PLACEHOLDER.matcher(meio).find();
    }

    private static String casarBorda(Pattern padrao, String texto) {
        Matcher m = padrao.matcher(texto);
        return m.find() ? m.group() : "";
    }

    private List<Integer> indicesMarcadores(String texto) {
        List<Integer> indices = new ArrayList<>();
        Matcher matcher = PADRAO_PLACEHOLDER.matcher(texto);
        while (matcher.find()) {
            indices.add(parseIndiceMarcador(matcher.group(1)));
        }
        indices.sort(null);
        return indices;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: converte os dígitos de um marcador {@code [[TAGn]]} em índice,
     * blindando o pipeline contra um índice absurdo alucinado pelo LLM
     * (ex.: {@code [[TAG9999999999999]]}).
     *
     * <p>INVARIANTES DO DOMÍNIO: um índice que não cabe em {@code int} é impossível para um
     * marcador legítimo (sempre {@code 0..n-1}); é tratado como corrompido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: em vez de propagar {@link NumberFormatException}
     * (que escaparia dos catches de alucinação e abortaria o episódio/arquivo inteiro),
     * devolve {@link #INDICE_MARCADOR_INVALIDO}, fazendo a validação de conjunto reprovar e
     * lançar {@link AlucinacaoDetectadaException} — o caminho gracioso que mantém o original.
     */
    private static int parseIndiceMarcador(String digitos) {
        try {
            return Integer.parseInt(digitos);
        } catch (NumberFormatException e) {
            return INDICE_MARCADOR_INVALIDO;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconstrói a fala traduzida devolvendo cada tag original
     * ao lugar do respectivo marcador {@code [[TAGn]]}, produzindo a legenda final com
     * formatação intacta.
     *
     * <p>INVARIANTES DO DOMÍNIO: o conjunto de marcadores presentes no texto traduzido
     * deve ser exatamente {@code {0..tags.size()-1}} — mesma quantidade e mesmos índices
     * do mascaramento; cada marcador é substituído pela tag de mesmo índice.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se o LLM perdeu, duplicou ou inventou
     * marcadores, lança {@link AlucinacaoDetectadaException} em vez de gravar uma
     * legenda com formatação corrompida.
     */
    public String desmascarar(String textoTraduzidoMascarado, List<String> tags) {
        List<Integer> indicesEncontrados = new ArrayList<>();
        Matcher matcher = PADRAO_PLACEHOLDER.matcher(textoTraduzidoMascarado);
        while (matcher.find()) {
            indicesEncontrados.add(parseIndiceMarcador(matcher.group(1)));
        }

        Set<Integer> esperados = new HashSet<>();
        for (int i = 0; i < tags.size(); i++) {
            esperados.add(i);
        }

        if (indicesEncontrados.size() != tags.size() || !new HashSet<>(indicesEncontrados).equals(esperados)) {
            // Nome proprio para esta causa, em vez de "alucinacao" (08/08/2026): o modelo
            // frequentemente traduz CERTO e so nao repete o marcador, e chamar isso de alucinacao
            // manda quem le o log procurar no lugar errado. MarcadorPerdidoException e subclasse
            // de AlucinacaoDetectadaException, entao todo tratamento existente segue igual.
            throw new MarcadorPerdidoException(tags.size(), textoTraduzidoMascarado);
        }

        StringBuilder resultado = new StringBuilder();
        matcher.reset();
        int ultimoFim = 0;
        while (matcher.find()) {
            resultado.append(textoTraduzidoMascarado, ultimoFim, matcher.start());
            resultado.append(tags.get(Integer.parseInt(matcher.group(1))));
            ultimoFim = matcher.end();
        }
        resultado.append(textoTraduzidoMascarado, ultimoFim, textoTraduzidoMascarado.length());
        return resultado.toString();
    }
}

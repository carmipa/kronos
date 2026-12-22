package org.traducao.projeto.traducaoKaraoke.application;

import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.core.texto.TextoSemTags;
import org.traducao.projeto.legenda.application.VersoBilingue;
import org.traducao.projeto.traducaoKaraoke.domain.GradienteKaraoke;
import org.traducao.projeto.traducaoKaraoke.domain.TagsNoMeioDaLetra;
import org.traducao.projeto.traducaoKaraoke.domain.VersosDaLetra;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: diz que texto cada letra da legenda recebe das correções que uma pessoa fez no cache. A
 * revisão vence o modelo, a lore, os corretores e a tradução das outras camadas, e vai para a legenda como foi
 * escrita.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>A letra com revisão própria recebe essa revisão, sem mudar nada nela.</li>
 *   <li>A letra sem revisão própria cujo texto visível é o de uma letra revisada recebe o texto dela, na marcação
 *       da própria linha: quem corrige uma camada da música corrige a música. No verso com o romaji em cima, as
 *       duas metades vão cada uma para o lugar dela. A revisão de uma letra que está na
 *       legenda vem antes da de uma que não está; depois vale a ordem do arquivo.</li>
 *   <li>Só se leva a outra linha a revisão que tem texto e não tem chave sem par, e só quando a marcação da linha
 *       pode ser recomposta inteira.</li>
 *   <li>A revisão que nenhuma linha usou não é descartada: quem grava o cache a mantém, e aqui ela vira aviso.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Só responde sobre as listas que recebeu: não lê, não grava, não chama o modelo e não lança. Sem revisões, não
 * responde por letra nenhuma e não avisa nada.
 */
final class LetrasRevisadas {

    private static final Pattern TAGS = Pattern.compile("\\{[^}]*\\}");
    private static final String QUEBRA = "\\N";
    /** Quantos avisos de cada tipo vão à tela por arquivo; o manifesto recebe todos. */
    private static final int MAX_NA_TELA = 5;

    private final Map<String, Letra> porOriginal = new HashMap<>();
    private final List<EntradaCache> mantidas = new ArrayList<>();
    private final List<EntradaCache> guardadas = new ArrayList<>();
    private final List<String> semMoldura = new ArrayList<>();
    private final List<String> repetidas = new ArrayList<>();

    /**
     * PROPÓSITO DE NEGÓCIO: o texto que uma letra recebe, e se ele veio da revisão dela ou da de outra camada.
     *
     * <p>INVARIANTES DO DOMÍNIO: o texto vai à legenda e ao cache sem mais mudança.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    record Letra(String texto, boolean deOutraCamada) {
    }

    private LetrasRevisadas() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão que vale para cada letra, quando o arquivo editado à mão ficou com mais de
     * uma para a mesma.
     *
     * <p>INVARIANTES DO DOMÍNIO: a primeira do arquivo; a ordem do resultado é a do arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia devolve mapa vazio.
     */
    static Map<String, EntradaCache> vigentes(List<EntradaCache> revisoes) {
        Map<String, EntradaCache> porLetra = new LinkedHashMap<>();
        revisoes.forEach(revisao -> porLetra.putIfAbsent(revisao.original(), revisao));
        return porLetra;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: resolve de uma vez todas as letras de uma legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: as regras são as da classe; o resultado não depende da ordem das linhas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem revisões, o resultado não muda nada.
     *
     * @param revisoes as entradas do cache que uma pessoa escreveu, na ordem do arquivo
     * @param letras o texto original das linhas que a tradução trata como letra a traduzir
     */
    static LetrasRevisadas nasLinhas(List<EntradaCache> revisoes, Collection<String> letras) {
        LetrasRevisadas resolvidas = new LetrasRevisadas();
        Map<String, EntradaCache> vigentes = vigentes(revisoes);
        Set<String> daLegenda = new LinkedHashSet<>(letras);
        Map<String, EntradaCache> porTextoVisivel = new HashMap<>();
        for (boolean comLinha : new boolean[] {true, false}) {
            vigentes.values().stream()
                .filter(revisao -> daLegenda.contains(revisao.original()) == comLinha && podeSerLevada(revisao))
                .forEach(revisao -> porTextoVisivel.putIfAbsent(semTags(revisao.original()), revisao));
        }
        Set<EntradaCache> usadas = new LinkedHashSet<>();
        for (String letra : daLegenda) {
            EntradaCache propria = vigentes.get(letra);
            EntradaCache deOutra = propria == null ? porTextoVisivel.get(semTags(letra)) : null;
            if (propria != null) {
                resolvidas.porOriginal.put(letra, new Letra(propria.traduzido(), false));
                usadas.add(propria);
            } else if (deOutra != null) {
                Optional<String> vestida = naMarcacaoDe(letra, semTags(deOutra.traduzido()));
                vestida.ifPresentOrElse(
                    texto -> {
                        resolvidas.porOriginal.put(letra, new Letra(texto, true));
                        usadas.add(deOutra);
                    },
                    () -> resolvidas.semMoldura.add("a sua revisão não coube em outra linha com a mesma letra, por "
                        + "causa da marcação dela, e essa linha seguiu o caminho comum." + citacao(deOutra)));
            }
        }
        for (EntradaCache revisao : revisoes) {
            EntradaCache vigente = vigentes.get(revisao.original());
            if (revisao != vigente && !revisao.traduzido().equals(vigente.traduzido())) {
                resolvidas.repetidas.add("há duas revisões suas para a mesma letra no cache. Vale a primeira: "
                    + citar(vigente.traduzido()) + ". A outra continua no arquivo, sem uso." + citacao(revisao));
            } else if (revisao == vigente && daLegenda.contains(revisao.original())) {
                resolvidas.mantidas.add(revisao);
            } else if (revisao == vigente && !usadas.contains(revisao)) {
                resolvidas.guardadas.add(revisao);
            }
        }
        return resolvidas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto que a pessoa decidiu para esta letra.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma resposta para todas as linhas com o mesmo original.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: letra sem revisão que sirva devolve {@code null}.
     */
    Letra para(String original) {
        return porOriginal.get(original);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta a quem está olhando a tela o que aconteceu com as correções dela: quantas
     * valeram, o que convém conferir e quais ficaram guardadas sem uso, com o lugar delas e a saída para o aviso
     * não se repetir para sempre.
     *
     * <p>INVARIANTES DO DOMÍNIO: só avisa. Cada aviso sai numa linha só; a tela recebe até {@value #MAX_NA_TELA}
     * de cada tipo e quantos faltaram; {@code manifesto} recebe todos, e nada quando não há o que conferir. O
     * caminho fica no fim da linha, para a telemetria pública, que corta caminhos, não levar o resto junto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem revisões no cache, não escreve nada; não lança.
     *
     * @param arquivoCache onde as revisões estão
     * @param tela recebe as linhas prontas do painel
     * @param manifesto recebe os avisos que a pessoa precisa ver depois
     */
    void avisar(Path arquivoCache, Consumer<String> tela, List<String> manifesto) {
        if (!mantidas.isEmpty()) {
            long inferidas = mantidas.stream()
                .filter(revisao -> AutoriaDaFala.de(revisao) == AutoriaDaFala.REVISAO_INFERIDA).count();
            tela.accept("   [REVISÃO] " + mantidas.size() + " letra(s) revisada(s) por você mantida(s) como estão no "
                + "cache" + (inferidas == 0 ? "" : " (" + inferidas + " reconhecida(s) pelo histórico do arquivo)")
                + ", sem passar pelo modelo, pela lore nem pelos corretores.");
        }
        List<String> ressalvas = new ArrayList<>();
        for (EntradaCache revisao : mantidas) {
            ressalva(revisao).ifPresent(motivo -> ressalvas.add("a letra revisada por você foi mantida, mas confira: "
                + motivo + "." + citacao(revisao)));
        }
        escrever(ressalvas, tela, manifesto);
        escrever(revisoesDiferentes(), tela, manifesto);
        escrever(repetidas, tela, manifesto);
        escrever(semMoldura, tela, manifesto);
        if (!guardadas.isEmpty()) {
            escrever(List.of(guardadas.size() + " letra(s) revisada(s) por você não foram usadas nesta legenda: a linha "
                + "não está nela, ou não foi tratada como letra a traduzir. Se a legenda é outra com o mesmo nome, "
                + "deixe como está: nada se perde. Se não servem mais, apague essas entradas no arquivo. Elas "
                + "continuam no cache: " + CacheDoArquivo.paraTela(arquivoCache)), tela, manifesto);
            escrever(guardadas.stream().map(revisao -> "guardada no cache, sem uso nesta legenda."
                + citacao(revisao)).toList(), tela, manifesto);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no cache gravado antes de existir registro de autoria não dá para saber se a letra foi
     * corrigida por alguém. Quando ela dá lugar à de outra camada da música, ou quando a barra que ela tinha vira
     * quebra de verso, a pessoa vê o que mudou e sabe onde está a antiga e como fazê-la valer.
     *
     * <p>INVARIANTES DO DOMÍNIO: só avisa, e só da letra sem registro cujo texto visível mudou; a que o programa
     * assinou e a que ficou igual não geram aviso, e camadas com a mesma troca geram um só. O caminho da
     * cópia fica no fim da linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada que mudou, nada escrito; não lança.
     *
     * @param doCache as entradas que a execução aproveitou, como estavam antes da gravação
     * @param gravadas original da letra → tradução que foi para o cache
     * @param copia a cópia que guarda a versão anterior
     */
    static void avisarSemRegistro(List<EntradaCache> doCache, Map<String, String> gravadas, Path copia,
                                  Consumer<String> tela, List<String> manifesto) {
        escrever(doCache.stream()
            .filter(letra -> AutoriaDaFala.de(letra) == AutoriaDaFala.NAO_REGISTRADA
                && gravadas.containsKey(letra.original())
                && !semTags(letra.traduzido()).equals(semTags(gravadas.get(letra.original()))))
            .map(letra -> "a letra " + citar(letra.traduzido()) + ", que estava no cache, "
                + porQueMudou(letra, gravadas.get(letra.original()))
                + ". Original: "
                + citar(letra.original()) + ". O cache não registra quem escreveu a antiga. Se era correção sua, "
                + "ponha-a de volta no cache com \"origem\" : \"REVISAO_HUMANA\". Ela está na cópia: "
                + CacheDoArquivo.paraTela(copia)).distinct().toList(), tela, manifesto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o motivo da troca, para o aviso dizer o que aconteceu com aquela letra.
     *
     * <p>INVARIANTES DO DOMÍNIO: a quebra sem texto que sai é dita antes da barra, porque o cache conserta as duas
     * nessa ordem; a barra só vira quebra quando os versos são os mesmos; o verso de duas línguas só é
     * refeito quando a tradução antiga não serve para ele; o resto veio de outra camada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só formata.
     */
    private static String porQueMudou(EntradaCache antiga, String nova) {
        String semVazio = VersosDaLetra.semVersoVazio(antiga.original(), antiga.traduzido());
        if (!semVazio.equals(antiga.traduzido())
            && nova.equals(VersosDaLetra.comQuebraNoLugarDaBarra(antiga.original(), semVazio))) {
            return "tinha uma quebra de verso que não separava texto nenhum, e a quebra saiu";
        }
        if (nova.equals(VersosDaLetra.comQuebraNoLugarDaBarra(antiga.original(), antiga.traduzido()))) {
            return "tinha uma barra no lugar da quebra de verso, e a barra virou quebra";
        }
        return VersoBilingue.abrir(antiga.original())
                .filter(verso -> VersosBilingues.traducaoGuardada(verso, antiga.traduzido()).isEmpty()).isPresent()
            ? "mudou o romaji ou deixou o inglês, e a linha de baixo foi traduzida de novo: " + citar(nova)
            : "deu lugar à de outra camada da mesma música: " + citar(nova);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as letras da legenda que aparecem em camadas com correções que não combinam, para a
     * pessoa decidir se foi de propósito.
     *
     * <p>INVARIANTES DO DOMÍNIO: compara só o que se lê na tela; um aviso por letra, com todos os textos, na
     * ordem do arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma divergência devolve lista vazia.
     */
    private List<String> revisoesDiferentes() {
        Map<String, Set<String>> textosPorLetra = new LinkedHashMap<>();
        mantidas.forEach(revisao -> textosPorLetra
            .computeIfAbsent(semTags(revisao.original()), letra -> new LinkedHashSet<>())
            .add(semTags(revisao.traduzido())));
        return textosPorLetra.entrySet().stream().filter(letra -> letra.getValue().size() > 1)
            .map(letra -> "a mesma letra tem revisões suas diferentes: "
                + letra.getValue().stream().map(LetrasRevisadas::citar).collect(Collectors.joining(" e "))
                + ". Cada linha ficou com a dela, e a linha sem revisão própria recebe a primeira. Original: "
                + citar(letra.getKey())).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que convém conferir numa revisão mantida.
     *
     * <p>INVARIANTES DO DOMÍNIO: primeiro o que estraga a linha na tela; a marcação e o número de versos podem
     * ter mudado de propósito. Tradução igual ao original não é ressalva.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada a conferir devolve vazio.
     */
    private static Optional<String> ressalva(EntradaCache revisao) {
        String texto = revisao.traduzido();
        if (semTags(texto).isEmpty()) {
            return Optional.of("ela não tem texto para a tela");
        }
        if (temChaveSemPar(texto)) {
            return Optional.of("há chave { ou } sem par, e a letra pode sumir ou aparecer com o código na tela");
        }
        if (!List.of(marcacao(revisao.original()), marcacaoTraduzida(revisao)).contains(marcacao(texto))) {
            return Optional.of("a marcação entre chaves não é a do original");
        }
        return VersosDaLetra.contar(texto) == VersosDaLetra.contar(revisao.original()) ? Optional.empty()
            : Optional.of("o número de versos não é o do original");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a marcação com que o programa grava a tradução desta letra. Do inglês do verso de duas
     * línguas ele tira a fonte trocada só para a pontuação, e quem corrige a tradução não a vê.
     *
     * <p>INVARIANTES DO DOMÍNIO: nas outras letras é a marcação do original.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private static List<String> marcacaoTraduzida(EntradaCache revisao) {
        return marcacao(VersoBilingue.abrir(revisao.original())
            .map(verso -> verso.comBaixo(verso.baixoParaTraduzir())).orElse(revisao.original()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a revisão serve para outra linha com a mesma letra.
     *
     * <p>INVARIANTES DO DOMÍNIO: revisão sem texto ou com chave sem par vale só na linha dela: um engano de
     * digitação não se espalha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida responde que não serve, e a outra linha segue o caminho comum.
     */
    private static boolean podeSerLevada(EntradaCache revisao) {
        return !semTags(revisao.traduzido()).isEmpty() && !temChaveSemPar(revisao.traduzido());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece a chave que sobrou de uma edição à mão e que o reprodutor leria como código.
     *
     * <p>INVARIANTES DO DOMÍNIO: olha só o que fica fora das tags fechadas; não muda o texto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo não tem chave e devolve {@code false}.
     */
    private static boolean temChaveSemPar(String texto) {
        String visivel = semTags(texto);
        return visivel.indexOf('{') >= 0 || visivel.indexOf('}') >= 0;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as tags de uma linha, para comparar a revisão com o original.
     *
     * <p>INVARIANTES DO DOMÍNIO: na ordem em que aparecem, sem mudar nenhuma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem tag devolve lista vazia.
     */
    private static List<String> marcacao(String texto) {
        return TAGS.matcher(texto).results().map(tag -> tag.group()).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que se lê na tela, que é o que diz se duas linhas são a mesma letra.
     *
     * <p>INVARIANTES DO DOMÍNIO: as quebras de verso ficam onde estão: camadas com quebras diferentes não são a
     * mesma letra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo, possível num cache editado à mão, vira texto vazio.
     */
    private static String semTags(String texto) {
        return texto == null ? "" : TAGS.matcher(texto).replaceAll("").strip();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: veste um texto com a marcação de outra linha.
     *
     * <p>INVARIANTES DO DOMÍNIO: a marcação da linha sai inteira. No verso de duas línguas cada metade do texto vai
     * para o lugar dela. As duas molduras que espalham a marcação pela frase não recebem texto com barra invertida:
     * uma tag cairia no meio do código da quebra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: marcação que nenhuma moldura recompõe devolve vazio.
     */
    private static Optional<String> naMarcacaoDe(String original, String texto) {
        VersoBilingue verso = VersoBilingue.abrir(original).orElse(null);
        String[] metades = texto.split(Pattern.quote(QUEBRA), 2);
        if (verso != null && metades.length == 2 && !metades[0].isBlank() && !metades[1].isBlank()) {
            return naLinhaDeCima(verso, metades[0].strip()).flatMap(cima ->
                naMarcacaoDe(verso.baixoParaTraduzir(), metades[1]).map(baixo -> cima + QUEBRA + baixo));
        }
        if (!TAGS.matcher(original).find()) {
            return Optional.of(texto);
        }
        Optional<String> naBorda = TextoSemTags.decompor(original).map(moldura -> moldura.recompor(texto));
        if (naBorda.isPresent() || texto.indexOf('\\') >= 0) {
            return naBorda;
        }
        return GradienteKaraoke.decompor(original).map(moldura -> moldura.recompor(texto))
            .or(() -> TagsNoMeioDaLetra.decompor(original).map(moldura -> moldura.recompor(texto)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: veste a linha de cima do verso de duas línguas, que a pessoa pode ter corrigido também.
     *
     * <p>INVARIANTES DO DOMÍNIO: a linha que ela não mexeu sai como está na legenda, seja qual for a marcação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha corrigida que não cabe na marcação devolve vazio.
     */
    private static Optional<String> naLinhaDeCima(VersoBilingue verso, String texto) {
        return semTags(verso.cima()).equals(texto) ? Optional.of(verso.cima()) : naMarcacaoDe(verso.cima(), texto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra uma letra entre aspas num aviso, no tamanho que cabe na tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: o recorte é o mesmo das outras linhas desta tela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só formata.
     */
    private static String citar(String texto) {
        return "\"" + RegistroDaExecucao.resumidoParaTela(texto) + "\"";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: identifica a letra de um aviso pela revisão e pelo original, para a pessoa achá-la no
     * cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: fica no fim do aviso, numa linha só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só formata.
     */
    private static String citacao(EntradaCache revisao) {
        return " Revisão: " + citar(revisao.traduzido()) + ". Original: " + citar(revisao.original());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: leva um grupo de avisos à tela e ao manifesto sem inundar a tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a tela recebe até {@value #MAX_NA_TELA} e a conta dos que faltaram; o manifesto
     * recebe todos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: grupo vazio não escreve nada.
     */
    private static void escrever(List<String> avisos, Consumer<String> tela, List<String> manifesto) {
        avisos.stream().limit(MAX_NA_TELA).forEach(aviso -> tela.accept("   [REVISÃO] " + aviso));
        if (avisos.size() > MAX_NA_TELA) {
            tela.accept("   [REVISÃO] mais " + (avisos.size() - MAX_NA_TELA) + " aviso(s) como estes, no manifesto "
                + "desta execução.");
        }
        manifesto.addAll(avisos);
    }
}

package org.traducao.projeto.arquitetura;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o menu lateral é um só e serve a duas áreas, "Animes" e "Mangás e Novels".
 * Cada grupo declara a área dele, e é essa marca que o esconde na outra. Grupo sem marca aparece nas
 * duas; marca errada some com uma tela de anime que funciona, sem erro nenhum no console.
 *
 * <p>INVARIANTES DO DOMÍNIO: todo grupo, e todo item fora de grupo menos o Sair, declara
 * {@code inicio}, {@code animes}, {@code leitura} ou {@code comum}; os cinco grupos do fluxo de anime são
 * {@code animes}; Sistema é {@code comum}; a home não tem menu lateral (pedido de Paulo, 28/12/2026) e
 * o {@code <body>} nasce nela; há um botão por área; Ajuda e Sobre ficam no topo em qualquer área e
 * apontam para tela que o menu tem (pedido de Paulo, 01/01/2027); Telemetria, Ajuda e Sobre não mostram o menu
 * de área nenhuma (pedido de Paulo, 02/01/2027).
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nomeia o grupo ou item e o que falta. Menu não encontrado reprova,
 * porque zero grupos lidos dariam zero problemas.
 */
@DisplayName("menu lateral: cada grupo declara a área dele")
class CatracaAreasDoMenuTest {

    private static final Path ESTATICO = Path.of("src/main/resources/static");
    private static final Set<String> AREAS = Set.of("inicio", "animes", "leitura", "comum");
    private static final Set<String> GRUPOS_DE_ANIME =
        Set.of("preparacao", "traducao", "qualidade", "karaoke", "finalizacao");

    /** Um grupo do menu ou um item solto, com a área que declara ({@code null} se não declara). */
    private record Entrada(String nome, String area) {}

    /**
     * PROPÓSITO DE NEGÓCIO: lê do menu tudo o que a troca de área precisa esconder ou mostrar.
     *
     * <p>INVARIANTES DO DOMÍNIO: item dentro de grupo herda a área do grupo e não é listado; o Sair é
     * ação das duas áreas e fica fora.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: HTML sem o menu devolve lista vazia, que os testes reprovam.
     */
    private static List<Entrada> entradas(String html) {
        int inicio = html.indexOf("<nav class=\"nav-menu\">");
        int fim = html.indexOf("</nav>", Math.max(inicio, 0));
        if (inicio < 0 || fim < 0) {
            return List.of();
        }
        List<Entrada> achadas = new ArrayList<>();
        boolean dentroDeGrupo = false;
        Matcher marca = Pattern.compile("<(?:div|button)\\b[^>]*>|</div>").matcher(html.substring(inicio, fim));
        int profundidade = 0;
        while (marca.find()) {
            String tag = marca.group();
            if (tag.equals("</div>")) {
                profundidade--;
                dentroDeGrupo = dentroDeGrupo && profundidade > 0;
            } else if (tag.startsWith("<div")) {
                profundidade++;
                String grupo = atributo(tag, "data-grupo");
                if (grupo != null) {
                    dentroDeGrupo = true;
                    achadas.add(new Entrada(grupo, atributo(tag, "data-area")));
                }
            } else if (!dentroDeGrupo && !"btn-menu-sair".equals(atributo(tag, "id"))) {
                achadas.add(new Entrada(atributo(tag, "id"), atributo(tag, "data-area")));
            }
        }
        return achadas;
    }

    private static String atributo(String tag, String nome) {
        Matcher m = Pattern.compile("\\b" + nome + "=\"([^\"]*)\"").matcher(tag);
        return m.find() ? m.group(1) : null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz o que está errado nas áreas declaradas.
     *
     * <p>INVARIANTES DO DOMÍNIO: grupo de anime fora de {@code animes} é defeito, e não só marca ausente.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; devolve uma linha por problema.
     */
    private static List<String> problemas(List<Entrada> entradas) {
        List<String> fora = new ArrayList<>();
        for (Entrada e : entradas) {
            if (e.area() == null || !AREAS.contains(e.area())) {
                fora.add(e.nome() + ": data-area ausente ou desconhecida (" + e.area() + ")");
            } else if (GRUPOS_DE_ANIME.contains(e.nome()) && !"animes".equals(e.area())) {
                fora.add(e.nome() + ": grupo de anime declarado em " + e.area());
            } else if ("sistema".equals(e.nome()) && !"comum".equals(e.area())) {
                fora.add(e.nome() + ": serve às duas áreas e está em " + e.area());
            }
        }
        return fora;
    }

    private static String ler(String arquivo) throws IOException {
        return Files.readString(ESTATICO.resolve(arquivo), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("CONTROLE: acusa grupo sem área e grupo de anime na área errada, e aceita o certo")
    void leitorCalibrado() {
        String menu = """
            <nav class="nav-menu">
              <button class="nav-item" id="btn-menu-inicio" data-target="inicio" data-area="animes"></button>
              <div class="nav-group" data-grupo="traducao" %s>
                <div class="nav-group-itens"><button class="nav-item" id="btn-menu-traducao"></button></div>
              </div>
              <button class="nav-item" id="btn-menu-solto" data-area="leitura"></button>
              <button class="nav-item" id="btn-menu-sair"></button>
            </nav>""";
        List<Entrada> certo = entradas(menu.formatted("data-area=\"animes\""));
        assertEquals(List.of("btn-menu-inicio", "traducao", "btn-menu-solto"),
            certo.stream().map(Entrada::nome).toList());
        assertEquals(List.of(), problemas(certo));
        assertEquals(1, problemas(entradas(menu.formatted(""))).size());
        assertEquals(1, problemas(entradas(menu.formatted("data-area=\"leitura\""))).size());
        assertTrue(entradas("<div>sem menu</div>").isEmpty());
    }

    @Test
    @DisplayName("todo grupo e item solto do menu declara a área certa")
    void menuDeclaraAreas() throws IOException {
        List<Entrada> entradas = entradas(ler("index.html"));
        List<String> nomes = entradas.stream().map(Entrada::nome).toList();
        assertTrue(nomes.containsAll(GRUPOS_DE_ANIME) && nomes.contains("sistema"),
            "NAO VERIFICADO: o leitor não achou os seis grupos: " + nomes);
        assertEquals(List.of(), problemas(entradas));
        assertTrue(entradas.stream().anyMatch(e -> "leitura".equals(e.area())),
            "a área Mangás e Novels ficou sem nenhuma tela: o botão do topo abriria um menu vazio");
    }

    @Test
    @DisplayName("a lateral de cada área mostra só as telas dela e o Sistema")
    void lateralDeCadaArea() throws IOException {
        List<Entrada> entradas = entradas(ler("index.html"));
        assertEquals(List.of("btn-menu-leitura-inicio", "btn-menu-novels-obras", "btn-menu-novels-glossario",
            "btn-menu-novels-traducao", "sistema"), lateral(entradas, "leitura"));
        assertEquals(List.of("preparacao", "traducao", "qualidade", "karaoke", "finalizacao", "sistema"),
            lateral(entradas, "animes"));
    }

    private static List<String> lateral(List<Entrada> entradas, String area) {
        return entradas.stream().filter(e -> Set.of(area, "comum").contains(e.area())).map(Entrada::nome).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê os botões do topo que abrem uma tela (Telemetria, Ajuda, Sobre) e acusa o que não abre.
     *
     * <p>INVARIANTES DO DOMÍNIO: o destino é o {@code data-target} de um item do menu, porque o clique passa por ele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; sem botão nenhum devolve lista vazia, que o teste distingue
     * conferindo antes quais botões existem.
     */
    private static List<String> atalhosSemTela(String html) {
        int inicio = Math.max(html.indexOf("<nav class=\"nav-menu\">"), 0);
        String menu = html.substring(inicio, Math.max(html.indexOf("</nav>", inicio), inicio));
        return atalhosDoTopo(html).stream().filter(t -> !menu.contains("data-target=\"" + t + "\"")).toList();
    }

    private static List<String> atalhosDoTopo(String html) {
        return Pattern.compile("<button\\b[^>]*\\bdata-tela-do-topo=\"([^\"]*)\"").matcher(html).results()
            .map(r -> r.group(1)).toList();
    }

    @Test
    @DisplayName("CONTROLE: acusa o botão do topo que aponta para tela inexistente e aceita o que existe")
    void leitorDosAtalhosCalibrado() {
        String pagina = "<button class=\"seletor-tela\" data-tela-do-topo=\"%s\"></button>"
            + "<nav class=\"nav-menu\"><button class=\"nav-item\" data-target=\"sobre\"></button></nav>"
            + "<section data-target=\"fora-do-menu\"></section>";
        assertEquals(List.of(), atalhosSemTela(pagina.formatted("sobre")));
        assertEquals(List.of("ajuda"), atalhosSemTela(pagina.formatted("ajuda")));
        assertEquals(List.of("fora-do-menu"), atalhosSemTela(pagina.formatted("fora-do-menu")));
    }

    @Test
    @DisplayName("Telemetria, Ajuda e Sobre ficam no grupo central do topo, abrem telas do menu e estão ligados")
    void telasNoGrupoCentralDoTopo() throws IOException {
        String html = ler("index.html");
        List<String> telas = List.of("telemetria", "documentacao", "sobre");
        assertEquals(telas, atalhosDoTopo(html));
        int grupo = html.indexOf("<div class=\"seletor-area\"");
        assertTrue(grupo >= 0, "NAO VERIFICADO: o grupo central do topo não foi achado");
        assertEquals(telas, atalhosDoTopo(html.substring(grupo, html.indexOf("</div>", grupo))),
            "botão fora do grupo central: o topo volta a ter menus separados");
        assertEquals(List.of(), atalhosSemTela(html), "botão do topo que não abre nada");
        assertTrue(ler("js/areas.js").contains("querySelectorAll('[data-tela-do-topo]')"),
            "areas.js não liga os botões Telemetria, Ajuda e Sobre");
    }

    @Test
    @DisplayName("a página nasce na home, sem menu lateral, com um botão por área e o módulo ligado")
    void topoTemUmBotaoPorArea() throws IOException {
        String html = ler("index.html");
        assertTrue(html.contains("<body data-area=\"inicio\">"), "a página tem de nascer na home");
        for (String area : List.of("inicio", "animes", "leitura")) {
            assertEquals(1, html.split("data-abrir-area=\"" + area + "\"", -1).length - 1,
                "botão do topo da área " + area);
        }
        assertTrue(ler("js/app.js").contains("inicializarAreas(abrirItemDoMenu);"),
            "app.js não liga as áreas");
        String css = ler("css/base.css");
        for (String area : List.of("inicio", "animes", "leitura")) {
            assertTrue(css.contains("body[data-area=\"" + area + "\"] .app-container [data-area]:not([data-area=\""
                + area + "\"])"), "sem a regra de CSS, " + area + " mostra as telas das outras áreas");
        }
        assertTrue(css.contains("body[data-area=\"inicio\"] .sidebar,"),
            "a home voltou a mostrar o menu lateral");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: Telemetria, Ajuda e Sobre mostravam o menu da última área aberta, e no celular
     * sumiam da barra do topo (pedido de Paulo, 02/01/2027).
     *
     * <p>INVARIANTES DO DOMÍNIO: a tela do topo marca o {@code <body>}, e a marca esconde o menu lateral; nenhuma
     * regra esconde um botão da barra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz qual das ligações falta.
     */
    private static List<String> problemasDasTelasDoTopo(String areasJs, String css) {
        List<String> fora = new ArrayList<>();
        if (!areasJs.contains("document.body.toggleAttribute('data-tela-sem-menu', temBotao)")) {
            fora.add("areas.js não marca a tela do topo");
        }
        String semComentario = css.replaceAll("(?s)/\\*.*?\\*/", "");
        Matcher regra = Pattern.compile("([^{}]+)\\{([^{}]*)}").matcher(semComentario);
        boolean escondeMenu = false;
        while (regra.find()) {
            if (!Pattern.compile("display:\\s*none").matcher(regra.group(2)).find()) {
                continue;
            }
            for (String seletor : regra.group(1).split(",")) {
                escondeMenu |= seletor.strip().equals("body[data-tela-sem-menu] .sidebar");
                if (seletor.strip().matches(".*\\.seletor-(tela|area|area-botao)(\\[[^]]*])*")) {
                    fora.add("botão da barra escondido: " + seletor.strip());
                }
            }
        }
        if (!escondeMenu) {
            fora.add("o CSS não esconde o menu lateral nas telas do topo");
        }
        return fora;
    }

    @Test
    @DisplayName("CONTROLE: acusa a tela do topo com menu de outra área e o botão da barra escondido, e aceita o certo")
    void leitorDasTelasDoTopoCalibrado() {
        String js = "document.body.toggleAttribute('data-tela-sem-menu', temBotao);";
        String certo = "body[data-area=\"inicio\"] .sidebar,\nbody[data-tela-sem-menu] .sidebar { display: none; }"
            + " .seletor-area-rodando-texto { display: none; }";
        assertEquals(List.of(), problemasDasTelasDoTopo(js, certo));
        assertEquals(1, problemasDasTelasDoTopo("", certo).size());
        assertEquals(1, problemasDasTelasDoTopo(js, ".sidebar { display: none; }").size());
        assertEquals(1, problemasDasTelasDoTopo(js, certo + " .marca,\n.seletor-tela { display: none; }").size());
    }

    @Test
    @DisplayName("Telemetria, Ajuda e Sobre não mostram o menu de outra área nem somem da barra")
    void telasDoTopoSemMenuDeOutraArea() throws IOException {
        assertEquals(List.of(), problemasDasTelasDoTopo(ler("js/areas.js"), ler("css/base.css")));
    }
}

package org.traducao.projeto.arquitetura;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o painel tem tema escuro e claro. Uma cor escrita direto num CSS de tela só foi
 * pensada para um dos dois e some no outro: texto branco em fundo branco, sem erro nenhum no console.
 *
 * <p>INVARIANTES DO DOMÍNIO: cor do painel mora em {@code css/tema.css}; toda variável do escuro tem a
 * sua no claro, também nas páginas de erro; {@code js/tema.js} roda antes do primeiro CSS de cor, sem
 * espera, e com a mesma versão em todas as páginas. As exceções são nominais.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nomeia arquivo e declaração, ou a variável sem par. Nenhum arquivo
 * lido reprova, porque zero lidos dariam zero problemas.
 *
 * <p>Limite: conta declaração, não contraste. Contraste se mede no navegador, com
 * {@code ferramentas/navegador/verificar-tema.mjs}.
 */
@DisplayName("tema claro e escuro: toda cor tem dono e tem par")
class CatracaTemaDeCoresTest {

    private static final Path ESTATICO = Path.of("src/main/resources/static");
    private static final Path TEMA = ESTATICO.resolve("css/tema.css");
    private static final Path CSS_DE_ERRO = ESTATICO.resolve("errors/assets/kronos-error.css");

    /** Papel branco da imagem de legenda e máscara de recorte da foto: não são cor de tema. */
    private static final Set<String> EXCECOES = Set.of(
        "legendasOcr/legendasOcr.css background: #fff",
        "sobre/sobre.css -webkit-mask: linear-gradient(#fff 0 0) padding-box, linear-gradient(#fff 0 0)");

    private static final Pattern DECLARACAO = Pattern.compile("([\\w-]+)\\s*:\\s*([^;{}]*)(?=[;}])");
    private static final Pattern COR = Pattern.compile(
        "#[0-9a-fA-F]{3,8}\\b|\\b(?:rgb|hsl)a?\\(\\s*[\\d.]|\\b(?:white|black)\\b");

    private static String ler(Path arquivo) throws IOException {
        return Files.readString(arquivo, StandardCharsets.UTF_8);
    }

    private static String semComentario(String css) {
        return css.replaceAll("(?s)/\\*.*?\\*/", "");
    }

    /** Declarações do CSS que trazem cor escrita direto, no formato {@code propriedade: valor}. */
    static List<String> coresDiretas(String css) {
        List<String> achadas = new ArrayList<>();
        Matcher m = DECLARACAO.matcher(semComentario(css));
        while (m.find()) {
            if (COR.matcher(m.group(2)).find()) {
                achadas.add(m.group(1) + ": " + m.group(2).replaceAll("\\s+", " ").trim());
            }
        }
        return achadas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê as variáveis de um bloco do CSS pelo começo do seletor.
     * <p>INVARIANTES DO DOMÍNIO: só o primeiro bloco com aquele seletor conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: seletor ausente devolve mapa vazio, que os testes reprovam.
     */
    static Map<String, String> variaveis(String css, String seletor) {
        Map<String, String> achadas = new LinkedHashMap<>();
        Matcher bloco = Pattern.compile("(?m)^" + Pattern.quote(seletor) + (seletor.endsWith("{") ? "" : "[^{]*\\{") + "([^}]*)}")
            .matcher(semComentario(css));
        if (bloco.find()) {
            Matcher m = Pattern.compile("(--[\\w-]+)\\s*:\\s*([^;]+)").matcher(bloco.group(1));
            while (m.find()) {
                achadas.put(m.group(1), m.group(2).trim());
            }
        }
        return achadas;
    }

    /** Variáveis do escuro que o claro não redefine; {@code soCores} ignora fonte, raio e apontamento. */
    static Set<String> semPar(String css, String escuro, String claro, boolean soCores) {
        Map<String, String> doClaro = variaveis(css, claro);
        Set<String> faltam = new TreeSet<>();
        variaveis(css, escuro).forEach((nome, valor) -> {
            boolean cor = COR.matcher(valor).find() || nome.endsWith("-rgb");
            if ((cor || !soCores) && !doClaro.containsKey(nome)) {
                faltam.add(nome);
            }
        });
        return faltam;
    }

    /** Diz por que a página não aplica o tema a tempo; vazio quando está certo. */
    static String problemaDaPagina(String html, String primeiroCssDeCor, String versao) {
        Matcher script = Pattern.compile("<script\\b[^>]*js/tema\\.js\\?v=([\\d.]+)\"[^>]*>").matcher(html);
        if (!script.find()) {
            return "não carrega js/tema.js";
        }
        if (script.group().matches(".*\\b(defer|async|type=\"module\").*")) {
            return "js/tema.js espera a página carregar: a tela pisca no tema errado";
        }
        int css = html.indexOf(primeiroCssDeCor);
        if (css < 0 || script.start() > css) {
            return "js/tema.js vem depois de " + primeiroCssDeCor;
        }
        return script.group(1).equals(versao) ? "" : "versão " + script.group(1) + " em vez de " + versao;
    }

    @Test
    @DisplayName("nenhum CSS do painel escreve cor direto")
    void corMoraNoTema() throws IOException {
        List<Path> arquivos;
        try (Stream<Path> todos = Files.walk(ESTATICO)) {
            arquivos = todos.filter(p -> p.toString().endsWith(".css"))
                .filter(p -> !p.equals(TEMA))
                .filter(p -> !Set.of("dica", "fontes", "errors").contains(ESTATICO.relativize(p).getName(0).toString()))
                .toList();
        }
        assertTrue(arquivos.size() >= 15, "NÃO VERIFICOU: só " + arquivos.size() + " CSS encontrados em " + ESTATICO);
        List<String> problemas = new ArrayList<>();
        for (Path arquivo : arquivos) {
            String nome = ESTATICO.relativize(arquivo).toString().replace('\\', '/');
            coresDiretas(ler(arquivo)).stream().map(c -> nome + " " + c)
                .filter(c -> !EXCECOES.contains(c)).forEach(problemas::add);
        }
        assertEquals(List.of(), problemas, "cor escrita direto: crie a variável nos dois temas de css/tema.css");
    }

    @Test
    @DisplayName("toda variável do escuro tem a sua no claro")
    void todaVariavelTemPar() throws IOException {
        assertTrue(variaveis(ler(TEMA), ":root,").size() > 60, "NÃO VERIFICOU: bloco escuro não encontrado em " + TEMA);
        assertEquals(Set.of(), semPar(ler(TEMA), ":root,", ":root[data-tema=\"claro\"]", false), TEMA.toString());
        assertTrue(variaveis(ler(CSS_DE_ERRO), ":root {").size() > 20, "NÃO VERIFICOU: :root não encontrado em " + CSS_DE_ERRO);
        assertEquals(Set.of("--accent-base"),
            semPar(ler(CSS_DE_ERRO), ":root {", ":root[data-tema=\"claro\"]", true),
            CSS_DE_ERRO + ": só --accent-base fica sem par, porque o claro escurece --accent a partir dela");
    }

    @Test
    @DisplayName("o tema entra antes da pintura, com a mesma versão em todas as páginas")
    void temaAntesDaPintura() throws IOException {
        String index = ler(ESTATICO.resolve("index.html"));
        Matcher versao = Pattern.compile("js/tema\\.js\\?v=([\\d.]+)").matcher(index);
        assertTrue(versao.find(), "index.html não carrega js/tema.js");
        List<String> problemas = new ArrayList<>();
        String doIndex = problemaDaPagina(index, "css/tema.css", versao.group(1));
        if (!doIndex.isEmpty() || index.indexOf("css/tema.css") > index.indexOf("css/base.css")) {
            problemas.add("index.html: " + (doIndex.isEmpty() ? "css/tema.css vem depois de css/base.css" : doIndex));
        }
        List<Path> paginas;
        try (Stream<Path> todas = Files.list(ESTATICO.resolve("errors"))) {
            paginas = todas.filter(p -> p.toString().endsWith(".html")).toList();
        }
        assertTrue(paginas.size() >= 19, "NÃO VERIFICOU: só " + paginas.size() + " páginas de erro");
        for (Path pagina : paginas) {
            String problema = problemaDaPagina(ler(pagina), "kronos-error.css", versao.group(1));
            if (!problema.isEmpty()) {
                problemas.add(pagina.getFileName() + ": " + problema);
            }
        }
        assertEquals(List.of(), problemas);
    }

    @Test
    @DisplayName("calibração: a guarda acusa o defeito e aceita o parecido legítimo")
    void calibracao() {
        assertEquals(List.of("color: #fff", "border: 1px solid rgba(255, 255, 255, .1)", "background: white"), coresDiretas(
            ".a { color: #fff; border: 1px solid rgba(255, 255, 255, .1); background: white }"));
        // Mesmos sinais, sem cor escrita: id que parece hexadecimal, comentário, canal do tema, white-space
        assertEquals(List.of(), coresDiretas(
            "/* color: #fff; */ #add:hover #fab { color: rgb(var(--realce-rgb) / .1); white-space: nowrap; }"));

        String css = ":root {\n --a: #111; --b-rgb: 1 2 3; --raio: 1rem;\n}\n:root[data-tema=\"claro\"] {\n --a: #eee;\n}";
        assertEquals(Set.of("--b-rgb"), semPar(css, ":root {", ":root[data-tema=\"claro\"]", true));
        assertEquals(Set.of("--b-rgb", "--raio"), semPar(css, ":root {", ":root[data-tema=\"claro\"]", false));

        String certo = "<script src=\"/js/tema.js?v=1.0\"></script><link href=\"x.css\">";
        assertEquals("", problemaDaPagina(certo, "x.css", "1.0"));
        assertTrue(problemaDaPagina(certo.replace("<script", "<script defer"), "x.css", "1.0").contains("pisca"));
        assertTrue(problemaDaPagina("<link href=\"x.css\">" + certo, "x.css", "1.0").contains("depois"));
        assertTrue(problemaDaPagina(certo, "x.css", "1.1").contains("versão"));
        assertTrue(problemaDaPagina("<link href=\"x.css\">", "x.css", "1.0").contains("não carrega"));
    }
}

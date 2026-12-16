package org.traducao.projeto.cachetraducao.arquitetura;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: congela a INDEPENDÊNCIA do peer compartilhado
 * {@code cachetraducao}, nascido na subfase E6 com o bloco de cache de tradução
 * (modelos {@code EntradaCache}/{@code ProvenienciaCache}/{@code CacheDocumento} e
 * serviços {@code CacheTraducaoService}/{@code CacheManutencaoService}). Garante que o
 * peer é consumível por qualquer fatia funcional sem criar acoplamento reverso.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>{@code cachetraducao} NÃO depende de {@code traducao} nem de qualquer fatia
 *       funcional (contexto, LLM, apresentação inclusos).</li>
 *   <li>{@code cachetraducao} só pode depender de JDK/bibliotecas técnicas, do
 *       {@code core}, do módulo {@code legenda} e do próprio {@code cachetraducao}.</li>
 *   <li>{@code cachetraducao.domain} é puro: não depende de {@code cachetraducao.infrastructure}
 *       nem de framework (Quarkus/CDI/MicroProfile/Spring/Jackson).</li>
 *   <li>Os três modelos permanecem em {@code domain}; os dois serviços em {@code infrastructure}.</li>
 *   <li>Desde dezembro de 2026, {@code domain} tem também {@code AutoriaDaFala}: a regra que diz se a
 *       tradução de uma entrada foi escrita pelo programa ou revisada por uma pessoa. Ela mora aqui porque
 *       lê só os campos de {@code EntradaCache} e responde à carga, à gravação, à manutenção e à Tradução
 *       Local; em qualquer uma delas, as outras teriam de repetir a conta, e duas contas diferentes fariam
 *       o programa reescrever uma revisão. É pura, como os três modelos.</li>
 *   <li>Desde dezembro de 2026, {@code infrastructure} tem também {@code GravacaoSeguraCache}: a
 *       porta única de gravação (backup antes da troca, releitura e manifesto) que os dois serviços
 *       usam. Ela é colaboradora INTERNA — package-private, nunca API do peer: outra fatia que
 *       precise gravar cache passa pelos serviços. Se ela virar pública, o teste reprova.</li>
 *   <li>Desde dezembro de 2026, {@code infrastructure} tem também {@code RegistrosDaPublicacao}: o endereço do registro que a
 *       publicação guarda ao lado do cache, e a escolha de qual deles gerou a legenda que está na pasta. É pública porque a
 *       Tradução Local e quem trabalha na legenda pronta precisam da mesma resposta, e uma fatia não pode pedi-la à outra.
 *       Não lê nem grava cache: quem chama entrega a leitura da legenda.</li>
 *   <li>E tem {@code TextosDoRegistro}, o que está escrito nesse registro: o texto antigo das falas em conflito e o acerto
 *       do texto de uma fala. É pública pelo mesmo motivo, e separada porque escolher o registro e gravar nele são trabalhos
 *       diferentes. Também não toca no cache.</li>
 *   <li>Nenhum fluxo de produção grava cache sem dizer que versão leu: as gravações sem essa informação
 *       existem só para compatibilidade e substituiriam uma correção feita no meio da execução.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Qualquer dependência proibida ou tipo fora do pacote correto reprova o teste,
 * listando a aresta/desvio exato.
 */
class FronteiraCacheTraducaoArchTest {

    private static final String RAIZ = "org.traducao.projeto";
    private static final String PREFIXO = RAIZ + ".";
    private static final String FATIA_CACHE = "cachetraducao";
    private static final String FATIA_CORE = "core";
    private static final String FATIA_LEGENDA = "legenda";
    private static final String PKG_CACHE = RAIZ + ".cachetraducao";
    private static final String PKG_CACHE_DOMAIN = RAIZ + ".cachetraducao.domain";
    private static final String PKG_CACHE_INFRA = RAIZ + ".cachetraducao.infrastructure";

    /** As formas de escrever o campo da tradução numa entrada do JSON. */
    private static final Pattern ESCREVE_A_TRADUCAO =
        Pattern.compile("\\.(put\\w*|set\\w*|replace|with\\w*)\\s*\\(\\s*\"traduzido\"");

    private static JavaClasses classesProducao;

    @BeforeAll
    static void importar() {
        classesProducao = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(RAIZ);
    }

    @Test
    @DisplayName("cachetraducao NÃO depende de fatia funcional (só JDK, técnico, core, legenda e o próprio cachetraducao)")
    void cacheNaoDependeDeFatiaFuncional() {
        List<String> violacoes = new ArrayList<>();
        for (JavaClass classe : classesProducao) {
            if (!ehDoCache(classe)) {
                continue;
            }
            String origem = topo(classe.getName());
            for (Dependency dependencia : classe.getDirectDependenciesFromSelf()) {
                String fatia = fatiaDe(dependencia.getTargetClass().getPackageName());
                // Permitidos: JDK/libs (null), o próprio cachetraducao, core e legenda.
                if (fatia == null || fatia.equals(FATIA_CACHE) || fatia.equals(FATIA_CORE)
                    || fatia.equals(FATIA_LEGENDA)) {
                    continue;
                }
                violacoes.add(origem + " -> " + topo(dependencia.getTargetClass().getName()));
            }
        }
        assertTrue(violacoes.isEmpty(),
            () -> "O peer cachetraducao só pode depender de JDK, libs técnicas, core, legenda e do próprio "
                + "cachetraducao. Nenhuma dependência cachetraducao -> fatia funcional (incl. traducao/contexto/LLM/apresentação) é permitida.\n"
                + String.join("\n", new TreeSet<>(violacoes)));
    }

    @Test
    @DisplayName("cachetraducao.domain é puro: não depende de infrastructure nem de framework")
    void cacheDomainEhPuro() {
        List<String> violacoes = new ArrayList<>();
        for (JavaClass classe : classesProducao) {
            String pkg = classe.getPackageName();
            boolean ehDominio = pkg.equals(PKG_CACHE_DOMAIN) || pkg.startsWith(PKG_CACHE_DOMAIN + ".");
            if (!ehDominio) {
                continue;
            }
            String origem = topo(classe.getName());
            for (Dependency dependencia : classe.getDirectDependenciesFromSelf()) {
                String destinoPkg = dependencia.getTargetClass().getPackageName();
                String destino = dependencia.getTargetClass().getName();
                boolean infraCache = destinoPkg.startsWith(PKG_CACHE_INFRA);
                boolean framework = destino.startsWith("jakarta.")
                    || destino.startsWith("io.quarkus")
                    || destino.startsWith("io.smallrye")
                    || destino.startsWith("org.eclipse.microprofile")
                    || destino.startsWith("org.springframework")
                    || destino.startsWith("com.fasterxml.jackson");
                if (infraCache || framework) {
                    violacoes.add(origem + " -> " + topo(destino));
                }
            }
        }
        assertTrue(violacoes.isEmpty(),
            () -> "cachetraducao.domain deve permanecer puro (sem infrastructure/framework):\n"
                + String.join("\n", new TreeSet<>(violacoes)));
    }

    @Test
    @DisplayName("cachetraducao mantém 3 records, a regra de autoria e a lista das falas revisadas em domain, 2 serviços, a porta interna de gravação e os registros da publicação em infrastructure")
    void cacheMantemEstruturaHomologada() {
        TreeSet<String> domain = new TreeSet<>();
        TreeSet<String> infra = new TreeSet<>();
        TreeSet<String> portaPublica = new TreeSet<>();
        for (JavaClass classe : classesProducao) {
            String pkg = classe.getPackageName();
            String nome = topo(classe.getName());
            if (nome.contains("$")) {
                continue;
            }
            if (pkg.equals(PKG_CACHE_DOMAIN)) {
                domain.add(nome.substring(nome.lastIndexOf('.') + 1));
            } else if (pkg.equals(PKG_CACHE_INFRA)) {
                String simples = nome.substring(nome.lastIndexOf('.') + 1);
                infra.add(simples);
                if (simples.equals("GravacaoSeguraCache") && classe.getModifiers().contains(JavaModifier.PUBLIC)) {
                    portaPublica.add(simples);
                }
            }
        }
        assertTrue(domain.equals(new TreeSet<>(List.of(
                "AutoriaDaFala", "CacheDocumento", "EntradaCache", "FalasRevisadas", "ProvenienciaCache"))),
            () -> "cachetraducao.domain deve conter exatamente os 3 modelos, a regra de autoria da fala, que "
                + "lê só os campos da entrada e é usada pela carga, pela gravação, pela manutenção e pela "
                + "tradução, e a lista das falas revisadas, com que as telas que trabalham na legenda pronta "
                + "reconhecem a revisão. Encontrado: " + domain);
        assertTrue(infra.equals(new TreeSet<>(List.of(
                "CacheManutencaoService", "CacheTraducaoService", "GravacaoSeguraCache", "RegistrosDaPublicacao",
                "TextosDoRegistro"))),
            () -> "cachetraducao.infrastructure deve conter exatamente os 2 serviços, a porta interna de "
                + "gravação e as duas classes dos registros da publicação. Encontrado: " + infra);
        assertTrue(portaPublica.isEmpty(),
            () -> "GravacaoSeguraCache é colaboradora interna dos serviços de cache e não pode ser pública: "
                + "outra fatia que grave cache sem passar pelos serviços escapa das regras deles.");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma tela nova que gravasse o cache pela chamada antiga voltaria a apagar, sem
     * aviso, a fala que o operador corrigiu durante a execução.
     *
     * <p>INVARIANTES DO DOMÍNIO: em produção, toda chamada a {@code CacheTraducaoService.salvar} leva a
     * versão lida. A medida se prova nos dois lados: acusa a classe de teste que usa a chamada antiga e
     * encontra as chamadas legítimas da produção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista quem gravou sem dizer que versão leu; produção sem nenhuma
     * chamada encontrada também reprova, porque a medida não mediu nada.
     */
    @Test
    @DisplayName("nenhum fluxo de produção grava cache sem dizer que versão leu")
    void producaoNaoGravaCacheSemDizerQueVersaoLeu() {
        List<JavaMethodCall> doControle = gravacoesDeCache(new ClassFileImporter().importClasses(GravaSemVersao.class));
        assertEquals(1, doControle.size(), "controle: a medida encontra a chamada antiga");
        assertFalse(dizQueVersaoLeu(doControle.getFirst()), "controle: a chamada antiga é acusada");

        List<JavaMethodCall> daProducao = gravacoesDeCache(classesProducao);
        assertTrue(daProducao.stream().anyMatch(FronteiraCacheTraducaoArchTest::dizQueVersaoLeu),
            "a medida tem de encontrar as gravações da tradução e do karaokê: " + daProducao);
        List<String> semVersao = daProducao.stream()
            .filter(c -> !dizQueVersaoLeu(c)).map(JavaMethodCall::getDescription).sorted().toList();
        assertEquals(List.of(), semVersao, "grave com a versão devolvida pela carga do cache");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma tela nova que escrevesse a tradução direto na entrada do cache deixaria o texto
     * sem a impressão do programa, ou com a de outro texto, e ele passaria a valer como revisão de uma pessoa.
     *
     * <p>INVARIANTES DO DOMÍNIO: em produção, só {@code CacheManutencaoService.gravarTraducao} escreve o campo
     * {@code traduzido} na árvore do JSON. A medida se prova nos dois lados: acusa as formas de escrever o
     * campo, não acusa a leitura, e encontra o ponto legítimo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista os arquivos que escrevem o campo por fora; nenhum encontrado,
     * nem o legítimo, também reprova.
     */
    @Test
    @DisplayName("só a manutenção do cache escreve o campo da tradução na entrada")
    void soAManutencaoDoCacheEscreveATraducaoNaEntrada() throws IOException {
        for (String escrita : List.of("e.put(\"traduzido\", x)", "e.set( \"traduzido\", x)",
                "e\n.putNull(\n\"traduzido\")", "e.replace(\"traduzido\", x)")) {
            assertTrue(ESCREVE_A_TRADUCAO.matcher(escrita).find(), "controle: " + escrita);
        }
        for (String leitura : List.of("e.get(\"traduzido\")", "e.path(\"traduzido\")", "texto(e, \"traduzido\")")) {
            assertFalse(ESCREVE_A_TRADUCAO.matcher(leitura).find(), "controle: " + leitura);
        }

        List<String> escritores = new ArrayList<>();
        try (Stream<Path> fontes = Files.walk(Path.of("src", "main", "java"))) {
            for (Path fonte : fontes.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (ESCREVE_A_TRADUCAO.matcher(Files.readString(fonte)).find()) {
                    escritores.add(fonte.getFileName().toString());
                }
            }
        }
        assertEquals(List.of("CacheManutencaoService.java"), escritores,
            "escreva a tradução com CacheManutencaoService.gravarTraducao, que registra quem a escreveu");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caso doente da medida acima, uma classe que grava pela chamada antiga.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca é executada; só o bytecode dela é lido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica, porque ninguém a chama.
     */
    private static final class GravaSemVersao {
        static void gravar(CacheTraducaoService servico) {
            servico.salvar(Path.of("ep.cache.json"), null, List.of());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: todas as chamadas que gravam o cache de tradução, vindas das classes dadas.
     *
     * <p>INVARIANTES DO DOMÍNIO: casa pelo dono e pelo nome do método, com qualquer lista de parâmetros.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma chamada devolve lista vazia.
     */
    private static List<JavaMethodCall> gravacoesDeCache(JavaClasses classes) {
        List<JavaMethodCall> chamadas = new ArrayList<>();
        for (JavaClass classe : classes) {
            for (JavaMethodCall chamada : classe.getMethodCallsFromSelf()) {
                if (chamada.getTargetOwner().isEquivalentTo(CacheTraducaoService.class)
                    && chamada.getTarget().getName().equals("salvar")) {
                    chamadas.add(chamada);
                }
            }
        }
        return chamadas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a gravação diz que versão do cache a execução leu.
     *
     * <p>INVARIANTES DO DOMÍNIO: decide pelo tipo do parâmetro, não pela posição nem pela quantidade.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: chamada sem o parâmetro devolve {@code false}.
     */
    private static boolean dizQueVersaoLeu(JavaMethodCall chamada) {
        return chamada.getTarget().getRawParameterTypes().stream()
            .anyMatch(tipo -> tipo.isEquivalentTo(CacheTraducaoService.VersaoLida.class));
    }

    private static boolean ehDoCache(JavaClass classe) {
        String pkg = classe.getPackageName();
        return pkg.equals(PKG_CACHE) || pkg.startsWith(PKG_CACHE + ".");
    }

    private static String topo(String nomeCompleto) {
        int cifrao = nomeCompleto.indexOf('$');
        return cifrao < 0 ? nomeCompleto : nomeCompleto.substring(0, cifrao);
    }

    private static String fatiaDe(String pkg) {
        if (pkg == null || !pkg.startsWith(PREFIXO)) {
            return null;
        }
        String resto = pkg.substring(PREFIXO.length());
        int ponto = resto.indexOf('.');
        return ponto < 0 ? resto : resto.substring(0, ponto);
    }
}

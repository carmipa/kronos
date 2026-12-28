package org.traducao.projeto.qualidadeTraducao.arquitetura;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: congela a INDEPENDÊNCIA do peer compartilhado
 * {@code qualidadeTraducao} — extraído na E8b ({@code MascaradorTags} em application,
 * {@code ExcecaoQualidadeTraducao} + {@code AlucinacaoDetectadaException} em domain),
 * ampliado na E8c ({@code ValidadorTraducaoService} + {@code ProtecaoLegendaAssService}
 * em application) e na E8c.1 ({@code DetectorTraducaoIdenticaService} em application e a
 * porta {@code LoreAtivaPort} em domain, que inverte o antigo acoplamento a
 * {@code contexto}). Garante que o peer é consumível por qualquer fatia funcional sem
 * acoplamento reverso.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>{@code qualidadeTraducao} só depende de JDK/libs técnicas, {@code core} e do
 *       próprio {@code qualidadeTraducao} — nunca de {@code traducao} nem de outra fatia
 *       funcional, nem de outro peer ({@code legenda}, {@code cachetraducao},
 *       {@code contexto}, {@code llm}). Em particular o detector, que antes dependia de
 *       {@code contexto.infrastructure.GerenciadorContexto}, agora depende só da porta
 *       {@code LoreAtivaPort} do próprio peer.</li>
 *   <li>Inventário nominal EXATO por FQN COMPLETO: exatamente os nove proprietários
 *       top-level ({@code qualidadeTraducao.application.DetectorTraducaoIdenticaService},
 *       {@code qualidadeTraducao.application.EnforcadorTermosLore},
 *       {@code qualidadeTraducao.application.MascaradorTags},
 *       {@code qualidadeTraducao.application.NormalizadorAcentosComuns},
 *       {@code qualidadeTraducao.application.ProtecaoLegendaAssService},
 *       {@code qualidadeTraducao.application.ValidadorTraducaoService},
 *       {@code qualidadeTraducao.domain.AlucinacaoDetectadaException},
 *       {@code qualidadeTraducao.domain.ExcecaoQualidadeTraducao},
 *       {@code qualidadeTraducao.domain.LoreAtivaPort}); o nested
 *       {@code MascaradorTags$Mascarado} normaliza para o FQN de {@code MascaradorTags} e
 *       NÃO conta como um top-level a mais. Congelar por FQN (não por simple name) impede
 *       que uma classe mude de pacote/camada mantendo o mesmo nome sem reprovar.</li>
 *   <li>NADA sobre IDENTIDADE DE OBRA mora aqui. {@code GuardaObraContextoService} e
 *       {@code VeredictoObraContexto} chegaram a nascer neste peer e foram movidos para o
 *       peer {@code contexto} ({@code contexto.application.ValidadorCompatibilidadeObraContexto}
 *       e {@code contexto.domain.VeredictoObraContexto}): "de qual obra é este arquivo?" é
 *       pergunta do dono da identidade de obra, enquanto este peer valida o TEXTO PRODUZIDO
 *       pela tradução. O inventário exato acima é a catraca que impede o retorno — qualquer
 *       tipo com nome de obra/contexto reaparecendo aqui reprova.</li>
 *   <li>{@code qualidadeTraducao.domain} é puro: só JDK e {@code core}; sem application,
 *       infrastructure ou framework.</li>
 *   <li>{@code qualidadeTraducao.application} depende de domain/core/JDK/Spring técnico;
 *       nunca de infrastructure. Nesta fase NÃO existe pacote infrastructure.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Qualquer dependência proibida, tipo fora do inventário ou pacote infrastructure novo
 * reprova o teste, listando o desvio exato.
 */
class FronteiraQualidadeTraducaoArchTest {

    private static final String RAIZ = "org.traducao.projeto";
    private static final String PREFIXO = RAIZ + ".";
    private static final String FATIA_QUALIDADE = "qualidadeTraducao";
    private static final String FATIA_CORE = "core";
    private static final String PKG_QUALIDADE = RAIZ + ".qualidadeTraducao";
    private static final String PKG_QT_DOMAIN = RAIZ + ".qualidadeTraducao.domain";
    private static final String PKG_QT_APPLICATION = RAIZ + ".qualidadeTraducao.application";
    private static final String PKG_QT_NOME_PROPRIO = PKG_QT_APPLICATION + ".nomeProprio";
    private static final String PKG_QT_INFRA = RAIZ + ".qualidadeTraducao.infrastructure";

    private static JavaClasses classesProducao;

    @BeforeAll
    static void importar() {
        classesProducao = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(RAIZ);
    }

    @Test
    @DisplayName("qualidadeTraducao NÃO depende de fatia funcional nem de outro peer (só JDK, técnico, core e o próprio)")
    void qualidadeTraducaoNaoDependeDeFatiaNemDeOutroPeer() {
        List<String> violacoes = new ArrayList<>();
        for (JavaClass classe : classesProducao) {
            if (!ehDoQualidade(classe)) {
                continue;
            }
            String origem = topo(classe.getName());
            for (Dependency dependencia : classe.getDirectDependenciesFromSelf()) {
                String fatia = fatiaDe(dependencia.getTargetClass().getPackageName());
                // Permitidos: JDK/libs/Spring (null), o próprio qualidadeTraducao e core.
                if (fatia == null || fatia.equals(FATIA_QUALIDADE) || fatia.equals(FATIA_CORE)) {
                    continue;
                }
                violacoes.add(origem + " -> " + topo(dependencia.getTargetClass().getName()));
            }
        }
        assertTrue(violacoes.isEmpty(),
            () -> "O peer qualidadeTraducao só pode depender de JDK, libs técnicas, core e do próprio "
                + "qualidadeTraducao. Nenhuma dependência para traducao/fatia funcional nem para outro peer "
                + "(legenda/cachetraducao/contexto/llm) é permitida.\n"
                + String.join("\n", new TreeSet<>(violacoes)));
    }

    @Test
    @DisplayName("inventário nominal EXATO por FQN: exatamente os vinte e um proprietários top-level do peer qualidadeTraducao (identidade de obra saiu para o peer contexto)")
    void inventarioNominalExato() {
        TreeSet<String> topLevelsFqn = new TreeSet<>();
        for (JavaClass classe : classesProducao) {
            if (!ehDoQualidade(classe)) {
                continue;
            }
            // Normaliza o nested ($) ao FQN do proprietário top-level:
            // ...qualidadeTraducao.application.MascaradorTags$Mascarado ->
            // ...qualidadeTraducao.application.MascaradorTags. Congela FQN COMPLETO
            // (não simple name): mudar de pacote/camada mantendo o mesmo nome reprova.
            topLevelsFqn.add(topo(classe.getName()));
        }
        assertEquals(new TreeSet<>(List.of(
                PKG_QT_APPLICATION + ".DetectorTraducaoIdenticaService",
                // Movido de traducao.application: o reforço determinístico de terminologia existia
                // em DUAS cópias divergentes — esta e revisaoLore.CorretorLoreDeterministico, que
                // dizia no Javadoc ter sido reimplementada "porque a arquitetura proíbe uma fatia
                // importar a outra". Peer NÃO é fatia: consumir daqui é livre por contrato, e foi
                // a duplicação que produziu a divergência medida (a cópia da revisão trocava TODAS
                // as ocorrências da forma-ruim, corrompendo "há quatro inimigos" em "há Quattro
                // inimigos"). Mora neste peer porque opera sobre o TEXTO produzido — o mapa
                // forma-ruim→canônico continua sendo do peer contexto, dono da lore.
                PKG_QT_APPLICATION + ".EnforcadorTermosLore",
                PKG_QT_APPLICATION + ".IsoladorQuebraDialogo",
                PKG_QT_APPLICATION + ".MascaradorTags",
                // DÉCIMO SÉTIMO, 09/10/2026. Veio de traducao.application pelo mesmo critério do
                // EnforcadorTermosLore: a Revisão de Lore tem cliente LLM próprio e jogava fora a
                // resposta que só perdeu o [[TAGn]] de borda (57 de 123 sinalizadas no filme de
                // Sidonia), enquanto a tradução já sabia repô-lo. Opera sobre o formato do
                // MascaradorTags, que é deste peer; duas fatias o consomem.
                PKG_QT_APPLICATION + ".ReparadorMarcadoresLlm",
                PKG_QT_APPLICATION + ".NormalizadorAcentosComuns",
                // DÉCIMO SEXTO, 03/09/2026. Paulo assistiu ao Gundam ZZ e disse que a tradução
                // estava "emporcalhada"; medindo o acervo, 566 falas tinham `e` no lugar de `é`
                // e `esta` no lugar de `está` — os dois homógrafos que o NormalizadorAcentos
                // EXCLUI de propósito, porque sem contexto trocá-los estraga toda coordenação.
                // O contexto está no ORIGINAL INGLÊS: sem coordenador no original não há o que
                // coordenar, e todo `e` solto é o verbo. Mora aqui pelo mesmo critério do vizinho
                // de cima: opera sobre o TEXTO, não sabe de obra, e DUAS fatias o consomem — a
                // tradução tem o original ao gravar, a 3.1 tem `originalEn` por fala.
                PKG_QT_APPLICATION + ".CorretorHomografoComOriginal",
                // DECIMO QUINTO, 22/08/2026. Elimina o italico da legenda por decisao de
                // produto do Paulo. Mora neste peer pelo mesmo criterio de EnforcadorTermosLore
                // e NormalizadorAcentosComuns: opera sobre o TEXTO, nao sabe qual obra e, e —
                // o que decidiu a casa — DUAS fatias o consomem (traducao e raspagemRevisao).
                // Na fatia ele teria de ser copiado para a segunda, que e a classe de defeito
                // que CatracaRegraDuplicadaEntreFatiasTest existe para contar.
                PKG_QT_APPLICATION + ".RemovedorItalico",
                PKG_QT_APPLICATION + ".ProtecaoLegendaAssService",
                PKG_QT_APPLICATION + ".ValidadorTraducaoService",
                // DÉCIMO OITAVO, 16/12/2026. Veio de traducao.application: a Revisão de Legendas
                // gravou "Universal Century 0001." como "Século Universal 0096." porque não
                // conferia número, e a regra que confere morava em outra fatia. Opera sobre o
                // TEXTO, não sabe de obra, e duas fatias o consomem: copiar seria ter duas réguas.
                PKG_QT_APPLICATION + ".VerificadorIdentificadorNumerico",
                PKG_QT_DOMAIN + ".AlucinacaoDetectadaException",
                // DÉCIMO, entrou em 08/08/2026. Subclasse de AlucinacaoDetectadaException que dá
                // NOME PRÓPRIO ao caso "o modelo traduziu certo e só não repetiu o [[TAGn]]".
                // Não é refinamento estético: no 08th MS Team, 1.258 avisos diziam "Alucinação
                // detectada" e NENHUM era alucinação — o texto recusado era "Você vê o sonho
                // brilhando dentro da tempestade". A palavra errada manda quem lê o log procurar
                // a causa no lugar errado, e foi o que aconteceu por dois dias.
                // Mora no peer, junto da exceção-mãe e de MascaradorTags, que é quem a lança.
                PKG_QT_DOMAIN + ".MarcadorPerdidoException",
                // VIGÉSIMO PRIMEIRO, 28/12/2026: o motivo da reprovação sai do validador como código,
                // para a telemetria não ter de ler a frase do aviso.
                PKG_QT_DOMAIN + ".MotivoReprovacao",
                PKG_QT_DOMAIN + ".ExcecaoQualidadeTraducao",
                PKG_QT_DOMAIN + ".LoreAtivaPort",
                // DÉCIMO SEGUNDO AO DÉCIMO QUARTO, entraram em 13/08/2026 como o subpacote
                // nomeProprio. Cobrem o buraco declarado no Javadoc de ContextoSemLore: sem lore,
                // correcoesTerminologia() é VAZIO e nada além da instrução em prosa impede o
                // modelo de traduzir nome de personagem. Medem, não corrigem.
                //
                // Moram neste peer pelo mesmo critério de EnforcadorTermosLore e
                // NormalizadorAcentosComuns: operam sobre o TEXTO PRODUZIDO. Não guardam nada de
                // identidade de obra — não sabem QUAL obra é, só perguntam ao dicionário se a
                // palavra pertence a algum dos quatro idiomas.
                PKG_QT_NOME_PROPRIO + ".DetectorNomeProprioTraduzido",
                PKG_QT_NOME_PROPRIO + ".ExtratorCandidatosNomeProprio",
                // VIGÉSIMO, 16/12/2026. O deus Take e o Under Resort eram recusados como inglês que sobrou. Só o
                // original diz se a palavra é nome, e essa pergunta é só do validador.
                PKG_QT_NOME_PROPRIO + ".PalavraInglesaQueENome",
                // DÉCIMO NONO, 16/12/2026. Veio de traducao.application: a Revisão de Legendas passava a
                // proposta do modelo pelos corretores de acento e trocava "Familias" por "Famílias", e a
                // regra que protege o nome morava em outra fatia. Recebe os termos da obra de quem a
                // chama e não guarda nenhum; duas fatias a consomem.
                PKG_QT_NOME_PROPRIO + ".PalavrasIntocaveisDaFala",
                PKG_QT_NOME_PROPRIO + ".VeredictoNomeProprio")), topLevelsFqn,
            "qualidadeTraducao deve conter EXATAMENTE os vinte e um proprietários top-level homologados, por FQN "
                + "(o nested MascaradorTags$Mascarado normaliza para MascaradorTags e não é um nono top-level). "
                + "GuardaObraContextoService/VeredictoObraContexto NÃO voltam: identidade de obra é do peer contexto. "
                + "Encontrado: " + topLevelsFqn);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: catraca dedicada da fatia vertical — prova que o peer
     * {@code qualidadeTraducao} não guarda NADA sobre identidade de obra. Ele valida o TEXTO
     * produzido pela tradução; "de qual obra é este arquivo?" é pergunta do peer
     * {@code contexto}, dono da identidade de obra.
     *
     * <p>INVARIANTES DO DOMÍNIO: nenhum tipo do peer pode se chamar
     * {@code GuardaObraContextoService} nem {@code VeredictoObraContexto} — os dois nomes
     * exatos que já moraram aqui e migraram para {@code contexto}. A checagem é por SIMPLE
     * NAME de propósito: renomear o pacote mantendo o tipo continuaria reprovando.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer um dos dois nomes reaparecendo sob
     * {@code qualidadeTraducao} reprova, apontando o FQN encontrado.
     */
    @Test
    @DisplayName("qualidadeTraducao NÃO contém identidade de obra (GuardaObraContextoService/VeredictoObraContexto moraram aqui e saíram para contexto)")
    void semIdentidadeDeObraNoPeerDeQualidade() {
        TreeSet<String> reincidentes = new TreeSet<>();
        for (JavaClass classe : classesProducao) {
            if (!ehDoQualidade(classe)) {
                continue;
            }
            String fqn = topo(classe.getName());
            String simples = fqn.substring(fqn.lastIndexOf('.') + 1);
            if (simples.equals("GuardaObraContextoService") || simples.equals("VeredictoObraContexto")) {
                reincidentes.add(fqn);
            }
        }
        assertTrue(reincidentes.isEmpty(),
            () -> "A compatibilidade obra×contexto pertence ao peer contexto "
                + "(contexto.application.ValidadorCompatibilidadeObraContexto e "
                + "contexto.domain.VeredictoObraContexto). qualidadeTraducao valida o TEXTO produzido, "
                + "não a identidade da obra. Encontrado de volta em qualidadeTraducao: " + reincidentes);
    }

    @Test
    @DisplayName("qualidadeTraducao.domain é puro: só JDK e core (sem application/infrastructure/framework)")
    void domainEhPuro() {
        List<String> violacoes = new ArrayList<>();
        for (JavaClass classe : classesProducao) {
            String pkg = classe.getPackageName();
            if (!(pkg.equals(PKG_QT_DOMAIN) || pkg.startsWith(PKG_QT_DOMAIN + "."))) {
                continue;
            }
            String origem = topo(classe.getName());
            for (Dependency dependencia : classe.getDirectDependenciesFromSelf()) {
                String destinoPkg = dependencia.getTargetClass().getPackageName();
                String destino = dependencia.getTargetClass().getName();
                String fatia = fatiaDe(destinoPkg);
                boolean naoDomain = !(destinoPkg.equals(PKG_QT_DOMAIN) || destinoPkg.startsWith(PKG_QT_DOMAIN + "."));
                boolean permitido = fatia == null || fatia.equals(FATIA_CORE) || !naoDomain;
                boolean framework = destino.startsWith("jakarta.")
                    || destino.startsWith("io.quarkus")
                    || destino.startsWith("io.smallrye")
                    || destino.startsWith("org.eclipse.microprofile")
                    || destino.startsWith("org.springframework");
                if (!permitido || framework) {
                    violacoes.add(origem + " -> " + topo(destino));
                }
            }
        }
        assertTrue(violacoes.isEmpty(),
            () -> "qualidadeTraducao.domain deve permanecer puro (só JDK e core; sem application/infrastructure/framework):\n"
                + String.join("\n", new TreeSet<>(violacoes)));
    }

    @Test
    @DisplayName("qualidadeTraducao.application não depende de infrastructure (que não existe nesta fase)")
    void applicationNaoDependeDeInfraeSemPacoteInfra() {
        List<String> violacoes = new ArrayList<>();
        boolean existeInfra = false;
        for (JavaClass classe : classesProducao) {
            String pkg = classe.getPackageName();
            if (pkg.equals(PKG_QT_INFRA) || pkg.startsWith(PKG_QT_INFRA + ".")) {
                existeInfra = true;
            }
            if (!(pkg.equals(PKG_QT_APPLICATION) || pkg.startsWith(PKG_QT_APPLICATION + "."))) {
                continue;
            }
            String origem = topo(classe.getName());
            for (Dependency dependencia : classe.getDirectDependenciesFromSelf()) {
                String destinoPkg = dependencia.getTargetClass().getPackageName();
                if (destinoPkg.equals(PKG_QT_INFRA) || destinoPkg.startsWith(PKG_QT_INFRA + ".")) {
                    violacoes.add(origem + " -> " + topo(dependencia.getTargetClass().getName()));
                }
            }
        }
        assertTrue(!existeInfra,
            "qualidadeTraducao NÃO deve ter pacote infrastructure nesta fase (E8b/E8c)");
        assertTrue(violacoes.isEmpty(),
            () -> "qualidadeTraducao.application não pode depender de infrastructure:\n"
                + String.join("\n", new TreeSet<>(violacoes)));
    }

    private static boolean ehDoQualidade(JavaClass classe) {
        String pkg = classe.getPackageName();
        return pkg.equals(PKG_QUALIDADE) || pkg.startsWith(PKG_QUALIDADE + ".");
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

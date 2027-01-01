package org.traducao.projeto.novels.arquitetura;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o texto do livro não sai da máquina. A telemetria do KRONOS vai para um repositório público, e
 * por isso a área de novels não pode falar com ela, nem com o cache de legendas.
 *
 * <p>INVARIANTES DO DOMÍNIO: a fatia usa só os tipos listados aqui, um a um. O domínio não conhece framework, e os casos
 * de uso não conhecem os adaptadores.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova listando o tipo novo. Sem classe nenhuma para ler, reprova também.
 */
class FronteiraNovelsArchTest {

    private static final String PROJETO = "org.traducao.projeto.";
    private static final String FATIA = PROJETO + "novels.";

    private static final Set<String> DE_FORA = Set.of(
        "core.exception.BasePipelineException",
        "core.execucao.RodadaAtual",
        "core.io.DiretorioBaseKronos",
        "core.io.GuardaCaminhoEntrada",
        "core.io.MotivoDaFalha",
        "core.presentation.web.LogStreamService",
        "core.presentation.web.PipelineWebSupport",
        "core.presentation.web.RespostaPadrao",
        "core.util.ArquivoAtomicoUtil",
        // O modelo local, pela porta que as legendas também usam.
        "llm.domain.LlmPort",
        "llm.domain.Lote",
        "llm.domain.StatusLlm",
        "llm.domain.TraducaoLote",
        // Só consulta os nomes que o anime da mesma série já usa.
        "lore.domain.ProvedorContexto",
        "lore.domain.SnapshotContexto",
        "lore.infrastructure.GerenciadorContexto",
        // As mesmas suspeitas de texto que as legendas levantam.
        "qualidadeTraducao.application.DetectorTraducaoIdenticaService",
        "qualidadeTraducao.application.ValidadorTraducaoService",
        "qualidadeTraducao.domain.AlucinacaoDetectadaException",
        "qualidadeTraducao.domain.MotivoReprovacao");

    private static final JavaClasses PRODUCAO = new ClassFileImporter()
        .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages(FATIA + "..");

    /** Caso doente: o que uma fuga para a telemetria seria. */
    private static final class FalaComATelemetria {
        private TelemetriaService telemetria;
    }

    @Test
    @DisplayName("a fatia usa exatamente os tipos de fora declarados, e a telemetria não é um deles")
    void soOsDeclarados() {
        assertEquals(new TreeSet<>(DE_FORA), deFora(PRODUCAO));
    }

    @Test
    @DisplayName("a guarda enxerga uma dependência da telemetria")
    void enxergaAFuga() {
        assertTrue(deFora(new ClassFileImporter().importClasses(FalaComATelemetria.class))
            .contains("telemetria.TelemetriaService"));
    }

    @Test
    @DisplayName("domínio sem framework nem camada de fora; casos de uso sem adaptador nem tela")
    void camadas() {
        Set<String> violacoes = new TreeSet<>();
        int lidas = 0;
        for (JavaClass classe : PRODUCAO) {
            boolean dominio = classe.getPackageName().startsWith(FATIA + "domain");
            boolean casoDeUso = classe.getPackageName().startsWith(FATIA + "application");
            lidas += dominio || casoDeUso ? 1 : 0;
            for (Dependency uso : classe.getDirectDependenciesFromSelf()) {
                String destino = uso.getTargetClass().getBaseComponentType().getName();
                boolean camadaDeFora = destino.startsWith(FATIA + "infrastructure")
                    || destino.startsWith(FATIA + "presentation");
                boolean proibidoNoDominio = destino.startsWith(FATIA + "application")
                    || !destino.startsWith("java.") && destino.contains(".") && !destino.startsWith(PROJETO);
                if ((dominio || casoDeUso) && camadaDeFora || dominio && proibidoNoDominio) {
                    violacoes.add(classe.getName() + " -> " + destino);
                }
            }
        }
        assertTrue(lidas > 15, "Só " + lidas + " classes lidas.");
        assertEquals(Set.of(), violacoes);
    }

    private static Set<String> deFora(JavaClasses classes) {
        Set<String> tipos = new TreeSet<>();
        for (JavaClass classe : classes) {
            for (Dependency uso : classe.getDirectDependenciesFromSelf()) {
                String destino = uso.getTargetClass().getBaseComponentType().getName();
                if (destino.startsWith(PROJETO) && !destino.startsWith(FATIA)) {
                    tipos.add(destino.substring(PROJETO.length()));
                }
            }
        }
        return tipos;
    }
}

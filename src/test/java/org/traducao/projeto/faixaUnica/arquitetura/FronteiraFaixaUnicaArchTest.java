package org.traducao.projeto.faixaUnica.arquitetura;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * PROPÓSITO DE NEGÓCIO: mantém a fatia {@code faixaUnica} separada das outras. A faixa para televisor pode mudar sem
 * mexer na tradução, no remux ou na troca de fonte, e o contrário também.
 *
 * <p>INVARIANTES DO DOMÍNIO: a fatia só conhece {@code core}, {@code legenda} e, no adaptador de telemetria,
 * {@code telemetria}; a regra não conhece disco, console nem framework de tela; o domínio é puro.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova mostrando cada ligação proibida, e reprova também quando não encontra
 * nenhuma classe para examinar.
 */
class FronteiraFaixaUnicaArchTest {

    private static final String RAIZ = "org.traducao.projeto.";
    private static final String FATIA = RAIZ + "faixaUnica";
    private static final Path FONTE_DA_REGRA = Path.of("src/main/java/org/traducao/projeto/faixaUnica/application");

    /** O único serviço do peer {@code legenda} que a regra consulta: quem reconhece letra cantada em japonês. */
    private static final Set<String> SERVICOS_DA_LEGENDA = Set.of(
        RAIZ + "legenda.application.DetectorEfeitoKaraokeService");

    private static JavaClasses classes;

    @BeforeAll
    static void importar() {
        classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(FATIA);
    }

    @Test
    @DisplayName("a fatia só conhece core, legenda e, no adaptador, telemetria")
    void naoConheceOutraFatia() {
        assertEquals(Set.of(), ligacoes(FATIA, destino -> destino.startsWith(RAIZ)
            && !destino.startsWith(FATIA + ".")
            && !destino.startsWith(RAIZ + "core.")
            && !destino.startsWith(RAIZ + "legenda.")
            && !destino.startsWith(RAIZ + "telemetria.")));
        assertEquals(Set.of(), ligacoesForaDoAdaptador(destino -> destino.startsWith(RAIZ + "telemetria.")));
    }

    @Test
    @DisplayName("a regra não conhece disco, console nem tela: tudo entra por porta")
    void regraNaoConheceInfraestrutura() {
        assertEquals(Set.of(), ligacoes(FATIA + ".application", destino -> destino.startsWith(RAIZ)
            && (destino.contains(".infrastructure.") || destino.contains(".presentation."))));
    }

    @Test
    @DisplayName("da legenda, a regra só usa o domínio e o detector de karaokê")
    void regraSoUsaODetectorDaLegenda() {
        assertEquals(Set.of(), ligacoes(FATIA + ".application", destino ->
            destino.startsWith(RAIZ + "legenda.application.") && !SERVICOS_DA_LEGENDA.contains(semInterna(destino))));
    }

    @Test
    @DisplayName("o domínio é puro: sem framework e sem as camadas de fora")
    void dominioPuro() {
        assertEquals(Set.of(), ligacoes(FATIA + ".domain", destino ->
            destino.startsWith("jakarta.")
                || destino.startsWith("io.quarkus")
                || destino.startsWith("io.smallrye")
                || destino.startsWith("org.eclipse.microprofile")
                || destino.startsWith("org.springframework")
                || destino.startsWith(FATIA + ".application.")
                || destino.startsWith(FATIA + ".infrastructure.")
                || destino.startsWith(FATIA + ".presentation.")));
    }

    @Test
    @DisplayName("nenhum import de core.presentation na regra, conferido no fonte")
    void regraNaoImportaCorDeTerminal() throws IOException {
        // A cor de terminal é constante embutida pelo compilador: some do bytecode e só aparece no fonte.
        Set<String> achados = new TreeSet<>();
        List<Path> fontes;
        try (Stream<Path> arquivos = Files.walk(FONTE_DA_REGRA)) {
            fontes = arquivos.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertFalse(fontes.isEmpty(), "nenhum fonte examinado em " + FONTE_DA_REGRA);
        for (Path fonte : fontes) {
            for (String linha : Files.readAllLines(fonte)) {
                if (linha.startsWith("import ") && linha.contains(".core.presentation.")) {
                    achados.add(fonte.getFileName() + " -> " + linha);
                }
            }
        }
        assertEquals(Set.of(), achados);
    }

    private static Set<String> ligacoes(String pacote, Predicate<String> proibido) {
        List<JavaClass> examinadas = classes.stream()
            .filter(c -> c.getPackageName().equals(pacote) || c.getPackageName().startsWith(pacote + "."))
            .toList();
        assertFalse(examinadas.isEmpty(), "nenhuma classe examinada em " + pacote);
        return proibidas(examinadas, proibido);
    }

    private static Set<String> ligacoesForaDoAdaptador(Predicate<String> proibido) {
        return proibidas(classes.stream()
            .filter(c -> !c.getPackageName().startsWith(FATIA + ".infrastructure"))
            .toList(), proibido);
    }

    private static Set<String> proibidas(List<JavaClass> examinadas, Predicate<String> proibido) {
        Set<String> achadas = new TreeSet<>();
        for (JavaClass classe : examinadas) {
            for (Dependency d : classe.getDirectDependenciesFromSelf()) {
                String destino = d.getTargetClass().getName();
                if (proibido.test(destino)) {
                    achadas.add(classe.getSimpleName() + " -> " + destino);
                }
            }
        }
        return achadas;
    }

    private static String semInterna(String nome) {
        int cifrao = nome.indexOf('$');
        return cifrao < 0 ? nome : nome.substring(0, cifrao);
    }
}

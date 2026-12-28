package org.traducao.projeto.novels.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante as regras que protegem o acervo: nome de pasta, divisão em capítulos e glossário.
 *
 * <p>INVARIANTES DO DOMÍNIO: o que parece com o proibido e é legítimo continua passando.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o nome ou a mensagem.
 */
class RegrasDoAcervoTest {

    @ParameterizedTest
    @ValueSource(strings = {"..", "../fora", "a/b", "a\\b", "C:", ".montagem", "nome.", " nome", "nome ", "con", "NUL.txt",
        "a\u202Eb", "...", "", "？/"})
    @DisplayName("nome que sairia da pasta, sumiria ou travaria no Windows não é nome de pasta")
    void nomesRecusados(String nome) {
        assertFalse(NomeDePasta.ehPasta(nome), nome);
    }

    @ParameterizedTest
    @ValueSource(strings = {"猫の本", "Volume 1", "Vol. 1 - Início", "contos", "閃光！（上）", "a..b", "_con"})
    @DisplayName("nome comum, com japonês ou ponto no meio, é nome de pasta")
    void nomesAceitos(String nome) {
        assertTrue(NomeDePasta.ehPasta(nome), nome);
    }

    @Test
    @DisplayName("o nome gerado sempre passa na própria conferência, mesmo cortado ou reservado")
    void nomeGeradoEstavel() {
        for (String nome : List.of("../fora", "con", "猫".repeat(200), "a: b?", "x".repeat(59) + " . fim", "𠮷".repeat(70))) {
            assertTrue(NomeDePasta.ehPasta(NomeDePasta.de(nome)), nome);
        }
        assertThrows(NovelException.class, () -> NomeDePasta.de("/?*"));
    }

    @Test
    @DisplayName("maiúscula, largura da letra e espaço repetido não fazem duas séries; volume diferente faz")
    void mesmoNome() {
        assertTrue(NomeDePasta.mesmoNome("Ｇａｔｏ  1", "gato 1"));
        assertFalse(NomeDePasta.mesmoNome("Gato 1", "Gato 2"));
    }

    @Test
    @DisplayName("divisão torta é recusada; deixar um pedaço de fora é permitido")
    void divisao() {
        assertDoesNotThrow(() -> conferir(new DivisaoCapitulo("a", 0, 2), new DivisaoCapitulo("b", 5, 10)));
        assertThrows(NovelException.class, () -> conferir());
        assertThrows(NovelException.class, () -> conferir(new DivisaoCapitulo(" ", 0, 2)));
        assertThrows(NovelException.class, () -> conferir(new DivisaoCapitulo("a", 2, 2)));
        assertThrows(NovelException.class, () -> conferir(new DivisaoCapitulo("a", 0, 11)));
        assertThrows(NovelException.class, () -> conferir(new DivisaoCapitulo("a", -1, 3)));
        String repetido = assertThrows(NovelException.class,
            () -> conferir(new DivisaoCapitulo("a", 0, 5), new DivisaoCapitulo("b", 4, 6))).getMessage();
        assertTrue(repetido.contains("O capítulo 2"), repetido);
    }

    @Test
    @DisplayName("a mesma forma em japonês duas vezes é recusada dizendo as linhas; em branco pode repetir")
    void glossario() {
        Termo gato = new Termo(" 猫 ", "Gato", TipoTermo.PESSOA, GeneroPessoa.MASCULINO);
        String mensagem = assertThrows(NovelException.class, () -> new Glossario(List.of(gato,
            new Termo("", "", null, null), new Termo("猫", "Gata", null, null)))).getMessage();
        assertTrue(mensagem.contains("linhas 1 e 3"), mensagem);

        Glossario comPendencias = new Glossario(List.of(gato, new Termo("", "Mafty", null, null),
            new Termo("", "Hathaway", null, null), new Termo("", " ", null, null)));
        assertEquals(3, comPendencias.termos().size());
        assertEquals(2, comPendencias.aCompletar());
        assertEquals("猫", comPendencias.termos().getFirst().japones());
        assertEquals(GeneroPessoa.NAO_INFORMADO,
            new Termo("駅", "Estação", TipoTermo.LUGAR, GeneroPessoa.FEMININO).genero());
    }

    private static void conferir(DivisaoCapitulo... divisoes) {
        DivisaoCapitulo.conferir(List.of(divisoes), 10);
    }
}

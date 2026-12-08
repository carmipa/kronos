package org.traducao.projeto.lore.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: congela a régua única de "isto é tradução crua, sem lore?". Ela decide a
 * pasta de saída separada da 2.2, a subpasta de cache e a única dispensa aceita do portão de obra;
 * uma variante de idioma (o {@code sem_lore_fr} de 08/12/2026) que escapasse dela gravaria a
 * tradução crua no endereço DEFINITIVO da obra.
 *
 * <p>INVARIANTES DO DOMÍNIO: os dois ids reservados são reconhecidos; ids vizinhos, que carregam o
 * mesmo prefixo (o sinal superficial da regra), não são (A1 — fronteira); e nenhum código de
 * produção volta a comparar {@code ID_SEM_LORE} literalmente fora do contrato.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova listando o caso ou o arquivo que quebrou a régua.
 * Árvore de fontes ausente reprova como NÃO VERIFICADO, nunca passa vazia.
 */
@DisplayName("Regua unica de traducao sem lore: sem_lore e sem_lore_fr, e nada parecido")
class ReguaUnicaSemLoreTest {

    @Test
    @DisplayName("os dois ids reservados sao sem lore; vizinhos com o mesmo prefixo e nulo nao sao")
    void reconheceSoOsIdsReservados() {
        assertTrue(ProvedorContexto.ehSemLore("sem_lore"));
        assertTrue(ProvedorContexto.ehSemLore("sem_lore_fr"));

        assertFalse(ProvedorContexto.ehSemLore("sem_lore_"), "prefixo nao basta");
        assertFalse(ProvedorContexto.ehSemLore("sem_lore_frx"), "prefixo nao basta");
        assertFalse(ProvedorContexto.ehSemLore("SEM_LORE"), "igualdade exata, sem caixa alternativa");
        assertFalse(ProvedorContexto.ehSemLore("macross_delta"));
        assertFalse(ProvedorContexto.ehSemLore(""));
        assertFalse(ProvedorContexto.ehSemLore(null));
    }

    /**
     * Catraca: a comparação literal com {@code ID_SEM_LORE} foi o que deixou a variante francesa
     * fora da separação. Só o próprio contrato pode citá-la numa igualdade.
     */
    @Test
    @DisplayName("catraca: nenhum codigo de producao compara ID_SEM_LORE literalmente fora do contrato")
    void nenhumaComparacaoLiteralForaDoContrato() throws IOException {
        Path fontes = Path.of("src", "main", "java");
        assertTrue(Files.isDirectory(fontes), "NAO VERIFICADO: arvore de fontes ausente em " + fontes.toAbsolutePath());
        Pattern literal = Pattern.compile("ID_SEM_LORE\\s*\\.\\s*equals|equals\\s*\\([^)]*ID_SEM_LORE\\b");
        assertTrue(literal.matcher("ProvedorContexto.ID_SEM_LORE.equals(x)").find(), "calibracao: o caso doente tem de casar");
        assertTrue(literal.matcher("x.equals(ProvedorContexto.ID_SEM_LORE)").find(), "calibracao: a forma invertida tem de casar");
        assertFalse(literal.matcher("ProvedorContexto.ehSemLore(x)").find(), "calibracao: o predicado nao pode casar");

        List<String> violacoes = new ArrayList<>();
        int lidos = 0;
        try (Stream<Path> arquivos = Files.walk(fontes)) {
            for (Path p : arquivos.filter(a -> a.toString().endsWith(".java")).toList()) {
                lidos++;
                if (p.getFileName().toString().equals("ProvedorContexto.java")) {
                    continue;
                }
                String texto = Files.readString(p, StandardCharsets.UTF_8);
                if (literal.matcher(texto).find()) {
                    violacoes.add(fontes.relativize(p).toString());
                }
            }
        }
        assertTrue(lidos > 100, "NAO VERIFICADO: so " + lidos + " arquivos .java lidos");
        assertEquals(List.of(), violacoes, "use ProvedorContexto.ehSemLore(id) em vez da comparacao literal");
    }
}

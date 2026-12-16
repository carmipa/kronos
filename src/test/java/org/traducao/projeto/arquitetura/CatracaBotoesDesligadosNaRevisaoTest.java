package org.traducao.projeto.arquitetura;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * PROPÓSITO DE NEGÓCIO: na Revisão de Legendas, clicar de novo enquanto a passada roda punha outra na fila, que
 * regravava as mesmas legendas depois. Os botões que começam uma passada ficam desligados até ela terminar, e a
 * dica diz por quê.
 *
 * <p>INVARIANTES DO DOMÍNIO: vale para todo botão da caixa de operações da tela; a passada que falha também os
 * religa; a trava que espera a escolha da obra não os religa no meio.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: diz o que falta. É uma leitura dos arquivos da tela: o comportamento no
 * navegador não é exercitado aqui. Tela sem botão nenhum reprova, em vez de passar por falta do que olhar.
 */
class CatracaBotoesDesligadosNaRevisaoTest {

    private static final Path ESTATICOS = Path.of("src", "main", "resources", "static");
    private static final Pattern PAINEL = Pattern.compile(
        "<div class=\"panel\" id=\"panel-revisao\">.*?(?=<div class=\"panel\"|\\z)", Pattern.DOTALL);
    private static final Pattern BOTAO_DE_OPERACAO = Pattern.compile(
        "<li class=\"op-linha\">.*?<button[^>]*?\\bid=\"([^\"]+)\"", Pattern.DOTALL);
    private static final Pattern ENVIO = Pattern.compile("async function enviarRevisao\\([^)]*\\) \\{\\s*const religar = desligarPassadas\\(\\);"
        + "\\s*try \\{.*?} finally \\{\\s*religar\\(\\);", Pattern.DOTALL);

    private static String tela;
    private static String revisao;
    private static String trava;

    /**
     * PROPÓSITO DE NEGÓCIO: lê a tela, o script dela e a trava da obra.
     * <p>INVARIANTES DO DOMÍNIO: o fim de linha do arquivo não entra na comparação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ausente reprova.
     */
    @BeforeAll
    static void lerATela() throws IOException {
        Matcher painel = PAINEL.matcher(ler("index.html"));
        tela = painel.find() ? painel.group() : "";
        revisao = ler("revisao/revisao.js");
        trava = ler("js/travaLore.js");
    }

    @Test
    @DisplayName("os botões da Revisão de Legendas ficam desligados enquanto a passada roda")
    void botoesFicamDesligados() {
        assertFalse(botoes(tela).isEmpty(), "não verificado: nenhum botão de operação encontrado no painel da revisão");
        assertEquals(List.of(), faltas(tela, revisao, trava));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prova que a leitura enxerga cada peça que falta.
     * <p>INVARIANTES DO DOMÍNIO: um trecho estragado por vez, no arquivo de verdade.
     * <p>COMPORTAMENTO EM CASO DE FALHA: trecho que não existe mais, ou estrago que passa, reprova.
     */
    @ParameterizedTest(name = "[{index}] {3}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "revisao | const religar = desligarPassadas(); | const religar = () => {}; | o envio não desliga os botões",
        "revisao | } finally { religar(); } | religar(); | o envio não desliga os botões",
        "revisao | 'btn-revisao-submit' | 'btn-outro' | botão de fora: btn-revisao-submit",
        "revisao | botao.disabled = true; | | os botões não são desligados",
        "revisao | botao.dataset.tooltip = MOTIVO_DESLIGADO; | | a dica não diz por que o botão está desligado",
        "trava | el.dataset.emAndamento | el.dataset.outra | a trava da obra religa os botões no meio da passada",
        "revisao | botao.dataset.emAndamento = 'true'; | | a trava da obra religa os botões no meio da passada"})
    @DisplayName("cada peça que falta é apontada")
    void cadaPecaQueFaltaEApontada(String arquivo, String trecho, String estrago, String falta) {
        String original = "trava".equals(arquivo) ? trava : revisao;
        String espacos = Pattern.quote(trecho).replace(" ", "\\E\\s+\\Q");
        String estragado = Pattern.compile(espacos).matcher(original)
            .replaceFirst(Matcher.quoteReplacement(estrago == null ? "" : estrago));
        assertNotEquals(original, estragado, "o trecho não existe mais: " + trecho);

        List<String> achadas = "trava".equals(arquivo) ? faltas(tela, revisao, estragado) : faltas(tela, estragado, trava);

        assertEquals(List.of(falta), achadas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que falta para os botões ficarem desligados durante a passada.
     * <p>INVARIANTES DO DOMÍNIO: compara o texto dos arquivos; a ordem das faltas é fixa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada falta devolve lista vazia.
     */
    private static List<String> faltas(String tela, String revisao, String trava) {
        List<String> faltas = new ArrayList<>();
        if (!ENVIO.matcher(revisao).find()) {
            faltas.add("o envio não desliga os botões");
        }
        for (String botao : botoes(tela)) {
            if (!revisao.contains("const BOTOES_DE_PASSADA = [") || !lista(revisao).contains("'" + botao + "'")) {
                faltas.add("botão de fora: " + botao);
            }
        }
        if (!revisao.contains("botao.disabled = true;")) {
            faltas.add("os botões não são desligados");
        }
        if (!revisao.contains("botao.dataset.tooltip = MOTIVO_DESLIGADO;")) {
            faltas.add("a dica não diz por que o botão está desligado");
        }
        if (!trava.contains("el.disabled = !liberado || el.dataset.emAndamento === 'true'")
            || !revisao.contains("botao.dataset.emAndamento = 'true';")) {
            faltas.add("a trava da obra religa os botões no meio da passada");
        }
        return faltas;
    }

    /** Os ids da lista de botões do script. */
    private static String lista(String revisao) {
        int inicio = revisao.indexOf("const BOTOES_DE_PASSADA = [");
        return revisao.substring(inicio, revisao.indexOf(']', inicio));
    }

    /** Os botões da caixa de operações da tela. */
    private static List<String> botoes(String tela) {
        return BOTAO_DE_OPERACAO.matcher(tela).results().map(achado -> achado.group(1)).toList();
    }

    private static String ler(String caminho) throws IOException {
        return Files.readString(ESTATICOS.resolve(caminho)).replace("\r\n", "\n");
    }
}

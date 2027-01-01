package org.traducao.projeto.faixaUnica.application;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: o que se lê na tela de uma fala com comandos: as linhas limpas, e se aquilo é desenho ou texto
 * invisível.
 *
 * <p>INVARIANTES DO DOMÍNIO: nenhuma linha devolvida tem chave, barra invertida, quebra ou caractere invisível.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: comando malformado não lança; a chave sem par é descartada e o texto fica.
 *
 * @param linhas as linhas com texto, de cima para baixo
 * @param temDesenho se algum trecho é desenho em vez de letras
 * @param comandos todos os comandos da fala, na ordem
 * @param invisivel se nada do texto chega a aparecer
 */
record TextoDaFala(List<String> linhas, boolean temDesenho, String comandos, boolean invisivel) {

    private static final Pattern DESENHO = Pattern.compile("\\\\p(\\d+)");
    private static final Pattern TRANSPARENCIA = Pattern.compile("\\\\(alpha|[1-4]a)&?[Hh]?([0-9a-fA-F]+)");
    private static final Pattern PODE_APARECER = Pattern.compile("\\\\(?:t\\(|r|fad|(?:alpha|[1-4]a)\\s*(?=[\\\\}]))");
    private static final Pattern MARCA_DO_SRT = Pattern.compile("(?i)</?(?:i|b|u|s|font)(?:\\s[^<>]*)?>");
    private static final int LETRAS_DE_UMA_VERTICAL = 3;

    /**
     * PROPÓSITO DE NEGÓCIO: lê a fala como o reprodutor a leria.
     * <p>INVARIANTES DO DOMÍNIO: o que está entre chaves é comando ou comentário e não se lê; trecho em modo de desenho
     * também não.
     * <p>COMPORTAMENTO EM CASO DE FALHA: chave aberta e nunca fechada é tratada como texto, sem a chave.
     */
    static TextoDaFala de(String texto) {
        StringBuilder visivel = new StringBuilder();
        StringBuilder comandos = new StringBuilder();
        String antesDaPrimeiraLetra = null;
        boolean desenhando = false;
        boolean temDesenho = false;
        int i = 0;
        while (i < texto.length()) {
            int fim = texto.charAt(i) == '{' ? texto.indexOf('}', i) : -1;
            if (fim > 0) {
                String bloco = texto.substring(i + 1, fim);
                comandos.append(bloco).append('}');
                Matcher m = DESENHO.matcher(bloco);
                while (m.find()) {
                    desenhando = !m.group(1).matches("0+");
                    temDesenho |= desenhando;
                }
                i = fim + 1;
                continue;
            }
            char c = texto.charAt(i++);
            if (!desenhando) {
                if (antesDaPrimeiraLetra == null && Character.isLetterOrDigit(c)) {
                    antesDaPrimeiraLetra = comandos.toString();
                }
                visivel.append(c);
            }
        }
        return new TextoDaFala(emLinhas(visivel.toString()), temDesenho, comandos.toString(),
            antesDaPrimeiraLetra != null && escondido(antesDaPrimeiraLetra, comandos.toString()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto inteiro, com a marca de quebra entre as linhas.
     * <p>INVARIANTES DO DOMÍNIO: sem linhas, é vazio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    String texto() {
        return String.join("\\N", linhas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se sobra alguma coisa para ler.
     * <p>INVARIANTES DO DOMÍNIO: reticências e sinais sozinhos não são leitura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem linhas, devolve {@code false}.
     */
    boolean temLeitura() {
        return linhas.stream().anyMatch(l -> l.codePoints().anyMatch(Character::isLetterOrDigit));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas palavras há num texto limpo.
     * <p>INVARIANTES DO DOMÍNIO: palavra tem ao menos uma letra ou número; a quebra de linha separa palavras.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto vazio tem zero.
     */
    static long palavras(String limpo) {
        return Pattern.compile("\\s+").splitAsStream(limpo.replace("\\N", " "))
            .filter(p -> p.codePoints().anyMatch(Character::isLetterOrDigit)).count();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa o texto visível em linhas limpas.
     * <p>INVARIANTES DO DOMÍNIO: linhas vazias somem; três ou mais linhas de uma letra são uma palavra na vertical.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem texto, devolve lista vazia.
     */
    private static List<String> emLinhas(String visivel) {
        String s = MARCA_DO_SRT.matcher(visivel).replaceAll("").replace("\\h", " ").replace("\\n", "\n")
            .replace("\\N", "\n");
        List<String> linhas = new ArrayList<>();
        for (String bruta : s.split("\n")) {
            StringBuilder limpa = new StringBuilder();
            bruta.codePoints().filter(c -> c != '{' && c != '}' && c != '\\' && Character.getType(c) != Character.FORMAT)
                .map(c -> Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c) ? ' ' : c)
                .filter(c -> c != ' ' || (!limpa.isEmpty() && limpa.charAt(limpa.length() - 1) != ' '))
                .forEach(limpa::appendCodePoint);
            if (!limpa.toString().isBlank()) {
                linhas.add(limpa.toString().strip());
            }
        }
        boolean vertical = linhas.size() >= LETRAS_DE_UMA_VERTICAL
            && linhas.stream().allMatch(l -> l.codePointCount(0, l.length()) == 1 && Character.isLetter(l.codePointAt(0)));
        return vertical ? List.of(String.join("", linhas)) : List.copyOf(linhas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece o texto que o fansub deixou transparente do começo ao fim.
     * <p>INVARIANTES DO DOMÍNIO: qualquer comando que possa fazer o texto aparecer derruba a conclusão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida o texto é visível, e entra.
     */
    private static boolean escondido(String antesDaPrimeiraLetra, String todos) {
        if (PODE_APARECER.matcher(todos).find()) {
            return false;
        }
        boolean escondeuTudo = false;
        Matcher m = TRANSPARENCIA.matcher(antesDaPrimeiraLetra);
        while (m.find()) {
            escondeuTudo |= "alpha".equals(m.group(1));
        }
        Matcher tudo = TRANSPARENCIA.matcher(todos);
        while (tudo.find()) {
            if (!"FF".equalsIgnoreCase(tudo.group(2))) {
                return false;
            }
        }
        return escondeuTudo;
    }
}

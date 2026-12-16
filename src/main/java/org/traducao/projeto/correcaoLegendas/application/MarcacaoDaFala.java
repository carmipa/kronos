package org.traducao.projeto.correcaoLegendas.application;

import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: decide se a fala traduzida perdeu marcação da original (posição, cor, efeito)
 * e a devolve. Exigir a marcação idêntica desfazia trabalho das outras telas: o itálico que o programa
 * tira voltava, e o contorno que a Tradução de Karaokê põe na letra sumia.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>a comparação é entre as marcas que vêm antes do texto visível, sem o itálico e sem o recuo
 *       invisível, que o programa tira de propósito; espaço e ordem não contam;</li>
 *   <li>marca da original que falta na traduzida volta, a não ser que esteja no meio da fala: o
 *       português muda a ordem das palavras e leva a marca junto;</li>
 *   <li>marca a mais só fica em música, onde foi o programa que pôs. No diálogo ela é invenção do
 *       modelo e sai, tenha a original outra marca ou não;</li>
 *   <li>marca trocada não é marca a mais: a da original volta e a outra sai, também na música;</li>
 *   <li>o texto visível não muda, e aplicar de novo não muda mais nada.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; bloco sem fechamento conta como texto da fala.
 */
final class MarcacaoDaFala {

    /**
     * O nome da marca, sem o valor. Nome de fonte e de estilo vem colado no da marca. Ficam sem nome o marcador de
     * modelo de karaokê e o {@code \r}, que apagaria as marcas da original escritas antes dele.
     */
    private static final Pattern NOME = Pattern.compile("\\\\(fn|(?!r)[1-4]?[a-zA-Z]+)");

    /** Nomes diferentes do mesmo efeito: a linha só obedece a um deles. */
    private static final Map<String, String> MESMO_EFEITO = Map.of("c", "1c", "a", "an", "move", "pos", "fade", "fad",
        "iclip", "clip", "fr", "frz", "K", "k", "kf", "k", "ko", "k");

    private final RemovedorItalico italico = new RemovedorItalico();
    private final MascaradorTags mascarador = new MascaradorTags();

    /**
     * PROPÓSITO DE NEGÓCIO: a fala traduzida com a marcação que faltava, ou ela mesma quando não
     * falta nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: os da classe. O itálico da original só acompanha a marca que volta
     * quando a traduzida ainda o tem; comentário da traduzida fica onde estava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança.
     */
    String ajustar(String original, String traduzida, boolean musica) {
        Fala esperada = Fala.de(comparavel(original));
        Fala atual = Fala.de(comparavel(traduzida));
        List<String> faltam = semOs(esperada.marcas(), atual.marcas());
        boolean semInventada = musica || semOs(atual.marcas(), esperada.marcas()).isEmpty();
        if (semInventada && (faltam.isEmpty() || marcasDe(atual.resto()).containsAll(faltam))) {
            return traduzida;
        }
        Fala entregue = Fala.de(mascarador.removerEspacadorInvisivel(traduzida));
        Fala fonte = italico.temItalico(entregue.abertura())
            ? Fala.de(mascarador.removerEspacadorInvisivel(original)) : esperada;
        return fonte.abertura() + (musica ? aMais(esperada, atual, faltam) : "") + entregue.resto();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o bloco com as marcas que o programa pôs na letra, para a marca perdida voltar sem
     * levar embora o contorno e a fonte da Tradução de Karaokê.
     *
     * <p>INVARIANTES DO DOMÍNIO: a marca trocada fica de fora. Trocada é a que tem o nome de uma da original que
     * sumiu; quando a da original continua lá, a outra é a mais: a Tradução de Karaokê põe {@code \bord2} depois do
     * {@code \bord0} da letra. O bloco vem depois das marcas da original, porque vale a última.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca sem nome reconhecido não fica; nada a manter devolve vazio.
     */
    private static String aMais(Fala esperada, Fala atual, List<String> faltam) {
        Set<String> trocadas = faltam.stream().map(MarcacaoDaFala::efeitoDe).collect(Collectors.toSet());
        trocadas.add("");
        String ficam = semOs(atual.marcas(), esperada.marcas()).stream()
            .filter(marca -> !trocadas.contains(efeitoDe(marca))).collect(Collectors.joining());
        return ficam.isEmpty() ? "" : "{" + ficam + "}";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o efeito que a marca muda na tela, para saber se uma está no lugar da outra.
     * <p>INVARIANTES DO DOMÍNIO: nome inteiro, nunca o começo dele: {@code \b}, {@code \bord} e {@code \be} são
     * três efeitos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o que não tem nome devolve vazio.
     */
    private static String efeitoDe(String marca) {
        Matcher nome = NOME.matcher(marca);
        return nome.lookingAt() ? MESMO_EFEITO.getOrDefault(nome.group(1), nome.group(1)) : "";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala como os dois lados são comparados, sem o que o programa tira antes
     * de traduzir.
     * <p>INVARIANTES DO DOMÍNIO: as duas limpezas são as mesmas da tradução, na mesma ordem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem nada a tirar volta como veio.
     */
    private String comparavel(String fala) {
        return mascarador.removerEspacadorInvisivel(italico.remover(fala));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que está em {@code todas} e não tem par em {@code outras}.
     * <p>INVARIANTES DO DOMÍNIO: a marca repetida conta uma vez por ocorrência.
     * <p>COMPORTAMENTO EM CASO DE FALHA: listas vazias devolvem lista vazia.
     */
    private static List<String> semOs(List<String> todas, List<String> outras) {
        List<String> sobra = new ArrayList<>(todas);
        outras.forEach(sobra::remove);
        return sobra;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: todas as marcas de um trecho, uma por uma, para comparar sem depender de
     * como foram agrupadas em chaves.
     *
     * <p>INVARIANTES DO DOMÍNIO: só blocos de marcação contam; a barra dentro de parênteses faz parte
     * da marca de fora ({@code \t(0,100,\c&H00&)} é uma só). O marcador de repetição de karaokê
     * ({@code {=3}}, {@code {*\c}}) conta inteiro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: chave ou parêntese sem par encerra a leitura no fim do bloco.
     */
    private static List<String> marcasDe(String trecho) {
        List<String> marcas = new ArrayList<>();
        for (int abre = trecho.indexOf('{'); abre >= 0; abre = trecho.indexOf('{', abre + 1)) {
            int fecha = trecho.indexOf('}', abre);
            if (fecha < 0) {
                break;
            }
            if (!ehMarcacao(trecho, abre, fecha)) {
                continue;
            }
            if (trecho.charAt(abre + 1) != '\\') {
                marcas.add(trecho.substring(abre + 1, fecha).trim());
                continue;
            }
            int inicio = abre + 1;
            int parenteses = 0;
            for (int i = inicio + 1; i <= fecha; i++) {
                char c = trecho.charAt(i);
                parenteses += c == '(' ? 1 : c == ')' ? -1 : 0;
                if (i == fecha || (c == '\\' && parenteses <= 0)) {
                    marcas.add(trecho.substring(inicio, i).trim());
                    inicio = i;
                }
            }
        }
        return marcas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa o bloco de marcação do comentário da equipe ({@code {nota}}).
     * <p>INVARIANTES DO DOMÍNIO: marcação começa por barra, por {@code =} ou por {@code *} (os dois
     * últimos são marcadores de modelo de karaokê).
     * <p>COMPORTAMENTO EM CASO DE FALHA: bloco vazio não é marcação.
     */
    private static boolean ehMarcacao(String texto, int abre, int fecha) {
        return fecha > abre + 1 && "\\=*".indexOf(texto.charAt(abre + 1)) >= 0;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala separada em marcação de abertura e resto.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code abertura} junta os blocos de marcação que vêm antes do texto
     * visível, mesmo depois de um comentário; {@code resto} é a fala sem eles, com o comentário no
     * lugar dele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem marcação tem abertura vazia.
     */
    private record Fala(String abertura, String resto) {

        /**
         * PROPÓSITO DE NEGÓCIO: lê a fala até o primeiro caractere visível.
         * <p>INVARIANTES DO DOMÍNIO: nada do que é visível vai para a abertura.
         * <p>COMPORTAMENTO EM CASO DE FALHA: chave sem fechamento encerra a abertura ali.
         */
        static Fala de(String texto) {
            StringBuilder abertura = new StringBuilder();
            StringBuilder antes = new StringBuilder();
            int pos = 0;
            while (pos < texto.length()) {
                char c = texto.charAt(pos);
                int fecha = c == '{' ? texto.indexOf('}', pos) : -1;
                if (fecha < 0 && !Character.isWhitespace(c)) {
                    break;
                }
                int fim = fecha < 0 ? pos + 1 : fecha + 1;
                (fecha >= 0 && ehMarcacao(texto, pos, fecha) ? abertura : antes).append(texto, pos, fim);
                pos = fim;
            }
            return new Fala(abertura.toString(), (antes + texto.substring(pos)).stripLeading());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: as marcas da abertura, uma por uma.
         * <p>INVARIANTES DO DOMÍNIO: na ordem em que aparecem.
         * <p>COMPORTAMENTO EM CASO DE FALHA: abertura vazia devolve lista vazia.
         */
        List<String> marcas() {
            return marcasDe(abertura);
        }
    }
}

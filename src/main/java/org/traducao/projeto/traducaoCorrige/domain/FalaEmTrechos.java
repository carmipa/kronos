package org.traducao.projeto.traducaoCorrige.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: deixa a pessoa traduzir uma fala escrevendo só o que aparece na tela. Os comandos de formatação da
 * legenda ficam fora do campo e voltam sozinhos, no lugar em que estavam. Quando a cor, o tamanho ou o itálico muda no meio da
 * fala, cada parte vira um trecho, com o seu campo.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Tudo o que não é trecho volta como estava: comandos, espaço e quebra nas pontas, e a pontuação que ficou sozinha entre
 *       dois comandos.</li>
 *   <li>O texto da pessoa nunca vira comando: chave e barra invertida são recusadas. A quebra de linha dela vira a da
 *       legenda.</li>
 *   <li>Com mais de {@value #MAXIMO_DE_TRECHOS} trechos a fala é montada letra a letra, e não dá para escrever nela.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@link #de} não lança, e fala sem texto visível fica sem trecho; {@link #recompor} exige
 * textos já conferidos por {@link #problema}.
 */
public final class FalaEmTrechos {

    /** Nas falas sem tradução do acervo, as de uma frase têm até 3 trechos, e as montadas letra a letra, 9 ou mais. */
    static final int MAXIMO_DE_TRECHOS = 4;

    private static final Pattern COMANDO = Pattern.compile("\\{[^}]*\\}");
    private static final Pattern PONTAS = Pattern.compile("^((?:\\s|\\\\[Nnh])*)(.*?)((?:\\s|\\\\[Nnh])*)$", Pattern.DOTALL);

    private final List<String> partes = new ArrayList<>();
    private final List<Integer> ondeEstaoOsTrechos = new ArrayList<>();

    private FalaEmTrechos() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa a fala em trechos e no que fica em volta deles.
     * <p>INVARIANTES DO DOMÍNIO: é trecho a parte que tem letra ou número; juntar as partes devolve a fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo vale como vazio; não lança.
     */
    public static FalaEmTrechos de(String texto) {
        FalaEmTrechos fala = new FalaEmTrechos();
        String inteiro = texto == null ? "" : texto;
        Matcher comando = COMANDO.matcher(inteiro);
        int fim = 0;
        while (comando.find()) {
            fala.juntar(inteiro.substring(fim, comando.start()));
            fala.partes.add(comando.group());
            fim = comando.end();
        }
        fala.juntar(inteiro.substring(fim));
        return fala;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acrescenta o texto que está entre dois comandos.
     * <p>INVARIANTES DO DOMÍNIO: espaço e quebra das pontas ficam fora do trecho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private void juntar(String texto) {
        if (legivel(texto).codePoints().noneMatch(Character::isLetterOrDigit)) {
            partes.add(texto);
            return;
        }
        Matcher pontas = PONTAS.matcher(texto);
        pontas.matches();
        partes.add(pontas.group(1));
        ondeEstaoOsTrechos.add(partes.size());
        partes.add(pontas.group(2));
        partes.add(pontas.group(3));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a pessoa lê em cada trecho.
     * <p>INVARIANTES DO DOMÍNIO: na ordem da fala, sem comando; a quebra da legenda é uma quebra de linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala sem texto visível devolve lista vazia.
     */
    public List<String> trechos() {
        return ondeEstaoOsTrechos.stream().map(onde -> legivel(partes.get(onde))).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se dá para escrever esta fala na tela.
     * <p>INVARIANTES DO DOMÍNIO: de um a {@value #MAXIMO_DE_TRECHOS} trechos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public boolean daParaEscrever() {
        return !ondeEstaoOsTrechos.isEmpty() && ondeEstaoOsTrechos.size() <= MAXIMO_DE_TRECHOS;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz à pessoa o que falta para o texto dela poder ser guardado.
     * <p>INVARIANTES DO DOMÍNIO: um texto por trecho, todos preenchidos e sem comando, e ao menos um diferente do inglês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve a frase para a tela; vazio quando o texto serve. Não lança.
     */
    public Optional<String> problema(List<String> novos) {
        if (!daParaEscrever()) {
            return Optional.of("Texto montado letra a letra: não dá para escrever aqui.");
        }
        int trechos = ondeEstaoOsTrechos.size();
        if (novos == null || novos.size() != trechos) {
            return Optional.of("A fala tem " + trechos + " trecho(s), e vieram " + (novos == null ? 0 : novos.size()) + ".");
        }
        for (int i = 0; i < trechos; i++) {
            if (novos.get(i) == null || novos.get(i).isBlank()) {
                return Optional.of(trechos == 1 ? "Faltou escrever a tradução." : "Faltou traduzir o trecho " + (i + 1) + ".");
            }
            if (novos.get(i).matches("(?s).*[{}\\\\].*")) {
                return Optional.of("A tradução não pode ter chaves nem barra invertida.");
            }
        }
        return novos.stream().map(FalaEmTrechos::daLegenda).toList().equals(trechos().stream().map(FalaEmTrechos::daLegenda).toList())
            ? Optional.of("Está igual ao inglês. Se é isso mesmo, marque Manter em inglês.") : Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala pronta para o cache, com o texto da pessoa dentro da formatação de antes.
     * <p>INVARIANTES DO DOMÍNIO: só os trechos mudam; linha vazia e espaço na ponta da linha não vão para a legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: número errado de textos lança {@link IndexOutOfBoundsException}.
     */
    public String recompor(List<String> novos) {
        List<String> prontas = new ArrayList<>(partes);
        for (int i = 0; i < ondeEstaoOsTrechos.size(); i++) {
            prontas.set(ondeEstaoOsTrechos.get(i), daLegenda(novos.get(i)));
        }
        return String.join("", prontas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala como aparece na tela do vídeo, para a pessoa ler.
     * <p>INVARIANTES DO DOMÍNIO: sem comando; a quebra da legenda é uma quebra de linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo vira vazio; não lança.
     */
    public static String visivel(String texto) {
        return texto == null ? "" : legivel(COMANDO.matcher(texto).replaceAll("")).strip();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca as quebras da legenda pelo que a pessoa vê.
     * <p>INVARIANTES DO DOMÍNIO: só a quebra forçada vira linha nova; a suave e o espaço fixo viram espaço.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String legivel(String texto) {
        return texto.replace("\\N", "\n").replace("\\n", " ").replace("\\h", " ");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto da pessoa com as linhas escritas como a legenda as escreve.
     * <p>INVARIANTES DO DOMÍNIO: sem linha vazia e sem espaço na ponta de cada linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só espaços devolve vazio; não lança.
     */
    private static String daLegenda(String escrito) {
        return escrito.lines().map(String::strip).filter(linha -> !linha.isEmpty()).collect(Collectors.joining("\\N"));
    }
}

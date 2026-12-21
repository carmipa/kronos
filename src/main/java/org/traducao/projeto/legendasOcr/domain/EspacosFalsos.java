package org.traducao.projeto.legendasOcr.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: acha o espaço que o OCR inventou porque a letra tem folga dos lados, como em
 * "OX-1 1", "code 41 !" e "WI LL".
 *
 * <p>INVARIANTES DO DOMÍNIO: quem decide é a largura medida no desenho, comparada com a dos outros
 * espaços do mesmo arquivo que vêm depois da mesma letra. Limite único não serve: a folga do "1" é tão
 * larga quanto um espaço comum. Juntar letra com letra é só proposta, porque "of you" também é
 * apertado; quem chama confere se o resultado é palavra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: leitura sem as larguras volta com o texto igual.
 */
public final class EspacosFalsos {

    /** Medido em duas fontes: o espaço falso entre números vai até 0,65 do comum, e o de verdade passa de 0,8. */
    private static final double DE_NUMERO = 0.70;
    /** O falso entre letras vai até 0,59; acima disso começam os pares apertados, como "On your". */
    private static final double DE_LETRA = 0.60;
    /** Com menos exemplos que isto depois da mesma letra, vale o espaço comum do arquivo inteiro. */
    private static final int EXEMPLOS = 3;
    private static final char QUALQUER = 0;
    private static final String PONTUACAO = ",.!?;:";

    private final Map<Character, Double> comum = new HashMap<>();

    public EspacosFalsos(Collection<TextoLido> lidos) {
        Map<Character, List<Double>> larguras = new HashMap<>();
        for (TextoLido lido : lidos) {
            String texto = lido.texto();
            int k = 0;
            for (int p : espacos(lido)) {
                double largura = lido.folgas().get(k++);
                if (!deNumero(texto, p)) {
                    larguras.computeIfAbsent(texto.charAt(p - 1), letra -> new ArrayList<>()).add(largura);
                    larguras.computeIfAbsent(QUALQUER, letra -> new ArrayList<>()).add(largura);
                }
            }
        }
        larguras.forEach((letra, medidas) -> {
            if (medidas.size() >= EXEMPLOS) {
                comum.put(letra, medidas.stream().sorted().toList().get(medidas.size() / 2));
            }
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto sem o espaço falso dentro de número e antes de pontuação.
     *
     * <p>INVARIANTES DO DOMÍNIO: a medida prova sozinha; não depende de dicionário.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public String semFolga(TextoLido lido) {
        return juntar(lido, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo de {@link #semFolga}, com as letras separadas também juntas.
     *
     * <p>INVARIANTES DO DOMÍNIO: é proposta; só vale se cada palavra nova existir.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public String comLetrasJuntas(TextoLido lido) {
        return juntar(lido, true);
    }

    private String juntar(TextoLido lido, boolean letras) {
        StringBuilder texto = new StringBuilder(lido.texto());
        List<Integer> espacos = espacos(lido);
        for (int k = espacos.size() - 1; k >= 0; k--) {
            int p = espacos.get(k);
            char antes = lido.texto().charAt(p - 1);
            boolean deNumero = deNumero(lido.texto(), p);
            boolean deLetra = letras && Character.isLetter(antes) && Character.isLetter(lido.texto().charAt(p + 1));
            // Muito disco põe dois espaços depois do ponto, e a medida de depois do ponto não serve aqui.
            boolean pelaLetra = deLetra || Character.isDigit(antes);
            Double esperada = comum.getOrDefault(pelaLetra ? antes : QUALQUER, comum.get(QUALQUER));
            if ((deNumero || deLetra) && esperada != null
                && lido.folgas().get(k) <= (deNumero ? DE_NUMERO : DE_LETRA) * esperada) {
                texto.deleteCharAt(p);
            }
        }
        return texto.toString();
    }

    private static boolean deNumero(String texto, int p) {
        char depois = texto.charAt(p + 1);
        return Character.isDigit(texto.charAt(p - 1)) && Character.isDigit(depois) || PONTUACAO.indexOf(depois) >= 0;
    }

    /** Onde ficam os espaços do texto; vazio se a leitura não trouxe a largura de cada um. */
    private static List<Integer> espacos(TextoLido lido) {
        String texto = lido.texto();
        List<Integer> espacos = new ArrayList<>();
        for (int p = texto.indexOf(' '); p >= 0; p = texto.indexOf(' ', p + 1)) {
            espacos.add(p);
        }
        boolean medidos = espacos.size() == lido.folgas().size() && !texto.startsWith(" ") && !texto.endsWith(" ");
        return medidos ? espacos : List.of();
    }
}

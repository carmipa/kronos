package org.traducao.projeto.novels.infrastructure.txt;

import org.traducao.projeto.novels.domain.Amostra;
import org.traducao.projeto.novels.domain.DivisorDeCapitulos;
import org.traducao.projeto.novels.domain.Leitura;
import org.traducao.projeto.novels.domain.LivroLido;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.Paragrafo;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: lê uma novel em texto puro, em UTF-8 ou Shift_JIS, com a furigana no formato que os textos
 * japoneses usam ({@code 漢字《かんじ》}).
 *
 * <p>INVARIANTES DO DOMÍNIO: cada linha com texto é um parágrafo. Letra ilegível nunca passa calada: na dúvida, a
 * pessoa vê uma amostra de cada codificação e decide. As anotações de diagramação {@code ［＃…］} saem e são contadas; a
 * que descreve uma letra rara, com {@code ※} antes, fica. A explicação dos símbolos que os textos da Aozora Bunko trazem
 * no começo também sai, com aviso: ela fala do arquivo, e não da história.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo vazio, grande demais ou que não abre lança {@link NovelException}.
 */
public final class LeitorTxt {

    static final long LIMITE_DE_BYTES = 20L * 1024 * 1024;
    private static final int LETRAS_DA_AMOSTRA = 300;
    private static final char ILEGIVEL = '\uFFFD';
    /** O Shift_JIS do Windows, que tem os símbolos que os textos japoneses de fato usam. */
    private static final Charset SHIFT_JIS = Charset.forName("windows-31j");
    private static final String NOME_SHIFT_JIS = "Shift_JIS";
    private static final String NOME_UTF_8 = "UTF-8";

    private static final Pattern ANOTACAO = Pattern.compile("(?<!※)［＃[^］\\n]*］");
    private static final Pattern LEGENDA_DE_SIMBOLOS = Pattern.compile(
        "(?m)^-{10,}[ \\t]*\\R【テキスト中に現れる記号について】[\\s\\S]*?^-{10,}[ \\t]*$");
    private static final Pattern FIM_DE_LINHA_COMPLETA = Pattern.compile(".*[。．.！？!?」』）)】》…―—～〜*＊◇◆○●☆★]");

    private LeitorTxt() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: abre o arquivo e devolve o livro, ou as amostras quando a codificação é duvidosa.
     * <p>INVARIANTES DO DOMÍNIO: com a codificação escolhida pela pessoa, a leitura sempre anda, e as letras ilegíveis
     * viram aviso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link NovelException} com o motivo.
     */
    public static Leitura ler(Path arquivo, String codificacao) {
        byte[] bytes;
        try {
            if (Files.size(arquivo) > LIMITE_DE_BYTES) {
                throw new NovelException("O arquivo passa de 20 MB, muito mais que um livro. Confira se é o arquivo certo.");
            }
            bytes = Files.readAllBytes(arquivo);
        } catch (IOException e) {
            throw new NovelException("Não foi possível ler o arquivo. Feche o programa que está com ele aberto e tente de novo.", e);
        }
        return interpretar(bytes, codificacao, tituloDoArquivo(arquivo));
    }

    static Leitura interpretar(byte[] bytes, String codificacao, String titulo) {
        if (comeca(bytes, 0xFF, 0xFE) || comeca(bytes, 0xFE, 0xFF)) {
            throw new NovelException("O arquivo está em UTF-16. Abra no Bloco de Notas, use Salvar como e escolha UTF-8.");
        }
        if (codificacao != null && !codificacao.isBlank()) {
            return Leitura.de(montar(decodificar(bytes, codificacao), codificacao, titulo));
        }
        String utf8 = decodificarSemErro(bytes, StandardCharsets.UTF_8);
        if (utf8 != null) {
            return Leitura.de(montar(utf8, NOME_UTF_8, titulo));
        }
        String shiftJis = decodificarSemErro(bytes, SHIFT_JIS);
        if (shiftJis != null && pareceJapones(shiftJis)) {
            return Leitura.de(montar(shiftJis, NOME_SHIFT_JIS, titulo));
        }
        return Leitura.emDuvida(List.of(amostra(bytes, NOME_UTF_8), amostra(bytes, NOME_SHIFT_JIS)));
    }

    private static LivroLido montar(String texto, String codificacao, String titulo) {
        List<String> avisos = new ArrayList<>();
        long ilegiveis = texto.chars().filter(letra -> letra == ILEGIVEL).count();
        if (ilegiveis > 0) {
            avisos.add(ilegiveis + (ilegiveis == 1 ? " letra não pôde ser lida e saiu" : " letras não puderam ser lidas e saíram")
                + " como " + ILEGIVEL + ".");
        }
        // Antes das marcas: a explicação traz exemplos delas, que não são marcas do livro.
        Matcher legenda = LEGENDA_DE_SIMBOLOS.matcher(texto);
        if (legenda.find()) {
            texto = legenda.replaceFirst("");
            avisos.add("A explicação dos símbolos, no começo do arquivo, saiu do texto.");
        }
        Matcher anotacoes = ANOTACAO.matcher(texto);
        long quantasAnotacoes = anotacoes.results().count();
        if (quantasAnotacoes > 0) {
            avisos.add(quantasAnotacoes + (quantasAnotacoes == 1 ? " marca de diagramação saiu" : " marcas de diagramação saíram")
                + " do texto.");
            texto = anotacoes.reset().replaceAll("");
        }
        List<Paragrafo> paragrafos = paragrafos(texto);
        if (paragrafos.isEmpty()) {
            throw new NovelException("O arquivo não tem texto.");
        }
        if (paragrafos.stream().noneMatch(paragrafo -> temKana(paragrafo.texto()))) {
            avisos.add("Nenhum texto em japonês foi encontrado. Confira se é o arquivo certo.");
        } else if (parecemLinhasCortadas(paragrafos)) {
            avisos.add("Muitas linhas param no meio da frase. O arquivo parece ter quebra de linha dentro do parágrafo, e "
                + "cada linha viraria um parágrafo.");
        }
        return new LivroLido(titulo, codificacao, paragrafos, DivisorDeCapitulos.dividir(paragrafos), avisos);
    }

    /**
     * Há textos com uma linha em branco entre todos os parágrafos. Neles a mudança de cena é a pausa MAIOR que a de
     * sempre, e por isso a menor distância do arquivo é o normal, e não o zero.
     */
    private static List<Paragrafo> paragrafos(String texto) {
        List<String> textos = new ArrayList<>();
        List<Integer> vaziasAntes = new ArrayList<>();
        int vazias = 0;
        for (String linha : texto.split("\\R", -1)) {
            String limpa = linha.strip();
            if (limpa.isEmpty()) {
                vazias++;
                continue;
            }
            textos.add(limpa);
            vaziasAntes.add(vazias);
            vazias = 0;
        }
        int normal = vaziasAntes.stream().skip(1).mapToInt(Integer::intValue).min().orElse(0);
        List<Paragrafo> paragrafos = new ArrayList<>(textos.size());
        for (int i = 0; i < textos.size(); i++) {
            paragrafos.add(new Paragrafo(textos.get(i), i > 0 && vaziasAntes.get(i) > normal));
        }
        return paragrafos;
    }

    private static boolean parecemLinhasCortadas(List<Paragrafo> paragrafos) {
        long abertas = paragrafos.stream().map(Paragrafo::texto).filter(texto -> texto.length() >= 15)
            .filter(texto -> !FIM_DE_LINHA_COMPLETA.matcher(texto).matches()).count();
        return paragrafos.size() >= 20 && abertas * 2 > paragrafos.size();
    }

    private static Amostra amostra(byte[] bytes, String codificacao) {
        String texto = decodificar(bytes, codificacao);
        int ilegiveis = (int) texto.chars().filter(letra -> letra == ILEGIVEL).count();
        // Do meio do arquivo: o começo costuma ser só título em letra comum, igual nas duas codificações.
        int inicio = Math.max(0, texto.length() / 2 - LETRAS_DA_AMOSTRA / 2);
        String pedaco = texto.substring(inicio, Math.min(texto.length(), inicio + LETRAS_DA_AMOSTRA)).strip();
        return new Amostra(codificacao, pedaco, ilegiveis);
    }

    private static String decodificar(byte[] bytes, String codificacao) {
        Charset conjunto = switch (codificacao) {
            case NOME_UTF_8 -> StandardCharsets.UTF_8;
            case NOME_SHIFT_JIS -> SHIFT_JIS;
            default -> throw new NovelException("Escolha UTF-8 ou Shift_JIS.");
        };
        return semMarcaInicial(new String(bytes, conjunto));
    }

    private static String decodificarSemErro(byte[] bytes, Charset conjunto) {
        try {
            return semMarcaInicial(conjunto.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString());
        } catch (CharacterCodingException _) {
            return null;
        }
    }

    /** Outro texto lido como Shift_JIS vira katakana de meia largura e quase nenhum hiragana. */
    private static boolean pareceJapones(String texto) {
        long hiragana = texto.chars().filter(letra -> letra >= 0x3041 && letra <= 0x309F).count();
        long meiaLargura = texto.chars().filter(letra -> letra >= 0xFF61 && letra <= 0xFF9F).count();
        return hiragana > 0 && meiaLargura * 5 < hiragana;
    }

    private static boolean temKana(String texto) {
        return texto.chars().anyMatch(letra -> letra >= 0x3041 && letra <= 0x30FF);
    }

    private static String semMarcaInicial(String texto) {
        return texto.startsWith("\uFEFF") ? texto.substring(1) : texto;
    }

    private static boolean comeca(byte[] bytes, int primeiro, int segundo) {
        return bytes.length >= 2 && (bytes[0] & 0xFF) == primeiro && (bytes[1] & 0xFF) == segundo;
    }

    private static String tituloDoArquivo(Path arquivo) {
        return arquivo.getFileName().toString().replaceFirst("\\.[^.]*$", "");
    }
}

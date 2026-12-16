package org.traducao.projeto.cachetraducao.infrastructure;

import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;

/**
 * PROPÓSITO DE NEGÓCIO: o que está escrito no registro da última publicação de uma legenda. O registro diz o que o
 * programa tinha gerado, e é por ele que a Tradução Local e a Revisão de Legendas sabem o que uma pessoa corrigiu. As
 * duas leem e gravam por aqui: com uma leitura em cada tela, uma deixaria de entender o que a outra gravou.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Ao lado do registro pode haver um arquivo com o texto antigo das falas em conflito, isto é, mudadas na legenda e
 *       também no cache: uma linha por fala, com o índice dela, uma tabulação e o texto. Ele só existe enquanto houver
 *       conflito.</li>
 *   <li>Acertar o texto de uma fala não muda mais nada no registro: nem tempo, nem estilo, nem as outras falas, nem a
 *       data do arquivo. A Tradução Local compara essa data com a do registro da parcial para saber qual das duas foi
 *       publicada por último. O registro que nasce do de outra pasta, ou do de outro cache, fica só
 *       {@link RegistrosDaPublicacao#DEPOIS_DO_ORIGINAL} mais novo que ele, para não perder o lugar para o de origem.</li>
 *   <li>Não escolhe registro nem decide quem mudou a fala; só lê e grava.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * A leitura não lança: devolve o que deu para ler e a causa. A gravação lança {@link IOException} e deixa o registro que
 * havia.
 */
public final class TextosDoRegistro {

    /** Grava a data num arquivo; separado para o teste ver a ordem e simular o disco que não aceita. */
    @FunctionalInterface
    interface GravadorDeData {
        void gravar(Path arquivo, FileTime data) throws IOException;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a classe só tem funções de leitura e gravação; não há o que guardar entre uma e outra.
     * <p>INVARIANTES DO DOMÍNIO: ninguém a instancia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private TextosDoRegistro() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto que cada fala em conflito tinha antes de mudar dos dois lados.
     *
     * <p>INVARIANTES DO DOMÍNIO: as chaves são os índices das falas no registro. {@code falha} é nula quando tudo foi
     * lido, e traz a causa, numa linha só, quando o arquivo não abriu ou está estragado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: com {@code falha}, os textos são só os que deram para ler.
     */
    public record TextosDeAntes(Map<Integer, String> textos, String falha) {}

    /**
     * PROPÓSITO DE NEGÓCIO: onde fica o texto antigo das falas em conflito deste registro.
     * <p>INVARIANTES DO DOMÍNIO: ao lado dele, com o nome dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; o arquivo pode não existir.
     */
    public static Path conflitosDe(Path registro) {
        return registro.resolveSibling(registro.getFileName() + ".conflitos");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê o texto antigo das falas que ficaram em conflito.
     * <p>INVARIANTES DO DOMÍNIO: sem o arquivo não há conflito, e isso não é falha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; ver {@link TextosDeAntes}.
     */
    public static TextosDeAntes textosDeAntes(Path registro) {
        Map<Integer, String> textos = new HashMap<>();
        Path conflitos = conflitosDe(registro);
        if (!Files.isRegularFile(conflitos)) {
            return new TextosDeAntes(textos, null);
        }
        try {
            for (String linha : Files.readAllLines(conflitos)) {
                String[] partes = linha.split("\t", 2);
                textos.put(Integer.valueOf(partes[0]), partes[1]);
            }
            return new TextosDeAntes(textos, null);
        } catch (RuntimeException | IOException naoDeu) {
            return new TextosDeAntes(textos, TextoEmUmaLinha.semControles(String.valueOf(naoDeu.getMessage())));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o texto antigo das falas em conflito, para a próxima publicação ver o conflito de novo.
     *
     * <p>INVARIANTES DO DOMÍNIO: substitui tudo o que havia; sem conflito, o arquivo sai.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException}, e fica o arquivo de antes.
     */
    public static void guardarTextosDeAntes(Path registro, Map<Integer, String> textos) throws IOException {
        Path conflitos = conflitosDe(registro);
        if (textos.isEmpty()) {
            Files.deleteIfExists(conflitos);
            return;
        }
        List<String> linhas = new TreeMap<>(textos).entrySet().stream()
            .map(fala -> fala.getKey() + "\t" + fala.getValue()).toList();
        Path pronto = Files.createTempFile(conflitos.toAbsolutePath().getParent(), "conflitos", ".gerando.tmp");
        try {
            Files.write(pronto, linhas);
            ArquivoAtomicoUtil.substituirAtomico(pronto, conflitos);
        } finally {
            Files.deleteIfExists(pronto);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe no registro o texto das falas que a legenda e o cache já têm iguais. Sem isso, a próxima
     * correção do cache parece um conflito com a legenda e não chega.
     *
     * <p>INVARIANTES DO DOMÍNIO: os da classe. A data antiga já está no arquivo novo quando ele toma o lugar do outro: se
     * fosse acertada depois, uma queda no meio deixaria a final parecendo mais nova que a parcial, e a correção feita na
     * parcial se perderia sem aviso. Registro que mudou desde a leitura não é trocado: outra publicação o gravou, e o dela
     * é o certo. A fala acertada deixa de estar em conflito; as outras que estavam continuam.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: data que não grava, registro que mudou ou disco que falha lançam
     * {@link IOException} com o registro que havia no lugar. O pior que sobra é o aviso de um conflito que não existe.
     *
     * @param lido o registro de onde veio {@code documento}
     * @param dataDoLido a data dele na hora da leitura
     * @param documento o conteúdo dele
     * @param registro onde gravar: o endereço da pasta da legenda, que pode não ser {@code lido}
     * @param textos o texto novo de cada fala, pelo índice
     * @param escrever grava a legenda no caminho dado
     */
    public static void acertar(Path lido, FileTime dataDoLido, DocumentoLegenda documento, Path registro,
            Map<Integer, String> textos, BiConsumer<Path, DocumentoLegenda> escrever) throws IOException {
        acertar(lido, dataDoLido, documento, registro, textos, escrever, Files::setLastModifiedTime);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo, com quem grava a data dito por quem chama.
     * <p>INVARIANTES DO DOMÍNIO: os do outro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o do outro.
     */
    static void acertar(Path lido, FileTime dataDoLido, DocumentoLegenda documento, Path registro,
            Map<Integer, String> textos, BiConsumer<Path, DocumentoLegenda> escrever, GravadorDeData datar)
            throws IOException {
        TextosDeAntes antes = textosDeAntes(lido);
        if (antes.falha() != null) {
            throw new IOException("não consegui ler " + conflitosDe(lido) + ": " + antes.falha());
        }
        Map<Integer, String> aindaEmConflito = new HashMap<>(antes.textos());
        aindaEmConflito.keySet().removeAll(textos.keySet());
        DocumentoLegenda acertado = new DocumentoLegenda(documento.cabecalho(), documento.eventos().stream()
            .map(evento -> textos.containsKey(evento.indice()) ? evento.comTexto(textos.get(evento.indice())) : evento)
            .toList(), documento.quebraDeLinha(), documento.comBom());
        Files.createDirectories(registro.toAbsolutePath().getParent());
        Path pronto = Files.createTempFile(registro.toAbsolutePath().getParent(), "registro", ".gerando.tmp");
        try {
            FileTime data = registro.equals(lido) ? dataDoLido
                : FileTime.from(dataDoLido.toInstant().plus(RegistrosDaPublicacao.DEPOIS_DO_ORIGINAL));
            escrever.accept(pronto, acertado);
            datar.gravar(pronto, data);
            if (!Files.getLastModifiedTime(pronto).equals(data)) {
                throw new IOException("o disco não manteve a data do registro");
            }
            conferirQueNaoMudou(lido, dataDoLido);
            guardarTextosDeAntes(registro, aindaEmConflito);
            ArquivoAtomicoUtil.substituirAtomico(pronto, registro, () -> conferirQueNaoMudou(lido, dataDoLido));
        } finally {
            Files.deleteIfExists(pronto);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: garante que nenhuma publicação gravou o registro depois que a revisão o leu.
     * <p>INVARIANTES DO DOMÍNIO: compara a data, que toda publicação muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro mudado ou que sumiu lança {@link IOException}.
     */
    private static void conferirQueNaoMudou(Path lido, FileTime dataDoLido) throws IOException {
        if (!Files.getLastModifiedTime(lido).equals(dataDoLido)) {
            throw new IOException("o registro foi gravado por outra publicação durante a revisão");
        }
    }
}

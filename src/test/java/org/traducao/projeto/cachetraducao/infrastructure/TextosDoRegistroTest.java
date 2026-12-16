package org.traducao.projeto.cachetraducao.infrastructure;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que acertar o registro da última publicação muda só o texto das falas pedidas, com a data de
 * antes, e que nenhuma falha no meio deixa o registro pela metade.
 *
 * <p>INVARIANTES DO DOMÍNIO: o registro do teste tem duas falas, com tempos e estilos diferentes, e a segunda está em
 * conflito. Tudo fica em pasta temporária.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: texto, tempo, estilo, data ou arquivo de conflitos diferente do esperado reprova.
 */
class TextosDoRegistroTest {

    private static final FileTime DATA = FileTime.from(Instant.parse("2026-01-02T03:04:05Z"));

    private static final DocumentoLegenda DOCUMENTO = new DocumentoLegenda("[Events]", List.of(
        new EventoLegenda(0, "Dialogue", "Default", "0,0:00:01.00,0:00:02.00,Default,,0,0,0,,", "Bom dia, meu amigo."),
        new EventoLegenda(1, "Dialogue", "Placa", "0,0:00:03.00,0:00:04.00,Placa,,0,0,0,,", "Até logo.")), "\n", false);

    @TempDir
    Path pasta;

    private Path registro;

    /**
     * PROPÓSITO DE NEGÓCIO: um registro já publicado, com a segunda fala em conflito.
     * <p>INVARIANTES DO DOMÍNIO: a data é antiga, para a troca aparecer.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco reprova.
     */
    @BeforeEach
    void publicar() throws IOException {
        registro = Files.createDirectories(pasta.resolve("a1b2")).resolve("ep_PT-BR.ass");
        escrever(registro, DOCUMENTO);
        Files.setLastModifiedTime(registro, DATA);
        TextosDoRegistro.guardarTextosDeAntes(registro, Map.of(1, "Até mais."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto antigo da fala em conflito volta inteiro, e sem conflito o arquivo sai.
     * <p>INVARIANTES DO DOMÍNIO: a tabulação dentro do texto é do texto: só a primeira separa o índice.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto cortado ou arquivo que fica reprova.
     */
    @Test
    @DisplayName("o texto antigo das falas em conflito volta como foi guardado")
    void guardaELeOTextoAntigo() throws IOException {
        Map<Integer, String> textos = Map.of(3, "Olá,\\Nvocê.", 12, "com\ttabulação");
        TextosDoRegistro.guardarTextosDeAntes(registro, textos);
        assertEquals(new TextosDoRegistro.TextosDeAntes(textos, null), TextosDoRegistro.textosDeAntes(registro));

        TextosDoRegistro.guardarTextosDeAntes(registro, Map.of());
        assertFalse(Files.exists(TextosDoRegistro.conflitosDe(registro)));
        assertEquals(new TextosDoRegistro.TextosDeAntes(Map.of(), null), TextosDoRegistro.textosDeAntes(registro));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: arquivo de conflitos estragado não é o mesmo que não haver conflito.
     * <p>INVARIANTES DO DOMÍNIO: vale o que deu para ler, e a causa vai junto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: causa ausente reprova.
     */
    @Test
    @DisplayName("arquivo de conflitos estragado devolve o que leu e a causa")
    void conflitosEstragados() throws IOException {
        Files.writeString(TextosDoRegistro.conflitosDe(registro), "1\tAté mais.\nsem índice\n");

        TextosDoRegistro.TextosDeAntes lidos = TextosDoRegistro.textosDeAntes(registro);

        assertEquals(Map.of(1, "Até mais."), lidos.textos());
        assertTrue(lidos.falha().contains("sem índice"), lidos.falha());
        assertThrows(IOException.class, () -> acertar(registro, Map.of(0, "Bom dia, amigo.")));
        assertEquals(escrito(DOCUMENTO), Files.readString(registro));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o botão Parar não deixa o registro pela metade: a legenda que estava aberta é gravada, e o
     * registro dela também.
     * <p>INVARIANTES DO DOMÍNIO: o pedido de parada continua valendo depois, para o resto do lote parar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro velho ou pedido de parada engolido reprova.
     */
    @Test
    @DisplayName("com a parada pedida, o registro ainda acompanha a legenda gravada")
    void paradaNaoImpedeOAcerto() throws IOException {
        Thread.currentThread().interrupt();
        boolean continuaPedida;
        try {
            acertar(registro, Map.of(0, "Bom dia, amigo."));
        } finally {
            continuaPedida = Thread.interrupted();
        }
        assertTrue(continuaPedida);
        assertTrue(Files.readString(registro).contains("Bom dia, amigo."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acertar uma fala não mexe no resto do registro.
     * <p>INVARIANTES DO DOMÍNIO: tempo, estilo, a outra fala, o conflito dela e a data continuam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer outra diferença reprova.
     */
    @Test
    @DisplayName("acertar uma fala muda só o texto dela")
    void acertaSoOTextoDaFala() throws IOException {
        acertar(registro, Map.of(0, "Bom dia, amigo."));

        assertAll(
            () -> assertEquals(escrito(DOCUMENTO).replace("Bom dia, meu amigo.", "Bom dia, amigo."),
                Files.readString(registro)),
            () -> assertEquals(DATA, Files.getLastModifiedTime(registro)),
            () -> assertEquals(Map.of(1, "Até mais."), TextosDoRegistro.textosDeAntes(registro).textos()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que a legenda e o cache têm igual deixou de estar em conflito.
     * <p>INVARIANTES DO DOMÍNIO: sem outra em conflito, o arquivo ao lado do registro sai.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conflito que continua anotado reprova.
     */
    @Test
    @DisplayName("a fala acertada sai dos conflitos")
    void falaAcertadaSaiDosConflitos() throws IOException {
        acertar(registro, Map.of(1, "Até já."));

        assertFalse(Files.exists(TextosDoRegistro.conflitosDe(registro)));
        assertTrue(Files.readString(registro).contains("Até já."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a Tradução Local sabe qual foi publicada por último, a final ou a parcial, pela data dos registros.
     * Uma queda entre a troca e a data deixaria a final parecendo mais nova, e a correção da parcial se perderia sem aviso.
     * <p>INVARIANTES DO DOMÍNIO: na hora em que a data é posta no arquivo novo, o registro ainda é o antigo; e o arquivo que a
     * recebe é o que depois toma o lugar dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro já trocado na hora da data reprova.
     */
    @Test
    @DisplayName("a data antiga já está no arquivo novo antes da troca")
    void dataAntesDaTroca() throws IOException {
        List<String> naHoraDaData = new ArrayList<>();
        TextosDoRegistro.acertar(registro, DATA, DOCUMENTO, registro, Map.of(0, "Bom dia, amigo."),
            TextosDoRegistroTest::escrever, (arquivo, data) -> {
                naHoraDaData.add(Files.readString(registro));
                naHoraDaData.add(Files.readString(arquivo));
                Files.setLastModifiedTime(arquivo, data);
            });

        assertEquals(List.of(escrito(DOCUMENTO), Files.readString(registro)), naHoraDaData);
        assertEquals(DATA, Files.getLastModifiedTime(registro));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem conseguir manter a data, é melhor o registro velho: o pior dele é um aviso a mais.
     * <p>INVARIANTES DO DOMÍNIO: vale para o disco que recusa a data e para o que a ignora calado; nenhum temporário fica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro trocado, conflito perdido ou sobra na pasta reprova.
     */
    @Test
    @DisplayName("data que não grava deixa o registro como estava")
    void dataQueNaoGravaNaoTroca() throws IOException {
        for (TextosDoRegistro.GravadorDeData disco : List.<TextosDoRegistro.GravadorDeData>of(
                (arquivo, data) -> { throw new IOException("recusado"); }, (arquivo, data) -> { })) {
            assertThrows(IOException.class, () -> TextosDoRegistro.acertar(registro, DATA, DOCUMENTO, registro,
                Map.of(0, "Bom dia, amigo.", 1, "Até já."), TextosDoRegistroTest::escrever, disco));
            conferirIntacto(registro);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: outra janela publicou a legenda enquanto a revisão corria: o registro dela é o certo.
     * <p>INVARIANTES DO DOMÍNIO: quem mudou se vê pela data.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro da outra publicação trocado reprova.
     */
    @Test
    @DisplayName("registro gravado por outra publicação não é trocado")
    void registroDeOutraPublicacaoFica() throws IOException {
        FileTime depois = FileTime.from(DATA.toInstant().plusSeconds(60));
        Files.setLastModifiedTime(registro, depois);

        IOException recusa = assertThrows(IOException.class, () -> acertar(registro, Map.of(0, "Bom dia, amigo.")));

        assertTrue(recusa.getMessage().contains("outra publicação"), recusa.getMessage());
        conferirIntacto(registro);
        assertEquals(depois, Files.getLastModifiedTime(registro));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando o registro que serviu é o de outra pasta, o acerto vai para o desta.
     * <p>INVARIANTES DO DOMÍNIO: o de lá não muda; o daqui nasce inteiro, com a data e os conflitos dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro da outra pasta mudado reprova.
     */
    @Test
    @DisplayName("acerto no registro desta pasta não muda o da outra")
    void registroDeOutraPastaNaoMuda() throws IOException {
        Path daqui = pasta.resolve("c3d4/ep_PT-BR.ass");

        acertar(daqui, Map.of(0, "Bom dia, amigo."));

        conferirIntacto(registro);
        assertAll(
            () -> assertTrue(Files.readString(daqui).contains("Bom dia, amigo.")),
            () -> assertTrue(Files.readString(daqui).contains("Até logo.")),
            () -> assertEquals(DATA.toInstant().plusSeconds(2), Files.getLastModifiedTime(daqui).toInstant()),
            () -> assertEquals(Map.of(1, "Até mais."), TextosDoRegistro.textosDeAntes(daqui).textos()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acerta como a revisão acerta.
     * <p>INVARIANTES DO DOMÍNIO: o registro lido é sempre o publicado no começo do teste.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a falha chega a quem chamou.
     */
    private void acertar(Path onde, Map<Integer, String> textos) throws IOException {
        TextosDoRegistro.acertar(registro, DATA, DOCUMENTO, onde, textos, TextosDoRegistroTest::escrever);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o registro está como foi publicado, com o conflito dele e sem sobra na pasta.
     * <p>INVARIANTES DO DOMÍNIO: não olha a data, que cada teste confere.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer diferença reprova.
     */
    private static void conferirIntacto(Path registro) throws IOException {
        assertEquals(escrito(DOCUMENTO), Files.readString(registro));
        assertEquals(Map.of(1, "Até mais."), TextosDoRegistro.textosDeAntes(registro).textos());
        assertNull(TextosDoRegistro.textosDeAntes(registro).falha());
        try (Stream<Path> naPasta = Files.list(registro.getParent())) {
            assertEquals(List.of("ep_PT-BR.ass", "ep_PT-BR.ass.conflitos"),
                naPasta.map(arquivo -> arquivo.getFileName().toString()).sorted().toList());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava a legenda do teste.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por fala, com tudo o que a fala tem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco vira {@link UncheckedIOException}.
     */
    private static void escrever(Path arquivo, DocumentoLegenda documento) {
        try {
            Files.writeString(arquivo, escrito(documento));
        } catch (IOException naoGravou) {
            throw new UncheckedIOException(naoGravou);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o conteúdo que {@link #escrever} põe no arquivo.
     * <p>INVARIANTES DO DOMÍNIO: cabeçalho, tempo, estilo e texto aparecem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private static String escrito(DocumentoLegenda documento) {
        StringBuilder texto = new StringBuilder(documento.cabecalho()).append('\n');
        documento.eventos().forEach(evento -> texto.append(evento.tipoLinha()).append(": ").append(evento.prefixo())
            .append(evento.texto()).append('\n'));
        return texto.toString();
    }
}

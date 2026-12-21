package org.traducao.projeto.legendasOcr.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legendasOcr.PastaProibida;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort.Lida;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort.Rodada;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntryPermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que legenda editada nunca é trocada nem apagada, que a que ninguém mexeu
 * vai para a cópia antes da troca, e que arquivo mal gravado não chega ao nome final.
 *
 * <p>INVARIANTES DO DOMÍNIO: escreve num disco de verdade; o defeito de gravação é simulado no escritor.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando o que ficou na pasta.
 */
class GravadorAssTest {

    @TempDir
    Path pasta;

    private final Rodada rodada = new GravadorAss(new EscritorLegendaAss(), new LeitorLegendaAss()).novaRodada();

    @Test
    @DisplayName("igual à que está na pasta: nem cópia nem gravação")
    void igual() throws IOException {
        Path destino = pasta.resolve("nova").resolve("ep.ass");
        assertEquals(Optional.empty(), rodada.gravar(legenda("Hello"), destino));
        var antes = Files.getLastModifiedTime(destino);

        assertEquals(Optional.empty(), rodada.gravar(legenda("Hello"), destino));

        assertEquals(antes, Files.getLastModifiedTime(destino));
        assertEquals(List.of("ep.ass"), nomes(destino.getParent()));
    }

    @Test
    @DisplayName("diferente: a anterior fica na cópia, byte a byte")
    void diferente() throws IOException {
        Path destino = pasta.resolve("ep.ass");
        rodada.gravar(legenda("Hello"), destino);
        byte[] anterior = Files.readAllBytes(destino);

        Path copia = rodada.gravar(legenda("Goodbye"), destino).orElseThrow();

        assertEquals(-1, java.util.Arrays.mismatch(anterior, Files.readAllBytes(copia)));
        assertEquals("Goodbye", new LeitorLegendaAss().ler(destino).eventos().getFirst().texto());
        assertEquals(List.of("ep.ass"), nomes(pasta));
    }

    @Test
    @DisplayName("fala perdida ao gravar: a releitura percebe e a legenda anterior continua")
    void gravacaoComDefeito() throws IOException {
        Path destino = pasta.resolve("ep.ass");
        rodada.gravar(legenda("Hello"), destino);
        byte[] anterior = Files.readAllBytes(destino);
        Rodada comDefeito = new GravadorAss(new EscritorLegendaAss() {
            @Override
            public void escrever(Path arquivo, DocumentoLegenda documento) {
                super.escrever(arquivo, new DocumentoLegenda(documento.cabecalho(),
                    documento.eventos().subList(1, documento.eventos().size()), "\n", false));
            }
        }, new LeitorLegendaAss()).novaRodada();

        ConversaoOcrException erro = assertThrows(ConversaoOcrException.class,
            () -> comDefeito.gravar(legenda("Hello", "there"), destino));

        assertEquals(CausaFalha.GRAVACAO, erro.causa());
        assertEquals(-1, java.util.Arrays.mismatch(anterior, Files.readAllBytes(destino)));
        assertEquals(List.of("ep.ass"), nomes(pasta), "o rascunho nao pode ficar para tras");
    }

    @Test
    @DisplayName("disco que recusa a gravação vira erro com causa, não exceção solta")
    void discoRecusa() throws IOException {
        Path arquivoNoLugarDaPasta = Files.writeString(pasta.resolve("ocupado"), "x");

        ConversaoOcrException erro = assertThrows(ConversaoOcrException.class,
            () -> rodada.gravar(legenda("Hello"), arquivoNoLugarDaPasta.resolve("ep.ass")));

        assertEquals(CausaFalha.GRAVACAO, erro.causa());
        assertFalse(erro.getMessage().contains("conferindo"), erro.getMessage());
        assertTrue(erro.getMessage().contains("ep.ass: já existe um arquivo com esse nome"), erro.getMessage());
    }

    @Test
    @DisplayName("rascunho que não abre de volta: a mensagem fala da legenda, não do rascunho")
    void rascunhoIlegivel() {
        Rodada comDefeito = new GravadorAss(new EscritorLegendaAss() {
            @Override
            public void escrever(Path arquivo, DocumentoLegenda documento) {
                super.escrever(arquivo, new DocumentoLegenda("", List.of(), "\n", false));
            }
        }, new LeitorLegendaAss()).novaRodada();

        ConversaoOcrException erro = assertThrows(ConversaoOcrException.class,
            () -> comDefeito.gravar(legenda("Hello"), pasta.resolve("ep.ass")));

        assertEquals("Não consegui gravar " + pasta.resolve("ep.ass")
            + ": a legenda lida de volta do disco não abre", erro.getMessage());
    }

    @Test
    @DisplayName("rascunho preso por outro programa não transforma gravação certa em falha")
    void rascunhoPreso() throws IOException {
        Path destino = pasta.resolve("ep.ass");
        rodada.gravar(legenda("Hello"), destino);
        List<FileInputStream> abertos = new ArrayList<>();
        Rodada comAntivirus = new GravadorAss(new EscritorLegendaAss(), new LeitorLegendaAss() {
            @Override
            public DocumentoLegenda ler(Path arquivo) {
                try {
                    // No Windows, arquivo aberto assim não pode ser apagado.
                    abertos.add(new FileInputStream(arquivo.toFile()));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return super.ler(arquivo);
            }
        }).novaRodada();
        try {
            assertEquals(Optional.empty(), comAntivirus.gravar(legenda("Hello"), destino));
        } finally {
            for (FileInputStream aberto : abertos) {
                aberto.close();
            }
        }
        assertEquals(1, abertos.size(), "sem o rascunho aberto o teste nao prova nada");
    }

    @Test
    @DisplayName("reconhece a que ninguém mexeu, mesmo com outro fim de linha ou BOM, e qualquer edição")
    void reconheceEdicao() throws IOException {
        Path legenda = pasta.resolve("ep.ass");
        assertFalse(rodada.foiMudada(legenda), "nao existe");
        rodada.gravar(legenda("Hello", "there"), legenda);
        String gravada = Files.readString(legenda);

        assertFalse(rodada.foiMudada(legenda));
        assertFalse(mudada(gravada, texto -> texto.replace("\n", "\r\n")), "outro fim de linha");
        assertFalse(mudada(gravada, texto -> (char) 0xFEFF + texto), "BOM");

        assertTrue(mudada(gravada, texto -> texto.replace("Hello", "Hallo")), "uma letra");
        assertTrue(mudada(gravada, texto -> texto.replace("0:00:01.00", "0:00:02.00")), "tempo");
        assertTrue(mudada(gravada, texto -> texto.replaceFirst("Dialogue", "Comment")), "fala escondida");
        assertTrue(mudada(gravada, texto -> texto.replaceFirst("Dialogue: .*there\n", "")), "fala apagada");
        assertTrue(mudada(gravada, texto -> texto + "; anotado\n"), "anotacao no fim");
        assertTrue(mudada(gravada, texto -> texto.replace("Hello", "Hel\nlo")), "fala partida em duas linhas");
        assertTrue(mudada(gravada, texto -> texto.replace("PlayResX: 1920", "PlayResX: 1280")), "cabecalho");
        assertTrue(mudada(gravada, texto -> texto.replace("Lida das imagens", "Revisada")), "carimbo");
        assertTrue(mudada(gravada, texto -> texto.replaceFirst("; KRONOS Conferência.*\n", "")), "sem marca");
        assertTrue(mudada(gravada, texto -> texto.replace("[Events]", "[Falas]")), "nao abre");
        assertTrue(mudada(gravada, texto -> ""), "vazio");
        Files.delete(legenda);
        Files.createDirectory(legenda);
        assertTrue(rodada.foiMudada(legenda), "pasta com o nome da legenda");
    }

    @Test
    @DisplayName("a marca entra no carimbo sem tirar as outras linhas dele")
    void marcaNoCarimbo() throws IOException {
        Path legenda = pasta.resolve("ep.ass");
        rodada.gravar(legenda("Hello"), legenda);

        String cabecalho = new LeitorLegendaAss().ler(legenda).cabecalho();

        assertTrue(cabecalho.matches("(?s)\\[Script Info]\n; KRONOS Lida das imagens\n; KRONOS Conferência: "
            + "[0-9a-f]{64}\nPlayResX: 1920\n.*"), cabecalho);
    }

    @Test
    @DisplayName("editada não é trocada nem apagada, fica byte a byte e sem rascunho ao lado")
    void editada() throws IOException {
        Path legenda = pasta.resolve("ep.ass");
        rodada.gravar(legenda("Hello"), legenda);
        Files.writeString(legenda, Files.readString(legenda).replace("Hello", "Hallo"));
        byte[] antes = Files.readAllBytes(legenda);

        assertEquals(CausaFalha.LEGENDA_EDITADA, assertThrows(ConversaoOcrException.class,
            () -> rodada.gravar(legenda("Goodbye"), legenda)).causa());
        assertEquals(CausaFalha.LEGENDA_EDITADA, assertThrows(ConversaoOcrException.class,
            () -> rodada.retirar(legenda)).causa());

        assertArrayEquals(antes, Files.readAllBytes(legenda));
        assertEquals(List.of("ep.ass"), nomes(pasta));
    }

    @Test
    @DisplayName("salva pela pessoa com a troca já em andamento: a dela fica")
    void editadaNoUltimoInstante() throws IOException {
        Path legenda = pasta.resolve("ep.ass");
        rodada.gravar(legenda("Hello"), legenda);
        Rodada comPessoa = new GravadorAss(new EscritorLegendaAss(), new LeitorLegendaAss() {
            @Override
            public DocumentoLegenda ler(Path arquivo) {
                DocumentoLegenda lida = super.ler(arquivo);
                if (!arquivo.equals(legenda)) {
                    new EscritorLegendaAss().escrever(legenda, legenda("Hallo"));
                }
                return lida;
            }
        }).novaRodada();

        assertEquals(CausaFalha.LEGENDA_EDITADA, assertThrows(ConversaoOcrException.class,
            () -> comPessoa.gravar(legenda("Goodbye"), legenda)).causa());

        assertEquals("Hallo", new LeitorLegendaAss().ler(legenda).eventos().getFirst().texto());
        assertEquals(List.of("ep.ass"), nomes(pasta));
    }

    @Test
    @DisplayName("rascunho que sobrou de uma queda: a editada continua protegida e a intacta é trocada")
    void sobraDeQueda() throws IOException {
        Path editada = pasta.resolve("a.ass");
        Path intacta = pasta.resolve("b.ass");
        rodada.gravar(legenda("Hello"), editada);
        rodada.gravar(legenda("Hello"), intacta);
        Files.writeString(editada, Files.readString(editada).replace("Hello", "Hallo"));
        Files.writeString(pasta.resolve("a.ass.conferindo"), "pela metade");
        Files.writeString(pasta.resolve("b.ass.conferindo"), "pela metade");
        Rodada depoisDaQueda = new GravadorAss(new EscritorLegendaAss(), new LeitorLegendaAss()).novaRodada();

        assertThrows(ConversaoOcrException.class, () -> depoisDaQueda.gravar(legenda("Goodbye"), editada));
        depoisDaQueda.gravar(legenda("Goodbye"), intacta);

        assertEquals("Hallo", new LeitorLegendaAss().ler(editada).eventos().getFirst().texto());
        assertEquals("Goodbye", new LeitorLegendaAss().ler(intacta).eventos().getFirst().texto());
        assertEquals(List.of("a.ass", "b.ass"), nomes(pasta));
    }

    @Test
    @DisplayName("na mesma rodada a primeira cópia não é trocada")
    void umaCopiaPorRodada() throws IOException {
        Path legenda = pasta.resolve("ep.ass");
        rodada.gravar(legenda("Hello"), legenda);

        Path primeira = rodada.gravar(legenda("Goodbye"), legenda).orElseThrow();
        Path segunda = rodada.retirar(legenda).orElseThrow();

        assertEquals(primeira, segunda);
        assertEquals("Hello", new LeitorLegendaAss().ler(primeira).eventos().getFirst().texto());
    }

    @Test
    @DisplayName("pasta de saída: é criada, e a prova de que dá para gravar não deixa rastro")
    void pastaDeSaida() throws IOException {
        Path nova = pasta.resolve("a").resolve("b");
        rodada.exigirPasta(nova);
        rodada.exigirPasta(nova);
        assertEquals(List.of(), nomes(nova));

        Path ocupada = Files.writeString(pasta.resolve("ocupada"), "x");
        ConversaoOcrException erro = assertThrows(ConversaoOcrException.class, () -> rodada.exigirPasta(ocupada));
        assertEquals(CausaFalha.GRAVACAO, erro.causa());
        assertEquals("Não dá para gravar na pasta " + ocupada
            + ": já existe um arquivo com esse nome. Escolha outra pasta de saída", erro.getMessage());
    }

    @Test
    @DisplayName("pasta de saída que existe e recusa arquivo novo é descoberta na hora")
    void pastaSoDeLeitura() throws IOException {
        Path fechada = Files.createDirectory(pasta.resolve("fechada"));
        try (var _ = PastaProibida.para(fechada, AclEntryPermission.ADD_FILE)) {
            ConversaoOcrException erro = assertThrows(ConversaoOcrException.class, () -> rodada.exigirPasta(fechada));
            assertEquals("Não dá para gravar na pasta " + fechada
                + ": acesso negado. Escolha outra pasta de saída", erro.getMessage());
        }
        rodada.exigirPasta(fechada);
    }

    @Test
    @DisplayName("retirar guarda a cópia; sem arquivo, nada faz")
    void retirar() throws IOException {
        Path parcial = pasta.resolve("ep.parcial.ass");
        assertEquals(Optional.empty(), rodada.retirar(parcial));
        rodada.gravar(legenda("Hello"), parcial);

        Path copia = rodada.retirar(parcial).orElseThrow();

        assertFalse(Files.exists(parcial));
        assertEquals("Hello", new LeitorLegendaAss().ler(copia).eventos().getFirst().texto());
    }

    @Test
    @DisplayName("a versão é a impressão dos bytes do arquivo: muda com qualquer mudança e volta com eles")
    void versao() throws IOException {
        Path arquivo = pasta.resolve("ep.ass");
        rodada.gravar(legenda("Hello"), arquivo);
        byte[] bytes = Files.readAllBytes(arquivo);

        Lida lida = rodada.ler(arquivo);
        assertEquals(new LeitorLegendaAss().ler(arquivo), lida.documento());
        assertTrue(lida.versao().matches("[0-9a-f]{64}"), lida.versao());
        assertEquals(lida.versao(), rodada.ler(arquivo).versao());

        Files.writeString(arquivo, "\n", StandardOpenOption.APPEND);
        assertNotEquals(lida.versao(), rodada.ler(arquivo).versao());
        Files.write(arquivo, bytes);
        assertEquals(lida.versao(), rodada.ler(arquivo).versao());
    }

    @Test
    @DisplayName("legenda trocada no meio da leitura não é entregue, e a que não existe diz qual é")
    void versaoTrocadaNoMeio() throws IOException {
        Path arquivo = pasta.resolve("ep.ass");
        rodada.gravar(legenda("Hello"), arquivo);
        Rodada comTroca = new GravadorAss(new EscritorLegendaAss(), new LeitorLegendaAss() {
            @Override
            public DocumentoLegenda ler(Path legenda) {
                DocumentoLegenda lida = super.ler(legenda);
                try {
                    Files.writeString(legenda, "\n", StandardOpenOption.APPEND);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return lida;
            }
        }).novaRodada();

        assertEquals("ep.ass estava sendo gravada. Tente de novo",
            assertThrows(ConversaoOcrException.class, () -> comTroca.ler(arquivo)).getMessage());
        assertTrue(assertThrows(ConversaoOcrException.class, () -> rodada.ler(pasta.resolve("nada.ass")))
            .getMessage().contains("nada.ass"));
    }

    private boolean mudada(String gravada, UnaryOperator<String> edicao) throws IOException {
        Path editada = Files.writeString(pasta.resolve("editada.ass"), edicao.apply(gravada), StandardCharsets.UTF_8);
        return rodada.foiMudada(editada);
    }

    private static DocumentoLegenda legenda(String... falas) {
        String cabecalho = "[Script Info]\n; KRONOS Lida das imagens\nPlayResX: 1920\n\n[Events]\n"
            + "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n";
        List<EventoLegenda> eventos = Stream.of(falas).map(fala -> new EventoLegenda(
            List.of(falas).indexOf(fala), "Dialogue", "Default",
            "Dialogue: 0,0:00:00.00,0:00:01.00,Default,,0,0,0,,", fala)).toList();
        return new DocumentoLegenda(cabecalho, eventos, "\n", false);
    }

    private static List<String> nomes(Path pasta) throws IOException {
        try (Stream<Path> arquivos = Files.list(pasta)) {
            return arquivos.map(arquivo -> arquivo.getFileName().toString()).sorted().toList();
        }
    }
}

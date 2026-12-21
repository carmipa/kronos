package org.traducao.projeto.legendasOcr.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legendasOcr.application.ExaminarPastaUseCase.ArquivoExaminado;
import org.traducao.projeto.legendasOcr.application.ExaminarPastaUseCase.Exame;
import org.traducao.projeto.legendasOcr.application.ExaminarPastaUseCase.Situacao;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort.Rodada;
import org.traducao.projeto.legendasOcr.infrastructure.GravadorAss;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a lista da tela diz a verdade sobre cada arquivo e nunca marca sozinha o que
 * trocaria uma legenda que já existe.
 *
 * <p>INVARIANTES DO DOMÍNIO: ver {@link BancadaOcr}. As situações são criadas convertendo de verdade.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando a lista.
 */
class ExaminarPastaUseCaseTest {

    @TempDir
    Path pasta;
    private BancadaOcr bancada;

    @BeforeEach
    void montar() throws IOException {
        bancada = new BancadaOcr(pasta);
    }

    @AfterEach
    void desmontar() {
        bancada.close();
    }

    @Test
    @DisplayName("cada situação aparece com a sua explicação, e só o arquivo sem legenda vem marcado")
    void situacoes() throws IOException {
        bancada.arquivo("a.sup", bancada.fala(0, "Run now"));
        bancada.arquivo("b.sup", bancada.fala(0, "Hello Gorgomax"), bancada.fala(2_000, "Who_"));
        bancada.arquivo("c.idx", bancada.fala(0, "Hello Gorgomax"));
        bancada.arquivo("d.sup", bancada.fala(0, "Hello there"));
        bancada.arquivo("e.sup", bancada.fala(0, "Hello Gorgomax"));
        bancada.converter("a.sup", "b.sup", "c.idx", "d.sup", "e.sup");
        bancada.editar("c.parcial.ass", "Gorgomax", "there");
        bancada.editar("d.ass", "there", "here");
        bancada.arquivo("f.sup", bancada.fala(0, "Run now"));
        bancada.arquivo("g.sup");
        bancada.arquivo("g.idx");
        bancada.arquivo("h_PT-BR.sup");
        bancada.arquivo("i.parcial.sup");
        Files.writeString(bancada.entrada.resolve("ep1.mkv"), "outra coisa");
        Files.createDirectories(bancada.entrada.resolve("extras.sup"));
        bancada.lotesDeOcr = 0;
        List<String> antes = bancada.naSaida();

        Exame exame = examinar();

        assertNull(exame.indisponivel());
        assertNull(exame.avisoObra());
        assertEquals(1, exame.pastasDentro());
        assertEquals(List.of(
            "a.sup PGS a.ass PRONTA null false", "b.sup PGS b.parcial.ass PARCIAL 2 false",
            "c.idx VOBSUB c.parcial.ass EDITADA null false", "d.sup PGS d.ass EDITADA null false",
            "e.sup PGS e.parcial.ass PARCIAL 1 false", "f.sup PGS f.ass NOVA null true",
            "g.sup PGS g.ass NOVA null true", "g.idx VOBSUB g.ass RECUSADA null false",
            "h_PT-BR.sup PGS h_PT-BR.ass RECUSADA null false",
            "i.parcial.sup PGS i.parcial.ass RECUSADA null false"),
            exame.arquivos().stream().map(ExaminarPastaUseCaseTest::resumo).toList());
        assertExplicacoes(exame.arquivos(),
            "Já foi convertido. Se você marcar, a.ass será trocada, com cópia da anterior; o que você já corrigiu na "
                + "revisão continua valendo",
            "Já foi convertido, com 2 falas para revisar. Se você marcar, b.parcial.ass será trocada, com cópia da "
                + "anterior; o que você já corrigiu na revisão continua valendo",
            "Não dá para converter: já existe c.parcial.ass, talvez revisada por você; não mexi nela. Termine a "
                + "revisão no editor e renomeie para c.ass, ou tire-a da pasta",
            "Não dá para converter: já existe d.ass, talvez revisada por você; não mexi nela. Se faltar algo nela, "
                + "continue no editor; para converter de novo, tire-a da pasta",
            "Já foi convertido, com 1 fala para revisar. Se você marcar, e.parcial.ass será trocada, com cópia da "
                + "anterior; o que você já corrigiu na revisão continua valendo",
            "Vai ser lido e virar f.ass. Se alguma fala ficar em dúvida, sai como f.parcial.ass, para você revisar",
            "Vai ser lido e virar g.ass. Se alguma fala ficar em dúvida, sai como g.parcial.ass, para você revisar",
            "Não dá para converter: ele e g.sup dariam a mesma legenda. Para usar este, tire o outro da pasta",
            "Não dá para converter: o nome termina em _PT-BR, que é o final da legenda já traduzida. Renomeie e "
                + "converta de novo",
            "Não dá para converter: o nome termina em .parcial, que é o final da legenda por revisar. Renomeie e "
                + "converta de novo");
        assertEquals(0, bancada.lotesDeOcr, "nada e lido por OCR");
        assertEquals(antes, bancada.naSaida());
    }

    private static String resumo(ArquivoExaminado arquivo) {
        return String.join(" ", arquivo.nome(), arquivo.tipo().name(), arquivo.legenda(), arquivo.situacao().name(),
            String.valueOf(arquivo.pendentes()), String.valueOf(arquivo.marcado()));
    }

    private static void assertExplicacoes(List<ArquivoExaminado> arquivos, String... explicacoes) {
        assertEquals(List.of(explicacoes), arquivos.stream().map(ArquivoExaminado::explicacao).toList());
    }

    @Test
    @DisplayName("a lista e a conversão concordam: o que ela diz que não dá para converter, a conversão recusa")
    void mesmaRegraDaConversao() throws IOException {
        bancada.arquivo("a.sup", bancada.fala(0, "Run now"));
        bancada.arquivo("b.sup", bancada.fala(0, "Run now"));
        bancada.arquivo("b.idx", bancada.fala(0, "Run now"));
        bancada.arquivo("c_PT-BR.sup", bancada.fala(0, "Run now"));
        bancada.converter("a.sup");
        bancada.editar("a.ass", "Run", "Who");

        List<ArquivoExaminado> arquivos = examinar().arquivos();
        bancada.medidas.clear();
        bancada.converter(arquivos.stream().map(ArquivoExaminado::nome).toArray(String[]::new));

        assertEquals(arquivos.stream().map(arquivo -> arquivo.situacao() == Situacao.NOVA).toList(),
            bancada.medidas.stream().map(medida -> medida.causa() == null).toList());
        assertEquals(List.of("a.ass", "b.ass"), bancada.naSaida());
    }

    @Test
    @DisplayName("pasta sem legenda em imagem devolve lista vazia, e a de saída não é criada")
    void vazia() {
        Exame exame = examinar();

        assertEquals(List.of(), exame.arquivos());
        assertEquals(0, exame.pastasDentro());
        assertFalse(Files.exists(bancada.saida));
    }

    @Test
    @DisplayName("um arquivo só no lugar da pasta também serve")
    void umArquivo() {
        bancada.arquivo("a.sup");
        bancada.arquivo("b.sup");

        Exame exame = bancada.examinar().examinar(bancada.entrada.resolve("b.sup"), bancada.saida, "zorgon");

        assertEquals(List.of("b.sup"), exame.arquivos().stream().map(ArquivoExaminado::nome).toList());
        assertEquals(TipoImagem.PGS, exame.arquivos().getFirst().tipo());
        assertNull(exame.avisoObra());
    }

    @Test
    @DisplayName("o que falta na máquina vai escrito na lista, e os arquivos aparecem do mesmo jeito")
    void indisponivel() throws IOException {
        bancada.arquivo("a.sup");
        bancada.semMotor = Optional.of("o OCR em inglês não está instalado");
        assertEquals("o OCR em inglês não está instalado", examinar().indisponivel());

        bancada.semMotor = Optional.empty();
        bancada.semDicionario = true;
        assertEquals("falta o dicionário", examinar().indisponivel());
        assertEquals(1, examinar().arquivos().size());

        bancada.semDicionario = false;
        Thread.currentThread().interrupt();
        assertEquals("a conferência foi interrompida. Procure de novo", examinar().indisponivel());
        assertTrue(Thread.interrupted(), "quem pediu a parada continua sabendo dela");

        Path correcoes = pasta.resolve("programa/cache/legendas-ocr/correcoes.json");
        Files.createDirectories(correcoes.getParent());
        Files.writeString(correcoes, "{");
        assertTrue(examinar().indisponivel().contains("o arquivo está estragado"), examinar().indisponivel());

        Files.delete(correcoes);
        assertNull(examinar().indisponivel());
    }

    @Test
    @DisplayName("parcial de outra versão do KRONOS aparece sem a conta de pendentes, e pode ser convertida de novo")
    void parcialDeOutraVersao() throws IOException {
        bancada.arquivo("a.sup", bancada.fala(0, "Hello Gorgomax"));
        bancada.converter("a.sup");
        byte[] boa = bancada.bytes("a.parcial.ass");
        Rodada rodada = new GravadorAss(new EscritorLegendaAss(), new LeitorLegendaAss()).novaRodada();
        DocumentoLegenda legenda =
            LegendaEscrita.ler(rodada.ler(bancada.saida.resolve("a.parcial.ass")).documento()).documento();
        rodada.gravar(new DocumentoLegenda(
            legenda.cabecalho().replace("PlayResX", "Outra"), legenda.eventos(), "\n", false),
            bancada.saida.resolve("a.parcial.ass"));

        ArquivoExaminado arquivo = examinar().arquivos().getFirst();

        assertEquals("a.sup PGS a.parcial.ass PARCIAL null false", resumo(arquivo));
        assertTrue(arquivo.explicacao().startsWith("Já foi convertido. Se você marcar"), arquivo.explicacao());
        bancada.converter("a.sup");
        assertArrayEquals(boa, bancada.bytes("a.parcial.ass"));
    }

    @Test
    @DisplayName("pasta que não existe é erro com o que fazer, não lista vazia")
    void pastaQueNaoExiste() {
        ConversaoOcrException erro = assertThrows(ConversaoOcrException.class,
            () -> bancada.examinar().examinar(pasta.resolve("nada"), bancada.saida, "zorgon"));

        assertEquals(CausaFalha.ARQUIVO_INVALIDO, erro.causa());
        assertTrue(erro.getMessage().contains("Confira se a pasta existe"), erro.getMessage());
    }

    @Test
    @DisplayName("obra escolhida: vazia é sem obra, a que não existe é erro, e a pasta de outra obra dá aviso")
    void obra() throws IOException {
        ObraEscolhida obra = BancadaOcr.obras();
        for (String vazia : new String[] {null, "", " "}) {
            assertEquals("sem_lore", obra.conferir(vazia));
        }
        assertEquals("plimba", obra.conferir("plimba"));
        assertEquals(CausaFalha.OBRA_DESCONHECIDA,
            assertThrows(ConversaoOcrException.class, () -> obra.conferir("nada")).causa());

        assertEquals(Optional.empty(), obra.aviso(bancada.entrada, "zorgon"));
        assertEquals(Optional.of("A pasta \"Zorgon Seven\" parece de outra obra: Zorgon Seven. Confira a obra "
            + "escolhida"), obra.aviso(bancada.entrada, "plimba"));
        assertEquals(Optional.of("A pasta \"Zorgon Seven\" parece de Zorgon Seven, e você não escolheu obra. Com a "
            + "obra escolhida, os nomes dela não ficam para revisar"), obra.aviso(bancada.entrada, "sem_lore"));
        assertEquals(Optional.empty(), obra.aviso(Files.createDirectories(pasta.resolve("x/y")), "plimba"));
        Path dentro = Files.createDirectories(bancada.entrada.resolve("Plimba Station"));
        assertEquals(Optional.empty(), obra.aviso(dentro, "plimba"), "a propria pasta vale antes da de fora");
        bancada.arquivo("a.sup");
        assertTrue(obra.aviso(bancada.entrada.resolve("a.sup"), "plimba").isPresent(), "arquivo avulso");
    }

    private Exame examinar() {
        return bancada.examinar().examinar(bancada.entrada, bancada.saida, "zorgon");
    }
}

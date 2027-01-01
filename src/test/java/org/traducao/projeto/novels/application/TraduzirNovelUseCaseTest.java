package org.traducao.projeto.novels.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.novels.application.AndamentoDaTraducaoUseCase.Linha;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Desfecho;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Fim;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Ligacao;
import org.traducao.projeto.novels.application.TraduzirNovelUseCase.Pedido;
import org.traducao.projeto.novels.domain.Capitulo;
import org.traducao.projeto.novels.domain.GeneroPessoa;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Obra;
import org.traducao.projeto.novels.domain.Paragrafo;
import org.traducao.projeto.novels.domain.Termo;
import org.traducao.projeto.novels.domain.TipoTermo;
import org.traducao.projeto.novels.domain.ports.AcervoPort;
import org.traducao.projeto.novels.domain.ports.TradutorPort;
import org.traducao.projeto.novels.domain.traducao.EstadoDoParagrafo;
import org.traducao.projeto.novels.domain.traducao.MotivoDaPendencia;
import org.traducao.projeto.novels.domain.traducao.ParagrafoTraduzido;
import org.traducao.projeto.novels.domain.traducao.ParagrafoTraduzido.Situacao;
import org.traducao.projeto.novels.domain.traducao.Suspeita;
import org.traducao.projeto.novels.infrastructure.AcervoEmJson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova a rodada com o acervo de verdade em disco e um modelo de mentira.
 *
 * <p>INVARIANTES DO DOMÍNIO: o livro é inventado. O estado é sempre relido do disco por outra instância.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova com o que ficou gravado.
 */
class TraduzirNovelUseCaseTest {

    private static final String GATO = "猫が庭で眠っていた。";
    private static final String CHUVA = "夜になって雨が降り始めた。";
    private static final String CENA = "◇◇◇";
    private static final String KIRI = "霧が窓を開けた。";
    private static final Map<String, String> CERTAS = Map.of(
        GATO, "O gato dormia no jardim.",
        CHUVA, "Quando a noite chegou, começou a chover.",
        KIRI, "Kiri abriu a janela.");

    @TempDir
    Path programa;
    private String programaAnterior;
    private AcervoPort acervo;
    private AcervoPort.Local volume;
    private final Modelo modelo = new Modelo();
    private final List<String> console = new ArrayList<>();
    private boolean parar;

    /** Responde o combinado, na ordem, e guarda o que recebeu. */
    private static final class Modelo implements TradutorPort {
        private String carregado = "modelo-a";
        private boolean pronto = true;
        private final Map<String, List<Resposta>> combinadas = new HashMap<>();
        private final List<String> textos = new ArrayList<>();
        private final List<String> instrucoes = new ArrayList<>();
        private final List<Double> temperaturas = new ArrayList<>();
        private Runnable antesDeResponder = () -> {
        };

        void combinar(String original, Resposta... respostas) {
            combinadas.put(original, new ArrayList<>(List.of(respostas)));
        }

        @Override
        public Estado estado() {
            return new Estado(pronto ? carregado : "", pronto, "");
        }

        @Override
        public Resposta traduzir(String sistema, String texto, double temperatura) {
            textos.add(texto);
            instrucoes.add(sistema);
            temperaturas.add(temperatura);
            antesDeResponder.run();
            List<Resposta> fila = combinadas.get(texto);
            return fila != null && !fila.isEmpty() ? fila.removeFirst() : linhas(CERTAS.get(texto));
        }
    }

    private static TradutorPort.Resposta linhas(String... linhas) {
        return new TradutorPort.Resposta(TradutorPort.Desfecho.TEXTO, List.of(linhas));
    }

    private static TradutorPort.Resposta falha(TradutorPort.Desfecho desfecho) {
        return new TradutorPort.Resposta(desfecho, List.of());
    }

    @BeforeEach
    void umVolume() {
        programaAnterior = System.getProperty(DiretorioBaseKronos.PROPRIEDADE_BASE);
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programa.toString());
        acervo = new AcervoEmJson(new ObjectMapper());
        List<Capitulo> capitulos = List.of(
            new Capitulo(1, "第一章", List.of(new Paragrafo(GATO, false), new Paragrafo(CHUVA, false),
                new Paragrafo(CENA, true), new Paragrafo("霧《きり》が窓を開けた。", false))),
            new Capitulo(2, "第二章", List.of(new Paragrafo(GATO, false))));
        volume = acervo.guardar("Série secreta", new Obra("Volume secreto", "livro.txt", "aa", "UTF-8",
            "2026-12-28T10:00:00-03:00", 0, List.of(), capitulos.stream()
            .map(c -> new Obra.ResumoCapitulo(c.numero(), c.titulo(), c.paragrafos().size())).toList(), IdiomaDeOrigem.JAPONES), capitulos);
        glossario("Kiri");
    }

    @AfterEach
    void programaDeVolta() {
        Thread.interrupted();
        System.setProperty(DiretorioBaseKronos.PROPRIEDADE_BASE, programaAnterior);
    }

    @Test
    @DisplayName("livro em inglês: aspas consertadas na ida, travessão na volta, separador copiado, cópia vira pendência")
    void livroEmIngles() {
        String fala = "“Wait,” she said. “It is late.”";
        List<Capitulo> capitulos = List.of(new Capitulo(1, "One", List.of(
            new Paragrafo("”Wait,” she said. ”It is late.”", false), new Paragrafo("* * *", true),
            new Paragrafo("The boat left the harbor.", false))));
        AcervoPort.Local ingles = acervo.guardar("Outra série", new Obra("Book", "book.txt", "bb", "UTF-8",
            "2027-01-01T10:00:00-03:00", 0, List.of(), List.of(new Obra.ResumoCapitulo(1, "One", 3)),
            IdiomaDeOrigem.INGLES), capitulos);
        modelo.combinar(fala, linhas("“Espere”, disse ela. “É tarde.”"));
        modelo.combinar("The boat left the harbor.", linhas("The boat left the harbor."), linhas("O barco saiu do porto."));
        TraduzirNovelUseCase caso = new TraduzirNovelUseCase(acervo, modelo, (idioma, original, traducao) ->
            idioma == IdiomaDeOrigem.INGLES && original.equals(traducao) ? Suspeita.COPIA : Suspeita.NENHUMA);

        caso.traduzir(new Pedido(ingles.serie(), ingles.obra(), List.of(1), "modelo-a", false),
            new Ligacao(console::add, passo -> {
            }, () -> false));

        assertEquals(List.of("— Espere — disse ela. — É tarde.", "* * *", "O barco saiu do porto."),
            new AcervoEmJson(new ObjectMapper()).traducao(ingles.serie(), ingles.obra(), 1).paragrafos().stream()
                .map(ParagrafoTraduzido::texto).toList());
        assertEquals(fala, modelo.textos.getFirst(), "a aspa trocada do livro não chega ao modelo");
        assertTrue(modelo.instrucoes.getFirst().contains("do inglês"), modelo.instrucoes.getFirst());
    }

    @Test
    @DisplayName("traduz, copia o separador de cena sem gastar o modelo e grava tudo; de novo, não pede nada")
    void traduzEGrava() {
        assertEquals(new Fim(Desfecho.CONCLUIDA, "Os capítulos escolhidos estão traduzidos.", 5, 0), rodar(false, 1, 2));

        assertEquals(List.of(CERTAS.get(GATO), CERTAS.get(CHUVA), CENA, CERTAS.get(KIRI)), traducoes());
        assertEquals(List.of(GATO, CHUVA, KIRI, GATO), modelo.textos, "o original vai sem a leitura e sem o separador");
        assertEquals(estados(EstadoDoParagrafo.VALE, 4), estados());

        modelo.textos.clear();
        assertEquals(Desfecho.CONCLUIDA, rodar(true, 1, 2).desfecho());
        assertEquals(List.of(), modelo.textos);
    }

    @Test
    @DisplayName("parar guarda o que ficou pronto; retomar pede só o resto")
    void pararERetomar() {
        modelo.antesDeResponder = () -> parar = modelo.textos.size() == 2;

        assertEquals(Desfecho.PARADA, rodar(false, 1).desfecho());
        assertEquals(List.of(CERTAS.get(GATO), CERTAS.get(CHUVA), "", ""), traducoes());

        modelo.antesDeResponder = () -> {
        };
        parar = false;
        modelo.textos.clear();
        assertEquals(Desfecho.CONCLUIDA, rodar(false, 1).desfecho());
        assertEquals(List.of(KIRI), modelo.textos);
        assertEquals(estados(EstadoDoParagrafo.VALE, 4), estados());
    }

    @Test
    @DisplayName("a parada que chega no meio da gravação não perde o parágrafo nem estraga o arquivo")
    void paradaNaGravacao() {
        modelo.antesDeResponder = () -> Thread.currentThread().interrupt();

        Fim fim = casoDeUso().traduzir(pedido(false, 1), new Ligacao(console::add, passo -> {
        }, () -> Thread.currentThread().isInterrupted()));

        assertEquals(Desfecho.PARADA, fim.desfecho());
        assertTrue(Thread.interrupted(), "a marca de parada volta depois da gravação");
        assertEquals(List.of(CERTAS.get(GATO), "", "", ""), traducoes());
    }

    @Test
    @DisplayName("o que a pessoa escreveu sobrevive a uma rodada que refaz tudo")
    void edicaoSobrevive() {
        rodar(false, 1);
        ParagrafoTraduzido kiri = acervo.traducao(volume.serie(), volume.obra(), 1).de(4).orElseThrow();
        acervo.guardarParagrafo(volume.serie(), volume.obra(), 1, new ParagrafoTraduzido(4, Situacao.EDITADO,
            "Kiri escancarou a janela.", List.of(), null, "", kiri.base(), List.of(), "2026-12-28T11:00:00-03:00"));
        glossario("Kirie");
        modelo.textos.clear();

        assertEquals(Desfecho.CONCLUIDA, rodar(true, 1).desfecho());

        assertEquals("Kiri escancarou a janela.", traducoes().get(3));
        assertEquals(EstadoDoParagrafo.DA_PESSOA_A_CONFERIR, estados().get(3), "o nome mudou, e a pessoa fica sabendo");
        assertEquals(List.of(), modelo.textos);
    }

    @Test
    @DisplayName("nome trocado no glossário só refaz com o pedido da pessoa, e a versão velha fica copiada")
    void refazerSoComPedido() throws IOException {
        rodar(false, 1);
        glossario("Kirie");
        modelo.textos.clear();

        rodar(false, 1);
        assertEquals(List.of(), modelo.textos);
        assertEquals(EstadoDoParagrafo.A_REFAZER, estados().get(3));
        assertEquals(List.of(), copias());

        modelo.combinar(KIRI, linhas("Kirie abriu a janela."));
        rodar(true, 1);
        assertEquals(List.of(KIRI), modelo.textos);
        assertEquals("Kirie abriu a janela.", traducoes().get(3));
        assertEquals(1, copias().size());
        assertTrue(Files.readString(copias().getFirst()).contains("Kiri abriu a janela."));
    }

    @Test
    @DisplayName("versão nova recusada ao refazer: a antiga fica no lugar, e o fim da rodada diz por quê")
    void refeitaRecusada() {
        rodar(false, 1);
        glossario("Kirie");
        modelo.combinar(KIRI, linhas("A janela abriu."), linhas("A janela abriu."), linhas("A janela abriu."));

        Fim fim = rodar(true, 1);

        assertEquals("Kiri abriu a janela.", traducoes().get(3));
        assertEquals(EstadoDoParagrafo.A_REFAZER, estados().get(3));
        assertEquals(new Fim(Desfecho.COM_PENDENCIAS, "A rodada terminou. Em 1 parágrafo a versão nova foi recusada e a "
            + "antiga continua no lugar. Motivo: um nome do glossário não saiu com a grafia escolhida.", 0, 1), fim);
    }

    @Test
    @DisplayName("resposta que não serve: três tentativas, parágrafo pendente com o motivo, e a próxima rodada tenta só ele")
    void pendente() {
        modelo.combinar(CHUVA, falha(TradutorPort.Desfecho.VAZIA), falha(TradutorPort.Desfecho.CORTADA), linhas(CHUVA));

        Fim fim = rodar(false, 1);

        assertEquals(Desfecho.COM_PENDENCIAS, fim.desfecho());
        assertEquals(1, fim.pendentes());
        assertEquals(List.of(0.3, 0.3, 0.15, 0.6, 0.3), modelo.temperaturas);
        assertEquals(EstadoDoParagrafo.PENDENTE, estados().get(1));
        assertEquals(MotivoDaPendencia.IGUAL_AO_ORIGINAL.frase(), linhasDaTela().get(1).motivo());

        modelo.textos.clear();
        assertEquals(Desfecho.CONCLUIDA, rodar(false, 1).desfecho());
        assertEquals(List.of(CHUVA), modelo.textos);
    }

    @Test
    @DisplayName("pedido recusado não é repetido")
    void recusado() {
        modelo.combinar(CHUVA, falha(TradutorPort.Desfecho.RECUSADA));
        rodar(false, 1);
        assertEquals(1, modelo.textos.stream().filter(CHUVA::equals).count());
        assertEquals(MotivoDaPendencia.RECUSADA.frase(), linhasDaTela().get(1).motivo());
    }

    @Test
    @DisplayName("resposta em várias linhas é juntada e avisada; se a segunda tentativa vem limpa, é ela que fica")
    void variasLinhas() {
        modelo.combinar(GATO, linhas("O gato dormia", "no jardim."), linhas("O gato dormia", "no jardim."));
        modelo.combinar(CHUVA, linhas("Quando a noite chegou,", "começou a chover."));

        rodar(false, 1);

        assertEquals(CERTAS.get(GATO), traducoes().getFirst());
        assertEquals(EstadoDoParagrafo.COM_ALERTA, estados().getFirst());
        assertEquals(EstadoDoParagrafo.VALE, estados().get(1));
    }

    @Test
    @DisplayName("inglês: segunda versão e nota do modelo ficam fora; parágrafo só quebrado em linhas continua inteiro")
    void versoesDoIngles() {
        Map<String, List<String>> respostas = new LinkedHashMap<>();
        respostas.put("“Would you like some tea?”", List.of("“Você gostaria de um chá?”", "“Quer um chá?”"));
        respostas.put("The boat left the harbor before sunrise.",
            List.of("O barco deixou o porto antes do amanhecer.", "(Nota: A tradução mantém o tom do original.)"));
        respostas.put("He put the cup down and answered, “Not today.”",
            List.of("“Ele pousou a xícara e respondeu: 'Hoje não.'”", "“Hoje não dá.”"));
        respostas.put("The boat left. Nobody waved.", List.of("O barco partiu.", "Ninguém acenou."));
        respostas.put("When the night came, the rain began to fall on the harbor.",
            List.of("Quando a noite chegou,", "a chuva começou a cair sobre o porto."));
        respostas.put("He walked along the pier until the lamps went out.",
            List.of("Ele andou pelo cais.", "Só parou quando as lâmpadas se apagaram."));
        respostas.put("She read it aloud. (Note: the ship leaves at six.)",
            List.of("Ela leu em voz alta.", "(Nota: o navio parte às seis.)"));
        respostas.put("The captain counted 12 lamps on the pier.",
            List.of("O capitão contou as lâmpadas do cais.", "Eram 12 lâmpadas."));
        respostas.forEach((original, linhas) -> {
            TradutorPort.Resposta resposta = new TradutorPort.Resposta(TradutorPort.Desfecho.TEXTO, linhas);
            modelo.combinar(original, resposta, resposta);
        });
        int quantos = respostas.size();
        AcervoPort.Local ingles = acervo.guardar("Outra série", new Obra("Book", "book.txt", "bb", "UTF-8",
            "2027-01-01T10:00:00-03:00", 0, List.of(), List.of(new Obra.ResumoCapitulo(1, "One", quantos)),
            IdiomaDeOrigem.INGLES), List.of(new Capitulo(1, "One", respostas.keySet().stream()
            .map(original -> new Paragrafo(original, false)).toList())));

        casoDeUso().traduzir(new Pedido(ingles.serie(), ingles.obra(), List.of(1), "modelo-a", false),
            new Ligacao(console::add, passo -> {
            }, () -> false));

        List<ParagrafoTraduzido> prontos = new AcervoEmJson(new ObjectMapper())
            .traducao(ingles.serie(), ingles.obra(), 1).paragrafos();
        assertEquals(List.of("— Você gostaria de um chá?", "O barco deixou o porto antes do amanhecer.",
            "Ele pousou a xícara e respondeu: “Hoje não.”", "O barco partiu. Ninguém acenou.",
            "Quando a noite chegou, a chuva começou a cair sobre o porto.",
            "Ele andou pelo cais. Só parou quando as lâmpadas se apagaram.",
            "Ela leu em voz alta. (Nota: o navio parte às seis.)",
            "O capitão contou as lâmpadas do cais. Eram 12 lâmpadas."),
            prontos.stream().map(ParagrafoTraduzido::texto).toList());
        assertEquals(List.of(false, false, false, true, true, true, true, true),
            prontos.stream().map(pronto -> !pronto.alertas().isEmpty()).toList());
        assertTrue(console.stream().anyMatch(linha -> linha.contains("parágrafo(s) 1, 2, 3")), console.toString());
        assertTrue(console.stream().noneMatch(linha -> linha.contains("chá") || linha.contains("barco")),
            console.toString());
    }

    @Test
    @DisplayName("japonês: as linhas continuam sendo juntadas e avisadas, como antes de haver inglês")
    void versoesDoJapones() {
        modelo.combinar(GATO, linhas("O gato dormia no jardim.", "O gato cochilava no quintal."),
            linhas("O gato dormia no jardim.", "O gato cochilava no quintal."));

        rodar(false, 1);

        assertEquals("O gato dormia no jardim. O gato cochilava no quintal.", traducoes().getFirst());
        assertEquals(EstadoDoParagrafo.COM_ALERTA, estados().getFirst());
    }

    @Test
    @DisplayName("servidor que cai no meio encerra a rodada sem marcar o parágrafo como pendente")
    void servidorCaiu() {
        modelo.combinar(CHUVA, falha(TradutorPort.Desfecho.SEM_SERVIDOR));

        assertEquals(Desfecho.SEM_SERVIDOR, rodar(false, 1).desfecho());
        assertEquals(List.of(EstadoDoParagrafo.VALE, EstadoDoParagrafo.FALTA, EstadoDoParagrafo.FALTA,
            EstadoDoParagrafo.FALTA), estados());
    }

    @Test
    @DisplayName("servidor fora do ar ou com outro modelo não traduz nada")
    void modeloErrado() {
        modelo.carregado = "modelo-b";
        Fim outro = rodar(false, 1);
        assertEquals(Desfecho.OUTRO_MODELO, outro.desfecho());
        assertTrue(outro.mensagem().contains("modelo-b"), outro.mensagem());

        modelo.pronto = false;
        assertEquals(Desfecho.SEM_SERVIDOR, rodar(false, 1).desfecho());
        assertEquals(List.of(), modelo.textos);
    }

    @Test
    @DisplayName("o modelo lê a tradução dos parágrafos anteriores e o nome escolhido, e não lê o que ficou pendente")
    void contexto() {
        rodar(false, 1);
        String comContexto = modelo.instrucoes.get(2);
        assertTrue(comContexto.contains(CERTAS.get(CHUVA)) && comContexto.contains("Kiri"), comContexto);
        assertFalse(modelo.instrucoes.getFirst().contains("Kiri"), "o nome só vai com o parágrafo em que ele aparece");
        assertEquals(List.of(1, 2, 3), acervo.traducao(volume.serie(), volume.obra(), 1).de(4).orElseThrow().contexto());
    }

    @Test
    @DisplayName("o console conta e explica, sem o título e sem nenhum trecho")
    void consoleSemTexto() {
        modelo.combinar(CHUVA, linhas(CHUVA), linhas(CHUVA), linhas(CHUVA));
        rodar(false, 1, 2);

        String tudo = String.join("\n", console);
        assertTrue(tudo.contains("[PENDENTE] parágrafo 2: o modelo devolveu o original sem traduzir."), tudo);
        for (String proibido : List.of("secret", "第", "猫", "雨", "gato", "Kiri", "janela")) {
            assertFalse(tudo.contains(proibido), proibido + " em " + tudo);
        }
    }

    @Test
    @DisplayName("pedido incompleto ou de capítulo que não existe é recusado antes da fila")
    void pedidoErrado() {
        assertThrows(NovelException.class, () -> pedido(false));
        assertThrows(NovelException.class, () -> new Pedido("s", "o", List.of(1), " ", false));
        assertThrows(NovelException.class, () -> casoDeUso().conferir(pedido(false, 1, 9)));
        casoDeUso().conferir(pedido(false, 1, 2));
    }

    @Test
    @DisplayName("tradução que não abre encerra a rodada com o motivo e continua como estava")
    void traducaoIlegivel() throws IOException {
        rodar(false, 1);
        Path arquivo = pasta().resolve("001.json");
        Files.writeString(arquivo, "{ estragado");

        Fim fim = rodar(true, 1);

        assertEquals(Desfecho.FALHOU, fim.desfecho());
        assertTrue(fim.mensagem().contains("Não mexi nela"), fim.mensagem());
        assertEquals("{ estragado", Files.readString(arquivo));
        assertFalse(new AndamentoDaTraducaoUseCase(acervo).volume(volume.serie(), volume.obra(), "modelo-a").getFirst()
            .problema().isEmpty());
    }

    private Fim rodar(boolean refazer, Integer... capitulos) {
        return casoDeUso().traduzir(pedido(refazer, capitulos), new Ligacao(console::add, passo -> {
        }, () -> parar));
    }

    private TraduzirNovelUseCase casoDeUso() {
        return new TraduzirNovelUseCase(acervo, modelo, (idioma, original, traducao) -> Suspeita.NENHUMA);
    }

    private Pedido pedido(boolean refazer, Integer... capitulos) {
        return new Pedido(volume.serie(), volume.obra(), List.of(capitulos), "modelo-a", refazer);
    }

    private void glossario(String nome) {
        acervo.salvarGlossario(volume.serie(), acervo.glossario(volume.serie()).versao(), new Glossario(List.of(
            new Termo("霧", nome, TipoTermo.PESSOA, GeneroPessoa.FEMININO))));
    }

    private List<Linha> linhasDaTela() {
        return new AndamentoDaTraducaoUseCase(new AcervoEmJson(new ObjectMapper()))
            .capitulo(volume.serie(), volume.obra(), 1, "modelo-a").linhas();
    }

    private List<String> traducoes() {
        return linhasDaTela().stream().map(Linha::traducao).toList();
    }

    private List<EstadoDoParagrafo> estados() {
        return linhasDaTela().stream().map(Linha::estado).toList();
    }

    private static List<EstadoDoParagrafo> estados(EstadoDoParagrafo estado, int vezes) {
        return Stream.generate(() -> estado).limit(vezes).toList();
    }

    private Path pasta() {
        return DiretorioBaseKronos.resolver("acervo-novels").resolve(volume.serie()).resolve(volume.obra())
            .resolve("traducao");
    }

    private List<Path> copias() throws IOException {
        Path anteriores = pasta().resolve("anteriores");
        if (Files.notExists(anteriores)) {
            return List.of();
        }
        try (Stream<Path> arquivos = Files.list(anteriores)) {
            return arquivos.toList();
        }
    }
}

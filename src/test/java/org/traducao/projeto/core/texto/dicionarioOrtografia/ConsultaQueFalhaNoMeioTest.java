package org.traducao.projeto.core.texto.dicionarioOrtografia;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: o que sai na legenda quando a consulta ao dicionário falha no meio. A falha
 * chegava igual a "todas as palavras existem": a fala ficava sem acento até reabrir o programa, e o
 * reparo do {@code ão} deixava entrar palavra que não existe.
 *
 * <p>INVARIANTES DO DOMÍNIO: o processo é de mentira, na codificação e no formato do
 * {@code hunspell -a}. Cada caso tem, na mesma execução, a consulta que funciona.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova com a fala que saiu. Nenhum caso depende de haver
 * hunspell na máquina.
 */
@DisplayName("consulta que falha no meio: a palavra fica sem resposta, e nunca conhecida")
class ConsultaQueFalhaNoMeioTest {

    /** O que o dicionário de mentira acusa; palavra fora daqui ele tem. Valor vazio é "sem sugestão". */
    private static final Map<String, String> ACUSADAS = Map.of("fatidico", "fatídico", "minimo", "mínimo",
        "Suberoa", "", "Suberão", "", "Esquadroo", "", "territorio", "território", "xyzw", "");

    /** Um processo do roteiro: recebe as palavras, uma por linha, e escreve a resposta. */
    private interface Roteiro {
        void rodar(BufferedReader entrada, PrintWriter saida, ProcessoFalso processo) throws Exception;
    }

    /** O hunspell que funciona. */
    private static final Roteiro RESPONDE = (entrada, saida, processo) -> {
        saida.println("@(#) International Ispell Version 3.2.06 (but really Hunspell 1.7.0)");
        for (String linha = entrada.readLine(); linha != null; linha = entrada.readLine()) {
            saida.println(respostaPara(linha));
            saida.println();
        }
    };
    /** O processo que morre sem responder. */
    private static final Roteiro MORRE = (entrada, saida, processo) -> processo.saida = 1;
    /** O processo que lê tudo e não responde nunca. */
    private static final Roteiro CALADO = (entrada, saida, processo) -> {
        while (entrada.readLine() != null) {
            processo.lidas++;
        }
        new CountDownLatch(1).await();
    };

    private final Deque<Roteiro> roteiros = new ArrayDeque<>();
    private final List<ProcessoFalso> processos = Collections.synchronizedList(new ArrayList<>());
    /** Quanto cabe na entrada do processo sem ele ler; passou disso, quem escreve espera. */
    private int cabeNaEntrada = 1 << 16;
    /** O processo já respondeu e saiu, e quem escreveu a lista ainda está fechando a escrita. */
    private boolean escritaDemoraAFechar;
    private HunspellDicionarioAdapter dicionario;
    private CorretorOrtograficoLegenda corretor;

    @BeforeEach
    void montar(@org.junit.jupiter.api.io.TempDir Path semDicionarios) {
        dicionario = adaptador(semDicionarios, roteiros);
        corretor = new CorretorOrtograficoLegenda(dicionario);
    }

    /** Adaptador que segue o roteiro, um por consulta; acabou o roteiro, o processo responde. */
    private HunspellDicionarioAdapter adaptador(Path semDicionarios, Deque<Roteiro> seus) {
        return new HunspellDicionarioAdapter("hunspell", "pt_BR", List.of(semDicionarios), comando -> {
            ProcessoFalso p = new ProcessoFalso(seus.isEmpty() ? RESPONDE : seus.removeFirst(), cabeNaEntrada);
            p.escritaDemoraAFechar = escritaDemoraAFechar;
            processos.add(p);
            return p;
        }, 1_000);
    }

    @Test
    @DisplayName("CONTROLE: o processo de mentira responde como o hunspell")
    void oProcessoDeMentiraResponde() {
        assertEquals("Um dia fatídico.", corretor.corrigir("Um dia fatidico."));
        assertEquals("Suberoa chegou.", corretor.corrigir("Suberoa chegou."), "Suberão nao existe");
        assertEquals("O Esquadrão chegou.", corretor.corrigir("O Esquadroo chegou."), "Esquadrão existe");
        assertEquals(0, corretor.totalNaoVerificadas());
    }

    @Test
    @DisplayName("consulta demorada que responde vale: lista grande tem prazo maior, e a escrita pode fechar por ultimo")
    void consultaDemoradaQueRespondeVale() {
        escritaDemoraAFechar = true;
        roteiros.add((entrada, saida, processo) -> {
            Thread.sleep(1_500);
            RESPONDE.rodar(entrada, saida, processo);
        });

        assertTrue(corretor.aquecer(palavras(100)), "o prazo cresce com a lista: cem palavras tem mais que o piso de 1 s");
        assertEquals("Um dia fatídico.", corretor.corrigir("Um dia fatidico."));
        assertEquals(0, corretor.totalNaoVerificadas());
    }

    @Test
    @DisplayName("parada do usuario no meio: a palavra volta a ser perguntada, e o processo nao fica vivo")
    void paradaDoUsuarioNaoGuardaAPalavraComoCerta() throws Exception {
        corretor.corrigir("O reparo terminou.");
        roteiros.add(CALADO);
        List<String> saiu = Collections.synchronizedList(new ArrayList<>());
        List<Boolean> parada = Collections.synchronizedList(new ArrayList<>());
        List<Boolean> continuaDisponivel = Collections.synchronizedList(new ArrayList<>());
        Set<String> doisLotes = new LinkedHashSet<>(List.of("fatidico"));
        doisLotes.addAll(palavras(1_000));
        Thread operacao = new Thread(() -> {
            corretor.aquecer(doisLotes);
            continuaDisponivel.add(dicionario.disponivel());
            saiu.add(corretor.corrigir("Um dia fatidico."));
            parada.add(Thread.currentThread().isInterrupted());
        });
        operacao.start();
        while (processos.size() < 2 || processos.get(1).lidas == 0) {
            Thread.onSpinWait();
        }
        operacao.interrupt();
        operacao.join(TimeUnit.SECONDS.toMillis(30));

        int ateAParada = processos.size();
        assertEquals(List.of("Um dia fatidico."), saiu, "sem resposta a fala fica como esta");
        assertEquals("Um dia fatídico.", corretor.corrigir("Um dia fatidico."),
            "a palavra foi guardada como certa, e nenhuma legenda a corrige mais ate reabrir o programa");
        assertFalse(processos.get(1).isAlive(), "o processo consultado ficou vivo depois da parada");
        assertEquals(2, ateAParada, "depois da parada nenhum processo novo comeca");
        assertEquals(List.of(true), parada, "quem chamou ainda tem de saber que foi parado");
        assertEquals(List.of(true), continuaDisponivel, "parar nao diz nada sobre o dicionario");
    }

    @Test
    @DisplayName("lote que falha no meio do arquivo: so ele fica sem resposta, e e perguntado de novo")
    void loteDoMeioNaoViraSemCorrecao() {
        Set<String> doisLotes = new LinkedHashSet<>(List.of("fatidico"));
        doisLotes.addAll(palavras(799));
        doisLotes.add("minimo");
        roteiros.add(MORRE);

        assertFalse(corretor.aquecer(doisLotes), "um lote nao respondeu: o arquivo nao esta todo na memoria");
        assertEquals(1, dicionario.palavrasMemorizadas(), "so a palavra do lote que respondeu foi guardada");
        assertEquals("O mínimo.", corretor.corrigir("O minimo."));
        assertEquals(2, processos.size(), "CONTROLE: a do lote bom ja estava na memoria");
        assertEquals("Um dia fatídico.", corretor.corrigir("Um dia fatidico."));
    }

    @Test
    @DisplayName("a conferencia do reparo do ão falha: a palavra inventada nao entra")
    void semConferirOReparoNaoEntra() {
        roteiros.add(RESPONDE);
        roteiros.add(MORRE);

        assertEquals("Suberoa Zuno chegou.", corretor.corrigir("Suberoa Zuno chegou."),
            "\"Suberão\" nao existe: entrou porque a consulta que conferia falhou");
        assertEquals(1, corretor.totalNaoVerificadas());
        roteiros.add(MORRE);
        corretor.corrigir("O Esquadroo chegou.");
        assertEquals("O Esquadrão chegou.", corretor.corrigir("O Esquadroo chegou."),
            "CONTROLE: o reparo certo entra quando a conferencia responde");
    }

    @Test
    @DisplayName("o processo acaba antes de a saida ser lida: a lista incompleta nao vale")
    void listaIncompletaNaoVale() {
        roteiros.add((entrada, saida, processo) -> {
            saida.println("@(#) Hunspell");
            saida.println(respostaPara(entrada.readLine()));
            while (entrada.readLine() != null) {
                processo.lidas++;
            }
            processo.encerrar(0);
            new CountDownLatch(1).await();
        });

        assertEquals("O minimo e fatidico.", corretor.corrigir("O minimo e fatidico."), "nada do lote vale");
        assertEquals("O mínimo e fatídico.", corretor.corrigir("O minimo e fatidico."),
            "a segunda palavra nao chegou a ser lida e passou por conhecida");
    }

    @Test
    @DisplayName("leitura ou escrita cortada no meio, com saida normal: o lote nao vale")
    void conversaCortadaNaoVale() {
        roteiros.add((entrada, saida, processo) -> {
            while (entrada.readLine() != null) {
                processo.lidas++;
            }
            saida.println("@(#) Hunspell");
            processo.cortarLeitura = true;
        });
        roteiros.add((entrada, saida, processo) -> {
            entrada.close();
            saida.println("@(#) Hunspell");
        });

        assertEquals("Um dia fatidico.", corretor.corrigir("Um dia fatidico."), "leitura cortada");
        // A pergunta não cabe na entrada: quem escreve ainda está no meio quando ela é fechada.
        int cabia = cabeNaEntrada;
        cabeNaEntrada = 4;
        assertEquals("Um dia fatidico.", corretor.corrigir("Um dia fatidico."), "escrita cortada");
        cabeNaEntrada = cabia;
        assertEquals("Um dia fatídico.", corretor.corrigir("Um dia fatidico."), "a terceira consulta responde");
        assertEquals(2, corretor.totalNaoVerificadas());
    }

    @Test
    @DisplayName("processo que nao le a entrada: a consulta desiste no prazo, em vez de esperar para sempre")
    void processoQueNaoLeNaoPrendeAOperacao() {
        roteiros.add((entrada, saida, processo) -> new CountDownLatch(1).await());
        cabeNaEntrada = 16;
        String fala = "fatidico " + String.join(" ", palavras(30));

        assertEquals(fala, assertTimeoutPreemptively(Duration.ofSeconds(30), () -> corretor.corrigir(fala)));
        assertFalse(processos.getFirst().isAlive(), "o processo travado ficou vivo");
    }

    @Test
    @DisplayName("o aviso sai cada vez que o dicionario para de responder, e diz o prazo esperado")
    void cadaQuedaDeixaUmRegistro() {
        List<String> avisos = Collections.synchronizedList(new ArrayList<>());
        Handler ouvinte = new Handler() {
            @Override
            public void publish(LogRecord r) {
                if (r.getLevel().intValue() >= Level.WARNING.intValue()) {
                    avisos.add(r.getMessage() + " " + java.util.Arrays.toString(r.getParameters()));
                }
            }

            @Override
            public void flush() {
                // tudo fica em memória
            }

            @Override
            public void close() {
                // tudo fica em memória
            }
        };
        Logger log = Logger.getLogger(HunspellDicionarioAdapter.class.getName());
        log.addHandler(ouvinte);
        try {
            corretor.corrigir("O reparo terminou.");
            avisos.clear();
            roteiros.addAll(List.of(MORRE, MORRE, RESPONDE, CALADO));
            corretor.corrigir("Um fatidico.");
            assertEquals(1, avisos.size(), "o dicionario respondia e parou: " + avisos);
            corretor.corrigir("Um fatidico.");
            assertEquals(1, avisos.size(), "continua fora do ar: uma linha por fala encheria o console: " + avisos);
            corretor.corrigir("Um fatidico.");
            corretor.corrigir("O minimo.");
            assertEquals(2, avisos.size(), "voltou e parou outra vez: " + avisos);
            assertTrue(avisos.getLast().contains("não terminou em 1 s"), avisos.getLast());
        } finally {
            log.removeHandler(ouvinte);
        }
    }

    @Test
    @DisplayName("cada fala com palavra sem resposta conta, e a resposta parcial corrige o que sabe")
    void contaFalaSemVerificacao() {
        corretor.corrigir("O minimo.");
        roteiros.addAll(List.of(MORRE, MORRE));

        assertEquals("Um mínimo e fatidico.", corretor.corrigir("Um minimo e fatidico."));
        corretor.corrigir("Outra coisa.");
        corretor.corrigir("O minimo.");

        assertEquals(2, corretor.totalNaoVerificadas(), "a terceira fala ja tinha resposta guardada");
    }

    @Test
    @DisplayName("idioma que falhou no meio nao vira rotulo; idioma que nunca respondeu continua ausente")
    void idiomaQueFalhouNaoRotula(@org.junit.jupiter.api.io.TempDir Path semDicionarios) {
        List<String> doisLotes = new ArrayList<>(List.of("fatal"));
        doisLotes.addAll(palavras(799));
        doisLotes.addAll(List.of("ship", "xyzw"));
        Deque<Roteiro> doIngles = new ArrayDeque<>(List.of(MORRE));
        Deque<Roteiro> doAlemao = new ArrayDeque<>(Collections.nCopies(9, MORRE));
        var classificador = new ClassificadorQuatroIdiomas(new TudoDesconhecido(),
            adaptador(semDicionarios, doIngles), adaptador(semDicionarios, doAlemao));

        Map<String, VeredictoPalavra> r = classificador.classificar(doisLotes);

        assertEquals(VeredictoPalavra.NAO_VERIFICADO, r.get("fatal"), "o lote dela falhou no ingles");
        assertEquals(VeredictoPalavra.RESIDUO_INGLES, r.get("ship"), "CONTROLE: o segundo lote respondeu");
        assertEquals(VeredictoPalavra.DESCONHECIDA, r.get("xyzw"),
            "o alemao nunca respondeu: maquina sem o dicionario dele continua rotulando com os outros");
        doIngles.add(MORRE);
        assertEquals(Map.of("outra", VeredictoPalavra.NAO_VERIFICADO), classificador.classificar(List.of("outra")),
            "o ingles ja respondeu nesta execucao: agora ele falhou, nao esta ausente");
        assertEquals(Map.of("outra", VeredictoPalavra.RESIDUO_INGLES), classificador.classificar(List.of("outra")));
    }

    @Test
    @DisplayName("portugues sem resposta numa palavra: so ela fica sem veredicto")
    void portuguesSemRespostaNumaPalavra(@org.junit.jupiter.api.io.TempDir Path semDicionarios) {
        List<String> doisLotes = new ArrayList<>(palavras(800));
        doisLotes.addAll(List.of("casa", "fatidico"));
        roteiros.add(MORRE);
        var classificador = new ClassificadorQuatroIdiomas(dicionario, dicionario, dicionario);

        Map<String, VeredictoPalavra> r = classificador.classificar(doisLotes);

        assertEquals(VeredictoPalavra.NAO_VERIFICADO, r.get(doisLotes.getFirst()), "o lote dela falhou");
        assertEquals(VeredictoPalavra.PORTUGUES_OK, r.get("casa"));
        assertEquals(VeredictoPalavra.ACENTO_FALTANDO, r.get("fatidico"));
    }

    @Test
    @DisplayName("ingles ou portugues que falhou no meio nao faz a fala portuguesa passar por inglesa")
    void falaPortuguesaNaoPassaPorInglesa(@org.junit.jupiter.api.io.TempDir Path semDicionarios) {
        Deque<Roteiro> doIngles = new ArrayDeque<>(List.of(MORRE));
        var comIngles = new CorretorOrtograficoLegenda(dicionario, adaptador(semDicionarios, doIngles));
        String fala = "minimo territorio fatidico";
        comIngles.aquecerComTextos(List.of(fala, String.join(" ", palavras(900))));

        assertFalse(comIngles.predominantementeInglesa(fala),
            "as tres passaram por inglesas porque o lote delas falhou, e a 3.3 deixaria de acentuar a fala");
        doIngles.add(MORRE);
        assertFalse(comIngles.predominantementeInglesa("Suberoa Esquadroo xyzw"),
            "o portugues recusa as tres e o ingles nao respondeu: sem resposta nao conta como inglesa");
        roteiros.add(MORRE);
        assertFalse(comIngles.predominantementeInglesa("casa bonita nova"),
            "o ingles tem as tres e o portugues nao respondeu: ninguem sabe se a fala e inglesa");
        assertTrue(new CorretorOrtograficoLegenda(new TudoDesconhecido(), adaptador(semDicionarios, doIngles))
            .predominantementeInglesa("casa bonita nova"), "CONTROLE: so o ingles tem as tres");
    }

    /** Palavras distintas que o dicionário de mentira conhece. */
    private static Set<String> palavras(int quantas) {
        Set<String> s = new LinkedHashSet<>();
        for (int i = 0; s.size() < quantas; i++) {
            s.add("casa" + (char) ('a' + i / 676) + (char) ('a' + i / 26 % 26) + (char) ('a' + i % 26));
        }
        return s;
    }

    private static String respostaPara(String linha) {
        String palavra = linha.substring(1);
        String sugestao = ACUSADAS.get(palavra);
        return sugestao == null ? "*" : sugestao.isEmpty() ? "# " + palavra + " 1" : "& " + palavra + " 1 1: " + sugestao;
    }

    /** O português que não tem palavra nenhuma: tudo segue para os outros idiomas. */
    private static final class TudoDesconhecido extends HunspellDicionarioAdapter {
        TudoDesconhecido() {
            super("hunspell", "pt_BR", List.of(), comando -> new ProcessoFalso((entrada, saida, processo) -> {
                saida.println("@(#) Hunspell");
                for (String linha = entrada.readLine(); linha != null; linha = entrada.readLine()) {
                    saida.println("# " + linha.substring(1) + " 1");
                }
            }, 1 << 16), 1_000);
        }
    }

    /** Processo sem programa por trás: o roteiro faz o papel dele. */
    private static final class ProcessoFalso extends Process {

        private final PipedInputStream entrada;
        private final PipedInputStream saidaLida = new PipedInputStream(1 << 16);
        private final PipedOutputStream entradaEscrita;
        private final CountDownLatch fim = new CountDownLatch(1);
        private final Thread programa;
        private volatile boolean cortarLeitura;
        private volatile boolean escritaDemoraAFechar;
        private volatile int lidas;
        private volatile int saida;

        ProcessoFalso(Roteiro roteiro, int cabeNaEntrada) throws IOException {
            entrada = new PipedInputStream(cabeNaEntrada);
            entradaEscrita = new PipedOutputStream(entrada);
            PipedOutputStream saidaEscrita = new PipedOutputStream(saidaLida);
            programa = new Thread(() -> {
                try (BufferedReader leitura = new BufferedReader(new InputStreamReader(entrada, StandardCharsets.UTF_8));
                     PrintWriter escrita = new PrintWriter(saidaEscrita, true, StandardCharsets.UTF_8)) {
                    roteiro.rodar(leitura, escrita, this);
                } catch (Exception encerrado) {
                    saida = 1;
                } finally {
                    fim.countDown();
                }
            }, "processo-de-mentira");
            programa.setDaemon(true);
            programa.start();
        }

        /** O sistema diz que acabou, mas a saída ainda não foi toda entregue. */
        private void encerrar(int codigo) {
            saida = codigo;
            fim.countDown();
        }

        @Override
        public OutputStream getOutputStream() {
            return new FilterOutputStream(entradaEscrita) {
                @Override
                public void write(byte[] origem, int inicio, int quantos) throws IOException {
                    out.write(origem, inicio, quantos);
                }

                @Override
                public void close() throws IOException {
                    super.close();
                    if (escritaDemoraAFechar) {
                        try {
                            fim.await();
                            Thread.sleep(100);
                        } catch (InterruptedException e) {
                            throw new IOException(e);
                        }
                    }
                }
            };
        }

        @Override
        public InputStream getInputStream() {
            return new InputStream() {
                @Override
                public int read() throws IOException {
                    byte[] um = new byte[1];
                    return read(um, 0, 1) < 0 ? -1 : um[0] & 0xFF;
                }

                @Override
                public int read(byte[] destino, int inicio, int quantos) throws IOException {
                    int lidos = saidaLida.read(destino, inicio, quantos);
                    if (lidos < 0 && cortarLeitura) {
                        throw new IOException("cortado");
                    }
                    return lidos;
                }
            };
        }

        @Override
        public InputStream getErrorStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public int waitFor() throws InterruptedException {
            fim.await();
            return saida;
        }

        @Override
        public boolean waitFor(long prazo, TimeUnit unidade) throws InterruptedException {
            return fim.await(prazo, unidade);
        }

        @Override
        public int exitValue() {
            if (fim.getCount() > 0) {
                throw new IllegalThreadStateException("ainda roda");
            }
            return saida;
        }

        @Override
        public boolean isAlive() {
            return fim.getCount() > 0;
        }

        @Override
        public void destroy() {
            saida = 1;
            programa.interrupt();
            fim.countDown();
        }

        @Override
        public Process destroyForcibly() {
            destroy();
            return this;
        }
    }
}

package org.traducao.projeto.core.texto;

import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: guarda o que um módulo mandou para o console e para o log, mensagem por
 * mensagem, para os testes cobrarem que fala, resposta do modelo e causa citadas não partem a linha.
 * Ler o console como um texto só não serve: a quebra que veio da citação ficaria igual à do fim da
 * mensagem.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada {@code println} é uma mensagem; o log é o do pacote da classe dada e
 * leva os valores junto; quem abre fecha, e o {@code System.out} volta ao anterior.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: mensagem ausente ou com caractere de controle reprova o
 * teste, mostrando tudo o que foi capturado.
 */
public final class SaidaCapturada implements AutoCloseable {

    /** Quebra de linha de verdade, seguida de um pedaço que imita mensagem do sistema. */
    public static final String PEDACO = (char) 0x0A + "[ERRO] Pasta de entrada inválida";
    /** Como {@link #PEDACO} tem de aparecer na linha publicada. */
    public static final String PEDACO_NA_LINHA = "\\" + "u000A[ERRO] Pasta de entrada inválida";
    /** Separador de linha Unicode: não é espaço para o Java, e por isso passa por quem só junta espaços. */
    public static final String SEPARADOR = String.valueOf((char) 0x2028);
    /** Como {@link #SEPARADOR} tem de aparecer na linha publicada. */
    public static final String SEPARADOR_NA_LINHA = "\\" + "u2028";

    private static final String CORES = (char) 27 + "\\[[0-9;]*m";

    private final PrintStream anterior = System.out;
    private final Logger pacote;
    private final List<String> console = Collections.synchronizedList(new ArrayList<>());
    private final List<String> log = Collections.synchronizedList(new ArrayList<>());
    private final Handler ouvinte = new Handler() {
        /** {@inheritDoc} Guarda o registro com os valores, que é onde o texto citado costuma ir. */
        @Override
        public void publish(LogRecord registro) {
            if (registro != null) {
                Object[] valores = registro.getParameters();
                log.add(registro.getMessage() + (valores == null ? "" : " " + Arrays.toString(valores)));
            }
        }

        /** {@inheritDoc} Nada a descarregar. */
        @Override
        public void flush() {
            // tudo fica em memória
        }

        /** {@inheritDoc} Nada a fechar. */
        @Override
        public void close() {
            // tudo fica em memória
        }
    };

    /**
     * PROPÓSITO DE NEGÓCIO: começa a guardar o console e o log do módulo em teste.
     * <p>INVARIANTES DO DOMÍNIO: o log é o do pacote da classe, em todos os níveis ligados.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public SaidaCapturada(Class<?> classeDoPacote) {
        pacote = Logger.getLogger(classeDoPacote.getPackageName());
        ouvinte.setLevel(Level.ALL);
        pacote.addHandler(ouvinte);
        System.setOut(new PrintStream(OutputStream.nullOutputStream(), true, StandardCharsets.UTF_8) {
            /** {@inheritDoc} Guarda a mensagem inteira, com as quebras que ela trouxer. */
            @Override
            public void println(String mensagem) {
                console.add(String.valueOf(mensagem));
            }
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mensagem do console com o trecho dado, já conferida.
     * <p>INVARIANTES DO DOMÍNIO: todas as que têm o trecho são conferidas; volta a primeira, sem cores.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma mensagem, ou mensagem partida, reprova.
     */
    public String linha(String trecho) {
        return primeira("console", console, trecho);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o registro do log com o trecho dado, já conferido.
     * <p>INVARIANTES DO DOMÍNIO: todos os que têm o trecho são conferidos (a nova tentativa repete o
     * registro); volta o primeiro, com os valores no fim do texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhum registro, ou registro partido, reprova.
     */
    public String registro(String trecho) {
        return primeira("log", log, trecho);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tudo o que saiu até agora, para provar que um texto não apareceu em lugar nenhum.
     * <p>INVARIANTES DO DOMÍNIO: junta o console e o log, com os valores dos registros.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nada guardado, devolve texto vazio.
     */
    public String tudo() {
        synchronized (log) {
            return String.join("\n", console) + "\n" + String.join("\n", log);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha as mensagens com o trecho e cobra que cada uma seja uma linha só.
     * <p>INVARIANTES DO DOMÍNIO: na ordem em que saíram.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova com tudo o que foi capturado naquela saída.
     */
    private static String primeira(String saida, List<String> mensagens, String trecho) {
        List<String> copia;
        synchronized (mensagens) {
            copia = List.copyOf(mensagens);
        }
        List<String> achadas = copia.stream().filter(m -> m.replaceAll(CORES, "").contains(trecho))
            .map(SaidaCapturada::umaLinhaSo).toList();
        assertFalse(achadas.isEmpty(), () -> saida + ": nenhuma mensagem com \"" + trecho + "\" em " + copia);
        return achadas.getFirst();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cobra que a mensagem seja uma linha só e a devolve sem as cores, que também
     * são caractere de controle.
     * <p>INVARIANTES DO DOMÍNIO: não usa o utilitário de produção para decidir o que parte a linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova mostrando a mensagem recebida.
     */
    public static String umaLinhaSo(String mensagem) {
        String semCores = mensagem.replaceAll(CORES, "");
        assertTrue(semCores.codePoints().noneMatch(SaidaCapturada::parteALinha),
            () -> "caractere que parte a linha em <" + semCores + ">");
        return semCores;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o caractere quebraria a linha ou mexeria no terminal.
     * <p>INVARIANTES DO DOMÍNIO: controles C0 e C1, os dois separadores Unicode e os invisíveis de formatação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean parteALinha(int codigo) {
        return codigo < 0x20 || (codigo >= 0x7F && codigo <= 0x9F) || codigo == 0x2028 || codigo == 0x2029
            || Character.getType(codigo) == Character.FORMAT;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve o console e o log como estavam.
     * <p>INVARIANTES DO DOMÍNIO: depois disto nada mais é guardado, e o que já foi continua legível.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @Override
    public void close() {
        System.setOut(anterior);
        pacote.removeHandler(ouvinte);
    }
}

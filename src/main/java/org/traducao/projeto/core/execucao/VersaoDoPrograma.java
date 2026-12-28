package org.traducao.projeto.core.execucao;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: diz qual KRONOS produziu um resultado. Sem isso, uma tradução ruim de três semanas
 * atrás não se distingue de um defeito que já foi consertado.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>a versão é o commit do Git no momento da compilação (tarefa {@code gerarVersao} do
 *       {@code build.gradle}), nunca um número escrito à mão;</li>
 *   <li>código com alteração ainda não salva no Git leva {@code -alterado}: o commit sozinho mentiria;</li>
 *   <li>nunca é vazia nem nula: sem Git na compilação vale {@code desconhecida}.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo de versão ausente, ilegível ou com conteúdo inesperado vira
 * {@code desconhecida}, com aviso no log; o programa segue.
 */
public final class VersaoDoPrograma {

    /** O que se grava quando não dá para saber o commit. */
    public static final String DESCONHECIDA = "desconhecida";

    private static final Logger log = LoggerFactory.getLogger(VersaoDoPrograma.class);
    private static final String ARQUIVO = "/kronos-versao.properties";
    private static final String ALTERADO = "-alterado";
    private static final Pattern COMMIT = Pattern.compile("([0-9a-f]{7,10})[0-9a-f]{0,30}(" + ALTERADO + ")?");

    private static volatile String atual = ler();

    private VersaoDoPrograma() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: informa a versão a quem grava um registro.
     *
     * <p>INVARIANTES DO DOMÍNIO: a mesma durante toda a vida do processo, salvo recarga em desenvolvimento.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public static String atual() {
        return atual;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: aceita só o que tem cara de commit.
     *
     * <p>INVARIANTES DO DOMÍNIO: o valor vai para o dataset público; texto livre não passa. O commit inteiro, de 40
     * letras, sai com as 10 primeiras: é o tamanho que o build usa, e o dataset recusa sequência longa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo, vazio ou fora do formato devolve {@link #DESCONHECIDA}.
     */
    static String validar(String lida) {
        Matcher commit = COMMIT.matcher(lida == null ? "" : lida.strip());
        return commit.matches() ? commit.group(1) + (commit.group(2) == null ? "" : ALTERADO) : DESCONHECIDA;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: declara que o código em execução já não é o que foi compilado (recarga a quente).
     *
     * <p>INVARIANTES DO DOMÍNIO: repetir não acumula marcas; {@link #DESCONHECIDA} continua como está.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não falha.
     */
    static void marcarAlterada() {
        atual = comAlteracao(atual);
    }

    static String comAlteracao(String versao) {
        return DESCONHECIDA.equals(versao) || versao.endsWith(ALTERADO) ? versao : versao + ALTERADO;
    }

    private static String ler() {
        try (InputStream entrada = VersaoDoPrograma.class.getResourceAsStream(ARQUIVO)) {
            if (entrada == null) {
                log.warn("Sem {} no programa: os registros vao dizer versao {}.", ARQUIVO, DESCONHECIDA);
                return DESCONHECIDA;
            }
            Properties propriedades = new Properties();
            propriedades.load(entrada);
            return validar(propriedades.getProperty("versao"));
        } catch (IOException | IllegalArgumentException e) {
            log.warn("Nao foi possivel ler {}: {}", ARQUIVO, e.getMessage());
            return DESCONHECIDA;
        }
    }
}

package org.traducao.projeto.core.presentation.ui;

/**
 * Cores ANSI compartilhadas entre o prompt interativo e os loggers de console do
 * projeto. Usar apenas caracteres ASCII nos textos do prompt evita problemas de
 * encoding no console do Windows (cp1252 vs UTF-8).
 */
public final class AnsiCores {

    public static final String RESET = "\u001B[0m";
    public static final String BOLD = "\u001B[1m";
    public static final String DIM = "\u001B[2m";

    public static final String RED = "\u001B[31m";
    public static final String GREEN = "\u001B[32m";
    public static final String YELLOW = "\u001B[33m";
    public static final String BLUE = "\u001B[34m";
    public static final String MAGENTA = "\u001B[35m";
    public static final String CYAN = "\u001B[36m";
    public static final String WHITE = "\u001B[37m";

    /**
     * Azul claro. O {@link #BLUE} comum fica quase preto sobre o fundo padrão do terminal do
     * Windows; este é legível. O painel web só pinta os códigos do mapa de cores de
     * {@code ansiParaHtml} (app.js): cor nova aqui precisa entrar lá.
     */
    public static final String BRIGHT_BLUE = (char) 0x1B + "[94m";

    private AnsiCores() {}

    public static String colorir(String texto, String cor) {
        return cor + texto + RESET;
    }

    public static String colorir(String texto, String cor, boolean negrito) {
        return (negrito ? BOLD : "") + cor + texto + RESET;
    }
}

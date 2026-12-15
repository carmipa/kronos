package org.traducao.projeto.legenda.domain;

/**
 * PROPÓSITO DE NEGÓCIO: representa, como dado imutável do módulo compartilhado
 * {@code legenda}, um único evento (linha) de uma legenda — seu índice de ordem, o
 * tipo de linha (ex.: {@code Dialogue}), o estilo, o prefixo estrutural e o texto
 * visível — servindo de unidade que leitores, escritores e regras percorrem.
 *
 * <p>INVARIANTES DO DOMÍNIO: é um {@code record} — os cinco componentes são fixados na
 * construção; igualdade e hash derivam de todos eles. Não há validação: qualquer valor,
 * inclusive {@code null} em {@code texto} ou nos demais campos de texto, é aceito.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o record não lança nem sanitiza; consultas sobre
 * campos nulos são tratadas pelos próprios métodos ({@link #temTexto()} devolve
 * {@code false} para {@code texto} nulo). Nenhuma responsabilidade de I/O ou tradução
 * vive aqui.
 *
 * @param indice posição ordinal do evento dentro da legenda
 * @param tipoLinha tipo da linha (ex.: {@code Dialogue}), base de {@link #isDialogo()}
 * @param estilo nome do estilo associado ao evento
 * @param prefixo prefixo estrutural da linha, preservado na reescrita
 * @param texto texto visível do evento; pode ser {@code null}
 */
public record EventoLegenda(
    int indice,
    String tipoLinha,
    String estilo,
    String prefixo,
    String texto
) {
    /**
     * PROPÓSITO DE NEGÓCIO: informa se o evento carrega texto (mesmo que vazio),
     * distinguindo-o de um evento sem conteúdo textual definido.
     * <p>INVARIANTES DO DOMÍNIO: considera presença por não-nulidade de {@code texto};
     * string vazia {@code ""} conta como presente.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code texto} nulo devolve {@code false}, sem lançar.
     */
    public boolean temTexto() {
        return texto != null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: identifica se o evento é uma linha de diálogo, o tipo que
     * concentra o texto traduzível de uma legenda.
     * <p>INVARIANTES DO DOMÍNIO: verdadeiro somente quando {@code tipoLinha} é exatamente
     * {@code "Dialogue"} (comparação sensível a maiúsculas/minúsculas).
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@code tipoLinha} nulo devolve {@code false}
     * (a comparação parte da constante literal), sem lançar.
     */
    public boolean isDialogo() {
        return "Dialogue".equals(tipoLinha);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: produz uma cópia do evento com o texto substituído,
     * preservando índice, tipo, estilo e prefixo — usado ao aplicar uma tradução ou
     * correção sem mutar o evento original.
     * <p>INVARIANTES DO DOMÍNIO: retorna sempre uma nova instância; os demais quatro
     * componentes são copiados sem alteração; a instância atual permanece intacta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aceita {@code novoTexto} nulo sem lançar,
     * gerando um evento cujo {@link #temTexto()} passará a ser {@code false}.
     */
    public EventoLegenda comTexto(String novoTexto) {
        return new EventoLegenda(indice, tipoLinha, estilo, prefixo, novoTexto);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a regra única da quebra de linha crua, isto é, o caractere de verdade
     * (LF, CR ou CRLF) dentro do texto de uma fala, e não a marca {@code \N}. No {@code .ass} o
     * evento é uma linha só: gravada como está, a quebra encerra a linha e o resto da fala some da
     * tela sem aviso. Quem grava, quem confere o que foi gravado e quem compara a estrutura da
     * tradução com a do original consultam esta regra.
     *
     * <p>INVARIANTES DO DOMÍNIO: a quebra no meio do texto vira {@code \N}, uma marca por quebra
     * (CRLF conta como uma só). A quebra na ponta do texto é descartada: ali ela não separa texto
     * nenhum, e convertê-la acrescentaria uma linha em branco que desloca a fala na tela. É o caso
     * do arquivo com o fim de linha dobrado (CR, CR, LF), em que cada fala chega do leitor com um CR
     * no fim. A marca {@code \N} que já estava no texto não é tocada, nem dupla, nem na ponta. Texto
     * sem CR nem LF volta como a mesma instância. Não altera o evento: {@link #comTexto} continua
     * guardando o texto como o recebe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo devolve nulo; texto só de quebras devolve vazio; nunca
     * lança.
     */
    public static String semQuebraCrua(String texto) {
        if (texto == null || (texto.indexOf('\n') < 0 && texto.indexOf('\r') < 0)) {
            return texto;
        }
        int inicio = 0;
        int fim = texto.length();
        while (inicio < fim && ehQuebraCrua(texto.charAt(inicio))) {
            inicio++;
        }
        while (fim > inicio && ehQuebraCrua(texto.charAt(fim - 1))) {
            fim--;
        }
        return texto.substring(inicio, fim)
            .replace("\r\n", "\\N").replace("\r", "\\N").replace("\n", "\\N");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o caractere é uma quebra de linha de verdade.
     * <p>INVARIANTES DO DOMÍNIO: só LF e CR; os outros separadores de linha do Unicode não encerram a
     * linha para os leitores da legenda e ficam de fora.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean ehQuebraCrua(char c) {
        return c == '\n' || c == '\r';
    }
}

package org.traducao.projeto.legenda.domain;

import java.nio.file.Path;
import java.util.Locale;

/**
 * PROPÓSITO DE NEGÓCIO: a leitura de legendas em imagem grava {@code Ep.parcial.ass} enquanto há fala por
 * revisar. As telas que recebem uma pasta de legendas perguntam aqui se um arquivo ainda espera essa revisão,
 * para ele não ser traduzido por engano junto com os outros.
 *
 * <p>INVARIANTES DO DOMÍNIO: a regra do nome tem este dono só. {@code Ep_PT-BR.parcial.ass} é a tradução
 * incompleta da tela 2.1, tem o tratamento dela e não é alcançada; {@code Ep_PT-BR_Track3.parcial.ass} é
 * legenda lida de imagens de um vídeo que já tinha PT-BR no nome, e é alcançada. O nome sozinho não basta:
 * quem só renomeia o arquivo leva junto a {@link #FALA_NAO_LIDA}, que se confere no texto.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: só responde perguntas; não lê disco e não lança. Texto nulo não tem marca.
 */
public final class LegendaDeOcrPendente {

    /** Escrita no lugar da fala que o OCR não conseguiu ler. */
    public static final String FALA_NAO_LIDA = "[FALA NÃO LIDA]";

    /** Final do nome de legenda que não está pronta: a lida de imagens por revisar e a tradução incompleta da 2.1. */
    public static final String FINAL_PARCIAL = ".parcial.ass";

    private static final String FINAL_DA_TRADUCAO = "_pt-br" + FINAL_PARCIAL;

    private LegendaDeOcrPendente() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz, só pelo nome, se o arquivo é uma legenda lida de imagens ainda por revisar.
     *
     * <p>INVARIANTES DO DOMÍNIO: não distingue maiúsculas; vale o final do nome, nunca o meio.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho sem nome (a raiz do disco) devolve {@code false}.
     */
    public static boolean peloNome(Path arquivo) {
        Path nomeDoArquivo = arquivo.getFileName();
        if (nomeDoArquivo == null) {
            return false;
        }
        String nome = nomeDoArquivo.toString().toLowerCase(Locale.ROOT);
        return nome.endsWith(FINAL_PARCIAL) && !nome.endsWith(FINAL_DA_TRADUCAO);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome que o arquivo passa a ter depois de revisado, para as mensagens dizerem
     * exatamente o que fazer.
     *
     * <p>INVARIANTES DO DOMÍNIO: tira só o {@code .parcial} do final.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome que não termina em {@code .parcial.ass} volta como veio.
     */
    public static String nomeDepoisDaRevisao(Path arquivo) {
        String nome = String.valueOf(arquivo.getFileName());
        return nome.toLowerCase(Locale.ROOT).endsWith(FINAL_PARCIAL)
            ? nome.substring(0, nome.length() - FINAL_PARCIAL.length()) + ".ass" : nome;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a instrução que as telas dão quando recebem uma legenda ainda por revisar. É uma
     * frase só, para nenhuma delas ensinar a renomear o arquivo sem revisar.
     *
     * <p>INVARIANTES DO DOMÍNIO: quem dá o nome final é a tela 1.5, ao gravar a última fala decidida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o mesmo de {@link #nomeDepoisDaRevisao}.
     */
    public static String comoTerminar(Path arquivo) {
        return "Termine a revisão na tela 1.5: quando a última fala for decidida, ela grava "
            + nomeDepoisDaRevisao(arquivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: pega o arquivo que foi renomeado sem ser revisado.
     *
     * <p>INVARIANTES DO DOMÍNIO: olha só as linhas que aparecem na tela; comentário não conta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem texto é ignorada.
     */
    public static boolean temFalaNaoLida(DocumentoLegenda documento) {
        return documento.eventos().stream()
            .anyMatch(evento -> evento.isDialogo() && evento.temTexto() && evento.texto().contains(FALA_NAO_LIDA));
    }
}

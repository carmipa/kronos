package org.traducao.projeto.legendasExtracao.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.legendasExtracao.domain.FaixaLegenda;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: acusa a legenda que ficou com menos falas do que o vídeo declara para a faixa, o
 * sinal de que ela saiu de uma cópia incompleta. Sem isso a legenda curta fica na pasta como "já existe", e a
 * falta só aparece assistindo ao fim do episódio.
 *
 * <p>INVARIANTES DO DOMÍNIO: só avisa, nunca apaga nem recusa: quem edita a legenda à mão também a encurta. Ter
 * mais falas do que o declarado é normal, porque o número do vídeo não conta os comentários do ASS.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: número não declarado, formato de imagem ou arquivo ilegível não geram
 * aviso; nunca lança.
 */
final class ConferenciaDeFalas {

    private static final Logger log = LoggerFactory.getLogger(ConferenciaDeFalas.class);
    private static final Pattern FALA_ASS = Pattern.compile("(?m)^(Dialogue|Comment):");
    private static final Pattern FALA_SRT = Pattern.compile("-->");

    private ConferenciaDeFalas() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a frase de aviso, com os dois números e o que fazer em cada caso.
     *
     * <p>INVARIANTES DO DOMÍNIO: a que já estava na pasta pode ter sido editada, e o conselho começa por aí; a
     * que saiu agora só fica curta por defeito do vídeo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada a dizer é {@link Optional#empty()}; nunca lança.
     */
    static Optional<String> aviso(Path legenda, FaixaLegenda faixa, FormatoLegenda formato, boolean jaExistia) {
        if (formato == FormatoLegenda.PGS) {
            return Optional.empty();
        }
        long falas;
        try {
            // Só marcas ASCII interessam; sem os zeros, uma legenda regravada em UTF-16 também é contada.
            String texto = Files.readString(legenda, StandardCharsets.ISO_8859_1).replace("\0", "");
            falas = (formato == FormatoLegenda.ASS ? FALA_ASS : FALA_SRT).matcher(texto).results().count();
        } catch (IOException e) {
            log.warn("Não foi possível contar as falas de {}: {}", legenda, e.toString());
            return Optional.empty();
        }
        if (falas >= faixa.falasDeclaradas()) {
            return Optional.empty();
        }
        String numeros = String.format(Locale.of("pt", "BR"), "%s tem %,d %s e o vídeo declara %,d. ",
            legenda.getFileName(), falas, falas == 1 ? "fala" : "falas", faixa.falasDeclaradas());
        return Optional.of(numeros + (jaExistia
            ? "Se ela não foi editada nem passou pela 1.3, apague-a e extraia de novo."
            : "O vídeo pode estar danificado: confira o fim do episódio e, se faltar fala, baixe-o de novo."));
    }
}

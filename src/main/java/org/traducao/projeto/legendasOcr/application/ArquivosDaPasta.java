package org.traducao.projeto.legendasOcr.application;

import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.legenda.domain.LegendaDeOcrPendente;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: acha as legendas em imagem de uma pasta e diz que nome a legenda de cada uma teria.
 * A lista que a tela mostra e a rodada que converte perguntam aqui, para não discordarem.
 *
 * <p>INVARIANTES DO DOMÍNIO: olha só os arquivos da própria pasta, sem entrar nas de dentro. A ordem é a do
 * nome da legenda, com o arquivo do Blu-ray antes do de DVD.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não existe ou não abre lança {@code ConversaoOcrException}.
 * Pasta sem legenda em imagem devolve lista vazia.
 */
final class ArquivosDaPasta {

    private static final String FINAL_DA_PARCIAL =
        LegendaDeOcrPendente.FINAL_PARCIAL.substring(0, LegendaDeOcrPendente.FINAL_PARCIAL.lastIndexOf('.'));

    private ArquivosDaPasta() {
    }

    /** As legendas em imagem de uma pasta, ou o próprio arquivo quando {@code entrada} é um só. */
    static List<Path> em(Path entrada) {
        if (!Files.exists(entrada)) {
            throw new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO,
                "Não achei " + entrada + ". Confira se a pasta existe e se o disco está ligado");
        }
        try (Stream<Path> caminhos = Files.isDirectory(entrada) ? Files.list(entrada) : Stream.of(entrada)) {
            return caminhos.filter(Files::isRegularFile)
                .filter(arquivo -> TipoImagem.doArquivo(arquivo.getFileName().toString()).isPresent())
                .sorted(Comparator.comparing(ArquivosDaPasta::chave).thenComparing(ArquivosDaPasta::tipo)).toList();
        } catch (IOException | UncheckedIOException e) {
            throw naoAbriu(entrada, e);
        }
    }

    /** Quantas pastas há dentro desta. Os arquivos delas não entram na lista, e a tela diz isso. */
    static int pastasDentro(Path entrada) {
        if (!Files.isDirectory(entrada)) {
            return 0;
        }
        try (Stream<Path> caminhos = Files.list(entrada)) {
            return (int) caminhos.filter(Files::isDirectory).count();
        } catch (IOException | UncheckedIOException e) {
            throw naoAbriu(entrada, e);
        }
    }

    private static ConversaoOcrException naoAbriu(Path pasta, Exception e) {
        return new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO, MotivoDaFalha.aoLerPasta(pasta, e), e);
    }

    /** Nome da legenda sem a extensão, em minúsculas: o Windows não distingue maiúscula em nome de arquivo. */
    static String chave(Path arquivo) {
        return tipo(arquivo).semExtensao(arquivo.getFileName().toString()).toLowerCase(Locale.ROOT);
    }

    static TipoImagem tipo(Path arquivo) {
        return TipoImagem.doArquivo(arquivo.getFileName().toString()).orElseThrow();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: recusa o nome que daria uma legenda confundida com outra coisa.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code .parcial} é o final da legenda por revisar; {@code _PT-BR}, o da já
     * traduzida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome que serve devolve vazio.
     */
    static Optional<String> nomeReservado(Path arquivo) {
        String nome = chave(arquivo);
        String oQueE = nome.endsWith(FINAL_DA_PARCIAL) ? ".parcial, que é o final da legenda por revisar"
            : nome.endsWith("_pt-br") ? "_PT-BR, que é o final da legenda já traduzida" : null;
        return Optional.ofNullable(oQueE)
            .map(motivo -> "o nome termina em " + motivo + ". Renomeie e converta de novo");
    }
}

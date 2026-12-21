package org.traducao.projeto.legendasOcr.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.legenda.domain.LegendaDeOcrPendente;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort.Rodada;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: os dois nomes que a legenda de um arquivo pode ter na pasta de saída, e a gravação
 * num deles.
 *
 * <p>INVARIANTES DO DOMÍNIO: editado qualquer um dos dois fora daqui, nenhum muda. Com fala por revisar sai a
 * parcial; sem nenhuma, a definitiva, e a parcial deixa a pasta. Quem grava pergunta pela edição outra vez na
 * hora, porque a pessoa pode salvar enquanto o OCR trabalha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: legenda editada lança com {@code LEGENDA_EDITADA}. Não conseguir tirar a
 * parcial antiga é aviso, porque a definitiva já está gravada.
 */
record SaidaDaLegenda(Path definitiva, Path parcial, Rodada rodada) {

    private static final Logger log = LoggerFactory.getLogger(SaidaDaLegenda.class);

    static SaidaDaLegenda de(Path entrada, Path pasta, Rodada rodada) {
        String arquivo = entrada.getFileName().toString();
        String nome = TipoImagem.doArquivo(arquivo).orElseThrow().semExtensao(arquivo);
        return new SaidaDaLegenda(pasta.resolve(nome + ".ass"),
            pasta.resolve(nome + LegendaDeOcrPendente.FINAL_PARCIAL), rodada);
    }

    /** A legenda que está na pasta agora. Com as duas, é a parcial, que é a da última conversão. */
    Optional<Path> atual() {
        return Stream.of(parcial, definitiva).filter(Files::exists).findFirst();
    }

    /** O que dizer da legenda que alguém editou; vazio quando dá para gravar. */
    Optional<String> edicao() {
        return edicao(definitiva, "Se faltar algo nela, continue no editor; para converter de novo, tire-a da pasta")
            .or(() -> edicao(parcial, "Termine a revisão no editor e renomeie para "
                + LegendaDeOcrPendente.nomeDepoisDaRevisao(parcial) + ", ou tire-a da pasta"));
    }

    private Optional<String> edicao(Path legenda, String oQueFazer) {
        return rodada.foiMudada(legenda) ? Optional.of("já existe " + legenda.getFileName()
            + ", talvez revisada por você; não mexi nela. " + oQueFazer) : Optional.empty();
    }

    void exigirSemEdicao() {
        edicao().ifPresent(motivo -> {
            throw new ConversaoOcrException(CausaFalha.LEGENDA_EDITADA, motivo);
        });
    }

    void gravar(LegendaEscrita legenda, Consumer<String> aviso) {
        exigirSemEdicao();
        int pendentes = legenda.pendentes();
        Path destino = pendentes == 0 ? definitiva : parcial;
        Optional<Path> copia = rodada.gravar(legenda.documento(), destino);
        aviso.accept(pendentes == 0 ? "Legenda gravada: " + definitiva.getFileName()
            : "Legenda com " + (pendentes == 1 ? "1 fala" : pendentes + " falas") + " para revisar: "
                + parcial.getFileName());
        copia.ifPresent(onde -> aviso.accept(
            "Já havia uma " + destino.getFileName() + "; guardei a anterior em " + onde));
        if (pendentes == 0) {
            tirarParcial(aviso);
        } else if (Files.exists(definitiva)) {
            aviso.accept("Atenção: " + definitiva.getFileName()
                + " é de uma conversão anterior e continua na pasta sem mudança");
        }
    }

    private void tirarParcial(Consumer<String> aviso) {
        try {
            rodada.retirar(parcial).ifPresent(copia -> aviso.accept(
                "Tirei da pasta a " + parcial.getFileName() + " antiga; ela está em " + copia));
        } catch (ConversaoOcrException e) {
            log.warn("Legenda parcial antiga continua na pasta: {}", parcial.getFileName(), e);
            aviso.accept("A " + parcial.getFileName() + " antiga continua na pasta: " + e.getMessage());
        }
    }
}

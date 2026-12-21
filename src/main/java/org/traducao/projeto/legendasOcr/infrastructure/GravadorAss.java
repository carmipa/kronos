package org.traducao.projeto.legendasOcr.infrastructure;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.CopiaDaLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: grava a legenda com o mesmo escritor das outras telas e confere, lendo de volta,
 * se o que ficou no disco é o que foi montado.
 *
 * <p>INVARIANTES DO DOMÍNIO: a conferência é feita num rascunho ao lado; o nome final só aparece com o
 * arquivo já conferido. Legenda igual à que está na pasta não gera cópia nem é regravada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@code ConversaoOcrException} com a causa {@code GRAVACAO}. O rascunho é
 * apagado e o arquivo que já existia continua inteiro.
 */
@ApplicationScoped
public class GravadorAss implements GravadorLegendaPort {

    private static final String TELA = "legendas-ocr";

    private final EscritorLegendaAss escritor;
    private final LeitorLegendaAss leitor;

    public GravadorAss(EscritorLegendaAss escritor, LeitorLegendaAss leitor) {
        this.escritor = escritor;
        this.leitor = leitor;
    }

    @Override
    public Optional<Path> gravar(DocumentoLegenda documento, Path destino) {
        Path rascunho = destino.resolveSibling(destino.getFileName() + ".conferindo");
        try {
            try {
                escritor.escrever(rascunho, documento);
                if (!documento.equals(leitor.ler(rascunho))) {
                    throw new ConversaoOcrException(CausaFalha.GRAVACAO,
                        "A legenda lida de volta do disco saiu diferente da montada");
                }
                if (Files.exists(destino) && Files.mismatch(rascunho, destino) == -1) {
                    return Optional.empty();
                }
                Optional<Path> copia = copiar(destino, "conversao");
                ArquivoAtomicoUtil.substituirAtomico(rascunho, destino);
                return copia;
            } finally {
                Files.deleteIfExists(rascunho);
            }
        } catch (IOException e) {
            throw new ConversaoOcrException(CausaFalha.GRAVACAO,
                "Não consegui gravar " + destino + ": " + MotivoDaFalha.doSistema(e), e);
        } catch (ArquivoLegendaException e) {
            throw new ConversaoOcrException(CausaFalha.GRAVACAO, e.getMessage(), e);
        }
    }

    @Override
    public Optional<Path> retirar(Path legenda) {
        try {
            Optional<Path> copia = copiar(legenda, "parcial-antiga");
            Files.deleteIfExists(legenda);
            return copia;
        } catch (IOException e) {
            throw new ConversaoOcrException(CausaFalha.GRAVACAO,
                "Não consegui tirar " + legenda + ": " + MotivoDaFalha.doSistema(e), e);
        }
    }

    private static Optional<Path> copiar(Path legenda, String operacao) throws IOException {
        return Files.exists(legenda)
            ? Optional.of(CopiaDaLegenda.daRodada(TELA, operacao).guardar(legenda, legenda.toAbsolutePath().getParent()))
            : Optional.empty();
    }
}

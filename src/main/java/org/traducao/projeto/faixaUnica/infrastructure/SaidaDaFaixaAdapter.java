package org.traducao.projeto.faixaUnica.infrastructure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;
import org.traducao.projeto.faixaUnica.domain.EstadoDaFaixa;
import org.traducao.projeto.faixaUnica.domain.exceptions.FaixaUnicaException;
import org.traducao.projeto.faixaUnica.domain.ports.SaidaDaFaixaPort;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

/**
 * PROPÓSITO DE NEGÓCIO: grava a faixa única no disco.
 *
 * <p>INVARIANTES DO DOMÍNIO: o arquivo provisório fica na mesma pasta do definitivo, para a troca ser imediata, e tem nome
 * que nenhuma outra tela lê como legenda.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: toda falha vira {@link FaixaUnicaException} com o motivo em português.
 */
@Component
public class SaidaDaFaixaAdapter implements SaidaDaFaixaPort {

    private static final Logger log = LoggerFactory.getLogger(SaidaDaFaixaAdapter.class);

    private final LeitorLegendaAss leitor;
    private final EscritorLegendaAss escritor;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe o leitor e o escritor de legenda do KRONOS.
     * <p>INVARIANTES DO DOMÍNIO: são os mesmos das outras telas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo só falha no primeiro uso.
     */
    public SaidaDaFaixaAdapter(LeitorLegendaAss leitor, EscritorLegendaAss escritor) {
        this.leitor = leitor;
        this.escritor = escritor;
    }

    @Override
    public Optional<DocumentoLegenda> existente(Path destino) {
        return Files.exists(destino) ? Optional.of(reler(destino)) : Optional.empty();
    }

    @Override
    public Path preparar(Path destino, DocumentoLegenda faixa) {
        Path provisorio = destino.resolveSibling(destino.getFileName() + "." + UUID.randomUUID() + ".provisorio");
        try {
            escritor.escrever(provisorio, faixa);
            return provisorio;
        } catch (RuntimeException e) {
            descartar(provisorio);
            throw falha("a faixa não pôde ser gravada", e);
        }
    }

    @Override
    public DocumentoLegenda reler(Path provisorio) {
        try {
            return leitor.ler(provisorio);
        } catch (RuntimeException e) {
            throw falha("o arquivo " + provisorio.getFileName() + " não pôde ser lido", e);
        }
    }

    @Override
    public void publicar(Path provisorio, Path destino) {
        try {
            ArquivoAtomicoUtil.substituirAtomico(provisorio, destino);
        } catch (IOException e) {
            throw falha("a faixa não pôde receber o nome definitivo", e);
        }
    }

    @Override
    public void descartar(Path provisorio) {
        try {
            Files.deleteIfExists(provisorio);
        } catch (IOException e) {
            log.warn("O arquivo provisório {} não pôde ser apagado: {}", provisorio, e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz o erro do sistema para quem lê a tela.
     * <p>INVARIANTES DO DOMÍNIO: a causa vai junto, para o log.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro desconhecido sai com o texto do sistema.
     */
    private static FaixaUnicaException falha(String oQue, Exception e) {
        FaixaUnicaException falha = new FaixaUnicaException(EstadoDaFaixa.NAO_VERIFICADA,
            oQue + ": " + MotivoDaFalha.doSistema(e));
        falha.initCause(e);
        return falha;
    }
}

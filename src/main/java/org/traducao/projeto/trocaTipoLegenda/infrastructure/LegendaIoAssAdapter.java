package org.traducao.projeto.trocaTipoLegenda.infrastructure;

import org.springframework.stereotype.Component;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.trocaTipoLegenda.domain.exceptions.TrocaTipoLegendaException;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.LegendaIoPort;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * PROPÓSITO DE NEGÓCIO: liga a porta de I/O da fatia ao par leitor/escritor ASS do peer
 * {@code legenda}. É a única classe da fatia que conhece essas duas implementações.
 *
 * <p>INVARIANTES DO DOMÍNIO: repassa as chamadas sem transformar o documento; não faz
 * backup nem decide política de preservação — isso é do caso de uso, via
 * {@code ArmazenamentoBackupPort}.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: propaga a exceção do leitor/escritor, para o laço
 * do caso de uso tratá-la por arquivo sem abortar o lote.
 */
@Component
public class LegendaIoAssAdapter implements LegendaIoPort {

    private final LeitorLegendaAss leitor;
    private final EscritorLegendaAss escritor;

    public LegendaIoAssAdapter(LeitorLegendaAss leitor, EscritorLegendaAss escritor) {
        this.leitor = leitor;
        this.escritor = escritor;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê a legenda que esta etapa vai regravar.
     *
     * <p>INVARIANTES DO DOMÍNIO: codificação não reconhecida não passa daqui, e por isso não é gravada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: codificação duvidosa ou arquivo que não abre lança
     * {@link TrocaTipoLegendaException} com o que fazer; o erro do leitor segue como veio.
     */
    @Override
    public DocumentoLegenda ler(Path arquivo) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(arquivo);
        } catch (IOException e) {
            throw new TrocaTipoLegendaException("o arquivo não abriu: " + e.getMessage(), e);
        }
        if (CodificacaoDaLegenda.duvidosa(bytes)) {
            throw new TrocaTipoLegendaException("a codificação do arquivo não foi reconhecida (costuma ser legenda "
                + "antiga em japonês ou russo). Ele ficou como estava. Abra no Aegisub e salve em UTF-8.");
        }
        return leitor.ler(arquivo);
    }

    @Override
    public void escrever(Path arquivo, DocumentoLegenda documento) {
        escritor.escrever(arquivo, documento);
    }
}

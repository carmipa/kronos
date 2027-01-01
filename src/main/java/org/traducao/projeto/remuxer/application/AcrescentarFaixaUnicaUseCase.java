package org.traducao.projeto.remuxer.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.FaixaUnicaPtBr;
import org.traducao.projeto.legenda.domain.SemLegendaEmPortuguesException;
import org.traducao.projeto.legenda.infrastructure.LegendaDoVideo;
import org.traducao.projeto.remuxer.domain.FaixaUnicaPendenteException;
import org.traducao.projeto.remuxer.domain.RelatorioRemux;
import org.traducao.projeto.remuxer.domain.RemuxTarefa;
import org.traducao.projeto.remuxer.domain.RemuxerException;
import org.traducao.projeto.remuxer.domain.SaidaRemuxJaExisteException;
import org.traducao.projeto.remuxer.domain.ports.TelemetriaRemuxPort;
import org.traducao.projeto.remuxer.infrastructure.adapters.MkvmergeAdapter;
import org.traducao.projeto.remuxer.presentation.ui.ConsoleRemuxerLogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PROPÓSITO DE NEGÓCIO: põe a faixa pt_br_unica em vídeos que já estão prontos, sem mexer em mais nada deles.
 *
 * <p>INVARIANTES DO DOMÍNIO: o vídeo de origem só é lido; o novo sai com o mesmo nome em outra pasta. A faixa só entra se
 * saiu da legenda em português que está dentro do próprio vídeo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada vídeo responde por si; o lote segue e o relatório conta o que ficou de fora.
 */
@Service
public class AcrescentarFaixaUnicaUseCase {

    /** Subpasta criada dentro da pasta de vídeos quando nenhum destino é escolhido. */
    public static final String PASTA_SAIDA_PADRAO = "mkv_com_pt_br_unica";

    private static final Logger log = LoggerFactory.getLogger(AcrescentarFaixaUnicaUseCase.class);

    private final MkvmergeAdapter mkvmerge;
    private final LegendaDoVideo legendaDoVideo;
    private final LocalizadorDaFaixaUnica localizador;
    private final ConsoleRemuxerLogger console;
    private final TelemetriaRemuxPort telemetria;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem lê a legenda do vídeo, quem acha a faixa e quem monta o MKV.
     * <p>INVARIANTES DO DOMÍNIO: são os mesmos da montagem completa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo só falha no primeiro uso.
     */
    public AcrescentarFaixaUnicaUseCase(MkvmergeAdapter mkvmerge, LegendaDoVideo legendaDoVideo,
                                        LocalizadorDaFaixaUnica localizador, ConsoleRemuxerLogger console,
                                        TelemetriaRemuxPort telemetria) {
        this.mkvmerge = mkvmerge;
        this.legendaDoVideo = legendaDoVideo;
        this.localizador = localizador;
        this.console = console;
        this.telemetria = telemetria;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: por que a pasta de destino não serve.
     * <p>INVARIANTES DO DOMÍNIO: o novo MKV nunca sai na pasta dos vídeos, onde teria o nome do original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve o motivo; {@code null} quer dizer que serve.
     */
    public static String motivoDestinoRecusado(Path videos, Path destino) {
        return destino.toAbsolutePath().normalize().equals(videos.toAbsolutePath().normalize())
            ? "A pasta de destino não pode ser a própria pasta de vídeos. Escolha outra ou deixe o campo vazio para usar a"
                + " subpasta '" + PASTA_SAIDA_PADRAO + "'." : null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acrescenta a faixa a todos os MKVs da pasta.
     * <p>INVARIANTES DO DOMÍNIO: sem a pasta das faixas, procura onde a tela 1.6 grava; sem destino, usa a subpasta padrão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada escapa daqui; o relatório sai com a falha contada.
     */
    public RelatorioRemux executar(Path videos, Path pastaDasFaixas, Path destinoEscolhido) {
        long inicio = System.currentTimeMillis();
        RelatorioRemux relatorio = new RelatorioRemux();
        Path destino = destinoEscolhido == null ? videos.resolve(PASTA_SAIDA_PADRAO) : destinoEscolhido;
        try {
            lote(videos, pastaDasFaixas, destino, relatorio);
        } catch (RemuxerException | IOException e) {
            log.warn("O lote da faixa única não pôde começar", e);
            console.erro(e instanceof IOException io ? MotivoDaFalha.aoLerPasta(videos, io) : e.getMessage());
            relatorio.registrarErroInfra();
        } catch (RuntimeException e) {
            log.error("Falha inesperada no lote da faixa única", e);
            console.erro("Falha inesperada: " + e.getMessage());
            relatorio.registrarErroInesperado();
        } finally {
            RodadaAtual.arquivo(null);
            relatorio.finalizar();
            telemetria.registrar("modo=acrescentar-faixa-unica; status=" + relatorio.getStatusFinal() + "; videos=" + videos
                + "; destino=" + destino + "; " + relatorio.resumoDaFaixaUnica() + "; semLegenda="
                + relatorio.getVideosSemLegenda() + "; existentes=" + relatorio.getSaidasJaExistentes() + "; falhas="
                + relatorio.getTotalErros() + "; bytes=" + relatorio.getBytesMkvGeradosTotal(),
                System.currentTimeMillis() - inicio, relatorio.getMkvDetectados(), relatorio.getMkvProcessadosSucesso());
        }
        return relatorio;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere as pastas, lê as faixas prontas e percorre os vídeos.
     * <p>INVARIANTES DO DOMÍNIO: o pedido de parada vale entre um vídeo e outro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta ou MKVToolNix com problema interrompe antes do primeiro vídeo.
     */
    private void lote(Path videos, Path pastaDasFaixas, Path destino, RelatorioRemux relatorio) throws IOException {
        String recusa = motivoDestinoRecusado(videos, destino);
        if (recusa != null) {
            throw new RemuxerException(recusa);
        }
        mkvmerge.validarInfraestrutura();
        List<Path> mkvs;
        try (var conteudo = Files.list(videos)) {
            mkvs = conteudo.filter(Files::isRegularFile)
                .filter(a -> a.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mkv")).sorted().toList();
        }
        relatorio.registrarDeteccao(mkvs.size(), mkvs.size());
        List<Path> pastas = new ArrayList<>(LocalizadorDaFaixaUnica.pastasHabituais(videos, pastaDasFaixas));
        if (pastaDasFaixas != null) {
            pastas.addFirst(pastaDasFaixas.toAbsolutePath().normalize());
        }
        LocalizadorDaFaixaUnica.FaixasProntas prontas = localizador.ler(pastas);
        console.info("Vídeos=" + mkvs.size() + " | Faixas " + FaixaUnicaPtBr.NOME_DA_FAIXA + " prontas="
            + prontas.porLegenda().size() + " | Destino: " + destino);
        console.info("Só a faixa " + FaixaUnicaPtBr.NOME_DA_FAIXA + " entra; o resto do vídeo fica como está.");
        for (int i = 0; i < mkvs.size(); i++) {
            if (Thread.currentThread().isInterrupted()) {
                relatorio.registrarCancelamento();
                console.aviso("Parada pedida: nenhum outro vídeo será montado.");
                return;
            }
            acrescentar(mkvs.get(i), prontas, destino, "[" + (i + 1) + "/" + mkvs.size() + "] ", relatorio);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta um vídeo com a faixa dele.
     * <p>INVARIANTES DO DOMÍNIO: o MKV que já está no destino nunca é trocado, e por isso o vídeo nem é aberto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conta o motivo no relatório e devolve o controle ao lote.
     */
    private void acrescentar(Path video, LocalizadorDaFaixaUnica.FaixasProntas prontas, Path destino, String posicao,
                             RelatorioRemux relatorio) {
        String nome = video.getFileName().toString();
        RodadaAtual.arquivo(video);
        Path saida = destino.resolve(nome);
        try {
            if (Files.exists(saida)) {
                throw new SaidaRemuxJaExisteException("MKV final já existe e foi preservado: " + saida);
            }
            DocumentoLegenda legenda = legendaDoVideo.comLegenda(video, localizador::legenda);
            Path faixa = localizador.exigir(prontas, legenda, video);
            Files.createDirectories(destino);
            mkvmerge.executarRemux(RemuxTarefa.soFaixaUnica(video, faixa, saida));
            relatorio.registrarSucesso(Files.size(saida));
            relatorio.registrarFaixaUnicaIncluida();
            console.sucesso(posicao + "MKV conferido: " + nome);
        } catch (SaidaRemuxJaExisteException e) {
            relatorio.registrarSaidaJaExistente();
            console.aviso(posicao + "[PRESERVADO] " + e.getMessage());
        } catch (SemLegendaEmPortuguesException e) {
            relatorio.registrarSemLegenda();
            console.aviso(posicao + "[SEM LEGENDA EM PORTUGUÊS] " + nome + ": " + e.getMessage());
        } catch (ArquivoLegendaException e) {
            if (!parou(relatorio, nome)) {
                relatorio.registrarFaixaUnicaPendente(FaixaUnicaPendenteException.Situacao.NAO_VERIFICADA);
                console.erro(posicao + "[NÃO VERIFICADO] " + nome + ": " + e.getMessage());
            }
        } catch (FaixaUnicaPendenteException e) {
            relatorio.registrarFaixaUnicaPendente(e.situacao());
            console.aviso(posicao + "[FAIXA ÚNICA] " + nome + ": " + e.getMessage());
        } catch (RemuxerException e) {
            if (!parou(relatorio, nome)) {
                relatorio.registrarErroRuntime();
                console.erro(posicao + "[FALHA MKVMERGE] " + nome + ": " + e.getMessage());
            }
        } catch (IOException e) {
            relatorio.registrarErroIo();
            console.erro(posicao + "[FALHA DE ARQUIVO] " + nome + ": " + MotivoDaFalha.doSistema(e));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa a parada pedida por quem opera de uma falha de verdade.
     * <p>INVARIANTES DO DOMÍNIO: parada nunca conta como falha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem pedido de parada, devolve {@code false} e nada muda.
     */
    private boolean parou(RelatorioRemux relatorio, String nome) {
        if (!Thread.currentThread().isInterrupted()) {
            return false;
        }
        relatorio.registrarCancelamento();
        console.aviso("Parada pedida durante " + nome + "; o MKV pela metade foi apagado.");
        return true;
    }
}

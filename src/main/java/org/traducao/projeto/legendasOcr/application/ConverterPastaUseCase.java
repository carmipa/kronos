package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.legendasOcr.application.ConversorDeLegendaEmImagem.Escolhas;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Desfecho;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Leitura;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort;
import org.traducao.projeto.legendasOcr.domain.ports.TelemetriaOcrPort;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: converte as legendas em imagem que a pessoa marcou numa pasta e conta no fim
 * quantas saíram prontas, quantas esperam revisão e quantas não saíram.
 *
 * <p>INVARIANTES DO DOMÍNIO: um arquivo que falha não para os outros. O que falta na máquina para a rodada
 * toda, como o OCR ou uma pasta em que dê para gravar, sim: não adianta repetir o mesmo erro em cada
 * episódio. De dois arquivos que dariam a mesma legenda vale o primeiro que virar legenda, com o do Blu-ray
 * antes do de DVD; o outro é recusado. Todo arquivo marcado aparece na conta, e as falas somadas são só as
 * das legendas gravadas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não existe ou não abre lança {@code ConversaoOcrException}.
 * Arquivo marcado que saiu da pasta antes da vez dele conta como falha, e os outros seguem. Parada pedida
 * devolve a conta com o que faltou como não alcançado e deixa o sinal de interrupção ligado.
 */
@ApplicationScoped
public class ConverterPastaUseCase {

    private static final Set<CausaFalha> VALEM_PARA_TODOS = EnumSet.of(CausaFalha.OCR_INDISPONIVEL,
        CausaFalha.DICIONARIO_INDISPONIVEL, CausaFalha.OBRA_DESCONHECIDA, CausaFalha.CORRECOES_ILEGIVEIS);

    private final ConversorDeLegendaEmImagem conversor;
    private final GravadorLegendaPort gravador;
    private final TelemetriaOcrPort telemetria;

    public ConverterPastaUseCase(ConversorDeLegendaEmImagem conversor, GravadorLegendaPort gravador,
                                 TelemetriaOcrPort telemetria) {
        this.conversor = conversor;
        this.gravador = gravador;
        this.telemetria = telemetria;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: recusa na hora do clique o pedido que não tem o que converter, em vez de deixar a
     * pessoa descobrir quando a fila chegar nele.
     *
     * <p>INVARIANTES DO DOMÍNIO: só passa nome que está na pasta agora, escrito como a lista mostrou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia ou nome de fora lança {@code ConversaoOcrException}.
     */
    public void conferirMarcados(Path entrada, Collection<String> marcados) {
        if (marcados.isEmpty()) {
            throw new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO, "Marque pelo menos um arquivo para converter");
        }
        Set<String> fora = foraDaPasta(ArquivosDaPasta.em(entrada), marcados);
        if (!fora.isEmpty()) {
            throw new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO,
                "Não achei na pasta: " + String.join(", ", fora) + ". Procure de novo e marque outra vez");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: converte os arquivos marcados e devolve a conta.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public ResumoDaRodada converter(Path entrada, Collection<String> marcados, Escolhas escolhas,
                                    Consumer<String> aviso) {
        long comeco = System.nanoTime();
        List<Path> daPasta = ArquivosDaPasta.em(entrada);
        List<Path> arquivos = new ArrayList<>(
            daPasta.stream().filter(arquivo -> marcados.contains(arquivo.getFileName().toString())).toList());
        Set<Path> sumiram = foraDaPasta(daPasta, marcados).stream().map(entrada::resolve)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        arquivos.addAll(sumiram);
        GravadorLegendaPort.Rodada rodada = gravador.novaRodada();
        List<ExecucaoOcr> execucoes = new ArrayList<>();
        Set<String> nomes = new HashSet<>();
        CausaFalha parou = null;
        for (Path arquivo : arquivos) {
            RodadaAtual.arquivo(arquivo);
            if (Thread.currentThread().isInterrupted()) {
                parou = CausaFalha.PARADA_PEDIDA;
            }
            if (parou != null) {
                execucoes.add(conversor.semAbrir(arquivo, escolhas, Desfecho.NAO_ALCANCADA, parou));
                continue;
            }
            aviso.accept("Arquivo " + (execucoes.size() + 1) + " de " + arquivos.size() + ": "
                + arquivo.getFileName());
            Optional<String> recusa = sumiram.contains(arquivo)
                ? Optional.of("não está mais na pasta") : ArquivosDaPasta.nomeReservado(arquivo);
            if (recusa.isPresent()) {
                execucoes.add(recusar(arquivo, escolhas, CausaFalha.ARQUIVO_INVALIDO, aviso, recusa.get()));
                continue;
            }
            String nome = ArquivosDaPasta.chave(arquivo);
            if (nomes.contains(nome)) {
                execucoes.add(recusar(arquivo, escolhas, CausaFalha.NOME_REPETIDO, aviso,
                    "outro arquivo da pasta tem o mesmo nome e já deu a legenda"));
                continue;
            }
            ExecucaoOcr execucao = conversor.converter(arquivo, escolhas, rodada, aviso);
            execucoes.add(execucao);
            if (virouLegenda(execucao)) {
                nomes.add(nome);
            }
            parou = valeParaTodos(execucao) ? execucao.causa() : null;
        }
        RodadaAtual.arquivo(null);
        ResumoDaRodada resumo = somar(execucoes, escolhas.idObra(), (System.nanoTime() - comeco) / 1_000_000);
        // O envio ao Redis desiste quando o sinal está ligado: apaga, registra e liga de novo.
        boolean parada = Thread.interrupted();
        telemetria.registrarRodada(resumo, entrada);
        if (parada) {
            Thread.currentThread().interrupt();
        }
        return resumo;
    }

    /** Gravação que falhou antes da primeira imagem é a da pasta de saída, e a pasta é a mesma para todos. */
    private static boolean valeParaTodos(ExecucaoOcr execucao) {
        return VALEM_PARA_TODOS.contains(execucao.causa())
            || execucao.causa() == CausaFalha.GRAVACAO && execucao.imagens() == null;
    }

    private ExecucaoOcr recusar(Path arquivo, Escolhas escolhas, CausaFalha causa, Consumer<String> aviso,
                                String motivo) {
        aviso.accept("Não converti " + arquivo.getFileName() + ": " + motivo);
        return conversor.semAbrir(arquivo, escolhas, Desfecho.FALHOU, causa);
    }

    private static boolean virouLegenda(ExecucaoOcr execucao) {
        return execucao.desfecho() == Desfecho.CONCLUIDA || execucao.desfecho() == Desfecho.COM_PENDENCIA;
    }

    private static Set<String> foraDaPasta(List<Path> daPasta, Collection<String> marcados) {
        Set<String> fora = new TreeSet<>(marcados);
        daPasta.forEach(arquivo -> fora.remove(arquivo.getFileName().toString()));
        return fora;
    }

    private static ResumoDaRodada somar(List<ExecucaoOcr> execucoes, String idObra, long totalMs) {
        return new ResumoDaRodada(idObra, execucoes.size(), quantas(execucoes, Desfecho.CONCLUIDA),
            quantas(execucoes, Desfecho.COM_PENDENCIA), quantas(execucoes, Desfecho.FALHOU),
            quantas(execucoes, Desfecho.NAO_ALCANCADA), soma(execucoes, Leitura::falas),
            soma(execucoes, Leitura::falasComDuvida), soma(execucoes, Leitura::falasConsertadas), totalMs);
    }

    private static int quantas(List<ExecucaoOcr> execucoes, Desfecho desfecho) {
        return (int) execucoes.stream().filter(execucao -> execucao.desfecho() == desfecho).count();
    }

    private static int soma(List<ExecucaoOcr> execucoes, ToIntFunction<Leitura> numero) {
        return execucoes.stream().filter(ConverterPastaUseCase::virouLegenda).map(ExecucaoOcr::leitura)
            .mapToInt(numero).sum();
    }
}

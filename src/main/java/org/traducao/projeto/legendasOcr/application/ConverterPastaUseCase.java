package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.legendasOcr.application.ConversorDeLegendaEmImagem.Escolhas;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Desfecho;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Leitura;
import org.traducao.projeto.legendasOcr.domain.ResumoDaRodada;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort;
import org.traducao.projeto.legendasOcr.domain.ports.TelemetriaOcrPort;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: converte todas as legendas em imagem de uma pasta, ou um arquivo só, e conta no
 * fim quantas saíram prontas, quantas esperam revisão e quantas não saíram.
 *
 * <p>INVARIANTES DO DOMÍNIO: um arquivo que falha não para os outros. O que falta na máquina para a rodada
 * toda, como o OCR ou uma pasta em que dê para gravar, sim: não adianta repetir o mesmo erro em cada
 * episódio. De dois arquivos que dariam a mesma legenda vale o primeiro que virar legenda, com o do Blu-ray
 * antes do de DVD; o outro é recusado. Todo arquivo encontrado aparece na conta, e as falas somadas são só as
 * das legendas gravadas. Olha só os arquivos da própria pasta, sem entrar nas pastas de dentro.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não existe, não abre ou não tem legenda em imagem lança
 * {@code ConversaoOcrException}. Parada pedida devolve a conta com o que faltou como não alcançado e deixa o
 * sinal de interrupção ligado.
 */
@ApplicationScoped
public class ConverterPastaUseCase {

    private static final Set<CausaFalha> VALEM_PARA_TODOS = EnumSet.of(CausaFalha.OCR_INDISPONIVEL,
        CausaFalha.DICIONARIO_INDISPONIVEL, CausaFalha.OBRA_DESCONHECIDA);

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
     * PROPÓSITO DE NEGÓCIO: roda a pasta e devolve a conta.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public ResumoDaRodada converter(Path entrada, Escolhas escolhas, Consumer<String> aviso) {
        long comeco = System.nanoTime();
        List<Path> arquivos = arquivos(entrada);
        GravadorLegendaPort.Rodada rodada = gravador.novaRodada();
        List<ExecucaoOcr> execucoes = new ArrayList<>();
        Set<String> nomes = new HashSet<>();
        CausaFalha parou = null;
        for (Path arquivo : arquivos) {
            if (Thread.currentThread().isInterrupted()) {
                parou = CausaFalha.PARADA_PEDIDA;
            }
            if (parou != null) {
                execucoes.add(conversor.semAbrir(arquivo, escolhas, Desfecho.NAO_ALCANCADA, parou));
                continue;
            }
            aviso.accept("Arquivo " + (execucoes.size() + 1) + " de " + arquivos.size() + ": "
                + arquivo.getFileName());
            String nome = nomeDaLegenda(arquivo);
            if (nome.endsWith(".parcial") || nome.endsWith("_pt-br")) {
                execucoes.add(recusar(arquivo, escolhas, CausaFalha.ARQUIVO_INVALIDO, aviso,
                    nome.endsWith(".parcial")
                        ? "o nome termina em .parcial, que é o final da legenda por revisar. Renomeie e converta de novo"
                        : "o nome termina em _PT-BR, que é o final da legenda já traduzida. Renomeie e converta de novo"));
                continue;
            }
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

    private static List<Path> arquivos(Path entrada) {
        if (!Files.exists(entrada)) {
            throw new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO,
                "Não achei " + entrada + ". Confira se a pasta existe e se o disco está ligado");
        }
        try (Stream<Path> caminhos = Files.isDirectory(entrada) ? Files.list(entrada) : Stream.of(entrada)) {
            List<Path> arquivos = caminhos.filter(Files::isRegularFile)
                .filter(arquivo -> TipoImagem.doArquivo(arquivo.getFileName().toString()).isPresent())
                .sorted(Comparator.comparing(ConverterPastaUseCase::nomeDaLegenda)
                    .thenComparing(ConverterPastaUseCase::tipo)).toList();
            if (arquivos.isEmpty()) {
                throw new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO,
                    "Não achei legenda em imagem (.sup, ou .idx com .sub) em " + entrada);
            }
            return arquivos;
        } catch (IOException | UncheckedIOException e) {
            throw new ConversaoOcrException(
                CausaFalha.ARQUIVO_INVALIDO, MotivoDaFalha.aoLerPasta(entrada, e), e);
        }
    }

    /** O Windows não distingue maiúscula em nome de arquivo. */
    private static String nomeDaLegenda(Path arquivo) {
        return tipo(arquivo).semExtensao(arquivo.getFileName().toString()).toLowerCase(Locale.ROOT);
    }

    private static TipoImagem tipo(Path arquivo) {
        return TipoImagem.doArquivo(arquivo.getFileName().toString()).orElseThrow();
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

package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.DicionarioIndisponivelException;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.CorrecoesPort;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort.Rodada;
import org.traducao.projeto.legendasOcr.domain.ports.MotorOcrPort;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: mostra, antes de converter, o que vai acontecer com cada arquivo da pasta e o que falta
 * nesta máquina para dar certo.
 *
 * <p>INVARIANTES DO DOMÍNIO: nada é lido por OCR nem gravado, nem a pasta de saída é criada. Só o arquivo que
 * ainda não tem legenda vem marcado. Legenda que alguém editou e nome que a conversão recusaria são ditos aqui
 * pelas mesmas regras da conversão.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não abre lança {@code ConversaoOcrException}. O que falta na
 * máquina não impede a lista: vai escrito nela.
 */
@ApplicationScoped
public class ExaminarPastaUseCase {

    /**
     * PROPÓSITO DE NEGÓCIO: em que pé está a legenda de um arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code EDITADA} e {@code RECUSADA} não podem ser convertidas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    public enum Situacao {
        NOVA, PRONTA, PARCIAL, EDITADA, RECUSADA
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um arquivo da lista.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code legenda} é o nome da que está na pasta ou, sem nenhuma, o da que sairá.
     * {@code pendentes} só existe na parcial.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: parcial de outra versão do KRONOS vem sem {@code pendentes}.
     */
    public record ArquivoExaminado(String nome, TipoImagem tipo, String legenda, Situacao situacao,
                                   Integer pendentes, String explicacao, boolean marcado) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta inteira.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code indisponivel} e {@code avisoObra} são {@code null} quando não há o que
     * dizer.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     */
    public record Exame(String indisponivel, String avisoObra, int pastasDentro, List<ArquivoExaminado> arquivos) {
    }

    private static final Logger log = LoggerFactory.getLogger(ExaminarPastaUseCase.class);

    private final MotorOcrPort motor;
    private final ConferenteDeTexto conferente;
    private final CorrecoesPort correcoes;
    private final GravadorLegendaPort gravador;
    private final ObraEscolhida obra;

    public ExaminarPastaUseCase(MotorOcrPort motor, ConferenteDeTexto conferente, CorrecoesPort correcoes,
                                GravadorLegendaPort gravador, ObraEscolhida obra) {
        this.motor = motor;
        this.conferente = conferente;
        this.correcoes = correcoes;
        this.gravador = gravador;
        this.obra = obra;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: examina a pasta.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    public Exame examinar(Path entrada, Path pastaSaida, String idObra) {
        Rodada rodada = gravador.novaRodada();
        Map<String, Path> primeiros = new HashMap<>();
        List<ArquivoExaminado> arquivos = ArquivosDaPasta.em(entrada).stream().map(arquivo -> examinar(arquivo,
            Optional.ofNullable(primeiros.putIfAbsent(ArquivosDaPasta.chave(arquivo), arquivo)),
            SaidaDaLegenda.de(arquivo, pastaSaida, rodada))).toList();
        return new Exame(oQueFalta(idObra).orElse(null), obra.aviso(entrada, idObra).orElse(null),
            ArquivosDaPasta.pastasDentro(entrada), arquivos);
    }

    private static ArquivoExaminado examinar(Path arquivo, Optional<Path> mesmoNome, SaidaDaLegenda saida) {
        String legenda = saida.atual().orElse(saida.definitiva()).getFileName().toString();
        Optional<String> recusa = ArquivosDaPasta.nomeReservado(arquivo).or(() -> mesmoNome.map(outro ->
            "ele e " + outro.getFileName() + " dariam a mesma legenda. Para usar este, tire o outro da pasta"));
        Optional<String> edicao = saida.edicao();
        if (recusa.isPresent() || edicao.isPresent()) {
            return ficha(arquivo, legenda, recusa.isPresent() ? Situacao.RECUSADA : Situacao.EDITADA, null,
                "Não dá para converter: " + recusa.or(() -> edicao).orElseThrow());
        }
        if (saida.atual().isEmpty()) {
            return ficha(arquivo, legenda, Situacao.NOVA, null, "Vai ser lido e virar " + legenda
                + ". Se alguma fala ficar em dúvida, sai como " + saida.parcial().getFileName() + ", para você revisar");
        }
        boolean parcial = Files.exists(saida.parcial());
        Integer pendentes = parcial ? pendentes(saida) : null;
        return ficha(arquivo, legenda, parcial ? Situacao.PARCIAL : Situacao.PRONTA, pendentes, "Já foi convertido"
            + (pendentes == null ? "" : pendentes == 1 ? ", com 1 fala para revisar" : ", com " + pendentes
                + " falas para revisar") + ". Se você marcar, " + legenda + " será trocada, com cópia da anterior; o que "
            + "você já corrigiu na revisão continua valendo");
    }

    private static ArquivoExaminado ficha(Path arquivo, String legenda, Situacao situacao, Integer pendentes,
                                          String explicacao) {
        return new ArquivoExaminado(arquivo.getFileName().toString(), ArquivosDaPasta.tipo(arquivo), legenda,
            situacao, pendentes, explicacao, situacao == Situacao.NOVA);
    }

    private static Integer pendentes(SaidaDaLegenda saida) {
        try {
            return LegendaEscrita.ler(saida.rodada().ler(saida.parcial()).documento()).pendentes();
        } catch (ConversaoOcrException e) {
            log.warn("{} fica na lista sem a conta de pendentes: {}", saida.parcial().getFileName(), e.getMessage());
            return null;
        }
    }

    /** O que falta na máquina para a conversão funcionar, nas palavras que ela mesma usaria. */
    private Optional<String> oQueFalta(String idObra) {
        try {
            Optional<String> motivo = motor.motivoIndisponivel();
            if (motivo.isEmpty()) {
                conferente.exigirFontes(idObra);
                correcoes.ler();
            }
            return motivo;
        } catch (DicionarioIndisponivelException | ConversaoOcrException e) {
            return Optional.of(e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.of("a conferência foi interrompida. Procure de novo");
        }
    }
}

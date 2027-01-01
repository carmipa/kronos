package org.traducao.projeto.remuxer.presentation;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.traducao.projeto.core.execucao.ExecucaoCli;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.traducao.projeto.remuxer.application.AcrescentarFaixaUnicaUseCase;
import org.traducao.projeto.remuxer.application.RemuxarLoteUseCase;
import org.traducao.projeto.remuxer.domain.PastaDeLegendaDoRemux;
import org.traducao.projeto.remuxer.domain.RelatorioRemux;
import org.traducao.projeto.remuxer.presentation.ui.ConsoleRemuxerLogger;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.presentation.ui.ConsoleEntrada;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: oferece execução local por terminal da mesma etapa de
 * remux usada na interface web.
 *
 * <p>INVARIANTES DO DOMÍNIO: valida pastas antes do lote e imprime o status real
 * consolidado, sem anunciar sucesso quando existem pendências ou falhas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: configuração/pasta inválida encerra sem
 * criar saída; falhas do lote permanecem no relatório final.
 */
@Component
@ConditionalOnProperty(name = "app.modo", havingValue = "REMUXAR")
public class RemuxerCLI implements ExecucaoCli {

    private final RemuxarLoteUseCase remuxarLoteUseCase;
    private final AcrescentarFaixaUnicaUseCase acrescentarFaixaUnica;
    private final ConsoleRemuxerLogger logger;

    @ConfigProperty(name = "tradutor.diretorio-entrada")
    Optional<String> diretorioEntrada;

    @ConfigProperty(name = "tradutor.diretorio-saida")
    Optional<String> diretorioSaida;

    @ConfigProperty(name = "remuxer.incluir-faixa-unica", defaultValue = "true")
    boolean incluirFaixaUnica;

    @ConfigProperty(name = "remuxer.so-acrescentar-faixa-unica", defaultValue = "false")
    boolean soAcrescentarFaixaUnica;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe a montagem completa e a que só acrescenta a faixa única.
     * <p>INVARIANTES DO DOMÍNIO: são os mesmos casos de uso da tela 5.1.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo só falha no primeiro uso.
     */
    public RemuxerCLI(RemuxarLoteUseCase remuxarLoteUseCase, AcrescentarFaixaUnicaUseCase acrescentarFaixaUnica,
                      ConsoleRemuxerLogger logger) {
        this.remuxarLoteUseCase = remuxarLoteUseCase;
        this.acrescentarFaixaUnica = acrescentarFaixaUnica;
        this.logger = logger;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: coleta configuração CLI, executa o lote e apresenta
     * contadores e status final.
     * INVARIANTES DO DOMÍNIO: o fluxo CLI usa as mesmas proteções do caso de uso.
     * COMPORTAMENTO EM CASO DE FALHA: retorna ao processo após imprimir causa e
     * não força código de sucesso textual.
     */
    @Override
    public void executar() {
        logger.cabecalho("PROCESSAMENTO MULTIPLEXAR EM SEGUNDO PLANO");

        Path pastaVideos = resolverEntrada(diretorioEntrada);
        if (pastaVideos == null) {
            logger.erro("Pasta de vídeos não configurada.");
            ConsoleEntrada.imprimirErroSaida();
            return;
        }

        if (!Files.isDirectory(pastaVideos)) {
            logger.erro("Pasta de vídeos não existe ou não é um diretório: " + pastaVideos);
            return;
        }
        if (soAcrescentarFaixaUnica) {
            soAcrescentar(pastaVideos);
            return;
        }

        Path pastaLegendas = resolverDiretorioSaida(pastaVideos, diretorioSaida); // No remuxer, o que era saída virou legendas
        if (!Files.isDirectory(pastaLegendas)) {
            logger.erro("Pasta de legendas PTBR não existe ou não é um diretório: " + pastaLegendas);
            return;
        }

        logger.info("Pasta de vídeos: " + pastaVideos);
        logger.info("Pasta de legendas: " + pastaLegendas);

        logger.info("Faixa pt_br_unica: " + (incluirFaixaUnica ? "incluída" : "não incluída")
            + " (configuração remuxer.incluir-faixa-unica)");

        apresentar(remuxarLoteUseCase.executar(pastaVideos, pastaLegendas, 0, null, incluirFaixaUnica));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe a faixa pt_br_unica em MKVs já publicados, sem mexer no resto.
     * <p>INVARIANTES DO DOMÍNIO: a pasta configurada como saída é a das faixas prontas; sem ela, procura onde a tela 1.6 grava.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta informada que não existe encerra com o motivo, sem abrir nenhum vídeo.
     */
    private void soAcrescentar(Path pastaVideos) {
        Path faixas = diretorioSaida.filter(valor -> !valor.isBlank()).map(valor -> Path.of(valor.trim())).orElse(null);
        if (faixas != null && !Files.isDirectory(faixas)) {
            logger.erro("Pasta das faixas pt_br_unica não existe ou não é um diretório: " + faixas
                + ". Deixe tradutor.diretorio-saida vazio para procurar onde a tela 1.6 grava.");
            return;
        }
        logger.info("Pasta de vídeos: " + pastaVideos);
        logger.info("Pasta das faixas pt_br_unica: " + (faixas == null ? "a que a tela 1.6 grava" : faixas));
        apresentar(acrescentarFaixaUnica.executar(pastaVideos, faixas, null));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra os contadores do lote e a situação final.
     * <p>INVARIANTES DO DOMÍNIO: só anuncia sucesso quando nada ficou pendente nem falhou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pendência sai como aviso e falha sai como erro.
     */
    private void apresentar(RelatorioRemux relatorio) {
        logger.cabecalho("RELATÓRIO FINAL DE MULTIPLEXAÇÃO INDUSTRIAL");
        System.out.printf("  Arquivos MKV Detectados     : %d%n", relatorio.getMkvDetectados());
        System.out.printf("  Legendas PTBR Encontradas   : %d%n", relatorio.getLegendasPareadas());
        System.out.printf("  Multiplexados com Sucesso   : %s%n",
            AnsiCores.colorir(String.valueOf(relatorio.getMkvProcessadosSucesso()), AnsiCores.GREEN));
        System.out.printf("  Arquivos Ignorados (Sem Sub): %s%n",
            AnsiCores.colorir(String.valueOf(relatorio.getArquivosIgnorados()), AnsiCores.YELLOW));
        System.out.printf("  Volume de Dados Gravados    : %.3f GB%n", relatorio.getBytesMkvGeradosTotal() / (1024.0 * 1024.0 * 1024.0));
        System.out.println("================================================================================");
        System.out.println(AnsiCores.colorir(String.format("  Erros de Infraestrutura     : %d", relatorio.getErrosInfraestrutura()), AnsiCores.RED));
        System.out.println(AnsiCores.colorir(String.format("  Erros de Mkvmerge Runtime   : %d", relatorio.getErrosMkvmergeRuntime()), AnsiCores.RED));
        System.out.println(AnsiCores.colorir(String.format("  Erros de Permissão de I/O   : %d", relatorio.getErrosPermissaoIo()), AnsiCores.RED));
        System.out.println(AnsiCores.colorir(String.format("  Erros Inesperados/Hardware  : %d", relatorio.getErrosInesperados()), AnsiCores.RED));
        System.out.printf("  Vídeos sem legenda          : %d%n", relatorio.getVideosSemLegenda());
        System.out.printf("  Pareamentos ambíguos        : %d%n", relatorio.getPareamentosAmbiguos());
        System.out.printf("  Saídas existentes preservadas: %d%n", relatorio.getSaidasJaExistentes());
        System.out.printf("  MKVs com legenda parcial    : %d%n", relatorio.getMkvComLegendaParcial());
        System.out.printf("  Faixa única incluída        : %d%n", relatorio.getFaixasUnicasIncluidas());
        System.out.printf("  Faixa única ausente         : %d%n", relatorio.getFaixasUnicasAusentes());
        System.out.printf("  Faixa única desatualizada   : %d%n", relatorio.getFaixasUnicasDesatualizadas());
        System.out.printf("  Faixa única não verificada  : %d%n", relatorio.getFaixasUnicasNaoVerificadas());
        System.out.printf("  Status Final                : %s%n", relatorio.getStatusFinal());
        System.out.println("================================================================================");
        if ("CONCLUIDO".equals(relatorio.getStatusFinal())) {
            logger.sucesso("Esteira finalizada e validada com sucesso!");
        } else if ("CONCLUIDO_COM_PENDENCIAS".equals(relatorio.getStatusFinal())
                || "SEM_ARQUIVOS".equals(relatorio.getStatusFinal())) {
            logger.aviso("Esteira encerrada com pendências; revise os contadores acima.");
        } else {
            logger.erro("Esteira encerrada sem sucesso completo: " + relatorio.getStatusFinal());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: normaliza a pasta de vídeos configurada exatamente como o
     * fluxo legado fazia (via {@code PastasExecucao}), aplicando {@code trim}.
     * <p>INVARIANTES DO DOMÍNIO: ausente, vazia ou só com espaços ⇒ {@code null}
     * (entrada inválida); valor útil ⇒ {@code Path.of(valor.trim())}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: retorno {@code null} sinaliza entrada não
     * configurada, encerrando a execução sem exceção.
     */
    static Path resolverEntrada(Optional<String> diretorioEntrada) {
        return diretorioEntrada
            .filter(valor -> !valor.isBlank())
            .map(valor -> Path.of(valor.trim()))
            .orElse(null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: resolve a pasta de legendas PTBR do remux reproduzindo,
     * como duplicação consciente e autorizada na E4b, a política legada
     * {@code TradutorProperties.resolverDiretorioSaida()} que o remuxer herdava:
     * usa a saída explícita quando informada, senão cai no fallback
     * {@code entrada/traducao_ptbr}.
     * <p>INVARIANTES DO DOMÍNIO: saída ausente, vazia ou só com espaços ⇒
     * {@code pastaVideos.resolve(PastaDeLegendaDoRemux.PADRAO)}; saída útil ⇒
     * {@code Path.of(valor.trim())}. A normalização por {@code trim} é preservada.
     * O literal do nome deixou de estar escrito aqui em 2026-09-02: ele mora em
     * {@link PastaDeLegendaDoRemux}, que é o mesmo critério consultado pela
     * auto-detecção da tela. A fórmula não mudou — o gate de paridade da subfase
     * E4b continua valendo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca devolve {@code null} — sempre há uma
     * pasta de legendas resolvida (explícita ou fallback).
     */
    static Path resolverDiretorioSaida(Path pastaVideos, Optional<String> diretorioSaida) {
        return diretorioSaida
            .filter(valor -> !valor.isBlank())
            .map(valor -> Path.of(valor.trim()))
            .orElseGet(() -> pastaVideos.resolve(PastaDeLegendaDoRemux.PADRAO));
    }
}

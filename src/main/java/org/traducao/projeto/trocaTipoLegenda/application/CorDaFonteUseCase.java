package org.traducao.projeto.trocaTipoLegenda.application;

import jakarta.inject.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.core.util.DuracaoUtil;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.trocaTipoLegenda.domain.CorDaFonte;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoExameEstilos;
import org.traducao.projeto.trocaTipoLegenda.domain.ResultadoTrocaFonte;
import org.traducao.projeto.trocaTipoLegenda.domain.exceptions.TrocaTipoLegendaException;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.ArmazenamentoBackupPort;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.ClassificadorCamadaMusicalPort;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.ConsoleTrocaPort;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.LegendaIoPort;
import org.traducao.projeto.trocaTipoLegenda.domain.ports.TelemetriaTrocaPort;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: troca a cor das falas de uma pasta de legendas em dois passos: primeiro
 * mostra os estilos que existem, depois grava a cor nos que a pessoa marcou.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>O exame não grava nada.</li>
 *   <li>Nenhum arquivo é gravado antes de o original estar copiado em
 *       {@code backups/cor_da_fonte_<data>/}.</li>
 *   <li>Só grava legenda em que a cor mudou de verdade; as outras ficam byte a byte iguais.</li>
 *   <li>Só a pasta escolhida entra; subpastas são avisadas e ficam de fora.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pasta inexistente, cor ausente ou nenhum estilo marcado lança
 * {@link TrocaTipoLegendaException} antes de qualquer escrita. Falha num arquivo não impede os
 * outros, entra em {@code totalFalhas} e o fim sai como aviso, nunca como sucesso.
 */
@Service
public class CorDaFonteUseCase {

    private static final Logger log = LoggerFactory.getLogger(CorDaFonteUseCase.class);
    private static final String OPERACAO = "Cor da Fonte";
    private static final String REGUA = "========================================================================";

    private final LegendaIoPort legendaIo;
    private final ClassificadorCamadaMusicalPort classificador;
    private final CorDaFonteService servico;
    private final TelemetriaTrocaPort telemetria;
    private final ArmazenamentoBackupPort backup;
    private final ConsoleTrocaPort console;

    @Inject
    public CorDaFonteUseCase(
        LegendaIoPort legendaIo,
        ClassificadorCamadaMusicalPort classificador,
        CorDaFonteService servico,
        TelemetriaTrocaPort telemetria,
        ArmazenamentoBackupPort backup,
        ConsoleTrocaPort console
    ) {
        this.legendaIo = legendaIo;
        this.classificador = classificador;
        this.servico = servico;
        this.telemetria = telemetria;
        this.backup = backup;
        this.console = console;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista os estilos da pasta para a pessoa escolher quais mudam de cor.
     *
     * <p>INVARIANTES DO DOMÍNIO: só lê; arquivo que não abre aparece com o motivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta inválida lança a exceção da fatia; pasta sem legenda
     * devolve a lista vazia.
     */
    public ResultadoExameEstilos examinar(Path diretorio) {
        validarDiretorio(diretorio);
        List<Path> arquivos = LegendasDaPasta.listar(diretorio);
        List<String> erros = new ArrayList<>();
        ContagemDeEstilos contagem = contar(arquivos, erros);
        return new ResultadoExameEstilos(
            contagem.estilos(), arquivos.size(), erros, LegendasDaPasta.contarEmSubpastas(diretorio));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava a cor escolhida nos estilos marcados, na própria pasta.
     *
     * <p>INVARIANTES DO DOMÍNIO: cópia de segurança antes de cada gravação; os contadores só somam
     * gravações concluídas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: recusa sem escrever nada quando a pasta, a cor ou os
     * estilos não valem; falha por arquivo é contada e mostrada no console.
     */
    public ResultadoTrocaFonte aplicar(Path diretorio, CorDaFonte cor, List<String> estilos) {
        long inicioMs = System.currentTimeMillis();
        validarDiretorio(diretorio);
        Set<String> marcados = estilosValidos(estilos);
        if (cor == null) {
            throw new TrocaTipoLegendaException("Escolha a cor das falas.");
        }
        if (marcados.isEmpty()) {
            throw new TrocaTipoLegendaException("Marque pelo menos um estilo para mudar de cor.");
        }

        console.titulo("\n=== Iniciando Troca da Cor da Fonte ===");
        console.info("Pasta alvo: " + diretorio.toAbsolutePath());
        console.info("Estilos marcados: " + String.join(", ", marcados));

        List<Path> arquivos = LegendasDaPasta.listar(diretorio);
        if (arquivos.isEmpty()) {
            console.aviso("[AVISO] Nenhum arquivo .ass/.ssa nesta pasta."
                + TrocaTipoLegendaUseCase.avisoSubpastas(LegendasDaPasta.contarEmSubpastas(diretorio)));
            console.info(DuracaoUtil.linhaRelatorioFinal(OPERACAO, inicioMs));
            return new ResultadoTrocaFonte(0, 0, 0, LocalDateTime.now().toString(), "N/A", null, 0, 0);
        }

        // A pasta inteira diz quais estilos são de fala; um arquivo sozinho pode ter só a placa.
        Set<String> estilosDeFala = contar(arquivos, new ArrayList<>()).estilosDeFala();

        Path pastaBackup = null;
        int totalAlterados = 0;
        int totalEstilos = 0;
        int totalGuardadas = 0;
        int totalFalhas = 0;
        int naoTratados = arquivos.size();
        for (Path arq : arquivos) {
            RodadaAtual.arquivo(arq);
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            naoTratados--;
            try {
                DocumentoLegenda doc = legendaIo.ler(arq);
                CorDaFonteService.Resultado r =
                    servico.trocar(doc, classificador.classificar(doc), cor, marcados, estilosDeFala);
                if (!r.houveTroca()) {
                    console.info("Arquivo " + arq.getFileName()
                        + " [OK] — sem estilo marcado ou já com essa cor. Pulando.");
                    continue;
                }
                if (pastaBackup == null) {
                    pastaBackup = backup.abrirSessao("cor_da_fonte");
                }
                backup.preservar(pastaBackup, arq);
                legendaIo.escrever(arq, r.documento());
                totalAlterados++;
                totalEstilos += r.estilos().size();
                totalGuardadas += r.linhasComCorAntiga();
                String guardadas = r.linhasComCorAntiga() > 0
                    ? "; " + r.linhasComCorAntiga() + " placa(s) ou letra(s) de música com a cor de antes"
                    : "";
                console.sucesso("  [COR TROCADA] " + arq.getFileName() + ": estilos " + r.estilos() + guardadas + ".");
            } catch (Exception e) {
                totalFalhas++;
                console.erro("  [ERRO] Falha ao trocar a cor de " + arq.getFileName() + ": " + e.getMessage());
                log.error("Erro ao trocar a cor da fonte de {}", arq, e);
            }
        }
        RodadaAtual.arquivo(null);

        boolean comRessalva = naoTratados > 0 || totalFalhas > 0;
        fecharNoConsole(naoTratados, totalFalhas);
        console.info("  • Arquivos analisados : " + arquivos.size());
        console.info("  • Arquivos alterados  : " + totalAlterados);
        console.info("  • Estilos trocados    : " + totalEstilos);
        console.info("  • Linhas preservadas  : " + totalGuardadas + " (placas e letras de música)");
        console.info("  • Arquivos com falha  : " + totalFalhas);
        console.info("  • Pasta de Backup     : " + (pastaBackup == null ? "nenhuma, nada foi alterado" : pastaBackup));
        if (comRessalva) {
            console.aviso(REGUA);
        } else {
            console.sucesso(REGUA);
        }

        long duracaoMs = System.currentTimeMillis() - inicioMs;
        telemetria.registrar(
            OPERACAO,
            "Diretório: " + diretorio.getFileName() + "; alterados=" + totalAlterados + "; estilos=" + totalEstilos,
            duracaoMs,
            arquivos.size(),
            totalAlterados,
            totalEstilos);
        console.info(DuracaoUtil.linhaRelatorioFinal(OPERACAO, inicioMs));

        return new ResultadoTrocaFonte(
            arquivos.size(), totalAlterados, totalEstilos, LocalDateTime.now().toString(),
            pastaBackup == null ? "N/A" : pastaBackup.toString(), null, totalFalhas, naoTratados);
    }

    private void fecharNoConsole(int naoTratados, int totalFalhas) {
        if (naoTratados > 0) {
            console.aviso("\n" + REGUA);
            console.aviso("  [AVISO] TROCA DE COR PARADA: " + naoTratados
                + " ARQUIVO(S) NÃO FORAM TRATADOS. O QUE JÁ FOI GRAVADO FICA");
        } else if (totalFalhas > 0) {
            console.aviso("\n" + REGUA);
            console.aviso("  [AVISO] TROCA DE COR TERMINOU COM " + totalFalhas + " ARQUIVO(S) SEM GRAVAR");
        } else {
            console.sucesso("\n" + REGUA);
            console.sucesso("  [SUCESSO] TROCA DA COR DA FONTE FINALIZADA!");
        }
    }

    /** Arquivo que não abre vai para {@code erros} com o motivo e fica fora da conta. */
    private ContagemDeEstilos contar(List<Path> arquivos, List<String> erros) {
        ContagemDeEstilos contagem = new ContagemDeEstilos();
        for (Path arq : arquivos) {
            try {
                DocumentoLegenda doc = legendaIo.ler(arq);
                contagem.somar(doc, classificador.classificar(doc));
            } catch (Exception e) {
                erros.add(arq.getFileName() + ": " + e.getMessage());
                log.warn("Legenda fora do exame de estilos: {}", arq, e);
            }
        }
        return contagem;
    }

    private static Set<String> estilosValidos(List<String> estilos) {
        return estilos == null ? Set.of() : estilos.stream()
            .filter(nome -> nome != null && !nome.isBlank())
            .map(TabelaDeEstilos::nomeDe)
            .collect(Collectors.toCollection(java.util.TreeSet::new));
    }

    private static void validarDiretorio(Path dir) {
        if (dir == null) {
            throw new TrocaTipoLegendaException("Diretório de legendas não pode ser nulo.");
        }
        if (!Files.isDirectory(dir)) {
            throw new TrocaTipoLegendaException("O caminho fornecido não é uma pasta existente: " + dir);
        }
    }
}

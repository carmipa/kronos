package org.traducao.projeto.raspagemRevisao;

import org.traducao.projeto.core.io.DiretorioBaseKronos;

import org.traducao.projeto.core.execucao.ExecucaoCli;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.traducao.projeto.raspagemRevisao.application.ResultadoRevisaoLegendas;
import org.traducao.projeto.raspagemRevisao.application.RevisarLegendasUseCase;
import org.traducao.projeto.raspagemRevisao.domain.exceptions.RaspagemRevisaoException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.traducao.projeto.core.presentation.ui.AnsiCores;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Revisa arquivos .ass/.ssa já traduzidos, detecta resíduos em inglês e erros
 * de concordância, e corrige via Google Translate.
 */
@Component
@ConditionalOnProperty(name = "app.modo", havingValue = "RASPAGEM_REVISAO_LEGENDAS")
public class RevisorLegendasCLI implements ExecucaoCli {

    private final RevisarLegendasUseCase revisarLegendasUseCase;

    // E3b: chave crua; ausência/branco tratados pelo fallback de domínio local (erro+return).
    @ConfigProperty(name = "tradutor.diretorio-entrada")
    Optional<String> diretorioEntrada;

    public RevisorLegendasCLI(RevisarLegendasUseCase revisarLegendasUseCase) {
        this.revisarLegendasUseCase = revisarLegendasUseCase;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: revisa a pasta configurada pela linha de comando, sem a tela.
     * <p>INVARIANTES DO DOMÍNIO: pasta recusada na conferência não chega à revisão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: obra errada lança {@link RaspagemRevisaoException} depois de o resumo e
     * o relatório saírem: o modo de linha de comando não pode terminar como se tivesse revisado tudo.
     */
    @Override
    public void executar() {
        System.out.println(AnsiCores.CYAN + "==========================================================" + AnsiCores.RESET);
        System.out.println(AnsiCores.CYAN + "  REVISÃO DE LEGENDAS TRADUZIDAS (GOOGLE + AUDITORIA PT)   " + AnsiCores.RESET);
        System.out.println(AnsiCores.CYAN + "==========================================================" + AnsiCores.RESET);

        String pastaPt = diretorioEntrada.orElse(null);

        if (pastaPt == null || pastaPt.isBlank()) {
            System.out.println(AnsiCores.RED + "Informe a pasta de legendas traduzidas (entrada)." + AnsiCores.RESET);
            return;
        }

        Optional<String> erro = revisarLegendasUseCase.validarPastaEntrada(Path.of(pastaPt));
        if (erro.isPresent()) {
            System.out.println(AnsiCores.RED + erro.get() + AnsiCores.RESET);
            return;
        }

        ResultadoRevisaoLegendas resultado = revisarLegendasUseCase.executar(
            Path.of(pastaPt), null, DiretorioBaseKronos.resolver("cache"), null);
        if (resultado.motivoDaParada() != null) {
            throw new RaspagemRevisaoException("A revisão parou em " + resultado.motivoDaParada());
        }

        System.out.println(AnsiCores.CYAN + "==========================================================" + AnsiCores.RESET);
    }
}

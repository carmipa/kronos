package org.traducao.projeto.legendasExtracao.presentation.ui;

import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;
import org.traducao.projeto.legendasExtracao.domain.RelatorioExtracao;

import java.nio.file.Path;

/**
 * PROPÓSITO DE NEGÓCIO: o quadro que fecha a extração no console. O título é o que a pessoa lê, e
 * {@code [SUCESSO]} é o que acende o aviso verde da tela: ele diz o que aconteceu com a pasta inteira.
 *
 * <p>INVARIANTES DO DOMÍNIO: verde só quando saiu legenda e não há falha nem legenda a conferir. As parcelas
 * somam os vídeos analisados em todo desfecho. Legenda queimada na imagem só é sugerida para vídeo sem faixa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: só lê os contadores do relatório; nunca lança.
 */
public final class FechamentoExtracaoRenderer {

    private static final String BORDA = "=".repeat(72);

    private final StringBuilder quadro = new StringBuilder("\n");

    private FechamentoExtracaoRenderer() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o quadro do desfecho: parado, sem vídeo, tudo já extraído, nada extraído,
     * com falha, com legenda a conferir ou sucesso, nesta ordem.
     *
     * <p>INVARIANTES DO DOMÍNIO: um título por lote; parcela zerada não aparece, salvo a das extraídas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança.
     */
    public static String render(RelatorioExtracao rel, Path entrada) {
        FechamentoExtracaoRenderer fechamento = new FechamentoExtracaoRenderer();
        String cor = AnsiCores.YELLOW;
        String titulo;
        if (rel.isInterrompidoPeloOperador()) {
            titulo = "⏹ [PARADO] EXTRAÇÃO INTERROMPIDA PELO OPERADOR";
        } else if (rel.getArquivosDetectados() == 0) {
            titulo = "⚠️ [AVISO] NENHUM ARQUIVO DE VÍDEO SUPORTADO FOI ENCONTRADO!";
        } else if (rel.getArquivosJaExistentes() == rel.getArquivosDetectados()) {
            cor = AnsiCores.CYAN;
            titulo = "[JÁ EXTRAÍDAS] " + (rel.getArquivosJaExistentes() == 1 ? "A legenda já estava"
                : "As " + rel.getArquivosJaExistentes() + " legendas já estavam") + " na pasta; nada foi regravado.";
        } else if (rel.getLegendasExtraidas() == 0) {
            titulo = "⚠️ [ALERTA] NENHUMA LEGENDA [" + rel.getFormatoAlvo().name() + "] FOI EXTRAÍDA!";
        } else if (rel.temFalha()) {
            titulo = "⚠️ [ATENÇÃO] EXTRAÇÃO FINALIZADA COM FALHA — confira os itens em vermelho";
        } else if (rel.getFaixasParaConferir() > 0) {
            titulo = "⚠️ [ATENÇÃO] EXTRAÇÃO FINALIZADA, COM LEGENDA A CONFERIR";
        } else {
            cor = AnsiCores.GREEN;
            titulo = "🎉 [SUCESSO] EXTRAÇÃO DE LEGENDAS FINALIZADA COM SUCESSO!";
        }
        fechamento.linha(cor, BORDA).linha(cor, "  " + titulo).linha(cor, BORDA);
        if (rel.getArquivosDetectados() == 0 && !rel.isInterrompidoPeloOperador()) {
            fechamento.linha(AnsiCores.CYAN, "  • Caminho informado : " + entrada).linha(AnsiCores.YELLOW, "  • Formatos suportados: "
                + ".mkv/.webm (MKVToolNix) e .mp4/.m4v/.mov/.avi/.ts/.m2ts/.flv/.wmv (ffmpeg).");
        } else {
            fechamento.parcelas(rel);
            fechamento.dicas(rel);
        }
        return fechamento.linha(cor, BORDA).quadro.append('\n').toString();
    }

    private void parcelas(RelatorioExtracao rel) {
        String formato = rel.getFormatoAlvo().name();
        linha(AnsiCores.CYAN, rotulo("Arquivos de Vídeo Analisados") + rel.getArquivosDetectados());
        linha(AnsiCores.GREEN, rotulo("Faixas Extraídas com Sucesso") + rel.getLegendasExtraidas() + " [" + formato + "]");
        parcela(AnsiCores.CYAN, "Já existiam (mantidas)", rel.getArquivosJaExistentes(), "");
        parcela(AnsiCores.YELLOW, "Vídeos sem Faixa " + formato, rel.getArquivosSemLegenda(), "");
        parcela(AnsiCores.YELLOW, "MKVs publicados ignorados", rel.getSaidasDoRemuxIgnoradas(),
            " (_PTBR.mkv; a pasta tem os originais)");
        parcela(AnsiCores.YELLOW, "Legendas a conferir", rel.getFaixasParaConferir(),
            " (veja as linhas [ATENÇÃO] e [CONFIRA] acima)");
        parcela(AnsiCores.RED, "Falhas de Processamento", rel.getFalhasInesperadas(), "");
        parcela(AnsiCores.RED, "Tempo Esgotado", rel.getTimeouts(), "");
        if (rel.isInterrompidoPeloOperador()) {
            linha(AnsiCores.YELLOW, rotulo("Vídeos não processados") + rel.getNaoProcessadosPorParada());
            linha(AnsiCores.YELLOW, "  💡 Rode de novo para continuar: o que já foi extraído é preservado (JÁ EXISTE).");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que fazer agora: ler a legenda que saiu como imagem, trocar o formato ou procurar
     * legenda queimada no vídeo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a leitura de imagem é lembrada uma vez por lote, e só quando há legenda na pasta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nada a dizer, não acrescenta linha; nunca lança.
     */
    private void dicas(RelatorioExtracao rel) {
        FormatoLegenda formato = rel.getFormatoAlvo();
        if ((formato == FormatoLegenda.PGS || formato == FormatoLegenda.VOBSUB)
                && rel.getLegendasExtraidas() + rel.getArquivosJaExistentes() > 0) {
            linha(AnsiCores.CYAN, "  💡 Esta legenda é imagem, não texto: antes de traduzir, passe pela 1.5, "
                + "\"Ler Legenda em Imagem\".");
        }
        int semNenhuma = rel.getSemFaixaNenhuma();
        int textoNaoGravado = rel.getSemFaixaComTextoNaoSuportado();
        if (semNenhuma > 0) {
            linha(AnsiCores.YELLOW, "  💡 " + semNenhuma
                + " vídeo(s) sem faixa de legenda: ela pode estar queimada na imagem (hardsub).");
        }
        if (textoNaoGravado > 0) {
            linha(AnsiCores.YELLOW, "  💡 " + textoNaoGravado + " vídeo(s) têm legenda de texto, mas em formato que a "
                + "extração ainda não grava (mov_text do MP4, WebVTT). Não é hardsub.");
        }
        if (rel.getArquivosSemLegenda() > semNenhuma + textoNaoGravado) {
            linha(AnsiCores.YELLOW, "  💡 Há legenda em outro formato: veja as linhas [SEM FAIXA "
                + rel.getFormatoAlvo().name() + "] acima e troque o formato.");
        }
    }

    private void parcela(String cor, String nome, int quantidade, String explicacao) {
        if (quantidade > 0) {
            linha(cor, rotulo(nome) + quantidade + explicacao);
        }
    }

    private static String rotulo(String nome) {
        return String.format("  • %-28s : ", nome);
    }

    private FechamentoExtracaoRenderer linha(String cor, String texto) {
        quadro.append(cor).append(texto).append(AnsiCores.RESET).append('\n');
        return this;
    }
}

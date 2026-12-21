package org.traducao.projeto.legendasExtracao.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;
import org.traducao.projeto.legendasExtracao.domain.ExtratorException;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * PROPÓSITO DE NEGÓCIO: a legenda de DVD são dois arquivos de mesmo nome: o {@code .idx}, com os tempos e as
 * cores, e o {@code .sub}, com os desenhos. Um sem o outro não serve, e tem cara de legenda pronta. Aqui os dois
 * chegam juntos à pasta de saída, ou nenhum chega.
 *
 * <p>INVARIANTES DO DOMÍNIO: os dois nascem em {@value #PASTA_DE_TRABALHO}, que a extração e a leitura de imagem
 * não olham, e só saem de lá conferidos. O {@code .sub} vai primeiro e o {@code .idx} por último: quem procura
 * legenda procura o {@code .idx}, e ele só aparece com o par completo. Nunca troca nem apaga um arquivo que já
 * estava na pasta de saída, nem o que não é desta extração na pasta de trabalho.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ExtratorException} e devolve a pasta de saída como estava. Queda
 * entre os dois passos, ou trava que não deixe desfazer, deixa só o {@code .sub}, e a extração seguinte completa
 * o par.
 */
final class ParVobSub {

    static final String PASTA_DE_TRABALHO = "_kronos_extraindo";
    private static final Logger log = LoggerFactory.getLogger(ParVobSub.class);

    private final Path idx;
    private final Path sub;
    private final Path pasta;
    private final Path idxNovo;
    private final Path subNovo;

    ParVobSub(Path idx) {
        this.idx = idx;
        this.sub = desenhosDe(idx);
        this.pasta = idx.resolveSibling(PASTA_DE_TRABALHO);
        this.idxNovo = pasta.resolve(idx.getFileName());
        this.subNovo = desenhosDe(idxNovo);
    }

    /** O {@code .sub} que acompanha este {@code .idx}: mesmo nome, mesma pasta. */
    static Path desenhosDe(Path idx) {
        return idx.resolveSibling(idx.getFileName().toString().replaceFirst("[.][^.]*$", "") + ".sub");
    }

    /** Se os dois já estão na pasta de saída. */
    boolean completo() {
        return Files.exists(idx) && Files.exists(sub);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: extrai, confere e entrega os dois arquivos.
     *
     * <p>INVARIANTES DO DOMÍNIO: sobra desta mesma legenda na pasta de trabalho é limpa antes, e a pasta some no
     * fim em qualquer desfecho, salvo se tiver outra coisa dentro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe; a falha do programa de extração passa adiante como veio.
     *
     * @param programa recebe o caminho do {@code .idx} a gravar e grava o {@code .sub} ao lado
     */
    void extrair(Consumer<Path> programa) {
        try {
            Files.createDirectories(pasta);
            Files.deleteIfExists(idxNovo);
            Files.deleteIfExists(subNovo);
        } catch (IOException e) {
            throw new ExtratorException("Não foi possível preparar a pasta de trabalho " + pasta + ": "
                + MotivoDaFalha.doSistema(e) + ". Se não houver outra extração em andamento, tire-a da pasta de saída "
                + "e extraia de novo.", e);
        }
        try {
            programa.accept(idxNovo);
            ValidadorSaidaExtracao.validar(idxNovo, FormatoLegenda.VOBSUB);
            publicar();
        } finally {
            apagar(idxNovo);
            apagar(subNovo);
            apagar(pasta);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: leva para a pasta de saída o que falta do par já conferido.
     *
     * <p>INVARIANTES DO DOMÍNIO: olha os dois antes de mover o primeiro; o {@code .idx} é sempre o último.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o {@code .idx}, tira da pasta o {@code .sub} que acabou de pôr, e só
     * esse; a {@link ExtratorException} passa adiante.
     */
    private void publicar() {
        boolean faltaSub = falta(sub, subNovo, idx);
        boolean faltaIdx = falta(idx, idxNovo, sub);
        if (faltaSub) {
            mover(subNovo, sub);
        }
        if (faltaIdx) {
            try {
                mover(idxNovo, idx);
            } catch (ExtratorException e) {
                if (faltaSub) {
                    apagar(sub);
                }
                throw e;
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se este arquivo do par ainda precisa ir para a pasta de saída.
     *
     * <p>INVARIANTES DO DOMÍNIO: o que já está lá só é aproveitado se for byte a byte o que acabou de sair do
     * vídeo; roda para os dois antes de mover qualquer um.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo de outra origem lança {@link ExtratorException}, que diz qual é
     * e o que fazer; nada foi mudado até aqui.
     */
    private static boolean falta(Path naPasta, Path novo, Path parceiro) {
        try {
            if (!Files.exists(naPasta)) {
                return true;
            }
            if (ArquivoAtomicoUtil.executarComTentativas(() -> Files.mismatch(naPasta, novo)) == -1) {
                return false;
            }
        } catch (IOException e) {
            throw new ExtratorException("Não foi possível comparar " + naPasta.getFileName()
                + ", que já está na pasta de saída: " + MotivoDaFalha.doSistema(e) + ". Nada foi mudado: tire "
                + naPasta.getFileName() + " da pasta e extraia de novo.", e);
        }
        throw new ExtratorException(naPasta.getFileName() + " está sozinho na pasta de saída, sem o "
            + parceiro.getFileName() + ", e não é o deste vídeo. Nada foi mudado: tire " + naPasta.getFileName()
            + " da pasta e extraia de novo.");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: dá a um arquivo do par o lugar final.
     *
     * <p>INVARIANTES DO DOMÍNIO: destino ocupado é recusado, nunca trocado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link ExtratorException} com o motivo que o sistema deu.
     */
    private static void mover(Path novo, Path destino) {
        try {
            ArquivoAtomicoUtil.moverSemSobrescrever(novo, destino);
        } catch (IOException e) {
            throw new ExtratorException("Não foi possível pôr " + destino.getFileName() + " na pasta de saída: "
                + MotivoDaFalha.doSistema(e) + ". A legenda não foi entregue: extraia de novo.", e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: limpa o que esta extração criou.
     *
     * <p>INVARIANTES DO DOMÍNIO: pasta com qualquer coisa dentro não é apagada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registra no log e segue, para não esconder o desfecho da extração.
     */
    private static void apagar(Path alvo) {
        try {
            ArquivoAtomicoUtil.executarComTentativas(() -> Files.deleteIfExists(alvo));
        } catch (DirectoryNotEmptyException e) {
            log.info("{} ficou: tem arquivo que não é desta extração", alvo);
        } catch (IOException e) {
            log.warn("Não foi possível apagar {}: {}", alvo, MotivoDaFalha.doSistema(e));
        }
    }
}

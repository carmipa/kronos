package org.traducao.projeto.legendasOcr.infrastructure;

import jakarta.enterprise.context.ApplicationScoped;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.CopiaDaLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: grava a legenda com o mesmo escritor das outras telas, confere, lendo de volta, se o
 * que ficou no disco é o que foi montado, e reconhece depois se alguém mexeu nela.
 *
 * <p>INVARIANTES DO DOMÍNIO: a conferência é feita num rascunho ao lado; o nome final só aparece com o
 * arquivo já conferido. A marca que diz se a legenda foi editada está dentro dela
 * ({@link AssinaturaDaLegenda}), então uma queda do programa não faz legenda editada passar por intacta.
 * Legenda igual à que está na pasta não gera cópia nem é regravada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@code ConversaoOcrException}, e o arquivo que já existia continua
 * inteiro. Rascunho que não sai da pasta vira aviso no log e não muda o resultado.
 */
@ApplicationScoped
public class GravadorAss implements GravadorLegendaPort {

    private static final Logger log = LoggerFactory.getLogger(GravadorAss.class);

    private final EscritorLegendaAss escritor;
    private final LeitorLegendaAss leitor;

    public GravadorAss(EscritorLegendaAss escritor, LeitorLegendaAss leitor) {
        this.escritor = escritor;
        this.leitor = leitor;
    }

    @Override
    public Rodada novaRodada() {
        return new RodadaNoDisco(CopiaDaLegenda.daRodada("legendas-ocr", "conversao"));
    }

    private final class RodadaNoDisco implements Rodada {

        private final CopiaDaLegenda copias;

        private RodadaNoDisco(CopiaDaLegenda copias) {
            this.copias = copias;
        }

        @Override
        public Optional<Path> gravar(DocumentoLegenda documento, Path destino) {
            DocumentoLegenda assinada = AssinaturaDaLegenda.assinar(documento);
            Path rascunho = destino.resolveSibling(destino.getFileName() + ".conferindo");
            try {
                escritor.escrever(rascunho, assinada);
                if (!assinada.equals(leitor.ler(rascunho))) {
                    throw new ConversaoOcrException(CausaFalha.GRAVACAO,
                        "A legenda lida de volta do disco saiu diferente da montada");
                }
                if (Files.exists(destino) && Files.mismatch(rascunho, destino) == -1) {
                    return Optional.empty();
                }
                Optional<Path> copia = copiar(destino);
                ArquivoAtomicoUtil.substituirAtomico(rascunho, destino, () -> exigirIntacta(destino));
                return copia;
            } catch (IOException e) {
                throw naoGravou(destino, MotivoDaFalha.doSistema(e), e);
            } catch (ArquivoLegendaException e) {
                throw naoGravou(destino, e.getCause() == null
                    ? "a legenda lida de volta do disco não abre" : MotivoDaFalha.doSistema(e.getCause()), e);
            } finally {
                apagar(rascunho);
            }
        }

        @Override
        public Optional<Path> retirar(Path legenda) {
            try {
                Optional<Path> copia = copiar(legenda);
                exigirIntacta(legenda);
                Files.deleteIfExists(legenda);
                return copia;
            } catch (IOException e) {
                throw new ConversaoOcrException(CausaFalha.GRAVACAO,
                    "Não consegui tirar " + legenda + ": " + MotivoDaFalha.doSistema(e), e);
            }
        }

        /** O leitor abre o arquivo por conta própria: a versão é conferida antes e depois dele. */
        @Override
        public Lida ler(Path legenda) {
            try {
                String versao = versao(legenda);
                DocumentoLegenda documento = leitor.ler(legenda);
                if (!versao(legenda).equals(versao)) {
                    throw new ConversaoOcrException(CausaFalha.GRAVACAO,
                        legenda.getFileName() + " estava sendo gravada. Tente de novo");
                }
                return new Lida(versao, documento);
            } catch (IOException e) {
                throw new ConversaoOcrException(CausaFalha.GRAVACAO,
                    "Não consegui ler " + legenda + ": " + MotivoDaFalha.doSistema(e), e);
            }
        }

        private static String versao(Path legenda) throws IOException {
            try {
                return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(legenda)));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public boolean foiMudada(Path legenda) {
            if (Files.notExists(legenda)) {
                return false;
            }
            try {
                return !AssinaturaDaLegenda.confere(leitor.ler(legenda));
            } catch (ArquivoLegendaException e) {
                log.warn("{} não abre como legenda; tratada como editada", legenda, e);
                return true;
            }
        }

        @Override
        public void exigirPasta(Path pasta) {
            try {
                Files.createDirectories(pasta);
                Path teste = Files.createTempFile(pasta, "kronos", ".teste");
                try {
                    Files.writeString(teste, "teste");
                } finally {
                    ArquivoAtomicoUtil.executarComTentativas(() -> Files.deleteIfExists(teste));
                }
            } catch (IOException e) {
                throw new ConversaoOcrException(CausaFalha.GRAVACAO, "Não dá para gravar na pasta " + pasta + ": "
                    + MotivoDaFalha.doSistema(e) + ". Escolha outra pasta de saída", e);
            }
        }

        private Optional<Path> copiar(Path legenda) throws IOException {
            return Files.exists(legenda)
                ? Optional.of(copias.guardar(legenda, legenda.toAbsolutePath().getParent())) : Optional.empty();
        }

        /** Última pergunta antes de trocar ou apagar: a leitura das imagens leva tempo e a pessoa pode salvar no meio. */
        private void exigirIntacta(Path legenda) {
            if (foiMudada(legenda)) {
                throw new ConversaoOcrException(CausaFalha.LEGENDA_EDITADA, legenda.getFileName()
                    + " mudou durante a conversão; não mexi nela. Para converter de novo, tire-a da pasta");
            }
        }
    }

    private static ConversaoOcrException naoGravou(Path destino, String motivo, Exception origem) {
        return new ConversaoOcrException(CausaFalha.GRAVACAO, "Não consegui gravar " + destino + ": " + motivo, origem);
    }

    private static void apagar(Path rascunho) {
        try {
            Files.deleteIfExists(rascunho);
        } catch (IOException e) {
            log.warn("O rascunho {} continua na pasta", rascunho, e);
        }
    }
}

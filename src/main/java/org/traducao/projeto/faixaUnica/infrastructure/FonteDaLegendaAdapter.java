package org.traducao.projeto.faixaUnica.infrastructure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.core.io.ArquivosDaPasta;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.faixaUnica.domain.EstadoDaFaixa;
import org.traducao.projeto.faixaUnica.domain.exceptions.FaixaUnicaException;
import org.traducao.projeto.faixaUnica.domain.ports.FonteDaLegendaPort;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.FaixaUnicaPtBr;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * PROPÓSITO DE NEGÓCIO: encontra as legendas de uma pasta e lê cada uma, esteja ela solta ou dentro do vídeo.
 *
 * <p>INVARIANTES DO DOMÍNIO: a origem só é lida. Legenda que só abriria com letras trocadas não é lida.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: toda falha vira {@link FaixaUnicaException} com o motivo em português.
 */
@Component
public class FonteDaLegendaAdapter implements FonteDaLegendaPort {

    private static final Logger log = LoggerFactory.getLogger(FonteDaLegendaAdapter.class);
    private static final List<String> EXTENSOES = List.of(".ass", ".srt", ".mkv");

    private final LeitorLegendaAss ass;
    private final LeitorLegendaSrt srt;
    private final LegendaDoVideo video;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe os leitores de legenda do KRONOS e quem a tira do vídeo.
     * <p>INVARIANTES DO DOMÍNIO: são os mesmos leitores das outras telas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo só falha no primeiro uso.
     */
    public FonteDaLegendaAdapter(LeitorLegendaAss ass, LeitorLegendaSrt srt, LegendaDoVideo video) {
        this.ass = ass;
        this.srt = srt;
        this.video = video;
    }

    @Override
    public List<Path> arquivos(Path entrada) {
        if (Files.isRegularFile(entrada)) {
            return serve(entrada) ? List.of(entrada) : List.of();
        }
        try {
            ArquivosDaPasta achados = ArquivosDaPasta.sob(entrada);
            if (!achados.naoAbriram().isEmpty()) {
                throw new FaixaUnicaException(EstadoDaFaixa.NAO_VERIFICADA,
                    "Parte da pasta não pôde ser aberta: " + achados.naoAbriram().getFirst());
            }
            return achados.arquivos().stream()
                .filter(a -> serve(a) && !daPastaDasFaixas(entrada.relativize(a))).sorted().toList();
        } catch (IOException e) {
            throw falha(MotivoDaFalha.aoLerPasta(entrada, e), e);
        }
    }

    @Override
    public DocumentoLegenda ler(Path arquivo) {
        if (!extensao(arquivo).equals(".mkv")) {
            return lerLegenda(arquivo);
        }
        Path pasta = null;
        try {
            pasta = Files.createTempDirectory("kronos-faixa-unica");
            return lerLegenda(video.extrair(arquivo, pasta));
        } catch (IOException e) {
            throw falha("a pasta temporária não pôde ser criada: " + MotivoDaFalha.doSistema(e), e);
        } finally {
            apagar(pasta);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê um arquivo de legenda solto.
     * <p>INVARIANTES DO DOMÍNIO: a codificação do ASS é conferida antes, porque o leitor abre qualquer coisa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o arquivo fica sem verificar, com o motivo.
     */
    private DocumentoLegenda lerLegenda(Path arquivo) {
        try {
            if (extensao(arquivo).equals(".srt")) {
                return srt.ler(arquivo);
            }
            if (letrasTrocadas(Files.readAllBytes(arquivo))) {
                throw new FaixaUnicaException(EstadoDaFaixa.NAO_VERIFICADA, "a legenda foi gravada numa codificação que não"
                    + " dá para reconhecer. Abra no Aegisub e salve em UTF-8");
            }
            return ass.ler(arquivo);
        } catch (FaixaUnicaException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw falha("a legenda não pôde ser lida: " + MotivoDaFalha.doSistema(e), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a legenda fora do UTF-8 não é a codificação antiga do português no Windows.
     * <p>INVARIANTES DO DOMÍNIO: em português quase toda palavra com acento também tem letra comum; em russo ou grego a
     * palavra inteira é de letras acima do ASCII. Byte sem letra nessa codificação também denuncia outra língua.
     * <p>COMPORTAMENTO EM CASO DE FALHA: UTF-8 válido ou arquivo com marca de codificação devolve {@code false}.
     */
    private static boolean letrasTrocadas(byte[] bytes) {
        boolean utf16 = bytes.length > 1 && ((bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xFE)
            || (bytes[0] == (byte) 0xFE && bytes[1] == (byte) 0xFF));
        if (utf16) {
            return false;
        }
        try {
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
            return false;
        } catch (CharacterCodingException e) {
            log.debug("Legenda fora do UTF-8", e);
        }
        int misturadas = 0;
        int soAltas = 0;
        int comuns = 0;
        int altas = 0;
        for (int i = 0; i <= bytes.length; i++) {
            int b = i < bytes.length ? bytes[i] & 0xFF : ' ';
            if (b == 0x81 || b == 0x8D || b == 0x8F || b == 0x90 || b == 0x9D) {
                return true;
            }
            if (b >= 0xC0) {
                altas++;
            } else if (b < 0x80 && Character.isLetter(b)) {
                comuns++;
            } else {
                misturadas += altas > 0 && comuns > 0 ? 1 : 0;
                soAltas += altas > 1 && comuns == 0 ? 1 : 0;
                altas = 0;
                comuns = 0;
            }
        }
        return soAltas > misturadas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o arquivo é legenda ou vídeo que a tela aceita.
     * <p>INVARIANTES DO DOMÍNIO: maiúsculas na extensão não mudam nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem extensão devolve {@code false}.
     */
    private static boolean serve(Path arquivo) {
        return EXTENSOES.contains(extensao(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a extensão do arquivo, com o ponto.
     * <p>INVARIANTES DO DOMÍNIO: sempre em minúsculas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem ponto devolve texto vazio.
     */
    private static String extensao(Path arquivo) {
        String nome = arquivo.getFileName().toString().toLowerCase(Locale.ROOT);
        return nome.contains(".") ? nome.substring(nome.lastIndexOf('.')) : "";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o caminho passa pela pasta das faixas já geradas.
     * <p>INVARIANTES DO DOMÍNIO: recebe o caminho a partir da pasta indicada, para valer só o que está dentro dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean daPastaDasFaixas(Path relativo) {
        for (Path parte : relativo) {
            if (parte.toString().equalsIgnoreCase(FaixaUnicaPtBr.PASTA)) {
                return true;
            }
        }
        return false;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: apaga a pasta temporária da extração.
     * <p>INVARIANTES DO DOMÍNIO: só a pasta criada nesta leitura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: avisa no log e segue; a legenda já foi lida.
     */
    private static void apagar(Path pasta) {
        if (pasta == null) {
            return;
        }
        try (var conteudo = Files.list(pasta)) {
            for (Path arquivo : conteudo.toList()) {
                Files.delete(arquivo);
            }
            Files.delete(pasta);
        } catch (IOException e) {
            log.warn("A pasta temporária {} não pôde ser apagada", pasta, e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a falha de leitura com a causa guardada para o log.
     * <p>INVARIANTES DO DOMÍNIO: falha de leitura nunca sai como recusa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só monta a exceção.
     */
    private static FaixaUnicaException falha(String mensagem, Exception causa) {
        FaixaUnicaException falha = new FaixaUnicaException(EstadoDaFaixa.NAO_VERIFICADA, mensagem);
        falha.initCause(causa);
        return falha;
    }
}

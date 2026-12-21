package org.traducao.projeto.legendasExtracao.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legendasExtracao.application.strategy.ExtratorVobSubStrategy;
import org.traducao.projeto.legendasExtracao.domain.ExtratorException;
import org.traducao.projeto.legendasExtracao.domain.FaixaLegenda;
import org.traducao.projeto.legendasExtracao.domain.FormatoLegenda;
import org.traducao.projeto.legendasExtracao.domain.RelatorioExtracao;
import org.traducao.projeto.legendasExtracao.domain.StatusExtracao;
import org.traducao.projeto.legendasExtracao.infrastructure.adapters.MkvToolNixAdapter;
import org.traducao.projeto.legendasExtracao.infrastructure.config.ExtratorProperties;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: extrai a legenda de DVD de um vídeo real pelo caminho de produção e confere, nos arquivos
 * relidos do disco, que o par é byte a byte o que o mkvextract grava chamado à parte.
 *
 * <p>INVARIANTES DO DOMÍNIO: o vídeo só é lido; tudo é gravado em pasta temporária, e a telemetria é de mentira. O
 * nome do vídeo vem de {@code -Dkronos.extracao.dvd}; a saída só traz números.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem o vídeo, sem o MKVToolNix ou sem legenda de DVD nele, o teste é pulado
 * dizendo NAO VERIFICADO.
 */
@EnabledIfSystemProperty(named = "kronos.medicao", matches = "true")
class MedicaoExtracaoDvdIT {

    @TempDir
    Path base;

    @Test
    @DisplayName("DVD: o par gravado e igual ao do mkvextract, e rodar de novo nao mexe nele")
    void parIgualAoDoPrograma() throws Exception {
        Path video = Path.of(System.getProperty("kronos.extracao.dvd", "video-ausente"));
        Assumptions.assumeTrue(Files.isRegularFile(video), "NAO VERIFICADO: sem o video (use -Dkronos.extracao.dvd)");
        MkvToolNixAdapter adaptador = new MkvToolNixAdapter(new ExtratorProperties(), new ObjectMapper());
        try {
            adaptador.validarInfraestrutura();
        } catch (ExtratorException e) {
            Assumptions.abort("NAO VERIFICADO: " + e.getMessage());
        }
        Optional<FaixaLegenda> faixa =
            new ExtratorVobSubStrategy().selecionarMelhorFaixa(adaptador.identificarFaixas(video));
        Assumptions.assumeTrue(faixa.isPresent(), "NAO VERIFICADO: o video nao tem legenda de DVD");

        Path aParte = Files.createDirectory(base.resolve("a-parte")).resolve("legenda.idx");
        assertEquals(0, new ProcessBuilder(mkvextract(), "tracks", video.toString(), faixa.get().id() + ":" + aParte)
            .redirectErrorStream(true).redirectOutput(base.resolve("mkvextract.log").toFile()).start().waitFor());

        Path saida = base.resolve("saida");
        RelatorioExtracao primeira = extrair(adaptador, video, saida);
        assertEquals(StatusExtracao.SUCESSO, primeira.getItens().getLast().status());
        Path idx = saida.resolve(primeira.getItens().getLast().arquivoGerado());
        Path sub = ParVobSub.desenhosDe(idx);
        assertEquals(Stream.of(idx, sub).sorted().toList(), naPasta(saida));
        assertEquals(-1, Files.mismatch(aParte, idx));
        assertEquals(-1, Files.mismatch(ParVobSub.desenhosDe(aParte), sub));
        long imagens = Files.readString(idx, StandardCharsets.ISO_8859_1).lines()
            .filter(linha -> linha.startsWith("timestamp:")).count();
        assertTrue(imagens > 0, "legenda sem imagem nenhuma");
        assertEquals(0, primeira.getFaixasParaConferir(), "o video declara " + faixa.get().falasDeclaradas());

        RelatorioExtracao segunda = extrair(adaptador, video, saida);
        assertEquals(StatusExtracao.JA_EXISTE, segunda.getItens().getLast().status());
        assertEquals(Stream.of(idx, sub).sorted().toList(), naPasta(saida));
        assertEquals(-1, Files.mismatch(aParte, idx));
        assertEquals(-1, Files.mismatch(ParVobSub.desenhosDe(aParte), sub));
        System.out.printf("EXTRACAO DVD: faixa %d, %d imagens (o video declara %d), .idx %d bytes %s, .sub %d bytes %s%n",
            faixa.get().id(), imagens, faixa.get().falasDeclaradas(), Files.size(idx), sha256(idx), Files.size(sub),
            sha256(sub));

        Files.write(aParte, new byte[] {'!'}, StandardOpenOption.APPEND);
        assertTrue(Files.mismatch(aParte, idx) >= 0, "instrumento cego: um byte a mais nao foi acusado");
    }

    private static RelatorioExtracao extrair(MkvToolNixAdapter adaptador, Path video, Path saida) {
        TelemetriaService semRegistro = new TelemetriaService() {
            @Override
            public void registrarOperacao(OperacaoTelemetria operacao) {
                // A medição não pode entrar na telemetria de verdade.
            }
        };
        return new ExtrairLegendaUseCase(List.of(adaptador), List.of(new ExtratorVobSubStrategy()), semRegistro)
            .executar(video, saida, FormatoLegenda.VOBSUB);
    }

    private static List<Path> naPasta(Path pasta) throws IOException {
        try (Stream<Path> tudo = Files.list(pasta)) {
            return tudo.sorted().toList();
        }
    }

    private static String mkvextract() {
        Path instalado = Path.of(Optional.ofNullable(System.getenv("ProgramFiles")).orElse(""), "MKVToolNix",
            "mkvextract.exe");
        return Files.exists(instalado) ? instalado.toString() : "mkvextract";
    }

    private static String sha256(Path arquivo) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(arquivo)));
    }
}

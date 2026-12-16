package org.traducao.projeto.core.io;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.core.io.IntegridadeVideo.Conferencia;
import org.traducao.projeto.core.io.IntegridadeVideo.Estado;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.traducao.projeto.core.io.VideosDeTeste.SEGMENTO;
import static org.traducao.projeto.core.io.VideosDeTeste.VAZIO;
import static org.traducao.projeto.core.io.VideosDeTeste.cabecalho;
import static org.traducao.projeto.core.io.VideosDeTeste.elemento;
import static org.traducao.projeto.core.io.VideosDeTeste.juntar;
import static org.traducao.projeto.core.io.VideosDeTeste.mkv;
import static org.traducao.projeto.core.io.VideosDeTeste.naoDeclarado;

/**
 * PROPÓSITO DE NEGÓCIO: o vídeo que o download não terminou é recusado, e nenhum vídeo bom é.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada recusa tem ao lado o arquivo parecido que tem de passar.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: recusa de vídeo bom e aceite de vídeo incompleto reprovam.
 */
class IntegridadeVideoTest {

    @TempDir
    Path pasta;

    private Conferencia conferir(String nome, byte[] conteudo) throws IOException {
        return IntegridadeVideo.conferir(Files.write(pasta.resolve(nome), conteudo));
    }

    @Test
    @DisplayName("um byte a menos que o declarado é incompleto; o exato e o maior passam")
    void fronteiraDoTamanho() throws IOException {
        Conferencia falta = conferir("falta.mkv", mkv(600, 599));
        assertEquals(Estado.INCOMPLETO, falta.estado());
        assertEquals("Vídeo incompleto: falta 1 byte dos 638 bytes que ele mesmo declara. Baixe ou copie de "
            + "novo; se for a única cópia que existe, regrave-o no MKVToolNix.", falta.recusa().orElseThrow());

        assertEquals(Estado.INTEIRO, conferir("exato.mkv", mkv(600, 600)).estado());
        assertEquals(Estado.INTEIRO, conferir("lixo no fim.mkv", mkv(600, 900)).estado());
        assertTrue(conferir("exato2.mkv", mkv(600, 600)).recusa().isEmpty());
    }

    @Test
    @DisplayName("a extensão e o acento no caminho não mudam a conferência")
    void webmECaminhoComAcento() throws IOException {
        assertEquals(Estado.INCOMPLETO, conferir("Ação é já.webm", mkv(600, 10)).estado());
        assertEquals(Estado.INTEIRO, conferir("Ação ok 第01話.webm", mkv(600, 600)).estado());
    }

    @Test
    @DisplayName("gravação ao vivo não declara tamanho: segue para o programa, em qualquer largura")
    void tamanhoNaoDeclarado() throws IOException {
        for (int largura : new int[]{1, 4, 8}) {
            byte[] v = juntar(cabecalho(20), elemento(SEGMENTO, naoDeclarado(largura), largura), new byte[50]);
            assertEquals(Estado.NAO_VERIFICADO, conferir("vivo" + largura + ".mkv", v).estado(), "largura " + largura);
        }
        byte[] quase = juntar(cabecalho(20), elemento(SEGMENTO, naoDeclarado(1) - 1, 1), new byte[50]);
        assertEquals(Estado.INCOMPLETO, conferir("quase.mkv", quase).estado(), "126 é tamanho, 127 é não declarado");
    }

    @Test
    @DisplayName("espaço reservado antes do conteúdo e cabeçalho maior que 4 KB não confundem a conta")
    void conteudoLongeDoInicio() throws IOException {
        byte[] reservado = juntar(elemento(VAZIO, 6_000, 8), new byte[6_000]);
        byte[] inicio = juntar(cabecalho(5_000), reservado);
        assertEquals(Estado.INTEIRO,
            conferir("longe.mkv", juntar(inicio, elemento(SEGMENTO, 300, 8), new byte[300])).estado());
        assertEquals(Estado.INCOMPLETO,
            conferir("longe cortado.mkv", juntar(inicio, elemento(SEGMENTO, 300, 8), new byte[299])).estado());
    }

    @Test
    @DisplayName("arquivo vazio, só de zeros ou de 3 bytes")
    void arquivosMinusculos() throws IOException {
        String semConteudo = "Vídeo sem conteúdo no começo: o download não terminou. Espere terminar, ou baixe de "
            + "novo, e rode outra vez.";
        assertEquals(semConteudo, conferir("nada.mkv", new byte[0]).recusa().orElseThrow());
        assertEquals(semConteudo, conferir("zeros.mp4", new byte[9_000]).recusa().orElseThrow());
        assertEquals(semConteudo, conferir("tres zeros.mkv", new byte[3]).recusa().orElseThrow());
        assertEquals(Estado.NAO_VERIFICADO, conferir("tres.mkv", new byte[]{1, 2, 3}).estado());

        byte[] umByteNoFim = new byte[4_096];
        umByteNoFim[4_095] = 1;
        Path quase = Files.write(pasta.resolve("quase zeros.ts"), umByteNoFim);
        assertEquals(Estado.NAO_VERIFICADO, IntegridadeVideo.conferir(quase).estado());
        assertEquals(Estado.NAO_VERIFICADO, IntegridadeVideo.conferir(() ->
            new Canal(Files.newByteChannel(quase), new AtomicInteger(), new AtomicInteger())).estado(), "leitura aos pedaços");
    }

    @Test
    @DisplayName("MP4 com nome de MKV e cabeçalho sem conteúdo seguem para o programa decidir")
    void oQueNaoEMatroska() throws IOException {
        byte[] mp4 = juntar(new byte[]{0, 0, 0, 32}, "ftypisom".getBytes(), new byte[200]);
        assertEquals(Estado.NAO_VERIFICADO, conferir("mp4.mkv", mp4).estado());
        assertTrue(conferir("mp4b.mkv", mp4).recusa().isEmpty());
        assertEquals(Estado.NAO_VERIFICADO, conferir("so cabecalho.mkv", cabecalho(20)).estado());
        assertEquals(Estado.NAO_VERIFICADO, conferir("cabecalho cortado.mkv",
            java.util.Arrays.copyOf(cabecalho(5_000), 100)).estado());
        assertEquals(Estado.NAO_VERIFICADO, conferir("sem cabecalho.mkv",
            juntar(elemento(SEGMENTO, 900, 8), new byte[30])).estado());
        byte[] inicioDoConteudo = java.util.Arrays.copyOf(elemento(SEGMENTO, 300, 8), 6);
        assertEquals(Estado.NAO_VERIFICADO, conferir("cortado no tamanho.mkv",
            juntar(cabecalho(20), inicioDoConteudo)).estado());
        byte[] semTamanho = juntar(cabecalho(20), java.util.Arrays.copyOf(inicioDoConteudo, 4), new byte[60]);
        assertEquals(Estado.NAO_VERIFICADO, conferir("tamanho ilegivel.mkv", semTamanho).estado());
        byte[] espacoSemTamanho = juntar(cabecalho(20), new byte[]{(byte) VAZIO, 0, 0, 0, 0, 0, 0, 0, 0, 0},
            elemento(SEGMENTO, 900, 8));
        assertEquals(Estado.NAO_VERIFICADO, conferir("espaco sem tamanho.mkv", espacoSemTamanho).estado());
    }

    @Test
    @DisplayName("cabeçalho que só tem espaços reservados não prende a leitura")
    void muitosEspacosReservadosNaoPrendem() throws IOException {
        byte[][] partes = new byte[5_000][];
        partes[0] = cabecalho(20);
        for (int i = 1; i < partes.length; i++) {
            partes[i] = elemento(VAZIO, 0, 1);
        }
        AtomicInteger leituras = new AtomicInteger();
        Path arquivo = Files.write(pasta.resolve("espacos.mkv"), juntar(partes));
        Conferencia c = IntegridadeVideo.conferir(() -> new Canal(Files.newByteChannel(arquivo), leituras, new AtomicInteger()));
        assertEquals(Estado.NAO_VERIFICADO, c.estado());
        assertTrue(leituras.get() < 100, "leituras: " + leituras.get());
    }

    @Test
    @DisplayName("quem não deixa ler não vira vídeo incompleto, e o arquivo nunca fica aberto")
    void erroDeLeituraDizQueNaoLeu() throws IOException {
        Conferencia c = IntegridadeVideo.conferir(() -> {
            throw new java.nio.file.AccessDeniedException("x.mkv");
        });
        assertEquals(Estado.NAO_LIDO, c.estado());
        assertEquals("Não foi possível ler o vídeo: acesso negado.", c.recusa().orElseThrow());

        AtomicInteger fechamentos = new AtomicInteger();
        Path bom = Files.write(pasta.resolve("bom.mkv"), mkv(600, 600));
        IntegridadeVideo.conferir(() -> new Canal(Files.newByteChannel(bom), new AtomicInteger(), fechamentos));
        assertEquals(1, fechamentos.get());

        Conferencia noMeio = IntegridadeVideo.conferir(() -> new Canal(Files.newByteChannel(bom), null, fechamentos));
        assertEquals("Não foi possível ler o vídeo: leitura interrompida.", noMeio.recusa().orElseThrow());
        assertEquals(2, fechamentos.get());
    }

    @Test
    @DisplayName("o tamanho sai na unidade que a pessoa entende")
    void tamanhoLegivel() {
        assertEquals("1 byte", IntegridadeVideo.legivel(1));
        assertEquals("1.023 bytes", IntegridadeVideo.legivel(1_023));
        assertEquals("1 KB", IntegridadeVideo.legivel(1_024));
        assertEquals("76 MB", IntegridadeVideo.legivel(79_303_084));
        assertEquals("1,4 GB", IntegridadeVideo.legivel(1_500_000_000L));
    }

    @Test
    @DisplayName("caminho nulo é erro de quem chamou")
    void caminhoNulo() {
        assertThrows(NullPointerException.class, () -> IntegridadeVideo.conferir((Path) null));
    }

    /** Canal que conta leituras e fechamentos e entrega até 1.000 bytes por vez; sem contador de leituras, falha ao ler. */
    private record Canal(SeekableByteChannel real, AtomicInteger leituras, AtomicInteger fechamentos)
            implements SeekableByteChannel {
        @Override public int read(ByteBuffer destino) throws IOException {
            if (leituras == null) {
                throw new IOException("leitura interrompida");
            }
            leituras.incrementAndGet();
            ByteBuffer pedaco = destino.slice(destino.position(), Math.min(1_000, destino.remaining()));
            int lidos = real.read(pedaco);
            destino.position(destino.position() + Math.max(0, lidos));
            return lidos;
        }
        @Override public int write(ByteBuffer origem) { throw new UnsupportedOperationException(); }
        @Override public long position() throws IOException { return real.position(); }
        @Override public SeekableByteChannel position(long p) throws IOException { real.position(p); return this; }
        @Override public long size() throws IOException { return real.size(); }
        @Override public SeekableByteChannel truncate(long t) { throw new UnsupportedOperationException(); }
        @Override public boolean isOpen() { return real.isOpen(); }
        @Override public void close() throws IOException { fechamentos.incrementAndGet(); real.close(); }
    }
}

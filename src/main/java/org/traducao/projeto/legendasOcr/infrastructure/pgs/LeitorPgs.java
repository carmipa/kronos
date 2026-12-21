package org.traducao.projeto.legendasOcr.infrastructure.pgs;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.LeituraImagemException;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.LeitorImagemLegendaPort;
import org.traducao.projeto.legendasOcr.infrastructure.pgs.DecodificadorPgs.Desenho;
import org.traducao.projeto.legendasOcr.infrastructure.pgs.DecodificadorPgs.Recorte;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * PROPÓSITO DE NEGÓCIO: lê a legenda em imagem do Blu-ray (PGS, arquivo {@code .sup}) e entrega um
 * desenho por fala, com o tempo exato de entrada e saída.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>Todo desenho que uma tela pede é entregue, com problema ou sem.</li>
 *   <li>Letra de música e fala na mesma tela saem separadas, cada uma com o próprio tempo.</li>
 *   <li>O arquivo redesenha a tela inteira quando só uma parte muda. O mesmo desenho, no mesmo lugar
 *       e sem intervalo, é uma legenda só; mudança só de cor (o esmaecer) também. Fica a versão mais
 *       nítida.</li>
 *   <li>Início de época apaga os desenhos e as cores anteriores: tela nova não herda legenda velha.</li>
 *   <li>Desenho que usa cor sem definição, ou letra toda preta, e por isso não mostra nada, sai com
 *       problema. Só o que é todo transparente sai vazio.</li>
 *   <li>O tempo das telas só anda para a frente. Tela que volta no tempo, como nos arquivos colados um
 *       no outro, sai com problema.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo cortado, vazio ou fora do formato lança
 * {@link LeituraImagemException} com a posição. Defeito de uma imagem só sai como
 * {@link ProblemaImagem} nela.
 */
@ApplicationScoped
public class LeitorPgs implements LeitorImagemLegendaPort {

    private static final int CABECALHO = 13;
    private static final int PALETA = 0x14;
    private static final int OBJETO = 0x15;
    private static final int COMPOSICAO = 0x16;
    private static final int INICIO_DE_EPOCA = 0x80;
    private static final int RECORTADO = 0x80;
    private static final int PRIMEIRO_PEDACO = 0x80;
    private static final int ULTIMO_PEDACO = 0x40;
    private static final int DESENHOS_POR_TELA = 2;
    private static final double PULSOS_POR_MS = 90.0;
    /**
     * Nenhuma tela de disco de vídeo passa disso. Protege a memória de medida corrompida e mantém o
     * desenho, já com margem e ampliado, abaixo dos 10.000 pontos de lado que o OCR do Windows aceita.
     */
    static final int LADO_MAXIMO = 4096;

    @Override
    public TipoImagem tipo() {
        return TipoImagem.PGS;
    }

    @Override
    public void ler(Path arquivo, Consumer<ImagemLegenda> destino) {
        Leitura leitura = new Leitura(destino);
        long posicao = 0;
        try (InputStream entrada = new BufferedInputStream(Files.newInputStream(arquivo), 1 << 16)) {
            byte[] cabecalho = entrada.readNBytes(CABECALHO);
            while (cabecalho.length > 0) {
                if (cabecalho.length < CABECALHO || cabecalho[0] != 'P' || cabecalho[1] != 'G') {
                    throw quebrado(posicao);
                }
                ByteBuffer campos = ByteBuffer.wrap(cabecalho, 2, CABECALHO - 2);
                long instante = Integer.toUnsignedLong(campos.getInt());
                campos.getInt();
                int tipo = campos.get() & 0xFF;
                int tamanho = campos.getShort() & 0xFFFF;
                byte[] corpo = entrada.readNBytes(tamanho);
                if (corpo.length < tamanho) {
                    throw quebrado(posicao);
                }
                try {
                    leitura.segmento(posicao, tipo, instante, ByteBuffer.wrap(corpo));
                } catch (BufferUnderflowException e) {
                    throw quebrado(posicao);
                }
                posicao += CABECALHO + tamanho;
                cabecalho = entrada.readNBytes(CABECALHO);
            }
        } catch (IOException e) {
            throw new LeituraImagemException("Não consegui ler a legenda em imagem: " + arquivo.getFileName(), e);
        }
        if (posicao == 0) {
            throw new LeituraImagemException("A legenda em imagem está vazia: " + arquivo.getFileName());
        }
        leitura.encerrar();
    }

    private static LeituraImagemException quebrado(long posicao) {
        return new LeituraImagemException(
            "A legenda em imagem está cortada ou corrompida a partir do byte " + posicao);
    }

    /** Desenho comprimido; {@code dados} nulo quando o arquivo o entregou defeituoso. */
    private record Objeto(int largura, int altura, ByteBuffer dados) {
    }

    private record Pedido(int objeto, int x, int y, Recorte recorte) {
    }

    private record Tela(long inicio, boolean voltouNoTempo, int largura, int altura, int paleta,
                        List<Pedido> pedidos) {
    }

    /** O que faz duas telas mostrarem a mesma legenda: o mesmo desenho no mesmo lugar. */
    private record Chave(Pedido pedido, Objeto objeto) {

        private Chave {
            pedido = new Pedido(0, pedido.x(), pedido.y(), pedido.recorte());
        }
    }

    private static final class Pedacos {
        private final int largura;
        private final int altura;
        private final int esperado;
        private final ByteArrayOutputStream dados = new ByteArrayOutputStream();

        private Pedacos(int largura, int altura, int esperado) {
            this.largura = largura;
            this.altura = altura;
            this.esperado = esperado;
        }
    }

    private static final class Aberta {
        private final Tela tela;
        private final Pedido pedido;
        private long fim;
        private BitmapCinza bitmap;
        private boolean desenhou;
        private ProblemaImagem problema;

        private Aberta(Tela tela, Pedido pedido, long fim, Desenho desenho, ProblemaImagem problema) {
            this.tela = tela;
            this.pedido = pedido;
            this.fim = fim;
            this.bitmap = desenho == null ? null : desenho.bitmap();
            this.desenhou = desenho != null && desenho.desenhou();
            this.problema = problema;
        }

        /** A mesma legenda numa tela seguinte: fica o desenho mais nítido e o primeiro problema. */
        private void continuar(long novoFim, Desenho desenho, ProblemaImagem novoProblema) {
            fim = novoFim;
            desenhou |= desenho.desenhou();
            if (problema == ProblemaImagem.NENHUM) {
                problema = novoProblema;
            }
            if (desenho.bitmap().tinta() > bitmap.tinta()) {
                bitmap = desenho.bitmap();
            }
        }

        private ImagemLegenda imagem() {
            long inicioMs = Math.round(tela.inicio() / PULSOS_POR_MS);
            long fimMs = Math.round(fim / PULSOS_POR_MS);
            boolean invisivel = bitmap != null && desenhou && bitmap.tinta() == 0;
            boolean semDuracao = problema == ProblemaImagem.NENHUM && fimMs <= inicioMs;
            return new ImagemLegenda(inicioMs, fimMs,
                pedido.x(), pedido.y(), tela.largura(), tela.altura(), invisivel ? null : bitmap,
                invisivel ? ProblemaImagem.PALETA_AUSENTE : semDuracao ? ProblemaImagem.TEMPO_INVALIDO : problema);
        }
    }

    /** Estado de UM arquivo em leitura; nasce e morre dentro de {@code ler}. */
    private static final class Leitura {

        private final Consumer<ImagemLegenda> destino;
        private final Map<Integer, int[][]> paletas = new HashMap<>();
        private final Map<Integer, Objeto> objetos = new HashMap<>();
        private final Map<Integer, Pedacos> emPedacos = new HashMap<>();
        private final Map<Chave, Aberta> abertas = new LinkedHashMap<>();
        private Tela atual;
        private long maiorInstante;

        private Leitura(Consumer<ImagemLegenda> destino) {
            this.destino = destino;
        }

        private void segmento(long posicao, int tipo, long instante, ByteBuffer corpo) {
            switch (tipo) {
                case PALETA -> paleta(corpo);
                case OBJETO -> objeto(corpo);
                case COMPOSICAO -> composicao(posicao, instante, corpo);
                default -> {
                    // Janela (0x17) e fim de tela (0x80) não trazem nada de que o texto precise.
                }
            }
        }

        private void paleta(ByteBuffer corpo) {
            int[][] cores = paletas.computeIfAbsent(corpo.get() & 0xFF, id -> new int[256][]);
            corpo.get();
            while (corpo.hasRemaining()) {
                int cor = corpo.get() & 0xFF;
                int luz = corpo.get() & 0xFF;
                corpo.getShort();
                cores[cor] = new int[] {luz, corpo.get() & 0xFF};
            }
        }

        private void objeto(ByteBuffer corpo) {
            int id = corpo.getShort() & 0xFFFF;
            corpo.get();
            int marca = corpo.get() & 0xFF;
            if ((marca & PRIMEIRO_PEDACO) != 0) {
                // O tamanho anunciado conta também os 4 bytes de largura e altura.
                int esperado = ((corpo.get() & 0xFF) << 16 | corpo.getShort() & 0xFFFF) - 4;
                emPedacos.put(id, new Pedacos(corpo.getShort() & 0xFFFF, corpo.getShort() & 0xFFFF, esperado));
            }
            Pedacos pedacos = emPedacos.get(id);
            if (pedacos == null) {
                // Continuação sem começo: se a tela pedir este desenho, sai como defeituoso.
                objetos.put(id, new Objeto(0, 0, null));
                return;
            }
            pedacos.dados.write(corpo.array(), corpo.arrayOffset() + corpo.position(), corpo.remaining());
            if ((marca & ULTIMO_PEDACO) != 0) {
                emPedacos.remove(id);
                boolean inteiro = pedacos.dados.size() == pedacos.esperado
                    && pedacos.largura > 0 && pedacos.largura <= LADO_MAXIMO
                    && pedacos.altura > 0 && pedacos.altura <= LADO_MAXIMO;
                objetos.put(id, new Objeto(pedacos.largura, pedacos.altura,
                    inteiro ? ByteBuffer.wrap(pedacos.dados.toByteArray()) : null));
            }
        }

        private void composicao(long posicao, long instante, ByteBuffer corpo) {
            int largura = corpo.getShort() & 0xFFFF;
            int altura = corpo.getShort() & 0xFFFF;
            corpo.get();
            corpo.getShort();
            int estado = corpo.get() & 0xFF;
            corpo.get();
            int paleta = corpo.get() & 0xFF;
            int quantos = corpo.get() & 0xFF;
            if (quantos > DESENHOS_POR_TELA) {
                throw new LeituraImagemException("A legenda em imagem está corrompida no byte " + posicao
                    + ": uma tela pede " + quantos + " desenhos, e o Blu-ray só aceita " + DESENHOS_POR_TELA);
            }
            List<Pedido> pedidos = new ArrayList<>(quantos);
            for (int i = 0; i < quantos; i++) {
                int id = corpo.getShort() & 0xFFFF;
                corpo.get();
                int marca = corpo.get() & 0xFF;
                int x = corpo.getShort() & 0xFFFF;
                int y = corpo.getShort() & 0xFFFF;
                Recorte recorte = (marca & RECORTADO) == 0 ? null : new Recorte(
                    corpo.getShort() & 0xFFFF, corpo.getShort() & 0xFFFF,
                    corpo.getShort() & 0xFFFF, corpo.getShort() & 0xFFFF);
                pedidos.add(new Pedido(id, x, y, recorte));
            }
            fecharTela(instante, null);
            if (estado == INICIO_DE_EPOCA) {
                paletas.clear();
                objetos.clear();
                emPedacos.clear();
            }
            atual = pedidos.isEmpty() ? null
                : new Tela(instante, instante < maiorInstante, largura, altura, paleta, pedidos);
            maiorInstante = Math.max(maiorInstante, instante);
        }

        /**
         * A tela só é montada quando a seguinte chega: as cores e os desenhos dela vêm DEPOIS do
         * anúncio, e só aí se sabe quando ela sai.
         */
        private void fecharTela(long fim, ProblemaImagem problemaDaTela) {
            if (atual == null) {
                return;
            }
            Set<Chave> vistas = new HashSet<>();
            for (Pedido pedido : atual.pedidos()) {
                Objeto objeto = objetos.get(pedido.objeto());
                int[][] cores = paletas.get(atual.paleta());
                Desenho desenho = null;
                ProblemaImagem problema = ProblemaImagem.NENHUM;
                if (objeto == null) {
                    problema = ProblemaImagem.OBJETO_AUSENTE;
                } else if (objeto.dados() == null) {
                    problema = ProblemaImagem.DADOS_INVALIDOS;
                } else if (cores == null) {
                    problema = ProblemaImagem.PALETA_AUSENTE;
                } else {
                    desenho = DecodificadorPgs.montar(
                        objeto.largura(), objeto.altura(), objeto.dados(), pedido.recorte(), cores);
                    if (desenho == null) {
                        problema = ProblemaImagem.DADOS_INVALIDOS;
                    } else if (problemaDaTela != null) {
                        problema = problemaDaTela;
                    } else if (fim < atual.inicio() || atual.voltouNoTempo()) {
                        problema = ProblemaImagem.TEMPO_INVALIDO;
                    }
                }
                Chave chave = new Chave(pedido, objeto);
                Aberta aberta = abertas.get(chave);
                // Só continua a legenda que saiu agora mesmo, e só se as duas partes têm desenho:
                // juntar defeituosas esconderia uma delas.
                if (aberta != null && Math.abs(aberta.fim - atual.inicio()) < PULSOS_POR_MS
                    && aberta.bitmap != null && desenho != null && !vistas.contains(chave)) {
                    aberta.continuar(fim, desenho, problema);
                } else {
                    Aberta anterior = abertas.put(chave, new Aberta(atual, pedido, fim, desenho, problema));
                    if (anterior != null) {
                        destino.accept(anterior.imagem());
                    }
                }
                vistas.add(chave);
            }
            abertas.entrySet().removeIf(entrada -> {
                if (vistas.contains(entrada.getKey())) {
                    return false;
                }
                destino.accept(entrada.getValue().imagem());
                return true;
            });
            atual = null;
        }

        private void encerrar() {
            if (atual != null) {
                fecharTela(atual.inicio(), ProblemaImagem.FIM_DESCONHECIDO);
            }
            abertas.values().forEach(aberta -> destino.accept(aberta.imagem()));
        }
    }
}

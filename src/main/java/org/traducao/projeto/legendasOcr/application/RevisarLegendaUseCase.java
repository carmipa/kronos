package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legendasOcr.application.ConferenteDeTexto.PalavrasEstranhas;
import org.traducao.projeto.legendasOcr.application.DecisoesDaRevisao.Aplicadas;
import org.traducao.projeto.legendasOcr.application.LegendaEscrita.Fala;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.Correcao;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.LegendaMudouException;
import org.traducao.projeto.legendasOcr.domain.RevisaoDaLegenda;
import org.traducao.projeto.legendasOcr.domain.ports.CorrecoesPort;
import org.traducao.projeto.legendasOcr.domain.ports.DesenhoEmPngPort;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort.Lida;
import org.traducao.projeto.legendasOcr.domain.ports.TelemetriaOcrPort;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

/**
 * PROPÓSITO DE NEGÓCIO: mostra as falas em dúvida de uma legenda lida de imagens, cada uma ao lado do desenho de
 * onde saiu, e grava o que a pessoa decidiu.
 *
 * <p>INVARIANTES DO DOMÍNIO: a legenda da pasta é a única verdade do texto e do que falta revisar. Nada é
 * corrigido sem a pessoa decidir. As correções vão para o disco antes da legenda: se o programa cair no meio,
 * converter de novo as recupera. Legenda que mudou depois de aberta não é gravada por cima, e a que alguém
 * editou fora daqui não é aberta. Terminada a última dúvida, a legenda ganha o nome definitivo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@link LegendaMudouException} para a tela velha; os outros motivos saem
 * numa exceção com o que fazer. Nos dois casos a legenda da pasta fica como estava.
 */
@ApplicationScoped
public class RevisarLegendaUseCase {

    private static final int MENOR_BUSCA = 2;
    private static final int LIMITE_DA_BUSCA = 200;

    /**
     * PROPÓSITO DE NEGÓCIO: que legenda revisar.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code arquivo} é o nome do arquivo de imagens, como na lista da tela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     */
    public record Pedido(Path entrada, Path saida, String idObra, String arquivo) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a revisão aberta.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code versao} volta no salvar. {@code cortadas} são as achadas pela busca que
     * não couberam em {@code linhas}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     */
    public record Revisao(String versao, String legenda, int falas, int pendentes, int cortadas,
                          List<NomeAceito> nomesAceitos, List<Linha> linhas) {
    }

    /** Palavra de fora do dicionário e da obra que passou por se repetir. */
    public record NomeAceito(String nome, int falas) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala na tela de revisão.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code palavras} são as que puseram a fala em dúvida. {@code texto} vazio é a
     * fala que o OCR não leu. {@code imagem} identifica o desenho, e {@code png} é ele.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: desenho que não foi achado deixa os dois {@code null}.
     */
    public record Linha(int numero, long inicioMs, long fimMs, String texto, List<String> motivos,
                        List<String> palavras, boolean tempo, String imagem, String png, boolean duvida) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a pessoa decidiu sobre uma fala.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code numero}, {@code inicioMs} e {@code imagem} voltam como foram entregues.
     * {@code fimMs} só vem quando ela corrigiu ou confirmou o tempo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conferido em {@link DecisoesDaRevisao}.
     */
    public record Decisao(int numero, long inicioMs, String imagem, String texto, Long fimMs, boolean naoEhFala) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: como ficou depois de salvar.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code versao} é a que vale para o próximo salvar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     */
    public record Salva(String versao, String legenda, int pendentes, boolean pronta, String mensagem) {
    }

    private record Aberta(String legenda, Lida lida, LegendaEscrita escrita, Map<String, Correcao> correcoes) {
    }

    private record Gravada(Salva salva, RevisaoDaLegenda medida) {
    }

    private final LeituraDeImagens leitura;
    private final ConferenteDeTexto conferente;
    private final CorrecoesPort correcoes;
    private final GravadorLegendaPort gravador;
    private final UmaGravacaoPorVez gravacao;
    private final DesenhoEmPngPort desenhos;
    private final TelemetriaOcrPort telemetria;

    public RevisarLegendaUseCase(LeituraDeImagens leitura, ConferenteDeTexto conferente, CorrecoesPort correcoes,
                                 GravadorLegendaPort gravador, UmaGravacaoPorVez gravacao,
                                 DesenhoEmPngPort desenhos, TelemetriaOcrPort telemetria) {
        this.leitura = leitura;
        this.conferente = conferente;
        this.correcoes = correcoes;
        this.gravador = gravador;
        this.gravacao = gravacao;
        this.desenhos = desenhos;
        this.telemetria = telemetria;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: abre a legenda. Sem {@code busca}, só as falas em dúvida; com ela, as que têm o
     * texto procurado, em dúvida ou não.
     *
     * <p>INVARIANTES DO DOMÍNIO: a busca não distingue maiúscula, e a quebra de linha vale como espaço.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem legenda convertida, com legenda editada fora daqui ou com busca
     * curta demais, lança dizendo o que fazer. Nada é gravado.
     */
    public Revisao abrir(Pedido pedido, String busca) {
        Optional<String> procurado = Optional.ofNullable(busca).map(RevisarLegendaUseCase::paraBusca);
        if (procurado.filter(texto -> texto.length() < MENOR_BUSCA).isPresent()) {
            throw recusa("Escreva pelo menos " + MENOR_BUSCA + " letras para procurar");
        }
        Path arquivo = arquivo(pedido);
        SaidaDaLegenda saida = SaidaDaLegenda.de(arquivo, pedido.saida(), gravador.novaRodada());
        Aberta aberta = gravacao.fazer(() -> {
            Path legenda = saida.atual().orElseThrow(() -> recusa("Ainda não há legenda de " + pedido.arquivo()
                + " na pasta de saída. Converta o arquivo primeiro"));
            saida.exigirSemEdicao();
            return abrir(legenda, saida.rodada().ler(legenda), pedido.arquivo());
        });
        List<Fala> falas = aberta.escrita().falas();
        List<Optional<BitmapCinza>> imagens = ImagensDasFalas.casar(falas, leitura.ler(arquivo), aberta.correcoes());
        PalavrasEstranhas palavras = palavras(falas, pedido.idObra());
        List<Integer> achadas = IntStream.range(0, falas.size()).filter(lugar -> procurado
            .map(texto -> paraBusca(falas.get(lugar).texto()).contains(texto))
            .orElse(!falas.get(lugar).motivos().isEmpty())).boxed().toList();
        List<Integer> mostradas = procurado.isPresent()
            ? achadas.subList(0, Math.min(LIMITE_DA_BUSCA, achadas.size())) : achadas;
        return new Revisao(aberta.lida().versao(), aberta.legenda(), falas.size(), aberta.escrita().pendentes(),
            achadas.size() - mostradas.size(), palavras.falasPorNomeAceito().entrySet().stream()
                .map(nome -> new NomeAceito(nome.getKey(), nome.getValue())).toList(),
            mostradas.stream().map(lugar -> linha(lugar, falas.get(lugar), imagens.get(lugar), palavras)).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava o que a pessoa decidiu.
     *
     * <p>INVARIANTES DO DOMÍNIO: tudo é conferido antes da primeira gravação; as correções vão antes da legenda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe. Se só a gravação da legenda falhar, salvar de novo ou
     * converter de novo aproveita as correções.
     */
    public Salva salvar(Pedido pedido, String versao, List<Decisao> decisoes) {
        if (decisoes.isEmpty()) {
            throw recusa("Decida pelo menos uma fala antes de salvar");
        }
        Path arquivo = arquivo(pedido);
        List<ImagemLegenda> imagens = leitura.ler(arquivo);
        Gravada gravada = gravacao.fazer(() -> gravar(pedido, arquivo, versao, decisoes, imagens));
        telemetria.registrarRevisao(gravada.medida(), arquivo);
        return gravada.salva();
    }

    private Gravada gravar(Pedido pedido, Path arquivo, String versao, List<Decisao> decisoes,
                           List<ImagemLegenda> imagens) {
        SaidaDaLegenda saida = SaidaDaLegenda.de(arquivo, pedido.saida(), gravador.novaRodada());
        Path legenda = saida.atual().orElseThrow(LegendaMudouException::new);
        Lida lida = lerParaSalvar(saida, legenda);
        if (!lida.versao().equals(versao)) {
            throw new LegendaMudouException();
        }
        saida.exigirSemEdicao();
        Aberta aberta = abrir(legenda, lida, pedido.arquivo());
        DecisoesDaRevisao revisao = new DecisoesDaRevisao(aberta.escrita(),
            ImagensDasFalas.casar(aberta.escrita().falas(), imagens, aberta.correcoes()).stream()
                .map(desenho -> desenho.map(BitmapCinza::impressao)).toList(), decisoes);
        Aplicadas aplicadas = revisao.aplicar(aberta.correcoes());

        correcoes.gravar(revisao.paraGuardar());
        List<String> frases = new ArrayList<>();
        saida.gravar(aplicadas.legenda(), frases::add);

        int outras = aplicadas.revisadas() - decisoes.size();
        if (outras > 0) {
            frases.add("Valeu também para " + (outras == 1 ? "outra fala" : "outras " + outras + " falas")
                + " com a mesma imagem");
        }
        if (revisao.semDesenho() > 0) {
            frases.add("Não achei a imagem de " + (revisao.semDesenho() == 1 ? "uma fala que você decidiu"
                : revisao.semDesenho() + " falas que você decidiu")
                + ": essa correção está só nesta legenda, e converter de novo a desfaz");
        }
        int pendentes = aplicadas.legenda().pendentes();
        Path agora = pendentes == 0 ? saida.definitiva() : saida.parcial();
        return new Gravada(new Salva(saida.rodada().ler(agora).versao(), agora.getFileName().toString(), pendentes,
            pendentes == 0, String.join(". ", frases) + "."),
            new RevisaoDaLegenda(pedido.idObra(), aplicadas.revisadas(), aplicadas.textoMudado(),
                aplicadas.confirmadas(), aplicadas.tempoCorrigido(), aplicadas.naoEramFala(), pendentes,
                pendentes == 0));
    }

    /** A legenda que a tela abriu era lida; a que já não é mudou. */
    private static Lida lerParaSalvar(SaidaDaLegenda saida, Path legenda) {
        try {
            return saida.rodada().ler(legenda);
        } catch (ArquivoLegendaException e) {
            throw new LegendaMudouException();
        }
    }

    private Aberta abrir(Path legenda, Lida lida, String arquivo) {
        LegendaEscrita escrita = LegendaEscrita.ler(lida.documento());
        if (!escrita.veioDe(arquivo)) {
            throw recusa(legenda.getFileName() + " não foi lida de " + arquivo + ". Converta este arquivo de novo");
        }
        return new Aberta(legenda.getFileName().toString(), lida, escrita, correcoes.ler());
    }

    private static Path arquivo(Pedido pedido) {
        return ArquivosDaPasta.em(pedido.entrada()).stream()
            .filter(arquivo -> arquivo.getFileName().toString().equals(pedido.arquivo())).findFirst()
            .orElseThrow(() -> recusa("Não achei " + pedido.arquivo() + " na pasta. Procure de novo"));
    }

    private PalavrasEstranhas palavras(List<Fala> falas, String idObra) {
        try {
            return conferente.palavrasEstranhas(falas.stream().map(Fala::texto).toList(), idObra);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ConversaoOcrException(CausaFalha.PARADA_PEDIDA, "A leitura foi interrompida. Abra de novo", e);
        }
    }

    private Linha linha(int lugar, Fala fala, Optional<BitmapCinza> desenho, PalavrasEstranhas palavras) {
        return new Linha(lugar + 1, fala.inicio() * 10, fala.fim() * 10, fala.texto(), fala.motivos(),
            fala.temDuvida(Duvida.PALAVRA) ? emDuvida(lugar, palavras) : List.of(), fala.temDuvida(Duvida.TEMPO),
            desenho.map(BitmapCinza::impressao).orElse(null),
            desenho.map(d -> "data:image/png;base64," + Base64.getEncoder().encodeToString(desenhos.png(d)))
                .orElse(null), !fala.motivos().isEmpty());
    }

    /** Correção em outra fala pode ter feito o nome se repetir o bastante; esta continua em dúvida por ele. */
    private static List<String> emDuvida(int lugar, PalavrasEstranhas palavras) {
        List<String> desconhecidas = palavras.desconhecidas().get(lugar);
        return desconhecidas.isEmpty() ? palavras.aceitas().get(lugar) : desconhecidas;
    }

    private static String paraBusca(String texto) {
        return texto.replaceAll("\\s+", " ").strip().toLowerCase(Locale.ROOT);
    }

    private static ConversaoOcrException recusa(String motivo) {
        return new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO, motivo);
    }
}

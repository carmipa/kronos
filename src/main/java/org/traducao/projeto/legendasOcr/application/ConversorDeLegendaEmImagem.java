package org.traducao.projeto.legendasOcr.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.LegendaDeOcrPendente;
import org.traducao.projeto.legendasOcr.application.ConferenteDeTexto.Conferencia;
import org.traducao.projeto.legendasOcr.domain.CausaFalha;
import org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta;
import org.traducao.projeto.legendasOcr.domain.Conserto;
import org.traducao.projeto.legendasOcr.domain.ConversaoOcrException;
import org.traducao.projeto.legendasOcr.domain.DicionarioIndisponivelException;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Desfecho;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Leitura;
import org.traducao.projeto.legendasOcr.domain.ExecucaoOcr.Tempos;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.LeituraImagemException;
import org.traducao.projeto.legendasOcr.domain.MotorOcrException;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;
import org.traducao.projeto.legendasOcr.domain.TextoConferido;
import org.traducao.projeto.legendasOcr.domain.TextoLido;
import org.traducao.projeto.legendasOcr.domain.TipoImagem;
import org.traducao.projeto.legendasOcr.domain.ports.GravadorLegendaPort.Rodada;
import org.traducao.projeto.legendasOcr.domain.ports.LeitorImagemLegendaPort;
import org.traducao.projeto.legendasOcr.domain.ports.MotorOcrPort;
import org.traducao.projeto.legendasOcr.domain.ports.TelemetriaOcrPort;
import org.traducao.projeto.lore.domain.ContextoNaoEncontradoException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * PROPÓSITO DE NEGÓCIO: transforma um arquivo de legenda em imagem numa legenda em texto, do desenho até
 * o {@code .ass} no disco.
 *
 * <p>INVARIANTES DO DOMÍNIO: nenhuma imagem some: ou vira fala, ou é desenho sem tinta, e os dois são
 * contados. Com qualquer fala em dúvida o arquivo sai como {@code .parcial.ass}, que a tradução recusa; o
 * nome definitivo só aparece quando não sobrou dúvida. Se alguém já editou a legenda deste arquivo, nada é
 * lido nem trocado. Toda execução deixa uma linha de medição, dê certo ou não.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nada é gravado; o resultado volta com a {@link CausaFalha} e a tela
 * recebe o motivo. Parada pedida por quem opera ({@code PARADA_PEDIDA}) e legenda editada
 * ({@code LEGENDA_EDITADA}) não são falha.
 */
@ApplicationScoped
public class ConversorDeLegendaEmImagem {

    /** Com poucas falas, uma ou duas palavras estranhas já passariam do limite. */
    private static final int FALAS_PARA_JULGAR_IDIOMA = 20;
    /**
     * Meio do vão medido sem obra escolhida: inglês cheio de nome inventado chega a 39% de falas estranhas;
     * francês, espanhol, italiano, português e japonês começam em 91%.
     */
    private static final double PARTE_FORA_DO_INGLES = 0.65;

    private static final Logger log = LoggerFactory.getLogger(ConversorDeLegendaEmImagem.class);

    private final Collection<LeitorImagemLegendaPort> leitores;
    private final MotorOcrPort motor;
    private final LeitorEmLotes ocr;
    private final ConferenteDeTexto conferente;
    private final TelemetriaOcrPort telemetria;

    @Inject
    public ConversorDeLegendaEmImagem(Instance<LeitorImagemLegendaPort> leitores, MotorOcrPort motor,
                                      LeitorEmLotes ocr, ConferenteDeTexto conferente,
                                      TelemetriaOcrPort telemetria) {
        this(leitores.stream().toList(), motor, ocr, conferente, telemetria);
    }

    ConversorDeLegendaEmImagem(Collection<LeitorImagemLegendaPort> leitores, MotorOcrPort motor,
                               LeitorEmLotes ocr, ConferenteDeTexto conferente,
                               TelemetriaOcrPort telemetria) {
        this.leitores = leitores;
        this.motor = motor;
        this.ocr = ocr;
        this.conferente = conferente;
        this.telemetria = telemetria;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que quem opera escolheu para a conversão.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale igual para todos os arquivos da rodada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; são só os dados.
     *
     * @param topoEhMusica as legendas do alto da tela são letra de música
     */
    public record Escolhas(Path pastaSaida, String idObra, boolean topoEhMusica) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: converte um arquivo e diz como terminou.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe. O que falta na máquina (OCR, dicionário, obra, pasta em que
     * dê para gravar) é conferido antes de ler a primeira imagem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe. A parada deixa o sinal de interrupção ligado. Arquivo
     * que não cabe na memória falha sozinho; as imagens dele são soltas e o próximo arquivo segue.
     */
    ExecucaoOcr converter(Path entrada, Escolhas escolhas, Rodada rodada, Consumer<String> aviso) {
        Medicao medicao = new Medicao(entrada, escolhas);
        ExecucaoOcr execucao;
        try {
            execucao = executar(entrada, escolhas, rodada, aviso, medicao);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            execucao = medicao.fechar(Desfecho.NAO_ALCANCADA, CausaFalha.PARADA_PEDIDA);
        } catch (RuntimeException | OutOfMemoryError e) {
            execucao = falhou(entrada, medicao, e, aviso);
        }
        telemetria.registrarArquivo(execucao, entrada);
        return execucao;
    }

    private static ExecucaoOcr falhou(Path entrada, Medicao medicao, Throwable erro, Consumer<String> aviso) {
        CausaFalha causa = causaDe(erro);
        log.warn("Legenda em imagem {} não foi convertida ({})", entrada.getFileName(), causa, erro);
        aviso.accept("Não converti " + entrada.getFileName() + ": " + switch (causa) {
            case INESPERADA -> "erro inesperado, detalhes no log";
            case MEMORIA -> "imagens demais para a memória do programa. Reinicie o KRONOS e converta só este arquivo";
            default -> erro.getMessage();
        });
        return medicao.fechar(
            causa == CausaFalha.LEGENDA_EDITADA ? Desfecho.NAO_ALCANCADA : Desfecho.FALHOU, causa);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deixa na medição o arquivo que a rodada decidiu não abrir.
     *
     * <p>INVARIANTES DO DOMÍNIO: só a linha de medição; nada é lido nem gravado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    ExecucaoOcr semAbrir(Path entrada, Escolhas escolhas, Desfecho desfecho, CausaFalha causa) {
        ExecucaoOcr execucao = new Medicao(entrada, escolhas).fechar(desfecho, causa);
        telemetria.registrarArquivo(execucao, entrada);
        return execucao;
    }

    private ExecucaoOcr executar(Path entrada, Escolhas escolhas, Rodada rodada, Consumer<String> aviso,
                                 Medicao medicao) throws InterruptedException {
        LeitorImagemLegendaPort leitor = leitorPara(medicao.tipo);
        Optional<String> motivo = motor.motivoIndisponivel();
        if (motivo.isPresent()) {
            throw new MotorOcrException(MotorOcrException.Causa.INDISPONIVEL, motivo.get());
        }
        conferente.exigirFontes(escolhas.idObra());
        rodada.exigirPasta(escolhas.pastaSaida());
        Saida saida = Saida.de(entrada, medicao.tipo, escolhas.pastaSaida(), rodada);
        saida.exigirSemEdicao();

        List<ImagemLegenda> imagens = new ArrayList<>();
        leitor.ler(entrada, imagens::add);
        imagens.sort(Comparator.comparingLong(ImagemLegenda::inicioMs).thenComparingInt(ImagemLegenda::y));
        medicao.leituraMs = medicao.marcar();
        medicao.imagens = imagens.size();
        aviso.accept(imagens.size() + " imagens de legenda no arquivo");
        exigirLetra(imagens);

        List<TextoLido> lidos = ocr.ler(imagens,
            lidas -> aviso.accept("Lidas " + lidas + " de " + imagens.size()));
        medicao.ocrMs = medicao.marcar();

        Conferencia conferencia = conferente.conferir(lidos, escolhas.idObra());
        List<TextoConferido> falas = conferencia.falas();
        exigirTodas(imagens, falas);
        medicao.leitura = contar(conferencia);
        medicao.conferenciaMs = medicao.marcar();
        if (medicao.leitura.falas() == 0) {
            throw new ConversaoOcrException(CausaFalha.SEM_FALA, "O arquivo não tem nenhuma legenda para ler");
        }
        exigirIngles(falas, medicao.leitura.falas());
        avisarConferencia(conferencia, escolhas.topoEhMusica(), medicao.leitura.noTopo(), aviso);

        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        int pendentes = medicao.leitura.falasComDuvida();
        DocumentoLegenda documento = MontadorDeAss.montar(falas, escolhas.topoEhMusica(), List.of(
            "Lida das imagens de " + entrada.getFileName() + " com " + motor.nome() + " " + motor.idioma(),
            "Falas: " + medicao.leitura.falas() + "; para revisar: " + pendentes));
        saida.gravar(documento, pendentes, aviso);
        medicao.escritaMs = medicao.marcar();
        return medicao.fechar(pendentes == 0 ? Desfecho.CONCLUIDA : Desfecho.COM_PENDENCIA, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os dois nomes que a legenda de um arquivo pode ter na pasta de saída, e a
     * gravação num deles.
     *
     * <p>INVARIANTES DO DOMÍNIO: os dois são perguntados antes da leitura e outra vez antes de gravar, porque
     * a pessoa pode salvar enquanto o OCR trabalha. Editado qualquer um, nenhum dos dois muda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda editada lança com {@code LEGENDA_EDITADA}. Não conseguir
     * tirar a parcial antiga é aviso, porque a definitiva já está gravada.
     */
    private record Saida(Path definitiva, Path parcial, Rodada rodada) {

        private static Saida de(Path entrada, TipoImagem tipo, Path pasta, Rodada rodada) {
            String nome = tipo.semExtensao(entrada.getFileName().toString());
            return new Saida(pasta.resolve(nome + ".ass"),
                pasta.resolve(nome + LegendaDeOcrPendente.FINAL_PARCIAL), rodada);
        }

        private void exigirSemEdicao() {
            exigirSemEdicao(definitiva, "Para converter de novo, tire-a da pasta");
            exigirSemEdicao(parcial, "Termine a revisão e renomeie para "
                + LegendaDeOcrPendente.nomeDepoisDaRevisao(parcial) + ", ou tire-a da pasta");
        }

        private void exigirSemEdicao(Path legenda, String oQueFazer) {
            if (rodada.foiMudada(legenda)) {
                throw new ConversaoOcrException(CausaFalha.LEGENDA_EDITADA, "já existe " + legenda.getFileName()
                    + ", talvez revisada por você; não mexi nela. " + oQueFazer);
            }
        }

        private void gravar(DocumentoLegenda documento, int pendentes, Consumer<String> aviso) {
            exigirSemEdicao();
            Path destino = pendentes == 0 ? definitiva : parcial;
            rodada.gravar(documento, destino).ifPresent(copia -> aviso.accept(
                "Já havia uma " + destino.getFileName() + "; guardei a anterior em " + copia));
            if (pendentes == 0) {
                aviso.accept("Legenda gravada: " + definitiva.getFileName());
                tirarParcial(aviso);
                return;
            }
            aviso.accept("Legenda com " + pendentes + " falas para revisar: " + parcial.getFileName());
            if (Files.exists(definitiva)) {
                aviso.accept("Atenção: " + definitiva.getFileName()
                    + " é de uma conversão anterior e continua na pasta sem mudança");
            }
        }

        private void tirarParcial(Consumer<String> aviso) {
            try {
                rodada.retirar(parcial).ifPresent(copia -> aviso.accept(
                    "Tirei da pasta a " + parcial.getFileName() + " antiga; ela está em " + copia));
            } catch (ConversaoOcrException e) {
                log.warn("Legenda parcial antiga continua na pasta: {}", parcial.getFileName(), e);
                aviso.accept("A " + parcial.getFileName() + " antiga continua na pasta: " + e.getMessage());
            }
        }
    }

    private LeitorImagemLegendaPort leitorPara(TipoImagem tipo) {
        return leitores.stream().filter(leitor -> leitor.tipo() == tipo).findFirst()
            .orElseThrow(() -> new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO,
                "Só dá para ler legenda em imagem .sup (Blu-ray) ou .idx com o .sub ao lado (DVD)"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: descobre antes do OCR o arquivo que perdeu as cores ou os desenhos, para ele não
     * virar uma legenda inteira de falas não lidas.
     *
     * <p>INVARIANTES DO DOMÍNIO: basta uma imagem com letra para o arquivo seguir; as outras viram pendência.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma letra e alguma imagem com problema lança com
     * {@code ARQUIVO_INVALIDO}. Só imagens em branco, sem problema, passam: é o arquivo sem fala.
     */
    private static void exigirLetra(List<ImagemLegenda> imagens) {
        boolean temLetra = imagens.stream()
            .anyMatch(imagem -> imagem.bitmap() != null && imagem.bitmap().tinta() > 0);
        if (!temLetra && imagens.stream().anyMatch(imagem -> imagem.problema() != ProblemaImagem.NENHUM)) {
            throw new ConversaoOcrException(CausaFalha.ARQUIVO_INVALIDO, "nenhuma imagem tem letra que dê para ver; "
                + "o arquivo pode estar sem as cores. Extraia a legenda do vídeo de novo");
        }
    }

    private static void exigirTodas(List<ImagemLegenda> imagens, List<TextoConferido> falas) {
        boolean todas = imagens.size() == falas.size();
        for (int i = 0; todas && i < falas.size(); i++) {
            todas = falas.get(i).lido().imagem() == imagens.get(i);
        }
        if (!todas) {
            throw new ConversaoOcrException(CausaFalha.SOMA_NAO_FECHA, "O arquivo tem " + imagens.size()
                + " imagens e a conferência devolveu " + falas.size() + " falas, ou em outra ordem");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o OCR lê inglês. Uma faixa em japonês ou francês sairia como texto sem sentido
     * e ainda assim pareceria convertida.
     *
     * <p>INVARIANTES DO DOMÍNIO: julga pela parte de falas com palavra desconhecida ou que o OCR viu e não
     * leu. Fala sem desenho não conta: o defeito é do arquivo e não diz nada do idioma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: passou do limite, lança com {@code FAIXA_EM_OUTRO_IDIOMA}. Arquivo
     * curto demais para julgar passa.
     */
    private static void exigirIngles(List<TextoConferido> falas, int total) {
        long comPalavra = falas.stream().filter(fala -> fala.duvidas().contains(Duvida.PALAVRA)).count();
        long semLeitura = falas.stream().filter(fala -> fala.duvidas().contains(Duvida.NAO_LIDA)
            && fala.lido().imagem().bitmap() != null).count();
        if (total >= FALAS_PARA_JULGAR_IDIOMA && comPalavra + semLeitura > total * PARTE_FORA_DO_INGLES) {
            throw new ConversaoOcrException(CausaFalha.FAIXA_EM_OUTRO_IDIOMA, "das " + total + " falas, " + comPalavra
                + " têm palavra que não é inglesa e " + semLeitura
                + " ficaram sem leitura. Escolha a faixa em inglês do vídeo");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz a quem opera o que a conferência decidiu sozinha, que na legenda pronta não
     * aparece: nome aceito só por se repetir, pontuação que não deu para conferir e letra de música.
     *
     * <p>INVARIANTES DO DOMÍNIO: os nomes saem todos, em ordem alfabética.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nada a dizer, não diz nada. Quando a pessoa pediu o alto da tela
     * como música, a conta sai mesmo sendo nenhuma.
     */
    private static void avisarConferencia(Conferencia conferencia, boolean topoEhMusica, int noTopo,
                                          Consumer<String> aviso) {
        if (!conferencia.nomesAceitos().isEmpty()) {
            aviso.accept("Nomes aceitos porque se repetem, embora não estejam na lore da obra: "
                + String.join(", ", new TreeSet<>(conferencia.nomesAceitos())) + ". Confira a grafia");
        }
        if (conferencia.tinta() == ConferenciaDeTinta.DESLIGADA) {
            aviso.accept("Neste arquivo o desenho das letras não serve para conferir a pontuação; "
                + "olhe a pontuação com mais atenção");
        }
        if (topoEhMusica) {
            aviso.accept("Falas do alto da tela marcadas como letra de música: " + (noTopo == 0 ? "nenhuma" : noTopo));
        }
    }

    private static Leitura contar(Conferencia conferencia) {
        List<TextoConferido> falas = conferencia.falas().stream().filter(fala -> !fala.vazia()).toList();
        return new Leitura(falas.size(), conferencia.falas().size() - falas.size(),
            (int) falas.stream().filter(fala -> fala.lido().imagem().noTopo()).count(),
            (int) falas.stream().filter(fala -> fala.lido().italico()).count(),
            (int) falas.stream().filter(fala -> !fala.duvidas().isEmpty()).count(),
            porMotivo(Duvida.class, falas, TextoConferido::duvidas),
            (int) falas.stream().filter(fala -> !fala.consertos().isEmpty()).count(),
            porMotivo(Conserto.class, falas, TextoConferido::consertos),
            conferencia.tinta(), conferencia.nomesAceitos().size());
    }

    /** Motivo que não apareceu entra com zero: foi medido. */
    private static <E extends Enum<E>> Map<E, Integer> porMotivo(
        Class<E> motivos, List<TextoConferido> falas, Function<TextoConferido, Collection<E>> daFala) {
        Map<E, Integer> contagem = new EnumMap<>(motivos);
        Arrays.stream(motivos.getEnumConstants()).forEach(motivo -> contagem.put(motivo, 0));
        falas.stream().flatMap(fala -> daFala.apply(fala).stream())
            .forEach(motivo -> contagem.merge(motivo, 1, Integer::sum));
        return contagem;
    }

    private static CausaFalha causaDe(Throwable erro) {
        return switch (erro) {
            case OutOfMemoryError _ -> CausaFalha.MEMORIA;
            case ConversaoOcrException conversao -> conversao.causa();
            case LeituraImagemException _ -> CausaFalha.ARQUIVO_INVALIDO;
            case DicionarioIndisponivelException _ -> CausaFalha.DICIONARIO_INDISPONIVEL;
            case ContextoNaoEncontradoException _ -> CausaFalha.OBRA_DESCONHECIDA;
            case MotorOcrException doMotor -> switch (doMotor.causa()) {
                case INDISPONIVEL -> CausaFalha.OCR_INDISPONIVEL;
                case PRAZO_ESGOTADO -> CausaFalha.OCR_PRAZO_ESGOTADO;
                case RESPOSTA_INCOMPLETA -> CausaFalha.OCR_RESPOSTA_INCOMPLETA;
                case FALHA_DO_PROGRAMA -> CausaFalha.OCR_FALHA_DO_PROGRAMA;
            };
            default -> CausaFalha.INESPERADA;
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: junta os números enquanto a conversão anda, para que a falha no meio ainda
     * registre o que já tinha sido medido.
     *
     * <p>INVARIANTES DO DOMÍNIO: etapa que não aconteceu fica {@code null}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private final class Medicao {

        private final TipoImagem tipo;
        private final Escolhas escolhas;
        private final long comeco = System.nanoTime();
        private long marca = comeco;
        private Integer imagens;
        private Leitura leitura;
        private Long leituraMs;
        private Long ocrMs;
        private Long conferenciaMs;
        private Long escritaMs;

        private Medicao(Path entrada, Escolhas escolhas) {
            this.tipo = TipoImagem.doArquivo(entrada.getFileName().toString()).orElse(null);
            this.escolhas = escolhas;
        }

        private long marcar() {
            long antes = marca;
            marca = System.nanoTime();
            return (marca - antes) / 1_000_000;
        }

        private ExecucaoOcr fechar(Desfecho desfecho, CausaFalha causa) {
            return new ExecucaoOcr(tipo, motor.nome(), motor.idioma(), escolhas.idObra(),
                escolhas.topoEhMusica(), imagens, leitura,
                new Tempos(leituraMs, ocrMs, conferenciaMs, escritaMs, (System.nanoTime() - comeco) / 1_000_000),
                desfecho, causa);
        }
    }
}

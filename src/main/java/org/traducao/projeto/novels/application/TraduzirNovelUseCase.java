package org.traducao.projeto.novels.application;

import jakarta.enterprise.context.ApplicationScoped;
import org.traducao.projeto.novels.domain.Glossario;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.Termo;
import org.traducao.projeto.novels.domain.ports.AcervoPort;
import org.traducao.projeto.novels.domain.ports.ConferenciaPort;
import org.traducao.projeto.novels.domain.ports.TradutorPort;
import org.traducao.projeto.novels.domain.traducao.Acabamento;
import org.traducao.projeto.novels.domain.traducao.Avaliacao;
import org.traducao.projeto.novels.domain.traducao.AvaliadorDeTraducao;
import org.traducao.projeto.novels.domain.traducao.CapituloEmTraducao;
import org.traducao.projeto.novels.domain.traducao.EstadoDoParagrafo;
import org.traducao.projeto.novels.domain.traducao.MotivoDaPendencia;
import org.traducao.projeto.novels.domain.traducao.ParagrafoTraduzido;
import org.traducao.projeto.novels.domain.traducao.ParagrafoTraduzido.Situacao;
import org.traducao.projeto.novels.domain.traducao.PromptDeNovel;
import org.traducao.projeto.novels.domain.traducao.RespostaEmLinhas;
import org.traducao.projeto.novels.domain.traducao.TermosDoTexto;
import org.traducao.projeto.novels.domain.traducao.TraducaoDoCapitulo;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: traduz os capítulos escolhidos, um parágrafo por vez, e grava cada um assim que fica pronto.
 *
 * <p>INVARIANTES DO DOMÍNIO: retomar não repete o que vale nem perde o que já foi feito. Texto que a pessoa escreveu ou
 * aprovou nunca é refeito; tradução velha só com o pedido dela, e depois de uma cópia. O console não mostra o título nem
 * um trecho do livro. A lore ativa não é lida nem trocada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: resposta que não serve deixa o parágrafo pendente, com o motivo, e a rodada segue.
 * Servidor fora do ar, outro modelo carregado, parada ou erro de disco encerram a rodada, com o motivo no {@link Fim}.
 */
@ApplicationScoped
public class TraduzirNovelUseCase {

    /** A primeira é a normal; as outras são novas tentativas quando a resposta não serve. */
    private static final double[] TEMPERATURAS = {0.3, 0.15, 0.6};
    private static final String VARIAS_LINHAS = "O modelo respondeu em mais de uma linha e eu juntei. Confira.";

    public record Pedido(String serie, String obra, List<Integer> capitulos, String modelo, boolean refazer) {

        public Pedido {
            if (capitulos == null || capitulos.isEmpty() || capitulos.stream().anyMatch(Objects::isNull)) {
                throw new NovelException("Escolha pelo menos um capítulo.");
            }
            if (modelo == null || modelo.isBlank()) {
                throw new NovelException("Não sei qual modelo vai traduzir. Confira se o LM Studio está aberto.");
            }
            capitulos = capitulos.stream().distinct().sorted().toList();
        }
    }

    /** Onde a rodada está. {@code feitos} e {@code total} são do capítulo; {@code pendentes}, da rodada. */
    public record Passo(int capitulo, int ordem, int capitulos, int feitos, int total, int pendentes) {
    }

    public enum Desfecho { CONCLUIDA, COM_PENDENCIAS, PARADA, SEM_SERVIDOR, OUTRO_MODELO, FALHOU }

    /** Como a rodada terminou. A mensagem é para a tela e pode trazer um caminho; não vai ao console. */
    public record Fim(Desfecho desfecho, String mensagem, int traduzidos, int pendentes) {
    }

    /** Para onde a rodada avisa e de onde sabe que deve parar. */
    public record Ligacao(Consumer<String> console, Consumer<Passo> passo, BooleanSupplier parar) {
    }

    private final AcervoPort acervo;
    private final TradutorPort tradutor;
    private final ConferenciaPort conferencia;

    public TraduzirNovelUseCase(AcervoPort acervo, TradutorPort tradutor, ConferenciaPort conferencia) {
        this.acervo = acervo;
        this.tradutor = tradutor;
        this.conferencia = conferencia;
    }

    /** Recusa na hora o pedido de volume ou capítulo que não existe, antes de entrar na fila. */
    public void conferir(Pedido pedido) {
        pedido.capitulos().forEach(numero -> acervo.capitulo(pedido.serie(), pedido.obra(), numero));
        acervo.glossario(pedido.serie());
    }

    public Fim traduzir(Pedido pedido, Ligacao ligacao) {
        Rodada rodada = new Rodada(pedido, ligacao);
        Fim fim;
        try {
            fim = rodada.fim(rodada.rodar());
        } catch (NovelException e) {
            fim = ligacao.parar().getAsBoolean() ? rodada.fim(Desfecho.PARADA)
                : new Fim(Desfecho.FALHOU, e.getMessage(), rodada.traduzidos, rodada.pendentes);
        }
        ligacao.console().accept("[%s] %d parágrafo(s) traduzido(s) e %d pendente(s) nesta rodada.".formatted(
            fim.desfecho().name().replace('_', ' '), fim.traduzidos(), fim.pendentes()));
        return fim;
    }

    /** O servidor não respondeu, ou a pessoa mandou parar no meio de um pedido. */
    private static final class SemResposta extends RuntimeException {
        private SemResposta() {
            super(null, null, false, false);
        }
    }

    /** {@code sobrou} diz que o modelo escreveu outra versão ou uma nota, e que ela ficou fora do texto. */
    private record Tentativa(String texto, Avaliacao avaliacao, boolean sobrou) {
    }

    private final class Rodada {

        private final Pedido pedido;
        private final Ligacao ligacao;
        private int traduzidos;
        private int pendentes;
        private int mantidos;
        private final Set<String> motivosDosMantidos = new LinkedHashSet<>();
        /** Do capítulo em andamento. */
        private final Set<Integer> comSobra = new TreeSet<>();
        private String modeloCarregado = "";

        private Rodada(Pedido pedido, Ligacao ligacao) {
            this.pedido = pedido;
            this.ligacao = ligacao;
        }

        private Desfecho rodar() {
            int ordem = 0;
            for (int numero : pedido.capitulos()) {
                if (ligacao.parar().getAsBoolean()) {
                    return Desfecho.PARADA;
                }
                TradutorPort.Estado estado = tradutor.estado();
                if (!estado.pronto()) {
                    return ligacao.parar().getAsBoolean() ? Desfecho.PARADA : Desfecho.SEM_SERVIDOR;
                }
                if (!estado.modelo().equals(pedido.modelo())) {
                    modeloCarregado = estado.modelo();
                    return Desfecho.OUTRO_MODELO;
                }
                Desfecho interrompida = capitulo(numero, ++ordem);
                if (interrompida != null) {
                    return interrompida;
                }
            }
            return pendentes > 0 ? Desfecho.COM_PENDENCIAS : Desfecho.CONCLUIDA;
        }

        /** Devolve {@code null} quando o capítulo chegou ao fim. */
        private Desfecho capitulo(int numero, int ordem) {
            Glossario glossario = acervo.glossario(pedido.serie()).glossario();
            CapituloEmTraducao capitulo = new CapituloEmTraducao(
                acervo.ficha(pedido.serie(), pedido.obra()).idioma(),
                acervo.capitulo(pedido.serie(), pedido.obra(), numero), glossario, pedido.modelo());
            TraducaoDoCapitulo traducao = acervo.traducao(pedido.serie(), pedido.obra(), numero);
            List<Integer> fila = new ArrayList<>();
            boolean refaz = false;
            for (int i = 1; i <= capitulo.quantos(); i++) {
                EstadoDoParagrafo estado = capitulo.estado(i, traducao);
                boolean velho = pedido.refazer() && estado == EstadoDoParagrafo.A_REFAZER;
                refaz |= velho;
                if (velho || estado == EstadoDoParagrafo.FALTA || estado == EstadoDoParagrafo.PENDENTE) {
                    fila.add(i);
                }
            }
            ligacao.console().accept("[CAPÍTULO %d] %d parágrafo(s), %d para traduzir agora.".formatted(numero,
                capitulo.quantos(), fila.size()));
            if (refaz) {
                acervo.copiarTraducao(pedido.serie(), pedido.obra(), numero);
            }
            comSobra.clear();
            avisar(numero, ordem, 0, fila.size());
            Map<MotivoDaPendencia, Integer> motivos = new EnumMap<>(MotivoDaPendencia.class);
            List<Double> tamanhos = new ArrayList<>();
            int feitos = 0;
            for (int i : fila) {
                if (ligacao.parar().getAsBoolean()) {
                    return Desfecho.PARADA;
                }
                ParagrafoTraduzido novo;
                try {
                    novo = capitulo.precisaDoModelo(i) ? traduzir(capitulo, i, traducao, glossario)
                        : new ParagrafoTraduzido(i, Situacao.TRADUZIDO, capitulo.copia(i),
                            List.of(), null, "", capitulo.base(i), List.of(), agora());
                } catch (SemResposta e) {
                    return ligacao.parar().getAsBoolean() ? Desfecho.PARADA : Desfecho.SEM_SERVIDOR;
                }
                boolean tinha = traducao.de(i).filter(ParagrafoTraduzido::serve).isPresent();
                traducao = acervo.guardarParagrafo(pedido.serie(), pedido.obra(), numero, novo);
                if (novo.serve()) {
                    traduzidos++;
                    if (AvaliadorDeTraducao.daParaCompararTamanho(capitulo.idioma(), capitulo.original(i))) {
                        tamanhos.add(AvaliadorDeTraducao.razaoDeTamanho(capitulo.original(i), novo.texto()));
                    }
                } else {
                    pendentes++;
                    motivos.merge(novo.motivo(), 1, Integer::sum);
                    if (tinha) {
                        mantidos++;
                        motivosDosMantidos.add(novo.motivo().frase());
                    }
                    ligacao.console().accept("  [PENDENTE] parágrafo %d: %s.%s".formatted(i, novo.motivo().frase(),
                        tinha ? " A versão antiga continua." : ""));
                }
                avisar(numero, ordem, ++feitos, fila.size());
            }
            resumo(numero, feitos, motivos, tamanhos);
            return null;
        }

        private void avisar(int numero, int ordem, int feitos, int total) {
            ligacao.passo().accept(new Passo(numero, ordem, pedido.capitulos().size(), feitos, total, pendentes));
        }

        private void resumo(int numero, int feitos, Map<MotivoDaPendencia, Integer> motivos, List<Double> tamanhos) {
            int semTraducao = motivos.values().stream().mapToInt(Integer::intValue).sum();
            ligacao.console().accept("[CAPÍTULO %d] fim: %d traduzido(s), %d pendente(s).".formatted(numero,
                feitos - semTraducao, semTraducao));
            motivos.forEach((motivo, vezes) -> ligacao.console().accept("  %d vez(es): %s.".formatted(vezes,
                motivo.frase())));
            if (!comSobra.isEmpty()) {
                ligacao.console().accept(("  O modelo escreveu outra versão ou uma nota junto da tradução, e eu deixei "
                    + "fora: parágrafo(s) %s.").formatted(comSobra.stream().map(String::valueOf)
                    .collect(Collectors.joining(", "))));
            }
            if (!tamanhos.isEmpty()) {
                List<Double> emOrdem = tamanhos.stream().sorted().toList();
                ligacao.console().accept(String.format(Locale.of("pt", "BR"),
                    "  Letras em português para cada letra do original: %.1f no meio, de %.1f a %.1f.",
                    emOrdem.get(emOrdem.size() / 2), emOrdem.getFirst(), emOrdem.getLast()));
            }
        }

        private ParagrafoTraduzido traduzir(CapituloEmTraducao capitulo, int numero, TraducaoDoCapitulo traducao,
                                            Glossario glossario) {
            List<Integer> anteriores = capitulo.contexto(numero, traducao);
            List<String> contexto = new ArrayList<>(anteriores.stream().map(i -> traducao.de(i).orElseThrow().texto())
                .toList());
            List<AvaliadorDeTraducao.Anterior> vistos = new ArrayList<>(anteriores.stream()
                .map(i -> new AvaliadorDeTraducao.Anterior(capitulo.original(i), traducao.de(i).orElseThrow().texto()))
                .toList());
            StringBuilder texto = new StringBuilder();
            Set<String> alertas = new LinkedHashSet<>();
            Avaliacao recusa = null;
            for (String pedaco : capitulo.pedacos(numero)) {
                List<Termo> termos = TermosDoTexto.em(capitulo.idioma(), pedaco, glossario);
                Tentativa melhor = tentar(capitulo.idioma(), pedaco, termos,
                    PromptDeNovel.montar(capitulo.idioma(), termos, PromptDeNovel.queCabem(contexto)), vistos);
                texto.append(texto.isEmpty() || melhor.texto().isEmpty() ? "" : " ").append(melhor.texto());
                alertas.addAll(melhor.avaliacao().alertas());
                if (melhor.sobrou()) {
                    comSobra.add(numero);
                }
                if (!melhor.avaliacao().aceita()) {
                    recusa = melhor.avaliacao();
                    break;
                }
                contexto.add(melhor.texto());
                vistos.add(new AvaliadorDeTraducao.Anterior(pedaco, melhor.texto()));
            }
            String pronto = Acabamento.fala(capitulo.idioma(), capitulo.original(numero), texto.toString());
            return new ParagrafoTraduzido(numero, recusa == null ? Situacao.TRADUZIDO : Situacao.PENDENTE, pronto,
                List.copyOf(alertas), recusa == null ? null : recusa.motivo(), recusa == null ? "" : recusa.detalhe(),
                capitulo.base(numero), anteriores, agora());
        }

        /**
         * PROPÓSITO DE NEGÓCIO: dá ao modelo até três chances de traduzir um pedaço.
         * <p>INVARIANTES DO DOMÍNIO: resposta sem alerta encerra na hora. Com alerta, tenta mais uma vez e fica com a que
         * tiver menos. Pedido recusado não é repetido.
         * <p>COMPORTAMENTO EM CASO DE FALHA: se nenhuma serve, devolve a última, com o motivo da recusa. Servidor sem
         * resposta lança {@link SemResposta}, e nada é gravado.
         */
        private Tentativa tentar(IdiomaDeOrigem idioma, String pedaco, List<Termo> termos, String instrucoes,
                                 List<AvaliadorDeTraducao.Anterior> vistos) {
            Tentativa aceita = null;
            Tentativa ultima = null;
            for (int i = 0; i < TEMPERATURAS.length && (aceita == null || i < 2); i++) {
                TradutorPort.Resposta resposta = tradutor.traduzir(instrucoes, pedaco, TEMPERATURAS[i]);
                if (resposta.desfecho() == TradutorPort.Desfecho.SEM_SERVIDOR) {
                    throw new SemResposta();
                }
                MotivoDaPendencia motivo = switch (resposta.desfecho()) {
                    case VAZIA -> MotivoDaPendencia.VAZIA;
                    case CORTADA -> MotivoDaPendencia.CORTADA;
                    case RECUSADA -> MotivoDaPendencia.RECUSADA;
                    default -> null;
                };
                if (motivo != null) {
                    ultima = new Tentativa("", new Avaliacao(motivo, "", List.of()), false);
                    if (motivo == MotivoDaPendencia.RECUSADA) {
                        break;
                    }
                    continue;
                }
                ultima = avaliada(idioma, resposta.linhas(), pedaco, termos, vistos);
                if (ultima.avaliacao().aceita() && (aceita == null
                    || ultima.avaliacao().alertas().size() < aceita.avaliacao().alertas().size())) {
                    aceita = ultima;
                }
                if (aceita != null && aceita.avaliacao().alertas().isEmpty()) {
                    break;
                }
            }
            return aceita != null ? aceita : ultima;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: transforma as linhas da resposta em um texto só e o confere.
         * <p>INVARIANTES DO DOMÍNIO: no inglês, a primeira linha fica sozinha quando é aceita, é a tradução inteira e não
         * traz mais alertas que tudo junto. Nos outros casos as linhas são juntadas, e a pessoa é avisada.
         * <p>COMPORTAMENTO EM CASO DE FALHA: devolve a tentativa com o motivo da recusa; não lança.
         */
        private Tentativa avaliada(IdiomaDeOrigem idioma, List<String> linhas, String pedaco, List<Termo> termos,
                                   List<AvaliadorDeTraducao.Anterior> vistos) {
            boolean ingles = idioma == IdiomaDeOrigem.INGLES;
            List<String> cheias = linhas.stream().map(String::strip).filter(linha -> !linha.isEmpty()).toList();
            List<String> uteis = ingles ? RespostaEmLinhas.semNotas(pedaco, cheias) : cheias;
            Tentativa todas = conferida(idioma, String.join(" ", uteis), pedaco, termos, vistos, !uteis.equals(cheias));
            if (uteis.size() < 2) {
                return todas;
            }
            if (ingles) {
                Tentativa primeira = conferida(idioma, uteis.getFirst(), pedaco, termos, vistos, true);
                if (primeira.avaliacao().aceita() && (!todas.avaliacao().aceita()
                    || primeira.avaliacao().alertas().size() <= todas.avaliacao().alertas().size())
                    && RespostaEmLinhas.primeiraBasta(pedaco, primeira.texto(), todas.texto())) {
                    return primeira;
                }
            }
            if (!todas.avaliacao().aceita()) {
                return todas;
            }
            List<String> alertas = new ArrayList<>(todas.avaliacao().alertas());
            alertas.add(VARIAS_LINHAS);
            return new Tentativa(todas.texto(), new Avaliacao(null, todas.avaliacao().detalhe(), alertas),
                todas.sobrou());
        }

        private Tentativa conferida(IdiomaDeOrigem idioma, String resposta, String pedaco, List<Termo> termos,
                                    List<AvaliadorDeTraducao.Anterior> vistos, boolean sobrou) {
            String texto = Acabamento.semAspasDeFora(idioma, pedaco, Acabamento.pontuacao(resposta));
            return new Tentativa(texto, AvaliadorDeTraducao.avaliar(new AvaliadorDeTraducao.Exame(idioma, pedaco, texto,
                termos, vistos, conferencia.suspeita(idioma, TermosDoTexto.semOsTermos(pedaco, termos),
                TermosDoTexto.semOsTermos(texto, termos)))), sobrou);
        }

        /** O parágrafo guardado é o antigo e não traz esta recusa; sem dizer aqui, a pessoa não saberia dela. */
        private String avisoDosMantidos() {
            return mantidos == 0 ? "" : " Em %d %s a versão nova foi recusada e a antiga continua no lugar. Motivo: %s."
                .formatted(mantidos, mantidos == 1 ? "parágrafo" : "parágrafos", String.join("; ", motivosDosMantidos));
        }

        private Fim fim(Desfecho desfecho) {
            return new Fim(desfecho, switch (desfecho) {
                case CONCLUIDA -> "Os capítulos escolhidos estão traduzidos.";
                case COM_PENDENCIAS -> mantidos == pendentes ? "A rodada terminou."
                    : "A rodada terminou e deixou parágrafos pendentes. Veja o motivo de cada um no "
                    + "capítulo. Traduzir de novo tenta só eles.";
                case PARADA -> "A rodada parou. O que já foi traduzido está guardado; traduzir de novo continua daí.";
                case SEM_SERVIDOR -> "O modelo parou de responder. Confira o LM Studio e traduza de novo: a rodada "
                    + "continua de onde parou.";
                case OUTRO_MODELO -> "O modelo carregado agora é outro (" + modeloCarregado + "). Não misturei os dois. "
                    + "Volte ao modelo escolhido ou comece uma rodada nova.";
                case FALHOU -> "";
            } + avisoDosMantidos(), traduzidos, pendentes);
        }
    }

    private static String agora() {
        return OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString();
    }
}

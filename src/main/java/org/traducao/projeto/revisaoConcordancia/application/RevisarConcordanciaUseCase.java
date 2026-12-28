package org.traducao.projeto.revisaoConcordancia.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.revisaoConcordancia.domain.ContagemCorretor;
import org.traducao.projeto.revisaoConcordancia.domain.ResultadoConcordancia;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.telemetria.TelemetriaService;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: revisa a CONCORDÂNCIA DE GÊNERO de legendas que só existem em português
 * (o {@code .ass} PT-BR, sem inglês e sem cache), aplicando o corretor determinístico. Atende o
 * relato do Paulo de ver erros de gênero sobrando no fim dos animes: é o motor do menu "Revisão
 * de Concordância", que roda separado da revisão de lore e da tradução.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Só correções determinísticas de gênero inequívoco (via {@link CorretorConcordanciaGeneroService});
 *       não usa inglês nem LLM.</li>
 *   <li><b>Estilo musical é veto ABSOLUTO.</b> Música e karaokê pertencem à fatia
 *       {@code traducaoKaraoke}, que sabe lidar com KFX, camadas e tempo por sílaba. Aqui não é
 *       "não consigo revisar", é "não é meu trabalho" — a mesma regra de escopo que
 *       {@code traducao.SeletorEventosTraduziveis} e {@code raspagemRevisao.FiltroAuditoriaLinha}
 *       já aplicam. Medido em 2026-08-16 no 86, ANTES desta guarda existir: esta tela via
 *       <b>22.568 de 26.524</b> eventos na Part 1 (85,1%) e <b>49.458 de 53.175</b> na Part 2
 *       (93,0%) — quase tudo sílaba solta de karaokê, e a tela mexe em GÊNERO, que é onde a
 *       heurística mais erra.</li>
 *   <li>NUNCA sobrescreve sem backup: cada arquivo alterado é copiado para subpasta timestampada
 *       antes de regravar; {@code aplicar=false} é dry-run (não escreve).</li>
 *   <li>Só reescreve arquivos que mudaram; eventos sem texto passam intactos; a estrutura do
 *       documento é preservada.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Pasta inexistente devolve resultado zerado; erro por arquivo é logado e o arquivo é pulado;
 * falha ao criar backup aborta a gravação daquele arquivo (preserva o original).
 */
@Service
public class RevisarConcordanciaUseCase {

/**
     * Teto de voltas da cadeia sobre a MESMA fala.
     *
     * <p>Três, e não "até parar": um ciclo entre dois corretores rodaria para sempre, e um laço
     * sem teto num caminho que escreve arquivo é a diferença entre uma passada lenta e uma tela
     * travada. O acervo de 25/08/2026 estabilizou em DUAS voltas em todos os casos medidos; o teto
     * dá uma de folga e conta quem bater nele.
     */
    private static final int MAX_VOLTAS_DA_CADEIA = 3;

    private static final Logger log = LoggerFactory.getLogger(RevisarConcordanciaUseCase.class);
    private static final Set<String> EXTENSOES = Set.of(".ass", ".ssa");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");
    private static final String PASTA_BACKUP = "backup_revisao_concordancia";

    private final LeitorLegendaAss leitor;
    private final EscritorLegendaAss escritor;
    private final CorretorConcordanciaGeneroService corretor;

    /**
     * O segundo corretor da tela, e ele fecha a classe que o primeiro nunca veria: o substantivo
     * escrito como forma verbal ({@code a milicia}, {@code de noticias}, {@code em orbita}).
     * Entrou em 23/08/2026, depois de o Macross II sair com 12,5% das falas defeituosas e esta
     * tela devolver, com razao, "NADA A CORRIGIR" — porque o defeito nao era de genero.
     */
    private final CorretorAcentoQueColideComVerboService corretorAcento;

    /**
     * O TERCEIRO corretor: os padrões curados para o acento que o revisor gramatical tem regra e
     * não dispara — {@code "Isso e tudo"}, {@code "Você esta falando"}. Medido em 24/08/2026:
     * 1.008 ocorrências no acervo, amostra lida uma a uma.
     */
    private final CorretorAcentoPorPadraoService corretorPadrao;

    /**
     * O QUARTO: o acento da palavra que o dicionário REJEITA ({@code territorio}, {@code serao}),
     * pelo corretor de produção, com os nomes próprios da própria fala como intocáveis.
     */
    private final CorretorAcentoDeDicionarioNaFalaService corretorDicionario;
    private final CorretorCaractereForaDoPortuguesService corretorCaractere;

    private final TelemetriaService telemetriaService;

    /**
     * O MESMO juiz de estilo musical que as outras telas usam. É peer ({@code legenda.domain}), e
     * consultá-lo é o oposto de reescrever a regra aqui: a forma do nome musical tem UM dono desde
     * 07/08/2026, e uma segunda lista divergiria em silêncio no dia em que um estilo novo entrasse.
     */
    private final PoliticaEstiloMusical politicaEstiloMusical;

    /**
     * PROPÓSITO DE NEGÓCIO: responde se a fala é música/karaokê — e portanto NÃO é trabalho desta
     * tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: pergunta ao dono da regra ({@link PoliticaEstiloMusical}), que é
     * peer, em vez de reimplementar a forma do nome musical. Uma segunda lista aqui divergiria em
     * silêncio no dia em que um estilo novo entrasse no acervo — e o sinal disso só apareceria numa
     * legenda estragada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: estilo {@code null} devolve {@code false} e a fala segue
     * para o corretor, como sempre seguiu — a guarda não inventa veto onde não há nome de estilo.
     */
    private boolean eMusica(EventoLegenda evento) {
        return evento.estilo() != null && politicaEstiloMusical.estiloIgnorado(evento.estilo());
    }

    public RevisarConcordanciaUseCase(
        LeitorLegendaAss leitor, EscritorLegendaAss escritor,
        CorretorConcordanciaGeneroService corretor,
        CorretorAcentoQueColideComVerboService corretorAcento,
        CorretorAcentoPorPadraoService corretorPadrao,
        CorretorAcentoDeDicionarioNaFalaService corretorDicionario,
        CorretorCaractereForaDoPortuguesService corretorCaractere,
        TelemetriaService telemetriaService,
        PoliticaEstiloMusical politicaEstiloMusical) {
        this.leitor = leitor;
        this.escritor = escritor;
        this.corretor = corretor;
        this.corretorAcento = corretorAcento;
        this.corretorPadrao = corretorPadrao;
        this.corretorDicionario = corretorDicionario;
        this.corretorCaractere = corretorCaractere;
        this.telemetriaService = telemetriaService;
        this.politicaEstiloMusical = politicaEstiloMusical;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: revisa a concordância de gênero de todos os {@code .ass}/{@code .ssa}
     * de uma pasta PT-BR.
     * <p>INVARIANTES DO DOMÍNIO: com {@code aplicar=false} nada é gravado; com {@code true} cada
     * arquivo alterado é copiado para backup antes de ser regravado.
     * O botão Parar vale entre um arquivo e outro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança. Pasta ausente, que não abre ou sem legenda pronta
     * volta com o motivo em {@code naoVerificado}; arquivo com erro fica como estava e é contado.
     *
     * @param pasta pasta com as legendas PT-BR
     * @param aplicar false = dry-run (só relatório); true = grava com backup
     * @return {@link ResultadoConcordancia} com contagens e backups
     */
    public ResultadoConcordancia revisarPasta(Path pasta, boolean aplicar) {
        long inicioMs = System.currentTimeMillis();
        if (pasta == null || !Files.isDirectory(pasta)) {
            return semVerificar(pasta, aplicar, "A pasta " + pasta + " não foi encontrada", inicioMs);
        }
        List<Path> arquivos;
        try (Stream<Path> stream = Files.walk(pasta)) {
            arquivos = stream.filter(Files::isRegularFile).filter(this::temExtensaoSuportada).sorted().toList();
        } catch (IOException | UncheckedIOException e) {
            log.warn("Falha ao varrer {} para revisão de concordância", pasta, e);
            return semVerificar(pasta, aplicar, MotivoDaFalha.aoLerPasta(pasta, e), inicioMs);
        }

        int analisados = 0;
        int alterados = 0;
        int falasCorrigidas = 0;
        int foraDoAlcance = 0;
        int comErro = 0;
        int naoVerificados = 0;
        // Contados SEPARADO por corretor: um numero so nao diria de onde veio o ganho, e a ordem
        // permanente deste projeto e contador do que agiu E do que se absteve.
        // Os dois contadores legados (ver a NOTA no ResultadoConcordancia): ficam em zero desde
        // que a cadeia passou a repetir. Somar "por genero" e "por acento" volta a volta daria um
        // numero que nao corresponde a fala nenhuma, e o placar por elo ja diz tudo o que eles
        // diziam — melhor.
        int porGeneroTotal = 0;
        int porAcentoTotal = 0;
        // Um placar por corretor, zerado a CADA passada: o total de uma pasta nao pode vazar para
        // a proxima, senao o relatorio de uma obra pequena herda o numero da anterior.
        // Quatro posicoes: agiu, absteve-se, falhou e NANOS. O relogio entrou em 24/08/2026,
        // quando uma passada sobre seis arquivos levou cinco minutos e o unico jeito de saber
        // qual elo gastava o tempo era desmontar a cadeia na mao.
        long[] placarGenero = new long[4];
        long[] placarPos = new long[4];
        long[] placarPadrao = new long[4];
        long[] placarDicionario = new long[4];
        long[] placarCaractere = new long[4];
        int voltasExtras = 0;
        int naoEstabilizaram = 0;
        int semConferir = 0;

        // As guardas do elo do dicionario contam o que BARRARAM tendo o que corrigir. Zerar aqui
        // e obrigatorio: contador de servico vivo herda o placar da passada anterior, e o numero
        // da pasta de agora sairia somado com o da pasta de antes.
        corretorDicionario.zerarPlacarDasGuardas();
        List<Path> backups = new ArrayList<>();

        for (Path arquivo : arquivos) {
            RodadaAtual.arquivo(arquivo);
            if (Thread.currentThread().isInterrupted()) {
                naoVerificados = arquivos.size() - analisados - foraDoAlcance;
                break;
            }
            if (eParcial(arquivo)) {
                foraDoAlcance++;
                imprimir(AnsiCores.DIM + "  [Ignorado] " + arquivo.getFileName()
                    + " (.parcial — tradução incompleta, não é entrega)" + AnsiCores.RESET);
                continue;
            }
            analisados++;
            try {
                DocumentoLegenda documento = leitor.ler(arquivo);
                List<EventoLegenda> novos = new ArrayList<>(documento.eventos().size());
                int corrigidasArq = 0;
                // O que a tela vai MOSTRAR de cada arquivo: so as falas que mudaram (antes->depois).
                List<String> mudancasArq = new ArrayList<>();
                int semConferirArq = 0;

                // AQUECIMENTO, uma vez por arquivo. Sem ele o elo do dicionario custava 80 ms POR
                // FALA — um processo externo para cada fala que trouxesse uma palavra inedita —
                // contra 0,04 ms dos outros tres. Nao muda uma virgula do resultado: aquecer so
                // povoa a memoria do dicionario. So o relogio muda.
                //
                // O universo aquecido e o mesmo que sera corrigido: musica e fala sem texto ficam
                // de fora, porque perguntar por elas gastaria o processo externo com palavra que
                // ninguem vai consultar.
                List<String> falasDoArquivo = documento.eventos().stream()
                    .filter(e -> e.temTexto() && !eMusica(e))
                    .map(EventoLegenda::texto)
                    .toList();
                if (!corretorDicionario.aquecerCom(falasDoArquivo)) {
                    log.warn("Dicionario nao respondeu ao aquecer {} — a passada continua, mas o "
                        + "elo do dicionario fica lento e pode nao verificar nada.",
                        arquivo.getFileName());
                }
                for (EventoLegenda evento : documento.eventos()) {
                    if (!evento.temTexto() || eMusica(evento) || eComentario(evento)) {
                        novos.add(evento);
                        continue;
                    }
                    // CINCO corretores em cadeia (ver a ordem causal em umaVolta): caractere
                    // primeiro, porque o invisivel/macron quebra a fronteira de palavra que os
                    // outros procuram; depois genero, que decide por determinante e nao se importa
                    // com acento; e por fim os tres de acento, do mais informado (POS tagger) para o
                    // mais mecanico (dicionario), para que quem sabe mais tenha a primeira palavra
                    // sobre a mesma fala.
                    //
                    // Cada elo passa pelo `aplicar`, que CONTA: quantas mudou, quantas deixou
                    // intactas e quantas explodiram. Fala que lanca excecao nao some — ela e
                    // contada e a passada segue, porque erro engolido em silencio some junto com
                    // a fala e ninguem descobre.
                    String antes = evento.texto();
                    int semRespostaAntes = corretorDicionario.consultasSemResposta();

                    // A CADEIA FECHA EM SI MESMA: repete enquanto mudar, ate o limite.
                    //
                    // Em 25/08/2026, depois de gravar 1.086 falas, a SEGUNDA passada ainda acusou
                    // cinco — todas em falas que o elo de PADRAO tinha mudado na primeira:
                    //
                    //   "Entao nao ha vitimas."  -> ha->ha' na 1a, vitimas->vitimas' so na 2a
                    //   "Mas Judau so esta ..."  -> so->so' na 1a, esta->esta'   so na 2a
                    //
                    // A causa e o POS tagger rodar ANTES do padrao: com `ha` sem acento o
                    // LanguageTool nao analisa a frase e nao dispara; depois de `ha->ha'` ele
                    // dispara, mas o elo dele ja passou. Reordenar resolveria ESSE caso e deixaria
                    // a propriedade dependendo da ordem — fragil. Repetir ate estabilizar torna a
                    // convergencia uma propriedade da CADEIA, e nao um efeito colateral da fila.
                    //
                    // Custa pouco: so a fala que MUDOU paga outra volta, e sao ~1,2% delas.
                    String depois = antes;
                    String anterior;
                    int volta = 0;
                    do {
                        anterior = depois;
                        depois = umaVolta(depois, placarCaractere, placarGenero, placarPos,
                            placarPadrao, placarDicionario, arquivo);
                        volta++;
                    } while (!depois.equals(anterior) && volta < MAX_VOLTAS_DA_CADEIA);

                    if (volta > 1) {
                        voltasExtras += volta - 1;
                    }
                    if (corretorDicionario.consultasSemResposta() > semRespostaAntes) {
                        semConferirArq++;
                    }
                    if (!depois.equals(anterior)) {
                        // Bateu no teto ainda mudando. Pode ser trabalho legitimo que nao coube,
                        // ou dois elos se desfazendo em ciclo — os dois casos precisam aparecer.
                        naoEstabilizaram++;
                        log.warn("Fala nao estabilizou em {} voltas da cadeia em {}: '{}'. "
                            + "Pode ser ciclo entre corretores.", MAX_VOLTAS_DA_CADEIA,
                            arquivo.getFileName(), TextoEmUmaLinha.semControles(antes));
                    }
                    if (!depois.equals(antes)) {
                        corrigidasArq++;
                        novos.add(evento.comTexto(depois));
                        mudancasArq.add(resumir(antes) + "  ->  " + resumir(depois));
                    } else {
                        novos.add(evento);
                    }
                }
                semConferir += semConferirArq;
                if (semConferirArq > 0) {
                    imprimir(AnsiCores.YELLOW + "  [Parcial]  " + arquivo.getFileName() + " (" + semConferirArq
                        + " fala(s) sem conferir: o dicionário não respondeu por elas)" + AnsiCores.RESET);
                }
                if (corrigidasArq == 0 && semConferirArq > 0) {
                    continue;
                }
                if (corrigidasArq == 0) {
                    imprimir(AnsiCores.DIM + "  [OK]       " + arquivo.getFileName()
                        + " (concordancia conforme)" + AnsiCores.RESET);
                    continue;
                }
                if (aplicar) {
                    // As contagens sobem DEPOIS da gravação, não antes. Falha ao criar backup ou
                    // ao escrever cai no catch e o arquivo fica intacto — se os contadores já
                    // tivessem subido, o banner final diria "corrigidas" para uma fala que
                    // continua errada no disco. Estado-alvo não é estado-atual.
                    Path backup = criarBackup(pasta, arquivo);
                    DocumentoLegenda revisado = new DocumentoLegenda(
                        documento.cabecalho(), novos, documento.quebraDeLinha(), documento.comBom());
                    escritor.escrever(arquivo, revisado);
                    backups.add(backup);
                    falasCorrigidas += corrigidasArq;
                    alterados++;
                    imprimir(AnsiCores.GREEN + "  [Revisado] " + arquivo.getFileName()
                        + " (" + corrigidasArq + " fala(s) corrigida(s))" + AnsiCores.RESET);
                    imprimir(AnsiCores.CYAN + "  Backup anterior: " + backup + AnsiCores.RESET);
                } else {
                    falasCorrigidas += corrigidasArq;
                    alterados++;
                    imprimir(AnsiCores.YELLOW + "  [Pendente] " + arquivo.getFileName()
                        + " (" + corrigidasArq + " fala(s) mudariam — nada gravado, simulacao)"
                        + AnsiCores.RESET);
                }
                // O QUE mudou, na tela — pedido do Paulo (18/09/2026): a 3.3 mostrava só a contagem
                // por arquivo, enquanto a 3.1 e a 3.2 mostram fala a fala. O detalhe (antes -> depois)
                // ia só para o log do servidor em nível DEBUG e nunca chegava à interface. Aqui
                // aparecem SÓ as falas que mudaram — as inalteradas continuam fora, que é a decisão
                // medida da 3.2 (94,8% do console era ruído "auditando"/"limpo").
                for (String mudanca : mudancasArq) {
                    imprimir(AnsiCores.DIM + "      • " + mudanca + AnsiCores.RESET);
                }
            } catch (IOException | RuntimeException e) {
                comErro++;
                imprimir(AnsiCores.RED + "  [Erro]     " + arquivo.getFileName() + " — "
                    + TextoEmUmaLinha.semControles(MotivoDaFalha.doSistema(e)) + ". A legenda não foi alterada." + AnsiCores.RESET);
                log.warn("Revisão de concordância pulou {} por erro", arquivo, e);
            }
        }
        RodadaAtual.arquivo(null);
        // A disponibilidade do revisor viaja com o resultado porque ZERO correcao de acento tem
        // duas causas possiveis — texto limpo, ou motor que nao subiu — e as duas nao podem sair
        // com a mesma cara na tela (invariante 12).
        // O placar de cada elo da cadeia, para o relatorio dizer DE ONDE veio cada correcao e
        // — o que importa mais — para "nao achou nada" nunca sair igual a "nem rodou".
        List<ContagemCorretor> porCorretor = List.of(
            contagem("caractere fora do portugues", placarCaractere,
                corretorCaractere.disponivel()),
            contagem("genero (determinante)", placarGenero, true),
            contagem("acento por POS tagger", placarPos, corretorAcento.disponivel()),
            contagem("acento por padrao", placarPadrao, true),
            contagem("acento por dicionario", placarDicionario, corretorDicionario.disponivel())
                .comSemResposta(semConferir));

        long falhasTotais = placarCaractere[2] + placarGenero[2] + placarPos[2]
            + placarPadrao[2] + placarDicionario[2];
        if (falhasTotais > 0) {
            log.warn("Revisao de concordancia em {}: {} fala(s) lancaram excecao e ficaram como "
                + "estavam. O detalhe por corretor esta no banner e na telemetria.",
                pasta.getFileName(), falhasTotais);
        }
        if (voltasExtras > 0 || naoEstabilizaram > 0) {
            log.info("Cadeia precisou de {} volta(s) extra(s) em {}; {} fala(s) NAO estabilizaram "
                + "no teto de {}.", voltasExtras, pasta.getFileName(), naoEstabilizaram,
                MAX_VOLTAS_DA_CADEIA);
        }
        log.info("Revisao de concordancia em {} — {} arquivo(s), {} fala(s) corrigida(s). Placar: {}",
            pasta.getFileName(), analisados, falasCorrigidas,
            porCorretor.stream().map(c -> c.nome() + "=" + c.agiu()).toList());

        // Pasta errada e pasta limpa não podem terminar com o mesmo quadro.
        String semLegendaPronta = analisados + naoVerificados > 0 ? null
            : foraDoAlcance > 0 ? "Só há tradução incompleta (.parcial) em " + pasta + ". Termine na 2.3, em Falas sem tradução"
            : "Nenhuma legenda .ass ou .ssa em " + pasta;
        ResultadoConcordancia resultado = new ResultadoConcordancia(
            analisados, alterados, falasCorrigidas, List.copyOf(backups), aplicar, foraDoAlcance,
            porGeneroTotal, porAcentoTotal,
            corretorAcento.disponivel(), corretorAcento.motivoDaIndisponibilidade(),
            porCorretor,
            corretorDicionario.barradasPorMaiuscula(), corretorDicionario.barradasPorIdioma(),
            comErro, naoVerificados, semLegendaPronta);
        telemetriaService.registrarOperacao(new OperacaoTelemetria(
            "Revisão de Concordância",
            // O DETALHE carrega o placar por corretor ate o CSV. Sem ele, o dataset guarda um
            // total unico e a analise de amanha nao consegue responder de qual elo veio o ganho —
            // que e exatamente a pergunta que se faz quando um corretor novo entra na cadeia.
            "Pasta: " + pasta.getFileName() + (aplicar ? " (aplicado)" : " (simulado)")
                + (comErro > 0 ? " | com erro=" + comErro : "")
                + (naoVerificados > 0 ? " | parado, sem verificar=" + naoVerificados : "")
                + " | " + porCorretor.stream()
                    .map(c -> c.nome() + "=" + (c.disponivel() ? String.valueOf(c.agiu()) : "NV")
                        + (c.falhou() > 0 ? "/" + c.falhou() + "f" : "")
                        + (c.semResposta() > 0 ? "/" + c.semResposta() + "nv" : ""))
                    .collect(java.util.stream.Collectors.joining(" ")),
            System.currentTimeMillis() - inicioMs,
            analisados,
            falasCorrigidas,
            falasCorrigidas,
            Instant.now().toString()));
        return resultado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fecha a rodada em que a pasta não pôde ser lida, com o motivo.
     * <p>INVARIANTES DO DOMÍNIO: a rodada entra na telemetria como as outras, sem o caminho da pasta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta nula entra sem nome.
     */
    private ResultadoConcordancia semVerificar(Path pasta, boolean aplicar, String motivo, long inicioMs) {
        telemetriaService.registrarOperacao(new OperacaoTelemetria("Revisão de Concordância",
            "Pasta: " + (pasta == null ? "" : pasta.getFileName()) + (aplicar ? " (aplicado)" : " (simulado)") + " | nada verificado",
            System.currentTimeMillis() - inicioMs, 0, 0, 0, Instant.now().toString()));
        return new ResultadoConcordancia(0, 0, 0, List.of(), aplicar, 0, 0, 0,
            corretorAcento.disponivel(), corretorAcento.motivoDaIndisponibilidade(), List.of(), 0, 0, 0, 0, motivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve UMA linha por arquivo no console do operador, seguindo a
     * mesma regra de cores das telas 3.1 e 3.2 — verde só para o que foi gravado, amarelo para o
     * que ficou por resolver, cinza para o arquivo que realmente não tinha nada, vermelho só
     * para erro.
     *
     * <h2>Por que uma linha por ARQUIVO, e nunca por fala</h2>
     * Medido na 3.2 em 18/08/2026: imprimindo por fala, 10.013 das 10.563 linhas do console
     * (94,8%) eram "auditando" e "limpo" — ruído que empurra o sinal para fora da tela. Aqui o
     * risco seria pior: esta fatia percorre 332.545 falas do acervo, e nenhuma delas interessa ao
     * operador enquanto não muda nada.
     *
     * <p>INVARIANTES DO DOMÍNIO: escreve em {@code System.out} (que o console web captura) e no
     * log do servidor SEM os códigos ANSI — cor é para o olho, não para o arquivo de log.
     *
     * <h2>Por que aqui NÃO há batimento de progresso, e isso está medido</h2>
     * A 3.2 precisou de um: {@code System.out} alimenta o mesmo log que o
     * {@code pode-compilar.ps1} lê, e ele trata <b>90s sem linha</b> como "job terminado" —
     * liberando uma compilação que dispara live reload e mata o job em curso (o acidente do
     * episódio Stink Bomb, 14/08/2026). Lá o silêncio é real porque cada fala pode virar uma
     * chamada ao LLM com retentativa.
     *
     * <p>Aqui não há LLM nem rede. Medido em 18/08/2026 sobre o acervo inteiro: a pasta mais
     * lenta ({@code DanMachi}, 1.614.552 eventos em 260 arquivos) levou <b>12,8s no total</b> —
     * 7x abaixo do limite do portão. E como sai uma linha por ARQUIVO, o silêncio máximo é o de
     * um arquivo só, na casa das dezenas de milissegundos. Copiar o batimento da 3.2 para cá
     * seria guarda que não protege nada — e guarda que não protege nada ensina a ignorar as que
     * protegem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; console indisponível não pode derrubar uma
     * revisão em andamento.
     */
    private void imprimir(String linhaColorida) {
        System.out.println(linhaColorida);
        log.info(linhaColorida.replaceAll((char) 27 + "\\[[0-9;]*m", "").strip());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: encurta a fala para caber na linha da tela, mantendo início e fim (onde
     * a correção de gênero/acento quase sempre está) e sem esconder a quebra {@code \N} — o operador
     * precisa enxergar o texto REAL do arquivo, não uma versão limpa.
     *
     * <p>INVARIANTES DO DOMÍNIO: só encurta acima do teto; a quebra {@code \N} do ASS é mantida
     * literal, para o operador reconhecer a fala no arquivo. Quebra real, separador e caractere
     * invisível saem escapados, depois do corte, para a mudança ocupar uma linha só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo devolve string vazia; nunca lança.
     */
    private static String resumir(String fala) {
        if (fala == null) {
            return "";
        }
        String t = fala.strip();
        int teto = 80;
        return TextoEmUmaLinha.semControles(t.length() <= teto ? t
            : t.substring(0, 40) + " … " + t.substring(t.length() - 37));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda a versão anterior de um arquivo antes de regravá-lo.
     *
     * <h2>Espelha a subpasta — a varredura é RECURSIVA (auditoria da 3.3, 17/09/2026)</h2>
     * {@code revisarPasta} usa {@code Files.walk}, então dois arquivos de mesmo nome em subpastas
     * diferentes ({@code S1/ep01.ass} e {@code S2/ep01.ass}, comum ao apontar uma pasta-mãe) caíam
     * no MESMO diretório plano de backup, distintos só pelo carimbo de tempo — e a restauração não
     * sabia de qual subpasta veio cada {@code .bak}. Agora a subpasta é espelhada dentro do backup,
     * a mesma disciplina de {@code RevisarLoreUseCase.criarBackup} (cicatriz R1 da 3.2). O carimbo
     * de tempo permanece, então a mesma origem regravada duas vezes também não colide.
     *
     * <p>INVARIANTES DO DOMÍNIO: o backup nunca escapa da pasta de backup (checagem de contenção).
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha de I/O propaga e o caso de uso preserva o original.
     */
    private Path criarBackup(Path pasta, Path arquivo) throws IOException {
        Path pastaBackup = pasta.resolve(PASTA_BACKUP);
        Path relativo = arquivo.startsWith(pasta) ? pasta.relativize(arquivo) : arquivo.getFileName();
        Path subPasta = relativo.getParent();
        Path dirBackup = (subPasta != null ? pastaBackup.resolve(subPasta) : pastaBackup).normalize();
        if (!dirBackup.startsWith(pastaBackup.normalize())) {
            throw new IOException("caminho de backup escaparia da pasta: " + dirBackup);
        }
        Files.createDirectories(dirBackup);
        String nome = arquivo.getFileName().toString();
        Path backup = dirBackup.resolve(nome + "." + LocalDateTime.now().format(TS) + ".bak");
        Files.copy(arquivo, backup, StandardCopyOption.COPY_ATTRIBUTES);
        return backup;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o arquivo é uma tradução INCOMPLETA, que o pipeline isolou com
     * o sufixo {@code .parcial} — e que por isso não é entrega e não se reescreve.
     *
     * <h2>Por que o sufixo é critério confiável aqui</h2>
     * Ele não é convenção de quem nomeia arquivo à mão: quem o coloca é o próprio pipeline
     * ({@code traducao.ResolvedorSaidaLegenda}), quando a tradução terminou com pendências. O
     * arquivo existe justamente para NÃO ser confundido com o PT-BR final usado no remux.
     *
     * <p>A constante é local de propósito. O dono da regra é outra FATIA, e fatia não fala com
     * fatia: duplicar oito caracteres conscientemente custa menos que a dependência — é a mesma
     * escolha que o projeto já faz em toda parte. Se o pipeline mudar o sufixo, esta linha muda
     * junto.
     *
     * <p>INVARIANTES DO DOMÍNIO: compara em minúsculas, porque o disco do Windows não distingue
     * caixa e o acervo tem as duas formas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome vazio devolve {@code false} — na dúvida o arquivo
     * segue para a revisão normal, que tem backup e veto de música.
     */
    /**
     * PROPÓSITO DE NEGÓCIO: aplica UM corretor a UMA fala e registra o desfecho — mudou, deixou
     * intacta, ou explodiu.
     *
     * <h2>Por que a exceção é CONTADA e não propagada</h2>
     * Um corretor que lança numa fala derrubaria o arquivo inteiro, e o operador veria "falha
     * inesperada" sem saber em qual das 2.000 falas. Aqui a fala volta como estava, o contador
     * sobe, o log nomeia o arquivo e o corretor, e a passada continua. <b>O que não pode
     * acontecer é a fala sumir em silêncio</b> — por isso o número aparece no relatório final,
     * e não só no log.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca devolve {@code null}; em qualquer falha devolve o texto
     * recebido, byte a byte.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: conta em {@code placar[2]}, loga em nível de aviso com
     * arquivo e corretor, e devolve o texto original.
     *
     * @param placar   três posições: agiu, absteve-se, falhou
     * @param nome     o corretor, para o log
     * @param texto    a fala como está
     * @param correcao o corretor a chamar
     * @param arquivo  de onde veio a fala, para o log dizer ONDE
     */
    private String aplicar(long[] placar, String nome, String texto,
                           java.util.function.Function<String, Optional<String>> correcao,
                           Path arquivo) {
        long comeco = System.nanoTime();
        try {
            Optional<String> nova = correcao.apply(texto);
            if (nova.isPresent() && !nova.get().equals(texto)) {
                placar[0]++;
                if (log.isDebugEnabled()) {
                    log.debug("[{}] {} :: '{}' -> '{}'", nome, arquivo.getFileName(), texto, nova.get());
                }
                return nova.get();
            }
            placar[1]++;
            return texto;
        } catch (RuntimeException e) {
            placar[2]++;
            log.warn("Corretor '{}' falhou numa fala de {} — a fala fica como esta e a passada "
                + "continua. Fala: '{}'. Causa: {}", nome, arquivo.getFileName(),
                TextoEmUmaLinha.semControles(texto), TextoEmUmaLinha.semControles(e.toString()));
            return texto;
        } finally {
            // O relógio soma em TODAS as saídas, inclusive na que lança: elo que falha devagar
            // também custa tempo, e escondê-lo faria o placar mentir justo no caso ruim.
            placar[3] += System.nanoTime() - comeco;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: UMA volta da cadeia sobre uma fala, na ordem que importa.
     *
     * <p>INVARIANTES DO DOMÍNIO: a ordem é causal. O caractere vem primeiro — o espaço invisível
     * quebra a fronteira de palavra e o macron desfigura a forma que o dicionário e o POS tagger
     * procuram, então limpar depois deles seria limpar tarde. Gênero em seguida, porque decide por
     * determinante e não se importa com acento. Depois os três de acento, do mais informado (POS
     * tagger) para o mais mecânico (dicionário).
     *
     * <p>Cada elo passa pelo {@link #aplicar}, que CONTA: quantas mudou, quantas deixou intactas e
     * quantas explodiram. Fala que lança exceção não some — é contada e a passada segue.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; cada elo trata a sua.
     */
    private String umaVolta(String texto, long[] placarCaractere, long[] placarGenero,
                            long[] placarPos, long[] placarPadrao, long[] placarDicionario,
                            Path arquivo) {
        String t = aplicar(placarCaractere, "caractere fora do portugues", texto,
            corretorCaractere::corrigir, arquivo);
        t = aplicar(placarGenero, "genero", t, corretor::corrigir, arquivo);
        t = aplicar(placarPos, "acento por POS tagger", t, corretorAcento::corrigir, arquivo);
        t = aplicar(placarPadrao, "acento por padrao", t, corretorPadrao::corrigir, arquivo);
        return aplicar(placarDicionario, "acento por dicionario", t,
            corretorDicionario::corrigir, arquivo);
    }

    /**
     * Monta a contagem de um elo a partir do placar cru.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida; o placar vem do próprio laço.
     */
    private static ContagemCorretor contagem(String nome, long[] placar, boolean disponivel) {
        return new ContagemCorretor(nome, (int) placar[0], (int) placar[1], (int) placar[2],
            disponivel, placar[3]);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a linha é {@code Comment} — a que o reprodutor NÃO mostra.
     *
     * <h2>A fala que encontrou este buraco</h2>
     * Em 25/08/2026, lendo os 98 pares que o acervo produziria antes de gravar, apareceu
     * {@code place → placê} em duas falas do DanMachi. A procura pelo texto no acervo não achou
     * nada — porque a fala não é {@code Dialogue}, é {@code Comment}:
     *
     * <pre>
     *   Comment: ...,English,...,{\bord0\shad0\an5\pos(940,1020)...}Is the place where you aim,
     * </pre>
     *
     * <h2>Por que não se corrige o que ninguém lê</h2>
     * <ul>
     *   <li><b>Ganho zero.</b> A régua deste projeto é <i>atrapalha ler?</i>. Linha que o
     *       reprodutor não desenha não atrapalha ler coisa nenhuma.</li>
     *   <li><b>Risco real.</b> {@code Comment} é onde o Kara Templater guarda o MOLDE do karaokê;
     *       mexer no texto do molde mexe no que ele gera. O acervo tem 1.937 dessas linhas, e
     *       {@code Flower} (136), {@code EVERYTHING} (91) e {@code English} (79) não são pegas
     *       pelo veto de música — passavam direto.</li>
     *   <li><b>Número inflado.</b> Contar como "fala corrigida" o que ninguém vê faz a tela
     *       reportar trabalho que não existe.</li>
     * </ul>
     *
     * <p>O escritor devolve o tipo como veio ({@code prefixo = tipo + ": " + ...}), então nunca
     * houve o risco pior — {@code Comment} virar {@code Dialogue} e aparecer na tela. Isso foi
     * conferido antes de escrever esta guarda, e não presumido.
     *
     * <p>INVARIANTES DO DOMÍNIO: só olha o tipo da linha; não decide por estilo nem por conteúdo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tipo nulo NÃO é comentário — na dúvida a fala segue para
     * a correção, que é o comportamento de sempre.
     */
    private boolean eComentario(EventoLegenda evento) {
        return "Comment".equals(evento.tipoLinha());
    }

    private boolean eParcial(Path arquivo) {
        return arquivo.getFileName().toString().toLowerCase().contains(".parcial.");
    }

    private boolean temExtensaoSuportada(Path arquivo) {
        String nome = arquivo.getFileName().toString().toLowerCase();
        return EXTENSOES.stream().anyMatch(nome::endsWith);
    }
}

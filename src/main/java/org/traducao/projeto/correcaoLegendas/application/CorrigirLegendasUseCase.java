package org.traducao.projeto.correcaoLegendas.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.correcaoLegendas.domain.CorrecaoLegendasRelatorioJson;
import org.traducao.projeto.correcaoLegendas.domain.LogEventoCorrecaoLegendas;
import org.traducao.projeto.correcaoLegendas.domain.ResultadoCorrecaoLegendas;
import org.traducao.projeto.correcaoLegendas.domain.ports.RelatorioCorrecaoLegendasPort;
import org.traducao.projeto.correcaoLegendas.domain.ResumoOperacaoCorrecaoLegendas;
import org.traducao.projeto.correcaoLegendas.domain.ports.TelemetriaCorrecaoLegendasPort;
import org.traducao.projeto.qualidadeTraducao.domain.AlucinacaoDetectadaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;
import org.traducao.projeto.legenda.infrastructure.CopiaDaLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.LetraTraduzidaService;
import org.traducao.projeto.legenda.application.LetraTraduzidaService.Destino;
import org.traducao.projeto.legenda.application.LetraTraduzidaService.Letra;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.legenda.domain.PoliticaEstiloMusical;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class CorrigirLegendasUseCase {

    private static final Logger log = LoggerFactory.getLogger(CorrigirLegendasUseCase.class);
    private static final String TIPO_OPERACAO = "Correcao de Legendas (.ass original->traduzida)";

    private final LeitorLegendaAss leitor;
    private final EscritorLegendaAss escritor;
    private final SanitizadorTagsService sanitizador;
    private final CorretorTraducaoLlmService corretorLlm;
    private final GerenciadorContexto gerenciadorContexto;
    private final TelemetriaCorrecaoLegendasPort telemetria;
    private final RelatorioCorrecaoLegendasPort relatorioPersistido;
    private final DetectorEfeitoKaraokeService detectorKaraoke;
    private final PoliticaEstiloMusical politicaEstiloMusical;
    private final MascaradorTags mascarador;
    private final ProtecaoLegendaAssService protecaoAss;
    private final LetraTraduzidaService letraTraduzida;

    public CorrigirLegendasUseCase(
        LeitorLegendaAss leitor,
        EscritorLegendaAss escritor,
        SanitizadorTagsService sanitizador,
        CorretorTraducaoLlmService corretorLlm,
        GerenciadorContexto gerenciadorContexto,
        TelemetriaCorrecaoLegendasPort telemetria,
        RelatorioCorrecaoLegendasPort relatorioPersistido,
        DetectorEfeitoKaraokeService detectorKaraoke,
        PoliticaEstiloMusical politicaEstiloMusical,
        MascaradorTags mascarador,
        ProtecaoLegendaAssService protecaoAss,
        LetraTraduzidaService letraTraduzida
    ) {
        this.leitor = leitor;
        this.escritor = escritor;
        this.sanitizador = sanitizador;
        this.corretorLlm = corretorLlm;
        this.gerenciadorContexto = gerenciadorContexto;
        this.telemetria = telemetria;
        this.relatorioPersistido = relatorioPersistido;
        this.detectorKaraoke = detectorKaraoke;
        this.politicaEstiloMusical = politicaEstiloMusical;
        this.mascarador = mascarador;
        this.protecaoAss = protecaoAss;
        this.letraTraduzida = letraTraduzida;
    }

    public ResultadoCorrecaoLegendas corrigirPasta(Path pastaBase, String contextoId) {
        return corrigirPasta(pastaBase, pastaBase, contextoId);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: corrige as legendas traduzidas de uma pasta pelas originais de outra, e
     * deixa na tela, no relatório e na telemetria o que aconteceu com cada uma.
     *
     * <p>INVARIANTES DO DOMÍNIO: só a traduzida é gravada, e só a que tem uma original certa; o botão
     * Parar vale entre um arquivo e outro. Sem obra escolhida, nenhuma fala vai ao modelo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança: pasta ausente, par duvidoso e arquivo com erro
     * saem na tela e no resultado, e as outras legendas seguem. Pasta que não pode ser lida encerra a
     * rodada antes da primeira gravação, com relatório e telemetria.
     */
    public ResultadoCorrecaoLegendas corrigirPasta(Path pastaOriginal, Path pastaTraduzida, String contextoId) {
        Instant inicio = Instant.now();
        List<LogEventoCorrecaoLegendas> eventos = new ArrayList<>();

        if (!Files.isDirectory(pastaOriginal) || !Files.isDirectory(pastaTraduzida)) {
            String msg = "Pastas não encontradas — esperava " + pastaOriginal + " e " + pastaTraduzida;
            out(eventos, "WARN", null, msg, AnsiCores.YELLOW);
            ResultadoCorrecaoLegendas resultado = new ResultadoCorrecaoLegendas(0, 0, 0, 0, 0, 0, 1, List.of(msg), null);
            registrarTelemetria(pastaOriginal, pastaTraduzida, inicio, false, null, resultado, eventos);
            return resultado;
        }

        boolean llmHabilitado = aplicarContextoLlm(contextoId);
        String contextoAtivo = llmHabilitado ? gerenciadorContexto.obterNomeContextoAtivo() : null;

        out(eventos, "INFO", null, "=== Iniciando Correcao de Legendas ===", AnsiCores.CYAN);
        out(eventos, "INFO", null, "Pasta original/ref: " + pastaOriginal, AnsiCores.WHITE);
        out(eventos, "INFO", null, "Pasta traduzida/alvo: " + pastaTraduzida, AnsiCores.WHITE);
        if (llmHabilitado) {
            out(eventos, "INFO", null, "Correcao de traducao via LLM ativa (contexto: "
                + contextoAtivo + ")", AnsiCores.CYAN);
        }

        PlacarDaCorrecao placar = new PlacarDaCorrecao();
        CopiaDaLegenda copias = CopiaDaLegenda.daRodada("correcao-legendas", "correcao");

        try {
            for (PareadorDeLegendas.Par par : PareadorDeLegendas.parear(pastaOriginal, pastaTraduzida)) {
                RodadaAtual.arquivo(par.originais().getFirst());
                // Parada cooperativa (botão "Parar" da UI): arquivos já
                // corrigidos ficaram salvos; os restantes não são tocados.
                if (Thread.currentThread().isInterrupted()) {
                    placar.naoVerificadas += par.originais().size();
                } else if (par.traduzida() == null) {
                    placar.puladas += par.originais().size();
                    out(eventos, "WARN", par.originais().getFirst().getFileName().toString(),
                        "  [Pulado] " + par.aviso(), AnsiCores.YELLOW);
                } else {
                    corrigirArquivo(par.originais().getFirst(), par.traduzida(), pastaTraduzida, copias, llmHabilitado,
                        eventos, placar);
                }
            }
            RodadaAtual.arquivo(null);
        } catch (IOException e) {
            log.error("Falha ao percorrer as pastas {} e {}", pastaOriginal, pastaTraduzida, e);
            String msg = e.getMessage() + ". Nenhuma legenda foi alterada.";
            placar.erros.add(msg);
            out(eventos, "ERROR", null, "  [Erro] " + msg, AnsiCores.RED);
        }

        ResultadoCorrecaoLegendas resultado = registrarTelemetria(pastaOriginal, pastaTraduzida, inicio, llmHabilitado,
            contextoAtivo, placar.resultado(), eventos);
        placar.resumo(pastaOriginal).forEach(linha -> out(eventos, linha.nivel(), null, linha.texto(), linha.cor()));
        return resultado;
    }

    /**
     * Define o contexto ativo (lore/system prompt) usado pelo LlmPort quando
     * a correção via LLM está habilitada. Sem contextoId, a correção permanece
     * 100% estrutural/regex (sem chamadas ao LLM).
     */
    private boolean aplicarContextoLlm(String contextoId) {
        if (contextoId == null || contextoId.isBlank()) {
            return false;
        }
        if (!gerenciadorContexto.existeContexto(contextoId)) {
            System.out.println(AnsiCores.YELLOW + "Contexto desconhecido \"" + contextoId
                + "\" — cura seguirá apenas estrutural (sem LLM)." + AnsiCores.RESET);
            return false;
        }
        gerenciadorContexto.definirContextoAtivo(contextoId);
        return true;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: corrige uma legenda traduzida pela original dela: devolve a marcação
     * perdida, restaura a letra japonesa que a tradução estragou e, com obra escolhida, refaz a fala que
     * não passa na validação.
     *
     * <p>INVARIANTES DO DOMÍNIO: a original nunca é gravada; contagem de eventos diferente não é
     * corrigida por posição; fala vazia, letra traduzida pela Tradução de Karaokê e letra que o dicionário
     * não pôde verificar ficam como estão; a traduzida só é regravada quando muda, e só depois de guardada
     * a cópia de como ela estava.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança; o problema sai na tela, a legenda entra no placar
     * como pulada ou com erro e fica como estava.
     */
    private void corrigirArquivo(
        Path arqOriginal,
        Path arqTraduzido,
        Path pastaTraduzida,
        CopiaDaLegenda copias,
        boolean llmHabilitado,
        List<LogEventoCorrecaoLegendas> eventos,
        PlacarDaCorrecao placar
    ) {
        String nomeOriginal = arqOriginal.getFileName().toString();
        // O nome separa a original da traduzida, mas um link com nome de traduzida leva ao arquivo da
        // original, que nunca é gravada.
        if (mesmoArquivo(arqTraduzido, arqOriginal)) {
            placar.puladas++;
            out(eventos, "WARN", nomeOriginal, "Par recusado: o arquivo traduzido encontrado e' a propria "
                + "original (" + nomeOriginal + "). A original nunca e' gravada.", AnsiCores.YELLOW);
            return;
        }

        try {
            DocumentoLegenda docOriginal = leitor.ler(arqOriginal);
            DocumentoLegenda docTraduzido = leitor.ler(arqTraduzido);

            if (docOriginal.eventos().size() != docTraduzido.eventos().size()) {
                // As legendas não estão alinhadas 1:1 (ex.: original foi re-extraído
                // depois da tradução). Tentar curar por posição aqui arrisca cortar
                // ou embaralhar falas sem nenhum aviso — mais seguro recusar e avisar
                // do que gravar um arquivo truncado.
                String msg = arqTraduzido.getFileName() + ": contagem de eventos não corresponde ("
                    + docOriginal.eventos().size() + " no original vs " + docTraduzido.eventos().size()
                    + " na tradução) — arquivo pulado, nenhuma alteração feita.";
                log.warn(msg);
                out(eventos, "WARN", arqTraduzido.getFileName().toString(), "[Pulado] " + msg, AnsiCores.YELLOW);
                placar.puladas++;
                return;
            }

            boolean houveModificacao = false;
            int linhasCuradas = 0;
            int linhasCorrigidasLlm = 0;
            int letrasMantidas = 0;
            int letrasNaoVerificadas = 0;
            Map<Letra, Destino> letras = letraTraduzida.julgar(letrasDoPar(docOriginal, docTraduzido));
            List<EventoLegenda> novosEventos = new ArrayList<>(docTraduzido.eventos().size());
            Map<String, String> cacheCorrecaoMasc = new HashMap<>();

            for (int i = 0; i < docOriginal.eventos().size(); i++) {
                EventoLegenda evtOriginal = docOriginal.eventos().get(i);
                EventoLegenda evtTraduzido = docTraduzido.eventos().get(i);

                if (evtOriginal.isDialogo() && evtTraduzido.isDialogo()
                    && evtOriginal.temTexto() && evtTraduzido.temTexto()) {
                    String textoOriginal = evtOriginal.texto();
                    String textoPtBrAntigo = evtTraduzido.texto();

                    if (!textoOriginal.isBlank() && textoPtBrAntigo.isBlank()) {
                        // Original tem fala real, mas a traducao chegou vazia (falha
                        // silenciosa de um passo anterior do pipeline). Gravar aqui so
                        // o prefixo de tags da original criaria uma legenda "corrigida"
                        // sem nenhum texto — reportar como pendente em vez de mascarar.
                        placar.falasSemTraducao++;
                        novosEventos.add(evtTraduzido);
                        out(eventos, "WARN", arqTraduzido.getFileName().toString(),
                            "Fala " + (i + 1) + " sem traducao (vazia) — original possui texto; nao corrigido, revisao manual necessaria.",
                            AnsiCores.YELLOW);
                        continue;
                    }

                    String textoCurado = sanitizador.curarTags(textoOriginal, textoPtBrAntigo,
                        ehMusica(evtOriginal.estilo(), textoOriginal));
                    boolean corrigidoPorLlm = false;

                    // Karaokê protegido (japonês/romaji): a referência original é
                    // imutável. Se a tradução alterou a linha (ex.: 86 T1, romaji
                    // com tags leves "traduzido" pelo LLM), restaura a original.
                    // A letra que a Tradução de Karaokê traduziu não é dano, e fica.
                    Destino letra = letras.get(new Letra(evtOriginal.estilo(), textoOriginal, textoPtBrAntigo));
                    if (letra == Destino.TRADUZIDA) {
                        letrasMantidas++;
                    } else if (letra == Destino.NAO_VERIFICADA) {
                        letrasNaoVerificadas++;
                    } else if (letra == Destino.ESTRAGADA) {
                        textoCurado = textoOriginal;
                        out(eventos, "INFO", arqTraduzido.getFileName().toString(),
                            "Fala " + (i + 1) + ": karaokê japonês/romaji restaurado da legenda original.",
                            AnsiCores.CYAN);
                    }

                    // A cura estrutural só restaura o prefixo; timing de karaokê
                    // (\k por sílaba) perdido no meio da linha não tem restauração
                    // automática — sinaliza para revisão manual no Aegisub.
                    int karaokeOriginal = sanitizador.contarTagsKaraoke(textoOriginal);
                    int karaokeTraduzido = sanitizador.contarTagsKaraoke(textoCurado);
                    if (karaokeOriginal > 0 && karaokeTraduzido < karaokeOriginal) {
                        out(eventos, "WARN", arqTraduzido.getFileName().toString(),
                            "Fala " + (i + 1) + ": original tem " + karaokeOriginal
                                + " tag(s) de karaoke (\\k), traducao tem " + karaokeTraduzido
                                + " — timing por silaba possivelmente perdido; revise manualmente.",
                            AnsiCores.YELLOW);
                    }

                    if (llmHabilitado) {
                        MascaradorTags.Mascarado mascOriginal = mascarador.mascarar(textoOriginal);
                        String textoMascOriginal = mascOriginal.texto();

                        if (deveIgnorarCuraLlm(evtOriginal, textoOriginal)) {
                            // Letreiros e karaokê pulam a correção estrutural/semântica da LLM
                        } else if (cacheCorrecaoMasc.containsKey(textoMascOriginal)) {
                            String respostaMascCorrigida = cacheCorrecaoMasc.get(textoMascOriginal);
                            if (!respostaMascCorrigida.equals(textoMascOriginal)) {
                                try {
                                    String textoCorrigidoCache = mascarador.desmascarar(respostaMascCorrigida, mascOriginal.tags());
                                    textoCurado = sanitizador.curarTags(textoOriginal, textoCorrigidoCache);
                                    corrigidoPorLlm = true;
                                    out(eventos, "INFO", arqTraduzido.getFileName().toString(),
                                        "Fala " + (i + 1) + " corrigida via LLM (Reutilizando cache local).", AnsiCores.MAGENTA);
                                } catch (AlucinacaoDetectadaException e) {
                                    out(eventos, "WARN", arqTraduzido.getFileName().toString(),
                                        "Fala " + (i + 1) + ": cache local ignorado por marcadores de tags incompatíveis.",
                                        AnsiCores.YELLOW);
                                }
                            }
                        } else {
                            Optional<String> corrigidoLlm = corretorLlm.corrigirSeNecessario(textoOriginal, textoCurado);
                            if (corrigidoLlm.isPresent()) {
                                // Passagem estrutural final: garante que a retradução do LLM
                                // não perdeu/alucinou as tags de formatação do original.
                                textoCurado = sanitizador.curarTags(textoOriginal, corrigidoLlm.get());
                                corrigidoPorLlm = true;
                                out(eventos, "INFO", arqTraduzido.getFileName().toString(),
                                    "Fala " + (i + 1) + " corrigida via LLM apos validacao.", AnsiCores.MAGENTA);

                                MascaradorTags.Mascarado mascNova = mascarador.mascarar(corrigidoLlm.get());
                                cacheCorrecaoMasc.put(textoMascOriginal, mascNova.texto());
                            } else {
                                cacheCorrecaoMasc.put(textoMascOriginal, textoMascOriginal);
                            }
                        }
                    }

                    List<String> foraDaOriginal = sanitizador.textoForaDaOriginal(textoCurado, textoOriginal);
                    if (!foraDaOriginal.isEmpty()) {
                        out(eventos, "WARN", arqTraduzido.getFileName().toString(),
                            "Fala " + (i + 1) + ": \"" + TextoEmUmaLinha.semControles(String.join(" ", foraDaOriginal))
                                + "\" está entre chaves, não aparece na tela e não existe na original. Se for parte da "
                                + "fala, tire as chaves na legenda.",
                            AnsiCores.YELLOW);
                    }

                    if (!textoPtBrAntigo.equals(textoCurado)) {
                        novosEventos.add(evtTraduzido.comTexto(textoCurado));
                        houveModificacao = true;
                        if (corrigidoPorLlm) {
                            linhasCorrigidasLlm++;
                        } else {
                            linhasCuradas++;
                        }
                    } else {
                        novosEventos.add(evtTraduzido);
                    }
                } else {
                    if (evtOriginal.isDialogo() && evtOriginal.temTexto() && !evtOriginal.texto().isBlank()
                        && (!evtTraduzido.isDialogo() || !evtTraduzido.temTexto())) {
                        // Original tem fala real na posicao i, mas o evento traduzido no
                        // mesmo indice nao e reconhecido como dialogo/texto (tipo de linha
                        // divergente). Contagem de eventos bateu, mas o alinhamento 1:1
                        // pode estar quebrado — melhor avisar do que corrigir as cegas.
                        out(eventos, "WARN", arqTraduzido.getFileName().toString(),
                            "Fala " + (i + 1) + ": estrutura do evento traduzido diverge da original (tipo/texto ausente) — mantido sem alteracao.",
                            AnsiCores.YELLOW);
                    }
                    novosEventos.add(evtTraduzido);
                }
            }

            if (letrasMantidas > 0) {
                out(eventos, "INFO", arqTraduzido.getFileName().toString(), "  " + arqTraduzido.getFileName() + ": "
                    + letrasMantidas + " letra(s) traduzida(s) pela Tradução de Karaokê (4.1) ficaram como estavam.", AnsiCores.DIM);
            }
            if (letrasNaoVerificadas > 0) {
                placar.letrasNaoVerificadas += letrasNaoVerificadas;
                out(eventos, "WARN", arqTraduzido.getFileName().toString(), "  " + arqTraduzido.getFileName()
                    + ": NÃO VERIFICADO: sem o dicionário de inglês, " + letrasNaoVerificadas + " letra(s) diferente(s) "
                    + "do original ficaram como estavam. Confira se o hunspell está instalado e rode de novo.", AnsiCores.YELLOW);
            }

            if (houveModificacao) {
                DocumentoLegenda documentoCurado = new DocumentoLegenda(
                    docTraduzido.cabecalho(),
                    novosEventos,
                    docTraduzido.quebraDeLinha(),
                    docTraduzido.comBom()
                );
                if (!guardarCopia(copias, arqTraduzido, pastaTraduzida, eventos, placar.erros)) {
                    return;
                }
                escritor.escrever(arqTraduzido, documentoCurado);
                placar.corrigidas++;
                placar.falasCorrigidas += linhasCuradas;
                placar.falasDoModelo += linhasCorrigidasLlm;
                out(eventos, "INFO", arqTraduzido.getFileName().toString(), "[Corrigido] "
                    + arqTraduzido.getFileName() + " (" + linhasCuradas + " tags restauradas, "
                    + linhasCorrigidasLlm + " corrigidas via LLM)", AnsiCores.GREEN);
            } else {
                placar.semAlteracao++;
                out(eventos, "INFO", arqTraduzido.getFileName().toString(), "[OK] "
                    + arqTraduzido.getFileName() + " (sem alteracao)", AnsiCores.DIM);
            }

        } catch (Exception e) {
            String msg = "Falha ao curar " + arqTraduzido.getFileName() + ": " + e.getMessage();
            log.error(msg, e);
            out(eventos, "ERROR", arqTraduzido.getFileName().toString(), "[Erro] " + msg, AnsiCores.RED);
            placar.erros.add(msg);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas das duas legendas lado a lado, para as letras serem julgadas de uma vez.
     *
     * <p>INVARIANTES DO DOMÍNIO: só linha com texto dos dois lados, na mesma posição; quem separa letra de fala
     * é quem julga.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem linha com texto, devolve lista vazia. Quem chama já conferiu que as
     * duas têm o mesmo número de eventos.
     */
    private static List<Letra> letrasDoPar(DocumentoLegenda original, DocumentoLegenda traduzida) {
        List<Letra> letras = new ArrayList<>();
        for (int i = 0; i < original.eventos().size(); i++) {
            EventoLegenda en = original.eventos().get(i);
            EventoLegenda pt = traduzida.eventos().get(i);
            if (en.isDialogo() && pt.isDialogo() && en.temTexto() && pt.temTexto()) {
                letras.add(new Letra(en.estilo(), en.texto(), pt.texto()));
            }
        }
        return letras;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se dois caminhos apontam para o MESMO arquivo, para que a legenda
     * original — referência imutável — nunca seja tomada como o arquivo traduzido a gravar.
     *
     * <p>INVARIANTES DO DOMÍNIO: usa a identidade do sistema de arquivos ({@code isSameFile}),
     * que resolve maiúsculas no Windows, links e caminhos relativos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se a identidade não puder ser lida, compara os caminhos
     * absolutos normalizados sem diferenciar maiúsculas — e na dúvida trata como o mesmo arquivo
     * só quando o caminho coincide, nunca por semelhança de nome.
     */
    private static boolean mesmoArquivo(Path a, Path b) {
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return a.toAbsolutePath().normalize().toString()
                .equalsIgnoreCase(b.toAbsolutePath().normalize().toString());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda a legenda como está antes de a tela gravar por cima, e mostra onde.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code true} só com a cópia feita e conferida; o caminho sai inteiro,
     * numa linha só dele, para poder ser copiado da tela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code false}, diz o motivo na tela e conta o arquivo
     * como erro; quem chama não grava a legenda.
     */
    private boolean guardarCopia(CopiaDaLegenda copias, Path arqTraduzido, Path pastaTraduzida,
                                 List<LogEventoCorrecaoLegendas> eventos, List<String> erros) {
        String nome = arqTraduzido.getFileName().toString();
        try {
            out(eventos, "INFO", nome, "  Cópia anterior: " + copias.guardar(arqTraduzido, pastaTraduzida), AnsiCores.DIM);
            return true;
        } catch (IOException e) {
            String msg = nome + ": a cópia de segurança não pôde ser feita (" + e.getMessage()
                + "). A legenda não foi gravada.";
            erros.add(msg);
            out(eventos, "ERROR", nome, "  [Erro] " + msg, AnsiCores.RED);
            return false;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a linha é letra de música, onde a marca a mais foi posta pela
     * Tradução de Karaokê e não inventada pelo modelo.
     *
     * <p>INVARIANTES DO DOMÍNIO: só o estilo declarado ou a marca de tempo por sílaba contam; placa
     * com efeito não é música.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem estilo e sem marca de tempo, não é música.
     */
    private boolean ehMusica(String estilo, String textoOriginal) {
        return politicaEstiloMusical.estiloIgnorado(estilo) || detectorKaraoke.temTagKaraoke(textoOriginal);
    }

    private boolean deveIgnorarCuraLlm(EventoLegenda evento, String texto) {
        if (detectorKaraoke.devePreservarKaraokeOriginal(evento.estilo(), texto)) {
            return true;
        }
        // REGRA DE ESCOPO (Paulo, 2026-07-25, ver traducao.SeletorEventosTraduziveis): estilo
        // musical é veto ABSOLUTO. Música e karaokê — inclusive em inglês — são da fatia
        // traducaoKaraoke. A exceção "&& !eKaraokeOuMusicaTraduzivel(...)" que existia aqui
        // readmitia letra em inglês; medida em 2026-07-28 na revisão do Zeta, ela respondeu por
        // 1.008 dos 1.027 eventos alterados (98,1%), contra 19 falas de diálogo.
        if (evento.estilo() != null && politicaEstiloMusical.estiloIgnorado(evento.estilo())) {
            return true;
        }
        if (detectorKaraoke.eEfeitoKaraoke(texto)
            && !detectorKaraoke.eKaraokeOuMusicaTraduzivel(evento.estilo(), texto)) {
            return true;
        }
        if (protecaoAss.deveIgnorarIntervencaoIa(evento.estilo(), texto)) {
            return true;
        }
        String estilo = evento.estilo() != null ? evento.estilo().toLowerCase() : "";
        if (estilo.contains("sign")) {
            return true;
        }
        return false;
    }

    private ResultadoCorrecaoLegendas registrarTelemetria(
        Path pastaOriginal,
        Path pastaTraduzida,
        Instant inicio,
        boolean llmHabilitado,
        String contexto,
        ResultadoCorrecaoLegendas resultado,
        List<LogEventoCorrecaoLegendas> eventos
    ) {
        long tempoTotalMs = Duration.between(inicio, Instant.now()).toMillis();
        // Unidade única: FALAS. Antes somava curados (arquivos) com corrigidosLlm
        // (falas), o que distorcia a taxa de sucesso exibida no painel.
        int itensDetectados = resultado.falasCuradas() + resultado.corrigidosLlm() + resultado.traducaoAusente();
        int itensCorrigidos = resultado.falasCuradas() + resultado.corrigidosLlm();
        // O carimbo de tempo nasce AQUI e vai inteiro para os dois destinos -- o JSON do modulo
        // e o painel. Regera-lo no adaptador faria os dois divergirem por milissegundos.
        ResumoOperacaoCorrecaoLegendas operacao = new ResumoOperacaoCorrecaoLegendas(
            TIPO_OPERACAO,
            "Original: " + pastaOriginal + " | Traduzida: " + pastaTraduzida,
            tempoTotalMs,
            resultado.totalArquivosAnalisados(),
            itensDetectados,
            itensCorrigidos,
            java.time.Instant.now().toString()
        );

        String relatorioJson = null;
        try {
            CorrecaoLegendasRelatorioJson relatorio = new CorrecaoLegendasRelatorioJson(
                operacao,
                pastaOriginal.toString(),
                pastaTraduzida.toString(),
                llmHabilitado,
                contexto,
                resultado,
                List.copyOf(eventos)
            );
            relatorioJson = relatorioPersistido.salvarRelatorioJson(
                telemetria.pastaDeRelatorios(pastaTraduzida), relatorio).toString();
            out(eventos, "INFO", null, "Relatorio JSON salvo em: " + relatorioJson, AnsiCores.CYAN);
        } catch (Exception e) {
            log.warn("Falha ao salvar relatorio JSON de correcao de legendas: {}", e.getMessage());
        }

        telemetria.registrarEsalvar(operacao, pastaTraduzida);
        return new ResultadoCorrecaoLegendas(
            resultado.curados(),
            resultado.falasCuradas(),
            resultado.corrigidosLlm(),
            resultado.semAlteracao(),
            resultado.pulados(),
            resultado.traducaoAusente(),
            resultado.totalErros(),
            resultado.erros(),
            relatorioJson
        );
    }

    // O console web carimba a hora local no navegador; a linha sai sem prefixo
    // de relógio. O instante UTC preciso segue registrado no campo próprio de
    // cada LogEventoCorrecaoLegendas persistido.
    private void out(
        List<LogEventoCorrecaoLegendas> eventos,
        String nivel,
        String arquivo,
        String mensagem,
        String cor
    ) {
        System.out.println(cor + mensagem + AnsiCores.RESET);
        eventos.add(new LogEventoCorrecaoLegendas(Instant.now().toString(), nivel, arquivo, mensagem));
        if ("ERROR".equals(nivel)) {
            log.error(mensagem);
        } else if ("WARN".equals(nivel)) {
            log.warn(mensagem);
        } else {
            log.info(mensagem);
        }
    }
}

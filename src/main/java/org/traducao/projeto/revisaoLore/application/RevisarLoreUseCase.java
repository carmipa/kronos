package org.traducao.projeto.revisaoLore.application;

import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.lore.domain.PromptRevisaoLore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.FalasRevisadas;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.revisaoLore.domain.LogEventoRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.RevisaoLoreRelatorioJson;
import org.traducao.projeto.revisaoLore.domain.EntradaAuditoriaRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.RespostaRevisorLore;
import org.traducao.projeto.revisaoLore.domain.RespostaRevisorLore.Falta;
import org.traducao.projeto.revisaoLore.domain.ResultadoDeteccaoLore;
import org.traducao.projeto.revisaoLore.domain.ResultadoRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.StatusRevisaoLore;
import org.traducao.projeto.revisaoLore.domain.exceptions.RevisaoLoreException;
import org.traducao.projeto.revisaoLore.infrastructure.RevisaoLoreAuditoriaCache;
import org.traducao.projeto.revisaoLore.infrastructure.RevisaoLoreLogPersistencia;
import org.traducao.projeto.telemetria.OperacaoTelemetria;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.telemetria.TelemetriaService;
import org.traducao.projeto.qualidadeTraducao.application.DetectorTraducaoIdenticaService;
import org.traducao.projeto.qualidadeTraducao.application.ProtecaoLegendaAssService;
import org.traducao.projeto.qualidadeTraducao.application.ValidadorTraducaoService;
import org.traducao.projeto.revisaoLore.domain.StatusRevisaoLoreLlm;
import org.traducao.projeto.revisaoLore.domain.ports.RevisorLoreLlmPort;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.qualidadeTraducao.application.MascaradorTags;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: revisa terminologia canônica de uma obra comparando
 * legendas EN/PT-BR, preservando estrutura ASS e produzindo auditoria,
 * telemetria, backup e status operacional verdadeiro.
 *
 * <p>INVARIANTES DO DOMÍNIO: pares precisam estar estruturalmente alinhados;
 * somente propostas estruturalmente válidas e semanticamente livres dos
 * indícios originais de lore podem ser gravadas; toda sobrescrita tem backup.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: falhas de entrada interrompem a operação;
 * falhas isoladas por arquivo preservam o original, entram no relatório e
 * resultam em status com pendências.
 */
@Service
public class RevisarLoreUseCase {

    private static final Logger log = LoggerFactory.getLogger(RevisarLoreUseCase.class);
    private static final DateTimeFormatter UTC_FORMATTER = DateTimeFormatter.ISO_INSTANT;
    private static final DateTimeFormatter TS_BACKUP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");
    private static final int TAMANHO_TRECHO_LOG = 120;
    // Tolerância de tempo (ms) ao verificar se EN[i] e PT[i] são a MESMA fala.
    // Traduções fiéis mantêm o tempo idêntico; fontes externas podem ter jitter
    // de arredondamento. 500ms tolera jitter sem deixar passar reordenação real
    // (que desloca os tempos em segundos).
    private static final long ALINHAMENTO_TOLERANCIA_MS = 500;
    private static final Pattern PADRAO_TEMPO_ASS = Pattern.compile("(\\d+):(\\d{2}):(\\d{2})[.,](\\d{2})");
    private static final Pattern PADRAO_TAG_ASS = Pattern.compile("\\{[^}]*}");
    private static final Pattern PADRAO_INVISIVEIS = Pattern.compile("[\\u200B\\u200C\\u200D\\uFEFF]");

    private final LeitorLegendaAss leitor;
    private final EscritorLegendaAss escritor;
    private final MascaradorTags mascarador;
    private final DetectorTermosLoreService detector;
    private final ValidadorTraducaoService validador;
    private final RevisorLoreLlmPort revisorLoreLlm;
    private final GerenciadorPromptRevisaoLore gerenciadorPromptRevisaoLore;
    private final TelemetriaService telemetriaService;
    private final RevisaoLoreLogPersistencia logPersistencia;
    private final RevisaoLoreAuditoriaCache auditoriaCache;
    private final AlcanceRevisaoLore alcance;
    private final ProtecaoLegendaAssService protecaoAss;
    private final CorretorLoreDeterministico corretorLore;
    // Peer `lore`, dono da IDENTIDADE de obra: decide se a pasta apontada e da obra cujo contexto
    // foi selecionado. A 3.2 SOBRESCREVE o .ass; sem esta guarda, escolher a obra errada no menu
    // grava a lore errada por cima da legenda. A traducao ja protege o cache assim.
    private final org.traducao.projeto.lore.infrastructure.GerenciadorContexto gerenciadorContexto;
    private final org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto validadorObraContexto;
    private final LeitorRevisadasDaObra leitorRevisadas;

    /**
     * Estado de UMA execução de revisão (log de eventos + relógio da sessão).
     * Vive num objeto local, nunca em campos do bean: este use case é um
     * singleton e campos de instância seriam compartilhados — e corrompidos —
     * entre execuções.
     */
    /**
     * De quanto em quanto tempo o progresso reaparece no console quando não há nada a relatar.
     *
     * <p>São 20s contra os 90s que o {@code pode-compilar.ps1} usa como limite de ociosidade —
     * folga de 4,5x. Mas o batimento só sai ENTRE falas, nunca durante a chamada bloqueante ao
     * LLM: o pior caso de silêncio é o bloqueio de UMA fala, que é
     * {@code read-timeout × MAX_TENTATIVAS + pausa}. Por isso o {@code read-timeout} da
     * {@code revisao-lore.llm} é 30s (não os 180s do tradutor de lotes): 2×30+2 = 62s < 90s.
     * A relação é congelada por {@code ConsoleDaRevisaoLoreNaoCegaOPortaoTest} — foi ela que
     * derivou quando o timeout ficou em 180s (até 362s de silêncio) sem ninguém perceber.
     */
    private static final long INTERVALO_BATIMENTO_MS = 20_000L;

    private static final class SessaoRevisao {
        final List<LogEventoRevisaoLore> eventos = new ArrayList<>();
        final long inicioMs = System.currentTimeMillis();
        /** Sem modelo carregado no começo, a sessão inteira trabalha só com a tabela da obra. */
        boolean semModelo;

        /**
         * Instante da última linha escrita. Existe por causa de um ACOPLAMENTO que não é óbvio:
         * {@link #out} escreve no console E no log de execução, e o {@code pode-compilar.ps1} usa
         * esse log para saber se há job vivo. Enquanto a tela imprimia uma linha por fala, o
         * portão nunca via silêncio. Agregando por arquivo, um arquivo grande passaria minutos
         * mudo e o portão liberaria a compilação sobre um job em andamento — que é exatamente o
         * acidente do episódio Stink Bomb, em 14/08/2026.
         */
        long ultimaSaidaMs = System.currentTimeMillis();

        // O console web carimba a hora local no navegador, então a linha vai
        // para System.out sem prefixo de relógio. O prefixo UTC + tempo
        // decorrido permanece no log do servidor e nos eventos persistidos.
        void out(String msg) {
            String limpo = removerAnsi(msg);
            String prefixo = prefixoLog();
            String limpoComPrefixo = prefixo + " " + limpo;
            System.out.println(msg);
            log.info(limpoComPrefixo);
            ultimaSaidaMs = System.currentTimeMillis();
            eventos.add(new LogEventoRevisaoLore(
                Instant.now().toString(),
                inferirNivel(limpoComPrefixo),
                limpoComPrefixo
            ));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: diz se a sessão está calada há tempo demais — para o batimento
         * de progresso sair ANTES de o portão de compilação interpretar o silêncio como "job
         * terminado".
         *
         * <p>INVARIANTES DO DOMÍNIO: o intervalo é uma FRAÇÃO do limite do portão (90s), com
         * folga para o pior caso — uma chamada ao LLM com retentativa. Qualquer linha escrita,
         * de qualquer origem, reinicia a contagem: o batimento só aparece no silêncio de verdade.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: relógio para trás devolve {@code false} e o
         * batimento simplesmente não sai naquele instante — o próximo o cobre.
         */
        boolean caladaHaMuito() {
            return System.currentTimeMillis() - ultimaSaidaMs >= INTERVALO_BATIMENTO_MS;
        }

        private String prefixoLog() {
            long decorridoMs = Math.max(0, System.currentTimeMillis() - inicioMs);
            return "[UTC " + UTC_FORMATTER.format(Instant.now()) + " | +" + formatarDuracaoDetalhada(decorridoMs) + "]";
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reúne os componentes que detectam, revisam,
     * validam, persistem e auditam correções de lore.
     * <p>INVARIANTES DO DOMÍNIO: leitores, validadores, contexto e persistências
     * são obrigatórios e permanecem imutáveis durante a execução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a injeção interrompe a inicialização
     * quando alguma dependência obrigatória não está disponível.
     */
    public RevisarLoreUseCase(
        LeitorLegendaAss leitor,
        EscritorLegendaAss escritor,
        MascaradorTags mascarador,
        DetectorTermosLoreService detector,
        ValidadorTraducaoService validador,
        RevisorLoreLlmPort revisorLoreLlm,
        GerenciadorPromptRevisaoLore gerenciadorPromptRevisaoLore,
        TelemetriaService telemetriaService,
        RevisaoLoreLogPersistencia logPersistencia,
        RevisaoLoreAuditoriaCache auditoriaCache,
        AlcanceRevisaoLore alcance,
        ProtecaoLegendaAssService protecaoAss,
        CorretorLoreDeterministico corretorLore,
        org.traducao.projeto.lore.infrastructure.GerenciadorContexto gerenciadorContexto,
        org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto validadorObraContexto,
        LeitorRevisadasDaObra leitorRevisadas
    ) {
        this.leitor = leitor;
        this.escritor = escritor;
        this.mascarador = mascarador;
        this.detector = detector;
        this.validador = validador;
        this.revisorLoreLlm = revisorLoreLlm;
        this.gerenciadorPromptRevisaoLore = gerenciadorPromptRevisaoLore;
        this.telemetriaService = telemetriaService;
        this.logPersistencia = logPersistencia;
        this.auditoriaCache = auditoriaCache;
        this.alcance = alcance;
        this.protecaoAss = protecaoAss;
        this.corretorLore = corretorLore;
        this.gerenciadorContexto = gerenciadorContexto;
        this.validadorObraContexto = validadorObraContexto;
        this.leitorRevisadas = leitorRevisadas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: executa uma sessão completa de revisão de lore e
     * devolve o desfecho real com contadores e caminho do dataset detalhado.
     * <p>INVARIANTES DO DOMÍNIO: contexto válido e pastas existentes são
     * exigidos; a sessão não compartilha estado mutável com outra execução; a
     * fala que uma pessoa revisou no cache da obra fica como está.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem modelo carregado, trabalha só com a
     * tabela da obra, e a fala que iria a ele fica pendente; entrada inválida lança
     * {@link RevisaoLoreException}, e cache que pode ser desta obra e não abre
     * também, antes de qualquer legenda mudar; falhas por arquivo viram pendências.
     */
    public ResultadoRevisaoLore executar(
        Path pastaOriginal,
        Path pastaTraduzida,
        String contextoId,
        boolean revisarTodasFalas
    ) {
        SessaoRevisao sessao = new SessaoRevisao();

        validarEntrada(pastaOriginal, pastaTraduzida, contextoId);

        // GUARDA OBRA×CONTEXTO: a 3.2 SOBRESCREVE o .ass; escolher a obra errada no menu grava a
        // lore errada por cima da legenda. A decisao mora no peer `lore` (o mesmo que protege o
        // cache da traducao) e FALHA ABERTA (INDETERMINADO segue com aviso) — so bloqueia com PROVA
        // POSITIVA de divergencia/ambiguidade, entao false-bloqueio e improvavel.
        String obraDaPasta = obraDaPastaTraduzida(pastaTraduzida);
        java.util.Set<String> reconhecedores = gerenciadorContexto.idsQueReconhecem(obraDaPasta);
        Optional<String> bloqueioObra = avaliarBloqueioObraContexto(
            validadorObraContexto, pastaTraduzida.toString(), obraDaPasta, contextoId, reconhecedores);
        if (bloqueioObra.isPresent()) {
            throw new RevisaoLoreException(bloqueioObra.get());
        }
        avisoObraNaoVerificada(validadorObraContexto, obraDaPasta, contextoId, reconhecedores)
            .ifPresent(msg -> sessao.out(AnsiCores.YELLOW + "  [Aviso] " + msg + AnsiCores.RESET));

        StatusRevisaoLoreLlm status = revisorLoreLlm.verificarDisponibilidade();
        sessao.semModelo = !status.modeloCarregado();
        LeitorRevisadasDaObra.Leitura revisadas = leitorRevisadas.ler(contextoId);

        String nomePromptRevisao = gerenciadorPromptRevisaoLore.obterNome(contextoId);
        String promptSistemaRevisaoLore = gerenciadorPromptRevisaoLore.obterPromptSistema(contextoId);
        String loreCanonica = PromptRevisaoLore.extrairLoreCanonica(promptSistemaRevisaoLore);
        // As traducoes PT-BR que a OBRA declara como aceitas. Sem elas o detector acusa traducao
        // correta: no 86, "Federacy"->"Federacao" e "Reaper"->"Ceifador" respondiam por dezenas
        // de pendencias que nao eram defeito. Lido uma vez por sessao, nao por fala.
        Map<String, java.util.List<String>> equivalenciasDaObra =
            gerenciadorPromptRevisaoLore.obterPrompt(contextoId).equivalenciasAceitas();
        // Os NOMES que a obra declara — a MESMA lista curada que a traducao usa. Ate 18/08/2026 a
        // revisao decidia "isto e nome de lore?" por um roster de 94 termos no codigo Java, que
        // nao continha 9 dos 11 protagonistas medidos: Uraki, Kamille, Inori, Banagher. O efeito
        // pratico era que acrescentar nome no lore.yaml nao fazia a tela reconhece-lo — mexer no
        // catalogo nao rendia porque a tela lia outra lista. Tambem uma vez por sessao.
        java.util.Set<String> nomesDaObra =
            gerenciadorPromptRevisaoLore.obterPrompt(contextoId).termosProtegidos();
        DetectorTraducaoIdenticaService falaIgual =
            new DetectorTraducaoIdenticaService(new LoreDaObraRevisada(nomesDaObra, loreCanonica));

        sessao.out(AnsiCores.CYAN + "\n=== Revisao de Lore (nomes, locais e terminologia) ===" + AnsiCores.RESET);
        sessao.out("Inicio UTC: " + UTC_FORMATTER.format(Instant.now()));
        sessao.out("Pasta original (EN): " + pastaOriginal.toAbsolutePath());
        sessao.out("Pasta traduzida (PT-BR): " + pastaTraduzida.toAbsolutePath());
        sessao.out("Prompt de revisao de lore ativo: " + nomePromptRevisao + " (" + contextoId + ")");
        // O modo deixou de ser escolha do operador em 17/08/2026 ("nada de checkbox, o sistema
        // que determina isso"). A flag sobrevive apenas como ROTULO no relatorio e na auditoria,
        // para nao invalidar dataset antigo; ela nao decide mais nada no laco.
        sessao.out("Modo: corretor deterministico em TODA fala no alcance"
            + (sessao.semModelo ? "" : "; LLM (ultimo recurso) so nas sinalizadas pela heuristica de lore"));
        if (sessao.semModelo) {
            sessao.out(AnsiCores.YELLOW + "  [Aviso] Sem modelo carregado: esta revisão trabalha só com a tabela de nomes "
                + "da obra. A fala que a tabela não resolver fica como está, pendente; para conferi-la, carregue um "
                + "modelo no LM Studio e rode de novo. " + TextoEmUmaLinha.semControles(status.mensagem())
                + AnsiCores.RESET);
        }
        sessao.out("Falas que você revisou no cache desta obra: " + revisadas.falas().quantidade()
            + " (caches lidos: " + revisadas.caches() + "). Nenhuma delas é trocada.");
        if (revisadas.caches() > 0 && revisadas.falas().quantidade() == 0) {
            sessao.out(AnsiCores.YELLOW + "  [Aviso] Nenhuma fala desta obra está marcada como revisada por você. "
                + "Se você já corrigiu esta obra à mão, registre as revisões antes de continuar "
                + "(página Solução de problemas)." + AnsiCores.RESET);
        }
        revisadas.avisos().forEach(aviso ->
            sessao.out(AnsiCores.YELLOW + "  [Aviso] " + aviso + AnsiCores.RESET));

        int[] arquivosAnalisados = {0};
        int[] arquivosAlterados = {0};
        int[] falasAuditadas = {0};
        int[] falasSinalizadas = {0};
        int[] falasCorrigidas = {0};
        int[] falasCorrigidasEmParte = {0};
        int[] falasSemAlteracao = {0};
        Map<Falta, Integer> faltasDoModelo = new EnumMap<>(Falta.class);
        int[] falasDescartadas = {0};
        int[] falasEncaminhadasOpcao6 = {0};
        int[] falasIguaisAoIngles = {0};
        int[] falasMantidas = {0};
        boolean[] cancelado = {false};
        boolean semArquivos = false;
        List<String> erros = new ArrayList<>();

        // Toda sobrescrita cria backup (como as opções 5/6): uma correção
        // semanticamente errada nunca destrói a legenda anterior sem cópia.
        Path pastaBackup = DiretorioBaseKronos.resolver("backups", "revisao-lore",
            "revisao_" + LocalDateTime.now().format(TS_BACKUP)).toAbsolutePath().normalize();

        try (Stream<Path> stream = Files.walk(pastaOriginal)) {
            List<Path> originais = stream
                .filter(Files::isRegularFile)
                .filter(p -> p.toString().toLowerCase().endsWith(".ass"))
                .toList();

            sessao.out("Arquivos .ass encontrados na pasta original: " + originais.size());
            if (originais.isEmpty()) {
                semArquivos = true;
                String msg = "Nenhum arquivo .ass encontrado na pasta original; revisao de lore sem trabalho real.";
                erros.add(msg);
                sessao.out(AnsiCores.YELLOW + "  [Aviso] " + msg + AnsiCores.RESET);
            }

            int totalFalasGlobais = contarDialogosAuditaveisNoLote(originais, pastaOriginal, pastaTraduzida);
            sessao.out("Falas auditaveis no lote: " + totalFalasGlobais);

            for (int indiceArquivo = 0; indiceArquivo < originais.size(); indiceArquivo++) {
                Path arqOriginal = originais.get(indiceArquivo);
                RodadaAtual.arquivo(arqOriginal);
                processarArquivo(
                    sessao, arqOriginal, pastaOriginal, pastaTraduzida, contextoId, nomePromptRevisao,
                    revisarTodasFalas, promptSistemaRevisaoLore, loreCanonica, equivalenciasDaObra, nomesDaObra, falaIgual,
                    pastaBackup,
                    indiceArquivo + 1, originais.size(), totalFalasGlobais,
                    arquivosAnalisados, arquivosAlterados, falasAuditadas, falasSinalizadas,
                    falasCorrigidas, falasCorrigidasEmParte, falasSemAlteracao, faltasDoModelo, falasDescartadas,
                    falasEncaminhadasOpcao6, falasIguaisAoIngles, revisadas.falas(), falasMantidas, cancelado, erros
                );
            }
            RodadaAtual.arquivo(null);
        } catch (IOException e) {
            throw new RevisaoLoreException("Falha ao percorrer pasta original: " + pastaOriginal, e);
        }

        long duracaoMs = System.currentTimeMillis() - sessao.inicioMs;

        // Pendentes = falas sinalizadas cujo problema NÃO foi resolvido (LLM sem
        // resposta ou correção proposta barrada por trava). Ficam como estavam,
        // ainda merecendo revisão humana — distinto de "conforme" e "corrigida".
        // A fala que a tabela consertou e em que outro nome ainda falta conferir também é pendente.
        // falasEncaminhadasOpcao6 SAIU da conta em 17/08/2026 (item C): fala inteira em ingles e
        // falta de traducao, trabalho da 3.1. Contá-la aqui fazia a 3.2 fechar amarela por
        // pendencia que nunca foi dela.
        int falasSemResposta = faltasDoModelo.values().stream().mapToInt(Integer::intValue).sum();
        int falasPendentes = falasSemResposta + falasDescartadas[0] + falasCorrigidasEmParte[0];

        avisoDeFolhaNaoComparada(falasAuditadas[0], falasIguaisAoIngles[0]).ifPresent(erros::add);
        StatusRevisaoLore statusFinal = determinarStatus(semArquivos, cancelado[0], erros, falasPendentes);

        sessao.out("Arquivos analisados: " + arquivosAnalisados[0]);
        sessao.out("Arquivos alterados: " + arquivosAlterados[0]);
        sessao.out("Falas auditadas: " + falasAuditadas[0]);
        sessao.out("Falas sinalizadas (heuristica/LLM): " + falasSinalizadas[0]);
        sessao.out("Falas corrigidas: " + falasCorrigidas[0]);
        if (falasCorrigidasEmParte[0] > 0) {
            sessao.out("Falas corrigidas com nome ainda para conferir: " + falasCorrigidasEmParte[0]);
        }
        sessao.out("Falas ja conformes: " + falasSemAlteracao[0]);
        sessao.out(sessao.semModelo
            ? "Revisão sem modelo, só com a tabela da obra. Falas " + Falta.SEM_MODELO.resumo() + ": " + falasSemResposta
            : "Falas em que a resposta do modelo não pôde ser usada: " + falasSemResposta + porFalta(faltasDoModelo));
        sessao.out("Falas descartadas (travas): " + falasDescartadas[0]);
        sessao.out("Falas encaminhadas para a 3.1: " + falasEncaminhadasOpcao6[0]);
        sessao.out("Falas pendentes (ainda para conferir): " + falasPendentes);
        if (falasMantidas[0] > 0) {
            sessao.out(AnsiCores.CYAN + AutoriaDaFala.resumoDeMantidas(falasMantidas[0]) + AnsiCores.RESET);
        }
        sessao.out("Status: " + statusFinal.rotulo());

        if (statusFinal == StatusRevisaoLore.CONCLUIDO) {
            sessao.out(AnsiCores.GREEN + "\nRevisao de lore concluida com sucesso." + AnsiCores.RESET);
        } else if (statusFinal == StatusRevisaoLore.CONCLUIDO_COM_PENDENCIAS) {
            sessao.out(AnsiCores.YELLOW + "\nRevisao de lore concluida com " + falasPendentes
                + " fala(s) pendente(s) e " + erros.size() + " aviso(s)/erro(s)." + AnsiCores.RESET);
        } else {
            sessao.out(AnsiCores.YELLOW + "\nRevisao de lore finalizada com status: "
                + statusFinal.rotulo() + "." + AnsiCores.RESET);
        }
        if (!erros.isEmpty()) {
            for (String erro : erros) {
                sessao.out(AnsiCores.YELLOW + "  - " + erro + AnsiCores.RESET);
            }
        }

        String caminhoRelatorioJson = persistirRelatorioJson(
            sessao, contextoId, revisarTodasFalas, statusFinal,
            pastaOriginal, pastaTraduzida, duracaoMs,
            arquivosAnalisados[0], arquivosAlterados[0],
            falasAuditadas[0], falasSinalizadas[0], falasCorrigidas[0],
            falasSemAlteracao[0], falasSemResposta, falasDescartadas[0],
            falasEncaminhadasOpcao6[0],
            falasPendentes, erros
        );

        if (caminhoRelatorioJson != null) {
            sessao.out("Relatorio JSON (log + telemetria) salvo em: " + caminhoRelatorioJson);
        }

        return new ResultadoRevisaoLore(
            statusFinal,
            arquivosAnalisados[0],
            arquivosAlterados[0],
            falasAuditadas[0],
            falasSinalizadas[0],
            falasCorrigidas[0],
            falasSemAlteracao[0],
            falasSemResposta,
            falasDescartadas[0],
            falasEncaminhadasOpcao6[0],
            falasPendentes,
            erros.size(),
            erros,
            caminhoRelatorioJson
        );
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa, no resumo, o modelo que não respondeu do que respondeu mal.
     * <p>INVARIANTES DO DOMÍNIO: só entra a causa que aconteceu; a soma é o total da linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhuma falta, devolve texto vazio.
     */
    private static String porFalta(Map<Falta, Integer> faltas) {
        return faltas.isEmpty() ? "" : faltas.entrySet().stream()
            .map(f -> f.getKey().resumo() + ": " + f.getValue()).collect(Collectors.joining("; ", " (", ")"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz os contadores de uma execução no status final
     * exibido ao operador, para que o desfecho não seja mais um "[SUCESSO]"
     * incondicional.
     *
     * <p>INVARIANTES DO DOMÍNIO: retorna exatamente um status para retornos
     * normais do use case. {@link StatusRevisaoLore#FALHOU} nunca sai daqui — é
     * responsabilidade do controller ao capturar exceção propagada. Precedência:
     * sem arquivos &gt; cancelado &gt; pendências (erros ou falas pendentes) &gt;
     * concluído.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: método puro; não lança exceção.
     */
    static StatusRevisaoLore determinarStatus(
        boolean semArquivos, boolean cancelado, List<String> erros, int falasPendentes) {
        if (semArquivos) {
            return StatusRevisaoLore.SEM_ARQUIVOS;
        }
        if (cancelado) {
            return StatusRevisaoLore.CANCELADO;
        }
        if (!erros.isEmpty() || falasPendentes > 0) {
            return StatusRevisaoLore.CONCLUIDO_COM_PENDENCIAS;
        }
        return StatusRevisaoLore.CONCLUIDO;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede que a tela feche VERDE "CONCLUÍDO" quando a pasta apontada
     * está, na verdade, não traduzida — o operador leria verde e publicaria legenda em inglês.
     *
     * <h2>Dois níveis, com a decisão de 17/08/2026 preservada</h2>
     * As falas "encaminhadas à Opção 6" (PT idêntico ao EN = não traduzidas) saíram da conta de
     * pendências de propósito: falta de tradução é trabalho da 3.1, não da 3.2, e contá-las fazia a
     * tela fechar amarela por problema alheio. ALGUMAS falas não traduzidas continuam verde. Mas:
     * <ul>
     *   <li><b>100% idênticas</b> — a tela não comparou NADA ("nada a corrigir" e "não
     *       comparei nada" não podem dar o mesmo sinal): ou o par está errado, ou a 2ª pasta não é
     *       a tradução. É o defeito que a 3.1 pagou para eliminar (CONCLUIDO_SEM_REFERENCIA);</li>
     *   <li><b>maioria (mais da metade)</b> — a pasta está predominantemente NÃO traduzida. O
     *       limite é a MAIORIA matemática ({@code iguais*2 > auditadas}), não uma porcentagem
     *       inventada: mais falas em inglês do que a 3.2 conseguiu sequer auditar por
     *       lore significa "pasta errada / não pronta", e verde ali engana.</li>
     * </ul>
     *
     * <p>INVARIANTES DO DOMÍNIO: conta toda fala igual ao inglês, inclusive nome e termo da obra; sem
     * falas auditadas, sem veredito (não infla o sinal). A maioria em
     * inglês vai para a 2.1; a fala solta, avisada na linha dela, é da 3.1, que recusa retraduzir a
     * pasta inteira. O aviso entra em {@code erros}, o que torna o status CONCLUIDO_COM_PENDENCIAS
     * (amarelo) — a cor honesta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: método puro; devolve {@link Optional#empty()} quando não
     * há motivo de alerta.
     */
    static Optional<String> avisoDeFolhaNaoComparada(int falasAuditadas, int falasIguaisAoIngles) {
        if (falasAuditadas <= 0) {
            return Optional.empty();
        }
        if (falasIguaisAoIngles == falasAuditadas) {
            return Optional.of("CEGO: as " + falasAuditadas + " falas auditadas estavam IDENTICAS ao "
                + "original — nenhuma foi comparada de verdade. Confira se a 2a pasta e mesmo a "
                + "traducao PT-BR e se ela corresponde a 1a. Nada foi gravado.");
        }
        if (falasIguaisAoIngles * 2 > falasAuditadas) {
            return Optional.of("A MAIORIA das falas (" + falasIguaisAoIngles + " de "
                + falasAuditadas + ") esta IDENTICA ao original ingles — a pasta esta "
                + "predominantemente NAO TRADUZIDA. Rode a 2.1 (traduzir) antes da 3.2. "
                + "Verde na 3.2 significa 'lore conforme', nao 'tudo traduzido'.");
        }
        return Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: preserva a legenda PT-BR anterior antes de a revisão
     * de lore sobrescrever o arquivo, evitando perda por correção equivocada.
     *
     * <p>INVARIANTES DO DOMÍNIO: o backup fica dentro de {@code pastaBackup}
     * (validado contra path traversal) e a primeira cópia da sessão nunca é
     * substituída.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link RevisaoLoreException} e
     * bloqueia a escrita da nova legenda (o arquivo original permanece intacto).
     */
    static Path criarBackup(Path arquivo, Path pastaTraduzida, Path pastaBackup) {
        // Espelha a subpasta do PT dentro do backup. Se so o nome-base fosse usado, dois arquivos
        // de mesmo nome em subpastas diferentes teriam o MESMO backup, e o segundo nunca seria
        // salvo (Files.notExists = false) — perda silenciosa da versao anterior de um deles.
        Path relativo = arquivo.startsWith(pastaTraduzida)
            ? pastaTraduzida.relativize(arquivo)
            : arquivo.getFileName();
        Path backup = pastaBackup.resolve(relativo).normalize();
        if (!backup.startsWith(pastaBackup.normalize())) {
            throw new RevisaoLoreException("Caminho de backup invalido para: " + arquivo);
        }
        try {
            Files.createDirectories(backup.getParent());
            if (Files.notExists(backup)) {
                Files.copy(arquivo, backup, StandardCopyOption.COPY_ATTRIBUTES);
            }
            return backup;
        } catch (IOException e) {
            throw new RevisaoLoreException("Falha ao criar backup da legenda: " + arquivo, e);
        }
    }

    private void validarEntrada(Path pastaOriginal, Path pastaTraduzida, String contextoId) {
        if (contextoId == null || contextoId.isBlank()) {
            throw new RevisaoLoreException(
                "Contexto da obra obrigatorio. Selecione o anime/filme no menu para carregar a lore oficial.");
        }
        if (!gerenciadorPromptRevisaoLore.existePrompt(contextoId)) {
            throw new RevisaoLoreException(
                "Prompt de revisao de lore desconhecido: \"" + contextoId
                    + "\". Recarregue a pagina e selecione uma obra valida.");
        }
        if (!Files.isDirectory(pastaOriginal) || !Files.isDirectory(pastaTraduzida)) {
            throw new RevisaoLoreException(
                "Pastas nao encontradas — esperava original em " + pastaOriginal + " e traduzida em " + pastaTraduzida);
        }
        if (mesmaPasta(pastaOriginal, pastaTraduzida)) {
            throw new RevisaoLoreException(
                "As duas pastas apontam para o MESMO lugar (" + pastaTraduzida.toAbsolutePath()
                    + "). Cada arquivo seria comparado consigo mesmo: toda fala pareceria "
                    + "\"identica ao original\" e a tela fecharia sem ter comparado NADA. "
                    + "Informe a pasta em ingles no 1o campo e a pasta PT-BR no 2o.");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece que os dois campos de pasta apontam para o mesmo lugar —
     * o erro de boa-fé que faz cada arquivo ser comparado CONSIGO MESMO.
     *
     * <p>INVARIANTES DO DOMÍNIO: pergunta ao sistema de arquivos ({@link Files#isSameFile}), que
     * enxerga junction, link simbólico e grafias diferentes do mesmo caminho — comparar texto
     * deixaria passar {@code C:\a} contra {@code C:\a\.} e contra a junction que aponta para ela.
     * Só cai na comparação normalizada quando o sistema de arquivos não responde.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link IOException} degrada para a comparação de
     * caminho absoluto normalizado; nunca lança.
     */
    private static boolean mesmaPasta(Path a, Path b) {
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deriva o nome da OBRA a partir da pasta de legendas PT-BR selecionada,
     * para a guarda perguntar ao catálogo de contextos se ela é da obra cujo contexto foi escolhido.
     *
     * <p>INVARIANTES DO DOMÍNIO: usa a MESMA semântica de {@code ResolvedorCacheTraducao.
     * animeAPartirDoArquivo} (a obra é a pasta-AVÓ do arquivo = a pasta-PAI da pasta de legendas),
     * para os dois lados concordarem sobre o que é "a obra" de um caminho. Layout típico do acervo:
     * {@code <obra>/traducao_ptbr/ep.ass} — a pasta PT é {@code traducao_ptbr} e a obra é o pai dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta sem pai (raiz) devolve o próprio nome da pasta; nulo
     * devolve string vazia, que o validador trata como INDETERMINADO (falha aberta).
     */
    static String obraDaPastaTraduzida(Path pastaTraduzida) {
        if (pastaTraduzida == null) {
            return "";
        }
        Path pai = pastaTraduzida.getParent();
        Path nome = pai != null ? pai.getFileName() : pastaTraduzida.getFileName();
        return nome != null ? nome.toString() : "";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: traduz o veredicto obra×contexto em BLOQUEIO — a mensagem a mostrar
     * quando a pasta é, com PROVA POSITIVA, de outra obra (DIVERGENTE) ou de identidade não
     * resolvível (AMBÍGUO). Nesses dois casos a 3.2 não pode sobrescrever a legenda com a lore
     * selecionada.
     *
     * <p>INVARIANTES DO DOMÍNIO: só bloqueia DIVERGENTE e AMBÍGUO; CASA e INDETERMINADO seguem
     * (falha aberta — a mesma política da guarda da tradução, calibrada em produção). A decisão é
     * do peer {@code lore}; aqui só se escolhe a mensagem.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: método puro; devolve {@link Optional#empty()} quando não
     * há bloqueio.
     */
    static Optional<String> avaliarBloqueioObraContexto(
            org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto validador,
            String caminho, String obra, String contextoId, java.util.Set<String> reconhecedores) {
        return switch (validador.avaliar(obra, contextoId, reconhecedores)) {
            case DIVERGENTE -> Optional.of(
                validador.mensagemDeBloqueio(caminho, obra, contextoId, reconhecedores));
            case AMBIGUO -> Optional.of(
                validador.mensagemDeAmbiguidade(caminho, obra, contextoId, reconhecedores));
            case CASA, INDETERMINADO -> Optional.empty();
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando a obra não é reconhecida por nenhum contexto (INDETERMINADO), a
     * checagem foi PULADA — torna isso visível ao operador em vez de dar falsa impressão de que a
     * pasta foi conferida. Distingue pasta genérica ("Season 05") de obra ainda sem lore, porque os
     * consertos são opostos.
     *
     * <p>INVARIANTES DO DOMÍNIO: só o desfecho INDETERMINADO gera aviso; CASA e os bloqueios não.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: método puro; devolve {@link Optional#empty()} sem aviso.
     */
    static Optional<String> avisoObraNaoVerificada(
            org.traducao.projeto.lore.application.ValidadorCompatibilidadeObraContexto validador,
            String obra, String contextoId, java.util.Set<String> reconhecedores) {
        if (validador.avaliar(obra, contextoId, reconhecedores)
                != org.traducao.projeto.lore.domain.VeredictoObraContexto.INDETERMINADO) {
            return Optional.empty();
        }
        return Optional.of(validador.pastaGenerica(obra)
            ? validador.mensagemDePastaGenerica(obra, contextoId)
            : validador.mensagemDeIndeterminacao(obra, contextoId));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: revisa um par EN/PT-BR, preservando falas que não
     * podem ser corrigidas com segurança e acumulando métricas da sessão.
     * <p>INVARIANTES DO DOMÍNIO: o par precisa ter estrutura alinhada; somente
     * candidato validado estrutural e semanticamente altera o documento; a fala
     * revisada por uma pessoa não é trocada nem vai ao modelo, e a tela diz o que
     * estranhou nela; a fala igual ao inglês por ser nome ou termo da obra está
     * certa, e só a que parece não traduzida é encaminhada à 3.1.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registra o erro do arquivo, mantém a
     * legenda anterior e permite que os demais pares continuem.
     */
    private void processarArquivo(
        SessaoRevisao sessao,
        Path arqOriginal,
        Path pastaOriginal,
        Path pastaTraduzida,
        String contextoId,
        String nomePromptRevisao,
        boolean revisarTodasFalas,
        String promptSistemaRevisaoLore,
        String loreCanonica,
        Map<String, java.util.List<String>> equivalenciasDaObra,
        java.util.Set<String> nomesDaObra,
        DetectorTraducaoIdenticaService falaIgual,
        Path pastaBackup,
        int indiceArquivo,
        int totalArquivos,
        int totalFalasGlobais,
        int[] arquivosAnalisados,
        int[] arquivosAlterados,
        int[] falasAuditadas,
        int[] falasSinalizadas,
        int[] falasCorrigidas,
        int[] falasCorrigidasEmParte,
        int[] falasSemAlteracao,
        Map<Falta, Integer> faltasDoModelo,
        int[] falasDescartadas,
        int[] falasEncaminhadasOpcao6,
        int[] falasIguaisAoIngles,
        FalasRevisadas revisadas,
        int[] falasMantidas,
        boolean[] cancelado,
        List<String> erros
    ) {
        Path arqTraduzido = localizarArquivoTraduzido(arqOriginal, pastaOriginal, pastaTraduzida);
        if (!Files.exists(arqTraduzido)) {
            String msg = motivoDoParAusente(arqOriginal, pastaOriginal, pastaTraduzida);
            erros.add(msg);
            sessao.out(AnsiCores.YELLOW + "  [Pulado] " + msg + AnsiCores.RESET);
            return;
        }

        arquivosAnalisados[0]++;
        sessao.out("\n[Arquivo] Analisando: " + arqTraduzido.getFileName());

        try {
            DocumentoLegenda docOriginal = leitor.ler(arqOriginal);
            DocumentoLegenda docTraduzido = leitor.ler(arqTraduzido);
            sessao.out("[Arquivo] Eventos original/traduzido: " + docOriginal.eventos().size()
                + "/" + docTraduzido.eventos().size());

            if (docOriginal.eventos().size() != docTraduzido.eventos().size()) {
                String msg = arqTraduzido.getFileName() + ": contagem de eventos divergente ("
                    + docOriginal.eventos().size() + " vs " + docTraduzido.eventos().size() + ") — arquivo pulado.";
                sessao.out(AnsiCores.YELLOW + "  [Pulado] " + msg + AnsiCores.RESET);
                erros.add(msg);
                return;
            }

            // Contagem igual NÃO garante que EN[i] e PT[i] sejam a mesma fala: um
            // Comment reposicionado ou diálogos reordenados alinham por índice mas
            // trocam o contexto. Verifica tempo/tipo por evento antes de auditar —
            // sem isso, o LLM corrigiria comparando falas trocadas em silêncio.
            Optional<String> divergencia = primeiraDivergenciaEstrutural(
                docOriginal, docTraduzido, ALINHAMENTO_TOLERANCIA_MS);
            if (divergencia.isPresent()) {
                String msg = arqTraduzido.getFileName() + ": pares EN/PT desalinhados ("
                    + divergencia.get() + ") — arquivo pulado para nao corrigir com contexto trocado.";
                sessao.out(AnsiCores.YELLOW + "  [Pulado] " + msg + AnsiCores.RESET);
                erros.add(msg);
                return;
            }

            boolean houveModificacao = false;
            int corrigidasNoArquivo = 0;
            // Contado por ARQUIVO para a linha de fecho poder dizer a cor certa: verde so
            // quando houve conserto, amarelo quando sobrou pendencia, e o [OK] neutro
            // reservado ao arquivo que realmente nao tinha nada — antes ele aparecia
            // igual para "lore conforme" e para "90 pendencias que ninguem resolveu".
            int pendentesNoArquivo = 0;
            int mantidasNoArquivo = 0;
            int nomesIguaisNoArquivo = 0;
            int totalDialogos = contarDialogosAuditaveis(docOriginal, docTraduzido);
            int dialogoAtual = 0;
            List<EventoLegenda> novosEventos = new ArrayList<>(docTraduzido.eventos().size());

            boolean interrompido = false;
            for (int i = 0; i < docOriginal.eventos().size(); i++) {
                EventoLegenda evtOriginal = docOriginal.eventos().get(i);
                EventoLegenda evtTraduzido = docTraduzido.eventos().get(i);

                // Parada cooperativa (botão "Parar" da UI): falas restantes
                // entram sem alteração e o já revisado é gravado normalmente.
                if (interrompido || Thread.currentThread().isInterrupted()) {
                    if (!interrompido) {
                        sessao.out(AnsiCores.YELLOW
                            + "[STOP] Revisão de lore interrompida pelo usuário — falas restantes mantidas."
                            + AnsiCores.RESET);
                        interrompido = true;
                        cancelado[0] = true;
                    }
                    novosEventos.add(evtTraduzido);
                    continue;
                }

                if (!ehEventoAuditavelLore(evtOriginal, evtTraduzido)) {
                    novosEventos.add(evtTraduzido);
                    continue;
                }

                String textoEn = evtOriginal.texto();
                String textoPt = evtTraduzido.texto();
                falasAuditadas[0]++;
                dialogoAtual++;

                String marcadorFala = formatarMarcadorProgresso(
                    indiceArquivo, totalArquivos, falasAuditadas[0], totalFalasGlobais, i + 1);
                // BATIMENTO, e nao uma linha por fala. Antes daqui a tela imprimia "auditando
                // lore" e "limpo pela heuristica" em TODA fala: medido numa corrida das sete
                // obras, 10.013 das 10.563 linhas do console — 94,8% — eram essas duas, contra
                // 2,5% de sinal (LLM, pendente, corrigida). A 3.1 nunca fez isso: ela imprime a
                // linha que TEM algo, e o resto e cabecalho de arquivo.
                //
                // O intervalo e por TEMPO e nao por contagem porque o que precisa ser garantido
                // e o silencio MAXIMO, nao o numero de linhas: 200 falas podem levar 2s numa
                // heuristica e 100s se todas forem ao LLM.
                if (sessao.caladaHaMuito()) {
                    sessao.out(AnsiCores.DIM + marcadorFala + " auditando..." + AnsiCores.RESET);
                }

                MascaradorTags.Mascarado mascaraEn = mascarador.mascarar(textoEn);
                MascaradorTags.Mascarado mascaraPt = mascarador.mascarar(textoPt);
                boolean revisadaPorPessoa = revisadas.contem(textoEn, textoPt);

                // FORA DO ESCOPO (item C, 17/08/2026): fala inteira em ingles e FALTA DE
                // TRADUCAO, que e a tela 3.1. A 3.2 avisa e segue — nao conta como sinalizada
                // (nao foi a heuristica de lore que a achou) e nao entra em falasPendentes, que
                // deixava a tela amarela por trabalho alheio. A fala que uma pessoa deixou igual ao
                // ingles foi decidida: nao ha o que encaminhar.
                if (!revisadaPorPessoa && ehFalaNaoTraduzida(mascaraEn.texto(), mascaraPt.texto())) {
                    falasIguaisAoIngles[0]++;
                    // Nome, sigla, número e termo da obra ficam iguais de propósito: no acervo eram 97% destas
                    // falas, e mandá-las para a 3.1 fazia a pessoa procurar uma tradução que não existe.
                    if (falaIgual.deveManterIdentico(textoEn)) {
                        falasSemAlteracao[0]++;
                        nomesIguaisNoArquivo++;
                        novosEventos.add(evtTraduzido);
                        continue;
                    }
                    falasEncaminhadasOpcao6[0]++;
                    sessao.out(AnsiCores.YELLOW + marcadorFala
                        + " [IGUAL AO INGLÊS] Esta fala parece não traduzida, e a 3.2 não traduz. Confira-a na 3.1."
                        + AnsiCores.RESET);
                    registrarAuditoria(
                        contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                        dialogoAtual, totalDialogos, "ENCAMINHADA_OPCAO_6", List.of("Fala não traduzida"),
                        textoEn, textoPt, null, textoPt,
                        "Fala integralmente em inglês; correção linguística pertence à 3.1"
                    );
                    novosEventos.add(evtTraduzido);
                    continue;
                }

                // O prompt de lore da obra ativa contextualiza a heurística: regras
                // de outra franquia (ex.: "freedom"→"liberdade" do SEED) não disparam.
                ResultadoDeteccaoLore deteccao = detector.auditar(
                    mascaraEn.texto(), mascaraPt.texto(), loreCanonica, equivalenciasDaObra, nomesDaObra);

                // ITEM D (17/08/2026) — "nada de checkbox, deixa ele habilitado por padrao, o
                // sistema que determina isso". O corretor DETERMINISTICO roda em TODA fala no
                // alcance, sempre: ele e seguro por construcao (so restaura o canonico quando o
                // INGLES o contem na grafia exata) e nao custa rede. Antes ele so alcancava fala
                // sinalizada, porque o `continue` da heuristica vinha primeiro.
                // MEDIDO no acervo antes de mudar (MedicaoEscopoDaRevisaoLoreIT, 22 obras,
                // 75.419 falas): o delta e de 10 falas (0,013%), e sao erros REAIS que a
                // heuristica nao pega — "Zeon Sieg"->"Sieg Zeon", "psycoframe"->"Psyco-frame",
                // "Familia Freya"->"Freya Familia".
                Map<String, String> correcoesLore = gerenciadorPromptRevisaoLore.correcoesTerminologia(contextoId);
                Optional<String> correcaoDeterministica =
                    corretorLore.corrigir(mascaraEn.texto(), mascaraPt.texto(), correcoesLore, nomesDaObra);
                // A revisao da pessoa vence a tabela e o modelo. So aparece a fala em que a tela mexeria.
                if (revisadaPorPessoa && (correcaoDeterministica.isPresent() || deteccao.suspeito())) {
                    falasMantidas[0]++;
                    mantidasNoArquivo++;
                    String motivo = correcaoDeterministica
                        .map(sugestao -> "a terminologia da obra escreveria \""
                            + mascarador.desmascarar(sugestao, mascaraPt.tags()) + "\"")
                        .orElseGet(() -> formatarMotivos(deteccao.motivos()));
                    sessao.out(AnsiCores.CYAN + AutoriaDaFala.avisoDeMantida(
                        arqTraduzido.getFileName() + ", evento " + (i + 1), motivo, textoEn, textoPt)
                        + AnsiCores.RESET);
                    registrarAuditoria(
                        contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                        dialogoAtual, totalDialogos, "MANTIDA_REVISAO", deteccao.motivos(),
                        textoEn, textoPt, null, textoPt, motivo
                    );
                    novosEventos.add(evtTraduzido);
                    continue;
                }
                if (correcaoDeterministica.isPresent()) {
                    String revisada = mascarador.desmascarar(correcaoDeterministica.get(), mascaraPt.tags());
                    try {
                        validador.validarFala(revisada);
                    } catch (Exception e) {
                        String causa = TextoEmUmaLinha.semControles(e.getMessage());
                        log.warn("Correcao deterministica de lore descartada (validacao): {}", causa);
                        sessao.out(AnsiCores.YELLOW + marcadorFala + " correcao deterministica descartada pela validacao: "
                            + causa + AnsiCores.RESET);
                        falasDescartadas[0]++;
                    pendentesNoArquivo++;
                        novosEventos.add(evtTraduzido);
                        continue;
                    }

                    ResultadoDeteccaoLore deteccaoPosterior = detector.auditar(
                        mascaraEn.texto(), mascarador.mascarar(revisada).texto(), loreCanonica, equivalenciasDaObra, nomesDaObra);
                    if (!deteccao.nomesCitados().containsAll(deteccaoPosterior.nomesCitados())) {
                        falasDescartadas[0]++;
                        pendentesNoArquivo++;
                        sessao.out(AnsiCores.YELLOW + marcadorFala
                            + " pendente: a correção da tabela criaria outra diferença de nome e não foi usada"
                            + " | motivos: " + formatarMotivos(deteccaoPosterior.motivos()) + AnsiCores.RESET);
                        registrarAuditoria(
                            contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                            dialogoAtual, totalDialogos, "PENDENTE_REGRA_LORE_INCOMPLETA",
                            deteccaoPosterior.motivos(), textoEn, textoPt,
                            correcaoDeterministica.get(), textoPt,
                            "A correção da tabela criaria outra diferença de nome"
                        );
                        novosEventos.add(evtTraduzido);
                        continue;
                    }

                    // O que a tabela consertou é gravado mesmo quando outro nome da fala continua para
                    // conferir. Exigir a fala inteira limpa jogava fora a correção certa.
                    boolean sobrouNome = deteccaoPosterior.suspeito();
                    novosEventos.add(evtTraduzido.comTexto(revisada));
                    houveModificacao = true;
                    corrigidasNoArquivo++;
                    falasCorrigidas[0]++;
                    if (sobrouNome) {
                        falasCorrigidasEmParte[0]++;
                        pendentesNoArquivo++;
                    }
                    sessao.out((sobrouNome ? AnsiCores.YELLOW : AnsiCores.GREEN) + marcadorFala
                        + " corrigida por regra de lore | Antes: " + trecho(textoPt) + " | Depois: " + trecho(revisada)
                        + (sobrouNome ? " | Ainda para conferir: " + formatarMotivos(deteccaoPosterior.motivos()) : "")
                        + AnsiCores.RESET);
                    registrarAuditoria(
                        contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                        dialogoAtual, totalDialogos, "CORRIGIDA_REGRA_LORE", deteccao.motivos(),
                        textoEn, textoPt, correcaoDeterministica.get(), revisada,
                        sobrouNome ? "Ainda para conferir: " + String.join(" | ", deteccaoPosterior.motivos()) : null
                    );
                    continue;
                }

                // O LLM e ULTIMO RECURSO: so entra na fala que a heuristica de lore ACUSOU e que
                // o mapa de terminologia nao resolveu. Chamar em fala limpa era gasto com efeito
                // NULO — provado com o caso de uso real em LlmEmFalaSemIndicioDeLoreEInerteTest:
                // a proposta e sempre descartada mais abaixo, quando deteccao.motivos() esta
                // vazio. "Ultimo recurso" nao e "recurso preventivo".
                if (!deteccao.suspeito()) {
                    falasSemAlteracao[0]++;
                    // Fala limpa nao gera linha: era 46,1% do console e nao diz nada ao operador.
                    // O batimento acima cobre a prova de vida.
                    novosEventos.add(evtTraduzido);
                    continue;
                }

                falasSinalizadas[0]++;
                RespostaRevisorLore resposta = RespostaRevisorLore.sem(Falta.SEM_MODELO);
                if (!sessao.semModelo) {
                    sessao.out(AnsiCores.YELLOW + marcadorFala + " enviada ao LLM | motivos: "
                        + formatarMotivos(deteccao.motivos()) + AnsiCores.RESET);
                    resposta = revisorLoreLlm.revisar(
                        promptSistemaRevisaoLore,
                        mascaraEn.texto(),
                        mascaraPt.texto(),
                        deteccao.motivos()
                    );
                }

                if (resposta.texto().isEmpty()) {
                    Falta falta = resposta.falta().orElseThrow();
                    faltasDoModelo.merge(falta, 1, Integer::sum);
                    pendentesNoArquivo++;
                    sessao.out(AnsiCores.YELLOW + marcadorFala + " pendente: " + falta.aviso()
                        + " A fala ficou como estava."
                        + (sessao.semModelo ? " | motivos: " + formatarMotivos(deteccao.motivos()) : "")
                        + AnsiCores.RESET);
                    registrarAuditoria(
                        contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                        dialogoAtual, totalDialogos, "SEM_RESPOSTA", deteccao.motivos(),
                        textoEn, textoPt, null, textoPt, falta.aviso()
                    );
                    novosEventos.add(evtTraduzido);
                    continue;
                }

                String revisada;
                try {
                    revisada = mascarador.desmascarar(resposta.texto().get(), mascaraPt.tags());
                    if (protecaoAss.respostaSuspeita(textoEn, revisada)) {
                        falasDescartadas[0]++;
                    pendentesNoArquivo++;
                        sessao.out(AnsiCores.YELLOW + marcadorFala
                            + " revisão descartada por resposta suspeita em linha ASS pesada"
                            + AnsiCores.RESET);
                        registrarAuditoria(
                            contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                            dialogoAtual, totalDialogos, "DESCARTADA_ASS_PESADO", deteccao.motivos(),
                            textoEn, textoPt, resposta.texto().get(), textoPt,
                            "Resposta suspeita para linha ASS pesada"
                        );
                        novosEventos.add(evtTraduzido);
                        continue;
                    }
                    if (mesmaFalaVisivel(revisada, textoPt)) {
                        // deteccao.suspeito() e sempre true aqui: a fala limpa ja saiu no
                        // `if (!deteccao.suspeito())` acima (o LLM e ultimo recurso, so roda em
                        // fala acusada). LLM que devolve a mesma fala suspeita = pendente. O ramo
                        // "conforme apos revisao LLM" era inalcancavel — resto do modo preventivo
                        // removido em 17/08/2026; ver LlmEmFalaSemIndicioDeLoreEInerteTest.
                        falasDescartadas[0]++;
                        pendentesNoArquivo++;
                        sessao.out(AnsiCores.YELLOW + marcadorFala
                            + " pendente: LLM nao alterou a fala suspeita" + AnsiCores.RESET);
                        registrarAuditoria(
                            contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                            dialogoAtual, totalDialogos, "PENDENTE_SEM_MELHORIA", deteccao.motivos(),
                            textoEn, textoPt, resposta.texto().get(), textoPt,
                            "Resposta manteve os indícios originais de lore"
                        );
                        novosEventos.add(evtTraduzido);
                        continue;
                    }
                } catch (Exception e) {
                    String causa = TextoEmUmaLinha.semControles(e.getMessage());
                    log.warn("Revisao de lore descartada (falha de tags/alucinacao): {}", causa);
                    falasDescartadas[0]++;
                    pendentesNoArquivo++;
                    sessao.out(AnsiCores.YELLOW + marcadorFala + " revisao descartada por falha de tags: "
                        + causa + AnsiCores.RESET);
                    registrarAuditoria(
                        contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                        dialogoAtual, totalDialogos, "DESCARTADA_TAGS", deteccao.motivos(),
                        textoEn, textoPt, resposta.texto().get(), textoPt, e.getMessage()
                    );
                    novosEventos.add(evtTraduzido);
                    continue;
                }

                try {
                    validador.validarFala(revisada);
                } catch (Exception e) {
                    String causa = TextoEmUmaLinha.semControles(e.getMessage());
                    log.warn("Revisao de lore descartada (validacao): {}", causa);
                    falasDescartadas[0]++;
                    pendentesNoArquivo++;
                    sessao.out(AnsiCores.YELLOW + marcadorFala + " revisao descartada pela validacao: "
                        + causa + AnsiCores.RESET);
                    registrarAuditoria(
                        contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                        dialogoAtual, totalDialogos, "DESCARTADA_VALIDACAO", deteccao.motivos(),
                        textoEn, textoPt, resposta.texto().get(), revisada, e.getMessage()
                    );
                    novosEventos.add(evtTraduzido);
                    continue;
                }

                Optional<String> violacaoEscopo = ValidadorCandidatoLoreService.validar(
                    mascaraEn.texto(), mascaraPt.texto(), mascarador.mascarar(revisada).texto(), loreCanonica);
                if (violacaoEscopo.isPresent()) {
                    falasDescartadas[0]++;
                    pendentesNoArquivo++;
                    sessao.out(AnsiCores.YELLOW + marcadorFala
                        + " pendente: proposta fora do escopo seguro de lore — "
                        + TextoEmUmaLinha.semControles(violacaoEscopo.get()) + AnsiCores.RESET);
                    registrarAuditoria(
                        contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                        dialogoAtual, totalDialogos, "PENDENTE_ESCOPO_LORE", deteccao.motivos(),
                        textoEn, textoPt, resposta.texto().get(), textoPt, violacaoEscopo.get()
                    );
                    novosEventos.add(evtTraduzido);
                    continue;
                }

                if (deteccao.suspeito()) {
                    String revisadaMascarada = mascarador.mascarar(revisada).texto();
                    ResultadoDeteccaoLore deteccaoPosterior = detector.auditar(
                        mascaraEn.texto(), revisadaMascarada, loreCanonica, equivalenciasDaObra, nomesDaObra);
                    if (!problemaLoreFoiResolvido(deteccao, deteccaoPosterior)) {
                        falasDescartadas[0]++;
                    pendentesNoArquivo++;
                        sessao.out(AnsiCores.YELLOW + marcadorFala
                            + " pendente: proposta do LLM ainda contém indícios de lore | motivos: "
                            + formatarMotivos(deteccaoPosterior.motivos()) + AnsiCores.RESET);
                        registrarAuditoria(
                            contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                            dialogoAtual, totalDialogos, "PENDENTE_LORE_NAO_RESOLVIDA",
                            deteccaoPosterior.motivos(), textoEn, textoPt, resposta.texto().get(), textoPt,
                            "Proposta não eliminou os indícios de lore"
                        );
                        novosEventos.add(evtTraduzido);
                        continue;
                    }
                }

                // deteccao.motivos() nunca esta vazio aqui: a fala limpa ja saiu no
                // `if (!deteccao.suspeito())` acima (suspeito <=> ha motivo, por construcao do
                // detector). O ramo "CONFORME_PROPOSTA_PREVENTIVA_IGNORADA" era inalcancavel —
                // resto do modo "LLM preventivo em fala limpa" removido em 17/08/2026, provado
                // por LlmEmFalaSemIndicioDeLoreEInerteTest (o LLM nem e chamado em fala limpa).
                novosEventos.add(evtTraduzido.comTexto(revisada));
                houveModificacao = true;
                corrigidasNoArquivo++;
                falasCorrigidas[0]++;
                sessao.out(AnsiCores.GREEN + marcadorFala + " corrigida | Antes: "
                    + trecho(textoPt) + " | Depois: " + trecho(revisada) + AnsiCores.RESET);
                registrarAuditoria(
                    contextoId, nomePromptRevisao, revisarTodasFalas, arqTraduzido, i + 1,
                    dialogoAtual, totalDialogos, "CORRIGIDA", deteccao.motivos(),
                    textoEn, textoPt, resposta.texto().get(), revisada, null
                );
            }

            if (nomesIguaisNoArquivo > 0) {
                sessao.out(AnsiCores.DIM + "  " + arqTraduzido.getFileName() + ": " + nomesIguaisNoArquivo
                    + " fala(s) iguais ao inglês por serem nome, sigla, número ou termo da obra. Nada a fazer."
                    + AnsiCores.RESET);
            }
            if (houveModificacao) {
                DocumentoLegenda revisado = new DocumentoLegenda(
                    docTraduzido.cabecalho(),
                    novosEventos,
                    docTraduzido.quebraDeLinha(),
                    docTraduzido.comBom()
                );
                Path backup = criarBackup(arqTraduzido, pastaTraduzida, pastaBackup);
                escritor.escrever(arqTraduzido, revisado);
                arquivosAlterados[0]++;
                sessao.out(AnsiCores.GREEN + "  [Revisado] " + arqTraduzido.getFileName()
                    + " (" + corrigidasNoArquivo + " fala(s) corrigida(s)"
                    + (pendentesNoArquivo > 0 ? ", " + pendentesNoArquivo + " pendente(s)" : "")
                    + ")" + AnsiCores.RESET);
                if (backup != null) {
                    sessao.out(AnsiCores.CYAN + "  Backup anterior: " + backup + AnsiCores.RESET);
                }
            } else if (pendentesNoArquivo > 0) {
                // AMARELO, e nao o [OK] neutro de antes: nada foi escrito, mas ficaram falas
                // sinalizadas que ninguem resolveu. Marcar isso de verde-neutro fazia "arquivo
                // limpo" e "arquivo com 90 pendencias" saírem iguais na tela — e o operador so
                // descobria a diferenca no relatorio final, depois de horas.
                sessao.out(AnsiCores.YELLOW + "  [Pendente] " + arqTraduzido.getFileName()
                    + " (" + pendentesNoArquivo + " fala(s) sinalizada(s) sem correcao)"
                    + AnsiCores.RESET);
            } else {
                sessao.out(AnsiCores.DIM + "  [OK]     " + arqTraduzido.getFileName()
                    + (mantidasNoArquivo > 0 ? " (nenhuma fala trocada)" : " (lore conforme)") + AnsiCores.RESET);
            }

        } catch (Exception e) {
            String msg = "Falha ao revisar lore em " + arqTraduzido.getFileName() + ": " + e.getMessage();
            log.error(msg, e);
            sessao.out(AnsiCores.RED + "  [Erro] " + msg + AnsiCores.RESET);
            erros.add(msg);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: persiste o dataset detalhado da sessão e registra
     * seu resumo na telemetria canônica compartilhada.
     * <p>INVARIANTES DO DOMÍNIO: status e contadores no detalhe canônico são os
     * mesmos do relatório JSON; sessão sem trabalho não polui o agregado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registra aviso, mantém a operação em
     * memória quando possível e retorna {@code null} para o caminho do JSON.
     */
    private String persistirRelatorioJson(
        SessaoRevisao sessao,
        String contextoId,
        boolean revisarTodasFalas,
        StatusRevisaoLore status,
        Path pastaOriginal,
        Path pastaTraduzida,
        long duracaoMs,
        int arquivosAnalisados,
        int arquivosAlterados,
        int falasAuditadas,
        int falasSinalizadas,
        int falasCorrigidas,
        int falasSemAlteracao,
        int falasSemResposta,
        int falasDescartadas,
        int falasEncaminhadasOpcao6,
        int falasPendentes,
        List<String> erros
    ) {
        String detalhe = montarDetalheTelemetria(
            pastaTraduzida,
            gerenciadorPromptRevisaoLore.obterNome(contextoId),
            status,
            falasPendentes,
            falasSemResposta,
            falasDescartadas,
            falasEncaminhadasOpcao6,
            erros.size()
        );

        OperacaoTelemetria operacao = TelemetriaService.criarOperacao(
            "Revisao de Lore (.ass LLM)",
            detalhe,
            duracaoMs,
            arquivosAnalisados,
            falasSinalizadas,
            falasCorrigidas,
            ProvenienciaCache.hashDe(gerenciadorPromptRevisaoLore.obterPromptSistema(contextoId))
        );

        RevisaoLoreRelatorioJson relatorio = new RevisaoLoreRelatorioJson(
            "revisao_lore",
            operacao,
            new RevisaoLoreRelatorioJson.ContextoObra(
                contextoId,
                gerenciadorPromptRevisaoLore.obterNome(contextoId)
            ),
            new RevisaoLoreRelatorioJson.PastasOperacao(
                pastaOriginal.toAbsolutePath().toString(),
                pastaTraduzida.toAbsolutePath().toString()
            ),
            revisarTodasFalas ? "todas_as_falas" : "apenas_sinalizadas",
            new RevisaoLoreRelatorioJson.MetricasRevisaoLore(
                status,
                duracaoMs,
                formatarDuracaoMs(duracaoMs),
                arquivosAnalisados,
                arquivosAlterados,
                falasAuditadas,
                falasSinalizadas,
                falasCorrigidas,
                falasSemAlteracao,
                falasSemResposta,
                falasDescartadas,
                falasEncaminhadasOpcao6,
                falasPendentes,
                erros.size()
            ),
            List.copyOf(erros),
            List.copyOf(sessao.eventos)
        );

        try {
            Path arquivo = logPersistencia.salvarRelatorioJson(pastaTraduzida, relatorio);
            if (deveRegistrarTelemetria(arquivosAnalisados, falasAuditadas, falasSinalizadas, falasCorrigidas)) {
                telemetriaService.registrarOperacao(operacao);
                telemetriaService.salvar(TelemetriaService.resolverPastaRelatorios(pastaTraduzida));
            } else {
                sessao.out(AnsiCores.YELLOW
                    + "Telemetria canonica nao registrada: revisao de lore sem arquivos .ass analisados."
                    + AnsiCores.RESET);
            }
            return arquivo.toString();
        } catch (IOException e) {
            log.warn("Falha ao salvar relatorio JSON da revisao de lore: {}", e.getMessage());
            sessao.out(AnsiCores.YELLOW + "Aviso: nao foi possivel salvar o relatorio JSON em disco." + AnsiCores.RESET);
            telemetriaService.registrarOperacao(operacao);
            return null;
        }
    }

    private boolean deveRegistrarTelemetria(
        int arquivosAnalisados,
        int falasAuditadas,
        int falasSinalizadas,
        int falasCorrigidas
    ) {
        return arquivosAnalisados > 0 || falasAuditadas > 0 || falasSinalizadas > 0 || falasCorrigidas > 0;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: serializa no resumo canônico os campos mínimos que
     * permitem descobrir sessões falhas ou incompletas sem abrir o relatório.
     * <p>INVARIANTES DO DOMÍNIO: status e contadores pertencem à mesma sessão e
     * usam chaves estáveis para mineração posterior.
     * <p>COMPORTAMENTO EM CASO DE FALHA: valores são convertidos diretamente;
     * caminho e prompt nulos são representados textualmente sem exceção.
     */
    static String montarDetalheTelemetria(
        Path pastaTraduzida,
        String nomePrompt,
        StatusRevisaoLore status,
        int falasPendentes,
        int falasSemResposta,
        int falasDescartadas,
        int falasEncaminhadasOpcao6,
        int totalErros
    ) {
        return String.valueOf(pastaTraduzida != null ? pastaTraduzida.toAbsolutePath() : null)
            + " | promptRevisaoLore=" + nomePrompt
            + " | status=" + (status != null ? status.name() : "DESCONHECIDO")
            + " | pendentes=" + falasPendentes
            + " | semResposta=" + falasSemResposta
            + " | descartadas=" + falasDescartadas
            + " | encaminhadasOpcao6=" + falasEncaminhadasOpcao6
            + " | erros=" + totalErros;
    }

    private void registrarAuditoria(
        String contextoId,
        String contextoNome,
        boolean revisarTodasFalas,
        Path arquivo,
        int indiceEvento,
        int falaAtual,
        int totalFalas,
        String resultado,
        List<String> motivos,
        String originalEn,
        String traducaoAntes,
        String respostaLlm,
        String traducaoDepois,
        String detalhe
    ) {
        auditoriaCache.registrar(new EntradaAuditoriaRevisaoLore(
            Instant.now().toString(),
            contextoId,
            contextoNome,
            revisarTodasFalas ? "todas_as_falas" : "apenas_sinalizadas",
            arquivo != null ? arquivo.toAbsolutePath().toString() : null,
            indiceEvento,
            falaAtual,
            totalFalas,
            resultado,
            motivos != null ? List.copyOf(motivos) : List.of(),
            originalEn,
            traducaoAntes,
            respostaLlm,
            traducaoDepois,
            detalhe
        ));
    }

    private String formatarDuracaoMs(long ms) {
        long segundos = ms / 1000;
        return segundos >= 60 ? (segundos / 60) + "min " + (segundos % 60) + "s" : segundos + "s";
    }

    private static String formatarDuracaoDetalhada(long ms) {
        long totalSegundos = ms / 1000;
        long minutos = totalSegundos / 60;
        long segundos = totalSegundos % 60;
        long millis = ms % 1000;
        if (minutos > 0) {
            return "%02d:%02d.%03d".formatted(minutos, segundos, millis);
        }
        return "%02d.%03ds".formatted(segundos, millis);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: localiza a legenda PT-BR correspondente ao arquivo
     * inglês respeitando as três convenções de nome aceitas pelo pipeline.
     * <p>INVARIANTES DO DOMÍNIO: a prioridade é {@code _PT-BR}, depois
     * {@code _PTBR} e por último o mesmo nome do original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve o último candidato mesmo que
     * não exista, permitindo que o chamador produza o diagnóstico operacional.
     */
    static Path localizarArquivoTraduzido(Path arqOriginal, Path pastaOriginal, Path pastaTraduzida) {
        // Espelha a subpasta do EN dentro do PT. O EN e varrido com Files.walk RECURSIVO; se o PT
        // fosse resolvido sempre na RAIZ, dois arquivos de mesmo nome em subpastas diferentes
        // (`S1/ep01.ass`, `S2/ep01.ass`) apontariam para o MESMO PT — pareamento errado e backup
        // colidindo. Parear pela subpasta relativa acerta o layout aninhado e, no caso plano
        // (arquivo direto na raiz), a subpasta e vazia e o comportamento e identico ao anterior.
        // Se o PT nao espelhar a estrutura, o par simplesmente nao e achado (pulado) — nunca
        // mis-pareado.
        Path relativo = pastaOriginal.relativize(arqOriginal);
        Path subPasta = relativo.getParent();
        Path destino = subPasta != null ? pastaTraduzida.resolve(subPasta) : pastaTraduzida;
        String nomeOriginal = arqOriginal.getFileName().toString();
        String nomeBase = nomeOriginal.substring(0, nomeOriginal.lastIndexOf('.'));
        Path candidato = destino.resolve(nomeBase + "_PT-BR.ass");
        if (Files.exists(candidato)) {
            return candidato;
        }
        candidato = destino.resolve(nomeBase + "_PTBR.ass");
        if (Files.exists(candidato)) {
            return candidato;
        }
        return destino.resolve(nomeOriginal);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz ao operador POR QUE o arquivo inglês ficou sem revisão, separando
     * "não existe tradução" de "a tradução existe, mas terminou PARCIAL". Os dois davam a mesma
     * frase, "Sem par traduzido", e no teste ponta a ponta de 09/10/2026 três de quatro obras
     * terminaram parciais na 2.1 (Sidonia filme 9 pendentes, Reconguista 19, Patlabor): a 3.2 dizia
     * que faltava o arquivo que estava ali na pasta, e o operador ia procurar o defeito no lugar
     * errado.
     *
     * <p>INVARIANTES DO DOMÍNIO: o {@code .parcial} NUNCA é revisado. É a mesma decisão da 3.3
     * ("tradução incompleta, não é entrega"): a lore é conferida com todas as falas no lugar.
     * A mensagem nomeia o arquivo parcial e o caminho que funciona (escrever o que falta na 2.3, ou
     * publicar pela 2.1, e rodar a 3.2 de novo). As convenções de nome são as mesmas de
     * {@link #localizarArquivoTraduzido}: {@code _PT-BR} e {@code _PTBR}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: método de leitura pura do disco; nunca lança. Sem parcial,
     * devolve a mensagem antiga, que continua verdadeira.
     *
     * @return a mensagem do aviso, sempre começando pelo nome do arquivo inglês
     */
    static String motivoDoParAusente(Path arqOriginal, Path pastaOriginal, Path pastaTraduzida) {
        String nomeOriginal = arqOriginal.getFileName().toString();
        Path ausente = localizarArquivoTraduzido(arqOriginal, pastaOriginal, pastaTraduzida);
        String nomeBase = nomeOriginal.substring(0, nomeOriginal.lastIndexOf('.'));
        for (String sufixo : List.of("_PT-BR.parcial.ass", "_PTBR.parcial.ass")) {
            Path parcial = ausente.resolveSibling(nomeBase + sufixo);
            if (Files.exists(parcial)) {
                return nomeOriginal + ": a tradução está PARCIAL (" + parcial.getFileName()
                    + ") — tradução incompleta não é entrega, e a 3.2 não a revisa. Escreva as falas que faltam na 2.3, em "
                    + "Falas sem tradução (ou publique pela 2.1 com 'permitir retradução'), e rode a 3.2 de novo.";
            }
        }
        return "Sem par traduzido para: " + nomeOriginal;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: calcula antes do processamento o denominador global
     * mostrado no console para o operador acompanhar o lote inteiro.
     * <p>INVARIANTES DO DOMÍNIO: somente pares existentes, com mesma quantidade
     * de eventos e alinhamento temporal válido entram no total.
     * <p>COMPORTAMENTO EM CASO DE FALHA: um par ilegível é ignorado na prévia e
     * será diagnosticado normalmente quando chegar sua vez de processamento.
     */
    private int contarDialogosAuditaveisNoLote(List<Path> originais, Path pastaOriginal, Path pastaTraduzida) {
        int total = 0;
        for (Path arqOriginal : originais) {
            Path arqTraduzido = localizarArquivoTraduzido(arqOriginal, pastaOriginal, pastaTraduzida);
            if (!Files.exists(arqTraduzido)) {
                continue;
            }
            try {
                DocumentoLegenda original = leitor.ler(arqOriginal);
                DocumentoLegenda traduzido = leitor.ler(arqTraduzido);
                if (original.eventos().size() == traduzido.eventos().size()
                    && primeiraDivergenciaEstrutural(
                        original, traduzido, ALINHAMENTO_TOLERANCIA_MS).isEmpty()) {
                    total += contarDialogosAuditaveis(original, traduzido);
                }
            } catch (Exception e) {
                log.debug("Par ignorado na pré-contagem global de lore: {}", arqOriginal, e);
            }
        }
        return total;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: apresenta simultaneamente a posição do arquivo e da
     * fala no lote completo, sem reiniciar a percepção de progresso a cada ASS.
     * <p>INVARIANTES DO DOMÍNIO: posições nunca são exibidas abaixo de um e o
     * denominador de falas nunca fica menor que a posição atual.
     * <p>COMPORTAMENTO EM CASO DE FALHA: totais ausentes ou zero são ajustados
     * conservadoramente à posição corrente.
     */
    static String formatarMarcadorProgresso(
        int indiceArquivo, int totalArquivos, int falaGlobal, int totalFalasGlobais, int indiceEvento) {
        int arquivoAtualSeguro = Math.max(1, indiceArquivo);
        int totalArquivosSeguro = Math.max(arquivoAtualSeguro, totalArquivos);
        int falaAtualSegura = Math.max(1, falaGlobal);
        int totalFalasSeguro = Math.max(falaAtualSegura, totalFalasGlobais);
        return "[Arquivo " + arquivoAtualSeguro + "/" + totalArquivosSeguro
            + " | Fala " + falaAtualSegura + "/" + totalFalasSeguro
            + " | evento " + Math.max(1, indiceEvento) + "]";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece a fala que ficou igual ao inglês, que não
     * tem terminologia a conferir e não pode ir ao modelo.
     * <p>INVARIANTES DO DOMÍNIO: compara o texto visível; tags ASS e diferenças de
     * caixa não mudam a resposta. Se a igualdade é nome da obra ou tradução que
     * falta, quem decide é quem chama.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto vazio não é classificado como
     * fala não traduzida e permanece sob as validações existentes.
     */
    static boolean ehFalaNaoTraduzida(String originalIngles, String traducaoPt) {
        String originalVisivel = normalizarFalaVisivel(originalIngles);
        String traducaoVisivel = normalizarFalaVisivel(traducaoPt);
        return !originalVisivel.isBlank() && originalVisivel.equalsIgnoreCase(traducaoVisivel);
    }

    private int contarDialogosAuditaveis(DocumentoLegenda docOriginal, DocumentoLegenda docTraduzido) {
        int total = 0;
        int limite = Math.min(docOriginal.eventos().size(), docTraduzido.eventos().size());
        for (int i = 0; i < limite; i++) {
            EventoLegenda original = docOriginal.eventos().get(i);
            EventoLegenda traduzido = docTraduzido.eventos().get(i);
            if (ehEventoAuditavelLore(original, traduzido)) {
                total++;
            }
        }
        return total;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se este PAR EN/PT entra na auditoria de lore.
     *
     * <p>INVARIANTES DO DOMÍNIO: o alcance (música, karaokê, desenho vetorial, typesetting) é
     * perguntado ao {@link AlcanceRevisaoLore}, que é o dono ÚNICO da resposta e serve também à
     * aba PT-only. O julgamento é feito sobre o evento ORIGINAL — é ele que descreve o que a
     * linha é na obra, e restyle da PT é legítimo. Ao par se exige apenas que o lado PT seja
     * diálogo com texto, senão não há o que comparar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer campo ausente devolve {@code false} (fora do
     * alcance), preservando a legenda.
     */
    private boolean ehEventoAuditavelLore(EventoLegenda original, EventoLegenda traduzido) {
        return alcance.estaNoAlcance(original) && traduzido.isDialogo() && traduzido.temTexto();
    }

    private static boolean mesmaFalaVisivel(String revisada, String atual) {
        return normalizarFalaVisivel(revisada).equals(normalizarFalaVisivel(atual));
    }

    private static String normalizarFalaVisivel(String texto) {
        if (texto == null) {
            return "";
        }
        return PADRAO_INVISIVEIS.matcher(PADRAO_TAG_ASS.matcher(texto).replaceAll(""))
            .replaceAll("")
            .replace("\\N", " ")
            .replace("\\n", " ")
            .replace("\\h", " ")
            .replaceAll("\\s+", " ")
            .strip();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide se uma proposta eliminou de fato os
     * indícios de lore que motivaram sua revisão.
     * <p>INVARIANTES DO DOMÍNIO: uma fala inicialmente suspeita só é resolvida
     * quando a auditoria posterior está limpa; fala inicialmente limpa não
     * exige redução de indícios.
     * <p>COMPORTAMENTO EM CASO DE FALHA: resultados ausentes são conservadores
     * e nunca autorizam gravar uma proposta para fala suspeita.
     */
    static boolean problemaLoreFoiResolvido(
        ResultadoDeteccaoLore antes,
        ResultadoDeteccaoLore depois
    ) {
        if (antes == null) return false;
        if (!antes.suspeito()) return true;
        return depois != null && !depois.suspeito();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confirma que a legenda EN e a PT descrevem a MESMA
     * sequência de falas antes de a revisão de lore parear evento por evento.
     * Contagem igual de eventos não basta — um Comment reposicionado ou diálogos
     * reordenados alinham por índice, mas trocam o contexto que o LLM recebe.
     *
     * <p>INVARIANTES DO DOMÍNIO: compara tipo (Dialogue/Comment) e os tempos
     * Start/End por evento, com tolerância {@code tolMs} (traduções fiéis mantêm
     * o tempo idêntico; jitter de arredondamento é aceito). Estilo é ignorado de
     * propósito: restyle da PT é legítimo e não indica desalinhamento. Eventos
     * com tempo ilegível não bloqueiam (evita falso positivo por formato exótico).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: retorna {@link Optional#empty()} se os
     * pares estão alinhados; caso contrário, um texto descrevendo a PRIMEIRA
     * divergência (para o chamador pular o arquivo, nunca reescrevê-lo).
     */
    static Optional<String> primeiraDivergenciaEstrutural(
        DocumentoLegenda en, DocumentoLegenda pt, long tolMs) {
        int[] posEn = posicoesTempoAss(en.cabecalho());
        int[] posPt = posicoesTempoAss(pt.cabecalho());
        int limite = Math.min(en.eventos().size(), pt.eventos().size());
        for (int i = 0; i < limite; i++) {
            EventoLegenda a = en.eventos().get(i);
            EventoLegenda b = pt.eventos().get(i);
            boolean aTempo = temTempoAss(a);
            boolean bTempo = temTempoAss(b);
            if (aTempo != bTempo) {
                return Optional.of("evento " + (i + 1) + ": estrutura divergente (EN "
                    + rotuloTipo(a) + " vs PT " + rotuloTipo(b) + ")");
            }
            if (!aTempo) {
                continue;
            }
            if (!a.tipoLinha().equals(b.tipoLinha())) {
                return Optional.of("evento " + (i + 1) + ": tipo divergente (EN "
                    + a.tipoLinha() + " vs PT " + b.tipoLinha() + ")");
            }
            String iniA = campoPrefixo(a, posEn[0]);
            String fimA = campoPrefixo(a, posEn[1]);
            String iniB = campoPrefixo(b, posPt[0]);
            String fimB = campoPrefixo(b, posPt[1]);
            long msIniA = tempoAssParaMs(iniA);
            long msFimA = tempoAssParaMs(fimA);
            long msIniB = tempoAssParaMs(iniB);
            long msFimB = tempoAssParaMs(fimB);
            if (msIniA < 0 || msFimA < 0 || msIniB < 0 || msFimB < 0) {
                continue;
            }
            if (Math.abs(msIniA - msIniB) > tolMs || Math.abs(msFimA - msFimB) > tolMs) {
                return Optional.of("evento " + (i + 1) + ": tempos divergentes (EN "
                    + iniA + "->" + fimA + " | PT " + iniB + "->" + fimB + ")");
            }
        }
        return Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: identifica eventos ASS que possuem intervalo de
     * exibição comparável entre original e tradução.
     * <p>INVARIANTES DO DOMÍNIO: somente Dialogue e Comment possuem tempo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tipo ausente ou desconhecido retorna falso.
     */
    private static boolean temTempoAss(EventoLegenda e) {
        return "Dialogue".equals(e.tipoLinha()) || "Comment".equals(e.tipoLinha());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: produz descrição didática do tipo de evento para o
     * diagnóstico de desalinhamento.
     * <p>INVARIANTES DO DOMÍNIO: tipo vazio representa linha não-evento.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca retorna nulo.
     */
    private static String rotuloTipo(EventoLegenda e) {
        String t = e.tipoLinha();
        return (t == null || t.isEmpty()) ? "linha-nao-evento" : t;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: localiza Start e End no formato ASS para comparar
     * a mesma fala mesmo quando a ordem das colunas não é canônica.
     * <p>INVARIANTES DO DOMÍNIO: a linha Format da seção Events é a autoridade;
     * na ausência dela, usa as posições canônicas 1 e 2.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cabeçalho ausente conserva o fallback
     * seguro sem lançar exceção.
     */
    private static int[] posicoesTempoAss(String cabecalho) {
        int start = 1;
        int end = 2;
        if (cabecalho != null) {
            for (String linha : cabecalho.split("\r\n|\n")) {
                String t = linha.trim();
                if (t.regionMatches(true, 0, "Format:", 0, 7)) {
                    String[] nomes = t.substring(t.indexOf(':') + 1).split(",");
                    for (int i = 0; i < nomes.length; i++) {
                        String nome = nomes[i].trim();
                        if (nome.equalsIgnoreCase("Start")) {
                            start = i;
                        } else if (nome.equalsIgnoreCase("End")) {
                            end = i;
                        }
                    }
                }
            }
        }
        return new int[]{start, end};
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê um campo estrutural do prefixo ASS para validar
     * o pareamento temporal sem tocar no texto traduzido.
     * <p>INVARIANTES DO DOMÍNIO: preserva campos vazios e não lê além do índice.
     * <p>COMPORTAMENTO EM CASO DE FALHA: prefixo ausente ou índice inválido
     * retorna texto vazio, que será tratado como tempo ilegível.
     */
    private static String campoPrefixo(EventoLegenda e, int idx) {
        String prefixo = e.prefixo();
        if (prefixo == null) {
            return "";
        }
        int sep = prefixo.indexOf(": ");
        String corpo = sep >= 0 ? prefixo.substring(sep + 2) : prefixo;
        String[] campos = corpo.split(",", -1);
        return (idx >= 0 && idx < campos.length) ? campos[idx].trim() : "";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: converte timestamp ASS em milissegundos para a
     * verificação tolerante de alinhamento EN/PT.
     * <p>INVARIANTES DO DOMÍNIO: interpreta a fração como centésimos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: valor ausente ou ilegível retorna -1.
     */
    private static long tempoAssParaMs(String tempo) {
        if (tempo == null) {
            return -1;
        }
        Matcher m = PADRAO_TEMPO_ASS.matcher(tempo.strip());
        if (!m.matches()) {
            return -1;
        }
        long horas = Long.parseLong(m.group(1));
        long minutos = Long.parseLong(m.group(2));
        long segundos = Long.parseLong(m.group(3));
        long centesimos = Long.parseLong(m.group(4));
        return ((((horas * 60 + minutos) * 60 + segundos) * 100) + centesimos) * 10;
    }

    private String formatarMotivos(List<String> motivos) {
        if (motivos == null || motivos.isEmpty()) {
            return "revisao preventiva";
        }
        return String.join(" | ", motivos.stream().map(this::trecho).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: encurta a fala ou o motivo para caber numa linha da tela da revisão.
     *
     * <p>INVARIANTES DO DOMÍNIO: só para exibição, e sempre uma linha só: a quebra da legenda vira
     * espaço, e o separador ou caractere invisível que sobrar sai escapado. O escape vem depois do
     * corte, para não sair pela metade.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto ausente vira {@code (vazio)}; nunca lança.
     */
    private String trecho(String texto) {
        if (texto == null || texto.isBlank()) {
            return "(vazio)";
        }
        String normalizado = texto
            .replace("\\N", " ")
            .replace("\\n", " ")
            .replaceAll("\\s+", " ")
            .strip();
        String curto = normalizado.length() <= TAMANHO_TRECHO_LOG ? normalizado
            : normalizado.substring(0, TAMANHO_TRECHO_LOG - 3).stripTrailing() + "...";
        return TextoEmUmaLinha.semControles(curto);
    }

    private static String inferirNivel(String mensagem) {
        if (mensagem.contains("[Erro]") || mensagem.contains("Falha")) {
            return "ERROR";
        }
        if (mensagem.contains("[Pulado]") || mensagem.contains("Aviso:")) {
            return "WARN";
        }
        if (mensagem.contains("[Revisado]") || mensagem.contains("concluida com sucesso")) {
            return "SUCCESS";
        }
        return "INFO";
    }

    private static String removerAnsi(String texto) {
        return texto.replaceAll((char) 27 + "\\[[0-9;]*m", "");
    }
}

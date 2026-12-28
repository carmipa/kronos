package org.traducao.projeto.raspagemRevisao.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.raspagemRevisao.domain.ContextoRevisao;
import org.traducao.projeto.raspagemRevisao.domain.DecisaoFala;
import org.traducao.projeto.raspagemRevisao.domain.DetalheRevisao;
import org.traducao.projeto.raspagemRevisao.domain.DiagnosticoRetraducao;
import org.traducao.projeto.raspagemRevisao.domain.FrescorCache;
import org.traducao.projeto.raspagemRevisao.domain.ModoReferenciaRevisao;
import org.traducao.projeto.raspagemRevisao.domain.PreparacaoReferencia;
import org.traducao.projeto.raspagemRevisao.domain.ModoRevisaoLegendas;
import org.traducao.projeto.raspagemRevisao.domain.ResultadoDeteccaoConcordancia;
import org.traducao.projeto.raspagemRevisao.domain.exceptions.RaspagemRevisaoException;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.FalasRevisadas;
import org.traducao.projeto.core.presentation.ui.AnsiCores;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;

@Service
public class RevisarLegendasUseCase {

    private static final DateTimeFormatter TS_BACKUP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");

    private final PersistenciaLegendaRevisada persistencia;
    private final RelatorioRevisaoService relatorio;
    private final TriagemFalaSuspeita triagemFala;
    private final CadeiaCorrecaoFala cadeiaCorrecao;
    private final ResolvedorArtefatosRevisao resolvedorArtefatos;
    private final SincronizacaoPreviaRevisao sincronizacaoPrevia;
    private final FiltroAuditoriaLinha filtroAuditoria;
    private final PreparadorFalaRevisao preparadorFala;
    private final RemovedorItalico removedorItalico;
    private final DetectorRetraducaoEmMassaService detectorRetraducaoEmMassa;
    private final PreparadorReferenciaRevisao preparador;

    /**
     * O resumo por estilo, impresso a cada arquivo GRAVADO. É o que faz o veto de música se
     * provar sozinho em toda corrida, em vez de depender de alguém comparar o backup à mão —
     * que foi como o dano de 687 linhas no 08th e 283 no Guilty Crown acabou sendo descoberto.
     */
    private final ResumoAlteracaoPorEstilo resumoPorEstilo;

    /**
     * Quem monta as linhas que o operador LÊ. Mora fora daqui porque a tela do reaproveitamento
     * de cache imprime o mesmo achado, e duas formatações divergem com o tempo — foi assim que
     * {@code EN:} e {@code PT:} acabaram os dois em amarelo e o operador passou um dia achando
     * que a ferramenta não traduzia.
     */
    private final ApresentacaoFalaSuspeita apresentacao;

    /**
     * PROPÓSITO DE NEGÓCIO: compõe a revisão final de legendas com leitura de
     * cache versionado, validação linguística, proteção ASS e persistência segura.
     *
     * <p>INVARIANTES DO DOMÍNIO: todas as dependências usam o mesmo catálogo de
     * contexto e o cache é aberto pela porta canônica de manutenção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência obrigatória ausente impede a
     * construção do serviço pelo contêiner de injeção.
     */
    public RevisarLegendasUseCase(
        PersistenciaLegendaRevisada persistencia,
        RelatorioRevisaoService relatorio,
        TriagemFalaSuspeita triagemFala,
        CadeiaCorrecaoFala cadeiaCorrecao,
        ResolvedorArtefatosRevisao resolvedorArtefatos,
        SincronizacaoPreviaRevisao sincronizacaoPrevia,
        FiltroAuditoriaLinha filtroAuditoria,
        PreparadorFalaRevisao preparadorFala,
        RemovedorItalico removedorItalico,
        DetectorRetraducaoEmMassaService detectorRetraducaoEmMassa,
        PreparadorReferenciaRevisao preparador,
        ResumoAlteracaoPorEstilo resumoPorEstilo,
        ApresentacaoFalaSuspeita apresentacao
    ) {
        this.resumoPorEstilo = resumoPorEstilo;
        this.apresentacao = apresentacao;
        this.persistencia = persistencia;
        this.relatorio = relatorio;
        this.triagemFala = triagemFala;
        this.cadeiaCorrecao = cadeiaCorrecao;
        this.resolvedorArtefatos = resolvedorArtefatos;
        this.sincronizacaoPrevia = sincronizacaoPrevia;
        this.filtroAuditoria = filtroAuditoria;
        this.preparadorFala = preparadorFala;
        this.removedorItalico = removedorItalico;
        this.detectorRetraducaoEmMassa = detectorRetraducaoEmMassa;
        this.preparador = preparador;
    }

    /**
     * Valida a pasta informada antes de iniciar a revisão (API/CLI).
     * Retorna mensagem de erro quando a pasta não contém legendas .ass/.ssa.
     */
    public Optional<String> validarPastaEntrada(Path pasta) {
        if (pasta == null || pasta.toString().isBlank()) {
            return Optional.of("Pasta com legendas traduzidas em português (.ass) é obrigatória.");
        }
        if (!Files.isDirectory(pasta)) {
            return Optional.of("Pasta não encontrada: " + pasta.toAbsolutePath());
        }

        try (Stream<Path> stream = Files.list(pasta)) {
            List<Path> arquivos = stream.filter(Files::isRegularFile).toList();
            if (arquivos.stream().anyMatch(resolvedorArtefatos::temExtensaoSuportada)) {
                return Optional.empty();
            }

            long cacheJson = arquivos.stream()
                .filter(p -> p.getFileName().toString().endsWith(".cache.json"))
                .count();
            String abs = pasta.toAbsolutePath().toString().replace('\\', '/').toLowerCase();
            boolean pareceCache = cacheJson > 0
                || abs.contains("/cache/")
                || abs.endsWith("/cache");

            if (pareceCache) {
                return Optional.of(
                    "Esta pasta parece ser de CACHE ("
                        + cacheJson + " arquivo(s) .cache.json, nenhum .ass/.ssa). "
                        + "Informe a pasta com os arquivos de legenda traduzidos (.ass), por exemplo: "
                        + "E:\\animes\\DANMACHI\\temporada_5\\legendas_extraidas_ass.");
            }
            int srt = resolvedorArtefatos.foraDoAlcance(arquivos).srt();
            return Optional.of("Nenhum arquivo .ass/.ssa encontrado em: " + pasta.toAbsolutePath()
                + (srt > 0 ? ". Há " + srt + " legenda(s) _PT-BR.srt nela, e a 3.1 só lê .ass e .ssa." : ""));
        } catch (IOException e) {
            return Optional.of("Erro ao ler pasta: " + e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mantém o contrato histórico da revisão Google e
     * delega ao fluxo completo com sincronização prévia do cache corrigido.
     *
     * <p>INVARIANTES DO DOMÍNIO: somente arquivos PT-BR suportados entram no
     * lote; a fila respeita interrupção e toda sobrescrita cria backup.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta inválida devolve resultado vazio;
     * falha de listagem lança exceção de domínio sem alterar legendas.
     *
     * @param pastaLegendasPt pasta com arquivos .ass/.ssa já traduzidos
     * @param pastaLegendasEn pasta opcional com originais em inglês
     * @param pastaCache pasta de cache; padrão {@code cache}
     * @param pastaSaida pasta opcional de saída; padrão sobrescreve PT com backup
     */
    public ResultadoRevisaoLegendas executar(
        Path pastaLegendasPt,
        Path pastaLegendasEn,
        Path pastaCache,
        Path pastaSaida
    ) {
        return executar(pastaLegendasPt, pastaLegendasEn, pastaCache, pastaSaida,
            ModoRevisaoLegendas.GOOGLE, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: executa a revisão em lote no modo Google ou LLM,
     * incluindo a sincronização prévia das correções confirmadas no cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: somente arquivos PT-BR suportados entram no
     * lote; o modo Google não corrige concordância reservada à lore local.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta inválida devolve resultado vazio;
     * falha de listagem lança exceção de domínio sem alterar legendas.
     */
    public ResultadoRevisaoLegendas executar(
        Path pastaLegendasPt,
        Path pastaLegendasEn,
        Path pastaCache,
        Path pastaSaida,
        ModoRevisaoLegendas modo,
        String contextoId
    ) {
        return executar(pastaLegendasPt, pastaLegendasEn, pastaCache, pastaSaida,
            modo, contextoId, ModoReferenciaRevisao.AMBOS);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: executa a revisão em lote escolhendo a fonte de
     * referência — EN + cache (AMBOS) ou somente o cache com vínculo seguro (CACHE).
     *
     * <p>INVARIANTES DO DOMÍNIO: em CACHE, cada fala só recebe referência de uma
     * entrada de cache que casa com segurança; as demais viram SEM_REFERÊNCIA_SEGURA
     * e são revisadas sem proteção semântica, nunca comparadas em silêncio.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta inválida devolve resultado vazio;
     * falha de listagem lança exceção de domínio sem alterar legendas. Legenda que
     * não abre ou não grava vira falha daquele arquivo: nada dele é gravado, e os
     * outros seguem. Obra desconhecida ou incompatível encerra o lote, porque
     * vale para todos os arquivos. Encerrado por ela ou pela pessoa, o lote ainda
     * imprime o resumo, grava o relatório e diz pelo nome o que não foi verificado.
     */
    public ResultadoRevisaoLegendas executar(
        Path pastaLegendasPt,
        Path pastaLegendasEn,
        Path pastaCache,
        Path pastaSaida,
        ModoRevisaoLegendas modo,
        String contextoId,
        ModoReferenciaRevisao referencia
    ) {
        long inicioMs = System.currentTimeMillis();
        if (modo == ModoRevisaoLegendas.LLM_CONCORDANCIA) {
            out("Iniciando revisão de concordância PT-BR (LLM) em legendas: "
                + pastaLegendasPt.toAbsolutePath());
        } else {
            out("Iniciando revisão de legendas traduzidas em: " + pastaLegendasPt.toAbsolutePath());
        }

        if (!Files.isDirectory(pastaLegendasPt)) {
            out(AnsiCores.RED + "Erro: pasta de legendas traduzidas inválida." + AnsiCores.RESET);
            return ResultadoRevisaoLegendas.nadaARevisar(
                "Pasta não encontrada: " + pastaLegendasPt.toAbsolutePath(), ArquivosForaDoAlcance.NENHUM);
        }

        Path pastaEn = pastaLegendasEn != null ? pastaLegendasEn : pastaLegendasPt;
        Path cacheDir = pastaCache != null ? pastaCache : DiretorioBaseKronos.resolver("cache");
        Path saidaDir = pastaSaida != null ? pastaSaida : pastaLegendasPt;
        Path pastaBackup = DiretorioBaseKronos.resolver("backups", "revisao-legendas",
            "revisao_" + LocalDateTime.now().format(TS_BACKUP)).toAbsolutePath().normalize();

        TotaisLoteRevisao lote = new TotaisLoteRevisao();
        List<DetalheRevisao> detalhesRevisao = new ArrayList<>();
        ArquivosForaDoAlcance foraDoAlcance;
        String motivoDaParada = null;

        try (Stream<Path> stream = Files.list(pastaLegendasPt)) {
            List<Path> daPasta = stream
                .filter(Files::isRegularFile)
                .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                .toList();
            List<Path> arquivos = daPasta.stream().filter(resolvedorArtefatos::eArquivoARevisar).toList();
            foraDoAlcance = resolvedorArtefatos.foraDoAlcance(daPasta);

            if (arquivos.isEmpty()) {
                String motivo = porQueNaoHaOQueRevisar(pastaLegendasPt, foraDoAlcance);
                out(AnsiCores.YELLOW + motivo + AnsiCores.RESET);
                ResultadoRevisaoLegendas nada = ResultadoRevisaoLegendas.nadaARevisar(motivo, foraDoAlcance);
                out("Relatório salvo em: " + relatorio.registrar(pastaLegendasPt,
                    System.currentTimeMillis() - inicioMs, nada, 0, 0, 0, modo, contextoId, detalhesRevisao));
                return nada;
            }
            if (foraDoAlcance.total() > 0) {
                out(AnsiCores.YELLOW + "[AVISO] Fora do alcance, não serão revisados: " + foraDoAlcance.descricao()
                    + (foraDoAlcance.parciais() > 0 ? ". Termine a incompleta na 2.3, em Falas sem tradução." : ".")
                    + AnsiCores.RESET);
            }

            out("Originais EN: .ass em " + pastaEn.toAbsolutePath()
                + " (se existir) + cache/ em " + cacheDir.toAbsolutePath());

            for (Path arquivoPt : arquivos) {
                RodadaAtual.arquivo(arquivoPt);
                // Parada cooperativa (botão "Parar" da UI): arquivos já
                // revisados ficaram salvos; os restantes não são tocados.
                if (Thread.currentThread().isInterrupted()) {
                    out(AnsiCores.YELLOW + "Revisão interrompida pelo usuário — "
                        + "arquivos restantes não foram processados." + AnsiCores.RESET);
                    lote.deixarSemVerificar(arquivos.subList(arquivos.indexOf(arquivoPt), arquivos.size()));
                    break;
                }
                int detalhesAntes = detalhesRevisao.size();
                try {
                    lote.somar(processarArquivo(
                        arquivoPt, pastaEn, cacheDir, saidaDir, pastaBackup, modo, referencia,
                        contextoId, detalhesRevisao));
                } catch (ArquivoLegendaException e) {
                    // O que se decidiu para este arquivo não foi ao disco: sai do relatório.
                    detalhesRevisao.subList(detalhesAntes, detalhesRevisao.size()).clear();
                    detalhesRevisao.add(avisarFalhaDoArquivo(arquivoPt, e));
                    lote.somarFalha();
                } catch (RaspagemRevisaoException e) {
                    // A obra errada vale para todos: para aqui, e o que já foi feito ainda vai ao relatório.
                    detalhesRevisao.subList(detalhesAntes, detalhesRevisao.size()).clear();
                    List<Path> faltam = arquivos.subList(arquivos.indexOf(arquivoPt), arquivos.size());
                    lote.deixarSemVerificar(faltam);
                    motivoDaParada = arquivoPt.getFileName() + ": " + RelatorioRevisaoService.mensagemFalha(e);
                    avisarParadaDoLote(motivoDaParada, lote.arquivos(), faltam.size());
                    break;
                }
            }
            RodadaAtual.arquivo(null);
        } catch (IOException e) {
            out(AnsiCores.RED + "Erro ao listar legendas: " + e.getMessage() + AnsiCores.RESET);
            throw new RaspagemRevisaoException("Falha ao listar legendas em: " + pastaLegendasPt, e);
        }

        ResultadoRevisaoLegendas resultado = lote.resultado(foraDoAlcance, motivoDaParada);
        out("Arquivos analisados: " + lote.arquivos());
        if (resultado.arquivosNaoVerificados() > 0) {
            out(AnsiCores.YELLOW + "Arquivos não verificados: " + resultado.arquivosNaoVerificados()
                + ". A revisão foi parada antes deles: " + String.join(", ", resultado.nomesNaoVerificados())
                + AnsiCores.RESET);
        }
        if (resultado.falasNaoVerificadas() > 0) {
            out(AnsiCores.YELLOW + "Falas não verificadas: " + resultado.falasNaoVerificadas()
                + ", do episódio em que a revisão foi parada. O que já estava corrigido nele foi gravado."
                + AnsiCores.RESET);
        }
        if (lote.arquivosComFalha() > 0) {
            out(AnsiCores.RED + "Arquivos com falha: " + lote.arquivosComFalha() + " de " + lote.arquivos()
                + ". Nada foi gravado neles. O motivo de cada um está acima, na linha [FALHA]."
                + AnsiCores.RESET);
        }
        out("Falas auditadas: " + lote.auditadas());
        if (referencia == ModoReferenciaRevisao.CACHE) {
            out("Falas sem referência segura no cache: " + lote.semReferenciaSegura());
        } else if (lote.semReferenciaSegura() > 0) {
            out("Falas sem ligação com a legenda em inglês: " + lote.semReferenciaSegura());
        }
        out("Falas sem original EN (ignoradas): " + lote.semOriginal());
        if (lote.arquivosCegos() > 0) {
            out(AnsiCores.YELLOW + "Arquivos SEM REFERÊNCIA (nenhuma fala comparada): "
                + lote.arquivosCegos() + " de " + lote.arquivos()
                + " — confira se a pasta de legendas em INGLÊS é a certa; sem espelho a revisão "
                + "não tem com o que comparar e não olhou estes arquivos." + AnsiCores.RESET);
        }
        ApresentacaoDoCache.placar(resultado.doCache()).forEach(this::out);
        out("Falas com problemas detectados: " + lote.problemas());
        out("Falas ainda pendentes: " + lote.pendentes());
        if (lote.mantidas() > 0) {
            out(AnsiCores.CYAN + AutoriaDaFala.resumoDeMantidas(lote.mantidas()) + AnsiCores.RESET);
        }
        if (modo == ModoRevisaoLegendas.LLM_CONCORDANCIA) {
            out("Falas corrigidas via LLM e salvas: " + lote.corrigidas());
        } else {
            out("Falas corrigidas via Google e salvas: " + lote.corrigidas());
        }
        out("Relatório salvo em: " + relatorio.registrar(
            pastaLegendasPt, System.currentTimeMillis() - inicioMs, resultado, lote.auditadas(),
            lote.semOriginal(), lote.italicoRemovido(), modo, contextoId, detalhesRevisao));
        return resultado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz por que a pasta não tem nada que a 3.1 possa revisar, em vez de chamá-la de vazia.
     * <p>INVARIANTES DO DOMÍNIO: a frase da tradução incompleta é a mesma da Revisão de Concordância.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não pôde ser lida sai com o erro da leitura.
     */
    private String porQueNaoHaOQueRevisar(Path pasta, ArquivosForaDoAlcance foraDoAlcance) {
        if (foraDoAlcance.parciais() > 0 && foraDoAlcance.srt() == 0) {
            return "Só há tradução incompleta (.parcial) em " + pasta + ". Termine na 2.3, em Falas sem tradução";
        }
        return validarPastaEntrada(pasta).orElseGet(() -> "Nenhuma legenda traduzida (_PT-BR.ass ou _PT-BR.ssa) em "
            + pasta + (foraDoAlcance.total() > 0 ? ". Fora do alcance: " + foraDoAlcance.descricao() : ""));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz em que arquivo o lote parou, por quê, o que já foi feito e quantos faltam.
     * <p>INVARIANTES DO DOMÍNIO: a linha começa por {@code [ERRO]}, que é o que a tela mostra como aviso; sai numa
     * linha só. O motivo já traz o que fazer com a obra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só imprime; nunca lança.
     */
    private void avisarParadaDoLote(String motivo, int revisados, int faltam) {
        out(AnsiCores.RED + TextoEmUmaLinha.semControles("[ERRO] A revisão parou em " + motivo
            + (motivo.endsWith(".") ? "" : ".") + " Nada deste arquivo foi gravado. Arquivos que já tinham terminado: "
            + revisados + ". Faltam " + faltam + ", contando este. Resolva isso e rode de novo.") + AnsiCores.RESET);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz qual legenda não foi revisada, por quê e o que fazer, e registra a falha no
     * relatório.
     * <p>INVARIANTES DO DOMÍNIO: sai numa linha só, com o caminho do arquivo que não abriu ou não gravou e o
     * erro que o disco deu.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro sem mensagem sai com o nome dele, nunca em branco.
     */
    private DetalheRevisao avisarFalhaDoArquivo(Path arquivoPt, ArquivoLegendaException erro) {
        String motivo = RelatorioRevisaoService.mensagemFalha(erro)
            + (erro.getCause() instanceof Exception causa
                ? " (" + causa.getClass().getSimpleName() + ": " + RelatorioRevisaoService.mensagemFalha(causa) + ")" : "");
        out(AnsiCores.RED + TextoEmUmaLinha.semControles("  [FALHA] " + arquivoPt.getFileName()
            + " não foi revisado. Nada dele foi gravado: a legenda ficou como estava, e os outros arquivos seguem. "
            + "Motivo: " + motivo + ". O que fazer: confira se a legenda em português e a em inglês deste episódio "
            + "abrem e se nenhuma está aberta em outro programa; depois rode de novo.") + AnsiCores.RESET);
        return new DetalheRevisao(arquivoPt.getFileName().toString(), -1, "ARQUIVO", "FALHA_ARQUIVO",
            List.of("Legenda que não abriu ou não gravou"), motivo, null, null, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra, a cada arquivo GRAVADO, quantas linhas mudaram e em que
     * estilos — e grita se alguma for musical, porque nenhuma podia ser.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code NaoComparavel} é impresso como AVISO, nunca omitido;
     * "não consegui comparar" e "nada mudou" têm de sair diferentes na tela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só imprime; nunca interfere na gravação, que já
     * aconteceu.
     */
    private void imprimirResumoPorEstilo(
        List<EventoLegenda> antes, List<EventoLegenda> depois) {
        ResumoAlteracaoPorEstilo.Resumo resumo = resumoPorEstilo.comparar(antes, depois);
        if (resumo instanceof ResumoAlteracaoPorEstilo.Resumo.NaoComparavel nc) {
            out(AnsiCores.YELLOW + "  [ESTILOS] não foi possível conferir o que mudou: "
                + nc.motivo() + AnsiCores.RESET);
            return;
        }
        ResumoAlteracaoPorEstilo.Resumo.Comparado c =
            (ResumoAlteracaoPorEstilo.Resumo.Comparado) resumo;
        if (c.total() == 0) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (ResumoAlteracaoPorEstilo.LinhaEstilo linha : c.porEstilo()) {
            if (!sb.isEmpty()) sb.append(" · ");
            sb.append(linha.estilo()).append(' ').append(linha.quantidade());
            if (linha.musical()) sb.append(" (MÚSICA)");
        }
        String corpo = "  [ESTILOS] " + c.total() + " linha(s) alterada(s): " + sb;
        if (c.totalMusical() > 0) {
            out(AnsiCores.RED + corpo + AnsiCores.RESET);
            out(AnsiCores.RED + "  [ESTILOS] " + c.totalMusical()
                + " em estilo MUSICAL — esta tela veta música. A letra deveria ter ficado como "
                + "está no espelho em inglês até a 4.1 tratá-la. Confira o backup."
                + AnsiCores.RESET);
        } else {
            out(AnsiCores.CYAN + corpo + AnsiCores.RESET);
        }
    }

    private void out(String mensagem) {
        System.out.println(mensagem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala continua no PRÓXIMO evento? (frase partida ENTRE eventos, não por
     * {@code \N} dentro de um). É o sinal que impede a rota espelho de "completar" um pedaço cortado
     * com conteúdo inventado — medido no Unicorn ep22, "...that affects" virou "afeta profundamente".
     *
     * <p>INVARIANTES DO DOMÍNIO: CONSERVADOR de propósito — só afirma continuação quando o atual NÃO
     * termina em pontuação terminal E o próximo começa em letra minúscula. Assim uma frase completa
     * ("...world.") nunca é confundida, e um começo de frase nova (maiúscula) também não. O viés é
     * NÃO marcar: falso negativo deixa a fala seguir o fluxo normal; falso positivo só a preserva em
     * inglês (honesto), nunca corrompe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer lado nulo/vazio devolve {@code false}.
     */
    static boolean continuaNoProximoEvento(String enAtual, String enProximo) {
        if (enAtual == null || enProximo == null) {
            return false;
        }
        String a = visivelSimples(enAtual);
        String p = visivelSimples(enProximo);
        if (a.isEmpty() || p.isEmpty()) {
            return false;
        }
        char ultimo = a.charAt(a.length() - 1);
        if (".!?…\"»)]".indexOf(ultimo) >= 0) {
            return false;
        }
        char primeiro = p.charAt(0);
        return Character.isLetter(primeiro) && Character.isLowerCase(primeiro);
    }

    /** Texto visível de uma linha ASS: sem blocos {...}, sem \N e sem \h, aparado. */
    private static String visivelSimples(String texto) {
        return texto.replaceAll("\\{[^}]*\\}", "")
            .replace("\\N", " ")
            .replace("\\h", " ")
            .trim();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: leva uma decisão já tomada até a legenda — narra ao operador e registra
     * na sessão do arquivo. É o único lugar onde um desfecho de fala vira efeito.
     *
     * <p>INVARIANTES DO DOMÍNIO: narra ANTES de aplicar, porque a mensagem descreve o que está
     * prestes a acontecer com a linha. O {@code switch} é exaustivo e SEM {@code default}: um quarto
     * desfecho em {@link DecisaoFala} tem de quebrar a compilação aqui, e não cair num ramo genérico
     * que manteria a fala em silêncio. Ver em {@link DecisaoFala} por que "parar o arquivo" não é um
     * desfecho de fala.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não faz I/O de arquivo e não lança; toda gravação acontece
     * depois, uma vez, quando o documento inteiro está montado.
     */
    private void aplicar(SessaoRevisaoArquivo sessao, EventoLegenda evento, DecisaoFala decisao) {
        decisao.avisosAoOperador().forEach(this::out);
        switch (decisao) {
            case DecisaoFala.Manter ignorado -> sessao.manter(evento);
            case DecisaoFala.Pendente ignorado -> sessao.pendente(evento);
            // A REGRA DO ITALICO tambem na CORRECAO, e nao so no saneamento de entrada.
            // Achado na corrida do 0080 em 22/08/2026: a linha 10 do ep01 teve o italico
            // removido pelo preparador, foi ao Google por estar em ingles, e VOLTOU com a tag:
            //   referencia EN : {\i1}We'll land at 1500 hours, as planned.
            //   PT corrigido  : {\i1}Aterraremos as 15h00, conforme planeado.
            // Das 144 falas que a corrida limpou, UMA voltou suja — exatamente a corrigida.
            // O ponto e este porque LLM, Google e determinístico desembocam todos aqui.
            case DecisaoFala.Corrigir corrigir ->
                sessao.corrigir(evento, removedorItalico.remover(corrigir.texto()));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz qual tradução do cache ficou fora da legenda, por quê, e o que fazer se ela
     * estiver certa.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por fala; o texto citado sai numa linha só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma recusada não imprime nada.
     */
    private void avisarRecusadas(Path arquivoPt, Map<Integer, String> recusadas, List<EntradaCache> entradas) {
        for (EntradaCache entrada : entradas) {
            String motivo = recusadas.get(entrada.indice());
            if (motivo != null) {
                out(AnsiCores.YELLOW + TextoEmUmaLinha.semControles("  [CACHE/RECUSADA] " + arquivoPt.getFileName()
                    + ", evento " + entrada.indice() + ": a tradução do cache não foi levada à legenda. Motivo: "
                    + motivo + (motivo.endsWith(".") ? "" : ".") + " Tradução: \"" + entrada.traduzido() + "\". Original: \"" + entrada.original()
                    + "\". A fala fica como está na legenda e segue para a correção desta tela.") + AnsiCores.RESET);
            }
        }
        if (!recusadas.isEmpty()) {
            out(AnsiCores.YELLOW + "  O que fazer: se a tradução do cache estiver certa, ponha nela "
                + "\"origem\" : \"REVISAO_HUMANA\" no arquivo do cache e rode de novo." + AnsiCores.RESET);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sincroniza uma legenda com o cache corrigido mais
     * recente e aplica a revisão linguística correspondente ao modo selecionado.
     *
     * <p>INVARIANTES DO DOMÍNIO: cache vazio nunca apaga fala; a proveniência
     * define a lore; cache mais antigo nunca sobrescreve revisão posterior;
     * qualquer gravação cria backup e preserva tempos, estilos e estrutura ASS;
     * a fala igual à que uma pessoa revisou no cache do episódio só passa pela
     * limpeza de formato: nem regra, nem modelo, nem Google mudam o texto dela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceções de leitura/escrita interrompem
     * o arquivo atual sem produzir uma substituição parcial; quem chama segue para
     * o próximo.
     */
    private SessaoRevisaoArquivo processarArquivo(
        Path arquivoPt,
        Path pastaLegendasEn,
        Path cacheDir,
        Path saidaDir,
        Path pastaBackup,
        ModoRevisaoLegendas modo,
        ModoReferenciaRevisao referencia,
        String contextoFallback,
        List<DetalheRevisao> detalhesRevisao
    ) {
        SessaoRevisaoArquivo sessao = new SessaoRevisaoArquivo();
        sessao.contarArquivo();
        out("\nAnalisando legenda: " + arquivoPt.getFileName());

        PreparacaoReferencia preparacao = preparador.preparar(
            arquivoPt, pastaLegendasEn, cacheDir, referencia, contextoFallback);
        if (preparacao instanceof PreparacaoReferencia.Bloqueada bloqueada) {
            sessao.contarProblemas(bloqueada.problemas());
            sessao.contarPendentes(bloqueada.pendentes());
            return sessao;
        }
        PreparacaoReferencia.Pronta pronta = (PreparacaoReferencia.Pronta) preparacao;
        DocumentoLegenda documentoPt = pronta.documento();
        // A foto do arquivo COMO VEIO DO DISCO, tirada antes da ponte do cache. É contra ela que
        // o resumo por estilo compara — comparar depois da ponte deixaria de fora exatamente o
        // caminho que reescreveu 687 linhas de Song ENG no 08th em 17/08/2026.
        List<EventoLegenda> eventosDoDisco = List.copyOf(documentoPt.eventos());
        Path cachePath = pronta.cachePath();
        List<EntradaCache> entradasCache = pronta.entradasCache();
        FalasRevisadas revisadas = new FalasRevisadas(entradasCache);
        ContextoRevisao contexto = pronta.contexto();
        Path arquivoEn = pronta.arquivoEn();
        Map<Integer, String> originaisPorIndice = pronta.originaisPorIndice();
        Map<String, String> originalPorTraduzido = pronta.originalPorTraduzido();
        Set<Integer> indicesSemReferenciaSegura = pronta.indicesSemReferenciaSegura();
        // Fala sem vinculo seguro e PENDENCIA: nao ha "conclusao com sucesso" enquanto restar
        // fala que ninguem comparou. Em AMBOS o conjunto so tem fala quando a legenda em ingles
        // tem outra quantidade de linhas.
        sessao.contarSemReferenciaSegura(indicesSemReferenciaSegura.size());
        sessao.contarPendentes(indicesSemReferenciaSegura.size());

        SincronizacaoPreviaRevisao.Resultado sincronizacao = sincronizacaoPrevia.sincronizar(
            documentoPt, entradasCache, cachePath, arquivoPt, contexto, pronta.indicesConferidos());
        if (sincronizacao.frescor() == FrescorCache.INDETERMINADO) {
            out(AnsiCores.YELLOW + "  Aviso: não foi possível comparar cache e legenda; "
                + "sincronização automática desativada." + AnsiCores.RESET);
        }
        boolean sincronizarCache = sincronizacao.sincronizou();
        documentoPt = sincronizacao.documento();
        int sincronizadasNesteArquivo = sincronizacao.total();
        if (sincronizadasNesteArquivo > 0) {
            sessao.marcarModificado();
        }
        String nome = arquivoPt.getFileName().toString();
        ApresentacaoDoCache.linhas(nome, sincronizacao.comparadas(), sincronizarCache).forEach(this::out);
        detalhesRevisao.addAll(ApresentacaoDoCache.detalhes(nome, sincronizacao.comparadas()));
        sessao.contarDoCache(FalasDoCache.de(sincronizacao.comparadas()));
        // No modo Cache estas falas já saíram na tela como SEM_REFERÊNCIA_SEGURA.
        if (referencia == ModoReferenciaRevisao.AMBOS && !sincronizacao.indicesSemConferencia().isEmpty()) {
            out(AnsiCores.YELLOW + "  [CACHE] " + sincronizacao.indicesSemConferencia().size()
                + " fala(s) corrigida(s) no cache não foram levadas à legenda, porque não deu para confirmar "
                + "que são destas linhas. Eventos: "
                + ApresentacaoFalaSuspeita.resumirIndices(sincronizacao.indicesSemConferencia())
                + ". O que fazer: informe a pasta com a legenda em inglês que deu origem a esta tradução e "
                + "rode de novo; se a legenda ganhou ou perdeu linhas depois da tradução, corrija essas falas "
                + "nela mesma." + AnsiCores.RESET);
        }
        avisarRecusadas(arquivoPt, sincronizacao.recusadas(), entradasCache);
        if (!sincronizarCache && !sincronizacao.indicesRecuperadosDoOriginal().isEmpty()) {
            out(AnsiCores.YELLOW + "  [RECUPERAÇÃO] O ASS continha "
                + sincronizacao.indicesRecuperadosDoOriginal().size()
                + " fala(s) que haviam voltado exatamente ao inglês. "
                + "As traduções persistentes do cache foram restauradas mesmo com cache mais antigo."
                + AnsiCores.RESET);
            for (Integer indice : sincronizacao.indicesRecuperadosDoOriginal()) {
                out("  [CACHE/RECUPERADO] Evento " + indice + " restaurado do banco de tradução.");
            }
        }

        DiagnosticoRetraducao diagnosticoRetraducao = detectorRetraducaoEmMassa.diagnosticar(
            documentoPt, originaisPorIndice, contexto);
        if (diagnosticoRetraducao.deveBloquear()) {
            Path backup = null;
            if (sincronizadasNesteArquivo > 0) {
                PersistenciaLegendaRevisada.Gravacao gravacao = persistencia.gravar(
                    documentoPt, arquivoPt, saidaDir, pastaBackup);
                backup = gravacao.backup();
                out(AnsiCores.GREEN + "  [RECUPERADO] Traduções disponíveis no cache foram salvas antes do bloqueio."
                    + AnsiCores.RESET);
                if (backup != null) {
                    out(AnsiCores.CYAN + "  Backup anterior: " + backup + AnsiCores.RESET);
                }
            }
            concluirSincronizacao(sincronizacao, cachePath, arquivoPt, saidaDir, backup);
            sessao.contarAuditadas(diagnosticoRetraducao.falasAuditaveis());
            sessao.contarProblemas(diagnosticoRetraducao.falasNaoTraduzidas());
            sessao.contarPendentes(diagnosticoRetraducao.falasNaoTraduzidas());
            out(AnsiCores.RED + "  [BLOQUEADO] A entrada ainda possui "
                + diagnosticoRetraducao.falasNaoTraduzidas() + " de "
                + diagnosticoRetraducao.falasAuditaveis()
                + " falas auditáveis iguais ao inglês. A 3.1 revisa traduções; "
                + "não fará retradução em massa. Traduza de novo na 2.1 ou corrija o cache na 2.3."
                + AnsiCores.RESET);
            detalhesRevisao.add(new DetalheRevisao(
                arquivoPt.getFileName().toString(), -1, "ARQUIVO", "BLOQUEADO_RETRADUCAO_EM_MASSA",
                List.of("Falas iguais ao original acima do limite seguro"),
                diagnosticoRetraducao.falasNaoTraduzidas() + " de "
                    + diagnosticoRetraducao.falasAuditaveis() + " falas auditáveis",
                null, null, null));
            return sessao;
        }

        // Quantas falas eram só nome/termo da lore. CONTADAS, não narradas: uma linha por evento
        // rendia 1.053 mensagens de "nada aconteceu" numa corrida do Zeta, e elas enterravam os
        // 10 achados que pediam ação. Paulo, 17/08/2026: "por isso me confundia".
        int soTermoCanonico = 0;
        int italicoRemovido = 0;
        boolean interrompido = false;
        // #1 (2026-09-15): quais eventos são um FRAGMENTO continuado no evento seguinte. É uma
        // propriedade do DOCUMENTO (dois eventos vizinhos), calculada uma vez aqui, onde o .ass
        // inteiro está à mão — a cadeia de correção vê uma fala por vez e não teria como saber.
        java.util.Set<Integer> indicesFragmentoCrossEvento = new java.util.HashSet<>();
        List<EventoLegenda> eventosOrdenados = documentoPt.eventos();
        for (int i = 0; i + 1 < eventosOrdenados.size(); i++) {
            EventoLegenda atual = eventosOrdenados.get(i);
            String enAtual = originaisPorIndice.get(atual.indice());
            String enProximo = originaisPorIndice.get(eventosOrdenados.get(i + 1).indice());
            if (continuaNoProximoEvento(enAtual, enProximo)) {
                indicesFragmentoCrossEvento.add(atual.indice());
            }
        }
        for (EventoLegenda evento : documentoPt.eventos()) {
            // Parada cooperativa no meio do arquivo: as falas restantes entram
            // sem alteração e o que já foi corrigido é gravado normalmente.
            if (interrompido || Thread.currentThread().isInterrupted()) {
                if (!interrompido) {
                    out("  " + AnsiCores.YELLOW
                        + "[STOP] Interrompido pelo usuário — falas restantes mantidas como estão."
                        + AnsiCores.RESET);
                    interrompido = true;
                }
                if (!filtroAuditoria.deveIgnorarLinha(evento)
                        && !indicesSemReferenciaSegura.contains(evento.indice())) {
                    sessao.contarNaoVerificada();
                }
                sessao.manter(evento);
                continue;
            }
            if (filtroAuditoria.deveIgnorarLinha(evento)) {
                sessao.manter(evento);
                continue;
            }

            // Fala SEM referência segura: já foi contada como pendente antes do laço, e NÃO tem
            // original confiável para comparar — auditá-la aqui a compararia contra nada (ou contra
            // referência insegura). Preserva a fala e não a reprocessa. Antes, no modo LLM, ela caía
            // no fluxo abaixo e era contada como pendente uma SEGUNDA vez (Achado 3, 2026-09-16:
            // problemas=1 mas pendentes=2). No modo Ambos ela ainda passa pela limpeza de formato
            // logo abaixo, que não depende do inglês e já valia para toda fala.
            boolean semReferenciaSegura = indicesSemReferenciaSegura.contains(evento.indice());
            if (semReferenciaSegura && referencia == ModoReferenciaRevisao.CACHE) {
                sessao.manter(evento);
                continue;
            }

            // Localiza o original EN ANTES de consertar as chaves: a busca por
            // texto traduzido usa o texto como está no cache (pré-correção), e é o
            // original que diz se a nota {...} é dele.
            // A ORDEM (original EN antes do conserto das chaves) e a GUARDA de esvaziamento
            // moraram aqui e agora vivem no preparador, com o porque escrito.
            PreparadorFalaRevisao.FalaPreparada preparo = preparadorFala.preparar(
                evento, originaisPorIndice, originalPorTraduzido);
            evento = preparo.evento();
            String textoNormalizado = preparo.textoAnterior();
            String originalEn = preparo.originalEn();
            boolean temOriginalEn = preparo.temOriginalEn();
            if (preparo.karaokeCorrigido()) {
                sessao.contarCorrecaoJaAplicada();
                out("  -> Nota entre chaves voltou a ser a do inglês na linha " + evento.indice() + ":");
                out("     De : " + TextoEmUmaLinha.semControles(textoNormalizado));
                out("     Para: " + TextoEmUmaLinha.semControles(evento.texto()));
            } else if (preparo.karaokeRecusadoPorEsvaziamento()) {
                out("  [GUARDA] Linha " + evento.indice()
                    + " preservada: o saneamento de tags esvaziaria a fala \""
                    + TextoEmUmaLinha.semControles(textoNormalizado) + "\".");
            }
            if (!preparo.textoForaDoIngles().isEmpty()) {
                out("  " + AnsiCores.YELLOW + "[AVISO] Linha " + evento.indice() + ": \""
                    + TextoEmUmaLinha.semControles(String.join(" ", preparo.textoForaDoIngles()))
                    + "\" está entre chaves, não aparece na tela e não existe no inglês. Se for parte da fala, "
                    + "tire as chaves na legenda." + AnsiCores.RESET);
            }
            if (preparo.italicoRemovido()) {
                // VERDE: e alteracao concluida na legenda. Padrao de cores do Paulo (17/08):
                // verde = traduzida/resolvida, amarelo = pendente, vermelho = erro.
                italicoRemovido++;
                sessao.contarItalicoRemovido();
                out("  -> " + AnsiCores.GREEN + "Italico removido" + AnsiCores.RESET
                    + " na linha " + evento.indice() + " [" + evento.estilo() + "]");
            }

            if (semReferenciaSegura) {
                sessao.manter(evento);
                continue;
            }

            String traducaoAtual = evento.texto();
            if (!temOriginalEn) {
                sessao.contarSemOriginal();
                if (modo != ModoRevisaoLegendas.LLM_CONCORDANCIA) {
                    sessao.manter(evento);
                    continue;
                }
            }

            sessao.contarAuditada();

            // "Está errado?" — pergunta semântica, depois de o filtro já ter dito que é diálogo.
            TriagemFalaSuspeita.Resultado triagem = triagemFala.triar(
                evento, originalEn, traducaoAtual, temOriginalEn, contexto);
            if (triagem instanceof TriagemFalaSuspeita.Resultado.Dispensada dispensada) {
                if (dispensada.somenteTermoCanonico()) {
                    soTermoCanonico++;
                }
                aplicar(sessao, evento, dispensada.decisao());
                continue;
            }
            ResultadoDeteccaoConcordancia auditoria =
                ((TriagemFalaSuspeita.Resultado.Suspeita) triagem).auditoria();

            // A revisao da pessoa vence qualquer fonte de correcao: a tela diz o que estranhou e segue.
            if (revisadas.contem(originalEn, textoNormalizado)) {
                sessao.manterRevisada(evento);
                out("  " + AnsiCores.CYAN + AutoriaDaFala.avisoDeMantida(
                    arquivoPt.getFileName() + ", evento " + evento.indice(),
                    String.join("; ", auditoria.motivos()), originalEn, traducaoAtual) + AnsiCores.RESET);
                detalhesRevisao.add(new DetalheRevisao(arquivoPt.getFileName().toString(), evento.indice(),
                    evento.estilo(), "MANTIDA_REVISAO", auditoria.motivos(),
                    "Uma pessoa revisou esta fala no cache; a tela não a troca.", originalEn, traducaoAtual, null));
                continue;
            }

            sessao.contarProblema();

            apresentacao.linhas(evento.indice(), evento.estilo(), originalEn, traducaoAtual,
                auditoria.motivos()).forEach(this::out);

            // As fontes de correção, da mais barata para a mais cara. A cadeia sabe a ordem e o
            // porquê dela; aqui só se registra a evidência e se aplica o desfecho.
            CadeiaCorrecaoFala.Tentativa tentativa = cadeiaCorrecao.decidir(
                sessao,
                new CadeiaCorrecaoFala.FalaSuspeita(
                    evento, originalEn, traducaoAtual, temOriginalEn, auditoria,
                    indicesFragmentoCrossEvento.contains(evento.indice())),
                arquivoPt.getFileName().toString(), modo, contexto);
            detalhesRevisao.addAll(tentativa.evidencias());
            aplicar(sessao, evento, tentativa.decisao());
        }

        if (soTermoCanonico > 0) {
            out("  " + AnsiCores.DIM + "[LORE] " + soTermoCanonico
                + " fala(s) eram só nome/termo canônico e não foram à IA." + AnsiCores.RESET);
        }

        // AGREGADO, uma linha por arquivo. A narracao por linha ja saiu acima; esta e a que o
        // operador le no fim e a que entra no relatorio. Zero NAO e impresso: arquivo sem
        // italico nao precisa de linha dizendo que nada aconteceu — foi essa poluicao (1.053
        // mensagens de "nada aconteceu" numa corrida do Zeta) que enterrou os 10 achados reais.
        if (italicoRemovido > 0) {
            out("  " + AnsiCores.GREEN + "[ITALICO] " + italicoRemovido
                + " fala(s) tiveram o itálico removido." + AnsiCores.RESET);
        }

        Path backup = null;
        if (sessao.modificado()) {
            DocumentoLegenda revisado = new DocumentoLegenda(
                documentoPt.cabecalho(),
                sessao.eventos(),
                documentoPt.quebraDeLinha(),
                documentoPt.comBom()
            );
            PersistenciaLegendaRevisada.Gravacao gravacao = persistencia.gravar(
                revisado, arquivoPt, saidaDir, pastaBackup);
            backup = gravacao.backup();
            imprimirResumoPorEstilo(eventosDoDisco, revisado.eventos());
            out(AnsiCores.GREEN + "  [OK] sincronizadas=" + sincronizadasNesteArquivo
                + ", revisadas=" + sessao.corrigidas()
                + ", italico=" + italicoRemovido
                + ". Salvo em: " + gravacao.destino().getFileName() + AnsiCores.RESET);
            if (backup != null) {
                out(AnsiCores.CYAN + "  Backup anterior: " + backup + AnsiCores.RESET);
            }
        } else if (sessao.problemas() > 0) {
            out(AnsiCores.YELLOW + "  Problemas encontrados, mas nenhuma correção aplicada."
                + AnsiCores.RESET);
        } else if (sessao.ficouCego()) {
            out(AnsiCores.YELLOW + "  -> Nenhuma fala auditada ("
                + sessao.semOriginal() + " ignoradas por falta de original EN)." + AnsiCores.RESET);
        } else if (sessao.mantidas() > 0) {
            out("  -> Nenhuma fala trocada neste arquivo (" + sessao.auditadas() + " falas auditadas).");
        } else {
            out("  -> Nenhum problema detectado neste arquivo ("
                + sessao.auditadas() + " falas auditadas).");
        }
        concluirSincronizacao(sincronizacao, cachePath, arquivoPt, saidaDir, backup);
        return sessao;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a legenda já no disco, avisa das falas que entraram sem registro para comparar e
     * acerta o registro da última publicação com o que a legenda e o cache têm iguais.
     *
     * <p>INVARIANTES DO DOMÍNIO: só se chama depois da gravação, ou quando não havia o que gravar: registro à
     * frente da legenda faria a fala antiga parecer correção de alguém. Com outra pasta de saída o registro não
     * muda, porque a legenda que ele descreve também não mudou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro que não grava vira aviso; a revisão deste arquivo já está feita.
     *
     * @param copia a legenda de antes, ou {@code null} quando nada foi gravado nesta pasta
     */
    private void concluirSincronizacao(SincronizacaoPreviaRevisao.Resultado sincronizacao, Path cachePath,
            Path arquivoPt, Path saidaDir, Path copia) {
        ApresentacaoDoCache.semRegistro(arquivoPt, sincronizacao.comparadas(), copia).forEach(this::out);
        if (PersistenciaLegendaRevisada.sobrescreve(arquivoPt, saidaDir.resolve(arquivoPt.getFileName()))) {
            sincronizacaoPrevia.anotarNoRegistro(sincronizacao, cachePath, arquivoPt).ifPresent(causa ->
                out(ApresentacaoDoCache.registroNaoAcertado(arquivoPt.getFileName().toString(), causa)));
        }
    }
}

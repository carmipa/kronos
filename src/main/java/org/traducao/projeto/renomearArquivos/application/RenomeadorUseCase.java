package org.traducao.projeto.renomearArquivos.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.core.util.ArquivoAtomicoUtil;
import org.traducao.projeto.core.util.DuracaoUtil;
import org.traducao.projeto.renomearArquivos.domain.OperacaoRenomeacao;
import org.traducao.projeto.renomearArquivos.domain.ResultadoRenomeacao;
import org.traducao.projeto.telemetria.TelemetriaService;
import org.traducao.projeto.core.presentation.web.LogStreamService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: padroniza nomes de vídeos e legendas de uma pasta local,
 * oferecendo pré-visualização, aplicação segura e reversão persistente.
 *
 * <p>INVARIANTES DO DOMÍNIO: extensões são preservadas; nenhum destino pode sair
 * da pasta escolhida; arquivos existentes nunca são sobrescritos; cada pasta
 * admite uma operação por vez; toda aplicação começa com manifesto recuperável.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: itens já concluídos permanecem registrados
 * no manifesto, conflitos são preservados como pendências e nenhuma exceção de
 * validação realiza alterações em disco.
 */
@ApplicationScoped
public class RenomeadorUseCase {
    private static final Logger log = LoggerFactory.getLogger(RenomeadorUseCase.class);
    private static final Path PASTA_UNDO_PROJETO =
        TelemetriaService.resolverPastaArtefatosOperacionais("renomear-arquivos").resolve("undo");
    private static final String PREFIXO_ARQUIVO_UNDO = "kronos_undo_renomeacao_";
    private static final String MARCA_PILHA = ".pilha-";
    private static final String MARCA_AUSENTES = ".ausentes-";
    private static final int TAMANHO_MAXIMO_NOME_PADRAO = 180;

    private static final Pattern TEMPORADA_PATTERN = Pattern.compile(
        "(?i)\\b(?:season|temporada|temp(?:orada)?|s)\\s*[-_. ]?(\\d{1,2})\\b");
    private static final Pattern CONTEUDO_ESPECIAL_PATTERN = Pattern.compile(
        "(?i)(?:^|[\\s._\\-\\[(])(?:NC(?:OP|ED)\\d*|OVA|OAD|SP\\d*|PV\\d*|Menu|Preview|Special)(?=$|[\\s._\\-\\])(])");
    // Temporada 00 é a convenção de tracker para ESPECIAL. Sem isto o "S00E01" virava "S01E01" e
    // tomava o lugar do episódio 1 real: no ZZ o especial de 58 MB ficou com o nome do E01 (1.038 MB),
    // e o 08th MS Team perdeu o E13 para o S00E13 (auditoria de 08/10/2026, achado R2).
    private static final Pattern TEMPORADA_ZERO_PATTERN = Pattern.compile("(?i)\\bS0{1,2}[\\s._]?E\\d{1,4}");
    private static final Pattern CARACTERE_CONTROLE = Pattern.compile("[\\p{Cc}]");
    private static final Pattern TRAVERSAL_CAMINHO = Pattern.compile("(?:^|[/\\\\])\\.\\.(?:[/\\\\]|$)");
    private static final Pattern SEPARADOR_EDITORIAL_INVALIDO_WINDOWS = Pattern.compile("\\s*[:/\\\\|]+\\s*");
    private static final Pattern PONTUACAO_INVALIDA_WINDOWS = Pattern.compile("[<>\"?*]");
    private static final Pattern NOME_RESERVADO_WINDOWS = Pattern.compile(
        "(?i)^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?$");
    private static final Pattern DESCRITOR_TRACK = Pattern.compile("(?i)\\bTrack\\s*([0-9]+)\\b");
    private static final Pattern DESCRITOR_IDIOMA = Pattern.compile(
        "(?i)(?:^|[\\s._-])(PT[-_ ]?BR|PTBR|ENG(?:LISH)?|EN|FORCED|SIGNS)(?=$|[\\s._-])");

    private static final List<String> EXTENSOES_VIDEO = List.of(
        ".mkv", ".mp4", ".avi", ".webm", ".mov", ".m4v", ".wmv", ".flv", ".ts");
    private static final List<String> EXTENSOES_LEGENDA = List.of(
        ".ass", ".ssa", ".srt", ".vtt", ".sub", ".idx", ".sup");
    private static final ConcurrentMap<String, ReentrantLock> BLOQUEIOS_POR_PASTA = new ConcurrentHashMap<>();

    @Inject
    ObjectMapper objectMapper;

    @Inject
    TelemetriaService telemetriaService;

    @Inject
    LogStreamService logStream;

    /**
     * PROPÓSITO DE NEGÓCIO: mantém compatibilidade com consumidores que precisam
     * somente da lista do dry-run, usando temporada inferida ou temporada 1.
     *
     * <p>INVARIANTES DO DOMÍNIO: não altera nenhum arquivo e devolve apenas
     * destinos validados dentro da pasta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança erro de validação ou conflito de
     * operação antes de modificar o disco.
     */
    public List<OperacaoRenomeacao.ItemRenomeado> simularRenomeacao(Path pasta, String nomePadrao) {
        return simularComResultado(pasta, nomePadrao, null).itens();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: calcula e relata todo o plano de renomeação sem
     * alterar a coleção de mídia.
     *
     * <p>INVARIANTES DO DOMÍNIO: a temporada fica entre 1 e 99; conflitos e
     * arquivos ignorados são contabilizados, nunca sobrescritos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada inválida gera exceção didática;
     * pasta ocupada gera conflito HTTP por meio do controller.
     */
    public ResultadoRenomeacao simularComResultado(Path pasta, String nomePadrao, Integer temporadaSolicitada) {
        Path pastaSegura = validarPasta(pasta);
        String padraoSeguro = validarNomePadrao(nomePadrao);
        int temporada = resolverTemporada(temporadaSolicitada, padraoSeguro);
        return executarComBloqueio(pastaSegura, () -> {
            long inicioMs = System.currentTimeMillis();
            PlanoRenomeacao plano = simularInterno(pastaSegura, padraoSeguro, temporada);
            String status = plano.conflitos() > 0 ? "CONCLUIDO_COM_PENDENCIAS" : "CONCLUIDO";
            String mensagem = "Simulação concluída: " + plano.itens().size() + " arquivo(s) seriam renomeados"
                + (plano.conflitos() > 0 ? "; " + plano.conflitos() + " conflito(s) exigem revisão." : ".");
            logStream.publicarLog("renomear-arquivos", mensagem);
            logStream.publicarLog("renomear-arquivos",
                DuracaoUtil.linhaRelatorioFinal("Renomear Arquivos (simulação)", inicioMs));
            return resultado("SIMULACAO", status, plano, 0, 0, plano.conflitos(), mensagem, plano.itens());
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: aplica o plano com temporada inferida ou padrão 1,
     * preservando a API Java usada pelos testes e integrações existentes.
     *
     * <p>INVARIANTES DO DOMÍNIO: o manifesto precede o primeiro movimento e
     * somente destinos livres são usados.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: retorna status parcial e mantém no
     * manifesto somente os movimentos efetivamente aplicados.
     */
    public ResultadoRenomeacao aplicarRenomeacao(Path pasta, String nomePadrao) {
        return aplicarRenomeacao(pasta, nomePadrao, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: renomeia em lote vídeos e legendas aprovados pelo
     * plano determinístico da opção 13.
     *
     * <p>INVARIANTES DO DOMÍNIO: nenhuma mídia é movida sem manifesto prévio;
     * extensão, pasta e ausência de sobrescrita são verificadas novamente.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: continua nos demais itens, registra
     * falhas na telemetria e conserva undo suficiente para os sucessos.
     */
    public ResultadoRenomeacao aplicarRenomeacao(Path pasta, String nomePadrao, Integer temporadaSolicitada) {
        Path pastaSegura = validarPasta(pasta);
        String padraoSeguro = validarNomePadrao(nomePadrao);
        int temporada = resolverTemporada(temporadaSolicitada, padraoSeguro);
        return executarComBloqueio(pastaSegura,
            () -> aplicarInterno(pastaSegura, padraoSeguro, temporada));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: desfaz a última aplicação conhecida para a pasta,
     * inclusive retomando uma reversão que tenha sido interrompida. Desfeita por
     * inteiro, a aplicação anterior volta a ser a desfazível: desfazer de novo
     * volta mais um passo, até o nome original.
     *
     * <p>INVARIANTES DO DOMÍNIO: o manifesto deve pertencer à mesma pasta; itens
     * já revertidos são reconhecidos; conflitos nunca sobrescrevem originais.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o manifesto só sai do lugar quando todos os
     * itens estiverem resolvidos; arquivo que sumiu da pasta é deixado para trás no
     * segundo pedido, com o manifesto guardado.
     */
    public ResultadoRenomeacao reverterRenomeacao(Path pasta) {
        Path pastaSegura = validarPasta(pasta);
        return executarComBloqueio(pastaSegura, () -> reverterInterno(pastaSegura));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: executa uma aplicação já validada e produz um resumo
     * final adequado ao painel e ao dataset de telemetria.
     *
     * <p>INVARIANTES DO DOMÍNIO: o plano completo é persistido antes do primeiro
     * move; o manifesto final contém somente sucessos ainda reversíveis.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha ao criar o manifesto aborta tudo;
     * falhas por item não eliminam a capacidade de desfazer os sucessos.
     */
    private ResultadoRenomeacao aplicarInterno(Path pasta, String nomePadrao, int temporada) {
        long inicioMs = System.currentTimeMillis();
        logStream.publicarLog("renomear-arquivos", "Iniciando APLICAÇÃO segura em: " + pasta);
        PlanoRenomeacao plano = simularInterno(pasta, nomePadrao, temporada);
        if (plano.itens().isEmpty()) {
            String status = plano.conflitos() > 0 ? "CONCLUIDO_COM_PENDENCIAS" : "SEM_ALTERACOES";
            String mensagem = plano.conflitos() > 0
                ? "Nenhum arquivo renomeado: existem conflitos que precisam ser resolvidos."
                : "Nenhum arquivo precisa ser renomeado.";
            registrarTelemetria("Renomear Arquivos", status, inicioMs, plano, 0, plano.conflitos());
            publicarFinal("Renomear Arquivos (aplicação)", inicioMs, status, 0, plano.conflitos());
            return resultado("APLICACAO", status, plano, 0, 0, plano.conflitos(), mensagem, List.of());
        }

        Path arquivoUndo = resolverArquivoUndo(pasta);
        // O manifesto da aplicação ANTERIOR é empilhado antes de o desta ser gravado. Sem isso a
        // segunda aplicação o sobrescrevia, e o nome original de antes da primeira se perdia
        // para sempre (auditoria de 08/10/2026, R1; real no 86 Part 2). Falha ao empilhar
        // aborta tudo: perder o desfazer anterior é pior que não renomear.
        if (!empilharManifestoVigente(pasta)) {
            String mensagem = "Aplicação abortada: não foi possível preservar o desfazer da aplicação anterior; nenhuma mídia foi alterada.";
            logStream.publicarLog("renomear-arquivos", "[ERRO FATAL] " + mensagem);
            registrarTelemetria("Renomear Arquivos", "FALHOU", inicioMs, plano, 0, 1);
            publicarFinal("Renomear Arquivos (aplicação)", inicioMs, "FALHOU", 0, 1);
            return resultado("APLICACAO", "FALHOU", plano, 0, 1, plano.itens().size(), mensagem, List.of());
        }
        if (!salvarManifesto(pasta, plano.itens(), List.of())) {
            desempilharManifestoAnterior(pasta);
            String mensagem = "Aplicação abortada: não foi possível preparar o manifesto de reversão; nenhuma mídia foi alterada.";
            logStream.publicarLog("renomear-arquivos", "[ERRO FATAL] " + mensagem);
            registrarTelemetria("Renomear Arquivos", "FALHOU", inicioMs, plano, 0, 1);
            publicarFinal("Renomear Arquivos (aplicação)", inicioMs, "FALHOU", 0, 1);
            return resultado("APLICACAO", "FALHOU", plano, 0, 1, plano.itens().size(), mensagem, List.of());
        }
        logStream.publicarLog("renomear-arquivos", "Manifesto preventivo preparado em: " + arquivoUndo);

        List<OperacaoRenomeacao.ItemRenomeado> aplicados = new ArrayList<>();
        int falhas = 0;
        for (int indice = 0; indice < plano.itens().size(); indice++) {
            OperacaoRenomeacao.ItemRenomeado item = plano.itens().get(indice);
            Path origem = resolverDestinoSeguro(pasta, item.nomeOriginal());
            Path destino = resolverDestinoSeguro(pasta, item.nomeNovo());
            logStream.publicarLog("renomear-arquivos", "[RENOMEANDO " + (indice + 1) + "/"
                + plano.itens().size() + "] " + item.nomeOriginal() + " -> " + item.nomeNovo());
            try {
                if (!Files.isRegularFile(origem)) {
                    throw new IOException("arquivo de origem não encontrado ou deixou de ser arquivo regular");
                }
                if (Files.exists(destino)) {
                    throw new IOException("arquivo de destino já existe");
                }
                moverSemSobrescrever(origem, destino);
                aplicados.add(item);
                logStream.publicarLog("renomear-arquivos", "[OK " + (indice + 1) + "/"
                    + plano.itens().size() + "] " + item.nomeNovo());
            } catch (IOException e) {
                falhas++;
                logStream.publicarLog("renomear-arquivos", "[FALHA " + (indice + 1) + "/"
                    + plano.itens().size() + "] " + item.nomeOriginal() + " — " + e.getMessage());
            }
        }

        if (aplicados.isEmpty()) {
            apagarManifesto(arquivoUndo);
            desempilharManifestoAnterior(pasta);
        } else if (!salvarManifesto(pasta, aplicados, List.of())) {
            logStream.publicarLog("renomear-arquivos",
                "[ATENÇÃO] Não foi possível compactar o manifesto; o plano preventivo completo foi preservado e continua reversível.");
        }

        telemetriaService.registrarArquivosSanitizados(aplicados.size());
        int pendentes = falhas + plano.conflitos();
        String status = falhas > 0 ? "CONCLUIDO_COM_FALHAS"
            : plano.conflitos() > 0 ? "CONCLUIDO_COM_PENDENCIAS" : "CONCLUIDO";
        String mensagem = "Renomeação " + status.toLowerCase(Locale.ROOT).replace('_', ' ')
            + ": " + aplicados.size() + " concluído(s), " + falhas + " falha(s), "
            + plano.conflitos() + " conflito(s).";
        registrarTelemetria("Renomear Arquivos", status, inicioMs, plano, aplicados.size(), pendentes);
        publicarFinal("Renomear Arquivos (aplicação)", inicioMs, status, aplicados.size(), pendentes);
        return resultado("APLICACAO", status, plano, aplicados.size(), falhas, pendentes, mensagem, aplicados);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: retoma ou conclui a reversão descrita no manifesto da
     * pasta sem repetir como erro o que já foi revertido.
     *
     * <p>INVARIANTES DO DOMÍNIO: ambos os lados de cada mapeamento permanecem na
     * pasta original e um original existente jamais é substituído; arquivo que não
     * está na pasta só é deixado para trás no segundo pedido, e o manifesto com o
     * nome original dele é guardado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: com item em aberto o manifesto continua
     * inteiro para nova tentativa; pasta em que nenhum arquivo conhecido está não
     * muda manifesto nenhum.
     */
    private ResultadoRenomeacao reverterInterno(Path pasta) {
        long inicioMs = System.currentTimeMillis();
        Path arquivoUndo = resolverArquivoUndo(pasta);
        logStream.publicarLog("renomear-arquivos", "Iniciando REVERSÃO segura em: " + pasta);
        if (!Files.isRegularFile(arquivoUndo)) {
            // Processo interrompido entre apagar o manifesto concluído e desempilhar o anterior:
            // a pilha ainda guarda o desfazer — recupera em vez de dizer que não há o que desfazer.
            desempilharManifestoAnterior(pasta);
        }
        if (!Files.isRegularFile(arquivoUndo)) {
            String mensagem = "Manifesto de reversão não encontrado para esta pasta.";
            publicarFinal("Renomear Arquivos (reversão)", inicioMs, "SEM_MANIFESTO", 0, 0);
            return new ResultadoRenomeacao("REVERSAO", "SEM_MANIFESTO", 0, 0, 0, 0, 0, 0, 0,
                mensagem, List.of(), "");
        }

        OperacaoRenomeacao operacao;
        try {
            operacao = objectMapper.readValue(arquivoUndo.toFile(), OperacaoRenomeacao.class);
            validarProvenienciaManifesto(pasta, operacao);
        } catch (IOException | IllegalArgumentException e) {
            String mensagem = "Manifesto inválido ou incompatível: " + e.getMessage();
            logStream.publicarLog("renomear-arquivos", "[ERRO] " + mensagem);
            publicarFinal("Renomear Arquivos (reversão)", inicioMs, "FALHOU", 0, 1);
            return new ResultadoRenomeacao("REVERSAO", "FALHOU", 0, 0, 0, 0, 0, 1, 1,
                mensagem, List.of(), "");
        }

        List<OperacaoRenomeacao.ItemRenomeado> revertidos = new ArrayList<>();
        List<String> ausentes = new ArrayList<>();
        int jaResolvidos = 0;
        int falhas = 0;
        for (int indice = 0; indice < operacao.itens().size(); indice++) {
            OperacaoRenomeacao.ItemRenomeado item = operacao.itens().get(indice);
            try {
                Path atual = resolverDestinoSeguro(pasta, item.nomeNovo());
                Path original = resolverDestinoSeguro(pasta, item.nomeOriginal());
                boolean existeAtual = Files.exists(atual);
                boolean existeOriginal = Files.exists(original);
                logStream.publicarLog("renomear-arquivos", "[REVERTENDO " + (indice + 1) + "/"
                    + operacao.itens().size() + "] " + item.nomeNovo() + " -> " + item.nomeOriginal());
                if (existeAtual && !existeOriginal) {
                    moverSemSobrescrever(atual, original);
                    revertidos.add(item);
                    logStream.publicarLog("renomear-arquivos", "[REVERTIDO] " + item.nomeOriginal());
                } else if (!existeAtual && existeOriginal) {
                    jaResolvidos++;
                    logStream.publicarLog("renomear-arquivos", "[JÁ REVERTIDO] " + item.nomeOriginal());
                } else if (existeAtual) {
                    falhas++;
                    logStream.publicarLog("renomear-arquivos", "[PENDENTE] " + item.nomeNovo()
                        + " — já existe na pasta um arquivo com o nome original. Tire um dos dois e reverta de novo.");
                } else {
                    ausentes.add(item.nomeNovo());
                    logStream.publicarLog("renomear-arquivos", "[AUSENTE] " + item.nomeNovo()
                        + " — não está na pasta. O nome original era: " + item.nomeOriginal());
                }
            } catch (IOException | IllegalArgumentException e) {
                falhas++;
                logStream.publicarLog("renomear-arquivos", "[FALHA] " + item.nomeNovo() + " — " + e.getMessage());
            }
        }

        boolean pastaCerta = algumConhecidoNaPasta(pasta, operacao.itens());
        boolean encerrada = false;
        String sobreAusentes = "";
        if (ausentes.isEmpty() && falhas == 0) {
            apagarManifesto(arquivoUndo);
            logStream.publicarLog("renomear-arquivos", "Manifesto removido: todos os itens estão nos nomes originais.");
            encerrada = true;
        } else if (!pastaCerta) {
            sobreAusentes = " Nenhum arquivo desta renomeação está na pasta. Se ela mudou de lugar ou a unidade está"
                + " desligada, ponha no lugar e reverta de novo. Nada foi descartado.";
        } else if (falhas == 0 && operacao.ausentesAvisados().containsAll(ausentes)) {
            encerrada = guardarManifestoComAusentes(pasta);
            sobreAusentes = encerrada
                ? " Seguiu sem " + quantos(ausentes.size(), "arquivo que não está", "arquivos que não estão")
                    + " na pasta; o manifesto com os nomes originais continua guardado."
                : "";
        } else if (!ausentes.isEmpty()) {
            sobreAusentes = " " + quantos(ausentes.size(), "arquivo não está", "arquivos não estão") + " mais na pasta."
                + (falhas > 0 ? "" : " Clique em Reverter de novo para seguir sem " + (ausentes.size() == 1 ? "ele." : "eles."));
            if (!salvarManifesto(pasta, operacao.itens(), ausentes)) {
                logStream.publicarLog("renomear-arquivos", "[ATENÇÃO] Falha ao atualizar pendências; o manifesto anterior foi preservado.");
            }
        }
        if (desempilharManifestoAnterior(pasta)) {
            logStream.publicarLog("renomear-arquivos",
                "A aplicação anterior a esta volta a poder ser desfeita: desfaça de novo para voltar mais um passo.");
        }

        int pendentes = encerrada ? 0 : falhas + ausentes.size();
        String status = encerrada ? "CONCLUIDO" : "CONCLUIDO_COM_PENDENCIAS";
        int concluidos = revertidos.size() + jaResolvidos;
        String mensagem = "Reversão " + status.toLowerCase(Locale.ROOT).replace('_', ' ')
            + ": " + revertidos.size() + " revertido(s), " + jaResolvidos
            + " já estava(m) original(is), " + pendentes + " pendente(s)." + sobreAusentes;
        PlanoRenomeacao plano = new PlanoRenomeacao(operacao.itens(), operacao.itens().size(), 0, 0, "");
        registrarTelemetria("Reverter Renomeação", status, inicioMs, plano, concluidos, pendentes);
        publicarFinal("Renomear Arquivos (reversão)", inicioMs, status, concluidos, pendentes);
        return resultado("REVERSAO", status, plano, concluidos, pendentes, pendentes, mensagem, revertidos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o plano determinístico, classificando filme,
     * série, especiais, conflitos e múltiplas faixas de legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: filme único sem marcador explícito não usa ano
     * ou número do título como episódio; número solto que outro vídeo também tem
     * não vale; nomes duplicados recebem descritor de faixa somente quando forem
     * legendas distintas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de leitura da pasta interrompe o
     * plano com exceção; arquivos ambíguos são ignorados, não movidos.
     */
    private PlanoRenomeacao simularInterno(Path pasta, String nomePadrao, int temporada) {
        logStream.publicarLog("renomear-arquivos", "Iniciando simulação (Dry-Run) em: " + pasta);
        List<Path> arquivos;
        try (Stream<Path> stream = Files.list(pasta)) {
            arquivos = stream.filter(Files::isRegularFile)
                .filter(a -> isVideoFile(a) || isLegendaFile(a))
                .sorted()
                .toList();
        } catch (IOException e) {
            throw new IllegalArgumentException("Não foi possível listar a pasta: " + e.getMessage(), e);
        }

        List<Path> renomeaveis = arquivos.stream()
            .filter(a -> !ehConteudoEspecial(a.getFileName().toString()))
            .toList();
        List<Path> videos = renomeaveis.stream().filter(this::isVideoFile).toList();
        List<Path> legendas = renomeaveis.stream().filter(this::isLegendaFile).toList();
        boolean pastaEhFilme = detectarPastaDeFilme(videos, legendas);
        logStream.publicarLog("renomear-arquivos", "Classificação automática: "
            + (pastaEhFilme ? "FILME" : "SÉRIE") + " | temporada usada: S" + String.format("%02d", temporada));

        Map<Path, EpisodioNoNome> episodios = new LinkedHashMap<>();
        renomeaveis.forEach(a -> episodios.put(a, EpisodioNoNome.ler(a.getFileName().toString())));
        Set<Path> disputados = pastaEhFilme ? Set.of()
            : NumeroSoltoDisputado.entre(soDe(videos, episodios), soDe(legendas, episodios));
        List<ConfirmacaoDaRenomeacao.Troca> trocas = new ArrayList<>();
        Set<String> nomesGerados = new HashSet<>();
        int conflitos = 0;
        int ignorados = 0;
        for (Path arquivo : arquivos) {
            String original = arquivo.getFileName().toString();
            if (ehConteudoEspecial(original)) {
                ignorados++;
                logStream.publicarLog("renomear-arquivos", "[IGNORADO] " + original
                    + " — conteúdo especial (SP/NCOP/NCED/OVA/PV).");
                continue;
            }

            String extensao = obterExtensao(original);
            EpisodioNoNome detectado = episodios.get(arquivo);
            if (disputados.contains(arquivo)) {
                ignorados++;
                logStream.publicarLog("renomear-arquivos", "[IGNORADO] " + original + " — o número "
                    + detectado.numero() + " está solto no nome e há outro arquivo com o mesmo número.");
                continue;
            }
            String episodio = pastaEhFilme ? null : detectado.numero();
            String novo = gerarNomeNovo(original, nomePadrao, extensao, episodio, pastaEhFilme, temporada);
            if (original.equals(novo)) {
                ignorados++;
                logStream.publicarLog("renomear-arquivos", episodio == null && !pastaEhFilme
                    ? "[IGNORADO] " + original + " — episódio não detectado com segurança."
                    : "[IGNORADO] " + original + " — já está no padrão.");
                continue;
            }

            String chave = novo.toLowerCase(Locale.ROOT);
            if (nomesGerados.contains(chave) && isLegendaFile(arquivo)) {
                novo = gerarNomeLegendaAlternativo(novo, original, trocas.size() + 1);
                chave = novo.toLowerCase(Locale.ROOT);
            }
            Path destino = resolverDestinoSeguro(pasta, novo);
            if (nomesGerados.contains(chave) || Files.exists(destino)) {
                conflitos++;
                logStream.publicarLog("renomear-arquivos", "[CONFLITO] " + original
                    + " não será alterado: o destino " + novo + " já existe ou foi reservado.");
                continue;
            }
            nomesGerados.add(chave);
            boolean trocaTemporada = episodio != null && detectado.temporada() != null
                && detectado.temporada() != temporada;
            trocas.add(new ConfirmacaoDaRenomeacao.Troca(new OperacaoRenomeacao.ItemRenomeado(original, novo),
                trocaTemporada ? detectado.temporada() : null, episodio != null && detectado.soNumeroSolto()));
            logStream.publicarLog("renomear-arquivos", "[DRY-RUN] " + original + " -> " + novo);
        }
        if (arquivos.isEmpty()) {
            logStream.publicarLog("renomear-arquivos", "Nenhum vídeo ou legenda compatível foi encontrado.");
        }
        ConfirmacaoDaRenomeacao.avisos(trocas, temporada).forEach(aviso ->
            logStream.publicarLog("renomear-arquivos", "[ATENÇÃO] " + aviso));
        return new PlanoRenomeacao(trocas.stream().map(ConfirmacaoDaRenomeacao.Troca::item).toList(),
            arquivos.size(), conflitos, ignorados,
            ConfirmacaoDaRenomeacao.pergunta(pasta, trocas, temporada, conflitos + ignorados));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa as leituras de nome só dos vídeos, ou só das legendas.
     * INVARIANTES DO DOMÍNIO: todo arquivo da lista já foi lido.
     * COMPORTAMENTO EM CASO DE FALHA: função pura.
     */
    private static Map<Path, EpisodioNoNome> soDe(List<Path> arquivos, Map<Path, EpisodioNoNome> episodios) {
        return arquivos.stream().collect(Collectors.toMap(Function.identity(), episodios::get));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide conservadoramente se uma pasta representa um
     * filme para não transformar ano ou número do título em episódio.
     *
     * <p>INVARIANTES DO DOMÍNIO: um único vídeo só é série quando traz marcador
     * explícito de episódio; vários vídeos são tratados como série.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ausência de vídeos usa uma única legenda
     * como filme; múltiplas legendas sem vídeo permanecem série/ambíguas.
     */
    private boolean detectarPastaDeFilme(List<Path> videos, List<Path> legendas) {
        if (videos.size() == 1) {
            return !EpisodioNoNome.ler(videos.get(0).getFileName().toString()).explicito();
        }
        return videos.isEmpty() && legendas.size() == 1
            && !EpisodioNoNome.ler(legendas.get(0).getFileName().toString()).explicito();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: produz nomes padronizados para filme ou episódio sem
     * alterar a extensão original.
     *
     * <p>INVARIANTES DO DOMÍNIO: filmes usam {@code Nome.ext}; séries usam
     * {@code Nome - SxxEyy.ext}; arquivo ambíguo mantém o nome original.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio ausente fora do modo filme não
     * gera destino e devolve o nome original.
     */
    private String gerarNomeNovo(String original, String padrao, String extensao, String episodio,
                                 boolean filme, int temporada) {
        if (filme) {
            return padrao + extensao;
        }
        if (episodio == null) {
            return original;
        }
        return padrao + " - S" + String.format("%02d", temporada) + "E" + episodio + extensao;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conserva múltiplas legendas do mesmo episódio ou
     * filme sem descartar idioma, faixa, forced ou signs.
     *
     * <p>INVARIANTES DO DOMÍNIO: a extensão fica no final e o descritor não
     * contém caracteres inválidos de arquivo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem descritor reconhecível usa um índice
     * determinístico de faixa para continuar sem colisão silenciosa.
     */
    private String gerarNomeLegendaAlternativo(String nomeBase, String original, int indice) {
        String extensao = obterExtensao(nomeBase);
        String semExtensao = nomeBase.substring(0, nomeBase.length() - extensao.length());
        List<String> descritores = new ArrayList<>();
        Matcher track = DESCRITOR_TRACK.matcher(original.replace('_', ' '));
        if (track.find()) {
            descritores.add("Track" + track.group(1));
        }
        Matcher idioma = DESCRITOR_IDIOMA.matcher(original);
        while (idioma.find()) {
            String normalizado = idioma.group(1).toUpperCase(Locale.ROOT).replace('_', '-').replace(" ", "-");
            if (normalizado.equals("PTBR")) normalizado = "PT-BR";
            if (!descritores.contains(normalizado)) descritores.add(normalizado);
        }
        String sufixo = descritores.isEmpty() ? "Faixa " + indice : String.join(" ", descritores);
        return semExtensao + " - " + sufixo + extensao;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: valida a pasta local selecionada antes de calcular
     * bloqueio, manifesto ou destinos.
     *
     * <p>INVARIANTES DO DOMÍNIO: a saída é absoluta, normalizada e representa um
     * diretório existente.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IllegalArgumentException}
     * antes de qualquer escrita.
     */
    private Path validarPasta(Path pasta) {
        if (pasta == null) throw new IllegalArgumentException("Pasta de origem não fornecida.");
        Path normalizada = pasta.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalizada)) {
            throw new IllegalArgumentException("A pasta informada não existe ou não é um diretório: " + normalizada);
        }
        return normalizada;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transforma títulos editoriais de obras em nomes
     * compatíveis com Windows e impede tentativas de sair da coleção selecionada.
     *
     * <p>INVARIANTES DO DOMÍNIO: pontuação comum de títulos, como dois-pontos,
     * barra e interrogação, é normalizada sem mudar a pasta; traversal e caracteres
     * de controle continuam proibidos; o resultado não é reservado, possui até
     * 180 caracteres e não termina com ponto/espaço.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada vazia, traversal, controle ou
     * resultado reservado/vazio lança erro didático antes de analisar ou mover.
     */
    private String validarNomePadrao(String nomePadrao) {
        if (nomePadrao == null || nomePadrao.trim().isEmpty()) {
            throw new IllegalArgumentException("Nome padrão não fornecido.");
        }
        String entrada = nomePadrao.trim();
        if (CARACTERE_CONTROLE.matcher(entrada).find() || TRAVERSAL_CAMINHO.matcher(entrada).find()) {
            throw new IllegalArgumentException("Nome padrão contém controle ou caminho inválido.");
        }

        String nome = SEPARADOR_EDITORIAL_INVALIDO_WINDOWS.matcher(entrada).replaceAll(" - ");
        nome = PONTUACAO_INVALIDA_WINDOWS.matcher(nome).replaceAll("");
        nome = nome.replaceAll("\\s+", " ")
            .replaceAll("(?:\\s+-){2,}\\s*", " - ")
            .replaceAll("[. ]+$", "")
            .trim();
        if (nome.isEmpty()) {
            throw new IllegalArgumentException("Nome padrão ficou vazio após remover caracteres incompatíveis com Windows.");
        }
        if (nome.length() > TAMANHO_MAXIMO_NOME_PADRAO) {
            throw new IllegalArgumentException("Nome padrão excede " + TAMANHO_MAXIMO_NOME_PADRAO + " caracteres.");
        }
        if (NOME_RESERVADO_WINDOWS.matcher(nome).matches() || nome.equals(".") || nome.equals("..")) {
            throw new IllegalArgumentException("Nome padrão é reservado pelo Windows.");
        }
        return nome;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escolhe a temporada solicitada ou a infere de nomes
     * como Season 4, Temporada 2 e Temp1.
     *
     * <p>INVARIANTES DO DOMÍNIO: temporada válida fica entre 1 e 99.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: valor explícito fora da faixa é recusado;
     * ausência de indicação usa temporada 1.
     */
    private int resolverTemporada(Integer solicitada, String nomePadrao) {
        int temporada;
        if (solicitada != null) {
            temporada = solicitada;
        } else {
            Matcher matcher = TEMPORADA_PATTERN.matcher(nomePadrao);
            temporada = matcher.find() ? Integer.parseInt(matcher.group(1)) : 1;
        }
        if (temporada < 1 || temporada > 99) {
            throw new IllegalArgumentException("Temporada deve estar entre 1 e 99.");
        }
        return temporada;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: garante que nomes vindos da entrada ou do manifesto
     * continuem filhos diretos da pasta autorizada.
     *
     * <p>INVARIANTES DO DOMÍNIO: o resultado normalizado tem exatamente a pasta
     * base como diretório pai.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: rejeita traversal, caminho absoluto ou
     * subdiretório com {@link IllegalArgumentException}.
     */
    private Path resolverDestinoSeguro(Path pasta, String nomeArquivo) {
        if (nomeArquivo == null || nomeArquivo.isBlank()) {
            throw new IllegalArgumentException("Manifesto ou plano contém nome de arquivo vazio.");
        }
        Path relativo;
        try {
            relativo = Path.of(nomeArquivo);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Nome de arquivo inválido: " + nomeArquivo, e);
        }
        if (relativo.isAbsolute() || relativo.getNameCount() != 1) {
            throw new IllegalArgumentException("Nome de arquivo tenta sair da pasta autorizada: " + nomeArquivo);
        }
        Path base = pasta.toAbsolutePath().normalize();
        Path destino = base.resolve(relativo).normalize();
        if (!base.equals(destino.getParent())) {
            throw new IllegalArgumentException("Destino fora da pasta autorizada: " + nomeArquivo);
        }
        return destino;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: move um arquivo dentro da pasta local sem substituir
     * destino e com compatibilidade para sistemas sem movimento atômico.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca utiliza {@code REPLACE_EXISTING}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tenta move comum somente quando o
     * provedor declara não suportar atomicidade; demais erros são propagados.
     */
    private void moverSemSobrescrever(Path origem, Path destino) throws IOException {
        try {
            Files.move(origem, destino, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(origem, destino);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava o estado reversível fora da pasta de mídia com
     * substituição atômica do JSON.
     *
     * <p>INVARIANTES DO DOMÍNIO: o manifesto identifica a pasta e contém uma cópia
     * imutável dos mapeamentos recebidos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: remove temporário, preserva manifesto
     * anterior quando possível e devolve {@code false}.
     */
    private boolean salvarManifesto(Path pasta, List<OperacaoRenomeacao.ItemRenomeado> itens, List<String> ausentesAvisados) {
        Path destino = resolverArquivoUndo(pasta);
        Path temporario = null;
        try {
            Files.createDirectories(destino.getParent());
            temporario = Files.createTempFile(destino.getParent(), destino.getFileName().toString(), ".tmp");
            OperacaoRenomeacao operacao = new OperacaoRenomeacao(
                UUID.randomUUID().toString(), Instant.now().toString(), pasta.toString(), List.copyOf(itens), ausentesAvisados);
            objectMapper.writeValue(temporario.toFile(), operacao);
            ArquivoAtomicoUtil.substituirAtomico(temporario, destino);
            return true;
        } catch (IOException e) {
            log.error("Falha ao salvar manifesto de renomeação em {}", destino, e);
            logStream.publicarLog("renomear-arquivos", "[ERRO] Falha ao salvar manifesto: " + e.getMessage());
            return false;
        } finally {
            if (temporario != null) {
                try { Files.deleteIfExists(temporario); } catch (IOException ignorada) { log.debug("Temporário já indisponível: {}", temporario); }
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confirma que um manifesto central pertence exatamente
     * à pasta solicitada antes de mover qualquer mídia.
     *
     * <p>INVARIANTES DO DOMÍNIO: pasta gravada e pasta atual são comparadas em
     * forma absoluta e normalizada; lista de itens não pode ser nula.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança erro de validação e mantém o
     * manifesto intacto para investigação.
     */
    private void validarProvenienciaManifesto(Path pasta, OperacaoRenomeacao operacao) {
        if (operacao == null || operacao.pastaBase() == null || operacao.itens() == null) {
            throw new IllegalArgumentException("estrutura obrigatória ausente");
        }
        Path declarada = Path.of(operacao.pastaBase()).toAbsolutePath().normalize();
        if (!pasta.toAbsolutePath().normalize().equals(declarada)) {
            throw new IllegalArgumentException("o manifesto pertence a outra pasta: " + declarada);
        }
        for (OperacaoRenomeacao.ItemRenomeado item : operacao.itens()) {
            resolverDestinoSeguro(pasta, item.nomeOriginal());
            resolverDestinoSeguro(pasta, item.nomeNovo());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: remove o manifesto somente quando ele já não contém
     * estado reversível útil.
     *
     * <p>INVARIANTES DO DOMÍNIO: falha de remoção não afeta as mídias.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registra aviso e conserva o arquivo para
     * limpeza posterior.
     */
    private void apagarManifesto(Path manifesto) {
        try {
            Files.deleteIfExists(manifesto);
        } catch (IOException e) {
            logStream.publicarLog("renomear-arquivos", "[AVISO] Não foi possível remover o manifesto: " + e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: calcula a localização persistente do undo sem criar
     * artefatos dentro da pasta de mídia.
     *
     * <p>INVARIANTES DO DOMÍNIO: pastas distintas produzem nomes estáveis por hash.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: indisponibilidade de SHA-256 é tratada
     * como erro de configuração da JVM.
     */
    Path resolverArquivoUndo(Path pasta) {
        return PASTA_UNDO_PROJETO.resolve(PREFIXO_ARQUIVO_UNDO + hashPasta(pasta) + ".json");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista os manifestos de aplicações ANTERIORES da pasta, guardados para
     * que desfazer repetido volte passo a passo ao nome original — até 08/10/2026 só o da última
     * aplicação existia, e a segunda aplicação apagava o desfazer da primeira (auditoria R1).
     *
     * <p>INVARIANTES DO DOMÍNIO: mesmo diretório e mesmo hash do manifesto vigente, sufixo
     * {@code .pilha-NNNN.json}; ordem crescente = mais antigo primeiro; o topo é o último.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: diretório ausente ou ilegível devolve lista vazia.
     */
    List<Path> pilhaDeManifestos(Path pasta) {
        return manifestosGuardados(pasta, MARCA_PILHA);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista os manifestos numerados da pasta: os da pilha de desfazer ou os
     * guardados por causa de arquivo ausente.
     *
     * <p>INVARIANTES DO DOMÍNIO: ordem crescente do número; só os desta pasta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: diretório ausente ou ilegível devolve lista vazia.
     */
    private List<Path> manifestosGuardados(Path pasta, String marca) {
        String prefixo = PREFIXO_ARQUIVO_UNDO + hashPasta(pasta) + marca;
        if (!Files.isDirectory(PASTA_UNDO_PROJETO)) {
            return List.of();
        }
        try (Stream<Path> arquivos = Files.list(PASTA_UNDO_PROJETO)) {
            return arquivos
                .filter(p -> {
                    String nome = p.getFileName().toString();
                    return nome.startsWith(prefixo) && nome.endsWith(".json");
                })
                .sorted()
                .toList();
        } catch (IOException e) {
            log.warn("Não foi possível listar a pilha de desfazer de {}: {}", pasta, e.getMessage());
            return List.of();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda o manifesto vigente da pasta na pilha antes de uma nova
     * aplicação gravar o dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: número sequencial acima do topo (zero à esquerda, para a ordem
     * de nome ser a ordem cronológica); movimento no mesmo diretório, sem cópia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code false} sem apagar nada — quem chama
     * aborta a aplicação. Sem manifesto vigente, não há o que empilhar: {@code true}.
     */
    private boolean empilharManifestoVigente(Path pasta) {
        Path vigente = resolverArquivoUndo(pasta);
        if (!Files.isRegularFile(vigente)) {
            return true;
        }
        Path destino = proximoGuardado(pasta, MARCA_PILHA);
        try {
            Files.move(vigente, destino);
            logStream.publicarLog("renomear-arquivos",
                "Desfazer da aplicação anterior guardado (" + pilhaDeManifestos(pasta).size() + " na pilha).");
            return true;
        } catch (IOException e) {
            log.error("Falha ao empilhar o manifesto de {} em {}", pasta, destino, e);
            logStream.publicarLog("renomear-arquivos", "[ERRO] Falha ao guardar o desfazer anterior: " + e.getMessage());
            return false;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve ao lugar de manifesto vigente o desfazer da aplicação
     * anterior, quando a atual foi toda desfeita (ou nem chegou a mover nada).
     *
     * <p>INVARIANTES DO DOMÍNIO: só age sem manifesto vigente — nunca sobrescreve um.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha de movimento fica registrada e o manifesto
     * continua na pilha, de onde a próxima reversão o recupera; devolve {@code false}.
     */
    private boolean desempilharManifestoAnterior(Path pasta) {
        Path vigente = resolverArquivoUndo(pasta);
        List<Path> pilha = pilhaDeManifestos(pasta);
        if (pilha.isEmpty() || Files.exists(vigente)) {
            return false;
        }
        Path topo = pilha.get(pilha.size() - 1);
        try {
            Files.move(topo, vigente);
            return true;
        } catch (IOException e) {
            log.error("Falha ao desempilhar {} para {}", topo, vigente, e);
            logStream.publicarLog("renomear-arquivos",
                "[AVISO] O desfazer anterior continua guardado na pilha e volta na próxima reversão: " + e.getMessage());
            return false;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: encerra o desfazer de uma aplicação que tem arquivo fora da pasta,
     * guardando o manifesto inteiro em vez de apagá-lo: é o único lugar com o nome original.
     *
     * <p>INVARIANTES DO DOMÍNIO: movimento no mesmo diretório, sem sobrescrever outro guardado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code false} com o manifesto no lugar, e o
     * desfazer continua em aberto.
     */
    private boolean guardarManifestoComAusentes(Path pasta) {
        Path destino = proximoGuardado(pasta, MARCA_AUSENTES);
        try {
            Files.move(resolverArquivoUndo(pasta), destino);
            logStream.publicarLog("renomear-arquivos", "Manifesto com os nomes originais guardado em: " + destino);
            return true;
        } catch (IOException e) {
            log.error("Falha ao guardar o manifesto com ausentes em {}", destino, e);
            logStream.publicarLog("renomear-arquivos", "[ERRO] Não foi possível guardar o manifesto: " + e.getMessage());
            return false;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a pasta é mesmo a da renomeação, para pasta esvaziada, trocada ou
     * unidade desligada não passar por "os arquivos sumiram".
     *
     * <p>INVARIANTES DO DOMÍNIO: basta um arquivo conhecido, pelo nome original ou pelo novo, desta
     * aplicação ou da anterior.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: manifesto anterior ilegível não conta; na dúvida devolve
     * falso, e nada é descartado.
     */
    private boolean algumConhecidoNaPasta(Path pasta, List<OperacaoRenomeacao.ItemRenomeado> itens) {
        List<OperacaoRenomeacao.ItemRenomeado> conhecidos = new ArrayList<>(itens);
        List<Path> pilha = pilhaDeManifestos(pasta);
        if (!pilha.isEmpty()) {
            try {
                conhecidos.addAll(objectMapper.readValue(pilha.getLast().toFile(), OperacaoRenomeacao.class).itens());
            } catch (IOException e) {
                log.warn("Manifesto anterior ilegível em {}: {}", pilha.getLast(), e.getMessage());
            }
        }
        return conhecidos.stream().flatMap(item -> Stream.of(item.nomeOriginal(), item.nomeNovo()))
            .anyMatch(nome -> Files.exists(resolverDestinoSeguro(pasta, nome)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escolhe o nome do próximo manifesto numerado da pasta.
     *
     * <p>INVARIANTES DO DOMÍNIO: sempre acima do último; zeros à esquerda, para a ordem do nome ser
     * a ordem do tempo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhum guardado começa em 1.
     */
    private Path proximoGuardado(Path pasta, String marca) {
        List<Path> guardados = manifestosGuardados(pasta, marca);
        int proximo = guardados.isEmpty() ? 1 : numeroDoGuardado(guardados.getLast()) + 1;
        return PASTA_UNDO_PROJETO.resolve(
            PREFIXO_ARQUIVO_UNDO + hashPasta(pasta) + marca + String.format(Locale.ROOT, "%04d.json", proximo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve a quantidade com a frase no singular ou no plural.
     * INVARIANTES DO DOMÍNIO: só 1 fica no singular.
     * COMPORTAMENTO EM CASO DE FALHA: função pura.
     */
    private static String quantos(int quantidade, String um, String varios) {
        return quantidade + " " + (quantidade == 1 ? um : varios);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê o número de um manifesto guardado, para o próximo ficar acima dele.
     * INVARIANTES DO DOMÍNIO: o número vem depois do último traço do nome.
     * COMPORTAMENTO EM CASO DE FALHA: nome sem número vale 0.
     */
    private static int numeroDoGuardado(Path arquivo) {
        String nome = arquivo.getFileName().toString();
        String numero = nome.substring(nome.lastIndexOf('-') + 1, nome.length() - ".json".length());
        try {
            return Integer.parseInt(numero);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cria chave curta e estável para associar pasta e
     * manifesto central.
     *
     * <p>INVARIANTES DO DOMÍNIO: usa caminho absoluto normalizado em minúsculas e
     * os primeiros 64 bits de SHA-256.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança estado ilegal se a JVM não oferecer
     * SHA-256.
     */
    private String hashPasta(Path pasta) {
        String chave = pasta.toAbsolutePath().normalize().toString().toLowerCase(Locale.ROOT);
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(chave.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponível para manifesto de reversão.", e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: serializa operações por pasta sem impedir que pastas
     * diferentes sejam processadas em paralelo.
     *
     * <p>INVARIANTES DO DOMÍNIO: somente o proprietário do lock executa a ação e
     * o bloqueio sempre é liberado. A entrada do mapa é PERMANENTE — ver abaixo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se a pasta estiver ocupada lança exceção
     * antes da ação; exceções da ação são propagadas após liberar o lock.
     */
    private <T> T executarComBloqueio(Path pasta, Supplier<T> acao) {
        String chave = pasta.toString().toLowerCase(Locale.ROOT);
        ReentrantLock bloqueio = BLOQUEIOS_POR_PASTA.computeIfAbsent(chave, ignorada -> new ReentrantLock());
        if (!bloqueio.tryLock()) {
            throw new OperacaoRenomeacaoEmAndamentoException(
                "Já existe uma operação da 5.2 em andamento nesta pasta. Aguarde a conclusão exibida no console.");
        }
        try {
            return acao.get();
        } finally {
            // NÃO remover a chave do mapa. Havia um `remove(chave, bloqueio)` aqui e ele
            // QUEBRAVA a exclusão mútua que este método existe para dar:
            //
            //   A dá unlock  ->  B faz computeIfAbsent, obtém o MESMO lock, tryLock OK, ENTRA
            //   A executa remove(chave, lock)      <- tira do mapa o lock que B está segurando
            //   C faz computeIfAbsent, cria lock NOVO, tryLock OK, ENTRA TAMBÉM
            //
            // Dois renomeadores na mesma pasta, chamando Files.move e escrevendo o mesmo
            // manifesto de reversão. Não é teórico: este caso de uso NÃO passa pela
            // FilaExecucaoPipeline — roda direto na thread HTTP, e o Quarkus atende
            // requisições concorrentes. Dois cliques rápidos bastam.
            //
            // O custo de manter é uma entrada de mapa por pasta já processada, com um
            // ReentrantLock ocioso. Desprezível perto de perder arquivos.
            bloqueio.unlock();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: registra a execução da opção 13 como dataset canônico,
     * incluindo status, conflitos, ignorados, falhas e pendências.
     *
     * <p>INVARIANTES DO DOMÍNIO: contagem de corrigidos representa movimentos
     * efetivamente concluídos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a telemetria é secundária e não desfaz
     * movimentos; falhas são tratadas pelo serviço central.
     */
    private void registrarTelemetria(String tipo, String status, long inicioMs, PlanoRenomeacao plano,
                                     int concluidos, int pendentes) {
        String detalhe = "status=" + status + "; conflitos=" + plano.conflitos()
            + "; ignorados=" + plano.ignorados() + "; pendentes=" + pendentes;
        telemetriaService.registrarOperacao(TelemetriaService.criarOperacao(
            tipo, detalhe, System.currentTimeMillis() - inicioMs, plano.analisados(),
            plano.itens().size(), concluidos));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: padroniza o encerramento didático do console com
     * status real, contagens e duração.
     *
     * <p>INVARIANTES DO DOMÍNIO: sucesso nunca é impresso quando há pendências.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: apenas publica logs; não modifica o
     * resultado já obtido.
     */
    private void publicarFinal(String operacao, long inicioMs, String status, int concluidos, int pendentes) {
        String marcador = "CONCLUIDO".equals(status) ? "[SUCESSO]" : "[ATENÇÃO]";
        logStream.publicarLog("renomear-arquivos", marcador + " " + operacao.toUpperCase(Locale.ROOT)
            + " — status=" + status + ", concluídos=" + concluidos + ", pendentes=" + pendentes);
        logStream.publicarLog("renomear-arquivos", DuracaoUtil.linhaRelatorioFinal(operacao, inicioMs));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: converte plano e contadores de execução no contrato
     * único consumido pela API.
     *
     * <p>INVARIANTES DO DOMÍNIO: todos os contadores são não negativos e a lista
     * é imutável no record de resultado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: valores recebidos são protegidos com
     * {@code Math.max(0, valor)}.
     */
    private ResultadoRenomeacao resultado(String operacao, String status, PlanoRenomeacao plano,
                                           int concluidos, int falhas, int pendentes, String mensagem,
                                           List<OperacaoRenomeacao.ItemRenomeado> itens) {
        return new ResultadoRenomeacao(operacao, status, Math.max(0, plano.analisados()),
            Math.max(0, plano.itens().size()), Math.max(0, concluidos), Math.max(0, plano.conflitos()),
            Math.max(0, plano.ignorados()), Math.max(0, falhas), Math.max(0, pendentes), mensagem, itens,
            plano.confirmacao());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: extrai a extensão final preservada no destino.
     *
     * <p>INVARIANTES DO DOMÍNIO: inclui o ponto e nunca altera capitalização.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem extensão devolve vazio.
     */
    private String obterExtensao(String arquivo) {
        int index = arquivo.lastIndexOf('.');
        return index > 0 ? arquivo.substring(index) : "";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: classifica extensões de vídeo aceitas pela opção 13.
     *
     * <p>INVARIANTES DO DOMÍNIO: comparação ignora maiúsculas/minúsculas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: extensão desconhecida devolve falso.
     */
    private boolean isVideoFile(Path arquivo) {
        String nome = arquivo.getFileName().toString().toLowerCase(Locale.ROOT);
        return EXTENSOES_VIDEO.stream().anyMatch(nome::endsWith);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: classifica extensões de legenda de texto ou de imagem
     * aceitas pela opção 13.
     *
     * <p>INVARIANTES DO DOMÍNIO: comparação ignora maiúsculas/minúsculas; {@code .idx} e
     * {@code .sub} são um par, e só abrem com o mesmo nome.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: extensão desconhecida devolve falso.
     */
    private boolean isLegendaFile(Path arquivo) {
        String nome = arquivo.getFileName().toString().toLowerCase(Locale.ROOT);
        return EXTENSOES_LEGENDA.stream().anyMatch(nome::endsWith);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: evita aplicar numeração episódica a extras e conteúdo
     * creditless conhecido.
     *
     * <p>INVARIANTES DO DOMÍNIO: classificação é independente de caixa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ausência de marcador devolve falso.
     */
    private boolean ehConteudoEspecial(String nome) {
        return CONTEUDO_ESPECIAL_PATTERN.matcher(nome).find() || TEMPORADA_ZERO_PATTERN.matcher(nome).find();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: agrega o dry-run e suas ocorrências para aplicação,
     * interface e telemetria.
     *
     * <p>INVARIANTES DO DOMÍNIO: itens são imutáveis e contadores não negativos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: construção ocorre somente após a leitura
     * completa da pasta.
     */
    private record PlanoRenomeacao(
        List<OperacaoRenomeacao.ItemRenomeado> itens,
        int analisados,
        int conflitos,
        int ignorados,
        String confirmacao
    ) {
        private PlanoRenomeacao {
            itens = List.copyOf(itens);
        }
    }
}

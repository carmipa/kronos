package org.traducao.projeto.remuxer.infrastructure.adapters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.inject.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.core.util.ProcessoExternoUtil;
import org.traducao.projeto.legenda.domain.FaixaUnicaPtBr;
import org.traducao.projeto.remuxer.domain.RemuxTarefa;
import org.traducao.projeto.remuxer.domain.RemuxerException;
import org.traducao.projeto.remuxer.domain.RetratoDoMkv;
import org.traducao.projeto.remuxer.domain.SaidaRemuxJaExisteException;
import org.traducao.projeto.remuxer.infrastructure.config.RemuxerProperties;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: executa o mkvmerge sem reencodar, valida o container
 * produzido e publica o MKV final sem arriscar um destino já existente.
 *
 * <p>INVARIANTES DO DOMÍNIO: mkvmerge escreve somente em temporário; o nome final
 * nasce por move sem {@code REPLACE_EXISTING}; falha/cancelamento remove
 * apenas o temporário desta execução.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: destino existente gera exceção específica;
 * timeout, interrupção, saída inválida ou I/O geram {@link RemuxerException} e
 * preservam qualquer MKV final anterior.
 */
@Component
public class MkvmergeAdapter {
    private static final Logger log = LoggerFactory.getLogger(MkvmergeAdapter.class);
    private static final Duration TIMEOUT_REMUX = Duration.ofMinutes(30);
    private static final Duration TIMEOUT_VALIDACAO = Duration.ofSeconds(30);
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Nome de faixa que ESTE adaptador carimba na legenda traduzida. É a única
     * marca que distingue "a nossa faixa entrou" de "o arquivo já tinha uma
     * legenda em português" — ver {@code validarSaidaTemporaria}.
     */
    static final String NOME_FAIXA_PTBR = FaixaUnicaPtBr.NOME_DA_LEGENDA_COMPLETA;
    private static final String IDIOMA_FAIXA_PTBR = "pt-BR";

    private final String mkvmergePath;
    private final ProcessoRunner processoRunner;

    /**
     * PROPÓSITO DE NEGÓCIO: cria o adaptador de produção com resolvedor do
     * executável e executor externo seguro.
     *
     * <p>INVARIANTES DO DOMÍNIO: caminho configurado válido tem prioridade sobre
     * caminhos padrão e PATH.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: localização final é validada no início
     * do lote com timeout.
     */
    @Inject
    public MkvmergeAdapter(RemuxerProperties properties) {
        this(properties, ProcessoExternoUtil::executar);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: oferece seam controlado para testar falhas do processo
     * sem depender de MKVToolNix instalado na suíte.
     *
     * <p>INVARIANTES DO DOMÍNIO: usa exatamente as mesmas regras de arquivo do
     * construtor de produção.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: exceções do runner seguem o tratamento
     * normal do adaptador.
     */
    MkvmergeAdapter(RemuxerProperties properties, ProcessoRunner processoRunner) {
        this.mkvmergePath = localizarMkvmerge(properties.resolverMkvmergePath());
        this.processoRunner = processoRunner;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: localiza o executável configurado, padrão Windows ou
     * disponível no PATH.
     *
     * <p>INVARIANTES DO DOMÍNIO: caminho absoluto só é aceito quando existe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: retorna {@code mkvmerge}; a validação de
     * infraestrutura produzirá erro didático se o PATH não resolver.
     */
    private String localizarMkvmerge(String caminhoConfigurado) {
        if (!"mkvmerge".equals(caminhoConfigurado) && Files.isRegularFile(Path.of(caminhoConfigurado))) {
            return caminhoConfigurado;
        }
        for (String caminho : List.of(
            "C:\\Program Files\\MKVToolNix\\mkvmerge.exe",
            "C:\\Program Files (x86)\\MKVToolNix\\mkvmerge.exe")) {
            if (Files.isRegularFile(Path.of(caminho))) {
                log.info("mkvmerge detectado em: {}", caminho);
                return caminho;
            }
        }
        return "mkvmerge";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confirma que o MKVToolNix responde antes de planejar
     * um lote potencialmente grande.
     *
     * <p>INVARIANTES DO DOMÍNIO: validação possui timeout e código zero.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: interrupção é restaurada; demais falhas
     * viram {@link RemuxerException} sem tocar nas mídias.
     */
    public void validarInfraestrutura() {
        try {
            ProcessoExternoUtil.Resultado resultado = processoRunner.executar(
                List.of(mkvmergePath, "--version"), TIMEOUT_VALIDACAO, true);
            if (resultado.codigoSaida() != 0) {
                throw new RemuxerException("mkvmerge respondeu com código " + resultado.codigoSaida());
            }
            log.info("mkvmerge validado: {}", new String(resultado.stdout()).trim());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemuxerException("Validação do mkvmerge interrompida.", e);
        } catch (IOException | TimeoutException e) {
            throw new RemuxerException("Falha ao validar mkvmerge em " + mkvmergePath + ": " + e.getMessage(), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: executa remux com sincronismo zero e substituição das
     * legendas originais, preservando compatibilidade com chamadas existentes.
     *
     * <p>INVARIANTES DO DOMÍNIO: destino existente nunca é alterado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga exceção de domínio após limpar
     * temporário próprio.
     */
    public void executarRemux(RemuxTarefa tarefa) {
        executarRemux(tarefa, 0);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: remuxa uma tarefa em temporário e publica somente após inspeção do
     * MKV. A legenda PT-BR entra como PRIMEIRA opção; as faixas que já estavam no arquivo são
     * SEMPRE preservadas como segunda escolha.
     *
     * <p>INVARIANTES DO DOMÍNIO: saída final não preexistente; temporário fica na mesma pasta;
     * container final contém vídeo, áudio, a legenda PT-BR e todas as originais. Com a faixa única, o
     * resultado também é comparado com a origem ({@link RetratoDoMkv#problemaDe}).
     *
     * <p>Havia um caminho que emitia {@code --no-subtitles} e descartava as faixas de legenda do
     * MKV. Ele foi REMOVIDO em 2026-07-29 (decisão do Paulo), não desligado: perder a legenda de
     * origem é irreversível a partir do arquivo remuxado, e o material bruto pode não existir
     * mais. Um booleano inerte seria pior que a remoção — daria a impressão de escolha onde não
     * há.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: temporário é apagado no {@code finally}; destino
     * preexistente recebe exceção específica e nunca é removido.
     */
    public void executarRemux(RemuxTarefa tarefa, long sincronismoMs) {
        Path destinoFinal = tarefa.caminhoSaida().toAbsolutePath().normalize();
        if (Files.exists(destinoFinal)) {
            throw new SaidaRemuxJaExisteException("MKV final já existe e foi preservado: " + destinoFinal);
        }
        Path temporario = criarCaminhoTemporario(destinoFinal);
        try {
            RetratoDoMkv origem = retratar(tarefa.caminhoVideo(), "Não foi possível identificar as legendas originais de: ");
            List<String> comando = montarComando(tarefa, temporario, sincronismoMs, origem);
            ProcessoExternoUtil.Resultado resultado = processoRunner.executar(comando, TIMEOUT_REMUX, true);
            if (resultado.codigoSaida() != 0) {
                throw new RemuxerException("mkvmerge falhou com código " + resultado.codigoSaida()
                    + ": " + new String(resultado.stdout()));
            }
            validarSaidaTemporaria(temporario, tarefa, origem);
            publicarSemSobrescrever(temporario, destinoFinal);
        } catch (RemuxerException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemuxerException("Remux interrompido; saída parcial descartada: " + tarefa.nomeVideo(), e);
        } catch (TimeoutException e) {
            throw new RemuxerException("Tempo limite excedido; saída parcial descartada: " + tarefa.nomeVideo(), e);
        } catch (IOException e) {
            throw new RemuxerException("Falha de I/O no remux de " + tarefa.nomeVideo() + ": " + e.getMessage(), e);
        } finally {
            excluirTemporario(temporario);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta argumentos sem shell, com metadata regional PT-BR genérica.
     * As legendas originais permanecem no container e apenas deixam de ser a faixa padrão.
     *
     * <p>INVARIANTES DO DOMÍNIO: vídeo/áudio nunca são recodificados; offset atua somente nas
     * faixas externas; nome de faixa não cita modelo de IA. Sem a faixa única, o comando é o de
     * sempre. Com ela, a faixa única antiga do vídeo sai, a nova vira a primeira legenda da lista
     * e não é a padrão. Sem a legenda completa, nenhuma marca das originais é tocada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista é apenas construída; validação
     * ocorre na execução.
     */
    private List<String> montarComando(RemuxTarefa tarefa, Path saidaTemporaria, long sincronismoMs, RetratoDoMkv origem) {
        boolean comFaixa = tarefa.caminhoFaixaUnica() != null;
        List<Integer> antigas = comFaixa
            ? origem.trilhas().stream().filter(RetratoDoMkv.Trilha::faixaUnica).map(RetratoDoMkv.Trilha::id).toList() : List.of();
        List<String> comando = new ArrayList<>(List.of(mkvmergePath, "-o", saidaTemporaria.toString()));
        if (tarefa.caminhoLegenda() != null) {
            // As originais ficam, mas perdem o "padrão": quem abre primeiro é a PT-BR.
            origem.trilhas().stream().filter(t -> t.legenda() && !antigas.contains(t.id()))
                .forEach(t -> comando.addAll(List.of("--default-track-flag", t.id() + ":0")));
        }
        if (!antigas.isEmpty()) {
            comando.addAll(List.of("--subtitle-tracks",
                "!" + antigas.stream().map(String::valueOf).collect(Collectors.joining(","))));
        }
        comando.add(tarefa.caminhoVideo().toString());
        if (tarefa.caminhoLegenda() != null) {
            acrescentarLegenda(comando, tarefa.caminhoLegenda(), NOME_FAIXA_PTBR, true, sincronismoMs);
        }
        if (comFaixa) {
            acrescentarLegenda(comando, tarefa.caminhoFaixaUnica(), FaixaUnicaPtBr.NOME_DA_FAIXA, false, sincronismoMs);
            comando.addAll(List.of("--track-order", ordem(origem, antigas, tarefa.caminhoLegenda() != null)));
        }
        return comando;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acrescenta ao comando uma legenda que vem de arquivo.
     * <p>INVARIANTES DO DOMÍNIO: sempre em português do Brasil; o acerto de tempo só entra quando não é zero.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só monta a lista.
     */
    private static void acrescentarLegenda(List<String> comando, Path arquivo, String nome, boolean padrao, long sincronismoMs) {
        comando.addAll(List.of("--language", "0:" + IDIOMA_FAIXA_PTBR, "--track-name", "0:" + nome,
            "--default-track-flag", padrao ? "0:1" : "0:0"));
        if (sincronismoMs != 0) {
            comando.addAll(List.of("--sync", "0:" + sincronismoMs));
        }
        comando.add(arquivo.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a ordem das trilhas com a faixa única na frente das outras legendas. Há televisão que abre a
     * primeira legenda da lista, e não a marcada como padrão.
     * <p>INVARIANTES DO DOMÍNIO: vídeo e áudio continuam na ordem deles; as legendas originais também.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só monta o texto.
     */
    private static String ordem(RetratoDoMkv origem, List<Integer> antigas, boolean comLegendaCompleta) {
        List<String> ordem = new ArrayList<>();
        origem.trilhas().stream().filter(t -> !t.legenda()).forEach(t -> ordem.add("0:" + t.id()));
        ordem.add(comLegendaCompleta ? "2:0" : "1:0");
        origem.trilhas().stream().filter(t -> t.legenda() && !antigas.contains(t.id())).forEach(t -> ordem.add("0:" + t.id()));
        if (comLegendaCompleta) {
            ordem.add("1:0");
        }
        return String.join(",", ordem);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o vídeo de origem já traz uma faixa única, que a montagem sem faixa mantém como está.
     * <p>INVARIANTES DO DOMÍNIO: só lê o vídeo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: vídeo que não dá para ler devolve {@code false}, com o motivo no log: a resposta
     * só serve para um aviso, e a montagem já terminou.
     */
    public boolean jaTemFaixaUnica(Path video) {
        try {
            return retratar(video, "Não foi possível ler as faixas de: ").trilhas().stream()
                .anyMatch(RetratoDoMkv.Trilha::faixaUnica);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | TimeoutException | RemuxerException e) {
            log.warn("Não deu para saber se {} já tem a faixa única", video, e);
        }
        return false;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista o que há dentro de um MKV: trilhas, fontes anexadas e capítulos.
     *
     * <p>INVARIANTES DO DOMÍNIO: o arquivo só é lido; nada é deduzido do que o mkvmerge não informou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: código diferente de zero aborta o remux com a mensagem recebida;
     * a origem fica intacta e nenhum destino é publicado.
     */
    private RetratoDoMkv retratar(Path arquivo, String seFalhar) throws IOException, InterruptedException, TimeoutException {
        ProcessoExternoUtil.Resultado identificacao = processoRunner.executar(
            List.of(mkvmergePath, "-J", arquivo.toString()), TIMEOUT_VALIDACAO, true);
        if (identificacao.codigoSaida() != 0) {
            throw new RemuxerException(seFalhar + arquivo);
        }
        JsonNode raiz = JSON.readTree(identificacao.stdout());
        List<RetratoDoMkv.Trilha> trilhas = new ArrayList<>();
        for (JsonNode trilha : raiz.path("tracks")) {
            JsonNode dados = trilha.path("properties");
            boolean portugues = "por".equalsIgnoreCase(dados.path("language").asText())
                || dados.path("language_ietf").asText().toLowerCase(Locale.ROOT).startsWith("pt");
            trilhas.add(new RetratoDoMkv.Trilha(trilha.path("id").asInt(), trilha.path("type").asText(),
                dados.path("track_name").asText(""), portugues, dados.path("default_track").asBoolean()));
        }
        Set<String> anexos = new TreeSet<>();
        raiz.path("attachments").forEach(anexo -> anexos.add(anexo.path("file_name").asText()));
        int capitulos = 0;
        for (JsonNode edicao : raiz.path("chapters")) {
            capitulos += edicao.path("num_entries").asInt();
        }
        return new RetratoDoMkv(trilhas, anexos, capitulos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cria nome temporário único mantendo extensão MKV para
     * o MKVToolNix reconhecer o container.
     *
     * <p>INVARIANTES DO DOMÍNIO: temporário fica ao lado do destino e termina em
     * {@code .mkv}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho é apenas calculado; I/O ocorrerá
     * na execução.
     */
    private Path criarCaminhoTemporario(Path destinoFinal) {
        String nome = destinoFinal.getFileName().toString();
        String base = nome.toLowerCase(Locale.ROOT).endsWith(".mkv")
            ? nome.substring(0, nome.length() - 4) : nome;
        return destinoFinal.resolveSibling(base + ".part-" + UUID.randomUUID() + ".mkv");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: inspeciona o temporário com o próprio mkvmerge antes
     * de promovê-lo a arquivo final.
     *
     * <p>INVARIANTES DO DOMÍNIO: exige arquivo não vazio, container reconhecido,
     * vídeo, áudio e — este é o ponto — a faixa que ESTE remux acabou de criar,
     * identificada pelo {@link #NOME_FAIXA_PTBR} carimbado em
     * {@code montarComando} <b>somada</b> ao idioma português.
     *
     * <p>Até 2026-09-02 bastava "existe alguma faixa em português". O controle
     * não discriminava: um MKV cuja origem JÁ trazia legenda PT — no acervo, o
     * Sidonia tem faixa da Netflix — passaria na validação mesmo que a nossa não
     * tivesse entrado. Pior, o próprio teste do adaptador provava isso sem
     * querer: o fake devolvia a MESMA identificação para a origem e para o
     * temporário, então o verde vinha da faixa preexistente. Verificação que
     * nunca foi vista reprovando o caso doente pode estar aprovando por cegueira.
     *
     * <p>Com a faixa única, tudo o que havia na origem também tem de estar no temporário.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança exceção e deixa o {@code finally}
     * remover o temporário — o destino final nunca chega a existir.
     */
    private void validarSaidaTemporaria(Path temporario, RemuxTarefa tarefa, RetratoDoMkv origem)
            throws IOException, InterruptedException, TimeoutException {
        if (!Files.isRegularFile(temporario) || Files.size(temporario) == 0) {
            throw new RemuxerException("mkvmerge não produziu um arquivo temporário válido: " + temporario);
        }
        RetratoDoMkv montado = retratar(temporario, "MKV temporário não pôde ser identificado: ");
        boolean video = montado.trilhas().stream().anyMatch(t -> "video".equals(t.tipo()));
        boolean audio = montado.trilhas().stream().anyMatch(t -> "audio".equals(t.tipo()));
        boolean legendaNossa = montado.trilhas().stream()
            .anyMatch(t -> t.legenda() && t.emPortugues() && NOME_FAIXA_PTBR.equals(t.nome()));
        boolean entrouLegenda = tarefa.caminhoLegenda() != null;
        if (entrouLegenda && (!video || !audio || !legendaNossa)) {
            throw new RemuxerException("Validação do MKV temporário falhou: vídeo=" + video
                + ", áudio=" + audio + ", faixa \"" + NOME_FAIXA_PTBR + "\"=" + legendaNossa + ".");
        }
        if (tarefa.caminhoFaixaUnica() != null) {
            origem.problemaDe(montado, entrouLegenda).ifPresent(problema -> {
                throw new RemuxerException("O MKV montado não foi publicado: " + problema + ".");
            });
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: promove o temporário validado ao nome final sem
     * substituir arquivo que tenha surgido durante a execução.
     *
     * <p>INVARIANTES DO DOMÍNIO: não usa {@code REPLACE_EXISTING}; o move simples
     * na mesma pasta preserva a semântica de falhar se o destino existir.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: colisão vira exceção específica e o
     * temporário é removido pelo chamador.
     */
    private void publicarSemSobrescrever(Path temporario, Path destinoFinal) throws IOException {
        try {
            Files.move(temporario, destinoFinal);
        } catch (FileAlreadyExistsException e) {
            throw new SaidaRemuxJaExisteException("Destino surgiu durante o remux e foi preservado: " + destinoFinal);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: elimina somente o parcial exclusivo desta execução.
     *
     * <p>INVARIANTES DO DOMÍNIO: nunca recebe nem remove o destino final.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: registra aviso para limpeza manual sem
     * mascarar a falha original.
     */
    private void excluirTemporario(Path temporario) {
        try {
            Files.deleteIfExists(temporario);
        } catch (IOException e) {
            log.warn("Não foi possível remover parcial exclusivo {}: {}", temporario, e.getMessage());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: abstrai a fronteira com processos externos para testes
     * determinísticos de timeout, falha e publicação.
     *
     * <p>INVARIANTES DO DOMÍNIO: devolve código e streams completos do processo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga I/O, interrupção ou timeout ao
     * adaptador.
     */
    @FunctionalInterface
    interface ProcessoRunner {
        ProcessoExternoUtil.Resultado executar(List<String> comando, Duration timeout, boolean mesclarErro)
            throws IOException, InterruptedException, TimeoutException;
    }
}

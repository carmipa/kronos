package org.traducao.projeto.remuxer.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.traducao.projeto.remuxer.domain.PlanoRemux;
import org.traducao.projeto.remuxer.domain.RemuxTarefa;
import org.traducao.projeto.remuxer.domain.RemuxerException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: pareia vídeos MKV e legendas finais de forma
 * determinística, gerando nomes de saída limpos para a etapa de remux.
 *
 * <p>INVARIANTES DO DOMÍNIO: uma legenda não atende dois vídeos; a legenda com o
 * nome de um vídeo da pasta é dele, completa ou parcial, e não vai para outro;
 * episódio 01 nunca casa por prefixo com 010; empates de mesma prioridade são
 * reportados como ambíguos; destinos não colidem.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pastas ilegíveis lançam
 * {@link RemuxerException}; ausência ou ambiguidade vira aviso sem tarefa.
 */
@Service
public class MapeadorMidiaService {
    private static final Logger log = LoggerFactory.getLogger(MapeadorMidiaService.class);
    private static final Comparator<Path> ORDEM_NOME = Comparator.comparing(
        p -> p.getFileName().toString().toLowerCase(Locale.ROOT));
    private static final Pattern EPISODIO_OCIDENTAL = Pattern.compile(
        "(?i)(?:S\\d{1,2})?E(\\d{1,3})(?!\\d)");
    private static final Pattern EPISODIO_ROTULO = Pattern.compile(
        "(?i)\\b(?:ep|eps|episode|ep\\.|eps\\.)\\s*?(\\d{1,3})(?!\\d)");
    private static final Pattern EPISODIO_SEPARADOR = Pattern.compile(
        "(?i)(?:\\s+-\\s+|_-_|_[\\s]*-[\\s_-]*)\\s*?(\\d{1,3})(?!\\d)");
    private static final Pattern EPISODIO_FALLBACK = Pattern.compile("(?<!\\d)(\\d{2,3})(?!\\d)");
    private static final Pattern TEMPORADA_OCIDENTAL = Pattern.compile("(?i)S(\\d{1,2})E\\d{1,3}(?!\\d)");
    private static final Pattern PARENTESES_TECNICOS = Pattern.compile(
        "(?i)\\([^)]*(?:720p|1080p|2160p|4k|x26[45]|av1|hevc|10bit|8bit|dual\\s*audio|bd(?:rip)?|web[- .]?dl)[^)]*\\)");
    /** A 2.1 grava "Ep_PT-BR.parcial.ass" quando falta fala: é estado da legenda, não parte do nome. */
    private static final Pattern MARCA_PARCIAL = Pattern.compile("(?i)\\.parcial$");
    /** Número que não é episódio: codec, resolução, cor, quadros, áudio, faixa e o CRC de oito dígitos. */
    private static final Pattern NUMERO_TECNICO = Pattern.compile("(?i)(?:\\b|(?<=_))(?:"
        + "[xh][. ]?26[45]|(?:bd|hd|web)?\\d{3,4}[pi]|\\d{3,4}x\\d{3,4}|\\d{1,2}[- ]?bits?|hi10p?"
        + "|\\d{2,3}[ ]?fps|\\d{2,4}[ ]?kbps|track[ ]?\\d+|[0-9a-f]{8})(?![\\p{L}\\p{N}])");
    private static final Pattern SUFIXOS_LEGENDA = Pattern.compile(
        "(?i)(?:[\\s._-]+(?:track\\s*\\d+|pt[-_ ]?br|ptbr|eng(?:lish)?|en|full|forced|signs|songs))+$");
    /** Marca de faixa auxiliar como palavra inteira: "Songstress" e "Designs" são título, "SignsSongs" é marca. */
    private static final Pattern MARCA_AUXILIAR = Pattern.compile(
        "(?i)(?:\\b|(?<=_))(?:forced|signs|songs)+(?:subs?)?(?![\\p{L}\\p{N}])");

    /**
     * PROPÓSITO DE NEGÓCIO: mantém a API histórica que entrega somente a fila,
     * delegando ao plano auditável a decisão de pareamento.
     *
     * <p>INVARIANTES DO DOMÍNIO: a lista contém apenas tarefas não ambíguas e
     * destinos únicos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga falha de leitura; problemas de
     * pareamento ficam fora da lista e registrados no log.
     */
    public List<RemuxTarefa> construirFilaProcessamento(Path pastaVideos, Path pastaLegendas, Path pastaSaida) {
        return construirPlano(pastaVideos, pastaLegendas, pastaSaida).tarefas();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: constrói o dry-run interno do remux com tarefas,
     * ausências, ambiguidades e nomes finais previsíveis.
     *
     * <p>INVARIANTES DO DOMÍNIO: pareamento por arquivo único só ocorre com um de
     * cada; nos lotes, identidade normalizada precede episódio e a melhor
     * candidata precisa ser única; a legenda parcial que entra na fila é avisada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: diretório inválido/ilegível lança
     * exceção; item problemático é preservado e descrito em {@code avisos}.
     */
    public PlanoRemux construirPlano(Path pastaVideos, Path pastaLegendas, Path pastaSaida) {
        validarDiretorios(pastaVideos, pastaLegendas, pastaSaida);
        List<Path> mkvs = listar(pastaVideos, ".mkv");
        List<Path> legendasDisponiveis = listarLegendas(pastaLegendas);
        List<Path> todasLegendas = List.copyOf(legendasDisponiveis);
        List<RemuxTarefa> tarefas = new ArrayList<>();
        List<String> avisos = new ArrayList<>();
        Set<String> destinos = new HashSet<>();
        int semLegenda = 0;
        int ambiguos = 0;

        for (Path mkv : mkvs) {
            SelecaoLegenda selecao = selecionarLegenda(mkv, mkvs, todasLegendas, legendasDisponiveis);
            if (selecao.legenda() == null) {
                if (selecao.ambigua()) {
                    ambiguos++;
                } else {
                    semLegenda++;
                }
                avisos.add(selecao.motivo());
                log.warn(selecao.motivo());
                continue;
            }

            Path legenda = selecao.legenda();
            String nomeSaida = gerarNomeSaidaLimpo(mkv, legenda);
            String chaveDestino = nomeSaida.toLowerCase(Locale.ROOT);
            if (!destinos.add(chaveDestino)) {
                ambiguos++;
                String aviso = "Destino duplicado para " + mkv.getFileName() + ": " + nomeSaida
                    + ". O item foi bloqueado para evitar sobrescrita.";
                avisos.add(aviso);
                log.warn(aviso);
                continue;
            }

            legendasDisponiveis.remove(legenda);
            Path destino = pastaSaida.resolve(nomeSaida);
            RemuxTarefa tarefa = new RemuxTarefa(mkv.getFileName().toString(), mkv, legenda, destino);
            tarefas.add(tarefa);
            if (tarefa.legendaParcial()) {
                String aviso = "Legenda parcial para " + mkv.getFileName() + ": " + legenda.getFileName()
                    + " tem fala sem tradução, e o MKV sai com ela assim.";
                avisos.add(aviso);
                log.warn(aviso);
            }
            log.info("Pareado com segurança: {} -> {} -> {}", mkv.getFileName(), legenda.getFileName(), nomeSaida);
        }

        return new PlanoRemux(tarefas, mkvs.size(), todasLegendas.size(), semLegenda, ambiguos, avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: seleciona uma única legenda completa e preferencialmente
     * PT-BR para um vídeo, recusando empate silencioso.
     *
     * <p>INVARIANTES DO DOMÍNIO: igualdade de identidade é case-insensitive;
     * fallback por episódio exige episódio igual e unicidade após pontuação; quando
     * vídeo e legenda trazem temporada ({@code SxxEyy}), a temporada também tem de ser
     * igual; legenda SEM temporada não vai para o especial {@code S00} se o lote tem o
     * episódio regular de mesmo número. Sem essas duas, o especial S00E01 do Gundam ZZ,
     * que vem antes na ordem dos nomes, levou a legenda do episódio 1 em 09/10/2026 e o
     * MKV publicado saiu com o vídeo de 4 minutos e a legenda de 24. Pelo episódio, a
     * legenda com o nome de outro vídeo da pasta não é candidata, e a que serve a dois
     * vídeos espera a pessoa: com os sete PV do Gundam 00 na mesma pasta, o vídeo 04
     * levava a legenda do 05. O mesmo vale para duas versões do mesmo episódio na pasta. A
     * parcial nunca é escolhida calada ao lado de uma completa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve seleção vazia com motivo de
     * ausência ou ambiguidade; o especial que perde a legenda sem temporada para o
     * regular recebe um motivo que diz isso.
     *
     * @param todasLegendas as legendas da pasta, inclusive as já entregues a outros vídeos
     * @param legendas      as que ainda estão livres
     */
    private SelecaoLegenda selecionarLegenda(Path mkv, List<Path> todosVideos, List<Path> todasLegendas,
                                             List<Path> legendas) {
        if (todosVideos.size() == 1 && legendas.size() == 1) {
            if (ehFaixaAuxiliar(mkv, legendas.get(0))) {
                return new SelecaoLegenda(null, false,
                    "A única legenda disponível é auxiliar (Forced/Signs/Songs) para "
                        + mkv.getFileName() + "; o remux exige a faixa completa PT-BR.");
            }
            return new SelecaoLegenda(legendas.get(0), false, "Pareamento por arquivo único.");
        }

        List<Path> candidatas = legendas.stream()
            .filter(p -> mesmoNome(mkv, p) && !eDeOutraVersao(mkv, p, todosVideos)).toList();
        boolean peloEpisodio = candidatas.isEmpty();
        if (peloEpisodio) {
            candidatas = legendasDoEpisodio(mkv, todosVideos, legendas);
        }
        if (candidatas.isEmpty()) {
            String motivo = especialComRegularDoMesmoNumero(mkv, todosVideos)
                ? " É especial (S00) e o lote tem o episódio regular de mesmo número: legenda sem"
                    + " temporada fica com o regular; para o especial, a legenda precisa dizer S00E"
                    + lerEpisodio(mkv).numero() + "."
                : numeroEDoTitulo(mkv, todosVideos)
                    ? " O número " + lerEpisodio(mkv).numero() + " se repete em outros vídeos da pasta e não diz qual é"
                        + " o episódio: a legenda precisa ter o nome do vídeo."
                    : " Nenhum nome ou episódio compatível foi encontrado.";
            return new SelecaoLegenda(null, false, "Legenda ausente para " + mkv.getFileName() + "." + motivo);
        }

        List<Path> completas = candidatas.stream().filter(p -> !ehFaixaAuxiliar(mkv, p)).toList();
        if (completas.isEmpty()) {
            return new SelecaoLegenda(null, false,
                "Somente legendas auxiliares Forced/Signs/Songs foram encontradas para "
                    + mkv.getFileName() + "; o remux exige a faixa completa PT-BR.");
        }
        candidatas = completas;

        int melhorPontuacao = candidatas.stream().mapToInt(this::pontuarLegenda).max().orElse(Integer.MIN_VALUE);
        List<Path> melhores = candidatas.stream()
            .filter(p -> pontuarLegenda(p) == melhorPontuacao)
            .sorted(ORDEM_NOME)
            .toList();
        if (melhores.size() != 1) {
            return new SelecaoLegenda(null, true,
                "Pareamento ambíguo para " + mkv.getFileName() + ": "
                    + melhores.stream().map(p -> p.getFileName().toString()).toList()
                    + ". Mantenha apenas a legenda completa correta ou padronize os nomes.");
        }
        Path escolhida = melhores.get(0);
        if (RemuxTarefa.ehParcial(escolhida)) {
            List<Path> doEpisodio = peloEpisodio || !lerEpisodio(mkv).marcado()
                ? List.of() : legendasDoEpisodio(mkv, todosVideos, legendas);
            List<String> completasAoLado = Stream.concat(candidatas.stream(), doEpisodio.stream())
                .filter(p -> !RemuxTarefa.ehParcial(p) && !ehFaixaAuxiliar(mkv, p))
                .map(p -> p.getFileName().toString()).toList();
            if (!completasAoLado.isEmpty()) {
                return new SelecaoLegenda(null, true, "Pareamento ambíguo para " + mkv.getFileName() + ": a legenda "
                    + escolhida.getFileName() + " é parcial, e a pasta tem também " + completasAoLado
                    + ". Deixe na pasta só a que deve ir para o MKV.");
            }
        }
        List<String> disputam = temONomeInteiro(mkv, escolhida) ? List.of() : todosVideos.stream()
            .filter(v -> !v.equals(mkv))
            .filter(v -> peloEpisodio ? disputaALegenda(v, escolhida, todosVideos, todasLegendas)
                : mesmoNome(v, escolhida) && todasLegendas.stream().noneMatch(l -> temONomeInteiro(v, l)))
            .map(v -> v.getFileName().toString()).toList();
        if (!disputam.isEmpty()) {
            return new SelecaoLegenda(null, true, "Pareamento ambíguo para " + mkv.getFileName() + ": a legenda "
                + escolhida.getFileName() + " serve também a " + disputam
                + ". Dê à legenda o nome do vídeo dela.");
        }
        return new SelecaoLegenda(escolhida, false, "Pareamento determinístico.");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a legenda tem o nome do vídeo, descontados os dados técnicos, a faixa, o idioma
     * e a marca de parcial.
     *
     * <p>INVARIANTES DO DOMÍNIO: nome que some inteiro na limpeza não é igual a nenhum.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code false}.
     */
    private boolean mesmoNome(Path video, Path legenda) {
        String nome = normalizarIdentidade(video.getFileName().toString());
        return !nome.isEmpty() && nome.equals(normalizarIdentidade(legenda.getFileName().toString()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a legenda nasceu deste arquivo de vídeo: a 1.1 e a 2.1 acrescentam a faixa e o
     * idioma depois do nome inteiro dele, com grupo, resolução e CRC.
     *
     * <p>INVARIANTES DO DOMÍNIO: maiúsculas não contam; o nome limpo também é o mesmo, para "Obra 1" não ser dona
     * da legenda de "Obra 10".
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code false}.
     */
    private boolean temONomeInteiro(Path video, Path legenda) {
        return mesmoNome(video, legenda) && semExtensao(legenda.getFileName().toString()).toLowerCase(Locale.ROOT)
            .startsWith(semExtensao(video.getFileName().toString()).toLowerCase(Locale.ROOT));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa as legendas de duas versões do mesmo episódio na pasta. O nome limpo das duas é
     * igual, e a primeira da lista levava a legenda da outra, com o tempo de outro vídeo.
     *
     * <p>INVARIANTES DO DOMÍNIO: só vale quando a legenda traz o nome inteiro da outra versão e não o deste vídeo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code false}.
     */
    private boolean eDeOutraVersao(Path video, Path legenda, List<Path> todosVideos) {
        return !temONomeInteiro(video, legenda)
            && todosVideos.stream().anyMatch(v -> !v.equals(video) && temONomeInteiro(v, legenda));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista as legendas de outro nome que são do episódio do vídeo.
     *
     * <p>INVARIANTES DO DOMÍNIO: a legenda com o nome de um vídeo da pasta é dele e fica de fora; o número que é
     * do título não procura legenda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma compatível devolve lista vazia.
     */
    private List<Path> legendasDoEpisodio(Path mkv, List<Path> todosVideos, List<Path> legendas) {
        if (numeroEDoTitulo(mkv, todosVideos)) return List.of();
        return legendas.stream()
            .filter(p -> serveAoEpisodio(mkv, p, todosVideos))
            .filter(p -> todosVideos.stream().noneMatch(v -> mesmoNome(v, p)))
            .toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a legenda de outro nome é do mesmo episódio do vídeo.
     *
     * <p>INVARIANTES DO DOMÍNIO: o número é igual; quando os dois trazem temporada, ela também é; a legenda sem
     * temporada não vai para o especial S00 se a pasta tem o episódio regular de mesmo número.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem número devolve {@code false}.
     */
    private boolean serveAoEpisodio(Path video, Path legenda, List<Path> todosVideos) {
        Episodio doVideo = lerEpisodio(video);
        Episodio daLegenda = lerEpisodio(legenda);
        if (doVideo.numero() == null || !doVideo.numero().equals(daLegenda.numero())) return false;
        if (doVideo.temporada() != null && daLegenda.temporada() != null) {
            return doVideo.temporada().equals(daLegenda.temporada());
        }
        return !(daLegenda.temporada() == null && especialComRegularDoMesmoNumero(video, todosVideos));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece o especial S00 que divide o número com um episódio regular da pasta.
     *
     * <p>INVARIANTES DO DOMÍNIO: os dois trazem a temporada no nome.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem temporada ou sem número devolve {@code false}.
     */
    private boolean especialComRegularDoMesmoNumero(Path video, List<Path> todosVideos) {
        Episodio especial = lerEpisodio(video);
        if (especial.temporada() == null || especial.temporada() != 0) return false;
        return todosVideos.stream().filter(v -> !v.equals(video)).map(this::lerEpisodio).anyMatch(outro ->
            outro.temporada() != null && outro.temporada() > 0 && especial.numero().equals(outro.numero()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece o número que é do título, como o de "Gundam 00": nos extras sem número
     * próprio, ele é igual em todos, e qualquer legenda que sobrasse servia.
     *
     * <p>INVARIANTES DO DOMÍNIO: só o número sem marca de episódio, e só quando outro vídeo da pasta traz o mesmo,
     * também sem marca.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem número devolve {@code false}.
     */
    private boolean numeroEDoTitulo(Path video, List<Path> todosVideos) {
        Episodio episodio = lerEpisodio(video);
        return episodio.numero() != null && !episodio.marcado() && todosVideos.stream()
            .filter(v -> !v.equals(video)).map(this::lerEpisodio)
            .anyMatch(outro -> !outro.marcado() && episodio.numero().equals(outro.numero()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se outro vídeo da pasta tem o mesmo direito à legenda escolhida pelo episódio, para
     * a ordem alfabética não decidir por ninguém.
     *
     * <p>INVARIANTES DO DOMÍNIO: o vídeo que tem a própria legenda, mesmo já entregue, não disputa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem número não disputa.
     */
    private boolean disputaALegenda(Path outro, Path legenda, List<Path> todosVideos, List<Path> todasLegendas) {
        return serveAoEpisodio(outro, legenda, todosVideos)
            && todasLegendas.stream().noneMatch(l -> mesmoNome(outro, l));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prioriza a legenda de diálogo completa em PT-BR e o
     * formato ASS.
     *
     * <p>INVARIANTES DO DOMÍNIO: a pontuação serve apenas para desempate entre
     * candidatas já compatíveis com o vídeo; as auxiliares saíram antes, em {@link #ehFaixaAuxiliar}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem marcadores recebe pontuação
     * neutra e ainda precisa ser candidato único.
     */
    private int pontuarLegenda(Path legenda) {
        String nome = legenda.getFileName().toString().toLowerCase(Locale.ROOT);
        int pontos = 0;
        if (nome.contains("pt-br") || nome.contains("ptbr")) pontos += 100;
        if (nome.endsWith(".ass")) pontos += 20;
        if (nome.contains("full")) pontos += 10;
        // A Tradução Local grava o "_PT-BR.parcial.ass" AO LADO do final quando uma reexecução
        // termina com pendência e o final já existe. Com a mesma pontuação, o episódio ficava
        // "ambíguo" e fora do remux (auditoria da 2.1, 25/09/2026). O parcial não é entrega:
        // perde para o final, mas continua servindo quando é a única versão existente.
        if (RemuxTarefa.ehParcial(legenda)) pontos -= 50;
        return pontos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: identifica faixas auxiliares que não podem substituir
     * a legenda completa de diálogos.
     *
     * <p>INVARIANTES DO DOMÍNIO: comparação ignora caixa e usa marcadores
     * Forced/Signs/Songs como palavra inteira; a palavra que já está no nome do vídeo é
     * do título e não conta. Procurada dentro das palavras, a marca deixou sem MKV o
     * episódio 08 do Gundam SEED, "The Songstress of the Enemy Forces", em 02/01/2027.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem marcador é tratado como faixa
     * completa candidata.
     */
    private boolean ehFaixaAuxiliar(Path video, Path legenda) {
        return marcasAuxiliares(legenda) > marcasAuxiliares(video);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta as marcas de faixa auxiliar no nome do arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: só a palavra inteira conta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem marca devolve zero.
     */
    private long marcasAuxiliares(Path arquivo) {
        return MARCA_AUXILIAR.matcher(semExtensao(arquivo.getFileName().toString())).results().count();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cria nome final a partir da legenda revisada, removendo
     * release group, codec, resolução, CRC, track e idioma técnico.
     *
     * <p>INVARIANTES DO DOMÍNIO: nome termina em {@code _PTBR.mkv}, não contém
     * caracteres inválidos do Windows e nunca fica vazio; a marca de parcial é da
     * legenda e não passa para o MKV.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se a legenda não produzir base útil,
     * tenta o vídeo; em último caso usa {@code video_final}.
     */
    private String gerarNomeSaidaLimpo(Path video, Path legenda) {
        String base = sanitizarBase(semExtensao(legenda.getFileName().toString()));
        if (base.isBlank()) {
            base = sanitizarBase(semExtensao(video.getFileName().toString()));
        }
        if (base.isBlank()) {
            base = "video_final";
        }
        return base + "_PTBR.mkv";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reduz um nome de release à identidade legível usada
     * para comparar vídeo e legenda sem depender de caixa ou separadores.
     *
     * <p>INVARIANTES DO DOMÍNIO: metadados técnicos e marcadores de idioma/faixa
     * não participam da identidade.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome vazio produz identidade vazia.
     */
    private String normalizarIdentidade(String nome) {
        return sanitizarBase(semExtensao(nome))
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^\\p{L}\\p{N}]+", " ")
            .trim();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: remove ruído técnico preservando partes editoriais do
     * título, como {@code (Narrative)} e a numeração do episódio.
     *
     * <p>INVARIANTES DO DOMÍNIO: grupos entre parênteses só são removidos quando
     * contêm marcadores técnicos conhecidos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: caracteres proibidos são substituídos
     * por espaço e o resultado pode ser vazio para o chamador tratar.
     */
    private String sanitizarBase(String valor) {
        String limpo = valor == null ? "" : valor;
        limpo = limpo.replaceAll("^(?:\\[[^]]+])+\\s*", "");
        limpo = limpo.replaceAll("\\[[^]]+]", " ");
        limpo = PARENTESES_TECNICOS.matcher(limpo).replaceAll(" ");
        limpo = limpo.replace('_', ' ');
        limpo = limpo.replaceAll("(?i)\\b(?:720p|1080p|2160p|4k|x26[45]|av1|hevc|10bit|8bit|bd(?:rip)?|web[- .]?dl|dual\\s*audio)\\b", " ");
        limpo = limpo.replaceAll("(?i)\\b[0-9a-f]{8}\\b", " ");
        limpo = SUFIXOS_LEGENDA.matcher(limpo).replaceAll("");
        limpo = limpo.replaceAll("[<>:\"/\\\\|?*\\p{Cc}]", " ");
        limpo = limpo.replaceAll("\\s+-\\s+", " - ");
        limpo = limpo.replaceAll("\\s+", " ").trim();
        return limpo.replaceAll("[. ]+$", "");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê o episódio de um nome de arquivo, com as marcas explícitas antes do último número
     * solto, para comparar vídeo e legenda de nomes diferentes.
     *
     * <p>INVARIANTES DO DOMÍNIO: dois ou três dígitos; o número técnico ("x265", "10bit", "Track12", o CRC) não é
     * episódio. O 265 de "x265" era, e juntava todos os arquivos do mesmo grupo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem número confiável, o número é {@code null}.
     */
    private Episodio lerEpisodio(Path arquivo) {
        String nome = NUMERO_TECNICO.matcher(semExtensao(arquivo.getFileName().toString())).replaceAll(" ");
        Integer temporada = extrairTemporada(nome);
        for (Pattern padrao : List.of(EPISODIO_OCIDENTAL, EPISODIO_ROTULO, EPISODIO_SEPARADOR)) {
            Matcher matcher = padrao.matcher(nome);
            if (matcher.find()) return new Episodio(padLeft(matcher.group(1)), temporada, true);
        }
        Matcher solto = EPISODIO_FALLBACK.matcher(nome);
        String ultimo = null;
        while (solto.find()) ultimo = solto.group(1);
        return new Episodio(padLeft(ultimo), temporada, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê a temporada declarada no nome ({@code S01E02} → 1,
     * {@code S00E01} → 0, o especial), para que o pareamento por episódio não junte
     * temporadas diferentes de mesmo número de episódio.
     *
     * <p>INVARIANTES DO DOMÍNIO: só a forma {@code SxxEyy} conta como temporada
     * declarada; {@code S01} e {@code S1} são a mesma temporada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem {@code SxxEyy} devolve {@code null}
     * (temporada não declarada), nunca lança.
     */
    private Integer extrairTemporada(String nome) {
        if (nome == null) return null;
        Matcher matcher = TEMPORADA_OCIDENTAL.matcher(nome);
        return matcher.find() ? Integer.valueOf(matcher.group(1)) : null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: padroniza episódio de um dígito para comparação.
     *
     * <p>INVARIANTES DO DOMÍNIO: números com dois ou três dígitos são preservados.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada nula permanece nula.
     */
    private String padLeft(String numero) {
        if (numero == null) return null;
        return numero.length() == 1 ? "0" + numero : numero;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: valida as três pastas que delimitam a operação.
     *
     * <p>INVARIANTES DO DOMÍNIO: vídeo e legenda são diretórios existentes; saída
     * existe antes do planejamento.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança exceção antes de listar arquivos.
     */
    private void validarDiretorios(Path videos, Path legendas, Path saida) {
        if (!Files.isDirectory(videos) || !Files.isDirectory(legendas) || !Files.isDirectory(saida)) {
            throw new RemuxerException("Diretórios de vídeos, legendas ou saída não estão disponíveis.");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista arquivos de uma extensão em ordem estável.
     *
     * <p>INVARIANTES DO DOMÍNIO: somente arquivos regulares diretos são incluídos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de I/O vira exceção de domínio.
     */
    private List<Path> listar(Path pasta, String extensao) {
        try (Stream<Path> stream = Files.list(pasta)) {
            return stream.filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(extensao))
                .sorted(ORDEM_NOME)
                .toList();
        } catch (IOException e) {
            throw new RemuxerException("Erro ao listar arquivos em " + pasta, e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lista ASS e SRT finais em ordem determinística.
     *
     * <p>INVARIANTES DO DOMÍNIO: outros formatos e subdiretórios são ignorados.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de leitura vira exceção de domínio.
     */
    private List<Path> listarLegendas(Path pasta) {
        try (Stream<Path> stream = Files.list(pasta)) {
            return new ArrayList<>(stream.filter(Files::isRegularFile)
                .filter(p -> {
                    String nome = p.getFileName().toString().toLowerCase(Locale.ROOT);
                    return nome.endsWith(".ass") || nome.endsWith(".srt");
                })
                .sorted(ORDEM_NOME)
                .toList());
        } catch (IOException e) {
            throw new RemuxerException("Erro ao listar legendas em " + pasta, e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: remove a extensão final do nome e, na legenda incompleta, a marca de parcial.
     *
     * <p>INVARIANTES DO DOMÍNIO: pontos internos do título são preservados.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem extensão é devolvido integral.
     */
    private String semExtensao(String nome) {
        int ponto = nome.lastIndexOf('.');
        return MARCA_PARCIAL.matcher(ponto > 0 ? nome.substring(0, ponto) : nome).replaceFirst("");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que o nome de um arquivo diz sobre o episódio.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code marcado} é verdadeiro quando o número veio com traço, rótulo ou
     * {@code SxxEyy}, e falso quando é só o último número do nome.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: número e temporada ausentes são {@code null}.
     */
    private record Episodio(String numero, Integer temporada, boolean marcado) {}

    /**
     * PROPÓSITO DE NEGÓCIO: transporta a decisão interna de pareamento e sua
     * justificativa para o construtor do plano.
     *
     * <p>INVARIANTES DO DOMÍNIO: legenda nula sempre possui motivo; ambígua indica
     * múltiplas candidatas equivalentes.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ausência é representada sem exceção.
     */
    private record SelecaoLegenda(Path legenda, boolean ambigua, String motivo) {}
}

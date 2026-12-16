package org.traducao.projeto.revisaoLore.application;

import com.fasterxml.jackson.databind.JsonNode;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.FalasRevisadas;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.revisaoLore.domain.exceptions.RevisaoLoreException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: lê, nos caches da obra escolhida, as falas que uma pessoa revisou, para a Revisão de
 * Lore não trocar nenhuma delas.
 *
 * <p>INVARIANTES DO DOMÍNIO: só leitura, e cada arquivo é lido uma vez. Quem diz de que obra é o cache é a
 * proveniência dele; o antigo, que não a tem, entra, porque pode ser desta obra. Cache que não abre impede a
 * revisão quando pode ser desta obra: está numa pasta que tem outro cache dela, ou nenhum cache dela abriu.
 * Fora disso só avisa, porque um arquivo ruim de outra obra não pode travar todas. O cache da tradução sem lore
 * e o do karaokê não entram.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link RevisaoLoreException} com a mensagem pronta para a tela, antes
 * de qualquer legenda mudar. Pasta de cache ausente, ou obra sem cache, devolve uma lista vazia com o aviso.
 */
@Service
public class LeitorRevisadasDaObra {

    private static final int ARQUIVOS_NA_MENSAGEM = 5;

    private final CacheManutencaoService cacheService;
    private final String diretorioCache;

    /**
     * PROPÓSITO DE NEGÓCIO: o que a leitura dos caches trouxe.
     * <p>INVARIANTES DO DOMÍNIO: {@code caches} conta só os que entraram; {@code avisos} são linhas prontas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida.
     *
     * @param falas as falas revisadas da obra
     * @param caches quantos arquivos da obra foram lidos
     * @param avisos o que a pessoa precisa saber antes de a revisão começar
     */
    public record Leitura(FalasRevisadas falas, int caches, List<String> avisos) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: liga o leitor à pasta de cache em que a tradução grava.
     * <p>INVARIANTES DO DOMÍNIO: a pasta é a da configuração, a mesma das outras telas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lê nada aqui.
     */
    public LeitorRevisadasDaObra(CacheManutencaoService cacheService,
            @ConfigProperty(name = "tradutor.diretorio-cache", defaultValue = "cache") String diretorioCache) {
        this.cacheService = cacheService;
        this.diretorioCache = diretorioCache;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas revisadas da obra, ou a recusa quando não dá para saber quais são.
     * <p>INVARIANTES DO DOMÍNIO: as regras da classe; nada é gravado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link RevisaoLoreException} quando a pasta não pode ser listada ou um
     * cache que pode ser desta obra não abre.
     *
     * @param contextoId a obra escolhida na tela
     */
    public Leitura ler(String contextoId) {
        Path raiz = DiretorioBaseKronos.resolver(diretorioCache).toAbsolutePath().normalize();
        List<EntradaCache> entradas = new ArrayList<>();
        Set<Path> pastasDaObra = new HashSet<>();
        Map<Path, String> ilegiveis = new LinkedHashMap<>();
        int caches = 0;
        for (Path arquivo : listar(raiz)) {
            try {
                CacheManutencaoService.DocumentoEditavel documento = cacheService.carregar(arquivo);
                String obra = documento.proveniencia() == null ? null : documento.proveniencia().contextoId();
                boolean semObra = obra == null || obra.isBlank();
                if (!semObra && !obra.strip().equals(contextoId.strip())) {
                    continue;
                }
                if (!semObra) {
                    pastasDaObra.add(arquivo.getParent());
                }
                documento.entradas().forEach(no -> entradas.add(entrada(no)));
                caches++;
            } catch (IOException | RuntimeException e) {
                ilegiveis.put(arquivo, TextoEmUmaLinha.semControles(e.getMessage()));
            }
        }
        recusarSePodeSerDestaObra(raiz, pastasDaObra, ilegiveis);
        return new Leitura(new FalasRevisadas(entradas), caches, avisos(raiz, caches, ilegiveis));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os caches da tradução com lore, em todas as obras.
     * <p>INVARIANTES DO DOMÍNIO: a lista é a mesma das telas de correção do cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta ausente devolve lista vazia; pasta que não pode ser listada lança
     * {@link RevisaoLoreException}.
     */
    private List<Path> listar(Path raiz) {
        if (!Files.isDirectory(raiz)) {
            return List.of();
        }
        try {
            return cacheService.listarCachesTraducaoBase(raiz);
        } catch (IOException | UncheckedIOException e) {
            throw new RevisaoLoreException("A Revisão de Lore não começou, e nenhuma legenda mudou. A pasta de cache "
                + raiz + " não pôde ser lida, e é nela que o programa reconhece as falas que você revisou: "
                + TextoEmUmaLinha.semControles(e.getMessage()) + ". O que fazer: confira se a pasta abre no Windows "
                + "e rode de novo.", e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: para a revisão antes de ela começar quando um cache que não abre pode guardar falas
     * revisadas desta obra.
     * <p>INVARIANTES DO DOMÍNIO: a regra é a da classe; a mensagem diz quais arquivos, o defeito de cada um e o
     * que fazer.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link RevisaoLoreException}; sem motivo para parar, só volta.
     */
    private static void recusarSePodeSerDestaObra(Path raiz, Set<Path> pastasDaObra, Map<Path, String> ilegiveis) {
        List<Path> suspeitos = ilegiveis.keySet().stream()
            .filter(arquivo -> pastasDaObra.isEmpty() || pastasDaObra.contains(arquivo.getParent())).toList();
        if (suspeitos.isEmpty()) {
            return;
        }
        StringBuilder mensagem = new StringBuilder("A Revisão de Lore não começou, e nenhuma legenda mudou. ")
            .append(pastasDaObra.isEmpty()
                ? "Nenhum cache desta obra abriu, e um destes pode ser o dela: "
                : "Na pasta de cache desta obra há arquivo que não abre: ")
            .append("sem ele, uma fala que você revisou poderia ser trocada.");
        for (Path arquivo : suspeitos.subList(0, Math.min(ARQUIVOS_NA_MENSAGEM, suspeitos.size()))) {
            mensagem.append(" Em ").append(raiz.relativize(arquivo.getParent())).append(": ")
                .append(ilegiveis.get(arquivo).replace("; os outros seguem", ""));
        }
        if (suspeitos.size() > ARQUIVOS_NA_MENSAGEM) {
            mensagem.append(" E mais ").append(suspeitos.size() - ARQUIVOS_NA_MENSAGEM).append(" arquivo(s).");
        }
        throw new RevisaoLoreException(mensagem.append(" O que fazer: conserte o arquivo, ou ponha no lugar a última "
            + "cópia boa de backups/traducao-cache, e rode a Revisão de Lore de novo.").toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a pessoa precisa saber e não impede a revisão.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por assunto; nada a dizer devolve lista vazia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static List<String> avisos(Path raiz, int caches, Map<Path, String> ilegiveis) {
        List<String> avisos = new ArrayList<>();
        if (caches == 0) {
            avisos.add("Não há cache desta obra em " + raiz + ": as falas que você revisou não puderam ser "
                + "reconhecidas nesta rodada e podem ser corrigidas como as outras.");
        }
        ilegiveis.forEach((arquivo, motivo) -> avisos.add("Um cache da pasta "
            + raiz.relativize(arquivo.getParent()) + ", que não é a desta obra, não abriu. Não impede esta revisão. "
            + motivo));
        return List.copyOf(avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala do cache com os campos que dizem quem a escreveu.
     * <p>INVARIANTES DO DOMÍNIO: campo ausente ou que não é texto vira {@code null}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static EntradaCache entrada(JsonNode no) {
        return new EntradaCache(no.path("indice").asInt(-1), null, no.path("original").textValue(),
            no.path("traduzido").textValue(), null, null, no.path("origem").textValue(),
            no.path("impressao").textValue());
    }
}

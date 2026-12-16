package org.traducao.projeto.traducaoCorrige.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService.DocumentoEditavel;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.traducaoCorrige.domain.ContagemDeAutoria;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * PROPÓSITO DE NEGÓCIO: o cache passou a dizer quem escreveu cada fala, mas o que foi revisado antes disso não
 * tem esse registro. Esta operação o coloca, a partir de uma lista preparada com o histórico dos arquivos, para
 * a próxima tradução não refazer nem corrigir a fala que uma pessoa já tinha revisado.
 *
 * <p>INVARIANTES DO DOMÍNIO: ensaio por padrão, sem tocar em nada; nunca muda tradução, original, posição,
 * ordem nem a data do arquivo. Só é marcada a fala cuja posição, original e tradução ainda são os da lista; a
 * que divergiu fica sem registro nenhum e sai no relatório. As falas fora da lista só são registradas como do
 * programa se o arquivo ainda é o que foi examinado: se mudou depois, não se sabe quem mexeu. Só mexe nos
 * caches de tradução citados na lista, com ou sem lore; o de karaokê fica fora. Rodar de novo não muda nada,
 * e uma lista maior marca o que faltava.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: lista com erro para tudo antes do primeiro cache; arquivo que não abre, não
 * existe ou mudou no meio fica como está, entra em {@link Relatorio#falhas()} e os outros seguem.
 */
public class RegistrarRevisoesNoCacheUseCase {

    private static final String MOTIVO = "registro-de-revisoes";

    private final CacheManutencaoService manutencao;
    private final ObjectMapper json;

    /**
     * PROPÓSITO DE NEGÓCIO: usa a porta de manutenção do cache, com as cópias e as conferências dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: não guarda estado entre execuções.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda as referências.
     */
    public RegistrarRevisoesNoCacheUseCase(CacheManutencaoService manutencao, ObjectMapper json) {
        this.manutencao = manutencao;
        this.json = json;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que o operador lê antes de aplicar e depois de aplicado.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma contagem por obra, que é a primeira pasta do caminho; as divergências e as
     * falhas são linhas únicas, prontas para a tela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    public record Relatorio(Map<String, ContagemDeAutoria> obras, List<String> divergencias, List<String> falhas) {

        /**
         * PROPÓSITO DE NEGÓCIO: a soma de todas as obras.
         * <p>INVARIANTES DO DOMÍNIO: igual à soma das linhas.
         * <p>COMPORTAMENTO EM CASO DE FALHA: sem obras, tudo zero.
         */
        public ContagemDeAutoria total() {
            return obras.values().stream().reduce(ContagemDeAutoria.ZERO, ContagemDeAutoria::mais);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: marca as revisões da lista e registra as outras falas dos mesmos arquivos.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver a classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} só para a lista ou a pasta de caches.
     *
     * @param aplicar {@code false} examina tudo e não grava nada
     */
    public Relatorio registrar(Path raizCache, Path lista, boolean aplicar) throws IOException {
        return percorrer(raizCache, lista, aplicar, this::registrarNoDocumento);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira o registro dos arquivos da lista, para voltar a usar uma versão do programa que
     * não o conhece. As falas revisadas voltam a ficar sem proteção.
     *
     * <p>INVARIANTES DO DOMÍNIO: tira também as marcas postas depois desta operação; traduções não mudam.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: o mesmo de {@link #registrar}.
     *
     * @param aplicar {@code false} examina tudo e não grava nada
     */
    public Relatorio desfazer(Path raizCache, Path lista, boolean aplicar) throws IOException {
        return percorrer(raizCache, lista, aplicar, (documento, daLista, divergencias) -> {
            int retiradas = 0;
            for (JsonNode no : documento.entradas()) {
                if (no instanceof ObjectNode entrada && CacheManutencaoService.retirarAutoria(entrada)) {
                    retiradas++;
                }
            }
            return new ContagemDeAutoria(1, 0, 0, 0, 0, documento.entradas().size() - retiradas, retiradas, 0, 0);
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que fazer com um cache aberto.
     *
     * <p>INVARIANTES DO DOMÍNIO: só mexe no documento em memória.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @FunctionalInterface
    private interface Operacao {
        ContagemDeAutoria em(DocumentoEditavel documento, ListaDeRevisoes.Arquivo daLista, List<String> divergencias);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: passa a operação por cada cache da lista e junta o relatório por obra.
     *
     * <p>INVARIANTES DO DOMÍNIO: a lista é lida inteira antes; só entra cache de tradução que está debaixo da
     * pasta; grava só o arquivo que mudou, e só quando é para aplicar. A divergência de um arquivo que falhou
     * não é contada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: ver a classe.
     */
    private Relatorio percorrer(Path raizCache, Path lista, boolean aplicar, Operacao operacao) throws IOException {
        ListaDeRevisoes revisoes = ListaDeRevisoes.ler(lista, json);
        Path raiz = raizCache.toAbsolutePath().normalize();
        if (!Files.isDirectory(raiz)) {
            throw new IOException("a pasta de caches não existe: " + raiz);
        }
        Map<String, ContagemDeAutoria> obras = new TreeMap<>();
        List<String> divergencias = new ArrayList<>();
        List<String> falhas = new ArrayList<>();
        for (ListaDeRevisoes.Arquivo daLista : revisoes.arquivos()) {
            ContagemDeAutoria contagem;
            try {
                Path arquivo = raiz.resolve(daLista.caminho()).normalize();
                if (!ehCacheDeTraducao(raiz, arquivo)) {
                    throw new IOException("não é um cache de tradução desta pasta");
                }
                List<String> doArquivo = new ArrayList<>();
                DocumentoEditavel documento = manutencao.carregar(arquivo);
                contagem = operacao.em(documento, daLista, doArquivo);
                if (aplicar && contagem.mudou()) {
                    manutencao.salvarSoAutoria(documento, MOTIVO);
                }
                divergencias.addAll(doArquivo);
            } catch (IOException | RuntimeException e) {
                contagem = ContagemDeAutoria.FALHA;
                falhas.add(TextoEmUmaLinha.semControles(daLista.caminho() + ": " + e.getMessage()));
            }
            obras.merge(daLista.caminho().split("[/\\\\]")[0], contagem, ContagemDeAutoria::mais);
        }
        return new Relatorio(obras, divergencias, falhas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede a lista de alcançar arquivo que não é cache de tradução de legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: o arquivo existe debaixo da pasta de caches; o da tradução sem lore entra, o do
     * karaokê não.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida, é falso; não lança.
     */
    private static boolean ehCacheDeTraducao(Path raiz, Path arquivo) {
        if (!arquivo.startsWith(raiz) || !arquivo.toString().endsWith(".cache.json") || !Files.isRegularFile(arquivo)) {
            return false;
        }
        for (Path pasta : raiz.relativize(arquivo)) {
            if (ProvenienciaCache.SUBPASTA_KARAOKE.equalsIgnoreCase(pasta.toString())) {
                return false;
            }
        }
        return true;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide, fala a fala, quem escreveu o que está no cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: a revisão da lista vence o registro do programa, porque a lista pode crescer
     * depois; a marca que já existe fica como está; a fala que divergiu e, em arquivo que mudou, as de fora da
     * lista não ganham registro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; elemento que não é uma entrada conta como sem registro.
     */
    private ContagemDeAutoria registrarNoDocumento(DocumentoEditavel documento, ListaDeRevisoes.Arquivo daLista,
            List<String> divergencias) {
        boolean mesmoArquivo = documento.saiuDe(daLista.sha256());
        int marcadas = 0;
        int jaMarcadas = 0;
        int registradas = 0;
        int jaRegistradas = 0;
        int semRegistro = 0;
        Set<Integer> achadas = new HashSet<>();
        Map<Integer, ObjectNode> outras = new TreeMap<>();
        for (JsonNode no : documento.entradas()) {
            if (!(no instanceof ObjectNode entrada)) {
                semRegistro++;
                continue;
            }
            int indice = entrada.path("indice").asInt(-1);
            ListaDeRevisoes.Fala fala = daLista.falas().get(indice);
            if (fala != null && corresponde(fala, entrada)) {
                achadas.add(indice);
                if (CacheManutencaoService.marcarRevisaoInferida(entrada)) {
                    marcadas++;
                } else {
                    jaMarcadas++;
                }
            } else if (CacheManutencaoService.temAutoria(entrada)) {
                jaRegistradas++;
                outras.put(indice, entrada);
            } else if (fala == null && mesmoArquivo) {
                CacheManutencaoService.registrarComoDoPrograma(entrada);
                registradas++;
            } else {
                semRegistro++;
                outras.put(indice, entrada);
            }
        }
        int divergentes = 0;
        for (ListaDeRevisoes.Fala fala : daLista.falas().values()) {
            if (!achadas.contains(fala.indice())) {
                divergentes++;
                divergencias.add(divergencia(daLista.caminho(), fala, outras.get(fala.indice())));
            }
        }
        return new ContagemDeAutoria(1, marcadas, jaMarcadas, registradas, jaRegistradas, semRegistro, 0, divergentes,
            0);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a fala do cache ainda é a que foi examinada.
     *
     * <p>INVARIANTES DO DOMÍNIO: original e tradução iguais caractere a caractere.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: campo ausente não corresponde; não lança.
     */
    private static boolean corresponde(ListaDeRevisoes.Fala fala, ObjectNode entrada) {
        return fala.traduzido().equals(entrada.path("traduzido").textValue())
            && fala.original() != null && fala.original().equals(entrada.path("original").textValue());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz ao operador que fala da lista não foi marcada e por quê.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma linha, com os textos citados sem quebra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada nula quer dizer que a posição não existe mais no arquivo.
     */
    private static String divergencia(String caminho, ListaDeRevisoes.Fala fala, ObjectNode entrada) {
        String motivo;
        if (entrada == null) {
            motivo = "o cache não tem mais fala nesta posição";
        } else if (!entrada.path("original").asText().equals(fala.original())) {
            motivo = "o original agora é \"" + entrada.path("original").asText() + "\"; na lista, \""
                + fala.original() + "\"";
        } else {
            motivo = "a tradução agora é \"" + entrada.path("traduzido").asText() + "\"; na lista, \""
                + fala.traduzido() + "\"";
        }
        return TextoEmUmaLinha.semControles(caminho + " fala " + fala.indice() + ": " + motivo);
    }
}

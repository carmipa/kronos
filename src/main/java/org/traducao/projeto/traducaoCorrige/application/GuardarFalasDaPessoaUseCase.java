package org.traducao.projeto.traducaoCorrige.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService.DocumentoEditavel;
import org.traducao.projeto.traducaoCorrige.domain.FalaEmTrechos;
import org.traducao.projeto.traducaoCorrige.domain.FalaEscrita;
import org.traducao.projeto.traducaoCorrige.domain.FalasGuardadas;
import org.traducao.projeto.traducaoCorrige.domain.FalasGuardadas.Recusa;
import org.traducao.projeto.traducaoCorrige.domain.ports.TelemetriaCorrecaoPort;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * PROPÓSITO DE NEGÓCIO: guarda no cache de um episódio as falas que uma pessoa traduziu na tela, para a legenda final poder sair
 * sem que o modelo precise acertá-las.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Só escreve em fala que continua sem tradução, ou que tem o texto que a própria pessoa guardou e agora corrige, num
 *       arquivo que é o que a tela conhece: tela velha não passa por cima de nada.</li>
 *   <li>O que entra leva a marca da pessoa, e nenhuma etapa automática o muda depois. "Manter em inglês" grava o original com a
 *       mesma marca, e nunca vazio.</li>
 *   <li>Ou entram todas as falas do pedido, ou nenhuma. O arquivo tem cópia antes.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: ver {@link #guardar}; em nenhum caso sobra meia gravação.
 */
@Service
public class GuardarFalasDaPessoaUseCase {

    private final CacheManutencaoService manutencao;
    private final TelemetriaCorrecaoPort telemetria;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem lê e grava os caches e quem registra o que foi feito.
     * <p>INVARIANTES DO DOMÍNIO: não guarda estado entre pedidos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação.
     */
    public GuardarFalasDaPessoaUseCase(CacheManutencaoService manutencao, TelemetriaCorrecaoPort telemetria) {
        this.manutencao = manutencao;
        this.telemetria = telemetria;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: avisa que a tela está velha: o episódio mudou depois que a lista foi aberta.
     * <p>INVARIANTES DO DOMÍNIO: lançada antes de qualquer gravação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem é a que a tela mostra.
     */
    public static class EpisodioMudou extends RuntimeException {

        EpisodioMudou() {
            super("o cache mudou depois que a lista foi aberta, e nada dele foi guardado. Clique em Mostrar; o que você "
                + "escreveu continua nas falas que ainda faltam.");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda as falas de um episódio e diz quantas ainda faltam.
     * <p>INVARIANTES DO DOMÍNIO: ver a classe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala mal preenchida volta em {@link FalasGuardadas#recusas()}, sem gravar nenhuma;
     * arquivo mudado lança {@link EpisodioMudou}; arquivo que não é cache desta pasta, ou pedido vazio, lança
     * {@link IllegalArgumentException}; disco que recusa lança {@link IOException}, e o arquivo fica como estava.
     *
     * @param cache o caminho que a lista mostrou, a partir da pasta
     * @param versao a do arquivo que a lista mostrou, ou a que a última gravação devolveu
     */
    public FalasGuardadas guardar(Path raizCache, String cache, String versao, List<FalaEscrita> falas) throws IOException {
        long inicio = System.nanoTime();
        Path raiz = raizCache.toAbsolutePath().normalize();
        Path arquivo = manutencao.cacheDaPasta(raiz, cache);
        if (falas == null || falas.isEmpty()) {
            throw new IllegalArgumentException("Escreva ao menos uma tradução ou marque Manter em inglês.");
        }
        DocumentoEditavel documento = manutencao.carregar(arquivo);
        if (!documento.saiuDe(versao)) {
            throw new EpisodioMudou();
        }
        int faltavam = ListarFalasSemTraducaoUseCase.semTraducao(documento).size();
        int jaGuardadas = (int) falas.stream().filter(fala -> fala.guardado() != null).count();
        List<Recusa> recusas = new ArrayList<>();
        List<String> gravados = new ArrayList<>();
        int emIngles = 0;
        for (FalaEscrita fala : falas) {
            List<ObjectNode> entradas = entradasDe(documento, fala);
            FalaEmTrechos emTrechos = FalaEmTrechos.de(fala.original());
            String problema = fala.manterEmIngles() ? null : emTrechos.problema(fala.trechos()).orElse(null);
            if (problema != null) {
                recusas.add(new Recusa(fala.indices().getFirst(), problema));
                continue;
            }
            String texto = fala.manterEmIngles() ? fala.original() : emTrechos.recompor(fala.trechos());
            entradas.forEach(entrada -> CacheManutencaoService.gravarTraducaoDaPessoa(entrada, texto));
            gravados.add(texto);
            emIngles += fala.manterEmIngles() ? 1 : 0;
        }
        if (!recusas.isEmpty()) {
            return new FalasGuardadas(0, 0, faltavam, versao, recusas, List.of());
        }
        Path copia = manutencao.salvarTraducaoDaPessoa(documento, "falas-da-pessoa");
        int faltam = ListarFalasSemTraducaoUseCase.semTraducao(documento).size();
        registrar(cache, raiz, inicio, faltavam, falas.size(), emIngles, jaGuardadas, faltam, copia);
        return new FalasGuardadas(falas.size() - emIngles, emIngles, faltam, documento.versao(), List.of(), gravados);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha no arquivo todos os lugares de uma fala.
     * <p>INVARIANTES DO DOMÍNIO: cada lugar tem de estar com o original que a tela mostrou, e continuar sem tradução. Na
     * correção, tem de estar com o texto que a pessoa guardou e com a marca dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lugar que não confere, ou fala sem lugar, lança {@link EpisodioMudou}.
     */
    private static List<ObjectNode> entradasDe(DocumentoEditavel documento, FalaEscrita fala) {
        List<ObjectNode> entradas = new ArrayList<>();
        for (JsonNode no : documento.entradas()) {
            if (no instanceof ObjectNode entrada && fala.indices() != null
                    && fala.indices().contains(entrada.path("indice").asInt(-1))
                    && entrada.path("original").asText("").equals(fala.original())
                    && (fala.guardado() == null ? entrada.path("traduzido").asText("").isBlank()
                        : entrada.path("traduzido").asText("").equals(fala.guardado())
                            && ClassificadorEntradaCacheService.revisada(entrada))) {
                entradas.add(entrada);
            }
        }
        if (entradas.isEmpty() || entradas.size() != fala.indices().size()) {
            throw new EpisodioMudou();
        }
        return entradas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deixa no histórico quem mudou o cache, quando e onde está a cópia de antes.
     * <p>INVARIANTES DO DOMÍNIO: uma linha por episódio guardado, sem o texto das falas. A corrigida entra na conta das
     * encontradas, porque não estava entre as que faltavam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: quem recebe absorve; não lança.
     */
    private void registrar(String cache, Path raiz, long inicio, int faltavam, int guardadas, int emIngles,
            int jaGuardadas, int faltam, Path copia) {
        String detalhe = cache + ": " + (guardadas - emIngles) + " escrita(s), " + emIngles + " em inglês, "
            + (jaGuardadas > 0 ? jaGuardadas + " já guardada(s) antes, " : "") + "falta(m) " + faltam;
        telemetria.registrar("Falas sem tradução", detalhe, "falas_sem_traducao", raiz, (System.nanoTime() - inicio) / 1_000_000,
            1, faltavam + jaGuardadas, guardadas, detalhe + "\n" + CacheManutencaoService.descreverBackup(copia));
    }
}

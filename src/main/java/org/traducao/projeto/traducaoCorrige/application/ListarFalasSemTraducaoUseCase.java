package org.traducao.projeto.traducaoCorrige.application;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService.DocumentoEditavel;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.traducaoCorrige.domain.FalaEmTrechos;
import org.traducao.projeto.traducaoCorrige.domain.FalasSemTraducao;
import org.traducao.projeto.traducaoCorrige.domain.FalasSemTraducao.Episodio;
import org.traducao.projeto.traducaoCorrige.domain.FalasSemTraducao.Fala;
import org.traducao.projeto.traducaoCorrige.domain.ports.SituacaoDoEpisodioPort;
import org.traducao.projeto.traducaoCorrige.domain.ports.SituacaoDoEpisodioPort.FalaPublicada;
import org.traducao.projeto.traducaoCorrige.domain.ports.SituacaoDoEpisodioPort.FalaRegistrada;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * PROPÓSITO DE NEGÓCIO: uma fala que o modelo não traduz prende o episódio: a legenda sai como parcial, e as etapas seguintes
 * não a aceitam. Aqui a pessoa vê quais são essas falas, com o que precisa para traduzi-las ela mesma.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Só lê.</li>
 *   <li>Fala sem tradução é a entrada do cache com a tradução vazia; a igual ao inglês foi decidida, e não entra.</li>
 *   <li>Quando a última legenda já tem outro texto no lugar do inglês, escrito por alguém ou pelo segundo modelo, ele vem
 *       preenchido: a pessoa só confirma.</li>
 *   <li>O itálico que a tradução tira da legenda não conta como outro texto.</li>
 *   <li>O episódio sem fala vazia só precisa da legenda final quando a última foi a parcial, ou quando uma fala que a pessoa
 *       escreveu ainda não foi publicada.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não abre lança {@link IOException}; cache que não abre vira uma linha em
 * {@link FalasSemTraducao#falhas()}, e os outros seguem.
 */
@Service
public class ListarFalasSemTraducaoUseCase {

    private final CacheManutencaoService manutencao;
    private final SituacaoDoEpisodioPort situacao;
    private final RemovedorItalico removedorItalico;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem lê os caches, a última legenda e os registros da tradução.
     * <p>INVARIANTES DO DOMÍNIO: não guarda estado entre consultas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação.
     */
    public ListarFalasSemTraducaoUseCase(CacheManutencaoService manutencao, SituacaoDoEpisodioPort situacao,
            RemovedorItalico removedorItalico) {
        this.manutencao = manutencao;
        this.situacao = situacao;
        this.removedorItalico = removedorItalico;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta a lista da tela.
     * <p>INVARIANTES DO DOMÍNIO: os da classe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da classe.
     *
     * @param contextoId a obra escolhida; vazio quer dizer todas
     */
    public FalasSemTraducao listar(Path raizCache, String contextoId) throws IOException {
        Path raiz = raizCache.toAbsolutePath().normalize();
        List<Path> caches = manutencao.listarCachesDaObra(raiz, contextoId);
        List<Episodio> episodios = new ArrayList<>();
        List<Episodio> completos = new ArrayList<>();
        List<String> falhas = new ArrayList<>();
        for (Path arquivo : caches) {
            try {
                DocumentoEditavel documento = manutencao.carregar(arquivo);
                Map<String, List<Integer>> lugares = semTraducao(documento);
                if (!lugares.isEmpty()) {
                    episodios.add(episodio(raiz, documento, falas(documento, lugares)));
                } else if (situacao.parouNaParcial(arquivo) || temFalaDaPessoaForaDaLegenda(documento)) {
                    completos.add(episodio(raiz, documento, List.of()));
                }
            } catch (IOException naoAbriu) {
                falhas.add(TextoEmUmaLinha.semControles(raiz.relativize(arquivo) + ": " + naoAbriu.getMessage()));
            }
        }
        return new FalasSemTraducao(caches.size(), episodios, completos, falhas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se alguma fala escrita por uma pessoa ainda não chegou à legenda. Acontece quando a final já
     * tinha saído com uma fala em inglês, ou quando o programa parou entre guardar e gerar.
     * <p>INVARIANTES DO DOMÍNIO: compara com o que o programa publicou, e não com o que está na pasta: a fala que a pessoa mudou
     * direto na legenda não volta para a lista. A do programa não conta: levar correção à legenda é trabalho de outra tela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio nunca publicado é falso.
     */
    private boolean temFalaDaPessoaForaDaLegenda(DocumentoEditavel documento) {
        List<JsonNode> daPessoa = documento.entradas().valueStream().filter(entrada -> AutoriaDaFala.de(
            entrada.path("original").asText(), entrada.path("traduzido").asText(), entrada.path("origem").textValue(),
            entrada.path("impressao").textValue()).revisao()).toList();
        Map<Integer, FalaPublicada> publicadas = daPessoa.isEmpty() ? Map.of()
            : situacao.falasComoForamPublicadas(documento.arquivo());
        return daPessoa.stream().anyMatch(entrada -> {
            FalaPublicada publicada = publicadas.get(entrada.path("indice").asInt(-1));
            return publicada != null && !comparavel(publicada.texto()).equals(comparavel(entrada.path("traduzido").asText()));
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os textos que ainda não têm tradução num cache, cada um com a posição das entradas em que aparece.
     * <p>INVARIANTES DO DOMÍNIO: na ordem do arquivo; a posição é a da entrada na lista do cache, e não o índice da fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: elemento sem original não é fala e fica de fora; não lança.
     */
    static Map<String, List<Integer>> semTraducao(DocumentoEditavel documento) {
        Map<String, List<Integer>> lugares = new LinkedHashMap<>();
        for (int posicao = 0; posicao < documento.entradas().size(); posicao++) {
            JsonNode entrada = documento.entradas().get(posicao);
            if (entrada.path("traduzido").asText("").isBlank() && !entrada.path("original").asText("").isBlank()) {
                lugares.computeIfAbsent(entrada.path("original").asText(), texto -> new ArrayList<>()).add(posicao);
            }
        }
        return lugares;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um episódio da lista.
     * <p>INVARIANTES DO DOMÍNIO: o caminho é a partir da pasta consultada, com barras normais.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; o documento já foi lido.
     */
    private static Episodio episodio(Path raiz, DocumentoEditavel documento, List<Fala> falas) {
        Path arquivo = documento.arquivo();
        String nome = arquivo.getFileName().toString();
        return new Episodio(raiz.relativize(arquivo).toString().replace('\\', '/'), arquivo.getParent().getFileName().toString(),
            nome.substring(0, nome.length() - ".cache.json".length()), documento.versao(), falas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: junta a cada fala a situação dela na legenda, o registro da tradução e as vizinhas.
     * <p>INVARIANTES DO DOMÍNIO: a fala repetida mostra o horário e as vizinhas do primeiro lugar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o que não se sabe vem nulo.
     */
    private List<Fala> falas(DocumentoEditavel documento, Map<String, List<Integer>> lugares) {
        Map<Integer, FalaPublicada> naLegenda = situacao.falasDaUltimaLegenda(documento.arquivo());
        Map<Integer, FalaRegistrada> registradas = situacao.falasRegistradas(documento.arquivo(), lugares.values().stream()
            .flatMap(List::stream).map(posicao -> indice(documento, posicao)).collect(TreeSet::new, TreeSet::add, TreeSet::addAll));
        return lugares.entrySet().stream().map(fala -> {
            String original = fala.getKey();
            List<Integer> indices = fala.getValue().stream().map(posicao -> indice(documento, posicao)).toList();
            FalaRegistrada registrada = indices.stream().map(registradas::get).filter(Objects::nonNull).findFirst()
                .orElse(new FalaRegistrada(null, null));
            String outroTexto = fala.getValue().stream()
                .map(posicao -> outroTexto(documento.entradas().get(posicao), naLegenda.get(indice(documento, posicao))))
                .filter(Objects::nonNull).findFirst().orElse(null);
            FalaEmTrechos emTrechos = FalaEmTrechos.de(original);
            List<String> trechos = emTrechos.daParaEscrever() ? emTrechos.trechos() : List.of();
            int primeira = fala.getValue().getFirst();
            return new Fala(indices, original, FalaEmTrechos.visivel(original), trechos, preenchidos(trechos, outroTexto),
                outroTexto == null ? null : FalaEmTrechos.visivel(outroTexto), registrada.horario(), registrada.motivo(),
                vizinha(documento, primeira - 1), vizinha(documento, primeira + 1));
        }).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o número da fala na legenda.
     * <p>INVARIANTES DO DOMÍNIO: é o gravado na entrada, e não a posição dela na lista.
     * <p>COMPORTAMENTO EM CASO DE FALHA: entrada sem número devolve -1.
     */
    private static int indice(DocumentoEditavel documento, int posicao) {
        return documento.entradas().get(posicao).path("indice").asInt(-1);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto que a legenda tem no lugar de uma fala sem tradução, quando não é mais o inglês.
     * <p>INVARIANTES DO DOMÍNIO: só compara a mesma fala, pelo estilo; o itálico e a quebra crua são comparados como saem na
     * legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala que não está na legenda, ou em branco nela, devolve nulo.
     */
    private String outroTexto(JsonNode entrada, FalaPublicada publicada) {
        if (publicada == null || !publicada.estilo().equals(entrada.path("estilo").asText())
                || FalaEmTrechos.visivel(publicada.texto()).isBlank()
                || comparavel(publicada.texto()).equals(comparavel(entrada.path("original").asText()))) {
            return null;
        }
        return publicada.texto();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto como sai na legenda, para comparar duas falas.
     * <p>INVARIANTES DO DOMÍNIO: sem itálico e sem quebra crua, como a tradução publica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private String comparavel(String texto) {
        return EventoLegenda.semQuebraCrua(removedorItalico.remover(texto));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os campos já preenchidos com o texto da legenda.
     * <p>INVARIANTES DO DOMÍNIO: um texto por trecho; com outro número de trechos, não há como saber qual vai em qual campo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem texto ou sem correspondência, vazio.
     */
    private static List<String> preenchidos(List<String> trechos, String outroTexto) {
        List<String> daLegenda = FalaEmTrechos.de(outroTexto).trechos();
        return daLegenda.size() == trechos.size() ? daLegenda : List.of();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala de antes ou de depois, que dá o contexto.
     * <p>INVARIANTES DO DOMÍNIO: em português; em inglês, se ela também não foi traduzida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na ponta do episódio devolve nulo.
     */
    private static String vizinha(DocumentoEditavel documento, int posicao) {
        JsonNode entrada = documento.entradas().path(posicao);
        String traduzida = entrada.path("traduzido").asText("");
        return entrada.isMissingNode() ? null
            : FalaEmTrechos.visivel(traduzida.isBlank() ? entrada.path("original").asText("") : traduzida);
    }
}

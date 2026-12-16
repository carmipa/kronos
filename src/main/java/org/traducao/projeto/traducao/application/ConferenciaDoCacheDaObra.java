package org.traducao.projeto.traducao.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.traducao.domain.ports.FalasOriginaisPort;
import org.traducao.projeto.traducao.presentation.ui.PastasExecucao;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: avisa, antes de o modelo trabalhar, que as legendas do lote já foram traduzidas com a pasta da
 * obra em outro nome. O cache é guardado pelo nome dessa pasta: trocado o nome, a tradução recomeçava do zero, com as
 * revisões feitas no cache de fora, e a tela não dizia nada.
 *
 * <p>INVARIANTES DO DOMÍNIO: só lê e só avisa. Não muda o endereço do cache, não usa cache de outra pasta, não copia nem
 * grava nada, e a tradução segue com ou sem aviso.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; o que não deu para conferir vira um aviso com a causa.
 */
@Component
public class ConferenciaDoCacheDaObra {

    private static final Logger log = LoggerFactory.getLogger(ConferenciaDoCacheDaObra.class);

    /** Parte das falas do cache que precisa estar na legenda. Entre episódios diferentes do acervo, a maior foi 35%. */
    private static final double PARTE_IGUAL = 0.80;

    /** Com menos falas iguais que isto, um cache de poucas falas comuns ("Yes.", "What?") passaria por este episódio. */
    private static final int FALAS_IGUAIS = 10;

    private final ResolvedorCacheTraducao caches;
    private final ResolvedorSaidaLegenda saidas;
    private final FalasOriginaisPort falas;
    private final PastasExecucao pastas;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem sabe o endereço do cache e da legenda, e quem lê os dois.
     * <p>INVARIANTES DO DOMÍNIO: os endereços são os mesmos que a tradução usa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida os argumentos; a injeção garante os componentes.
     */
    public ConferenciaDoCacheDaObra(ResolvedorCacheTraducao caches, ResolvedorSaidaLegenda saidas,
            FalasOriginaisPort falas, PastasExecucao pastas) {
        this.caches = caches;
        this.saidas = saidas;
        this.falas = falas;
        this.pastas = pastas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os avisos do lote, prontos para a tela. Quem chama mostra antes do primeiro arquivo, quando
     * ainda dá para parar sem perder nada, e repete no fim.
     *
     * <p>INVARIANTES DO DOMÍNIO: legenda que já tem cache não é aberta, nem cache com outro nome de arquivo. Com
     * {@code refazerTudo}, a troca das legendas foi pedida e não vira aviso.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; devolve o que conseguiu conferir e um aviso com a causa.
     *
     * @param legendas as legendas do lote, todas da mesma pasta
     * @param contextoId a obra escolhida na tela; a tradução sem lore tem cache próprio
     */
    public List<String> conferir(List<Path> legendas, String contextoId, boolean refazerTudo) {
        List<String> avisos = new ArrayList<>();
        try {
            Map<Path, Path> semCache = new LinkedHashMap<>();
            for (Path legenda : legendas) {
                Path cache = caches.resolverArquivoCache(legenda, contextoId);
                if (!Files.exists(cache)) {
                    semCache.put(legenda, cache);
                }
            }
            if (!semCache.isEmpty()) {
                procurarEmOutraPasta(semCache, legendas.size(), avisos);
                if (!refazerTudo) {
                    contarAsQueSeraoTrocadas(semCache, avisos);
                }
            }
        } catch (RuntimeException | IOException naoDeu) {
            avisos.add("Não consegui conferir se esta obra já tem cache em outra pasta ("
                + TextoEmUmaLinha.semControles(String.valueOf(naoDeu.getMessage())) + "). A tradução segue.");
        }
        avisos.replaceAll(aviso -> "[ ATENÇÃO ] " + aviso);
        avisos.forEach(log::warn);
        return avisos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os mesmos avisos para o fim do lote, porque quem deixou a tradução rodando só lê o fim.
     * <p>INVARIANTES DO DOMÍNIO: começa dizendo que são do início: o que eles anunciam já aconteceu.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; lote sem aviso devolve vazio.
     */
    public static List<String> paraOFim(List<String> avisos) {
        return avisos.isEmpty() ? avisos : Stream.concat(Stream.of("Avisos do início deste lote:"), avisos.stream()).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: procura, em todas as pastas de cache, o cache de cada legenda que não tem o seu.
     *
     * <p>INVARIANTES DO DOMÍNIO: um aviso por pasta, com o nome a devolver, a que tem mais legendas primeiro. Uma pasta que
     * só repete parte do que outra já tem (um teste com um episódio) não é dita, para não sugerir dois nomes sem precisar.
     * O cache da tradução sem lore só é comparado com outro sem lore.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta de caches que não abre lança; cache que não abre é contado num aviso à
     * parte, com o caminho do primeiro.
     *
     * @param semCache cada legenda sem cache e onde ele estaria
     */
    private void procurarEmOutraPasta(Map<Path, Path> semCache, int total, List<String> avisos) throws IOException {
        Path raiz = pastas.diretorioCache();
        if (!Files.isDirectory(raiz)) {
            return;
        }
        Path pastaNova = semCache.values().iterator().next().getParent();
        Path dentroDaObra = raiz.resolve(raiz.relativize(pastaNova).getName(0)).relativize(pastaNova);
        List<Path> obras;
        try (Stream<Path> dentro = Files.list(raiz)) {
            obras = dentro.filter(Files::isDirectory).sorted().toList();
        }
        List<Path> naoAbriram = new ArrayList<>();
        Map<Path, List<Path>> achadas = new LinkedHashMap<>();
        for (Path obra : obras) {
            achadas.put(obra, semCache.entrySet().stream().filter(par -> temAsFalasDe(
                obra.resolve(dentroDaObra).resolve(par.getValue().getFileName()), par.getKey(), naoAbriram))
                .map(Map.Entry::getKey).toList());
        }
        int maior = achadas.values().stream().mapToInt(List::size).max().orElse(0);
        Set<Path> jaDitas = new HashSet<>();
        achadas.entrySet().stream().sorted(Comparator.comparingInt(par -> -par.getValue().size())).forEach(par -> {
            int quantas = par.getValue().size();
            boolean temOutras = jaDitas.addAll(par.getValue());
            if (quantas > 0 && (temOutras || quantas == maior)) {
                avisos.add(semCache.size() + " de " + total + " legenda(s) sem cache em " + naTela(pastaNova) + ", e "
                    + quantas + " com cache em " + naTela(par.getKey().resolve(dentroDaObra)) + ", com o mesmo nome e as"
                    + " mesmas falas em inglês. A pasta da obra mudou de nome? Assim, todas as falas delas voltam ao modelo."
                    + " Para aproveitar o que já existe, pare e devolva à pasta o nome \"" + par.getKey().getFileName()
                    + "\".");
            }
        });
        if (!naoAbriram.isEmpty()) {
            avisos.add(naoAbriram.size() + " cache(s) com o mesmo nome em outra pasta não abriram, e não sei se são desta"
                + " obra: " + naTela(naoAbriram.getFirst()));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se este cache é desta legenda, pelas falas em inglês.
     *
     * <p>INVARIANTES DO DOMÍNIO: conta falas diferentes entre si; a legenda pode ter mais falas que o cache, que não guarda
     * letreiro nem o que faltava quando a execução parou.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que não existe não é dela; o que não abre também não, e entra em
     * {@code naoAbriram}. Legenda que não abre não tem falas: quem diz o motivo é a tradução dela.
     */
    private boolean temAsFalasDe(Path cache, Path legenda, List<Path> naoAbriram) {
        if (!Files.isRegularFile(cache)) {
            return false;
        }
        Set<String> doCache;
        try {
            doCache = falas.doCache(cache);
        } catch (RuntimeException naoAbriu) {
            naoAbriram.add(cache);
            return false;
        }
        Set<String> daLegenda;
        try {
            daLegenda = falas.daLegenda(legenda);
        } catch (RuntimeException naoAbriu) {
            log.debug("Legenda {} não abriu na conferência do cache: {}", legenda, naoAbriu.getMessage());
            return false;
        }
        long iguais = doCache.stream().filter(daLegenda::contains).count();
        return iguais >= FALAS_IGUAIS && iguais >= PARTE_IGUAL * doCache.size();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta as legendas em português que serão trocadas porque não há cache nem registro do que o
     * programa publicou: o que alguém corrigiu nelas não tem como ser mantido.
     *
     * <p>INVARIANTES DO DOMÍNIO: com o registro a publicação mantém as correções, e a legenda não é contada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private void contarAsQueSeraoTrocadas(Map<Path, Path> semCache, List<String> avisos) {
        long trocadas = semCache.entrySet().stream().filter(par -> {
            Path saida = saidas.resolverSaidaFinal(par.getKey(), pastas.diretorioSaida());
            return Files.exists(saida)
                && !PublicadorLegendaMescla.temRegistro(par.getValue(), saida, falas::daLegenda);
        }).count();
        if (trocadas > 0) {
            avisos.add(trocadas + " legenda(s) em português já estão em " + pastas.diretorioSaida() + ", sem cache em "
                + naTela(semCache.values().iterator().next().getParent()) + ": serão trocadas pelas novas, com cópia.");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caminho do cache como a pessoa o vê na pasta do programa: {@code cache/<obra>}.
     * <p>INVARIANTES DO DOMÍNIO: começa no nome da pasta dos caches e usa barra normal.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private String naTela(Path caminho) {
        Path raiz = pastas.diretorioCache();
        return (raiz.getFileName() + "/" + raiz.relativize(caminho)).replace('\\', '/');
    }
}

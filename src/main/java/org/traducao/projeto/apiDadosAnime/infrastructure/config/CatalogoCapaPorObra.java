package org.traducao.projeto.apiDadosAnime.infrastructure.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.apiDadosAnime.domain.model.CapaDaObra;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: a tabela curada que diz, para cada obra do seletor, com que título e de
 * que ano a capa deve ser procurada. Existe porque o nome exibido na tela, mandado como busca,
 * trazia a obra errada: "The Super Dimension Fortress Macross" virava Macross II (1992), "Under
 * the Dog" virava um filme australiano de 2024, e a "Mangá/Side Story" do SEED Astray virava
 * "Side Story" de outra franquia (varredura de 21/12/2026, 165 buscas reais).
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>Fonte única: {@code apiDadosAnime/capa-por-obra.tsv} no classpath. Três colunas
 *       separadas por TAB; {@code -} na coluna do termo é "sem capa" e na do ano é "não confere".</li>
 *   <li>Linha malformada NÃO vira ficha: entra na lista de problemas. A guarda
 *       {@code CatalogoCapaPorObraTest} exige essa lista vazia — em execução a obra apenas cai no
 *       caminho antigo (busca pelo nome), que é pior mas não quebra a tela.</li>
 *   <li>Id repetido é problema, e vale a PRIMEIRA linha: a segunda não sobrescreve em silêncio.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: recurso ausente ou ilegível registra ERROR e o catálogo
 * fica vazio — toda obra volta à busca pelo nome, como era antes desta tabela existir. Nunca
 * lança para o chamador: capa é informação, não função.
 */
@Component
public class CatalogoCapaPorObra {

    private static final Logger log = LoggerFactory.getLogger(CatalogoCapaPorObra.class);

    /** Caminho do recurso no classpath. */
    public static final String RECURSO = "apiDadosAnime/capa-por-obra.tsv";

    private static final String SEM_VALOR = "-";
    private static final Pattern ANO = Pattern.compile("(19|20)\\d{2}");
    private static final Pattern ID_OBRA = Pattern.compile("[a-z0-9_]+");

    private final Map<String, CapaDaObra> porObra;
    private final List<String> problemas;

    /**
     * PROPÓSITO DE NEGÓCIO: carrega a tabela do classpath na subida da aplicação.
     * <p>INVARIANTES DO DOMÍNIO: lido uma vez; o mapa é imutável depois de montado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: recurso ausente vira catálogo vazio com ERROR no log.
     */
    public CatalogoCapaPorObra() {
        this(lerRecurso());
    }

    private CatalogoCapaPorObra(Leitura leitura) {
        this.porObra = Collections.unmodifiableMap(leitura.entradas());
        this.problemas = List.copyOf(leitura.problemas());
        if (!problemas.isEmpty()) {
            log.error("Tabela de capa por obra com {} problema(s); essas obras voltam a buscar pelo "
                + "nome exibido: {}", problemas.size(), problemas);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: catálogo sem obra nenhuma, para quem só quer o comportamento antigo
     * (busca pelo nome) — usado pelos testes que não tratam da tabela.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma ficha, nenhum problema.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public static CatalogoCapaPorObra vazio() {
        return new CatalogoCapaPorObra(new Leitura(new LinkedHashMap<>(), List.of()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o catálogo a partir das linhas do arquivo — a mesma regra que a
     * subida usa, exposta para a guarda conferir o arquivo real e casos montados à mão.
     * <p>INVARIANTES DO DOMÍNIO: ver a classe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linhas ruins viram {@link #problemas()}; não lança.
     */
    public static CatalogoCapaPorObra deLinhas(List<String> linhas) {
        return new CatalogoCapaPorObra(interpretar(linhas));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a ficha de capa da obra escolhida no seletor.
     * <p>INVARIANTES DO DOMÍNIO: id nulo ou em branco nunca casa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: obra sem linha devolve {@link Optional#empty()}.
     */
    public Optional<CapaDaObra> buscar(String obraId) {
        if (obraId == null || obraId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(porObra.get(obraId.trim()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as obras que têm linha na tabela, para a guarda comparar com o
     * seletor.
     * <p>INVARIANTES DO DOMÍNIO: na ordem do arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public Set<String> obras() {
        return porObra.keySet();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas que não viraram ficha, com o número da linha e o motivo.
     * <p>INVARIANTES DO DOMÍNIO: vazia quando o arquivo está íntegro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public List<String> problemas() {
        return problemas;
    }

    private record Leitura(Map<String, CapaDaObra> entradas, List<String> problemas) {}

    private static Leitura lerRecurso() {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) {
            cl = CatalogoCapaPorObra.class.getClassLoader();
        }
        try (InputStream in = cl.getResourceAsStream(RECURSO)) {
            if (in == null) {
                return new Leitura(new LinkedHashMap<>(), List.of("recurso ausente: " + RECURSO));
            }
            List<String> linhas = new ArrayList<>();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String linha;
                while ((linha = r.readLine()) != null) {
                    linhas.add(linha);
                }
            }
            return interpretar(linhas);
        } catch (IOException e) {
            return new Leitura(new LinkedHashMap<>(), List.of("falha ao ler " + RECURSO + ": " + e.getMessage()));
        }
    }

    private static Leitura interpretar(List<String> linhas) {
        Map<String, CapaDaObra> entradas = new LinkedHashMap<>();
        List<String> problemas = new ArrayList<>();
        int numero = 0;
        for (String bruta : linhas) {
            numero++;
            String linha = bruta.startsWith("\uFEFF") ? bruta.substring(1) : bruta;
            if (linha.isBlank() || linha.startsWith("#")) {
                continue;
            }
            String[] colunas = linha.split("\t", -1);
            if (colunas.length != 3) {
                problemas.add("linha " + numero + ": esperadas 3 colunas separadas por TAB, vieram "
                    + colunas.length);
                continue;
            }
            String obra = colunas[0].trim();
            String termo = colunas[1].trim();
            String ano = colunas[2].trim();
            if (!ID_OBRA.matcher(obra).matches()) {
                problemas.add("linha " + numero + ": id de obra invalido \"" + obra + "\"");
                continue;
            }
            if (termo.isEmpty()) {
                problemas.add("linha " + numero + " (" + obra + "): termo vazio; use \"-\" para obra sem capa");
                continue;
            }
            if (!ano.equals(SEM_VALOR) && !ANO.matcher(ano).matches()) {
                problemas.add("linha " + numero + " (" + obra + "): ano invalido \"" + ano + "\"");
                continue;
            }
            if (termo.equals(SEM_VALOR) && !ano.equals(SEM_VALOR)) {
                problemas.add("linha " + numero + " (" + obra + "): obra sem capa nao tem ano");
                continue;
            }
            if (entradas.containsKey(obra)) {
                problemas.add("linha " + numero + ": obra repetida \"" + obra + "\" (vale a primeira)");
                continue;
            }
            entradas.put(obra, new CapaDaObra(
                obra,
                termo.equals(SEM_VALOR) ? null : termo,
                ano.equals(SEM_VALOR) ? null : Integer.valueOf(ano)));
        }
        return new Leitura(entradas, problemas);
    }
}

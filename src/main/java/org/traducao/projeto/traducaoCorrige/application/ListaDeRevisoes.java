package org.traducao.projeto.traducaoCorrige.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: a lista das falas que se sabe terem sido revisadas por uma pessoa, preparada fora do
 * programa a partir do histórico dos arquivos.
 *
 * <p>INVARIANTES DO DOMÍNIO: tabela separada por tabulação, em UTF-8, com o cabeçalho {@value #CABECALHO}. Cada
 * linha é uma fala: o cache, relativo à pasta de caches; o SHA-256 do cache quando a lista foi feita; a posição
 * da fala; de onde veio a conclusão (só para quem lê); o original e a tradução, como texto JSON, para quebras de
 * linha e tabulações não partirem a tabela. Uma linha com {@value #SEM_REVISAO} na posição diz que o arquivo foi
 * examinado e não tem revisão conhecida. Lista com um erro não vale nenhuma linha.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@link #ler} lança {@link IOException} com o número da linha e o motivo.
 *
 * @param arquivos os caches da lista, na ordem em que aparecem
 */
record ListaDeRevisoes(List<Arquivo> arquivos) {

    static final String CABECALHO = "ARQUIVO\tSHA256_DO_CACHE\tINDICE\tEVIDENCIA\tORIGINAL\tVALOR";
    static final String SEM_REVISAO = "-";

    /**
     * PROPÓSITO DE NEGÓCIO: um cache examinado e as revisões conhecidas dele.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma fala por posição.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    record Arquivo(String caminho, String sha256, Map<Integer, Fala> falas) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala revisada, como estava no cache quando a lista foi feita.
     *
     * <p>INVARIANTES DO DOMÍNIO: a tradução nunca é vazia.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    record Fala(int indice, String original, String traduzido) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê a lista inteira antes de qualquer cache ser aberto.
     *
     * <p>INVARIANTES DO DOMÍNIO: as linhas de um arquivo podem estar separadas, mas têm o mesmo SHA-256; posição
     * repetida no mesmo arquivo, tradução vazia e colunas a mais ou a menos são erro; linha em branco é
     * ignorada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException}; lista sem nenhuma linha também é erro, para
     * um arquivo trocado por engano não parecer "nada a fazer".
     */
    static ListaDeRevisoes ler(Path lista, ObjectMapper json) throws IOException {
        List<String> linhas = Files.readAllLines(lista, StandardCharsets.UTF_8);
        if (linhas.isEmpty() || !linhas.getFirst().equals(CABECALHO)) {
            throw new IOException("a primeira linha da lista não é o cabeçalho esperado: "
                + CABECALHO.replace('\t', ' '));
        }
        Map<String, Arquivo> arquivos = new LinkedHashMap<>();
        for (int i = 1; i < linhas.size(); i++) {
            if (!linhas.get(i).isBlank()) {
                incluir(arquivos, linhas.get(i).split("\t", -1), i + 1, json);
            }
        }
        if (arquivos.isEmpty()) {
            throw new IOException("a lista não tem nenhuma linha além do cabeçalho");
        }
        return new ListaDeRevisoes(new ArrayList<>(arquivos.values()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: soma uma linha ao arquivo dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: ver {@link #ler}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link IOException} com o número da linha.
     */
    private static void incluir(Map<String, Arquivo> arquivos, String[] colunas, int numero, ObjectMapper json)
            throws IOException {
        if (colunas.length != 6 || colunas[0].isBlank() || !colunas[1].matches("[0-9a-fA-F]{64}")) {
            throw new IOException("linha " + numero + " da lista: esperava 6 colunas, com o arquivo e o SHA-256 dele");
        }
        Arquivo arquivo = arquivos.computeIfAbsent(colunas[0], c -> new Arquivo(c, colunas[1], new LinkedHashMap<>()));
        if (!arquivo.sha256().equalsIgnoreCase(colunas[1])) {
            throw new IOException("linha " + numero + " da lista: o arquivo aparece com outro SHA-256 acima");
        }
        if (colunas[2].equals(SEM_REVISAO)) {
            return;
        }
        Fala fala;
        try {
            fala = new Fala(Integer.parseInt(colunas[2]), json.readValue(colunas[4], String.class),
                json.readValue(colunas[5], String.class));
        } catch (NumberFormatException | JsonProcessingException e) {
            throw new IOException("linha " + numero + " da lista: posição ou texto ilegível", e);
        }
        if (fala.traduzido() == null || fala.traduzido().isBlank()) {
            throw new IOException("linha " + numero + " da lista: tradução vazia não é revisão");
        }
        if (arquivo.falas().putIfAbsent(fala.indice(), fala) != null) {
            throw new IOException("linha " + numero + " da lista: posição repetida no mesmo arquivo");
        }
    }
}

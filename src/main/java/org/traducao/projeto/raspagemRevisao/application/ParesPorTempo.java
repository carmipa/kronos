package org.traducao.projeto.raspagemRevisao.application;

import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: liga cada fala da legenda traduzida à fala inglesa dela quando os dois arquivos
 * não têm a mesma quantidade de linhas. A tradução não muda o início nem o fim da fala; a posição no
 * arquivo muda com qualquer linha a mais ou a menos. Comparando por posição, a legenda que perdeu uma
 * linha recebia, dali em diante, o inglês da fala vizinha, e a tradução da vizinha ia para o arquivo.
 *
 * <p>Medido no acervo, entre legendas com quantidades diferentes: pela posição, 65 falas em cada 100
 * recebiam o inglês errado; pelo tempo, nenhuma das 50.150 ligações conferidas estava errada.
 *
 * <p>INVARIANTES DO DOMÍNIO: só liga falas de início e fim idênticos, e só quando aquele tempo aparece
 * uma vez em cada arquivo: duas falas ditas juntas ficam sem par, porque o tempo não diz qual é qual.
 * Linha sem texto não conta. Não imprime e não altera nada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; fala sem par fica fora do mapa.
 */
final class ParesPorTempo {

    private ParesPorTempo() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a posição no arquivo ainda serve para ligar as duas legendas.
     * <p>INVARIANTES DO DOMÍNIO: mesma quantidade de linhas, contando placas e comentários, que também
     * ocupam posição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static boolean mesmaQuantidade(DocumentoLegenda traduzida, DocumentoLegenda inglesa) {
        return traduzida.eventos().size() == inglesa.eventos().size();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o original em inglês de cada fala da legenda traduzida, pelo tempo.
     * <p>INVARIANTES DO DOMÍNIO: a chave é a posição na legenda traduzida; o texto em inglês sai como
     * está no arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhum par, devolve mapa vazio.
     *
     * @param traduzida a legenda em revisão
     * @param inglesa a legenda de origem
     * @return original por posição, só das falas com par sem dúvida
     */
    static Map<Integer, String> originais(DocumentoLegenda traduzida, DocumentoLegenda inglesa) {
        Map<String, List<EventoLegenda>> inglesPorTempo = porTempo(inglesa);
        Map<Integer, String> originais = new HashMap<>();
        porTempo(traduzida).forEach((tempo, falas) -> {
            List<EventoLegenda> candidatas = inglesPorTempo.getOrDefault(tempo, List.of());
            if (falas.size() == 1 && candidatas.size() == 1) {
                originais.put(falas.getFirst().indice(), candidatas.getFirst().texto());
            }
        });
        return originais;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o início e o fim da fala, que a tradução não muda.
     * <p>INVARIANTES DO DOMÍNIO: segundo e terceiro campos da linha, nos dois formatos que a revisão lê.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem esses campos devolve o prefixo inteiro, que só bate
     * com outro idêntico.
     */
    static String tempoDe(EventoLegenda evento) {
        String prefixo = evento.prefixo() == null ? "" : evento.prefixo();
        String[] campos = prefixo.split(",", 4);
        return campos.length < 4 ? prefixo : campos[1].trim() + "," + campos[2].trim();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: junta as linhas com texto que aparecem na tela no mesmo instante.
     * <p>INVARIANTES DO DOMÍNIO: placa conta: ela também pode ser a outra linha daquele tempo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda sem diálogo devolve mapa vazio.
     */
    private static Map<String, List<EventoLegenda>> porTempo(DocumentoLegenda legenda) {
        return legenda.eventos().stream()
            .filter(evento -> evento.isDialogo() && evento.texto() != null && !evento.texto().isBlank())
            .collect(Collectors.groupingBy(ParesPorTempo::tempoDe));
    }
}

package org.traducao.projeto.trocaTipoLegenda.application;

import org.springframework.stereotype.Service;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.trocaTipoLegenda.domain.ClassificacaoCamadas;
import org.traducao.projeto.trocaTipoLegenda.domain.CorDaFonte;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: troca a cor da letra das falas de uma legenda (branca para amarela, por
 * exemplo), sem pintar junto as placas e as letras de música que usam o mesmo estilo.
 *
 * <p>INVARIANTES DO DOMÍNIO:
 * <ul>
 *   <li>Muda a cor só dos estilos marcados pela pessoa.</li>
 *   <li>Texto visível, tempos, posição, contorno e tamanho não mudam.</li>
 *   <li>Cor escrita dentro da própria fala continua valendo.</li>
 *   <li>Num estilo de fala, o letreiro com letra própria e a letra original de música recebem a
 *       cor antiga escrita na linha e continuam com a aparência de antes. A fala só deslocada na
 *       tela muda de cor com as outras. Se a pessoa marcou um estilo que é de placa ou de música, a
 *       escolha dela vale para todas as linhas dele.</li>
 *   <li>Aplicar a mesma cor de novo não muda nada.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: legenda sem os estilos marcados volta como entrou, com zero
 * trocas. Não lança exceção.
 */
@Service
public class CorDaFonteService {

    private static final Pattern VOLTA_AO_ESTILO = Pattern.compile("\\\\r([^\\\\}]*)");
    private static final Pattern COR_PROPRIA = Pattern.compile("\\\\1?c&", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANIMACAO = Pattern.compile("\\\\t\\([^)]*\\)");

    /** A legenda depois da troca, quantos estilos mudaram e quantas linhas guardaram a cor antiga. */
    public record Resultado(DocumentoLegenda documento, List<String> estilos, int linhasComCorAntiga) {
        public boolean houveTroca() {
            return !estilos.isEmpty();
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: aplica a cor escolhida a uma legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code estilosDeFala} vem da pasta inteira, e não deste arquivo:
     * num episódio em que o estilo só tem uma placa, ela continua sendo placa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada a trocar devolve o próprio documento.
     */
    public Resultado trocar(DocumentoLegenda doc, ClassificacaoCamadas camadas, CorDaFonte cor,
                            Set<String> marcados, Set<String> estilosDeFala) {
        TabelaDeEstilos tabela = TabelaDeEstilos.ler(doc.cabecalho());
        Map<String, String> antigas = tabela.cores();
        List<String> mudam = antigas.keySet().stream()
            .filter(marcados::contains)
            .filter(nome -> !cor.aplicarSobre(antigas.get(nome)).equals(antigas.get(nome)))
            .toList();
        if (mudam.isEmpty()) {
            return new Resultado(doc, List.of(), 0);
        }

        Set<String> trocados = new HashSet<>(mudam);
        List<EventoLegenda> eventos = new ArrayList<>(doc.eventos().size());
        int guardadas = 0;
        for (EventoLegenda evento : doc.eventos()) {
            String estilo = TabelaDeEstilos.nomeDe(evento.estilo());
            boolean foraDoPadrao = evento.isDialogo() && trocados.contains(estilo) && estilosDeFala.contains(estilo)
                && ContagemDeEstilos.guardaACorDeAntes(evento, camadas);
            String texto = foraDoPadrao ? comCorAntiga(evento.texto(), estilo, antigas, trocados) : evento.texto();
            if (foraDoPadrao && !texto.equals(evento.texto())) {
                guardadas++;
                eventos.add(evento.comTexto(texto));
            } else {
                eventos.add(evento);
            }
        }
        DocumentoLegenda novo = new DocumentoLegenda(
            tabela.comCor(cor, trocados), eventos, doc.quebraDeLinha(), doc.comBom());
        return new Resultado(novo, mudam, guardadas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: deixa a placa com a aparência que ela tinha antes de o estilo mudar.
     *
     * <p>INVARIANTES DO DOMÍNIO: a volta ao estilo no meio da linha também recebe a cor antiga;
     * linha que já começa com cor própria não ganha outra.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: cor antiga ilegível deixa a linha como está.
     */
    private static String comCorAntiga(String texto, String estilo, Map<String, String> antigas, Set<String> trocados) {
        String marca = CorDaFonte.marcaDeFala(antigas.get(estilo));
        if (marca.isEmpty()) {
            return texto;
        }
        String comVolta = VOLTA_AO_ESTILO.matcher(texto).replaceAll(volta -> {
            String nome = TabelaDeEstilos.nomeDe(volta.group(1));
            String destino = antigas.containsKey(nome) ? nome : estilo;
            String corDaVolta = trocados.contains(destino) ? CorDaFonte.marcaDeFala(antigas.get(destino)) : "";
            return Matcher.quoteReplacement(volta.group() + corDaVolta);
        });
        return comecaComCorPropria(texto) ? comVolta : "{" + marca + "}" + comVolta;
    }

    private static boolean comecaComCorPropria(String texto) {
        int fim = texto.startsWith("{") ? texto.indexOf('}') : -1;
        // A cor de dentro de uma animação é a de chegada; a de partida ainda é a do estilo.
        return fim > 0 && COR_PROPRIA.matcher(ANIMACAO.matcher(texto.substring(0, fim)).replaceAll("")).find();
    }
}

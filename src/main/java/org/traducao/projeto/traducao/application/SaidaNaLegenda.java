package org.traducao.projeto.traducao.application;

import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaSrt;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: o que muda no texto entre o cache e a legenda. O cache guarda a tradução com o itálico do original; a
 * legenda sai sem ele. E a legenda tem cópias curtas de uma fala, usadas num efeito de transição, que não estão no cache e
 * recebem a tradução da fala que copiam: sem isso a legenda piscava em inglês logo depois da fala em português.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>É a única dona dessas regras. Quem publica a partir do modelo e quem publica a partir do cache passam por aqui, e a mesma
 *       fala sai igual nos dois.</li>
 *   <li>O quadro só recebe a tradução de uma fala do MESMO estilo, com o mesmo texto e sem comandos: verso de música com o
 *       texto de um diálogo não herda nada, porque música não é traduzida aqui. Os comandos do quadro ficam como estão.</li>
 *   <li>A fala repetida pode ter uma tradução em cada vez: o quadro segue a que veio antes dele e, se não houver, a primeira.</li>
 *   <li>Vale para uma legenda: cada publicação usa a sua.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nenhum método lança; sem fala para copiar, o quadro fica como está.
 */
final class SaidaNaLegenda {

    /** Comandos só no começo e texto visível sem comando depois: o formato de um quadro de transição. */
    private static final Pattern PREFIXO_DE_TAGS_E_TEXTO = Pattern.compile("^((?:\\{[^}]*\\})+)([^{]+)$");

    /** O começo da linha do cabeçalho que conta os quadros. */
    static final String CARIMBO_DOS_QUADROS = "quadros de transicao: ";

    private final RemovedorItalico removedorItalico;
    private final Map<String, TreeMap<Integer, String>> falasCopiadas = new HashMap<>();
    private int quadros;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe a regra do itálico.
     * <p>INVARIANTES DO DOMÍNIO: começa sem fala nenhuma.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda a referência.
     */
    SaidaNaLegenda(RemovedorItalico removedorItalico) {
        this.removedorItalico = removedorItalico;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o quadro já com a tradução.
     * <p>INVARIANTES DO DOMÍNIO: {@code fala} é o índice da que ele copia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     */
    record Quadro(EventoLegenda evento, int fala) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução como sai na legenda.
     * <p>INVARIANTES DO DOMÍNIO: sem itálico, menos o que a legenda herda do estilo e não dá para tirar da fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo devolve nulo.
     */
    String texto(String traduzido) {
        return removedorItalico.remover(traduzido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução como será lida de volta do arquivo, para conferir o que foi gravado.
     * <p>INVARIANTES DO DOMÍNIO: consulta as regras de quem grava cada formato; não tem regra própria.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo devolve nulo, que não é igual a texto nenhum do disco.
     */
    String noDisco(String traduzido, boolean ehSrt) {
        return ehSrt ? EscritorLegendaSrt.textoComoSeraRelido(texto(traduzido))
            : EventoLegenda.semQuebraCrua(texto(traduzido));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: anota uma fala traduzida, para os quadros que a copiam.
     * <p>INVARIANTES DO DOMÍNIO: só serve a fala sem comandos, antes e depois de traduzida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a que não serve, ou sem tradução, é ignorada.
     */
    void fala(EventoLegenda fala, String traduzida) {
        String texto = texto(traduzida);
        if (fala.isDialogo() && fala.temTexto() && fala.texto().indexOf('{') < 0 && texto != null && !texto.isBlank()
                && texto.indexOf('{') < 0) {
            falasCopiadas.computeIfAbsent(chave(fala.estilo(), fala.texto()), nova -> new TreeMap<>()).put(fala.indice(), texto);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe num quadro de transição a tradução da fala que ele copia.
     * <p>INVARIANTES DO DOMÍNIO: ver a classe; todas as falas já foram anotadas, porque a copiada pode vir depois do quadro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: evento que não é quadro de fala nenhuma devolve vazio.
     */
    Optional<Quadro> quadro(EventoLegenda evento) {
        Matcher partes = PREFIXO_DE_TAGS_E_TEXTO.matcher(evento.isDialogo() && evento.temTexto() ? evento.texto() : "");
        TreeMap<Integer, String> falas = partes.matches()
            ? falasCopiadas.get(chave(evento.estilo(), partes.group(2))) : null;
        if (falas == null) {
            return Optional.empty();
        }
        Map.Entry<Integer, String> anterior = falas.floorEntry(evento.indice());
        Map.Entry<Integer, String> copiada = anterior != null ? anterior : falas.firstEntry();
        quadros++;
        return Optional.of(new Quadro(evento.comTexto(partes.group(1) + copiada.getValue()), copiada.getKey()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha do cabeçalho da legenda que diz quantos quadros receberam tradução.
     * <p>INVARIANTES DO DOMÍNIO: conta os devolvidos por {@link #quadro}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem quadro, vazio.
     */
    Optional<String> carimboDosQuadros() {
        return quadros == 0 ? Optional.empty() : Optional.of(CARIMBO_DOS_QUADROS + quadros
            + " copia(s) com \\clip receberam a traducao da fala irma (contadas entre as preservadas)");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: identifica as falas que um quadro pode copiar.
     * <p>INVARIANTES DO DOMÍNIO: estilo e texto, com um separador que não existe em legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String chave(String estilo, String texto) {
        return estilo + '\u0000' + texto;
    }
}

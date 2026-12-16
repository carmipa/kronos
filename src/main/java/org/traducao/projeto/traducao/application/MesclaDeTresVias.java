package org.traducao.projeto.traducao.application;

import org.traducao.projeto.legenda.domain.CarimboCabecalhoLegenda;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * PROPÓSITO DE NEGÓCIO: junta a legenda que está na pasta com a que a tradução acabou de gerar. A base, que é o que
 * o programa gerou na publicação anterior, diz quem mudou cada fala: se a legenda difere da base, alguém mexeu nela;
 * se a gerada difere da base, o cache ou o modelo trouxe texto novo.
 *
 * <p>INVARIANTES DO DOMÍNIO: só faz a conta, sem disco nem tela; quem publica decide o que gravar e o que dizer. Fala
 * que ninguém mudou na legenda recebe a gerada; fala mudada na legenda fica, mesmo quando a gerada também mudou. O
 * carimbo do cabeçalho é sempre o da gerada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; legendas com número de linhas diferente devolvem vazio, porque as
 * linhas não têm mais par.
 */
final class MesclaDeTresVias {

    /**
     * PROPÓSITO DE NEGÓCIO: a classe é só a conta; não há o que guardar entre uma mescla e outra.
     * <p>INVARIANTES DO DOMÍNIO: ninguém a instancia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private MesclaDeTresVias() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala que mudou na legenda e também no que o programa gera agora, para a tela mostrar
     * os dois textos.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale a da legenda; a outra é só para mostrar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; só guarda os dois lados.
     */
    record Conflito(EventoLegenda daLegenda, EventoLegenda gerada) {}

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda a publicar e a conta de onde veio cada mudança.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code mantidas} traz os índices das falas que ficaram como estão na legenda e
     * diferem da gerada, inclusive as dos conflitos; {@code atualizadas} conta as que receberam texto novo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; só guarda o resultado.
     */
    record Resultado(DocumentoLegenda documento, Set<Integer> mantidas, int atualizadas, List<Conflito> conflitos,
            boolean cabecalhoMantido) {

        /**
         * PROPÓSITO DE NEGÓCIO: diz se a legenda da pasta contribuiu com alguma coisa que a gerada não tem.
         * <p>INVARIANTES DO DOMÍNIO: conta fala e cabeçalho.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        boolean temAlgoDaLegenda() {
            return !mantidas.isEmpty() || cabecalhoMantido;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: faz a mescla linha a linha.
     *
     * <p>INVARIANTES DO DOMÍNIO: a ordem e o número de linhas são os da gerada; nenhum dos três documentos é alterado.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve vazio quando o número de linhas não é o mesmo nos três.
     *
     * @param legenda o que está na pasta de saída
     * @param base o que o programa gerou na publicação anterior dessa legenda
     * @param gerada o que o programa gerou agora
     */
    static Optional<Resultado> mesclar(DocumentoLegenda legenda, DocumentoLegenda base, DocumentoLegenda gerada) {
        List<EventoLegenda> d = legenda.eventos();
        List<EventoLegenda> b = base.eventos();
        List<EventoLegenda> n = gerada.eventos();
        if (d.size() != b.size() || b.size() != n.size()) {
            return Optional.empty();
        }
        List<EventoLegenda> saida = new ArrayList<>(n.size());
        Set<Integer> mantidas = new LinkedHashSet<>();
        List<Conflito> conflitos = new ArrayList<>();
        int atualizadas = 0;
        for (int i = 0; i < n.size(); i++) {
            String kd = chaveDaLinha(d.get(i));
            String kb = chaveDaLinha(b.get(i));
            String kn = chaveDaLinha(n.get(i));
            if (kd.equals(kb)) {
                saida.add(n.get(i));
                if (!kn.equals(kb)) {
                    atualizadas++;
                }
                continue;
            }
            saida.add(d.get(i));
            if (kn.equals(kd)) {
                continue;
            }
            mantidas.add(d.get(i).indice());
            if (!kn.equals(kb)) {
                conflitos.add(new Conflito(d.get(i), n.get(i)));
            }
        }
        // O CARIMBO NÃO ENTRA NA COMPARAÇÃO (auditoria de 28/10/2026). Ele muda a cada execução, e
        // comparado junto fazia o cabeçalho editado no arquivo (1.3 trocando fonte) valer INTEIRO,
        // com o carimbo antigo — "pendentes: 5" para sempre, depois de a 2.3 resolver as cinco.
        // É a classe do "carimbo mentiroso" de 09/09: o artefato tem de declarar o que ESTA
        // execução fez (decisão de 07/08).
        String hn = gerada.cabecalho();
        String hd = CarimboCabecalhoLegenda.remover(legenda.cabecalho());
        boolean cabecalhoMantido = !hd.equals(CarimboCabecalhoLegenda.remover(base.cabecalho()))
            && !hd.equals(CarimboCabecalhoLegenda.remover(hn));
        String cabecalho = cabecalhoMantido ? CarimboCabecalhoLegenda.aplicar(hd, linhasDoCarimbo(hn)) : hn;
        return Optional.of(new Resultado(
            new DocumentoLegenda(cabecalho, saida, gerada.quebraDeLinha(), gerada.comBom()),
            mantidas, atualizadas, conflitos, cabecalhoMantido));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que tem de ser igual para duas linhas serem a mesma.
     * <p>INVARIANTES DO DOMÍNIO: junta tempo, estilo e texto; linha sem texto vale pelo resto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String chaveDaLinha(EventoLegenda evento) {
        return evento.prefixo() + '\u0000' + (evento.texto() == null ? "" : evento.texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas do carimbo {@code ; KRONOS} de um cabeçalho, para o da execução de agora ir ao
     * cabeçalho mantido.
     * <p>INVARIANTES DO DOMÍNIO: sem o fim de linha, na ordem em que estão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cabeçalho sem carimbo devolve lista vazia.
     */
    private static List<String> linhasDoCarimbo(String cabecalho) {
        return cabecalho.lines()
            .filter(l -> l.startsWith(CarimboCabecalhoLegenda.PREFIXO))
            .map(String::strip)
            .toList();
    }
}

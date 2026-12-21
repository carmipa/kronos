package org.traducao.projeto.legendasOcr.domain.ports;

import org.traducao.projeto.legendasOcr.domain.BitmapCinza;

import java.util.List;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: transforma desenho em texto. Quem lê hoje é o OCR do Windows; trocar de
 * programa é trocar só a implementação.
 *
 * <p>INVARIANTES DO DOMÍNIO: devolve uma leitura para cada desenho, na mesma ordem. Texto vazio quer
 * dizer que o programa olhou e não achou letra.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: programa ausente, parado ou com resposta faltando lança
 * {@code MotorOcrException}; nunca completa com vazio.
 */
public interface MotorOcrPort {

    /** Nome do programa, para a tela e a telemetria. */
    String nome();

    /** Idioma que o programa lê, no formato {@code en-US}. */
    String idioma();

    /**
     * PROPÓSITO DE NEGÓCIO: deixa a tela dizer antes de começar que esta máquina não tem o OCR.
     *
     * <p>INVARIANTES DO DOMÍNIO: vazio só quando o programa respondeu agora ou já tinha respondido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve o motivo em português; só a interrupção é lançada.
     */
    Optional<String> motivoIndisponivel() throws InterruptedException;

    /**
     * PROPÓSITO DE NEGÓCIO: o que o programa leu num desenho, e a folga que ele viu em cada espaço.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code folgas} traz, em pontos, a largura de cada espaço do texto, na
     * ordem em que aparecem; a quebra de linha não conta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: programa que não mede devolve a lista vazia, e aí nenhum espaço
     * é julgado.
     */
    record Leitura(String texto, List<Double> folgas) {
    }

    List<Leitura> ler(List<BitmapCinza> desenhos) throws InterruptedException;
}

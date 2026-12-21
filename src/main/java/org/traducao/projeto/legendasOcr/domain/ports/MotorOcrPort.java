package org.traducao.projeto.legendasOcr.domain.ports;

import org.traducao.projeto.legendasOcr.domain.BitmapCinza;

import java.util.List;
import java.util.Optional;

/**
 * PROPÓSITO DE NEGÓCIO: transforma desenho em texto. Quem lê hoje é o OCR do Windows; trocar de
 * programa é trocar só a implementação.
 *
 * <p>INVARIANTES DO DOMÍNIO: devolve um texto para cada desenho, na mesma ordem. Texto vazio quer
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

    List<String> ler(List<BitmapCinza> desenhos) throws InterruptedException;
}

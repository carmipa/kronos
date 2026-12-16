package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: a cópia curta de uma fala, do efeito de transição, só recebe uma tradução que caiba nela.
 * <p>INVARIANTES DO DOMÍNIO: usa a regra de produção, sem arquivo.
 * <p>COMPORTAMENTO EM CASO DE FALHA: cópia apagada, ou com os comandos da fala somados aos dela, reprova.
 */
class SaidaNaLegendaTest {

    private final SaidaNaLegenda saida = new SaidaNaLegenda(new RemovedorItalico());

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que ninguém traduziu, ou traduzida com um comando a mais, deixa a cópia como está.
     * <p>INVARIANTES DO DOMÍNIO: a mesma fala com uma tradução limpa serve à cópia, e a limpa continua valendo depois das outras.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia vazia ou com comando da fala reprova.
     */
    @Test
    void aCopiaSoRecebeTraducaoQueCabeNela() {
        saida.fala(evento(0, "Wait!"), null);
        saida.fala(evento(1, "Wait!"), "  ");
        saida.fala(evento(2, "Wait!"), "{\\b1}Espere!{\\b0}");
        assertEquals(Optional.empty(), copia(3));

        saida.fala(evento(0, "Wait!"), "{\\i1}Espere!{\\i0}");
        saida.fala(evento(2, "Wait!"), "");
        assertEquals(Optional.of("{\\clip(1,2,3,4)}Espere!"), copia(3));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a cópia curta da fala.
     * <p>INVARIANTES DO DOMÍNIO: mesmo estilo e mesmo texto da fala, com o comando dela na frente.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem fala para copiar, vazio.
     */
    private Optional<String> copia(int indice) {
        return saida.quadro(evento(indice, "{\\clip(1,2,3,4)}Wait!")).map(quadro -> quadro.evento().texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala da legenda.
     * <p>INVARIANTES DO DOMÍNIO: todas do mesmo estilo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só monta o registro.
     */
    private static EventoLegenda evento(int indice, String texto) {
        return new EventoLegenda(indice, "Dialogue", "Default", "", texto);
    }
}

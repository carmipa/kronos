package org.traducao.projeto.traducao.presentation;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.traducao.domain.ResultadoTraducaoArquivo;
import org.traducao.projeto.traducao.domain.StatusArquivoTraducao;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PROPÓSITO DE NEGÓCIO: quem traduziu sem lore tem o cache numa pasta que a lista da 2.3 não mostra sozinha, nem com a obra
 * escolhida. Sem esse aviso, a pessoa abria a lista e via que não faltava nada.
 * <p>INVARIANTES DO DOMÍNIO: só muda o fim da frase; as outras traduções continuam sem ele.
 * <p>COMPORTAMENTO EM CASO DE FALHA: aviso que falta, ou que sobra na tradução comum, reprova.
 */
class MensagemTraducaoParcialTest {

    /**
     * PROPÓSITO DE NEGÓCIO: a frase de um episódio incompleto em cada tipo de tradução.
     * <p>INVARIANTES DO DOMÍNIO: vale para os dois modos sem lore, o do inglês e o do francês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: reprova com a frase que veio.
     */
    @Test
    void aTraducaoSemLoreDizQualPastaEscolher() {
        Path saida = Path.of("ep_PT-BR.parcial.ass");
        ResultadoTraducaoArquivo resultado = new ResultadoTraducaoArquivo(saida, "ep.ass", "Obra", 9, 0, 6, 3,
            StatusArquivoTraducao.PARCIAL, 1L, 3, List.of());
        String comum = "3 falas sem tradução; a legenda saiu incompleta em ep_PT-BR.parcial.ass. Escreva a tradução delas na 2.3, em "
            + "Falas sem tradução";

        assertEquals(comum + ".", MensagemTraducaoParcial.comFalasSemTraducao(resultado, "danmachi_s4"));
        for (String semLore : List.of(ProvedorContexto.ID_SEM_LORE, ProvedorContexto.ID_SEM_LORE_FR)) {
            assertEquals(comum + ": escolha Sem obra e, como pasta do cache, a sem_lore da obra.",
                MensagemTraducaoParcial.comFalasSemTraducao(resultado, semLore));
        }
    }
}

package org.traducao.projeto.novels.domain.traducao;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.novels.domain.GeneroPessoa;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Termo;
import org.traducao.projeto.novels.domain.TipoTermo;
import org.traducao.projeto.novels.domain.traducao.ParagrafoTraduzido.Situacao;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * PROPÓSITO DE NEGÓCIO: garante que nada que a pessoa escreveu se perde e que tradução velha é percebida.
 *
 * <p>INVARIANTES DO DOMÍNIO: o texto da pessoa vence sempre; a troca de um nome só atinge o parágrafo que o tem.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a regra quebrada.
 */
class TraducaoDoCapituloTest {

    private static final Termo LYRA = new Termo("ライラ", "Lyra", TipoTermo.PESSOA, GeneroPessoa.FEMININO);
    private static final Base BASE = Base.traduzida(IdiomaDeOrigem.JAPONES, "ライラだ。", List.of(LYRA), "aya");

    @Test
    void textoDaPessoaNaoETrocadoPorModelo() {
        for (Situacao daPessoa : List.of(Situacao.EDITADO, Situacao.APROVADO)) {
            TraducaoDoCapitulo capitulo = TraducaoDoCapitulo.VAZIA.com(paragrafo(1, daPessoa, "Da pessoa."));
            assertSame(capitulo, capitulo.com(paragrafo(1, Situacao.TRADUZIDO, "Do modelo.")));
            assertSame(capitulo, capitulo.com(pendente(1)));
            assertEquals("Outra.", capitulo.com(paragrafo(1, Situacao.EDITADO, "Outra.")).de(1).orElseThrow().texto());
        }
    }

    @Test
    void pendenciaNaoApagaTraducaoQueServia() {
        TraducaoDoCapitulo capitulo = TraducaoDoCapitulo.VAZIA.com(paragrafo(1, Situacao.TRADUZIDO, "Boa."));
        assertSame(capitulo, capitulo.com(pendente(1)));
        assertEquals("Boa.", TraducaoDoCapitulo.VAZIA.com(pendente(1)).com(paragrafo(1, Situacao.TRADUZIDO, "Boa."))
            .de(1).orElseThrow().texto());
    }

    @Test
    void ficaEmOrdemESemRepeticao() {
        TraducaoDoCapitulo capitulo = TraducaoDoCapitulo.VAZIA.com(paragrafo(2, Situacao.TRADUZIDO, "B"))
            .com(paragrafo(1, Situacao.TRADUZIDO, "A"));
        assertEquals(List.of(1, 2), capitulo.paragrafos().stream().map(ParagrafoTraduzido::numero).toList());
        assertThrows(IllegalArgumentException.class, () -> new TraducaoDoCapitulo(
            List.of(paragrafo(1, Situacao.TRADUZIDO, "A"), paragrafo(1, Situacao.TRADUZIDO, "B"))));
    }

    @Test
    void estadoSegueOQueValeHoje() {
        ParagrafoTraduzido traduzido = paragrafo(1, Situacao.TRADUZIDO, "É a Lyra.");
        ParagrafoTraduzido editado = paragrafo(1, Situacao.EDITADO, "É a Lyra.");
        Termo laila = new Termo("ライラ", "Laila", TipoTermo.PESSOA, GeneroPessoa.FEMININO);
        Base outroNome = Base.traduzida(IdiomaDeOrigem.JAPONES, "ライラだ。", List.of(laila), "aya");
        Base outroModelo = Base.traduzida(IdiomaDeOrigem.JAPONES, "ライラだ。", List.of(LYRA), "tower");
        Base semModelo = Base.traduzida(IdiomaDeOrigem.JAPONES, "ライラだ。", List.of(LYRA), "");
        Base outraRegra = new Base(BASE.original(), BASE.termos(), BASE.regras() + 1, BASE.modelo());

        assertEquals(EstadoDoParagrafo.VALE, traduzido.estado(BASE));
        assertEquals(EstadoDoParagrafo.VALE, traduzido.estado(semModelo));
        assertEquals(EstadoDoParagrafo.A_REFAZER, traduzido.estado(outroNome));
        assertEquals(EstadoDoParagrafo.A_REFAZER, traduzido.estado(outroModelo));
        assertEquals(EstadoDoParagrafo.A_REFAZER, traduzido.estado(outraRegra));
        assertEquals(EstadoDoParagrafo.DA_PESSOA, editado.estado(BASE));
        assertEquals(EstadoDoParagrafo.DA_PESSOA_A_CONFERIR, editado.estado(outroNome));
        assertEquals(EstadoDoParagrafo.PENDENTE, pendente(1).estado(outroModelo));
    }

    @Test
    void separadorCopiadoNaoDependeDoModelo() {
        ParagrafoTraduzido copiado = new ParagrafoTraduzido(1, Situacao.TRADUZIDO, "***", List.of(), null, "",
            Base.copiada("***"), List.of(), "");
        assertEquals(EstadoDoParagrafo.VALE, copiado.estado(Base.traduzida(IdiomaDeOrigem.JAPONES, "***", List.of(), "tower")));
    }

    @Test
    void pendenteSempreDizOMotivo() {
        assertThrows(IllegalArgumentException.class, () -> paragrafo(1, Situacao.PENDENTE, "x"));
        assertThrows(IllegalArgumentException.class, () -> new ParagrafoTraduzido(1, Situacao.TRADUZIDO, "x", List.of(),
            MotivoDaPendencia.VAZIA, "", BASE, List.of(), ""));
    }

    private static ParagrafoTraduzido paragrafo(int numero, Situacao situacao, String texto) {
        return new ParagrafoTraduzido(numero, situacao, texto, List.of(), null, "", BASE, List.of(), "");
    }

    private static ParagrafoTraduzido pendente(int numero) {
        return new ParagrafoTraduzido(numero, Situacao.PENDENTE, "", List.of(), MotivoDaPendencia.VAZIA, "", BASE,
            List.of(), "");
    }
}

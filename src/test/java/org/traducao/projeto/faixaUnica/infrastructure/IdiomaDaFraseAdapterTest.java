package org.traducao.projeto.faixaUnica.infrastructure;

import org.junit.jupiter.api.Test;
import org.traducao.projeto.core.texto.dicionarioOrtografia.DicionarioDeIdiomas;
import org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase.INCERTO;
import static org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase.INGLES;
import static org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase.PORTUGUES;

/**
 * PROPÓSITO DE NEGÓCIO: garante que a faixa única reconhece a tradução, a letra em inglês e a letra japonesa.
 *
 * <p>INVARIANTES DO DOMÍNIO: nome estrangeiro no meio da frase não muda a língua dela; palavra que existe nas duas
 * línguas ("for", "no") não decide.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção que quebra diz a frase confundida.
 */
class IdiomaDaFraseAdapterTest {

    private final DicionarioDeIdiomas dicionario = new DicionarioDeIdiomas();
    private final IdiomaDaFraseAdapter adapter = new IdiomaDaFraseAdapter(dicionario);

    IdiomaDaFraseAdapterTest() {
        dicionario.instalado = true;
        dicionario.comIngles = true;
        dicionario.inglesas.addAll(List.of("Side", "Seven", "Take", "home", "tonight", "Dancing", "moonlight", "the",
            "in", "Blooming", "wildflower", "I", "want"));
        dicionario.portuguesas.addAll(List.of("Vamos", "para", "Se", "for", "verdade", "me", "Corre", "menino", "não",
            "posso", "no", "de", "Não", "se", "preocupe"));
    }

    @Test
    void nomeEmInglesNaoTiraAFraseDoPortugues() {
        assertEquals(PORTUGUES, idioma("Vamos para Side Seven"));
    }

    @Test
    void palavraDasDuasLinguasNaoDecide() {
        assertEquals(PORTUGUES, idioma("Se for verdade"));
        assertEquals(PORTUGUES, idioma("Não se preocupe, Side Seven"));
    }

    @Test
    void fraseSemPalavraDeLigacaoTambemEPortugues() {
        assertEquals(PORTUGUES, idioma("Corre, menino!"));
    }

    @Test
    void letraEmInglesEReconhecidaComESemGramatica() {
        assertEquals(INGLES, idioma("Take me home tonight"));
        assertEquals(INGLES, idioma("Dancing in the moonlight"));
        assertEquals(INGLES, idioma("Blooming wildflower"));
    }

    @Test
    void letraJaponesaFicaIncerta() {
        assertEquals(INCERTO, idioma("kimi no koe de"));
        assertEquals(INCERTO, idioma("sakura saku"));
    }

    @Test
    void umaPalavraSoTambemTemLingua() {
        dicionario.portuguesas.addAll(List.of("Paraíso", "for", "me"));
        assertEquals(PORTUGUES, idioma("Paraíso"));
        assertEquals(INGLES, idioma("Blooming"));
        assertEquals(INCERTO, idioma("sakura"));
        assertEquals(INCERTO, idioma("for"), "existe nas duas línguas");
        assertEquals(INCERTO, idioma("me"), "existe nas duas línguas");
    }

    @Test
    void perguntaTudoDeUmaVezEDevolveTodasAsFrases() {
        Map<String, IdiomaDaFrase> r = adapter.idiomas(Set.of("Vamos para Side Seven", "sakura saku", "...")).orElseThrow();
        assertEquals(3, r.size());
        assertEquals(INCERTO, r.get("..."));
        assertEquals(1, dicionario.perguntas);
        assertEquals(1, dicionario.perguntasSoDosDois, "os outros quatro idiomas não mudam a resposta e custam mais da metade do tempo");
    }

    @Test
    void semDicionarioNaoHaPalpite() {
        dicionario.instalado = false;
        assertEquals(Optional.empty(), adapter.idiomas(Set.of("Corre, menino!")));
    }

    @Test
    void semODicionarioInglesTambemNaoHaPalpite() {
        dicionario.comIngles = false;
        assertEquals(Optional.empty(), adapter.idiomas(Set.of("Corre, sakura!")));
    }

    /** O inglês só é perguntado sobre o que o português não conhece: com tudo reconhecido, ele nem chega a responder. */
    @Test
    void fraseTodaReconhecidaPeloPortuguesNaoPrecisaDoIngles() {
        dicionario.comIngles = false;
        assertEquals(PORTUGUES, idioma("Corre, menino!"));
    }

    @Test
    void umaPalavraSemRespostaInvalidaAConsulta() {
        dicionario.semResposta.add("menino");
        assertEquals(Optional.empty(), adapter.idiomas(Set.of("Corre, menino!")));
    }

    @Test
    void fraseDecididaPelasPalavrasDeLigacaoNaoGastaConsulta() {
        dicionario.instalado = false;
        assertEquals(PORTUGUES, idioma("Vamos para Side Seven"));
        assertEquals(0, dicionario.perguntas);
    }

    @Test
    void semFrasesNaoPrecisaDoDicionario() {
        dicionario.instalado = false;
        assertEquals(Optional.of(Map.of()), adapter.idiomas(Set.of()));
    }

    private IdiomaDaFrase idioma(String frase) {
        return adapter.idiomas(Set.of(frase)).orElseThrow().get(frase);
    }
}

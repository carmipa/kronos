package org.traducao.projeto.legendasOcr.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.legendasOcr.domain.BitmapCinza;
import org.traducao.projeto.legendasOcr.domain.ConferenciaDeTinta;
import org.traducao.projeto.legendasOcr.domain.Conserto;
import org.traducao.projeto.legendasOcr.domain.DicionarioIndisponivelException;
import org.traducao.projeto.legendasOcr.domain.Duvida;
import org.traducao.projeto.legendasOcr.domain.ImagemLegenda;
import org.traducao.projeto.legendasOcr.domain.ProblemaImagem;
import org.traducao.projeto.legendasOcr.domain.TextoConferido;
import org.traducao.projeto.legendasOcr.domain.TextoLido;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: garante que o conserto automático só mexe em erro de leitura, que o texto certo
 * parecido com erro passa intacto e que a dúvida chega a quem revisa com o motivo certo.
 *
 * <p>INVARIANTES DO DOMÍNIO: o dicionário de mentira aceita as mesmas esquisitices que o en_US de
 * verdade, conferidas nele: "l", "ls", "ll" e "Ii" soltos são palavras para ele, "l'll" não é. Os
 * textos esperados vêm do inglês, não da saída do código.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste reprova mostrando a fala.
 */
class ConferenteDeTextoTest {

    private static final Set<String> INGLES = Set.of((
        "l ls ll Ii I a A II III VII If In It Is It's I'm I'll I've I'd We We'll He allied and forces firing on be"
            + " you go was What the The is it here sings World War Chapter Can't crap Oh Ah Huh Sorry Here going"
            + " cause an at in to say she s m scale unit love stop date my Nice Lady d'you Jealousy Mode Rescue"
            + " cafe sing Al AI ill FBI Lyrics Music Item My of fuel All out back don't Dr Smith song").split(" "));

    private final List<Collection<String>> consultas = new ArrayList<>();
    private Set<String> lore = Set.of();

    @Test
    @DisplayName("I e L trocados: conserta quando só uma leitura é palavra")
    void ieLTrocados() throws InterruptedException {
        for (String[] caso : new String[][] {
            {"What was l...", "What was I..."},
            {"(l say)", "(I say)"},
            {"l'm here", "I'm here"},
            {"l'll go", "I'll go"},
            {"l've, l'd", "I've, I'd"},
            {"-lt's here", "-It's here"},
            {"lf you go", "If you go"},
            {"ls it here", "Is it here"},
            {"World War ll", "World War II"},
            {"Chapter Vll", "Chapter VII"},
            {"the FBl", "the FBI"},
            {"We'// be firing on a//ied forces.", "We'll be firing on allied forces."}}) {
            TextoConferido fala = uma(caso[0]);
            assertEquals(caso[1], fala.texto());
            assertEquals(Set.of(Conserto.I_OU_L), fala.consertos(), caso[0]);
            assertEquals(Set.of(), fala.duvidas(), caso[0]);
            assertEquals(caso[0], fala.lido().texto(), "o que o OCR leu nao pode sumir");
        }
    }

    @Test
    @DisplayName("texto certo que parece erro não é tocado")
    void textoCertoIntacto() throws InterruptedException {
        for (String certo : new String[] {
            "The VF-1S is here", "a 1/1 scale", "In 1D", "All 1s", "It's a VF-1 unit", "out at 11 go",
            "10 l of fuel", "We 'll go", "at 10 m/s", "He/she", "and/or", "Lyrics / Music", "• Item", "Al • AI",
            "Al is ill", "AI unit", "the li sings", "Kim Il", "Oh... Ah.... Huh", "Dr. Smith", "I love it—you go"}) {
            TextoConferido fala = uma(certo);
            assertEquals(certo, fala.texto());
            assertEquals(Set.of(), fala.consertos(), certo);
        }
        for (String semAviso : new String[] {
            "Al is ill", "AI unit", "out at 11 go", "Oh... Ah.... Huh", "Dr. Smith", "I love it—you go",
            "It's the 1st", "A song"}) {
            assertEquals(Set.of(), uma(semAviso).duvidas(), semAviso);
        }
    }

    @Test
    @DisplayName("apóstrofo lido como L ou I volta só em contração; possessivo de substantivo comum fica em dúvida")
    void apostrofoLidoComoLetra() throws InterruptedException {
        lore = Set.of("Lelouch");
        Set<String> ingles = new HashSet<>(INGLES);
        ingles.addAll(Set.of("He's", "What's", "we'll", "Car's", "held", "back"));
        for (String[] caso : new String[][] {
            {"Ild go", "I'd go"},
            {"Hels here", "He's here"},
            {"--WhatIs...?", "--What's...?"},
            {"Lelouchls love", "Lelouch's love"},
            {"welll go", "we'll go"},
            {"Itls here", "It's here"}}) {
            TextoConferido fala = conferir(ingles, List.of(semDesenho(caso[0]))).falas().getFirst();
            assertEquals(caso[1], fala.texto(), caso[0]);
            assertEquals(Set.of(Conserto.APOSTROFO), fala.consertos(), caso[0]);
            assertEquals(Set.of(), fala.duvidas(), caso[0]);
            assertEquals(caso[0], fala.lido().texto(), "o que o OCR leu nao pode sumir");
        }

        // O en_US de verdade aceita "Car's": sem a lista de pronomes, um nome desconhecido viraria possessivo.
        TextoConferido carro = conferir(ingles, List.of(semDesenho("Carls here"))).falas().getFirst();
        assertEquals("Carls here", carro.texto());
        assertEquals(Set.of(Duvida.PALAVRA), carro.duvidas());

        TextoConferido existe = conferir(ingles, List.of(semDesenho("held back"))).falas().getFirst();
        assertEquals("held back", existe.texto(), "palavra que o ingles tem nao e apostrofo mal lido");
        assertEquals(Set.of(), existe.consertos());

        // Sigla da lore vira nomes de uma letra: "I" de "F.L.E.I.J.A." nao autoriza "I's". "C's" vale porque a
        // forma inteira e termo protegido da lore.
        lore = Set.of("F.L.E.I.J.A.", "C's World");
        ingles.addAll(Set.of("I's", "side", "world"));
        TextoConferido sigla = conferir(ingles, List.of(semDesenho("the Ils side"))).falas().getFirst();
        assertEquals("the Ils side", sigla.texto(), "letra de sigla nao e nome para possessivo");
        assertEquals(Set.of(), sigla.consertos());
        TextoConferido mundo = conferir(ingles, List.of(semDesenho("to CIs world"))).falas().getFirst();
        assertEquals("to C's world", mundo.texto());
        assertEquals(Set.of(Conserto.APOSTROFO), mundo.consertos());
    }

    @Test
    @DisplayName("zero e um no começo de palavra minúscula voltam a ser O e I; número de verdade fica")
    void digitoLidoNoLugarDeLetra() throws InterruptedException {
        Set<String> ingles = new HashSet<>(INGLES);
        ingles.addAll(Set.of("Only", "Out", "you"));
        for (String[] caso : new String[][] {
            {"--0h, you", "--Oh, you"},
            {"11m here", "I'm here"},
            {"1t is", "It is"},
            {"--0nIy here", "--Only here"},
            {"1tIs here", "It's here"},
            {"0ut!", "Out!"}}) {
            TextoConferido fala = conferir(ingles, List.of(semDesenho(caso[0]))).falas().getFirst();
            assertEquals(caso[1], fala.texto(), caso[0]);
            assertEquals(Set.of(Conserto.DIGITO), fala.consertos(), caso[0]);
            assertEquals(caso[0], fala.lido().texto(), "o que o OCR leu nao pode sumir");
        }
        for (String numero : new String[] {"All 1s", "the 1st", "VF-0h unit", "10th", "out at 0083", "1m of fuel"}) {
            TextoConferido fala = conferir(ingles, List.of(semDesenho(numero))).falas().getFirst();
            assertEquals(numero, fala.texto());
            assertEquals(Set.of(), fala.consertos(), numero);
        }
    }

    @Test
    @DisplayName("com duas leituras possíveis a fala fica como veio e vira dúvida")
    void ambiguo() throws InterruptedException {
        // "lll" pode ser III ou Ill, e o dicionário de verdade tem as duas.
        TextoConferido fala = conferir(ingles("Ill"), List.of(semDesenho("Chapter lll"))).falas().getFirst();
        assertEquals("Chapter lll", fala.texto());
        assertEquals(Set.of(Duvida.PALAVRA), fala.duvidas());
    }

    @Test
    @DisplayName("ponto lido como marcador e seta lida como travessão")
    void pontoESeta() throws InterruptedException {
        TextoConferido fala = uma("Sorry •\nHere•\nJealousy Mode —+ Rescue");
        assertEquals("Sorry.\nHere.\nJealousy Mode → Rescue", fala.texto());
        assertEquals(Set.of(Conserto.PONTO, Conserto.SETA), fala.consertos());
        assertEquals(Set.of(), fala.duvidas());
    }

    @Test
    @DisplayName("acento trocado volta ao nome da obra; palavra com acento de verdade fica")
    void nomeDaObra() throws InterruptedException {
        lore = Set.of("Var Syndrome", "Walküre", "Mikumo");
        TextoConferido fala = uma("Vår, Vär's, Walkure, Walküre's, café");
        assertEquals("Var, Var's, Walkure, Walküre's, café", fala.texto());
        assertEquals(Set.of(Conserto.NOME_DA_OBRA), fala.consertos());
        assertEquals(Set.of(Duvida.PALAVRA), fala.duvidas(), "Walkure e café continuam desconhecidas");

        lore = Set.of("Rene", "René");
        assertEquals("Renê", uma("Renê").texto(), "dois nomes que so mudam no acento: nao da para escolher");

        lore = Set.of("Rose");
        assertEquals("Rosé", conferir(ingles("Rosé"), List.of(semDesenho("Rosé"))).falas().getFirst().texto(),
            "palavra que o ingles tem nao e nome errado");
    }

    @Test
    @DisplayName("exclamação e reticências só com a prova da tinta")
    void pelaTinta() throws InterruptedException {
        // "Oh crap!" tem O h c r a p e os dois pedaços do sinal: 8. "Oh crapl" teria 7.
        TextoConferido grito = comTinta("Oh crapl", 8);
        assertEquals("Oh crap!", grito.texto());
        assertEquals(Set.of(Conserto.EXCLAMACAO), grito.consertos());
        assertEquals(Set.of(), grito.duvidas());

        TextoConferido semProva = comTinta("Oh crapl", 7);
        assertEquals("Oh crapl", semProva.texto());
        assertEquals(Set.of(Duvida.PALAVRA), semProva.duvidas());
        TextoConferido outraCoisa = comTinta("Oh crapl", 9);
        assertEquals("Oh crapl", outraCoisa.texto(), "a conta tem de fechar, nao basta melhorar");
        assertEquals(Set.of(Duvida.PALAVRA, Duvida.TINTA), outraCoisa.duvidas());

        // "Huh? Ah..." : 3 letras, 2 do sinal, 2 letras e 3 pontos.
        TextoConferido pausa = comTinta("Huh? Ah..", 10);
        assertEquals("Huh? Ah...", pausa.texto());
        assertEquals(Set.of(Conserto.RETICENCIAS), pausa.consertos());
        TextoConferido doisPontos = comTinta("Huh? Ah..", 9);
        assertEquals("Huh? Ah..", doisPontos.texto());
        assertEquals(Set.of(Duvida.SIMBOLO), doisPontos.duvidas());
        assertEquals("Huh? Ah..", comTinta("Huh? Ah..", 12).texto());
        assertEquals("Ah...", comTinta("Ah...", 6).texto(), "tres pontos ja sao reticencias");

        assertEquals("Oh ill", comTinta("Oh ill", 7).texto(), "palavra conhecida que termina em l fica");
    }

    @Test
    @DisplayName("cada motivo de dúvida aparece no seu caso, e só nele")
    void motivos() throws InterruptedException {
        assertEquals(Set.of(Duvida.PALAVRA), uma("What xqz").duvidas());
        assertEquals(Set.of(), uma("goin' out").duvidas(), "gerundio cortado e fala normal");
        assertEquals(Set.of(), uma("I'm goin'.").duvidas(), "apostrofo e ponto depois de minuscula e fala normal");
        assertEquals(Set.of(Duvida.PALAVRA), uma("goin out").duvidas());
        assertEquals(Set.of(Duvida.PALAVRA), uma("xqzin' out").duvidas());
        for (String sinal : new String[] {"What_", "you|", "Ah..", "Is2", "2Is", "11 1", "1'm", "We'11 go", "a • I", "GO'.",
            "Oh...'-", "What?'."}) {
            assertTrue(uma(sinal).duvidas().contains(Duvida.SIMBOLO), sinal);
        }
        assertEquals(Set.of(), uma("out at 11, the 1st and 22nd").duvidas());
        assertEquals(Set.of(Duvida.LETRA_SOLTA), uma("s ing").duvidas().stream()
            .filter(d -> d != Duvida.PALAVRA).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of(Duvida.LETRA_SOLTA), uma("Lady s.").duvidas());
        for (String gagueira : new String[] {"s-stop", "S... stop!", "s-s-stop", "A a I"}) {
            assertTrue(!uma(gagueira).duvidas().contains(Duvida.LETRA_SOLTA), gagueira);
        }
        assertEquals(Set.of(Duvida.TINTA), comTinta("Oh crap", 7).duvidas());
        assertEquals(Set.of(), comTinta("Oh crap", 6).duvidas());
        assertEquals(Set.of(Duvida.NAO_LIDA), comTinta("", 6).duvidas());
        assertEquals(Set.of(), uma(new TextoLido(imagem(0), "", false)).duvidas(), "desenho em branco nao tem o que ler");
    }

    @Test
    @DisplayName("segunda leitura diferente vira dúvida; diferença que o OCR faz sem errar, não")
    void segundaLeitura() throws InterruptedException {
        assertEquals(Set.of(Duvida.RELEITURA), uma(relida("Oh crap", "Oh crab")).duvidas(),
            "palavra certa no dicionario, mas a imagem relida deu outra");
        assertEquals(Set.of(), uma(relida("Oh crap", "Oh crap")).duvidas());
        assertEquals(Set.of(), uma(semDesenho("Oh crap")).duvidas(), "sem segunda leitura nao ha o que comparar");

        String[][] semDiferenca = {
            {"It's going", "lt's going"}, {"It's going", "1t's going"}, {"Oh crap", "Ohcrap"},
            {"Oh crap...", "Oh crap.."}, {"Oh crap", "Oh crap,"}, {"Oh crap", "Oh, crap…"},
            {"Oh—crap", "Oh-crap"}, {"Oh crap", "oh crap"}, {"Sorry", "sorry"}, {"What", "what"},
        };
        for (String[] par : semDiferenca) {
            assertEquals(Set.of(), uma(relida(par[0], par[1])).duvidas(), par[0] + " / " + par[1]);
        }
        assertEquals(Set.of(Duvida.RELEITURA), uma(relida("Here", "here")).duvidas(),
            "H e h tem desenhos diferentes: a caixa diferente e outra leitura");

        assertEquals(Set.of(), uma(relida("Oh crap", "")).duvidas(), "segunda leitura vazia nao acusa a primeira");
        assertEquals(Set.of(), uma(relida("Oh crap", " \n")).duvidas());
        assertEquals(Set.of(), uma(relida("Sorry, here", "here")).duvidas(), "a segunda so perdeu o comeco");
        assertEquals(Set.of(Duvida.RELEITURA), uma(relida("Sorry, here", "Sorry")).duvidas(), "perder o fim conta");
        assertEquals(Set.of(Duvida.RELEITURA), uma(relida("Oh - crap", "Oh crap")).duvidas(),
            "travessao que some no meio conta");

        String seta = "Jealousy Mode —+ Rescue";
        assertEquals(Set.of(), uma(relida(seta, "Jealousy Mode → Rescue")).duvidas(), "bate com o texto consertado");
        assertEquals(Set.of(), uma(relida(seta, seta)).duvidas(), "bate com o que o OCR leu antes do conserto");
        assertEquals(Set.of(Duvida.RELEITURA), uma(relida(seta, "Jealousy Mode - Rescue")).duvidas());

        TextoLido naoLida = new TextoLido(imagem(6), "", false, List.of(), "Oh crap");
        assertEquals(Set.of(Duvida.NAO_LIDA), uma(naoLida).duvidas(), "fala nao lida tem so esse motivo");
    }

    @Test
    @DisplayName("nome fora do dicionário passa quando o arquivo repete, e sai na lista")
    void nomeRepetido() throws InterruptedException {
        List<TextoLido> tres = List.of(semDesenho("Zorglub"), semDesenho("Zorglub's here"), semDesenho("the Zorglub"));
        ConferenteDeTexto.Conferencia conferencia = conferir(INGLES, tres);
        assertTrue(conferencia.falas().stream().allMatch(fala -> fala.duvidas().isEmpty()));
        assertEquals(Set.of("Zorglub"), conferencia.nomesAceitos());

        ConferenteDeTexto.Conferencia duas = conferir(INGLES, tres.subList(0, 2));
        assertTrue(duas.falas().stream().allMatch(fala -> fala.duvidas().equals(Set.of(Duvida.PALAVRA))));
        assertEquals(Set.of(), duas.nomesAceitos());

        assertEquals(Set.of(Duvida.PALAVRA), uma("zorglub zorglub zorglub").duvidas(), "minuscula nao e nome");
        assertEquals(Set.of(Duvida.PALAVRA), uma("Zörglub Zörglub Zörglub").duvidas(), "acento e o erro que se repete");
    }

    @Test
    @DisplayName("as palavras que a revisão mostra são as que puseram a fala em dúvida, nem mais nem menos")
    void palavrasDaRevisao() throws InterruptedException {
        lore = Set.of("Freyja");
        List<String> textos = List.of("Zorgo is here", "Sorry, Zorgo", "Zorgo's here", "Freyja and Plimba, Plimba",
            "Goin' to Plombix", "Sorry, plimbo", "I'm here", "");

        List<TextoConferido> falas = conferir(ingles("Going"),
            textos.stream().map(ConferenteDeTextoTest::semDesenho).toList()).falas();
        ConferenteDeTexto.PalavrasEstranhas palavras = conferente(ingles("Going")).palavrasEstranhas(textos, "obra");

        assertEquals(List.of(List.of(), List.of(), List.of(), List.of("Plimba"), List.of("Plombix"),
            List.of("plimbo"), List.of(), List.of()), palavras.desconhecidas());
        assertEquals(falas.stream().map(fala -> fala.duvidas().contains(Duvida.PALAVRA)).toList(),
            palavras.desconhecidas().stream().map(lista -> !lista.isEmpty()).toList());
        assertEquals(List.of(List.of("Zorgo"), List.of("Zorgo"), List.of("Zorgo's")), palavras.aceitas().subList(0, 3));
        assertEquals(Map.of("Zorgo", 3), palavras.falasPorNomeAceito());
    }

    @Test
    @DisplayName("nome repetido que esta a uma letra de outro mais confiavel vira duvida")
    void nomeParecidoComOutro() throws InterruptedException {
        List<TextoLido> lidos = new ArrayList<>(Collections.nCopies(3, semDesenho("Elula")));
        lidos.addAll(Collections.nCopies(4, semDesenho("Eluza's here")));
        ConferenteDeTexto.Conferencia conferencia = conferir(INGLES, lidos);
        assertEquals(Set.of(Duvida.PALAVRA), conferencia.falas().getFirst().duvidas(), "o menos frequente e o suspeito");
        assertEquals(Set.of(), conferencia.falas().getLast().duvidas());
        assertEquals(Set.of("Eluza"), conferencia.nomesAceitos());

        lore = Set.of("Eluza", "Zentradi");
        assertEquals(Set.of(Duvida.PALAVRA), uma("Elula Elula Elula").duvidas(), "a uma letra do nome da obra");
        assertEquals(Set.of(Duvida.PALAVRA), uma("Eluz Eluz Eluz").duvidas(), "letra que sumiu");
        assertEquals(Set.of(), uma("Zentradis Zentradis Zentradis").duvidas(), "plural nao e erro");
        assertEquals(Set.of(), uma("Elulo Elulo Elulo").duvidas(), "a duas letras ja e outro nome");
    }

    @Test
    @DisplayName("espaco falso: numero e pontuacao pela medida; palavra partida so quando junta da palavra")
    void espacoFalso() throws InterruptedException {
        String tudo = "He 11 go. He 11 go. He 11 go. In I go. In I go. In I go.";
        List<Double> certos = List.of(14., 23., 14., 14., 23., 14., 14., 23., 14., 14., 18., 14., 14., 18., 14., 14., 18.);
        TextoLido exemplos = new TextoLido(semDesenho("").imagem(), tudo, false, certos);

        ConferenteDeTexto.Conferencia conferencia = conferir(INGLES, List.of(exemplos,
            comFolgas("Sorry 1 1 go", 14, 15, 23), comFolgas("out at 11 !", 14, 14, 13),
            comFolgas("the FBI I", 14, 10), comFolgas("the VI I.", 14, 10), comFolgas("XI Il", 10)));
        List<TextoConferido> falas = conferencia.falas();

        assertEquals(tudo, falas.get(0).texto());
        assertEquals(Set.of(), falas.get(0).consertos());
        assertEquals("Sorry 11 go", falas.get(1).texto());
        assertEquals(Set.of(Conserto.ESPACO), falas.get(1).consertos());
        assertEquals("out at 11!", falas.get(2).texto());
        assertEquals("the FBI I", falas.get(3).texto(), "FBII nao e palavra: fica separado");
        assertEquals(Set.of(), falas.get(3).consertos());
        assertEquals("the VII.", falas.get(4).texto());
        assertEquals("XI Il", falas.get(5).texto());
        assertEquals("Sorry 1 1 go", conferir(INGLES, List.of(exemplos, comFolgas("Sorry 1 1 go", 14, 23, 23)))
            .falas().getLast().texto(), "espaco largo entre numeros e de verdade");
    }

    @Test
    @DisplayName("palavra partida com I e L trocados sai junta e certa")
    void partidaETrocada() throws InterruptedException {
        TextoLido exemplos = comFolgas("All go All go All go", 14, 16, 14, 16, 14);
        TextoConferido fala = conferir(ingles("AIL"), List.of(exemplos, comFolgas("Al L", 8))).falas().getLast();
        assertEquals("AIL", fala.texto());
        assertEquals(Set.of(Conserto.ESPACO, Conserto.I_OU_L), fala.consertos());
    }

    @Test
    @DisplayName("fonte que encosta as letras: só tinta a mais vira dúvida; fonte que quebra: nenhuma")
    void modoDaTinta() throws InterruptedException {
        List<TextoLido> encosta = new ArrayList<>(Collections.nCopies(50, comDesenho("Oh crap", 5)));
        encosta.set(7, comDesenho("Oh crap", 7));
        ConferenteDeTexto.Conferencia encostada = conferir(INGLES, encosta);
        assertEquals(ConferenciaDeTinta.SO_TINTA_A_MAIS, encostada.tinta());
        for (int i = 0; i < 50; i++) {
            assertEquals(i == 7 ? Set.of(Duvida.TINTA) : Set.of(), encostada.falas().get(i).duvidas(), "fala " + i);
        }

        List<TextoLido> quebra = new ArrayList<>(Collections.nCopies(50, comDesenho("Oh crap", 9)));
        quebra.set(7, comDesenho("Oh crapl", 8));
        ConferenteDeTexto.Conferencia quebrada = conferir(INGLES, quebra);
        assertEquals(ConferenciaDeTinta.DESLIGADA, quebrada.tinta());
        assertEquals(Set.of(), quebrada.falas().getFirst().duvidas());
        assertEquals("Oh crapl", quebrada.falas().get(7).texto(), "sem conta confiavel nao ha prova");
    }

    @Test
    @DisplayName("sai uma fala por leitura, na ordem, com no máximo três idas ao dicionário")
    void ordemEConsultas() throws InterruptedException {
        List<TextoLido> lidos = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            lidos.add(comDesenho(i % 3 == 0 ? "" : i == 100 ? "Oh crapl" : "lt's fallo", i == 100 ? 8 : 9));
        }
        ConferenteDeTexto.Conferencia conferencia = conferir(INGLES, lidos);
        List<TextoConferido> falas = conferencia.falas();
        assertEquals(300, falas.size());
        for (int i = 0; i < 300; i++) {
            assertSame(lidos.get(i), falas.get(i).lido());
        }
        assertTrue(consultas.size() <= 3, consultas.size() + " consultas");
        List<String> perguntadas = consultas.stream().flatMap(Collection::stream).toList();
        assertEquals(new HashSet<>(perguntadas).size(), perguntadas.size(), "perguntou a mesma palavra duas vezes");
        assertTrue(!perguntadas.contains("faIlo"), "I maiusculo no meio nao e hipotese, e negar custa caro");
        assertEquals(ConferenciaDeTinta.NOS_DOIS_SENTIDOS, conferencia.tinta(), "fala nao lida nao entra na conta");
    }

    @Test
    @DisplayName("sem dicionário ou sem a obra, não sai conferência nenhuma")
    void falhaFechada() {
        ConferenteDeTexto semDicionario = new ConferenteDeTexto(palavras -> {
            throw new DicionarioIndisponivelException("fora do ar");
        }, id -> Set.of());
        assertThrows(DicionarioIndisponivelException.class,
            () -> semDicionario.conferir(List.of(semDesenho("Oh")), "obra"));
        ConferenteDeTexto semObra = new ConferenteDeTexto(palavras -> Set.copyOf(palavras), id -> {
            throw new IllegalArgumentException(id);
        });
        assertEquals("obra", assertThrows(IllegalArgumentException.class,
            () -> semObra.conferir(List.of(semDesenho("Oh")), "obra")).getMessage());
    }

    private TextoConferido uma(String texto) throws InterruptedException {
        return uma(semDesenho(texto));
    }

    private TextoConferido uma(TextoLido lido) throws InterruptedException {
        return conferir(INGLES, List.of(lido)).falas().getFirst();
    }

    private TextoConferido comTinta(String texto, int pecas) throws InterruptedException {
        return uma(comDesenho(texto, pecas));
    }

    private ConferenteDeTexto.Conferencia conferir(Set<String> ingles, List<TextoLido> lidos) throws InterruptedException {
        consultas.clear();
        return conferente(ingles).conferir(lidos, "obra");
    }

    private ConferenteDeTexto conferente(Set<String> ingles) {
        return new ConferenteDeTexto(palavras -> {
            consultas.add(palavras);
            Set<String> conhecidas = new HashSet<>(palavras);
            conhecidas.retainAll(ingles);
            return conhecidas;
        }, id -> lore);
    }

    private static Set<String> ingles(String mais) {
        Set<String> palavras = new HashSet<>(INGLES);
        palavras.add(mais);
        return palavras;
    }

    /** Leitura de imagem que não dá para contar, para olhar só o texto. */
    private static TextoLido semDesenho(String texto) {
        return new TextoLido(
            new ImagemLegenda(0, 1, 0, 0, 1920, 1080, null, ProblemaImagem.PALETA_AUSENTE), texto, false);
    }

    /** A mesma imagem lida duas vezes, em tamanhos diferentes. */
    private static TextoLido relida(String primeira, String segunda) {
        return new TextoLido(semDesenho("").imagem(), primeira, false, List.of(), segunda);
    }

    private static TextoLido comFolgas(String texto, double... folgas) {
        return new TextoLido(semDesenho("").imagem(), texto, false, Arrays.stream(folgas).boxed().toList());
    }

    private static TextoLido comDesenho(String texto, int pecas) {
        return new TextoLido(imagem(pecas), texto, false);
    }

    /** Um risco de 6 pontos de altura para cada pedaço, com uma coluna branca no meio. */
    private static ImagemLegenda imagem(int pecas) {
        int largura = 2 * pecas + 1;
        byte[] pontos = new byte[largura * 6];
        for (int i = 0; i < pontos.length; i++) {
            pontos[i] = (byte) (i % largura % 2 == 1 ? 0 : 255);
        }
        return new ImagemLegenda(0, 1, 0, 0, 1920, 1080, new BitmapCinza(largura, 6, pontos), ProblemaImagem.NENHUM);
    }
}

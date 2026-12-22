package org.traducao.projeto.traducaoKaraoke.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: congela a regra que impede a letra de vários versos de perder o segundo
 * verso na volta do LLM (F5, 24/09/2026). Os textos são os do cache real do karaokê do Unicorn.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada regra é exercitada nos DOIS lados da fronteira — o defeito
 * e o legítimo que carrega o mesmo sinal superficial.
 */
class VersosDaLetraTest {

    private static final String N = "\\N";

    @Test
    @DisplayName("conta versos pelo \\N visivel, ignorando tags e quebra de borda")
    void contaVersos() {
        assertEquals(2, VersosDaLetra.contar("{\\fad(200,200)}We had paced back and forth all that time"
            + N + "You do never know that love I felt" + N));
        assertEquals(1, VersosDaLetra.contar("{\\fad(200,200)}Do you feel alone"));
        assertEquals(0, VersosDaLetra.contar(null));
    }

    @Test
    @DisplayName("duas linhas para dois versos viram os dois versos unidos por \\N — nenhum se perde")
    void duasLinhasParaDoisVersosSaoUnidas() {
        Optional<String> r = VersosDaLetra.unirResposta(
            List.of("Nós caminhamos de um lado para o outro durante todo aquele tempo.",
                "Você nunca sabe o amor que eu senti."), 2);
        assertEquals("Nós caminhamos de um lado para o outro durante todo aquele tempo." + N
            + "Você nunca sabe o amor que eu senti.", r.orElseThrow());
    }

    @Test
    @DisplayName("contra-caso: uma linha para dois versos (o modelo fundiu numa frase) e aceita como esta")
    void umaLinhaFundidaEhAceita() {
        assertEquals("Eu posso ser uma garota comum, enquanto estive bem ao seu lado.",
            VersosDaLetra.unirResposta(List.of("Eu posso ser uma garota comum, enquanto estive bem ao seu lado."), 2)
                .orElseThrow());
    }

    @Test
    @DisplayName("contagem que nao bate (2 linhas para 1 verso) e RECUSADA — nunca vira meia letra")
    void contagemQueNaoBateERecusada() {
        assertTrue(VersosDaLetra.unirResposta(List.of("Você se sente sozinho?", "Nota: traduzi livremente."), 1).isEmpty());
        assertTrue(VersosDaLetra.unirResposta(List.of("a", "b", "c"), 2).isEmpty());
        assertTrue(VersosDaLetra.unirResposta(List.of(), 1).isEmpty());
        assertTrue(VersosDaLetra.unirResposta(null, 1).isEmpty());
    }

    @Test
    @DisplayName("a barra solta (resto do \\N que o modelo nao terminou) sai; o texto fica")
    void barraSoltaSai() {
        assertEquals("Passei todo esse tempo andando para lá e para cá." + N + "Você nunca sabe o amor que eu senti.",
            VersosDaLetra.unirResposta(List.of("Passei todo esse tempo andando para lá e para cá. \\",
                "Você nunca sabe o amor que eu senti."), 2).orElseThrow());
        assertEquals("Deus, que julgamento!", VersosDaLetra.semBarraSolta("Deus, que julgamento! \\"));
        assertEquals("sem barra", VersosDaLetra.semBarraSolta("sem barra"));
    }

    @Test
    @DisplayName("cache truncado e suspeito; contra-caso: a fusao legitima dos mesmos versos nao e")
    void suspeitaDeVersoPerdidoNaFronteira() {
        String original = "{\\fad(200,200)}Have a little break" + N + "We’re running through the lights, out of breath";
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido(original, "{\\fad(200,200)}Faça uma pequena pausa"),
            "0,33 do tamanho do original: o segundo verso sumiu");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(original,
            "{\\fad(200,200)}Faça uma pequena pausa, estamos correndo pelas luzes, sem fôlego"),
            "contra-caso: os dois versos fundidos numa frase sao legitimos");
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido("God, what a judgement" + N + "Is my punishment",
            "Deus, que julgamento! \\"), "barra solta no fim e a marca do verso perdido");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido("God, what a judgement" + N + "Is my punishment",
            "Deus, que julgamento." + N + "Esta é minha punição?"), "traducao com \\N nunca e suspeita");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido("Do you feel alone", "Só?"),
            "letra de UM verso nunca e suspeita, por mais curta que seja a traducao");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra inteira que saiu enxuta em português não pode ser confundida com a
     * que perdeu um verso. No Break Blade, "Busco aqueles que tentam pisar neles." voltava ao modelo em
     * 4 filmes, e a mesma frase com "Eu" na frente não.
     * <p>INVARIANTES DO DOMÍNIO: as frases inteiras do cache real passam; as que perderam um verso,
     * com tamanho parecido, continuam suspeitas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz qual letra ficou do lado errado.
     */
    @Test
    @DisplayName("frase inteira e enxuta passa; contra-caso: a que perdeu um verso, quase do mesmo tamanho, nao")
    void fraseInteiraEnxutaNaoESuspeita() {
        String buscando = "{\\be1}I seek out the ones who" + N + "try to stomp on them";
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(buscando, "{\\be1}Busco aqueles que tentam pisar neles."),
            "0,84 do tamanho do original, com os dois versos dentro da frase");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(buscando, "{\\be1}Eu busco aqueles que tentam pisar neles."),
            "0,91: a mesma frase com o sujeito escrito");
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido(
            "We’re happier far than we’ve ever known" + N + "Maybe we’ll make it finally",
            "Estamos mais felizes do que já soubemos alguma vez."), "0,76: o segundo verso sumiu");
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido("Where is my fragment?" + N + "Lost in the moment",
            "Onde está o meu fragmento?"), "0,65: o segundo verso sumiu");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prende o corte no lugar em que ele foi medido.
     * <p>INVARIANTES DO DOMÍNIO: 79 de 100 letras é suspeita; 80 de 100 não é.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz de que lado do corte a conta errou.
     */
    @Test
    @DisplayName("o corte: logo abaixo de 80% e suspeita, em 80% ja passa")
    void corteDaSuspeita() {
        String original = "a".repeat(49) + N + "b".repeat(50);
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido(original, "c".repeat(79)), "79 de 100");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(original, "c".repeat(80)), "80 de 100");
    }

    private static final String PUNICAO = "God, what a judgement" + N + "Is my punishment";

    /**
     * PROPÓSITO DE NEGÓCIO: "Deus, que julgamento. / Esta é minha punição?" (Unicorn, episódios 13 a 21) mostrava
     * a barra na tela, no lugar da quebra que separa os dois versos.
     * <p>INVARIANTES DO DOMÍNIO: só a barra entre versos muda; cada tag continua no verso em que estava, e a
     * barra sem espaços, dentro de um verso, fica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a letra que saiu diferente.
     */
    @Test
    @DisplayName("barra entre os versos vira \\N, com as tags no lugar")
    void barraEntreOsVersosViraQuebra() {
        assertAll(
            () -> assertEquals("Deus, que julgamento." + N + "Esta é minha punição?", VersosDaLetra
                .comQuebraNoLugarDaBarra(PUNICAO, "Deus, que julgamento. / Esta é minha punição?")),
            () -> assertEquals("{\\an8}Que julgamento{\\i1}" + N + "{\\i0}Minha punição{\\r}", VersosDaLetra
                .comQuebraNoLugarDaBarra("{\\an8}" + PUNICAO, "{\\an8}Que julgamento{\\i1} / {\\i0}Minha punição{\\r}")),
            () -> assertEquals("{\\an8}Que julgamento{\\i1}" + N + "{\\i0}Minha punição", VersosDaLetra
                .comQuebraNoLugarDaBarra("{\\an8}" + PUNICAO, "{\\an8}Que julgamento {\\i1}/{\\i0} Minha punição")),
            () -> assertEquals("Que julgamento {nota / revisão}" + N + "Minha punição", VersosDaLetra
                .comQuebraNoLugarDaBarra(PUNICAO, "Que julgamento {nota / revisão} / Minha punição"), "a de dentro da tag fica"),
            () -> assertEquals("Um" + N + "Dois" + N + "Três", VersosDaLetra
                .comQuebraNoLugarDaBarra("One" + N + "Two" + N + "Three", "Um / Dois / Três")),
            () -> assertEquals("Meu irmão/irmã" + N + "Minha punição", VersosDaLetra
                .comQuebraNoLugarDaBarra(PUNICAO, "Meu irmão/irmã / Minha punição")),
            () -> assertEquals("Que julgamento" + N + "Minha punição", VersosDaLetra
                .comQuebraNoLugarDaBarra(PUNICAO, "Que julgamento / Minha punição \\"), "a barra solta do fim sai junto"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: barra também é texto de legenda. Só a que está no lugar da quebra pode mudar.
     * <p>INVARIANTES DO DOMÍNIO: cada par falha em uma condição só, e a tradução volta igual.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz qual dos casos foi mexido.
     */
    @Test
    @DisplayName("contra-casos: a barra que nao separa exatamente os versos do original fica")
    void barraQueNaoSeparaOsVersosFica() {
        String[][] casos = {
            {"original de um verso", "Neo Zeon Mobile Fortress Axis", "Fortaleza Móvel Neo Zeon / Axis"},
            {"original de um verso, com barra solta", "Do you feel alone", "Você se sente só? \\"},
            {"original que já traz barra", "Heaven / Hell" + N + "Is my punishment", "Céu e inferno / Minha punição"},
            {"original com barra sem espaços", "My brother/sister" + N + "Is my punishment", "Meu irmão / Minha punição"},
            {"barras a mais", PUNICAO, "Deus / Que julgamento / Minha punição"},
            {"barra a mais no começo", PUNICAO, " / Que julgamento / Minha punição"},
            {"barra repetida", PUNICAO, "Que julgamento /  / Minha punição"},
            {"barras a menos", "One" + N + "Two" + N + "Three", "Um e dois / Três"},
            {"barra sem espaços", PUNICAO, "Meu irmão/irmã"},
            {"barra com espaço de um lado só", PUNICAO, "Que julgamento /minha punição"},
            {"primeiro verso vazio", PUNICAO, " / Minha punição"},
            {"primeiro verso só com tag", PUNICAO, "{\\an8} / Minha punição"},
            {"segundo verso vazio", PUNICAO, "Que julgamento / "},
            {"tradução que já tem quebra", PUNICAO, "Que julgamento / Deus" + N + "Minha punição"},
            {"quebra ao lado da barra", PUNICAO, "Que julgamento / " + N + "Minha punição"},
            {"barra dentro de uma tag", PUNICAO, "Que julgamento, {nota / revisão}minha punição"},
            {"sem tradução", PUNICAO, null},
            {"sem original", null, "Que julgamento / Minha punição"}};
        assertAll(Stream.of(casos).map(caso ->
            () -> assertEquals(caso[2], VersosDaLetra.comQuebraNoLugarDaBarra(caso[1], caso[2]), caso[0])));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra consertada tem todos os versos, e não pode voltar ao modelo por ser curta.
     * <p>INVARIANTES DO DOMÍNIO: a mesma letra curta, sem a barra, continua suspeita.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz de que lado a conferência errou.
     */
    @Test
    @DisplayName("letra curta consertada deixa de ser suspeita; contra-caso: a curta sem barra continua")
    void letraConsertadaNaoESuspeita() {
        String comBarra = "Deus. / Punição?";
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido(PUNICAO, comBarra), "preparo: curta antes do conserto");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(PUNICAO,
            VersosDaLetra.comQuebraNoLugarDaBarra(PUNICAO, comBarra)));
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido(PUNICAO,
            VersosDaLetra.comQuebraNoLugarDaBarra(PUNICAO, "Deus, que julgamento.")), "falta mesmo um verso");
    }

    private static final String RIO = "The river I cross" + N + "Carries my old boat";

    /**
     * PROPÓSITO DE NEGÓCIO: a barra colada entre o fim de um verso e a maiúscula do seguinte também está no
     * lugar da quebra (Rhea, Gall Force, 22/12/2026). As frases daqui são inventadas.
     * <p>INVARIANTES DO DOMÍNIO: vira quebra a barra colada com minúscula ou pontuação antes e maiúscula depois;
     * fica a barra de palavra dupla ("irmão/irmã", "e/ou"), a de sigla ("TV/Rádio") e a de número ("1/2").
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz qual dos casos saiu do lado errado.
     */
    @Test
    @DisplayName("barra colada antes da maiuscula do verso seguinte vira \\N; contra-casos com o mesmo sinal ficam")
    void barraColadaEntreVersosViraQuebra() {
        assertAll(
            () -> assertEquals("O rio que atravesso" + N + "Leva meu barco velho",
                VersosDaLetra.comQuebraNoLugarDaBarra(RIO, "O rio que atravesso/Leva meu barco velho")),
            () -> assertEquals("O rio que atravesso," + N + "Leva meu barco velho",
                VersosDaLetra.comQuebraNoLugarDaBarra(RIO, "O rio que atravesso,/Leva meu barco velho"), "pontuação antes"),
            () -> assertEquals("{\\an8}O rio que atravesso{\\i1}" + N + "{\\i0}Leva meu barco velho",
                VersosDaLetra.comQuebraNoLugarDaBarra("{\\an8}" + RIO,
                    "{\\an8}O rio que atravesso{\\i1}/{\\i0}Leva meu barco velho"), "as tags ficam no verso delas"),
            () -> assertEquals("Que julgamento" + N + "Minha punição",
                VersosDaLetra.comQuebraNoLugarDaBarra(PUNICAO, "Que julgamento /Minha punição"), "espaço de um lado só"));
        String[][] casos = {
            {"palavra dupla", "Meu irmão/irmã leva o barco"},
            {"conjunção dupla", "O rio e/ou a chuva correm"},
            {"sigla antes da barra", "A TV/Rádio leva o barco"},
            {"número", "Metade 1/2 dos sonhos"},
            {"minúscula depois, com espaço de um lado", "O rio que atravesso /leva o barco"}};
        assertAll(Stream.of(casos).map(caso ->
            () -> assertEquals(caso[1], VersosDaLetra.comQuebraNoLugarDaBarra(RIO, caso[1]), caso[0])));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a quebra que não separa texto nenhum sai da tradução; sem isso a legenda ganhava uma
     * linha vazia debaixo da letra (Rhea, Gall Force, 22/12/2026: a letra terminava numa quebra sem nada depois).
     * <p>INVARIANTES DO DOMÍNIO: saem só a quebra sobrando e os espaços dela; versos com texto e tags ficam; o
     * original que já tem verso vazio, a tradução sem quebra e o nulo voltam como vieram.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz qual caso saiu diferente.
     */
    @Test
    @DisplayName("verso vazio que o original nao tem sai; contra-casos ficam como vieram")
    void versoVazioSai() {
        assertAll(
            () -> assertEquals("O rio que atravesso leva meu barco velho.",
                VersosDaLetra.semVersoVazio(RIO, "O rio que atravesso leva meu barco velho. " + N), "no fim"),
            () -> assertEquals("O rio que atravesso leva meu barco velho.",
                VersosDaLetra.semVersoVazio(RIO, N + " O rio que atravesso leva meu barco velho."), "no começo"),
            () -> assertEquals("{\\an8}O rio que atravesso leva o barco.{\\i0}",
                VersosDaLetra.semVersoVazio("{\\an8}" + RIO, "{\\an8}" + N + "O rio que atravesso leva o barco. "
                    + N + "{\\i0}"), "as tags do verso vazio ficam coladas ao texto"),
            () -> assertEquals("Um" + N + "Dois",
                VersosDaLetra.semVersoVazio("One" + N + "Two" + N + "Three", "Um" + N + N + "Dois"), "no meio"));
        String[][] casos = {
            {"tradução com os versos certos", RIO, "O rio que atravesso" + N + "Leva meu barco velho"},
            {"tradução sem quebra", RIO, "O rio que atravesso leva meu barco velho."},
            {"original que já tem verso vazio", "The river I cross" + N + N + "Carries", "O rio" + N + N + "Leva"},
            {"original sem quebra", "The river I cross", "O rio que atravesso " + N},
            {"sem tradução", RIO, null},
            {"sem original", null, "O rio " + N}};
        assertAll(Stream.of(casos).map(caso ->
            () -> assertEquals(caso[2], VersosDaLetra.semVersoVazio(caso[1], caso[2]), caso[0])));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra gravada com verso vazio não é reaproveitada calada; consertada e inteira,
     * deixa de ser suspeita, e consertada e curta continua.
     * <p>INVARIANTES DO DOMÍNIO: verso vazio a mais é suspeita mesmo com {@code \N} na tradução; a tradução com
     * {@code \N} entre versos com texto continua nunca sendo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: diz de que lado a conferência errou.
     */
    @Test
    @DisplayName("verso vazio e suspeita; consertada inteira nao e, consertada curta continua")
    void versoVazioNaSuspeita() {
        String inteira = "O rio que atravesso leva meu barco velho. " + N;
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido(RIO, inteira), "a quebra sobrando marca a letra");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(RIO, VersosDaLetra.semVersoVazio(RIO, inteira)));
        assertTrue(VersosDaLetra.suspeitaDeVersoPerdido(RIO, VersosDaLetra.semVersoVazio(RIO, "O rio. " + N)),
            "sem a quebra, falta mesmo um verso");
        assertFalse(VersosDaLetra.suspeitaDeVersoPerdido(RIO, "O rio que atravesso" + N + "Leva meu barco velho"));
    }
}

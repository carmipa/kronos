package org.traducao.projeto.novels.domain.traducao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.novels.domain.GeneroPessoa;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Termo;
import org.traducao.projeto.novels.domain.TipoTermo;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: quem não lê japonês confia neste avaliador. Ele precisa pegar o defeito e deixar passar a frase
 * certa que se parece com ele.
 *
 * <p>INVARIANTES DO DOMÍNIO: cada defeito tem ao lado um caso correto com o mesmo sinal. Toda frase é inventada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o teste mostra o motivo ou o alerta que veio.
 */
class AvaliadorDeTraducaoTest {

    private static final Termo LYRA = new Termo("ライラ", "Lyra", TipoTermo.PESSOA, GeneroPessoa.FEMININO);
    private static final Termo HARU = new Termo("はる", "Haru", TipoTermo.PESSOA, GeneroPessoa.NAO_INFORMADO);

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        雨が降っていた。 | Chovia.
        「どこへ行くの？」 | — Aonde você vai?
        「行くぞ」と彼は言った。 | — Vamos — disse ele.
        私は何も言わなかった。 | Fiquei em silêncio, sem dizer nada.
        明日は来ないかもしれない。 | Talvez falte amanhã.
        もう行くしかない。 | Agora só resta ir.
        早く行かなければならない。 | Preciso ir logo.
        「きれいじゃない？」 | — Bonito, hein?
        それは危ない。 | Isso é perigoso.
        時間が少ない。 | O tempo é curto.
        彼に違いない。 | Só pode ser ele.
        誰もいない。 | O lugar está deserto, sem ninguém.
        格納庫には入れない。 | Não tenho acesso ao hangar.
        命令は受けていない。 | Não recebi a ordem.
        三機の敵が来る。急げ。早く。 | Três inimigos se aproximam. Depressa. Rápido.
        「…………」 | — ...
        彼女は小さく頷くと、窓の外の海を見つめた。 | Ela fez que sim com a cabeça e olhou o mar pela janela.
        扉が開いた。風が入ってきた。灯りが消えた。 | A porta se abriu. O vento entrou. A luz se apagou.
        仕方がない。 | Paciência.
        信じられない！ | Inacreditável!
        『海は青くて風が強い』を買った。 | Comprou “Umi wa Aokute Kaze ga Tsuyoi”.
        歌の名は海は青くて風が強いだ。 | A canção se chama Umi wa Aokute Kaze ga Tsuyoi.
        「はい」。 | “Sim”.
        「行くぞ」「待て」と二人は言った。 | “Vamos”, “espere”, disseram os dois.
        """)
    void aceitaSemAlertaATraducaoCorreta(String original, String traducao) {
        Avaliacao avaliacao = avaliar(original, traducao);
        assertTrue(avaliacao.aceita(), () -> String.valueOf(avaliacao.motivo()));
        assertEquals(List.of(), avaliacao.alertas());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        雨が降っていた。 | '' | VAZIA
        雨が降っていた。 | 雨が降っていた！ | IGUAL_AO_ORIGINAL
        雨が降っていた。 | A 雨 caía. | SOBROU_JAPONES
        コーヒーを飲む。 | Bebo cafeー. | SOBROU_JAPONES
        港に船が来ました。 | Minato ni fune ga kimashita. | SOBROU_JAPONES
        彼女は振り返りましたが、誰も来ませんでした。 | Kanojo wa furikaerimáshita ga, dare mo kimasen deshita. | SOBROU_JAPONES
        風が止んだ。港に船が来ました。 | O vento parou. Minato ni fune ga kimashita. | SOBROU_JAPONES
        「港に船が来ました」 | “Minato ni fune ga kimashita” | SOBROU_JAPONES
        """)
    void recusaOQueNaoETraducao(String original, String traducao, MotivoDaPendencia motivo) {
        assertEquals(motivo, avaliar(original, traducao).motivo());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        どこへ行くの？ | Aonde você vai. | pergunta
        私は行かない。 | Eu vou. | negar
        彼女は長い廊下をゆっくりと歩き、窓の外の海を見つめた。 | Ela andou. | Curta
        「船だ」と彼女は思った。 | “É o navio, pensou ela.” | aspas
        扉が開いた。風が入ってきた。灯りが消えた。音が止んだ。 | A porta se abriu e entrou o vento da noite. | frases
        """)
    void avisaOQuePrecisaDeOlhar(String original, String traducao, String trecho) {
        Avaliacao avaliacao = avaliar(original, traducao);
        assertTrue(avaliacao.aceita());
        assertTrue(avaliacao.alertas().stream().anyMatch(alerta -> alerta.contains(trecho)),
            () -> avaliacao.alertas().toString());
    }

    @Test
    void avisaTraducaoCompridaDemais() {
        Avaliacao avaliacao = avaliar("彼女は小さく頷くと海を見つめた。", "Ela fez que sim e olhou o mar. ".repeat(5));
        assertEquals(List.of("Comprida demais para o original. Pode ter texto a mais."), avaliacao.alertas());
    }

    @Test
    void nomeDoGlossarioEObrigatorioMasSoHiraganaApenasAvisa() {
        assertEquals(MotivoDaPendencia.FALTOU_NOME, comTermos("ライラが来た。", "Laila chegou.", LYRA).motivo());
        assertTrue(comTermos("ライラが来た。", "Lyra chegou.", LYRA).aceita());
        Avaliacao primavera = comTermos("はるが来た。", "A primavera chegou.", HARU);
        assertTrue(primavera.aceita());
        assertEquals(1, primavera.alertas().size());
        assertEquals(List.of(), comTermos("はるが来た。", "Haru chegou.", HARU).alertas());
    }

    @Test
    void repeticaoDoParagrafoAnteriorERecusadaSoQuandoOOriginalNaoSeRepete() {
        String longo = "Ela fez que sim com a cabeça e olhou o mar pela janela.";
        assertEquals(MotivoDaPendencia.REPETIU_O_ANTERIOR,
            comAnterior("風が強く吹いて、木々が揺れていた夜だった。", longo, "彼女は頷いて海を見た。", longo).motivo());
        assertTrue(comAnterior("彼女は頷いて海を見た。", longo, "彼女は頷いて海を見た。", longo).aceita());
        assertTrue(comAnterior("はい。", "Sim.", "ああ。", "Sim.").aceita());
    }

    @Test
    void trechoCopiadoDeUmParagrafoAnteriorAvisaSoQuandoOOriginalNaoARepete() {
        String frase = "Ela ficou parada diante da porta fechada do farol.";
        List<AvaliadorDeTraducao.Anterior> antes = List.of(
            new AvaliadorDeTraducao.Anterior("雨だった。彼女は灯台の扉の前に立っていた。", "Chovia. " + frase),
            new AvaliadorDeTraducao.Anterior("風が吹いた。", "Ventou."));
        Avaliacao copiada = AvaliadorDeTraducao.avaliar(new AvaliadorDeTraducao.Exame(IdiomaDeOrigem.JAPONES, "船が港を出て、朝の海へ消えた。",
            frase + " O navio partiu.", List.of(), antes, Suspeita.NENHUMA));
        assertTrue(copiada.aceita());
        assertEquals(1, copiada.alertas().stream().filter(alerta -> alerta.contains("Repete")).count());
        assertEquals(1, AvaliadorDeTraducao.avaliar(new AvaliadorDeTraducao.Exame(IdiomaDeOrigem.JAPONES, "船が港を出て、朝の海へ消えた。",
            "O navio partiu, e ela, que ficou parada diante da porta fechada do farol, sumiu.", List.of(), antes,
            Suspeita.NENHUMA)).alertas().stream().filter(alerta -> alerta.contains("Repete")).count());
        assertEquals(List.of(), AvaliadorDeTraducao.avaliar(new AvaliadorDeTraducao.Exame(IdiomaDeOrigem.JAPONES, 
            "彼女は灯台の扉の前に立っていた。船が出た。", frase + " O navio partiu.", List.of(), antes, Suspeita.NENHUMA))
            .alertas());
    }

    @Test
    void narracaoEmVariosBlocosDeAspasAvisaEFalasSeguidasNao() {
        String aviso = "A narração ficou dentro das aspas da fala. Confira onde a fala termina.";
        assertEquals(List.of(aviso), avaliar("「船長だな」と、彼は思いました。船長は網を引いていました。",
            "“É o capitão, pensou ele.” “O capitão puxava a rede.”").alertas());
        assertEquals(List.of(), avaliar("「船長だな」と、彼は思いました。船長は網を引いていました。",
            "“É o capitão”, pensou ele. O capitão puxava a rede.").alertas());
        assertEquals(List.of(), avaliar("「船長だな」「網を引いています」", "“É o capitão.” “Ele puxa a rede.”").alertas());
    }

    @Test
    void suspeitaDoValidadorERelidaComOOriginal() {
        String conversa = "Não recebi nenhuma linha para traduzir.";
        assertEquals(MotivoDaPendencia.CONVERSA_DO_MODELO,
            comSuspeita("行け！", conversa, Suspeita.CONVERSA_DO_MODELO).motivo());
        Avaliacao tradutora = comSuspeita("訳す行は一つも受け取っていない。", conversa, Suspeita.CONVERSA_DO_MODELO);
        assertTrue(tradutora.aceita());
        assertFalse(tradutora.alertas().isEmpty());
        assertEquals(MotivoDaPendencia.OUTRO_IDIOMA,
            comSuspeita("行け！", "Let's go!", Suspeita.OUTRO_IDIOMA).motivo());
        Avaliacao hangar = comSuspeita("格納庫には入れない。", "Não tenho acesso ao hangar.", Suspeita.TALVEZ_CONVERSA);
        assertTrue(hangar.aceita());
        assertEquals(1, hangar.alertas().size());
        assertEquals(1, comSuspeita("行け！", "**Vai!**", Suspeita.ASTERISCO).alertas().size());
        assertEquals(List.of(), comSuspeita("行け＊", "Vai*", Suspeita.ASTERISCO).alertas());
    }

    private static Avaliacao avaliar(String original, String traducao) {
        return comTermos(original, traducao);
    }

    private static Avaliacao comTermos(String original, String traducao, Termo... termos) {
        return AvaliadorDeTraducao.avaliar(new AvaliadorDeTraducao.Exame(IdiomaDeOrigem.JAPONES, original, traducao, List.of(termos), List.of(),
            Suspeita.NENHUMA));
    }

    private static Avaliacao comAnterior(String original, String traducao, String antes, String traducaoAntes) {
        return AvaliadorDeTraducao.avaliar(new AvaliadorDeTraducao.Exame(IdiomaDeOrigem.JAPONES, original, traducao, List.of(),
            List.of(new AvaliadorDeTraducao.Anterior(antes, traducaoAntes)), Suspeita.NENHUMA));
    }

    private static Avaliacao comSuspeita(String original, String traducao, Suspeita suspeita) {
        return AvaliadorDeTraducao.avaliar(new AvaliadorDeTraducao.Exame(IdiomaDeOrigem.JAPONES, original, traducao, List.of(), List.of(),
            suspeita));
    }
}

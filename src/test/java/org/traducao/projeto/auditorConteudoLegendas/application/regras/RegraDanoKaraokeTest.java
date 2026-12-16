package org.traducao.projeto.auditorConteudoLegendas.application.regras;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.auditorConteudoLegendas.domain.AnomaliaConteudo;
import org.traducao.projeto.core.texto.dicionarioOrtografia.DicionarioDeIdiomas;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.LetraTraduzidaService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegraDanoKaraokeTest {

    @TempDir
    Path tempDir;

    private final DicionarioDeIdiomas dicionario = new DicionarioDeIdiomas();
    private final RegraDanoKaraoke regra = new RegraDanoKaraoke(new DetectorEfeitoKaraokeService(),
        new LetraTraduzidaService(new DetectorEfeitoKaraokeService(), dicionario));
    private final LeitorLegendaAss leitor = new LeitorLegendaAss();

    @Test
    void acusaCriticalQuandoRomajiProtegidoFoiAlterado() throws IOException {
        // Caso real do 86 T1: romaji em estilo "Opening" com tags leves virou
        // alucinação em PT — expansão de só 1.7x, que a checagem de tamanho
        // não pegaria; a régua tem de ser a proteção de romaji do detector.
        DocumentoLegenda original = doc("original.ass",
            "Dialogue: 2,0:22:10.14,0:22:10.27,Opening,,0,0,0,,{\\pos(1143,40)\\bord0\\blur0.5\\clip(0,70,1920,86.5)}fuminijirareru dake no hana");
        DocumentoLegenda traduzido = doc("traduzido.ass",
            "Dialogue: 2,0:22:10.14,0:22:10.27,Opening,,0,0,0,,{\\pos(1143,40)\\bord0\\blur0.5\\clip(0,70,1920,86.5)}A única flor que floresce para todos os mortos.");

        List<AnomaliaConteudo> anomalias = regra.auditar(original, traduzido);

        assertEquals(1, anomalias.size());
        assertEquals(AnomaliaConteudo.TipoSeveridade.CRITICAL, anomalias.get(0).severidade());
    }

    @Test
    void naoAcusaKaraokeInglesTraduzidoNormalmente() throws IOException {
        DocumentoLegenda original = doc("original2.ass",
            "Dialogue: 0,0:01:00.00,0:01:03.00,Opening,,0,0,0,,{\\k30}Fly {\\k20}me {\\k25}to {\\k25}the {\\k40}moon");
        DocumentoLegenda traduzido = doc("traduzido2.ass",
            "Dialogue: 0,0:01:00.00,0:01:03.00,Opening,,0,0,0,,{\\k30}Leve-me {\\k20}até {\\k25}a {\\k25}{\\k40}lua");

        List<AnomaliaConteudo> anomalias = regra.auditar(original, traduzido);

        assertTrue(anomalias.isEmpty());
    }

    @Test
    void avisaQuandoTagsDeKaraokeSomem() throws IOException {
        DocumentoLegenda original = doc("original3.ass",
            "Dialogue: 0,0:01:00.00,0:01:03.00,Opening,,0,0,0,,{\\k30}Fly {\\k20}me {\\k25}to {\\k25}the {\\k40}moon");
        DocumentoLegenda traduzido = doc("traduzido3.ass",
            "Dialogue: 0,0:01:00.00,0:01:03.00,Opening,,0,0,0,,Leve-me até a lua");

        List<AnomaliaConteudo> anomalias = regra.auditar(original, traduzido);

        assertEquals(1, anomalias.size());
        assertEquals(AnomaliaConteudo.TipoSeveridade.WARNING, anomalias.get(0).severidade());
    }

    // Auditoria de 08/10/2026, A9: a camada que o fansub declara inglesa é a que a 4.1 traduz de
    // propósito. "Take me home tonight" passa por romaji pelo conteúdo (take, me, home), e a regra
    // acusava CRITICAL — 110 linhas "Song ENG" do 86 no acervo.
    @Test
    void camadaDeclaradaInglesaTraduzidaNaoEDano() throws IOException {
        DocumentoLegenda original = doc("o-en.ass",
            "Dialogue: 0,0:01:00.00,0:01:03.00,ED - EN,,0,0,0,,Take me home tonight");
        DocumentoLegenda traduzido = doc("t-en.ass",
            "Dialogue: 0,0:01:00.00,0:01:03.00,ED - EN,,0,0,0,,Leve-me para casa esta noite");

        assertTrue(regra.auditar(original, traduzido).isEmpty());
    }

    // Fronteira: o MESMO estilo inglês, mas a linha tem escrita japonesa — o japonês vence o
    // nome do estilo, e mexer nele continua CRITICAL.
    @Test
    void escritaJaponesaEmEstiloInglesContinuaProtegida() throws IOException {
        DocumentoLegenda original = doc("o-jp.ass",
            "Dialogue: 0,0:01:00.00,0:01:03.00,ED - EN,,0,0,0,,君の名は");
        DocumentoLegenda traduzido = doc("t-jp.ass",
            "Dialogue: 0,0:01:00.00,0:01:03.00,ED - EN,,0,0,0,,Seu nome");

        List<AnomaliaConteudo> anomalias = regra.auditar(original, traduzido);

        assertEquals(1, anomalias.size());
        assertEquals(AnomaliaConteudo.TipoSeveridade.CRITICAL, anomalias.get(0).severidade());
    }

    // A camada inglesa sai da proteção, não da vigilância: alucinação continua acusada nela.
    @Test
    void camadaInglesaAindaAcusaExpansaoAnormal() throws IOException {
        DocumentoLegenda original = doc("o-exp.ass",
            "Dialogue: 0,0:01:00.00,0:01:03.00,Song ENG,,0,0,0,,Take me home tonight");
        DocumentoLegenda traduzido = doc("t-exp.ass",
            "Dialogue: 0,0:01:00.00,0:01:03.00,Song ENG,,0,0,0,,Leve-me para casa esta noite, meu amor, "
                + "porque a estrada é longa e o céu está escuro sobre todos nós");

        List<AnomaliaConteudo> anomalias = regra.auditar(original, traduzido);

        assertEquals(1, anomalias.size(), anomalias.toString());
        assertEquals(AnomaliaConteudo.TipoSeveridade.WARNING, anomalias.get(0).severidade());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: audita uma letra só e devolve o que a regra acusou.
     * <p>INVARIANTES DO DOMÍNIO: a original e a traduzida têm o mesmo estilo e o mesmo tempo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    private List<AnomaliaConteudo> auditada(String estilo, String original, String traduzida) throws IOException {
        String linha = "Dialogue: 0,0:01:00.00,0:01:03.00," + estilo + ",,0,0,0,,";
        return regra.auditar(doc("o.ass", linha + original), doc("t.ass", linha + traduzida));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a auditoria acusava como dano grave a letra que a Tradução de Karaokê (4.1)
     * acabara de traduzir, e mandava rodar a tela que a devolvia ao inglês.
     * <p>INVARIANTES DO DOMÍNIO: as duas formas em que a 4.1 grava a letra inglesa do estilo do japonês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução acusada reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("a letra em inglês que foi traduzida não é dano")
    @CsvSource(delimiter = '¦', textBlock = """
        original em cima, português embaixo¦You trembled before me¦You trembled before me\\NVocê tremeu diante de mim
        tradução mais longa que a original, embaixo dela¦Take me home¦Take me home\\NMe leve de volta para a casa
        só o português, no lugar da original¦Take me home¦Me leve para casa
        uma palavra só¦Dreamer...¦Sonhador...
        romaji em cima e inglês embaixo, em outra cor¦unmei sae nomikomare\\N{\\c&H00FF00&}We're sinking into a sea¦unmei sae nomikomare\\N{\\c&H00FF00&}Estamos afundando em um mar
        """)
    void letraInglesaTraduzidaNaoEDano(String caso, String original, String traduzida) throws IOException {
        assertEquals(List.of(), auditada("Song JP", original, traduzida), caso);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra japonesa estragada continua acusada, e o conselho diz o que a tela
     * indicada faz de verdade: devolve o japonês e não mexe na letra em inglês.
     * <p>INVARIANTES DO DOMÍNIO: palavra inglesa no meio do romaji não o torna inglês.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dano sem aviso, ou conselho que promete outra coisa, reprova.
     */
    @ParameterizedTest(name = "{0}")
    @DisplayName("a letra japonesa estragada continua dano grave")
    @CsvSource(delimiter = '¦', textBlock = """
        romaji¦kimi no koe¦Sua voz
        romaji com palavra inglesa no meio¦mugen no Energy yobisamasu¦Desperta a energia infinita
        kanji¦吾らの歌¦Nossa canção
        romaji de cima alterado, com o inglês traduzido embaixo¦kimi no koe\\N{\\c&H00FF00&}Take me home¦sua voz\\N{\\c&H00FF00&}Me leve para casa
        """)
    void letraJaponesaEstragadaEDano(String caso, String original, String traduzida) throws IOException {
        List<AnomaliaConteudo> anomalias = auditada("Song JP", original, traduzida);

        assertEquals(List.of(AnomaliaConteudo.TipoSeveridade.CRITICAL),
            anomalias.stream().map(AnomaliaConteudo::severidade).toList(), caso);
        assertTrue(anomalias.getFirst().sugestaoCorrecao().contains("a letra em inglês já traduzida fica como está"),
            anomalias.getFirst().sugestaoCorrecao());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem o dicionário a auditoria não sabe se a letra foi traduzida ou estragada, e
     * diz isso, em vez de acusar dano ou de calar.
     * <p>INVARIANTES DO DOMÍNIO: o kanji não depende do dicionário e continua acusado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dúvida que sai como dano, ou que não sai, reprova.
     */
    @Test
    @DisplayName("sem o dicionário, a letra em dúvida sai como não verificada")
    void semDicionarioALetraSaiComoNaoVerificada() throws IOException {
        dicionario.instalado = false;

        List<AnomaliaConteudo> duvida = auditada("Song JP", "You trembled before me", "Você tremeu diante de mim");

        assertEquals(1, duvida.size());
        assertEquals(AnomaliaConteudo.TipoSeveridade.WARNING, duvida.getFirst().severidade());
        assertTrue(duvida.getFirst().descricao().startsWith("NÃO VERIFICADO: "), duvida.getFirst().descricao());
        assertEquals(AnomaliaConteudo.TipoSeveridade.CRITICAL,
            auditada("Song JP", "吾らの歌", "Nossa canção").getFirst().severidade());
        assertEquals(AnomaliaConteudo.TipoSeveridade.WARNING, auditada("Song JP", "吾らの歌\\N{\\c&H00FF00&}Take me home",
            "吾らの歌\\N{\\c&H00FF00&}Me leve para casa").getFirst().severidade());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra traduzida sai do dano, não da vigilância: texto inventado pelo modelo
     * embaixo da original continua acusado, e o conselho aponta onde ele se conserta.
     * <p>INVARIANTES DO DOMÍNIO: a conta do tamanho olha só a tradução, sem a original de cima.
     * <p>COMPORTAMENTO EM CASO DE FALHA: invenção sem aviso reprova.
     */
    @Test
    @DisplayName("texto inventado embaixo da letra original continua acusado")
    void invencaoEmbaixoDaOriginalEAcusada() throws IOException {
        List<AnomaliaConteudo> anomalias = auditada("Song JP", "Take me home",
            "Take me home\\NMe leve para casa, meu amor, porque a estrada é longa");

        assertEquals(List.of(AnomaliaConteudo.TipoSeveridade.WARNING),
            anomalias.stream().map(AnomaliaConteudo::severidade).toList());
        assertTrue(anomalias.getFirst().sugestaoCorrecao().contains("cache da Tradução de Karaokê (4.1)"),
            anomalias.getFirst().sugestaoCorrecao());
    }

    private DocumentoLegenda doc(String nome, String linhaDialogo) throws IOException {
        Path arquivo = tempDir.resolve(nome);
        Files.writeString(arquivo, """
            [Script Info]
            Title: Teste

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            %s
            """.formatted(linhaDialogo));
        return leitor.ler(arquivo);
    }
}

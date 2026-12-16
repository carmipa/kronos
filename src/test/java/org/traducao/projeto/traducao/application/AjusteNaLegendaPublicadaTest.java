package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCaseCaracterizacaoTest.FakeLlmPort;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: quem abre a legenda num editor mexe em coisas diferentes: no tempo, no estilo, na posição, no
 * texto, ou só salva, e o editor reescreve as margens e acrescenta as linhas dele. Nada disso pode impedir que a fala
 * corrigida no cache chegue, nem fazer a correção de uma fala cair em outra.
 *
 * <p>INVARIANTES DO DOMÍNIO: tempo, estilo e posição de um lado, texto do outro, são decididos em separado; margem
 * {@code 0000} e margem {@code 0} são a mesma; linha que não é fala não atrapalha; correção de um trecho em que a
 * legenda em inglês mudou não é levada às cegas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida, texto velho ou correção na fala errada reprova.
 */
@DisplayName("ajuste na legenda publicada não segura a correção do texto")
class AjusteNaLegendaPublicadaTest {

    private static final String FINAL = "ep_PT-BR.ass";
    private static final String PARCIAL = "ep_PT-BR.parcial.ass";

    @TempDir
    Path raiz;
    private PublicacaoDeTeste obra;

    /**
     * PROPÓSITO DE NEGÓCIO: uma obra nova por teste.
     * <p>INVARIANTES DO DOMÍNIO: tudo na pasta temporária.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    @BeforeEach
    void montar() throws Exception {
        obra = new PublicacaoDeTeste(raiz);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve o ambiente como estava.
     * <p>INVARIANTES DO DOMÍNIO: a raiz operacional volta ao valor anterior.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @AfterEach
    void desmontar() {
        obra.close();
    }

    // ---- tempo, estilo e posição de um lado, texto do outro ----

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa acertou o tempo da fala no editor, e o texto dela foi corrigido no cache: a
     * legenda sai com os dois.
     * <p>INVARIANTES DO DOMÍNIO: a fala tem o texto do cache, então não entra na lista das mantidas; a tela diz que o
     * tempo é o da legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto velho ou tempo desfeito reprova.
     */
    @Test
    void tempoDaLegendaComTextoDoCache() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        obra.editar(FINAL, "0:00:01.00,0:00:02.00", "0:00:01.40,0:00:02.60");

        var resultado = obra.publicar(FINAL, obra.ass("Olá.", "Tudo bem?"));

        assertTrue(obra.texto(FINAL).contains("Dialogue: 0,0:00:01.40,0:00:02.60,Default,,0,0,0,,Olá."),
            obra.texto(FINAL));
        assertEquals(Set.of(), resultado.preservadasDoArquivo());
        assertTrue(obra.recados().getFirst().contains("; 1 dela(s) com tempo, estilo ou posição da legenda."),
            obra.recados()::toString);
        assertFalse(obra.recados().toString().contains("fala(s) mudada(s) na legenda e também no cache"), obra.recados()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo para o estilo trocado e para a fala escondida como comentário.
     * <p>INVARIANTES DO DOMÍNIO: o estilo e o tipo da linha são os da legenda; o texto é o do cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: escolha da pessoa desfeita, ou texto velho, reprova.
     */
    @Test
    void estiloETipoDaLinhaSaoDaLegenda() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Placa"));
        obra.editar(FINAL, "0:00:01.00,0:00:02.00,Default", "0:00:01.00,0:00:02.00,Topo");
        obra.editar(FINAL, "Dialogue: 0,0:00:05.00", "Comment: 0,0:00:05.00");

        obra.publicar(FINAL, obra.ass("Olá.", "Tudo bem?", "Placa de rua"));

        assertTrue(obra.texto(FINAL).contains("Dialogue: 0,0:00:01.00,0:00:02.00,Topo,,0,0,0,,Olá."), obra.texto(FINAL));
        assertTrue(obra.texto(FINAL).contains("Comment: 0,0:00:05.00,0:00:06.00,Default,,0,0,0,,Placa de rua"),
            obra.texto(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa atrasou a legenda inteira para casar com o vídeo dela. A correção do cache chega
     * e o atraso fica.
     * <p>INVARIANTES DO DOMÍNIO: vale para todas as falas, não só para a corrigida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: um tempo de volta ao antigo, ou texto velho, reprova.
     */
    @Test
    void legendaInteiraAtrasadaPelaPessoa() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até logo."));
        Files.writeString(obra.saida.resolve(FINAL), obra.texto(FINAL).replace(".00,", ".50,"));

        obra.publicar(FINAL, obra.ass("Oi.", "Tudo certo?", "Até logo."));

        assertEquals(List.of("Oi.", "Tudo certo?", "Até logo."), obra.falas(FINAL));
        assertEquals(3, obra.texto(FINAL).split("\\.50,0:00", -1).length - 1, obra.texto(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem nada novo no cache, o ajuste da pessoa fica como está, inclusive o só de tempo.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo não é regravado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo trocado ou cópia à toa reprova.
     */
    @Test
    void ajusteSemNadaNovoNoCacheNaoRegrava() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        obra.editar(FINAL, "0:00:01.00,0:00:02.00", "0:00:01.40,0:00:02.60");
        String antes = obra.texto(FINAL);

        var resultado = obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));

        assertNull(resultado.backup());
        assertEquals(antes, obra.texto(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: marcação trocada dentro da fala é texto: não dá para juntar com outra tradução, e fica a
     * da legenda, com aviso.
     * <p>INVARIANTES DO DOMÍNIO: conta como conflito.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marcação da pessoa perdida, ou silêncio, reprova.
     */
    @Test
    void marcacaoMudadaContinuaConflito() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        obra.editar(FINAL, ",Oi.", ",{\\an8}Oi.");

        var resultado = obra.publicar(FINAL, obra.ass("Olá.", "Tudo bem?"));

        assertEquals(List.of("{\\an8}Oi.", "Tudo bem?"), obra.falas(FINAL));
        assertEquals(Set.of(0), resultado.preservadasDoArquivo());
        assertTrue(obra.recados().getFirst().contains(": 1 fala(s) mudada(s) na legenda e também no cache"), obra.recados()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o valor do cache com um Enter de verdade vira {@code \N} na gravação. Comparado cru, ele
     * parecia mudado em toda execução, e a correção da pessoa na mesma fala virava conflito sem ser.
     * <p>INVARIANTES DO DOMÍNIO: o texto é comparado como fica gravado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: conflito falso reprova.
     */
    @Test
    void enterNoValorDoCacheNaoEMudanca() throws Exception {
        DocumentoLegenda gerada = obra.ass("Oi.", "Tudo bem?");
        var eventos = new ArrayList<>(gerada.eventos());
        eventos.set(0, eventos.getFirst().comTexto("Oi," + (char) 0x0A + "gente."));
        gerada = new DocumentoLegenda(gerada.cabecalho(), eventos, gerada.quebraDeLinha(), gerada.comBom());
        obra.publicar(FINAL, gerada);
        obra.editar(FINAL, "Oi,\\Ngente.", "Oi, pessoal.");

        obra.publicar(FINAL, gerada);

        assertEquals(List.of("Oi, pessoal.", "Tudo bem?"), obra.falas(FINAL));
        assertFalse(obra.recados().toString().contains("fala(s) mudada(s) na legenda e também no cache"), obra.recados()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no {@code .srt} o tempo da legenda e o texto do cache também saem juntos.
     * <p>INVARIANTES DO DOMÍNIO: a linha de tempo é a da legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto velho ou tempo desfeito reprova.
     */
    @Test
    void valeParaSrt() throws Exception {
        obra.publicar("ep_PT-BR.srt", obra.srt("Oi.", "Tudo bem?"));
        obra.editar("ep_PT-BR.srt", "00:00:01,000 --> 00:00:02,000", "00:00:01,400 --> 00:00:02,600");

        var resultado = obra.publicar("ep_PT-BR.srt", obra.srt("Olá.", "Tudo bem?"));

        assertEquals(1, resultado.lugarDe(1), "a fala do .srt é achada pelo número dela");
        assertTrue(obra.texto("ep_PT-BR.srt").contains("00:00:01,400 --> 00:00:02,600\nOlá."), obra.texto("ep_PT-BR.srt"));
    }

    // ---- o que o editor reescreve ao salvar ----

    /**
     * PROPÓSITO DE NEGÓCIO: o editor troca a margem {@code 0000} por {@code 0} em todas as linhas ao salvar. Com uma
     * fala corrigida à mão, as outras continuam recebendo o cache.
     * <p>INVARIANTES DO DOMÍNIO: só a fala corrigida conta como mudada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda inteira presa no texto velho reprova.
     */
    @Test
    void margemComZerosEAMesmaMargem() throws Exception {
        obra.publicar(FINAL, comZeros("Oi.", "Tudo bem?", "Até logo."));
        Files.writeString(obra.saida.resolve(FINAL), obra.texto(FINAL).replace(",0000,0000,0000,", ",0,0,0,"));
        obra.editar(FINAL, ",Até logo.", ",Até mais ver.");

        var resultado = obra.publicar(FINAL, comZeros("Oi.", "Tudo certo?", "Até logo."));

        assertEquals(List.of("Oi.", "Tudo certo?", "Até mais ver."), obra.falas(FINAL));
        assertEquals(Set.of(2), resultado.preservadasDoArquivo());
        assertEquals(List.of("[ MESCLA ] ep_PT-BR.ass: 1 fala(s) atualizada(s): 1 do cache ou dos corretores.",
            "[ MESCLA ] ep_PT-BR.ass: 1 fala(s) mudada(s) direto na legenda e mantida(s)."), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: salvar no editor sem mudar nada, e sem nada novo no cache, não é motivo para outra cópia.
     * <p>INVARIANTES DO DOMÍNIO: a margem fica escrita como está na legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo regravado reprova.
     */
    @Test
    void salvarNoEditorSemMudarNadaNaoRegrava() throws Exception {
        obra.publicar(FINAL, comZeros("Oi.", "Tudo bem?"));
        Files.writeString(obra.saida.resolve(FINAL), obra.texto(FINAL).replace(",0000,0000,0000,", ",0,0,0,"));

        var resultado = obra.publicar(FINAL, comZeros("Oi.", "Tudo bem?"));

        assertNull(resultado.backup());
        assertEquals(List.of(), obra.recados());
        assertTrue(obra.texto(FINAL).contains(",0,0,0,,Oi."), obra.texto(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: margem mudada de verdade é posição escolhida pela pessoa: fica.
     * <p>INVARIANTES DO DOMÍNIO: o texto do cache entra assim mesmo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: margem desfeita reprova.
     */
    @Test
    void margemMudadaDeVerdadeFica() throws Exception {
        obra.publicar(FINAL, comZeros("Oi.", "Tudo bem?"));
        obra.editar(FINAL, "0:00:02.00,Default,,0000,0000,0000,", "0:00:02.00,Default,,0000,0000,0040,");

        obra.publicar(FINAL, comZeros("Olá.", "Tudo bem?"));

        assertTrue(obra.texto(FINAL).contains("0:00:02.00,Default,,0000,0000,0040,,Olá."), obra.texto(FINAL));
        assertTrue(obra.recados().getFirst().contains("; 1 dela(s) com tempo, estilo ou posição da legenda."),
            obra.recados()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa escreveu uma anotação no meio da legenda. A correção dela fica, a do cache chega,
     * e a anotação continua lá.
     * <p>INVARIANTES DO DOMÍNIO: a fala mantida é informada pela posição que tem no cache, e a tabela de posições diz
     * onde cada fala está no arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mescla abandonada, anotação perdida ou posição errada reprova.
     */
    @Test
    void anotacaoNoMeioNaoDerrubaAMescla() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até logo."));
        String nota = "Comment: 0,0:00:00.00,0:00:00.00,Default,,0,0,0,,rever o tom desta cena";
        obra.editar(FINAL, PublicacaoDeTeste.linha(1, "Tudo bem?"),
            nota + "\n" + PublicacaoDeTeste.linha(1, "Está tudo bem?"));

        var resultado = obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?", "Até mais."));

        assertEquals(List.of("Oi.", "Está tudo bem?", "Até mais."), obra.falas(FINAL));
        assertTrue(obra.texto(FINAL).contains(nota), obra.texto(FINAL));
        assertEquals(Set.of(1), resultado.preservadasDoArquivo());
        assertEquals(List.of(), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o editor guarda dados dele no fim do arquivo e tira a linha vazia que havia lá.
     * <p>INVARIANTES DO DOMÍNIO: a seção do editor fica; as falas são comparadas do mesmo jeito.
     * <p>COMPORTAMENTO EM CASO DE FALHA: mescla abandonada ou seção perdida reprova.
     */
    @Test
    void secaoDoEditorELinhaVaziaNaoDerrubamAMescla() throws Exception {
        DocumentoLegenda comVazia = obra.lerAss(PublicacaoDeTeste.CABECALHO + PublicacaoDeTeste.linha(0, "Oi.") + "\n"
            + PublicacaoDeTeste.linha(1, "Tudo bem?") + "\n\n\n");
        obra.publicar(FINAL, comVazia);
        String secao = "\n[Aegisub Extradata]\nData: 1,l10n,e1\nData: 2,l10n,e2\n";
        Files.writeString(obra.saida.resolve(FINAL), obra.texto(FINAL).stripTrailing() + "\n" + secao);
        obra.editar(FINAL, ",Oi.", ",Olá.");

        obra.publicar(FINAL, obra.lerAss(PublicacaoDeTeste.CABECALHO + PublicacaoDeTeste.linha(0, "Oi.") + "\n"
            + PublicacaoDeTeste.linha(1, "Tudo certo?") + "\n\n\n"));

        assertEquals(List.of("Olá.", "Tudo certo?"), obra.falas(FINAL));
        assertTrue(obra.texto(FINAL).endsWith(secao), obra.texto(FINAL));
        assertEquals(List.of(), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala escondida como comentário continua escondida mesmo quando o editor também tirou a
     * linha vazia do fim.
     * <p>INVARIANTES DO DOMÍNIO: comentário e fala são contados juntos antes de se contar só as falas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala de volta à tela, ou mescla abandonada, reprova.
     */
    @Test
    void falaEscondidaELinhaVaziaAMenos() throws Exception {
        DocumentoLegenda comVazia = obra.lerAss(obra.ass("Oi.", "Tudo bem?").cabecalho()
            + PublicacaoDeTeste.linha(0, "Oi.") + "\n" + PublicacaoDeTeste.linha(1, "Tudo bem?") + "\n\n\n");
        obra.publicar(FINAL, comVazia);
        Files.writeString(obra.saida.resolve(FINAL), obra.texto(FINAL).stripTrailing() + "\n");
        obra.editar(FINAL, "Dialogue: 0,0:00:01.00", "Comment: 0,0:00:01.00");

        obra.publicar(FINAL, comVazia);

        assertEquals(List.of("Tudo bem?"), obra.falas(FINAL));
        assertEquals(List.of(), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma anotação a mais e a linha vazia do fim a menos dão o mesmo total de linhas, com todas
     * as falas fora do lugar. A mescla tem de casar fala com fala.
     * <p>INVARIANTES DO DOMÍNIO: a anotação fica, a correção fica e a do cache chega.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto velho, conflito falso ou anotação perdida reprova.
     */
    @Test
    void anotacaoAMaisELinhaVaziaAMenos() throws Exception {
        String falas = PublicacaoDeTeste.linha(0, "Oi.") + "\n" + PublicacaoDeTeste.linha(1, "Tudo bem?") + "\n"
            + PublicacaoDeTeste.linha(2, "Até logo.") + "\n\n";
        obra.publicar(FINAL, obra.lerAss(PublicacaoDeTeste.CABECALHO + falas));
        String nota = "Comment: 0,0:00:00.00,0:00:00.00,Default,,0,0,0,,rever daqui em diante";
        Files.writeString(obra.saida.resolve(FINAL), obra.texto(FINAL).stripTrailing() + "\n");
        obra.editar(FINAL, PublicacaoDeTeste.linha(0, "Oi."), nota + "\n" + PublicacaoDeTeste.linha(0, "Olá."));

        obra.publicar(FINAL, obra.lerAss(PublicacaoDeTeste.CABECALHO + falas.replace("Até logo.", "Até mais.")));

        assertEquals(List.of("Olá.", "Tudo bem?", "Até mais."), obra.falas(FINAL));
        assertTrue(obra.texto(FINAL).contains(nota), obra.texto(FINAL));
        assertFalse(obra.recados().toString().contains("fala(s) mudada(s) na legenda e também no cache"), obra.recados()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a anotação no começo, toda fala fica uma linha abaixo do lugar que tem no cache, e a
     * conferência do arquivo gravado procura cada uma onde ela está.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma divergência acusada, e a fala corrigida no cache chega.
     * <p>COMPORTAMENTO EM CASO DE FALHA: alarme falso ou correção perdida reprova, com a tela.
     */
    @Test
    void conferenciaAchaAFalaDepoisDaAnotacao() throws Exception {
        Path entrada = Files.createDirectories(raiz.resolve("AnimeTeste").resolve("legendas_originais"))
            .resolve("ep.ass");
        Files.writeString(entrada, PublicacaoDeTeste.CABECALHO
            + PublicacaoDeTeste.linha(0, "Captain Bright is here") + "\n"
            + PublicacaoDeTeste.linha(1, "Hello there") + "\n"
            + PublicacaoDeTeste.linha(2, "Good night everyone") + "\n");
        obra.traduzir(entrada, FakeLlmPort.comResposta("Captain", "O capitão Bright chegou"));
        obra.editar(FINAL, "Dialogue: 0,0:00:01.00",
            "Comment: 0,0:00:00.00,0:00:00.00,Default,,0,0,0,,revisado até aqui\nDialogue: 0,0:00:01.00");
        Path cache = raiz.resolve("cache").resolve("AnimeTeste").resolve("ep.cache.json");
        Files.writeString(cache, Files.readString(cache).replace("O capitão Bright chegou", "O capitão Bright veio"));

        obra.traduzir(entrada, new FakeLlmPort());

        assertEquals("O capitão Bright veio", obra.falas(FINAL).getFirst());
        assertTrue(obra.texto(FINAL).contains("revisado até aqui"), obra.texto(FINAL));
        String conferencia = obra.tela.stream().filter(l -> l.contains("[ CONFERENCIA ]")).findFirst().orElseThrow();
        assertTrue(conferencia.contains("nenhuma divergencia"), conferencia);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda em inglês ganhou um comentário, e ninguém mexeu na estrutura da publicada: sai
     * a estrutura nova, com a correção da pessoa no lugar.
     * <p>INVARIANTES DO DOMÍNIO: quem mudou as linhas que não são fala é quem manda nelas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: comentário novo perdido, ou mescla abandonada, reprova.
     */
    @Test
    void comentarioNovoNaLegendaEmInglesChega() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        obra.editar(FINAL, ",Tudo bem?", ",Está tudo bem?");
        String nota = "Comment: 0,0:00:00.00,0:00:00.00,Default,,0,0,0,,revisado por outra pessoa";

        obra.publicar(FINAL, obra.lerAss(PublicacaoDeTeste.CABECALHO + nota + "\n"
            + PublicacaoDeTeste.linha(0, "Oi.") + "\n" + PublicacaoDeTeste.linha(1, "Tudo bem?") + "\n"));

        assertEquals(List.of("Oi.", "Está tudo bem?"), obra.falas(FINAL));
        assertTrue(obra.texto(FINAL).contains(nota), obra.texto(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fala incluída ou apagada tira as outras do lugar: continua a troca com cópia e aviso.
     * <p>INVARIANTES DO DOMÍNIO: a legenda sai como o programa gerou, e a da pessoa está na cópia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção na fala errada ou falta de cópia reprova.
     */
    @Test
    void falaIncluidaContinuaTrocandoComCopia() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Tudo bem?"));
        obra.editar(FINAL, ",Oi.", ",Olá.\n" + PublicacaoDeTeste.linha(7, "Fala incluída."));

        var resultado = obra.publicar(FINAL, obra.ass("Oi.", "Tudo certo?"));

        assertEquals(List.of("Oi.", "Tudo certo?"), obra.falas(FINAL));
        assertTrue(Files.readString(resultado.backup()).contains("Fala incluída."));
        assertEquals(1, obra.avisos.size());
    }

    // ---- a legenda em inglês mudou ----

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda em inglês foi trocada por outra versão, com uma fala a mais no começo e uma a
     * menos no fim: o total é o mesmo, mas cada fala está em outro lugar. A correção da pessoa não pode cair na fala
     * errada.
     * <p>INVARIANTES DO DOMÍNIO: nada é levado no trecho; a tela diz quantas e aponta a cópia, e o aviso vai também
     * para os do episódio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção na fala errada, ou silêncio, reprova.
     */
    @Test
    void trechoDeslocadoNaoRecebeACorrecaoDeOutraFala() throws Exception {
        obra.publicar(FINAL, obra.ass("Um.", "Dois.", "Três.", "Quatro.", "Cinco."));
        obra.editar(FINAL, ",Três.", ",Três, corrigido à mão.");

        var resultado = obra.publicar(FINAL, obra.ass("Um.", "Entrou.", "Dois.", "Três.", "Quatro."));

        // Os tempos desta legenda andam com a posição; para o trecho deslocado é preciso que o tempo mude junto.
        assertEquals(List.of("Um.", "Entrou.", "Três, corrigido à mão.", "Três.", "Quatro."), obra.falas(FINAL),
            "com o mesmo tempo, é a mesma fala com outro texto: conflito, como sempre foi");

        obra.publicar("outro_PT-BR.ass", comTempos(0, "Um.", "Dois.", "Três.", "Quatro.", "Cinco."));
        obra.editar("outro_PT-BR.ass", ",Três.", ",Três, corrigido à mão.");
        resultado = obra.publicar("outro_PT-BR.ass", comTempos(100, "Um.", "Entrou.", "Dois.", "Três.", "Quatro."));

        assertEquals(List.of("Um.", "Entrou.", "Dois.", "Três.", "Quatro."), obra.falas("outro_PT-BR.ass"));
        assertEquals(Set.of(), resultado.preservadasDoArquivo());
        String aviso = "outro_PT-BR.ass: 1 fala(s) mudada(s) direto na legenda não foram levadas, porque a legenda em "
            + "inglês mudou nesse trecho. Elas estão na cópia: " + resultado.backup();
        assertTrue(obra.recados().contains("[ ATENÇÃO ] " + aviso), obra.recados()::toString);
        assertEquals(List.of(aviso), obra.avisos);
        assertTrue(Files.readString(resultado.backup()).contains(",Três, corrigido à mão."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda em inglês foi só sincronizada de novo, com as mesmas falas: nenhuma correção se
     * perde, e o tempo novo vale.
     * <p>INVARIANTES DO DOMÍNIO: 40 falas, 13 corrigidas, 13 mantidas; nenhum aviso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma correção a menos, ou tempo velho, reprova.
     */
    @Test
    void reajusteDeTempoDaInglesaInteiraNaoDerrubaCorrecao() throws Exception {
        String[] falas = new String[40];
        for (int i = 0; i < falas.length; i++) {
            falas[i] = "Fala número " + i + ".";
        }
        obra.publicar(FINAL, comTempos(0, falas));
        List<String> esperadas = new ArrayList<>(List.of(falas));
        for (int i = 1; i < falas.length; i += 3) {
            esperadas.set(i, "Corrigida " + i + ".");
            obra.editar(FINAL, "," + falas[i], "," + esperadas.get(i));
        }

        var resultado = obra.publicar(FINAL, comTempos(37, falas));

        assertEquals(esperadas, obra.falas(FINAL));
        assertEquals(13, resultado.preservadasDoArquivo().size());
        assertEquals(List.of("[ MESCLA ] ep_PT-BR.ass: 27 fala(s) atualizada(s): 27 da legenda de entrada.",
            "[ MESCLA ] ep_PT-BR.ass: 13 fala(s) mudada(s) direto na legenda e mantida(s)."), obra.recados());
        assertEquals(List.of(), obra.avisos);
        assertEquals(comTempos(37, falas).eventos().stream().map(e -> e.prefixo()).toList(),
            obra.lerAss(obra.texto(FINAL)).eventos().stream().map(e -> e.prefixo()).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a pessoa pode mudar numa linha sem mexer no tempo nem no texto dela.
     * <p>INVARIANTES DO DOMÍNIO: cada caso troca um campo só da fala "Dois.".
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    static Stream<Arguments> mudancasQueNaoSaoDeTempo() {
        return Stream.of(
            Arguments.of("estilo", ",Default,,0,0,0,,Dois.", ",Alto,,0,0,0,,Dois."),
            Arguments.of("nome", ",Default,,0,0,0,,Dois.", ",Default,Rei,0,0,0,,Dois."),
            Arguments.of("margem de baixo", ",Default,,0,0,0,,Dois.", ",Default,,0,0,40,,Dois."),
            Arguments.of("efeito", ",Default,,0,0,0,,Dois.", ",Default,,0,0,0,fx,Dois."),
            Arguments.of("camada", "Dialogue: 0,0:00:03.00", "Dialogue: 5,0:00:03.00"),
            Arguments.of("escondida", "Dialogue: 0,0:00:03.00", "Comment: 0,0:00:03.00"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa mudou só o estilo, a margem ou outro campo da fala, e depois a inglesa foi
     * sincronizada de novo. A linha fica com a mudança dela e com o tempo novo, junto das outras.
     * <p>INVARIANTES DO DOMÍNIO: cada campo é de quem o mudou; nenhuma linha fica com o tempo velho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha fora de sincronia, ou mudança da pessoa desfeita, reprova.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("mudancasQueNaoSaoDeTempo")
    void campoMudadoNaLegendaFicaComOTempoNovoDaInglesa(String campo, String de, String para) throws Exception {
        obra.publicar(FINAL, comTempos(0, "Um.", "Dois.", "Três."));
        obra.editar(FINAL, de, para);
        String esperada = obra.texto(FINAL).lines().filter(linha -> linha.endsWith(",Dois.")).findFirst().orElseThrow()
            .replace("0:00:03.00,0:00:05.00", "0:00:03.37,0:00:05.37");

        obra.publicar(FINAL, comTempos(37, "Um.", "Dois.", "Três."));

        assertEquals(List.of("0:00:00.37,0:00:02.37", "0:00:03.37,0:00:05.37", "0:00:06.37,0:00:08.37"), tempos(),
            obra.texto(FINAL));
        assertTrue(obra.texto(FINAL).lines().anyMatch(esperada::equals), esperada + "\n" + obra.texto(FINAL));
        assertEquals(List.of("[ MESCLA ] ep_PT-BR.ass: 3 fala(s) atualizada(s): 3 da legenda de entrada; 1 dela(s) com "
            + "tempo, estilo ou posição da legenda."), obra.recados());
        assertEquals(List.of(), obra.avisos);

        obra.publicar(FINAL, comTempos(37, "Um.", "Dois.", "Três."));
        assertTrue(obra.tela.getLast().contains("conteúdo idêntico"), obra.tela::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa acertou o tempo da fala, e a inglesa também foi sincronizada de novo: vale o
     * tempo da pessoa, inteiro.
     * <p>INVARIANTES DO DOMÍNIO: o começo e o fim andam juntos. O começo de um com o fim do outro poderia dar uma fala
     * curta demais, ou que acaba antes de começar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo da inglesa, ou misturado, reprova.
     */
    @Test
    void tempoMudadoNosDoisLadosFicaODaLegendaInteiro() throws Exception {
        obra.publicar(FINAL, comTempos(0, "Um.", "Dois.", "Três."));
        obra.editar(FINAL, "0:00:03.00,0:00:05.00,Default", "0:00:03.10,0:00:05.00,Alto");
        obra.editar(FINAL, "0:00:06.00,0:00:08.00", "0:00:06.00,0:00:07.50");

        obra.publicar(FINAL, comTempos(37, "Um.", "Dois.", "Três."));

        assertEquals(List.of("0:00:00.37,0:00:02.37", "0:00:03.10,0:00:05.00", "0:00:06.00,0:00:07.50"), tempos());
        assertTrue(obra.texto(FINAL).contains("0:00:05.00,Alto,,0,0,0,,Dois."), obra.texto(FINAL));
        assertEquals(List.of("[ MESCLA ] ep_PT-BR.ass: 1 fala(s) atualizada(s): 1 da legenda de entrada.",
            "[ MESCLA ] ep_PT-BR.ass: 2 fala(s) com o tempo, o estilo ou a posição da legenda."), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha montada com campos dos dois lados diz o mesmo tipo e o mesmo estilo que estão
     * escritos nela.
     * <p>INVARIANTES DO DOMÍNIO: a legenda montada é igual à relida do disco, e os dois lados contribuem em cada caso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tipo ou estilo diferente do escrito reprova.
     */
    @Test
    void tipoEEstiloDaLinhaMontadaSaoOsEscritosNela() throws Exception {
        var base = obra.lerAss(PublicacaoDeTeste.CABECALHO + PublicacaoDeTeste.linha(0, "Um.") + "\n"
            + PublicacaoDeTeste.linha(1, "Dois.") + "\n" + PublicacaoDeTeste.linha(2, "Três.") + "\n");
        var legenda = obra.lerAss(PublicacaoDeTeste.CABECALHO
            + PublicacaoDeTeste.linha(0, "Um.").replace("Dialogue:", "Comment:") + "\n"
            + PublicacaoDeTeste.linha(1, "Dois.").replace("Default", "Alto") + "\n"
            + PublicacaoDeTeste.linha(2, "Três.").replace("0:00:05.00", "0:00:05.10") + "\n");
        var gerada = obra.lerAss(PublicacaoDeTeste.CABECALHO
            + PublicacaoDeTeste.linha(0, "Um.").replace("Default", "Baixo") + "\n"
            + PublicacaoDeTeste.linha(1, "Dois.").replace("Dialogue:", "Comment:") + "\n"
            + PublicacaoDeTeste.linha(2, "Três.").replace("Dialogue:", "Comment:").replace("Default", "Baixo") + "\n");

        var montada = MesclaDeTresVias.mesclar(legenda, base, Map.of(), gerada).orElseThrow().documento();

        new EscritorLegendaAss().escrever(obra.saida.resolve("montada.ass"), montada);
        assertEquals(obra.lerAss(obra.texto("montada.ass")).eventos(), montada.eventos());
        assertEquals(List.of("Comment/Baixo", "Comment/Alto", "Comment/Baixo"),
            montada.eventos().stream().map(linha -> linha.tipoLinha() + "/" + linha.estilo()).toList());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um programa regravou a legenda com uma coluna a menos. Os campos já não são os mesmos, e a
     * linha fica inteira como está nela, com o texto novo do cache.
     * <p>INVARIANTES DO DOMÍNIO: campo de uma coluna nunca vai parar em outra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha com campos misturados reprova.
     */
    @Test
    void legendaComOutrasColunasFicaComALinhaDela() throws Exception {
        obra.publicar(FINAL, comTempos(0, "Um.", "Dois."));
        obra.editar(FINAL, "Style, Name,", "Style,");
        obra.editar(FINAL, "Default,,0,0,0,,", "Alto,0,0,0,,");

        obra.publicar(FINAL, comTempos(37, "Um.", "Dois, do cache."));

        assertTrue(obra.texto(FINAL).contains("0,0:00:00.00,0:00:02.00,Alto,0,0,0,,Um."), obra.texto(FINAL));
        assertTrue(obra.texto(FINAL).contains("0,0:00:03.00,0:00:05.00,Alto,0,0,0,,Dois, do cache."),
            obra.texto(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a inglesa sincronizada de novo, a fala corrigida pela pessoa é a mesma de antes, ainda
     * que o cache tenha mudado a vizinha.
     * <p>INVARIANTES DO DOMÍNIO: texto gerado igual ao da base prova que a fala não saiu do lugar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção descartada reprova.
     */
    @Test
    void vizinhaMudadaNoCacheNaoDerrubaACorrecao() throws Exception {
        obra.publicar(FINAL, comTempos(0, "Um.", "Dois.", "Três."));
        obra.editar(FINAL, ",Dois.", ",Dois, corrigido à mão.");

        obra.publicar(FINAL, comTempos(37, "Um, do cache.", "Dois.", "Três, do cache."));

        assertEquals(List.of("Um, do cache.", "Dois, corrigido à mão.", "Três, do cache."), obra.falas(FINAL));
        assertEquals(List.of(), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: entrou uma fala e saiu outra logo adiante: só o pedaço entre as duas saiu do lugar, e a
     * correção das pontas dele também não pode ser levada.
     * <p>INVARIANTES DO DOMÍNIO: basta uma das vizinhas ter mudado, a de cima ou a de baixo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção na fala errada reprova.
     */
    @Test
    void pontasDoTrechoDeslocadoTambemFicamDeFora() throws Exception {
        obra.publicar(FINAL, comTempos(0, "Um.", "Dois.", "Três.", "Quatro.", "Cinco."));
        obra.editar(FINAL, ",Dois.", ",Dois, corrigido à mão.");
        obra.editar(FINAL, ",Três.", ",Três, corrigido à mão.");
        obra.editar(FINAL, ",Cinco.", ",Cinco, corrigido à mão.");

        var resultado = obra.publicar(FINAL, comTempos(100, "Um.", "Entrou.", "Dois.", "Quatro.", "Cinco."));

        assertEquals(List.of("Um.", "Entrou.", "Dois.", "Quatro.", "Cinco, corrigido à mão."), obra.falas(FINAL));
        assertEquals(Set.of(4), resultado.preservadasDoArquivo());
        assertTrue(obra.avisos.getFirst().startsWith("ep_PT-BR.ass: 2 fala(s) mudada(s) direto na legenda não foram"),
            obra.avisos::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: com a inglesa sincronizada de novo e a mesma fala mudada pela pessoa e pelo cache, é o
     * conflito de sempre: as vizinhas mostram que a fala não saiu do lugar.
     * <p>INVARIANTES DO DOMÍNIO: fica a da pessoa, com aviso de conflito e sem aviso de trecho mudado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção descartada reprova.
     */
    @Test
    void reajusteDeTempoComConflitoMantemADaPessoa() throws Exception {
        obra.publicar(FINAL, comTempos(0, "Um.", "Dois.", "Três.", "Quatro."));
        obra.editar(FINAL, ",Dois.", ",Dois, corrigido à mão.");
        obra.editar(FINAL, ",Quatro.", ",Quatro, corrigido à mão.");

        obra.publicar(FINAL, comTempos(37, "Um.", "Dois, do cache.", "Três.", "Quatro, do cache."));

        assertEquals(List.of("Um.", "Dois, corrigido à mão.", "Três.", "Quatro, corrigido à mão."), obra.falas(FINAL));
        assertEquals(List.of(), obra.avisos);
        assertTrue(obra.recados().toString().contains(": 2 fala(s) mudada(s) na legenda e também no cache"), obra.recados()::toString);
    }

    // ---- a parcial segue a mesma regra ----

    /**
     * PROPÓSITO DE NEGÓCIO: o tempo acertado na parcial vale na final, com a tradução nova da fala que faltava.
     * <p>INVARIANTES DO DOMÍNIO: a anotação escrita na parcial não impede nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo desfeito, inglês na final ou aviso de que nada veio reprova.
     */
    @Test
    void tempoAcertadoNaParcialValeNaFinal() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));
        obra.editar(PARCIAL, "0:00:03.00,0:00:04.00", "0:00:03.40,0:00:04.60");
        obra.editar(PARCIAL, PublicacaoDeTeste.linha(0, "Oi."), PublicacaoDeTeste.linha(0, "Olá.")
            + "\nComment: 0,0:00:00.00,0:00:00.00,Default,,0,0,0,,falta a próxima");

        var resultado = obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));

        assertEquals(List.of("Olá.", "Fique comigo."), obra.falas(FINAL));
        assertTrue(obra.texto(FINAL).contains("0:00:03.40,0:00:04.60"), obra.texto(FINAL));
        assertEquals(Set.of(0), resultado.preservadasDoArquivo());
        assertEquals(List.of(), obra.avisos);
        assertTrue(obra.recados().getFirst().contains("2 fala(s) mudada(s) direto em ep_PT-BR.parcial.ass vieram"),
            obra.recados()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção da parcial que não pôde ser levada continua na parcial, e a tela diz onde.
     * <p>INVARIANTES DO DOMÍNIO: não há cópia nenhuma para apontar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: silêncio, ou correção na fala errada, reprova.
     */
    @Test
    void trechoDeslocadoNaParcialAvisa() throws Exception {
        obra.publicar(PARCIAL, comTempos(0, "Um.", "Dois.", "Três.", "Stay with me."));
        obra.editar(PARCIAL, ",Dois.", ",Dois, corrigido à mão.");

        obra.publicar(FINAL, comTempos(100, "Entrou.", "Um.", "Dois.", "Três."));

        assertEquals(List.of("Entrou.", "Um.", "Dois.", "Três."), obra.falas(FINAL));
        String aviso = "ep_PT-BR.ass: 1 fala(s) mudada(s) direto na parcial não foram levadas, porque a legenda em "
            + "inglês mudou nesse trecho. Elas continuam só nela: " + obra.saida.resolve(PARCIAL);
        assertEquals(List.of("[ ATENÇÃO ] " + aviso), obra.recados());
        assertEquals(List.of(aviso), obra.avisos);

        obra.refazer(FINAL, comTempos(100, "Entrou.", "Um.", "Dois.", "Três."));
        assertEquals(List.of(), obra.recados(), "a final já saiu depois da parcial");
        Files.delete(obra.saida.resolve(FINAL));
        obra.refazer(FINAL, comTempos(100, "Entrou.", "Um.", "Dois.", "Três."));
        assertTrue(obra.recados().getFirst().contains("refeita do zero, a pedido. 1 fala(s) mudada(s) direto na parcial"),
            obra.recados()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda gerada a partir de um inglês que escreve a margem com quatro zeros.
     * <p>INVARIANTES DO DOMÍNIO: só a margem muda em relação a {@link PublicacaoDeTeste#ass}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private DocumentoLegenda comZeros(String... falas) throws IOException {
        StringBuilder sb = new StringBuilder(PublicacaoDeTeste.CABECALHO);
        for (int i = 0; i < falas.length; i++) {
            sb.append(PublicacaoDeTeste.linha(i, falas[i]).replace(",0,0,0,", ",0000,0000,0000,")).append('\n');
        }
        return obra.lerAss(sb.toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o começo e o fim de cada linha da legenda final, na ordem.
     * <p>INVARIANTES DO DOMÍNIO: conta também a fala escondida como comentário.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ausente propaga o erro de disco.
     */
    private List<String> tempos() throws IOException {
        return obra.texto(FINAL).lines().filter(linha -> linha.matches("(Dialogue|Comment): .*"))
            .map(linha -> linha.split(",")).map(campos -> campos[1] + "," + campos[2]).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda gerada com todos os tempos adiantados em tantos centésimos.
     * <p>INVARIANTES DO DOMÍNIO: as falas começam de três em três segundos, mais o deslocamento.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private DocumentoLegenda comTempos(int centesimos, String... falas) throws IOException {
        StringBuilder sb = new StringBuilder(PublicacaoDeTeste.CABECALHO);
        for (int i = 0; i < falas.length; i++) {
            int t = 300 * i + centesimos;
            sb.append(String.format("Dialogue: 0,0:%02d:%02d.%02d,0:%02d:%02d.%02d,Default,,0,0,0,,%s%n",
                t / 6000, t / 100 % 60, t % 100, (t + 200) / 6000, (t + 200) / 100 % 60, (t + 200) % 100, falas[i]));
        }
        return obra.lerAss(sb.toString());
    }
}

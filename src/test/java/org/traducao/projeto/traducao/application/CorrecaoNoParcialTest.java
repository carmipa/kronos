package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCaseCaracterizacaoTest.FakeLlmPort;
import org.traducao.projeto.traducao.domain.StatusArquivoTraducao;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: enquanto falta fala, a legenda sai com {@code .parcial} no nome, e é nela que a pessoa
 * corrige. Quando a última pendência se resolve, a legenda final sai em outro arquivo: a correção tem de ir junto.
 *
 * <p>INVARIANTES DO DOMÍNIO: fala mudada na parcial chega à final; fala que ninguém mudou recebe a tradução nova; a
 * parcial nunca é alterada; quando não dá para saber o que mudou nela, nada é trazido e a tela avisa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida, fala velha na final ou silêncio reprova, com o texto publicado.
 */
@DisplayName("a correção feita na legenda parcial chega à final")
class CorrecaoNoParcialTest {

    private static final String PARCIAL = "ep_PT-BR.parcial.ass";
    private static final String FINAL = "ep_PT-BR.ass";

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

    /**
     * PROPÓSITO DE NEGÓCIO: a correção vai para a primeira versão final, e a fala que estava em inglês, sem ninguém
     * mexer, sai com a tradução nova.
     * <p>INVARIANTES DO DOMÍNIO: só a fala mudada é informada como mantida; a parcial fica como estava; o registro
     * guarda o que o programa gerou, para a correção continuar valendo na vez seguinte.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção ausente ou inglês na final reprova.
     */
    @Test
    void correcaoVaiEPendenteIntocadaRecebeATraducao() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me.", "Até logo."));
        obra.editar(PARCIAL, ",Oi.", ",Olá, corrigido à mão.");
        byte[] parcial = Files.readAllBytes(obra.saida.resolve(PARCIAL));

        var resultado = obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo.", "Até logo."));

        assertEquals(List.of("Olá, corrigido à mão.", "Fique comigo.", "Até logo."), obra.falas(FINAL));
        assertEquals(Set.of(0), resultado.preservadasDoArquivo());
        assertNull(resultado.backup(), "não havia legenda final para copiar");
        assertEquals(List.of("[ MESCLA ] ep_PT-BR.ass: primeira versão final. 1 fala(s) mudada(s) direto em "
            + "ep_PT-BR.parcial.ass vieram para ela."), obra.recados());
        assertArrayEquals(parcial, Files.readAllBytes(obra.saida.resolve(PARCIAL)), "a parcial não é alterada");

        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo.", "Até mais."));
        assertEquals(List.of("Olá, corrigido à mão.", "Fique comigo.", "Até mais."), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: parcial que ninguém mexeu não deixa rastro: a final é a que sairia sem ela.
     * <p>INVARIANTES DO DOMÍNIO: igual byte a byte, e nenhum recado na tela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: byte diferente ou linha a mais reprova.
     */
    @Test
    void parcialIntocadaNaoMudaNadaNemFala() throws Exception {
        DocumentoLegenda gerada = obra.ass("Oi.", "Fique comigo.");
        obra.publicar("outro_PT-BR.ass", gerada);
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));

        var resultado = obra.publicar(FINAL, gerada);

        assertEquals(obra.texto("outro_PT-BR.ass"), obra.texto(FINAL));
        assertEquals(List.of(), obra.recados());
        assertEquals(List.of(), obra.avisos);
        assertEquals(Set.of(), resultado.preservadasDoArquivo());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa traduziu à mão a fala que o modelo não dava conta, e depois o modelo também a
     * traduziu: fica a da pessoa, e a tela mostra as duas.
     * <p>INVARIANTES DO DOMÍNIO: a fala entra na lista das mantidas, para a conferência não acusá-la.
     * <p>COMPORTAMENTO EM CASO DE FALHA: tradução da pessoa trocada, ou troca sem dizer, reprova.
     */
    @Test
    void pendenteTraduzidaAMaoEMantida() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));
        obra.editar(PARCIAL, "Stay with me.", "Não me deixe.");

        var resultado = obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));

        assertEquals(List.of("Oi.", "Não me deixe."), obra.falas(FINAL));
        assertEquals(Set.of(1), resultado.preservadasDoArquivo());
        String recado = obra.recados().getFirst();
        assertTrue(recado.contains("Em 1 delas o cache tem outro texto, e ficou o da parcial. Ex.: na parcial: "
            + "\"Não me deixe.\" | no cache: \"Fique comigo.\""), recado);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção que também foi levada ao cache é uma só: não há o que anunciar.
     * <p>INVARIANTES DO DOMÍNIO: a final sai igual à gerada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: recado ou fala mantida reprova.
     */
    @Test
    void correcaoQueTambemEstaNoCacheNaoEAnunciada() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));
        obra.editar(PARCIAL, ",Oi.", ",Olá.");

        var resultado = obra.publicar(FINAL, obra.ass("Olá.", "Fique comigo."));

        assertEquals(List.of("Olá.", "Fique comigo."), obra.falas(FINAL));
        assertEquals(List.of(), obra.recados());
        assertEquals(Set.of(), resultado.preservadasDoArquivo());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fonte trocada na parcial vale para a final.
     * <p>INVARIANTES DO DOMÍNIO: a tela diz que o cabeçalho veio, mesmo sem fala mudada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cabeçalho antigo ou silêncio reprova.
     */
    @Test
    void cabecalhoMudadoNaParcialTambemVem() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));
        obra.editar(PARCIAL, "Style: Default,Arial,48", "Style: Default,Verdana,52");

        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));

        assertTrue(obra.texto(FINAL).contains("Style: Default,Verdana,52"), obra.texto(FINAL));
        assertEquals(List.of("Oi.", "Fique comigo."), obra.falas(FINAL));
        assertEquals(List.of("[ MESCLA ] ep_PT-BR.ass: primeira versão final. O cabeçalho mudado em "
            + "ep_PT-BR.parcial.ass (estilos ou fonte) veio para ela."), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem o registro do que o programa gravou na parcial, não dá para saber o que a pessoa
     * mudou. Nada é trazido, e a tela diz onde olhar.
     * <p>INVARIANTES DO DOMÍNIO: o aviso traz o caminho inteiro e vai também para os avisos do episódio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala trazida às cegas, ou silêncio, reprova.
     */
    @Test
    void parcialSemRegistroAvisaENaoTrazNada() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));
        obra.editar(PARCIAL, ",Oi.", ",Olá, corrigido à mão.");
        Files.delete(obra.registro(PARCIAL));

        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));

        conferirAvisoDeQueNadaVeio("falta o registro do que o programa tinha gravado nela");
        assertEquals(List.of("Oi.", "Fique comigo."), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a parcial que não abre também pode ter correção.
     * <p>INVARIANTES DO DOMÍNIO: a publicação segue, e a causa sai numa linha só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: publicação interrompida ou silêncio reprova.
     */
    @Test
    void parcialIlegivelAvisaEPublica() throws Exception {
        obra.close();
        obra = new PublicacaoDeTeste(raiz, new LeitorLegendaAss() {
            @Override
            public DocumentoLegenda ler(Path arquivo) {
                throw new ArquivoLegendaException("disco ocupado" + (char) 0x0A + "[FAIL] forjado");
            }
        });
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));

        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));

        conferirAvisoDeQueNadaVeio("não consegui ler (disco ocupado\\" + "u000A[FAIL] forjado)");
        assertEquals(List.of("Oi.", "Fique comigo."), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fala incluída na parcial tira as linhas do lugar: melhor não trazer nada e avisar.
     * <p>INVARIANTES DO DOMÍNIO: a final sai como o programa gerou.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção no lugar errado ou silêncio reprova.
     */
    @Test
    void parcialComFalaAMaisAvisaENaoTrazNada() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));
        obra.editar(PARCIAL, ",Oi.", ",Olá.\n" + PublicacaoDeTeste.linha(7, "Fala incluída."));

        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));

        conferirAvisoDeQueNadaVeio("o número de falas mudou desde que ela foi gravada");
        assertEquals(List.of("Oi.", "Fique comigo."), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quem manda refazer tudo não quer a correção antiga de volta, mas precisa saber que ela
     * existe.
     * <p>INVARIANTES DO DOMÍNIO: nada é trazido; a tela conta as falas e diz em que arquivo ficaram.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção trazida ou silêncio reprova.
     */
    @Test
    void refazerTudoNaoTrazMasContaOQueFicouNaParcial() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me.", "Até logo."));
        obra.editar(PARCIAL, ",Oi.", ",Olá, corrigido à mão.");
        obra.editar(PARCIAL, "Stay with me.", "Não me deixe.");

        var resultado = obra.refazer(FINAL, obra.ass("Oi.", "Fique comigo.", "Até logo."));

        assertEquals(List.of("Oi.", "Fique comigo.", "Até logo."), obra.falas(FINAL));
        assertEquals(Set.of(), resultado.preservadasDoArquivo());
        assertEquals(List.of("[ MESCLA ] ep_PT-BR.ass: refeita do zero, a pedido. 2 fala(s) mudada(s) direto na "
            + "parcial não vieram e continuam só nela: " + obra.saida.resolve(PARCIAL)), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: refazer tudo com a parcial intocada não tem o que contar.
     * <p>INVARIANTES DO DOMÍNIO: nenhum recado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: recado a mais reprova.
     */
    @Test
    void refazerTudoComParcialIntocadaNaoFalaNada() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));

        obra.refazer(FINAL, obra.ass("Oi.", "Fique comigo."));

        assertEquals(List.of(), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: depois que a final saiu, a parcial é coisa velha: a correção dela já foi trazida uma vez
     * e não pode desfazer o que veio depois.
     * <p>INVARIANTES DO DOMÍNIO: vale a ordem das publicações registradas, e não a data dos arquivos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto velho de volta, ou a parcial citada, reprova.
     */
    @Test
    void parcialMaisVelhaQueAFinalNaoEConsultada() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));
        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));
        obra.editar(PARCIAL, ",Oi.", ",Olá, texto velho.");
        obra.datarRegistro(PARCIAL, 1_000);
        obra.datarRegistro(FINAL, 2_000);

        obra.publicar(FINAL, obra.ass("Oi.", "Fique aqui."));

        assertEquals(List.of("Oi.", "Fique aqui."), obra.falas(FINAL));
        assertFalse(obra.recados().toString().contains(".parcial"), obra.recados()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a obra já tinha final, a lore mudou, sobrou pendência e a última versão saiu como parcial.
     * O que a pessoa corrige nela também vai para a final, junto do que ela já tinha corrigido lá.
     * <p>INVARIANTES DO DOMÍNIO: as duas correções ficam, e as duas são informadas como mantidas; a final anterior
     * vai para a cópia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer das duas perdida reprova.
     */
    @Test
    void parcialPublicadaDepoisDaFinalTambemVem() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo.", "Até logo."));
        obra.editar(FINAL, ",Até logo.", ",Até mais ver.");
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me.", "Até logo."));
        obra.editar(PARCIAL, ",Oi.", ",Olá, corrigido à mão.");
        obra.datarRegistro(FINAL, 1_000);
        obra.datarRegistro(PARCIAL, 2_000);

        var resultado = obra.publicar(FINAL, obra.ass("Oi.", "Fique aqui.", "Até logo."));

        assertEquals(List.of("Olá, corrigido à mão.", "Fique aqui.", "Até mais ver."), obra.falas(FINAL));
        assertEquals(Set.of(0, 2), resultado.preservadasDoArquivo());
        assertTrue(Files.exists(resultado.backup()));
        assertTrue(obra.recados().contains("[ MESCLA ] ep_PT-BR.ass: a última versão publicada tinha sido a parcial. "
            + "1 fala(s) mudada(s) direto em ep_PT-BR.parcial.ass vieram para ela."), obra.recados()::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma fala mudada na final e, depois, na parcial: fica a da final, como em todo
     * conflito. A tela diz que o outro texto é o da parcial, que não veio, e onde ele está.
     * <p>INVARIANTES DO DOMÍNIO: o texto da parcial nunca é mostrado como se fosse do cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção da final trocada, a da parcial contada como trazida, ou o silêncio
     * sobre ela, reprova.
     */
    @Test
    void falaMudadaNasDuasFicaADaFinal() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo.", "Até logo."));
        obra.editar(FINAL, ",Oi.", ",Olá da final.");
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me.", "Até logo."));
        obra.editar(PARCIAL, ",Oi.", ",Olá da parcial.");
        obra.editar(PARCIAL, ",Até logo.", ",Até mais ver.");
        obra.datarRegistro(FINAL, 1_000);
        obra.datarRegistro(PARCIAL, 2_000);

        var resultado = obra.publicar(FINAL, obra.ass("Oi, gente.", "Fique comigo.", "Até logo."));

        assertEquals(List.of("Olá da final.", "Fique comigo.", "Até mais ver."), obra.falas(FINAL));
        assertEquals(Set.of(0, 2), resultado.preservadasDoArquivo());
        assertEquals(List.of("[ MESCLA ] ep_PT-BR.ass: a última versão publicada tinha sido a parcial. 1 fala(s) mudada(s) "
            + "direto em ep_PT-BR.parcial.ass vieram para ela. 1 fala(s) tinham outra mudança na final, e ficou a da"
            + " final; a da parcial continua só em " + obra.saida.resolve(PARCIAL)
            + ". Ex.: na final: \"Olá da final.\" | na parcial: \"Olá da parcial.\"."), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma fala em conflito na parcial e na final. O texto antigo guardado é o que a final tinha,
     * porque é a legenda final que a próxima execução compara.
     * <p>INVARIANTES DO DOMÍNIO: uma linha só para a fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o texto antigo da parcial, ou as duas linhas, reprova.
     */
    @Test
    void noConflitoDasDuasFicaOTextoAntigoDaFinal() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));
        obra.editar(FINAL, ",Oi.", ",Olá da final.");
        obra.publicar(PARCIAL, obra.ass("Oi, gente.", "Stay with me."));
        obra.editar(PARCIAL, ",Oi, gente.", ",Olá da parcial.");
        obra.datarRegistro(FINAL, 1_000);
        obra.datarRegistro(PARCIAL, 2_000);

        obra.publicar(FINAL, obra.ass("Oi, pessoal.", "Fique comigo."));

        assertEquals(List.of("0\tOi."),
            Files.readAllLines(obra.registro(FINAL).resolveSibling(FINAL + ".conflitos")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as duas legendas têm o tempo da mesma fala acertado de jeitos diferentes, e mais nada: fica
     * o da final, e a tela conta, mesmo sem nada ter vindo da parcial.
     * <p>INVARIANTES DO DOMÍNIO: sem texto diferente não há exemplo. A fala mudada só na final, com outro texto do
     * cache, continua sendo conflito com o cache.
     * <p>COMPORTAMENTO EM CASO DE FALHA: silêncio, ou conflito atribuído à parcial, reprova.
     */
    @Test
    void tempoMudadoNasDuasFicaODaFinalEATelaConta() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo.", "Até logo."));
        obra.editar(FINAL, "0:00:01.00,0:00:02.00", "0:00:01.10,0:00:02.00");
        obra.editar(FINAL, ",Até logo.", ",Até a próxima.");
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me.", "Até logo."));
        obra.editar(PARCIAL, "0:00:01.00,0:00:02.00", "0:00:01.20,0:00:02.00");
        obra.datarRegistro(FINAL, 1_000);
        obra.datarRegistro(PARCIAL, 2_000);

        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo.", "Até mais."));

        assertTrue(obra.texto(FINAL).contains("0:00:01.10,0:00:02.00"), obra.texto(FINAL));
        assertEquals("[ MESCLA ] ep_PT-BR.ass: 1 fala(s) mudada(s) na legenda e também no cache. Ficou o texto da legenda, e "
            + "este aviso volta até os dois ficarem iguais:", obra.recados().getFirst());
        assertEquals("[ MESCLA ] ep_PT-BR.ass, 0:00:05.00: legenda: \"Até a próxima.\" | cache: \"Até mais.\"",
            obra.recados().get(1));
        assertEquals("[ MESCLA ] ep_PT-BR.ass: a última versão publicada tinha sido a parcial. 1 fala(s) tinham outra "
            + "mudança na final, e ficou a da final; a da parcial continua só em " + obra.saida.resolve(PARCIAL) + ".",
            obra.recados().getLast());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem o registro da parcial, quem diz se ela interessa é a data do arquivo: salva depois da
     * última final, pode ter correção e a tela avisa; mais velha que a final, não incomoda.
     * <p>INVARIANTES DO DOMÍNIO: nos dois casos nada é trazido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso a menos ou a mais reprova.
     */
    @Test
    void semRegistroValeADataDoArquivo() throws Exception {
        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));
        Files.writeString(obra.saida.resolve(PARCIAL), obra.texto(FINAL).replace(",Oi.", ",Olá."));
        obra.datarRegistro(FINAL, 2_000);
        Files.setLastModifiedTime(obra.saida.resolve(PARCIAL), FileTime.fromMillis(1_000_000));
        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));
        assertEquals(List.of(), obra.recados(), "a parcial é mais velha que a final");

        obra.datarRegistro(FINAL, 2_000);
        Files.setLastModifiedTime(obra.saida.resolve(PARCIAL), FileTime.fromMillis(3_000_000));
        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));
        conferirAvisoDeQueNadaVeio("falta o registro do que o programa tinha gravado nela");
        assertEquals(List.of("Oi.", "Fique comigo."), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a parcial publicada por uma versão antiga do programa tem o registro só pelo nome do
     * arquivo, e a correção dela também vem.
     * <p>INVARIANTES DO DOMÍNIO: o registro antigo é lido, não apagado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida reprova.
     */
    @Test
    void registroAntigoPorNomeTambemServe() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));
        Path antigo = obra.cache.getParent().resolve(".publicado").resolve(PARCIAL);
        Files.move(obra.registro(PARCIAL), antigo);
        obra.editar(PARCIAL, ",Oi.", ",Olá, corrigido à mão.");

        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));

        assertEquals(List.of("Olá, corrigido à mão.", "Fique comigo."), obra.falas(FINAL));
        assertTrue(Files.exists(antigo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o programa caiu depois de gravar a final e antes do registro dela. Na vez seguinte a
     * correção da parcial tem de vir de novo, e não se perder na troca.
     * <p>INVARIANTES DO DOMÍNIO: final sem registro não conta como publicada depois da parcial.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida reprova.
     */
    @Test
    void quedaAntesDoRegistroDaFinalNaoPerdeACorrecao() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me."));
        obra.editar(PARCIAL, ",Oi.", ",Olá, corrigido à mão.");
        obra.publicar(FINAL, obra.ass("Oi.", "Fique comigo."));
        Files.delete(obra.registro(FINAL));
        obra.datarRegistro(PARCIAL, 1_000);

        obra.publicar(FINAL, obra.ass("Oi.", "Fique aqui."));

        assertEquals(List.of("Olá, corrigido à mão.", "Fique aqui."), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: publicar outra parcial não é publicar a final: segue a mescla de sempre.
     * <p>INVARIANTES DO DOMÍNIO: a correção fica na própria parcial.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida reprova.
     */
    @Test
    void parcialSobreParcialContinuaComoEra() throws Exception {
        obra.publicar(PARCIAL, obra.ass("Oi.", "Stay with me.", "Wait."));
        obra.editar(PARCIAL, ",Oi.", ",Olá, corrigido à mão.");

        obra.publicar(PARCIAL, obra.ass("Oi.", "Fique comigo.", "Wait."));

        assertEquals(List.of("Olá, corrigido à mão.", "Fique comigo.", "Wait."), obra.falas(PARCIAL));
        assertFalse(Files.exists(obra.saida.resolve(FINAL)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no {@code .srt} a regra é a mesma.
     * <p>INVARIANTES DO DOMÍNIO: a correção vem e a pendente intocada recebe a tradução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida reprova.
     */
    @Test
    void valeParaSrt() throws Exception {
        obra.publicar("ep_PT-BR.parcial.srt", obra.srt("Oi.", "Stay with me."));
        obra.editar("ep_PT-BR.parcial.srt", "Oi.", "Olá, corrigido à mão.");

        obra.publicar("ep_PT-BR.srt", obra.srt("Oi.", "Fique comigo."));

        assertEquals(List.of("Olá, corrigido à mão.", "Fique comigo."), obra.falas("ep_PT-BR.srt"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a história inteira, do episódio com pendência até a final, com o modelo de mentira.
     * <p>INVARIANTES DO DOMÍNIO: a conferência do arquivo gravado não acusa a fala trazida da parcial, e conta que ela
     * foi mantida; a pendente intocada sai traduzida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida ou divergência falsa reprova, com a tela.
     */
    @Test
    void episodioInteiroDaPendenciaAteAFinal() throws Exception {
        Path entrada = Files.createDirectories(raiz.resolve("AnimeTeste").resolve("legendas_originais"))
            .resolve("ep.ass");
        Files.writeString(entrada, PublicacaoDeTeste.CABECALHO
            + PublicacaoDeTeste.linha(0, "Captain Bright is here") + "\n"
            + PublicacaoDeTeste.linha(1, "KEEPME please sir") + "\n", StandardCharsets.UTF_8);
        var comPendencia = obra.traduzir(entrada, FakeLlmPort.comResposta("Captain", "O capitão Bright chegou"));
        assertEquals(StatusArquivoTraducao.PARCIAL, comPendencia.status());
        obra.editar(PARCIAL, "O capitão Bright chegou", "O capitão Bright acaba de chegar");

        var concluido = obra.traduzir(entrada, FakeLlmPort.comResposta("KEEPME", "fique comigo, por favor"));

        assertEquals(StatusArquivoTraducao.CONCLUIDO, concluido.status());
        assertEquals(List.of("O capitão Bright acaba de chegar", "fique comigo, por favor"), obra.falas(FINAL));
        String conferencia = obra.tela.stream().filter(l -> l.contains("[ CONFERENCIA ]")).findFirst().orElseThrow();
        assertTrue(conferencia.contains("nenhuma divergencia"), conferencia);
        assertTrue(conferencia.contains("1 mantida(s) da correção feita no arquivo"), conferencia);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: confere o aviso de que a parcial pode ter correção e nada veio dela.
     * <p>INVARIANTES DO DOMÍNIO: uma linha de atenção, com o motivo e o caminho inteiro, repetida nos avisos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso ausente, sem motivo ou sem caminho reprova.
     */
    private void conferirAvisoDeQueNadaVeio(String motivo) {
        assertEquals(List.of("[ ATENÇÃO ] ep_PT-BR.ass: nada foi trazido de " + obra.saida.resolve(PARCIAL)
            + ", porque " + motivo + ". Se alguém mudou falas nela, as mudanças continuam só lá: confira e passe "
            + "para a legenda final o que faltar."), obra.recados());
        assertEquals(1, obra.avisos.size(), obra.avisos::toString);
    }
}

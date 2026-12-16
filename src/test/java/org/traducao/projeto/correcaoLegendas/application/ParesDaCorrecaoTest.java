package org.traducao.projeto.correcaoLegendas.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a tela 4.2 recebe duas pastas e tem de achar sozinha qual legenda traduzida é
 * de qual original. Par errado grava a marcação de um episódio em outro.
 *
 * <p>INVARIANTES DO DOMÍNIO: vale primeiro a traduzida que está no lugar da original; fora dele, só
 * quando há uma com aquele nome. Na dúvida nada é gravado, e a tela diz o que fazer. Cada recusa tem
 * ao lado o caso parecido que continua valendo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada cenário reprova sozinho.
 */
class ParesDaCorrecaoTest {

    private static final String EN = "{\\an8}Hello there.";
    private static final String PT = "Olá.";
    private static final List<String> CORRIGIDA = List.of("{\\an8}Olá.");
    private static final List<String> INTOCADA = List.of(PT);

    @TempDir
    Path raiz;

    private CenaDaCorrecao cena;

    /**
     * PROPÓSITO DE NEGÓCIO: uma tela nova por cenário.
     * <p>INVARIANTES DO DOMÍNIO: pastas vazias.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    @BeforeEach
    void preparar() throws IOException {
        cena = new CenaDaCorrecao(raiz);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a pasta do programa usada pelos outros testes.
     * <p>INVARIANTES DO DOMÍNIO: roda mesmo com o cenário reprovado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    @AfterEach
    void fechar() {
        cena.close();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas temporadas com o mesmo nome de episódio, nas duas pastas.
     * <p>INVARIANTES DO DOMÍNIO: cada traduzida recebe a marca da original da própria temporada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca de uma temporada na outra reprova.
     */
    @Test
    @DisplayName("temporadas com o mesmo nome de episódio: cada traduzida recebe a marca da sua")
    void temporadasEspelhadas() throws IOException {
        original("S1/ep01.ass", "{\\an8}Hello there.");
        original("S2/ep01.ass", "{\\an2}Good night.");
        Path s1 = traduzida("S1/ep01_PT-BR.ass", "Olá.");
        Path s2 = traduzida("S2/ep01_PT-BR.ass", "Boa noite.");

        var saida = cena.rodar();

        assertEquals(List.of("{\\an8}Olá."), CenaDaCorrecao.falas(s1), saida.console());
        assertEquals(List.of("{\\an2}Boa noite."), CenaDaCorrecao.falas(s2), saida.console());
        assertEquals(2, saida.resultado().curados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: só a primeira temporada foi traduzida, e a segunda tem episódio homônimo.
     * <p>INVARIANTES DO DOMÍNIO: a traduzida que já é de uma original não serve para outra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a primeira pulada, ou com a marca da segunda, reprova.
     */
    @Test
    @DisplayName("temporada sem tradução não usa a traduzida da outra")
    void temporadaSemTraducaoNaoUsaADaOutra() throws IOException {
        original("S1/ep01.ass", EN);
        original("S2/ep01.ass", "{\\an2}Good night.");
        Path s1 = traduzida("S1/ep01_PT-BR.ass", PT);

        var saida = cena.rodar();

        assertEquals(CORRIGIDA, CenaDaCorrecao.falas(s1), saida.console());
        assertEquals(1, saida.resultado().curados());
        assertEquals(1, saida.resultado().pulados());
        assertTrue(saida.console().contains("  [Pulado] " + Path.of("S2", "ep01.ass")
            + ": não há legenda traduzida com esse nome na pasta traduzida."), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as arrumações de pasta que a tela já aceitava, com um só arquivo do nome.
     * <p>INVARIANTES DO DOMÍNIO: pasta de outro nome, raiz plana e a marca {@code _ENG} continuam casando.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a arrumação que deixar de casar reprova.
     */
    @Test
    @DisplayName("nome único em outra subpasta, ou na raiz, continua casando")
    void nomeUnicoForaDoLugarCasa() throws IOException {
        original("legendas_eng/ep01_ENG.ass", EN);
        original("legendas_eng/ep02.ass", EN);
        original("legendas_eng/ep03_en.ass", EN);
        Path outraPasta = traduzida("legendas_ptbr/ep01_PT-BR.ass", PT);
        Path naRaiz = traduzida("ep02_PTBR.ass", PT);
        Path minuscula = traduzida("legendas_ptbr/ep03_pt-br.ass", PT);

        var saida = cena.rodar();

        for (Path legenda : List.of(outraPasta, naRaiz, minuscula)) {
            assertEquals(CORRIGIDA, CenaDaCorrecao.falas(legenda), legenda + "\n" + saida.console());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta da temporada guarda a tradução nova e a antiga, com os mesmos nomes.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma das duas é gravada, e a tela mostra onde estão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer uma gravada reprova.
     */
    @Test
    @DisplayName("duas traduzidas com o mesmo nome: nenhuma é mexida, e a tela mostra as duas")
    void duasTraduzidasComOMesmoNome() throws IOException {
        original("ep01_ENG.ass", EN);
        Path antiga = traduzida("antiga/ep01_PT-BR.ass", PT);
        Path nova = traduzida("nova/ep01_PT-BR.ass", PT);

        var saida = cena.rodar();

        assertEquals(INTOCADA, CenaDaCorrecao.falas(antiga), saida.console());
        assertEquals(INTOCADA, CenaDaCorrecao.falas(nova), saida.console());
        assertEquals(1, saida.resultado().pulados());
        assertTrue(saida.console().contains("  [Pulado] ep01_ENG.ass: há 2 legendas traduzidas com esse nome ("
            + Path.of("antiga", "ep01_PT-BR.ass") + ", " + Path.of("nova", "ep01_PT-BR.ass")
            + "). Nenhuma foi mexida. Deixe só uma ou escolha a pasta exata."), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um link com nome de traduzida pode levar ao próprio arquivo da original.
     * <p>INVARIANTES DO DOMÍNIO: a original nunca é gravada, nem por outro nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: par aceito reprova.
     */
    @Test
    @DisplayName("a traduzida é um link para a própria original: par recusado")
    void traduzidaQueEAPropriaOriginal() throws IOException {
        Path original = original("ep01.ass", EN);
        Files.createLink(Files.createDirectories(cena.traduzida).resolve("ep01_PT-BR.ass"), original);

        var saida = cena.rodar();

        assertEquals(1, saida.resultado().pulados(), saida.console());
        assertEquals(0, saida.resultado().semAlteracao(), saida.console());
        assertEquals(List.of(EN), CenaDaCorrecao.falas(original));
        assertTrue(saida.console().contains("o arquivo traduzido encontrado e' a propria original (ep01.ass)"), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução ainda tem falas pendentes; a correção se perderia na próxima
     * gravação da 2.1.
     * <p>INVARIANTES DO DOMÍNIO: a incompleta fica como está, e a tela diz que ela existe.
     * <p>COMPORTAMENTO EM CASO DE FALHA: incompleta gravada, ou aviso de que não há tradução, reprova.
     */
    @Test
    @DisplayName("só a versão incompleta (.parcial): não é mexida, e a tela diz onde terminar")
    void soAIncompleta() throws IOException {
        original("ep01_ENG.ass", EN);
        Path incompleta = traduzida("ep01_PT-BR.parcial.ass", PT);

        var saida = cena.rodar();

        assertEquals(INTOCADA, CenaDaCorrecao.falas(incompleta));
        assertEquals(1, saida.resultado().pulados());
        assertTrue(saida.console().contains("  [Pulado] ep01_ENG.ass: a tradução ainda está incompleta (.parcial). "
            + "Termine na 2.3, em Falas sem tradução."), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução atual está incompleta e ao lado há uma pasta com a antiga.
     * <p>INVARIANTES DO DOMÍNIO: a antiga não é tomada pela atual.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a antiga gravada reprova.
     */
    @Test
    @DisplayName("a atual incompleta e a antiga inteira em outra pasta: a antiga não é mexida")
    void incompletaEAntiga() throws IOException {
        original("ep01_ENG.ass", EN);
        Path antiga = traduzida("_antiga/ep01_PT-BR.ass", PT);
        Path incompleta = traduzida("atual/ep01_PT-BR.parcial.ass", PT);

        var saida = cena.rodar();

        assertEquals(INTOCADA, CenaDaCorrecao.falas(antiga), saida.console());
        assertEquals(INTOCADA, CenaDaCorrecao.falas(incompleta), saida.console());
        assertTrue(saida.console().contains("há 2 legendas traduzidas com esse nome ("
            + Path.of("_antiga", "ep01_PT-BR.ass") + ", " + Path.of("atual", "ep01_PT-BR.parcial.ass") + ")"), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a 2.1 deixa a incompleta ao lado da final quando uma nova rodada termina
     * com pendência; a final continua sendo a que o vídeo usa.
     * <p>INVARIANTES DO DOMÍNIO: a final é corrigida, e a incompleta fica como está.
     * <p>COMPORTAMENTO EM CASO DE FALHA: final pulada ou incompleta gravada reprova.
     */
    @Test
    @DisplayName("final com a incompleta ao lado: só a final é corrigida")
    void finalComAIncompletaAoLado() throws IOException {
        original("ep01_ENG.ass", EN);
        Path pronta = traduzida("ptbr/ep01_PT-BR.ass", PT);
        Path incompleta = traduzida("ptbr/ep01_PT-BR.parcial.ass", PT);

        var saida = cena.rodar();

        assertEquals(CORRIGIDA, CenaDaCorrecao.falas(pronta), saida.console());
        assertEquals(INTOCADA, CenaDaCorrecao.falas(incompleta), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas originais disputam a mesma traduzida; antes a segunda desfazia a
     * correção da primeira, calada.
     * <p>INVARIANTES DO DOMÍNIO: a disputada não é gravada; o episódio vizinho é.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a disputada gravada, ou a vizinha pulada, reprova.
     */
    @Test
    @DisplayName("duas originais da mesma traduzida: ela não é mexida, e a tela diz quais são")
    void duasOriginaisDaMesmaTraduzida() throws IOException {
        original("ep01.ass", EN);
        original("ep01_ENG.ass", "{\\an2}Hello there.");
        original("ep02.ass", EN);
        Path disputada = traduzida("ep01_PT-BR.ass", PT);
        Path vizinha = traduzida("ep02_PT-BR.ass", PT);

        var saida = cena.rodar();

        assertEquals(INTOCADA, CenaDaCorrecao.falas(disputada), saida.console());
        assertEquals(CORRIGIDA, CenaDaCorrecao.falas(vizinha), saida.console());
        assertEquals(2, saida.resultado().pulados());
        assertTrue(saida.console().contains("  [Pulado] ep01.ass e ep01_ENG.ass são originais da mesma ep01_PT-BR.ass. "
            + "Deixe só uma delas na pasta."), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: outras telas guardam cópias dentro da pasta da legenda, com o mesmo nome.
     * <p>INVARIANTES DO DOMÍNIO: a cópia não é candidata, e fica como está.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia gravada, ou legenda pulada por causa dela, reprova.
     */
    @Test
    @DisplayName("a cópia que o programa deixou dentro da pasta não disputa com a legenda")
    void copiaDoProgramaNaoDisputa() throws IOException {
        original("ep01.ass", EN);
        Path copia = traduzida("backup_karaoke_simples/20261001_101010/ep01_PT-BR.ass", PT);
        Path legenda = traduzida("legendas/ep01_PT-BR.ass", PT);

        var saida = cena.rodar();

        assertEquals(INTOCADA, CenaDaCorrecao.falas(copia), saida.console());
        assertEquals(CORRIGIDA, CenaDaCorrecao.falas(legenda), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta das originais também guarda uma tradução velha, e a pessoa
     * escolheu outra pasta como traduzida.
     * <p>INVARIANTES DO DOMÍNIO: só é gravado o que está dentro da pasta traduzida escolhida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: gravação fora da pasta escolhida reprova.
     */
    @Test
    @DisplayName("a tradução ao lado da original, fora da pasta escolhida, não é mexida")
    void soGravaNaPastaEscolhida() throws IOException {
        original("ep01.ass", EN);
        Path velha = original("ep01_PT-BR.ass", PT);
        Path escolhida = traduzida("ep01_PT-BR.ass", PT);

        var saida = cena.rodar();

        assertEquals(INTOCADA, CenaDaCorrecao.falas(velha), saida.console());
        assertEquals(CORRIGIDA, CenaDaCorrecao.falas(escolhida), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: há vídeo cujo próprio nome traz {@code _PTBR}; a legenda em inglês
     * tirada dele termina em {@code _ENG} e é a original.
     * <p>INVARIANTES DO DOMÍNIO: quem manda é a marca do fim do nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: original tomada por tradução, e por isso ignorada, reprova.
     */
    @Test
    @DisplayName("original com PTBR no nome do vídeo e _ENG no fim é original")
    void marcaDoFimDoNomeManda() throws IOException {
        original("[DB]86_-_01_PTBR_ENG.ass", EN);
        Path legenda = traduzida("[DB]86_-_01_PTBR_PT-BR.ass", PT);

        var saida = cena.rodar();

        assertEquals(CORRIGIDA, CenaDaCorrecao.falas(legenda), saida.console());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda na pasta das originais.
     * <p>INVARIANTES DO DOMÍNIO: caminho relativo com barra comum.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    private Path original(String caminho, String fala) throws IOException {
        return CenaDaCorrecao.gravar(cena.original.resolve(caminho), fala);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda na pasta das traduzidas.
     * <p>INVARIANTES DO DOMÍNIO: caminho relativo com barra comum.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de escrita reprova.
     */
    private Path traduzida(String caminho, String fala) throws IOException {
        return CenaDaCorrecao.gravar(cena.traduzida.resolve(caminho), fala);
    }
}

package org.traducao.projeto.traducao.application;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: a legenda que está na pasta nem sempre saiu da última publicação registrada para ela: a tradução
 * sem lore gravou na mesma pasta, a pasta mudou de lugar ou a obra mudou de nome. Comparada com o registro errado, ou sem
 * registro, a correção de uma pessoa se perdia ou o texto antigo do programa passava por correção.
 *
 * <p>INVARIANTES DO DOMÍNIO: publicador, leitor, escritor e registros são os de produção. A legenda tem dez falas, e cada
 * fala vale um décimo na conta do corte.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida, texto velho mantido ou aviso ausente reprova.
 */
@DisplayName("a publicação que gerou a legenda da pasta")
class PublicacaoQueGerouALegendaTest {

    private static final String FINAL = "ep_PT-BR.ass";
    private static final String PARCIAL = "ep_PT-BR.parcial.ass";

    @TempDir
    Path raiz;
    private PublicacaoDeTeste obra;
    private Path outraPasta;

    /**
     * PROPÓSITO DE NEGÓCIO: uma obra nova para cada teste, e uma segunda pasta de saída.
     * <p>INVARIANTES DO DOMÍNIO: tudo na pasta temporária.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    @BeforeEach
    void montar() throws Exception {
        obra = new PublicacaoDeTeste(raiz);
        outraPasta = Files.createDirectories(raiz.resolve("outra"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: devolve a raiz operacional anterior.
     * <p>INVARIANTES DO DOMÍNIO: roda mesmo com o teste reprovado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    @AfterEach
    void desmontar() {
        obra.close();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: dez falas, com as primeiras trocadas pelas que o teste quer.
     * <p>INVARIANTES DO DOMÍNIO: a fala que ninguém trocou é "Fala N.", igual em todas as versões.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String[] dez(String... primeiras) {
        String[] falas = new String[10];
        for (int i = 0; i < falas.length; i++) {
            falas[i] = i < primeiras.length ? primeiras[i] : "Fala " + i + ".";
        }
        return falas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: troca a pasta de cache da execução, como a tradução sem lore e a obra com outro nome fazem.
     * <p>INVARIANTES DO DOMÍNIO: a pasta de saída não muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private void cacheEm(String pasta) {
        obra.cache = raiz.resolve("cache").resolve(pasta).resolve("ep.cache.json");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa muda a legenda de pasta.
     * <p>INVARIANTES DO DOMÍNIO: move, não copia: a pasta de antes fica sem ela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco propaga.
     */
    private void moverParaASaida(String nome) throws Exception {
        Files.move(outraPasta.resolve(nome), obra.saida.resolve(nome));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa muda uma fala da legenda que está na outra pasta.
     * <p>INVARIANTES DO DOMÍNIO: a fala tem de existir.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala ausente reprova.
     */
    private void editarNaOutra(String nome, String de, String para) throws Exception {
        String antes = Files.readString(outraPasta.resolve(nome));
        assertTrue(antes.contains(de), antes);
        Files.writeString(outraPasta.resolve(nome), antes.replace(de, para));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução sem lore gravou na pasta da tradução com lore. Rodar a tradução com lore de novo traz
     * os nomes certos de volta, e só a fala que uma pessoa corrigiu depois fica como ela deixou.
     * <p>INVARIANTES DO DOMÍNIO: vale nas duas direções: a tradução sem lore também troca a legenda sem pedir conferência. Dois
     * registros com a mesma data, num disco que só guarda os segundos, concorrem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem lore mantido como se fosse correção, ou correção perdida, reprova.
     */
    @Test
    void depoisDaTraducaoSemLoreOsNomesDaLoreVoltam() throws Exception {
        obra.publicar(FINAL, obra.ass(dez("O Zaku está vindo!", "Cuidado, Amuro.")));

        cacheEm("Obra/sem_lore");
        obra.publicar(FINAL, obra.ass(dez("O Zacu está vindo!", "Cuidado, Amuro.")));
        assertEquals(List.of(dez("O Zacu está vindo!", "Cuidado, Amuro.")), obra.falas(FINAL));
        assertEquals(List.of(), obra.avisos);

        obra.datarRegistro(FINAL, 1_000);
        obra.editar(FINAL, "Fala 5.", "Corrigida.");
        cacheEm("Obra");
        obra.datarRegistro(FINAL, 1_000);
        obra.publicar(FINAL, obra.ass(dez("O Zaku está vindo!", "Cuidado, Amuro.")));

        String[] esperado = dez("O Zaku está vindo!", "Cuidado, Amuro.");
        esperado[5] = "Corrigida.";
        assertEquals(List.of(esperado), obra.falas(FINAL));
        assertEquals(List.of("[ MESCLA ] " + FINAL + ": 1 fala(s) atualizada(s): 1 do cache ou dos corretores.",
            "[ MESCLA ] " + FINAL + ": 1 fala(s) mudada(s) direto na legenda e mantida(s)."), obra.recados());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta das legendas mudou de lugar, e a pessoa já tinha corrigido falas. Com oito falas iguais em
     * dez, a legenda é reconhecida e as correções ficam; com sete, não dá para afirmar de onde ela veio, e a troca avisa e
     * deixa cópia, como antes.
     * <p>INVARIANTES DO DOMÍNIO: oitenta por cento entra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: corte em outro lugar reprova num dos dois lados.
     */
    @ParameterizedTest
    @CsvSource({"2, true", "3, false"})
    void legendaQueMudouDePastaEReconhecidaComOitoFalasIguaisEmDez(int mudadas, boolean reconhecida) throws Exception {
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez()), false);
        moverParaASaida(FINAL);
        for (int i = 0; i < mudadas; i++) {
            obra.editar(FINAL, "Fala " + i + ".", "Corrigida " + i + ".");
        }
        String[] nova = dez();
        nova[9] = "Texto novo do cache.";

        Path copia = obra.publicar(FINAL, obra.ass(nova)).backup();

        String[] esperado = nova.clone();
        for (int i = 0; reconhecida && i < mudadas; i++) {
            esperado[i] = "Corrigida " + i + ".";
        }
        assertEquals(List.of(esperado), obra.falas(FINAL));
        assertTrue(Files.readString(copia).contains(",Corrigida 0."));
        assertEquals(reconhecida ? 0 : 1, obra.avisos.size(), obra.avisos::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma mudança de pasta com legenda {@code .srt}.
     * <p>INVARIANTES DO DOMÍNIO: o registro é lido no formato da legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida reprova.
     */
    @Test
    void legendaSrtQueMudouDePastaTambemEReconhecida() throws Exception {
        obra.publicar(outraPasta.resolve("ep_PT-BR.srt"), obra.srt(dez()), false);
        moverParaASaida("ep_PT-BR.srt");
        obra.editar("ep_PT-BR.srt", "Fala 0.", "Corrigida.");

        obra.publicar("ep_PT-BR.srt", obra.srt(dez()));

        assertEquals(List.of(dez("Corrigida.")), obra.falas("ep_PT-BR.srt"));
        assertEquals(List.of(), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma quantidade de falas iguais nos dois registros não diz nada contra o da pasta.
     * <p>INVARIANTES DO DOMÍNIO: no empate vale o registro da pasta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção desfeita por causa do registro de outra pasta reprova.
     */
    @Test
    void noEmpateValeORegistroDaPasta() throws Exception {
        obra.publicar(FINAL, obra.ass(dez("Oi.", "Tudo bem?")));
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez("Olá.", "Tudo certo?")), false);
        obra.editar(FINAL, "Oi.", "Olá.");

        obra.publicar(FINAL, obra.ass(dez("Ei!", "Tudo certo?")));

        assertEquals(List.of(dez("Olá.", "Tudo certo?")), obra.falas(FINAL));
        assertTrue(obra.recados().stream().anyMatch(linha -> linha.contains("legenda: \"Olá.\" | cache: \"Ei!\"")),
            obra.tela::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa devolve à fala o texto que o programa usava antes, e esse texto é o que está registrado
     * para outra pasta. A legenda fica mais parecida com o registro velho, mas a escolha foi dela.
     * <p>INVARIANTES DO DOMÍNIO: registro mais velho que o da pasta não pode ter gerado a legenda: a pasta foi gravada depois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a escolha da pessoa desfeita reprova.
     */
    @Test
    void registroMaisVelhoQueODaPastaNaoVale() throws Exception {
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez("Como a pessoa prefere.")), false);
        Path velho = RegistrosDaPublicacao.basePorPastaDeSaida(obra.cache, outraPasta.resolve(FINAL));
        obra.publicar(FINAL, obra.ass(dez("Como o programa passou a dizer.")));
        Files.setLastModifiedTime(velho, FileTime.from(Instant.ofEpochSecond(1_000)));
        obra.datarRegistro(FINAL, 2_000);
        obra.editar(FINAL, "Como o programa passou a dizer.", "Como a pessoa prefere.");

        obra.publicar(FINAL, obra.ass(dez("Como o programa passou a dizer.")));

        assertEquals(List.of(dez("Como a pessoa prefere.")), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda mudou de pasta, e dois registros têm o mesmo tanto de falas iguais, porque a pessoa
     * devolveu uma fala ao texto de antes.
     * <p>INVARIANTES DO DOMÍNIO: sem o registro da pasta, o empate fica com o mais novo, que é o da última publicação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a escolha da pessoa desfeita reprova.
     */
    @Test
    void noEmpateEntreOutrasPastasValeOMaisNovo() throws Exception {
        Path legenda = outraPasta.resolve(FINAL);
        long data = 1_000;
        for (String vez : List.of("A obra,Como antes.,Um.", "B obra,Como depois.,Dois.")) {
            String[] partes = vez.split(",");
            cacheEm(partes[0]);
            obra.publicar(legenda, obra.ass(dez(partes[1], partes[2])), true);
            Files.setLastModifiedTime(RegistrosDaPublicacao.basePorPastaDeSaida(obra.cache, legenda),
                FileTime.from(Instant.ofEpochSecond(data++)));
        }
        editarNaOutra(FINAL, "Como depois.", "Como antes.");
        moverParaASaida(FINAL);

        obra.publicar(FINAL, obra.ass(dez("Como depois.", "Dois.")));

        assertEquals(List.of(dez("Como antes.", "Dois.")), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: em outra pasta saiu a mesma legenda de outra versão da inglesa, com falas a mais ou a menos. Ela
     * contém tudo o que há aqui, ou só coisas daqui, e mesmo assim não é a que gerou esta.
     * <p>INVARIANTES DO DOMÍNIO: a conta é sobre o lado que tem mais falas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a correção só na cópia, porque as falas não têm par, reprova.
     */
    @ParameterizedTest
    @CsvSource({"13", "8"})
    void registroComFalasAMaisOuAMenosNaoGanhaDoDaPasta(int quantas) throws Exception {
        obra.publicar(FINAL, obra.ass(dez("Oi.")));
        obra.editar(FINAL, "Oi.", "Olá!");
        String[] outras = Arrays.copyOf(dez("Olá!"), quantas);
        for (int i = 10; i < quantas; i++) {
            outras[i] = "A mais " + i + ".";
        }
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(outras), false);

        obra.publicar(FINAL, obra.ass(dez("Oi.")));

        assertEquals(List.of(dez("Olá!")), obra.falas(FINAL));
        assertEquals(List.of(), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que a pessoa mudou na legenda e também no cache volta a ser avisada em toda publicação. Com
     * a legenda em outra pasta, o aviso continua.
     * <p>INVARIANTES DO DOMÍNIO: o registro e a lista de conflitos dele são lidos juntos, e a pasta nova passa a ter os dois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso que some com a correção do cache fora da legenda reprova.
     */
    @Test
    void oConflitoContinuaAvisadoQuandoALegendaMudaDePasta() throws Exception {
        Path legenda = outraPasta.resolve(FINAL);
        obra.publicar(legenda, obra.ass(dez("Oi.")), false);
        editarNaOutra(FINAL, "Oi.", "Da legenda.");
        obra.publicar(legenda, obra.ass(dez("Do cache.")), false);
        List<String> avisoDeAntes = obra.recados();
        assertTrue(avisoDeAntes.getLast().endsWith(": legenda: \"Da legenda.\" | cache: \"Do cache.\""), avisoDeAntes::toString);
        moverParaASaida(FINAL);

        obra.publicar(FINAL, obra.ass(dez("Do cache.")));

        assertEquals(avisoDeAntes, obra.recados());
        obra.publicar(FINAL, obra.ass(dez("Do cache.")));
        assertEquals(avisoDeAntes, obra.recados(), "e de novo, já pelo registro da pasta nova");
        assertEquals(List.of(dez("Da legenda.")), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta da obra mudou de nome e o cache recomeçou vazio. A correção feita na legenda fica, e o
     * resto recebe a tradução nova. Com o nome antigo de volta, o texto do cache antigo também volta, sem a pessoa ter de
     * procurar cópia.
     * <p>INVARIANTES DO DOMÍNIO: a correção feita depois da troca de nome também é mantida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção perdida, ou a tradução nova tomada por correção, reprova.
     */
    @Test
    void aObraMudaDeNomeEVoltaSemPerderCorrecao() throws Exception {
        cacheEm("Nome Antigo");
        obra.publicar(FINAL, obra.ass(dez("Cache antigo.")));
        obra.editar(FINAL, "Fala 5.", "Corrigida antes.");

        cacheEm("Nome Novo");
        obra.publicar(FINAL, obra.ass(dez("Modelo, do zero.")));
        String[] esperado = dez("Modelo, do zero.");
        esperado[5] = "Corrigida antes.";
        assertEquals(List.of(esperado), obra.falas(FINAL));
        assertEquals(List.of(), obra.avisos);
        obra.editar(FINAL, "Fala 6.", "Corrigida depois.");

        cacheEm("Nome Antigo");
        obra.publicar(FINAL, obra.ass(dez("Cache antigo.")));
        esperado[0] = "Cache antigo.";
        esperado[6] = "Corrigida depois.";
        assertEquals(List.of(esperado), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: {@code 01.ass} existe em muitas obras, e o registro de uma não serve para a outra.
     * <p>INVARIANTES DO DOMÍNIO: com as falas diferentes, vale o que valia: sem registro, a troca avisa e deixa cópia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: registro de outro episódio usado, ou troca calada, reprova.
     */
    @Test
    void outroEpisodioDeMesmoNomeNaoServe() throws Exception {
        cacheEm("Outra obra");
        obra.publicar(outraPasta.resolve(FINAL), obra.ass("A.", "B.", "C."), false);
        cacheEm("Obra");
        Files.writeString(obra.saida.resolve(FINAL), PublicacaoDeTeste.CABECALHO + PublicacaoDeTeste.linha(0, "X.") + "\n"
            + PublicacaoDeTeste.linha(1, "Y.") + "\n" + PublicacaoDeTeste.linha(2, "Z.") + "\n");

        obra.publicar(FINAL, obra.ass("X.", "Y.", "Novo."));

        assertEquals(1, obra.avisos.size(), obra.avisos::toString);
        assertTrue(obra.recados().getFirst().contains("sem registro da publicação anterior"), obra.tela::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o registro antigo, só pelo nome do arquivo, é de antes de a legenda mudar de pasta, e o da outra
     * pasta é o dela.
     * <p>INVARIANTES DO DOMÍNIO: sem o registro da pasta, o antigo concorre com os outros pelo número de falas iguais.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto antigo do programa mantido como correção reprova.
     */
    @Test
    void registroAntigoPorNomePerdeParaOMaisParecido() throws Exception {
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez("Antigo.")), false);
        Path registro = RegistrosDaPublicacao.basePorPastaDeSaida(obra.cache, outraPasta.resolve(FINAL));
        Files.copy(registro, obra.cache.getParent().resolve(".publicado").resolve(FINAL));
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez("Do meio.")), false);
        moverParaASaida(FINAL);

        obra.publicar(FINAL, obra.ass(dez("Novo.")));

        assertEquals(List.of(dez("Novo.")), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um registro estragado em outra pasta, ou a legenda que não abre, não impede a publicação.
     * <p>INVARIANTES DO DOMÍNIO: vale o registro da pasta, e a correção fica.
     * <p>COMPORTAMENTO EM CASO DE FALHA: publicação parada ou correção perdida reprova.
     */
    @Test
    void registroDeOutraPastaQueNaoAbreNaoAtrapalha() throws Exception {
        obra.publicar(FINAL, obra.ass(dez("Oi.")));
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez("Oi.")), false);
        Files.writeString(RegistrosDaPublicacao.basePorPastaDeSaida(obra.cache, outraPasta.resolve(FINAL)), "estragado");
        obra.editar(FINAL, "Oi.", "Olá!");

        obra.publicar(FINAL, obra.ass(dez("Oi.", "Texto novo.")));

        assertEquals(List.of(dez("Olá!", "Texto novo.")), obra.falas(FINAL));
        assertEquals(List.of(), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a parcial corrigida mudou de pasta antes de a tradução terminar. A correção chega à final.
     * <p>INVARIANTES DO DOMÍNIO: a fala que ninguém tocou recebe a tradução nova.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção deixada na parcial reprova.
     */
    @Test
    void aParcialQueMudouDePastaTambemEReconhecida() throws Exception {
        obra.publicar(outraPasta.resolve(PARCIAL), obra.ass(dez("Oi.", "Still in English.")), false);
        moverParaASaida(PARCIAL);
        obra.editar(PARCIAL, "Oi.", "Olá!");

        obra.publicar(FINAL, obra.ass(dez("Oi.", "Agora em português.")));

        assertEquals(List.of(dez("Olá!", "Agora em português.")), obra.falas(FINAL));
        assertEquals(List.of(), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a correção feita na parcial já tinha ido para a final que a tradução sem lore gravou na mesma
     * pasta, e a pessoa a desfez lá. A tradução com lore não a traz de novo.
     * <p>INVARIANTES DO DOMÍNIO: a parcial é mais velha que a final, quem quer que tenha gravado a final.
     * <p>COMPORTAMENTO EM CASO DE FALHA: correção desfeita que volta reprova.
     */
    @Test
    void aParcialNaoEConsultadaDepoisDaFinalSemLore() throws Exception {
        obra.publicar(PARCIAL, obra.ass(dez("Oi.")));
        obra.datarRegistro(PARCIAL, 1_000);
        obra.editar(PARCIAL, "Oi.", "Olá!");
        cacheEm("Obra/sem_lore");
        obra.publicar(FINAL, obra.ass(dez("Oi.")));
        assertEquals(List.of(dez("Olá!")), obra.falas(FINAL));
        obra.editar(FINAL, "Olá!", "Oi.");

        cacheEm("Obra");
        obra.publicar(FINAL, obra.ass(dez("Oi.")));

        assertEquals(List.of(dez("Oi.")), obra.falas(FINAL));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: refazendo tudo a pedido, a correção fica na parcial desta pasta, e a tela já diz isso.
     * <p>INVARIANTES DO DOMÍNIO: a própria pasta não é "outra pasta", nem quando o disco recusa o registro da final e o mais
     * novo que há nela é o da parcial.
     * <p>COMPORTAMENTO EM CASO DE FALHA: segundo aviso sobre a mesma correção reprova.
     */
    @Test
    void aPropriaPastaNaoEDitaComoOutra() throws Exception {
        obra.publicar(PARCIAL, obra.ass(dez()));
        obra.editar(PARCIAL, "Fala 0.", "Corrigida.");

        Files.createDirectories(obra.registro(FINAL + ".conflitos").resolve("cheia"));

        obra.refazer(FINAL, obra.ass(dez()));

        assertEquals(List.of(), obra.avisos);
        assertEquals(2, obra.recados().size(), obra.tela::toString);
        assertTrue(obra.recados().getFirst().contains("NÃO gravado"), obra.tela::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda da outra pasta não abre, ou não dá para saber que pasta é. A daqui já está gravada, e
     * nada se perdeu.
     * <p>INVARIANTES DO DOMÍNIO: a publicação termina como as outras, com o registro dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: episódio dado como falho por causa de outra pasta reprova.
     */
    @Test
    void outraPastaQueNaoAbreNaoParaAPublicacao() throws Exception {
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez()), false);
        Files.writeString(outraPasta.resolve(FINAL), "estragada");
        Path semPasta = raiz.resolve("primeira").resolve(FINAL);
        obra.publicar(semPasta, obra.ass(dez()), false);
        assertEquals(List.of(), obra.avisos);

        Files.writeString(RegistrosDaPublicacao.basePorPastaDeSaida(obra.cache, semPasta).resolveSibling("ORIGEM.txt"), "x");
        obra.publicar(FINAL, obra.ass(dez()));

        assertEquals(List.of(), obra.avisos);
        assertTrue(Files.isRegularFile(obra.registro(FINAL)));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa corrigiu a legenda numa pasta e mandou gravar em outra. As correções não vão junto, e a
     * tela diz quantas são, onde estão e mostra uma.
     * <p>INVARIANTES DO DOMÍNIO: só conta o que falta aqui: a fala que já chegou pelo cache não é dita. O aviso sai quando a
     * legenda é gravada ali pela primeira vez, e a legenda da outra pasta não é tocada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: silêncio, conta errada ou aviso repetido reprova.
     */
    @Test
    void pastaNovaAvisaDasCorrecoesQueFicaramNaOutra() throws Exception {
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez()), false);
        obra.publicar(raiz.resolve("sem mudança").resolve(FINAL), obra.ass(dez()), false);
        assertEquals(List.of(), obra.avisos, "ninguém corrigiu nada ainda");
        editarNaOutra(FINAL, "Fala 0.", "Já está no cache.");
        editarNaOutra(FINAL, "Fala 1.", "Só na outra pasta.");
        editarNaOutra(FINAL, "0:00:05.00,0:00:06.00", "0:00:05.20,0:00:06.00");
        String antes = Files.readString(outraPasta.resolve(FINAL));

        obra.publicar(FINAL, obra.ass(dez("Já está no cache.")));

        String aviso = FINAL + " foi gravada numa pasta nova. Em " + outraPasta + ", a mesma legenda tem 2 fala(s) mudada(s)"
            + " direto nela, que o cache não tem e que NÃO vieram para cá. Ex.: lá: \"Só na outra pasta.\" | aqui: \"Fala 1.\"";
        assertEquals(List.of(aviso), obra.avisos);
        assertEquals(List.of("[ ATENÇÃO ] " + aviso), obra.recados());
        assertEquals(List.of(dez("Já está no cache.")), obra.falas(FINAL));
        assertEquals(antes, Files.readString(outraPasta.resolve(FINAL)));

        obra.publicar(FINAL, obra.ass(dez("Já está no cache.")));
        assertEquals(List.of(), obra.avisos, "a pasta não é mais nova");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: só o tempo, ou o estilo, foi mudado na outra pasta: não há dois textos para mostrar.
     * <p>INVARIANTES DO DOMÍNIO: a conta sai, sem exemplo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: exemplo com dois textos iguais reprova.
     */
    @Test
    void soOTempoMudadoNaOutraPastaSaiSemExemplo() throws Exception {
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez()), false);
        editarNaOutra(FINAL, "0:00:05.00,0:00:06.00", "0:00:05.20,0:00:06.00");

        obra.publicar(FINAL, obra.ass(dez()));

        assertEquals(1, obra.avisos.size(), obra.avisos::toString);
        assertTrue(obra.avisos.getFirst().endsWith(" tem 1 fala(s) mudada(s) direto nela, que o cache não tem e que NÃO vieram"
            + " para cá."), obra.avisos::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução sem lore, feita para comparar, sai na pasta dela. O que foi corrigido na tradução com
     * lore não falta ali.
     * <p>INVARIANTES DO DOMÍNIO: uma não avisa da outra, nas duas direções; entre duas pastas da tradução sem lore o aviso sai.
     * <p>COMPORTAMENTO EM CASO DE FALHA: aviso em cada episódio da comparação, ou silêncio entre as duas sem lore, reprova.
     */
    @Test
    void aTraducaoSemLoreNaoAvisaDaComLore() throws Exception {
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez()), false);
        editarNaOutra(FINAL, "Fala 0.", "Corrigida.");

        cacheEm("Obra/sem_lore");
        Path pastaSemLore = raiz.resolve("sem lore");
        obra.publicar(pastaSemLore.resolve(FINAL), obra.ass(dez()), false);
        assertEquals(List.of(), obra.avisos);

        Files.writeString(pastaSemLore.resolve(FINAL), Files.readString(pastaSemLore.resolve(FINAL)).replace("Fala 1.", "Outra."));
        obra.publicar(raiz.resolve("sem lore 2").resolve(FINAL), obra.ass(dez()), false);
        assertEquals(1, obra.avisos.size(), obra.avisos::toString);
        assertTrue(obra.avisos.getFirst().contains(" Em " + pastaSemLore + ", "), obra.avisos::toString);

        cacheEm("Obra");
        obra.publicar(FINAL, obra.ass(dez()));
        assertEquals(1, obra.avisos.size(), obra.avisos::toString);
        assertTrue(obra.avisos.getFirst().contains(" Em " + outraPasta + ", "), obra.avisos::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na outra pasta só a fonte foi trocada: a legenda daqui sai com a fonte de antes.
     * <p>INVARIANTES DO DOMÍNIO: o carimbo do programa no cabeçalho, que muda a cada execução, não conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: silêncio reprova.
     */
    @Test
    void cabecalhoMudadoNaOutraPastaTambemEAvisado() throws Exception {
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez()), false);
        editarNaOutra(FINAL, "[Script Info]\n", "[Script Info]\n; KRONOS pendentes: 5\n");
        obra.publicar(raiz.resolve("primeira").resolve(FINAL), obra.ass(dez()), false);
        assertEquals(List.of(), obra.avisos);

        editarNaOutra(FINAL, "Default,Arial,48", "Default,Verdana,48");
        obra.publicar(FINAL, obra.ass(dez()));

        assertEquals(List.of(FINAL + " foi gravada numa pasta nova. Em " + outraPasta + ", a mesma legenda tem o cabeçalho"
            + " mudado (estilos ou fonte), e ele NÃO veio para cá."), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na outra pasta a pessoa incluiu ou apagou falas. Não dá para contar uma a uma, e o aviso diz isso.
     * <p>INVARIANTES DO DOMÍNIO: só vale para a legenda deste episódio: a que o programa gravou lá tem o número de falas desta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: silêncio, ou aviso sobre outro episódio, reprova.
     */
    @Test
    void falaIncluidaNaOutraPastaTambemEAvisada() throws Exception {
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez()), false);
        Files.writeString(outraPasta.resolve(FINAL), Files.readString(outraPasta.resolve(FINAL)).stripTrailing() + "\n"
            + PublicacaoDeTeste.linha(10, "Incluída.") + "\n");

        obra.publicar(raiz.resolve("outro episódio").resolve(FINAL), obra.ass("A.", "B."), false);
        assertEquals(List.of(), obra.avisos);

        obra.publicar(FINAL, obra.ass(dez()));
        assertEquals(List.of(FINAL + " foi gravada numa pasta nova. Em " + outraPasta + ", a mesma legenda teve falas incluídas"
            + " ou apagadas, e isso NÃO veio para cá."), obra.avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na outra pasta a tradução parou na parcial, e foi nela que a pessoa corrigiu. Publicada depois a
     * final lá, é ela que conta.
     * <p>INVARIANTES DO DOMÍNIO: um aviso por pasta, sobre a última versão que o programa gravou nela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: parcial esquecida, ou a mesma correção avisada duas vezes, reprova.
     */
    @Test
    void naOutraPastaValeAUltimaVersaoGravada() throws Exception {
        obra.publicar(outraPasta.resolve(PARCIAL), obra.ass(dez()), false);
        editarNaOutra(PARCIAL, "Fala 0.", "Corrigida na parcial.");
        obra.publicar(raiz.resolve("primeira").resolve(FINAL), obra.ass(dez()), false);
        assertEquals(1, obra.avisos.size(), obra.avisos::toString);
        assertTrue(obra.avisos.getFirst().contains("lá: \"Corrigida na parcial.\""), obra.avisos::toString);

        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez()), false);
        Files.setLastModifiedTime(RegistrosDaPublicacao.basePorPastaDeSaida(obra.cache, outraPasta.resolve(PARCIAL)),
            FileTime.from(Instant.ofEpochSecond(1_000)));
        editarNaOutra(FINAL, "Fala 1.", "Corrigida na final.");
        obra.publicar(FINAL, obra.ass(dez()));

        assertEquals(1, obra.avisos.size(), obra.avisos::toString);
        assertTrue(obra.avisos.getFirst().contains(" tem 2 fala(s) mudada(s)"), obra.avisos::toString);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta da obra mudou de nome, e com ela a pasta de saída. O registro está no cache antigo, e as
     * correções, na pasta antiga.
     * <p>INVARIANTES DO DOMÍNIO: a tradução refeita do zero não atrapalha: conta o que a pessoa mudou lá. Legenda de outro
     * episódio com o mesmo nome e o mesmo número de falas não é dita.
     * <p>COMPORTAMENTO EM CASO DE FALHA: silêncio, ou aviso sobre outro episódio, reprova.
     */
    @Test
    void aOutraPastaPodeSerDaObraComONomeAntigo() throws Exception {
        cacheEm("Nome Antigo");
        obra.publicar(outraPasta.resolve(FINAL), obra.ass(dez("Do cache antigo.")), false);
        editarNaOutra(FINAL, "Fala 5.", "Corrigida.");

        cacheEm("Nome Novo");
        String[] doZero = {"N0.", "N1.", "N2.", "N3.", "N4.", "N5.", "N6.", "N7.", "N8.", "N9."};
        obra.publicar(FINAL, obra.ass(doZero));
        assertEquals(1, obra.avisos.size(), obra.avisos::toString);
        assertTrue(obra.avisos.getFirst().contains(" tem 1 fala(s) mudada(s)"), obra.avisos::toString);
        assertFalse(obra.avisos.getFirst().contains("antigo"), obra.avisos::toString);

        StringBuilder outroEpisodio = new StringBuilder(PublicacaoDeTeste.CABECALHO);
        for (int i = 0; i < doZero.length; i++) {
            outroEpisodio.append(PublicacaoDeTeste.linha(i + 12, doZero[i])).append('\n');
        }
        obra.publicar(raiz.resolve("outro episódio").resolve(FINAL), obra.lerAss(outroEpisodio.toString()), false);
        assertEquals(List.of(), obra.avisos);
    }
}

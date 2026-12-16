package org.traducao.projeto.raspagemRevisao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.raspagemRevisao.domain.CacheDoEpisodio;
import org.traducao.projeto.raspagemRevisao.domain.FrescorCache;
import org.traducao.projeto.traducao.application.ResolvedorCacheTraducao;
import org.traducao.projeto.traducao.application.ResolvedorSaidaLegenda;
import org.traducao.projeto.traducao.infrastructure.config.TradutorProperties;
import org.traducao.projeto.traducao.presentation.ui.PastasExecucao;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova o pareamento legenda↔cache↔original, que é a fundação silenciosa da
 * revisão — se o par sair errado, a fala de um episódio é comparada com o original de outro e as
 * "correções" resultantes são todas espúrias.
 *
 * <p>Estes doze métodos viveram como privados dentro de um caso de uso de 1.726 linhas e nunca
 * tiveram teste próprio: só eram exercidos de raspão pelos testes de integração da revisão, que
 * falham por motivos completamente diferentes. Extraí-los na FASE 4 tornou possível testá-los pelo
 * que eles são — regras de nome.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Sem rede. O disco é usado só para criar arquivos vazios num {@code @TempDir} e observar
 *       qual deles o resolvedor escolhe.</li>
 *   <li>Nenhum caso depende da ordem em que o sistema de arquivos lista a pasta: onde há empate, o
 *       teste afirma a política de desempate declarada, não o acaso da varredura.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Qualquer par diferente do declarado reprova nomeando os dois caminhos.
 */
class ResolvedorArtefatosRevisaoTest {

    @TempDir
    Path temp;

    /**
     * PROPÓSITO DE NEGÓCIO: o defeito REAL de 08/08/2026, reproduzido com os nomes exatos do log de
     * produção. O Gundam 0083 carregou o cache do Gundam ZZ porque ambos têm um episódio
     * {@code S01E02} — e, como a proveniência do cache tem precedência sobre a seleção manual, a
     * LORE ativa virou a da obra errada.
     *
     * <pre>
     *   Analisando: ...0083 - Stardust Memory - S01E02_5_Track3_PT-BR.ass
     *   Cache carregado: Mobile.Suit.Gundam.ZZ.S01E02_ENG.cache.json   (289 entradas)
     *   [CONTEXTO] Seleção manual "gundam_0083" ignorada: a proveniência exige "gundam_zz"
     * </pre>
     *
     * <p>Se este teste voltar a passar como {@code true}, a revisão volta a poder comparar uma obra
     * com o original de outra — e a injetar terminologia alheia na legenda publicada.
     */
    @Test
    @DisplayName("BUG 08/08: cache de OUTRA obra com o mesmo episodio NAO casa")
    void cacheDeOutraObraComMesmoEpisodioNaoCasa() {
        String baseMidia0083 = "Mobile Suit Gundam 0083 - Stardust Memory - S01E02_5";

        assertFalse(ResolvedorArtefatosRevisao.correspondeCache(
                "Mobile.Suit.Gundam.ZZ.S01E02_ENG.cache.json", baseMidia0083, "S01E02"),
            "cache do Double Zeta NAO pode casar com arquivo do Stardust Memory");

        for (String alheio : new String[]{
            "Mobile.Suit.Gundam.ZZ.S01E04_ENG.cache.json",
            "Mobile Suit Gundam Unicorn - S01E02_ENG.cache.json",
            "Mobile.Suit.Gundam.The.08th.MS.Team.S01E02_ENG.cache.json"}) {
            assertFalse(ResolvedorArtefatosRevisao.correspondeCache(alheio, baseMidia0083, "S01E02"),
                "casou com obra alheia: " + alheio);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: CONTRA-TESTE — a correção não pode cegar o casamento legítimo. O
     * fallback por episódio existe porque nem toda obra nomeia o cache pela mídia, e ele continua
     * valendo DENTRO da mesma obra.
     */
    @Test
    @DisplayName("cache da MESMA obra continua casando pelo episodio")
    void cacheDaMesmaObraContinuaCasando() {
        String baseMidia = "Mobile Suit Gundam 0083 - Stardust Memory - S01E02";

        assertTrue(ResolvedorArtefatosRevisao.correspondeCache(
                "Mobile Suit Gundam 0083 - Stardust Memory - S01E02_PTBR_Track3_ENG.cache.json",
                baseMidia, "S01E02"),
            "cache da PROPRIA obra tem de casar — senao a fala fica sem referencia");

        assertTrue(ResolvedorArtefatosRevisao.correspondeCache(
                "Stardust.Memory.S01E02_ENG.cache.json", baseMidia, "S01E02"),
            "nome abreviado da mesma obra ainda compartilha o token 'stardust'");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras de franquia não podem servir de prova de identidade — se
     * {@code mobile}, {@code suit} e {@code gundam} contassem, 0083, ZZ, Unicorn e 08th seriam
     * todos "a mesma obra" e o defeito voltaria por outra porta.
     */
    @Test
    @DisplayName("palavra de franquia nao identifica obra")
    void palavraDeFranquiaNaoIdentificaObra() {
        assertFalse(ResolvedorArtefatosRevisao.mesmaObra(
                "Mobile.Suit.Gundam.ZZ.S01E02_ENG", "Mobile Suit Gundam 0083 - Stardust Memory - S01E02"),
            "'Mobile Suit Gundam' em comum NAO torna ZZ e 0083 a mesma obra");
        assertTrue(ResolvedorArtefatosRevisao.mesmaObra(
                "Mobile.Suit.Gundam.ZZ.S01E07_ENG", "Mobile Suit Gundam ZZ - S01E07"),
            "'zz' e token distintivo e tem de casar");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: falha fechada. Nome sem nenhum token distintivo não prova identidade de
     * obra nenhuma — e o viés, num pareamento que alimenta revisão de lore, é RECUSAR.
     */
    @Test
    @DisplayName("FALHA FECHADA: nome generico nao casa com obra alguma")
    void nomeGenericoNaoCasa() {
        assertFalse(ResolvedorArtefatosRevisao.mesmaObra("S01E02_ENG", "Mobile Suit Gundam 0083 - S01E02"));
        assertFalse(ResolvedorArtefatosRevisao.mesmaObra("", "qualquer"));
        assertFalse(ResolvedorArtefatosRevisao.mesmaObra(null, "qualquer"));
    }

    private final ResolvedorArtefatosRevisao resolvedor = new ResolvedorArtefatosRevisao();

    /**
     * PROPÓSITO DE NEGÓCIO: o cache da tradução sem lore (2.2) mora em
     * {@code <obra>/sem_lore/} com o MESMO nome do cache da definitiva. A revisão é da definitiva e
     * nunca pode escolhê-lo — nem quando ele é o único que existe. O CONTROLE é o cache da
     * definitiva ao lado: esse tem de ser achado.
     * <p>INVARIANTES DO DOMÍNIO: vale para qualquer obra; a subpasta é reconhecida pelo nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache sem lore devolvido, ou o da definitiva não achado, reprova.
     */
    @Test
    @DisplayName("a revisao nunca usa o cache da traducao sem lore; o da definitiva continua sendo achado")
    void revisaoIgnoraCacheSemLore(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws java.io.IOException {
        java.nio.file.Path cacheRaiz = dir.resolve("cache");
        java.nio.file.Path pastaSemLore = java.nio.file.Files.createDirectories(cacheRaiz.resolve("Gundam ZZ").resolve("sem_lore"));
        java.nio.file.Path semLore = java.nio.file.Files.writeString(
            pastaSemLore.resolve("Gundam ZZ S01E03_Track3.cache.json"), "{}");
        java.nio.file.Path legendaPt = dir.resolve("Gundam ZZ S01E03_Track3_PT-BR.ass");

        org.junit.jupiter.api.Assertions.assertNotEquals(semLore, resolvedor.resolverArquivoCache(legendaPt, cacheRaiz).caminho(),
            "a revisao da definitiva escolheu o cache da traducao sem lore");

        java.nio.file.Path definitiva = java.nio.file.Files.writeString(
            cacheRaiz.resolve("Gundam ZZ").resolve("Gundam ZZ S01E03_Track3.cache.json"), "{}");
        assertEquals(definitiva, encontrado(legendaPt, cacheRaiz),
            "CONTROLE: o cache da definitiva tem de continuar sendo achado");
    }

    // ---------- normalização de nomes ----------

    @Test
    @DisplayName("normalizarBaseLegenda remove sufixo de idioma e de faixa, na ordem certa")
    void normalizaBase() {
        assertEquals("Gundam ZZ S01E03",
            ResolvedorArtefatosRevisao.normalizarBaseLegenda("Gundam ZZ S01E03_PT-BR_Track3"),
            "PT-BR com faixa sai inteiro numa passada só");
        assertEquals("Gundam ZZ S01E03",
            ResolvedorArtefatosRevisao.normalizarBaseLegenda("Gundam ZZ S01E03_PTBR"),
            "grafia sem hífen também");
        assertEquals("Gundam ZZ S01E03",
            ResolvedorArtefatosRevisao.normalizarBaseLegenda("Gundam ZZ S01E03_ENG"));
        assertEquals("Gundam ZZ S01E03",
            ResolvedorArtefatosRevisao.normalizarBaseLegenda("Gundam ZZ S01E03_Track2"));
    }

    @Test
    @DisplayName("normalizarBaseLegenda NÃO amputa nome de obra que contém os sufixos no meio")
    void naoAmputaNoMeio() {
        assertEquals("Track Down_ENG_final",
            ResolvedorArtefatosRevisao.normalizarBaseLegenda("Track Down_ENG_final"),
            "as regras são ancoradas no FIM; sufixo no meio do nome é parte da obra");
    }

    @Test
    @DisplayName("extensaoLegenda distingue .ssa de .ass e ignora caixa")
    void extensao() {
        assertEquals(".ssa", ResolvedorArtefatosRevisao.extensaoLegenda("ep01.SSA"));
        assertEquals(".ass", ResolvedorArtefatosRevisao.extensaoLegenda("ep01.ass"));
        assertEquals(".ass", ResolvedorArtefatosRevisao.extensaoLegenda("ep01.mkv"),
            "desconhecido degrada para o formato padrão do pipeline");
    }

    @Test
    @DisplayName("extrairCodigoEpisodio devolve SxxEyy em maiúsculas, ou null")
    void codigoEpisodio() {
        assertEquals("S01E03", ResolvedorArtefatosRevisao.extrairCodigoEpisodio("Gundam s01e03_PT-BR"));
        assertEquals("S1E120", ResolvedorArtefatosRevisao.extrairCodigoEpisodio("Serie S1E120"));
        assertNull(ResolvedorArtefatosRevisao.extrairCodigoEpisodio("Filme sem codigo"));
    }

    @Test
    @DisplayName("preferenciaArquivoOriginal: _Track2 vence _ENG, que vence _Track1")
    void preferencia() {
        int track2 = ResolvedorArtefatosRevisao.preferenciaArquivoOriginal("obra_Track2.ass");
        int eng = ResolvedorArtefatosRevisao.preferenciaArquivoOriginal("obra_ENG.ass");
        int track1 = ResolvedorArtefatosRevisao.preferenciaArquivoOriginal("obra_Track1.ass");
        int outro = ResolvedorArtefatosRevisao.preferenciaArquivoOriginal("obra.ass");
        assertTrue(track2 < eng && eng < track1 && track1 < outro,
            "a ordem É a política de desempate; invertê-la troca a faixa de referência do acervo");
    }

    /**
     * ATUALIZADO em 08/08/2026. A asserção do meio afirmava que
     * {@code correspondeCache("qualquer_S01E01_ENG.cache.json", "outra", "S01E01")} era
     * {@code true} — obras DIFERENTES casando só pelo código do episódio. Ela documentava o
     * comportamento que causou o incidente do Gundam 0083 carregando cache do Gundam ZZ (ver
     * {@link #cacheDeOutraObraComMesmoEpisodioNaoCasa()}), e por isso foi INVERTIDA, não removida:
     * o caso continua no teste, agora exigindo recusa.
     *
     * <p>Isto não é afrouxar a régua — é o contrário. O segundo caminho (código + {@code _ENG})
     * segue existindo para quem nomeia o cache de outro jeito, mas passou a exigir também
     * afinidade de obra.
     */
    @Test
    @DisplayName("correspondeCache exige extensão, e o código de episódio só vale na MESMA obra")
    void correspondencia() {
        assertTrue(ResolvedorArtefatosRevisao.correspondeCache("ep01_ENG.cache.json", "ep01", "S01E01"));
        assertFalse(ResolvedorArtefatosRevisao.correspondeCache("qualquer_S01E01_ENG.cache.json", "outra", "S01E01"),
            "INVERTIDO em 08/08/2026: episodio igual em obra diferente NAO casa — foi assim que o "
                + "0083 carregou o cache do ZZ e revisou com a lore errada");
        assertTrue(ResolvedorArtefatosRevisao.correspondeCache("stardust_S01E01_ENG.cache.json", "stardust memory", "S01E01"),
            "o segundo caminho continua vivo DENTRO da mesma obra: 'stardust' e o token em comum");
        assertFalse(ResolvedorArtefatosRevisao.correspondeCache("ep01_ENG.json", "ep01", "S01E01"),
            "sem .cache.json não é cache");
        assertFalse(ResolvedorArtefatosRevisao.correspondeCache("qualquer_S01E01.cache.json", "outra", "S01E01"),
            "código sozinho não basta: sem _ENG poderia ser o cache de outra faixa");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda de 2026-09-15 — o {@code .parcial.ass} (staging da Tradução) NÃO
     * entra na revisão 3.1. Medido no Unicorn: "Arquivos analisados: 32" para 22 episódios, porque
     * cada {@code _PT-BR.parcial.ass} casava {@link ResolvedorArtefatosRevisao#eLegendaTraduzida} e
     * era revisado de novo — com o cache EN não encontrado e a sincronização caindo em silêncio.
     *
     * <p>CASO-CONTROLE: o defeito e o legítimo carregam o MESMO sinal ({@code _PT-BR}); a guarda
     * reprova o parcial E aceita o final. Tirar o {@code !eLegendaParcial} de {@code eArquivoARevisar}
     * faz a primeira asserção falhar.
     */
    @Test
    @DisplayName("eArquivoARevisar exclui .parcial.ass e mantem o _PT-BR.ass final")
    void parcialNaoEntraNaRevisao() {
        assertFalse(resolvedor.eArquivoARevisar(temp.resolve("Gundam ZZ S01E03_PT-BR.parcial.ass")),
            "o .parcial e staging da Traducao — nao e entrega e nao se revisa");
        assertTrue(resolvedor.eArquivoARevisar(temp.resolve("Gundam ZZ S01E03_PT-BR.ass")),
            "o _PT-BR.ass final continua sendo revisado (o parcial carrega o MESMO _PT-BR)");
        assertFalse(resolvedor.eArquivoARevisar(temp.resolve("Gundam ZZ S01E03_Track2.ass")),
            "o original ingles nunca entra como legenda traduzida");
        assertTrue(resolvedor.eLegendaParcial(temp.resolve("x_PT-BR.parcial.ass")));
        assertFalse(resolvedor.eLegendaParcial(temp.resolve("x_PT-BR.ass")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução que a tela deixa de fora precisa ser dita, e o original em inglês, que fica
     * na mesma pasta, não é tradução pulada.
     * <p>INVARIANTES DO DOMÍNIO: só conta {@code _PT-BR}; o que é revisado, o inglês e o que não é legenda ficam
     * fora da conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: contar o inglês, ou calar a parcial ou o {@code .srt}, reprova.
     */
    @Test
    @DisplayName("fora do alcance conta a parcial e o .srt traduzidos, e não o original em inglês")
    void foraDoAlcanceContaSoTraducao() {
        List<Path> pasta = Stream.of("ep01_PT-BR.ass", "ep02_PT-BR.parcial.ass", "ep03_PT-BR.parcial.ssa",
            "ep04_PT-BR.srt", "ep01_ENG.ass", "ep04_ENG.srt", "ep05_PT-BR.txt").map(temp::resolve).toList();

        assertEquals(new ArquivosForaDoAlcance(2, 1), resolvedor.foraDoAlcance(pasta));
        assertEquals("2 .parcial, tradução incompleta; 1 .srt, que a 3.1 não lê",
            resolvedor.foraDoAlcance(pasta).descricao());
        assertEquals(ArquivosForaDoAlcance.NENHUM, resolvedor.foraDoAlcance(List.of(temp.resolve("ep01_PT-BR.ass"),
            temp.resolve("ep01_ENG.srt"))));
        assertEquals("", ArquivosForaDoAlcance.NENHUM.descricao());
    }

    // ---------- pareamento no disco ----------

    /**
     * PROPÓSITO DE NEGÓCIO: prova a PRIORIDADE do candidato direto, não apenas que algum arquivo é
     * encontrado.
     *
     * <p>A subpasta chama-se {@code AAA} de propósito. Com um nome como {@code Obra}, a varredura
     * ordenada devolveria o MESMO arquivo que os candidatos diretos — e o teste passaria mesmo com a
     * prioridade removida, afirmando algo que não estaria verificando. Com {@code AAA}, o arquivo da
     * subpasta ordena ANTES do da raiz, então só a prioridade declarada explica o resultado.
     *
     * <p>INVARIANTES DO DOMÍNIO: o cache direto na raiz informada vence o de mesmo nome em subpasta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: o da subpasta escolhido, ou dúvida entre os dois, reprova.
     */
    @Test
    @DisplayName("resolverArquivoCache prefere candidato DIRETO mesmo quando a varredura acharia outro antes")
    void cacheDiretoVenceRecursivo() throws Exception {
        Path cacheDir = Files.createDirectories(temp.resolve("cache"));
        Path subpasta = Files.createDirectories(cacheDir.resolve("AAA"));
        Path direto = Files.createFile(cacheDir.resolve("ep01_ENG.cache.json"));
        Path naSubpasta = Files.createFile(subpasta.resolve("ep01_ENG.cache.json"));

        assertTrue(naSubpasta.compareTo(direto) < 0,
            "pré-condição do teste: a varredura ordenada encontraria o da subpasta primeiro");

        Path achado = encontrado(temp.resolve("ep01_PT-BR.ass"), cacheDir);

        assertEquals(direto, achado, "o candidato direto tem prioridade declarada sobre a varredura");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: legenda fora da pasta da obra ainda acha o cache quando só há um com o nome.
     * <p>INVARIANTES DO DOMÍNIO: a busca chega às subpastas da raiz informada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache único não achado reprova.
     */
    @Test
    @DisplayName("resolverArquivoCache encontra em subpasta por obra quando não há direto")
    void cacheEmSubpasta() throws Exception {
        Path cacheDir = Files.createDirectories(temp.resolve("cache"));
        Path subpasta = Files.createDirectories(cacheDir.resolve("Mobile Suit Gundam ZZ"));
        Path naSubpasta = Files.createFile(subpasta.resolve("Gundam ZZ S01E03_ENG.cache.json"));

        Path achado = encontrado(temp.resolve("Gundam ZZ S01E03_PT-BR_Track3.ass"), cacheDir);

        assertEquals(naSubpasta, achado);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem cache, a tela ainda precisa dizer que nome era esperado.
     * <p>INVARIANTES DO DOMÍNIO: o desfecho é ausência, com o nome convencional direto na raiz.
     * <p>COMPORTAMENTO EM CASO DE FALHA: outro desfecho ou outro nome reprova.
     */
    @Test
    @DisplayName("resolverArquivoCache sem par devolve o caminho convencional, não nulo")
    void cacheAusenteDevolveConvencional() throws Exception {
        Path cacheDir = Files.createDirectories(temp.resolve("cache"));

        Path achado = assertInstanceOf(CacheDoEpisodio.Ausente.class,
            resolvedor.resolverArquivoCache(temp.resolve("ep99_PT-BR.ass"), cacheDir)).caminho();

        assertEquals(cacheDir.resolve("ep99_ENG.cache.json"), achado,
            "devolver um palpite explícito deixa o leitor tratar como ausente, sem derrubar o lote");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda publicada fica em {@code <obra>/traducao_ptbr} e o cache dela em
     * {@code cache/<obra>}. A pasta da obra decide antes de qualquer semelhança de nome.
     * <p>INVARIANTES DO DOMÍNIO: com o mesmo nome em três pastas, vale o da pasta da obra da legenda,
     * mesmo sendo o último em ordem alfabética.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cópia de outra pasta reprova.
     */
    @Test
    @DisplayName("o cache da pasta da obra da legenda vem antes de qualquer outro de mesmo nome")
    void pastaDaObraVemPrimeiro() throws Exception {
        Path cacheDir = temp.resolve("cache");
        arquivo(cacheDir.resolve("AAA").resolve("Serie S01E01_ENG.cache.json"));
        arquivo(cacheDir.resolve("Serie S01E01_ENG.cache.json"));
        Path daObra = arquivo(cacheDir.resolve("Serie").resolve("Serie S01E01_ENG.cache.json"));

        assertEquals(daObra, encontrado(
            temp.resolve("animes/Serie/traducao_ptbr/Serie S01E01_PT-BR.ass"), cacheDir));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda também pode estar solta, direto na pasta da obra.
     * <p>INVARIANTES DO DOMÍNIO: a pasta em que a legenda está vale como obra quando a de cima não tem
     * cache; temporadas com arquivos de mesmo nome não se misturam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache da outra temporada, ou dúvida, reprova.
     */
    @Test
    @DisplayName("legenda solta na pasta da obra acha o cache da própria temporada")
    void legendaDiretoNaPastaDaObra() throws Exception {
        Path cacheDir = temp.resolve("cache");
        arquivo(cacheDir.resolve("Temporada 1").resolve("01_ENG.cache.json"));
        Path segunda = arquivo(cacheDir.resolve("Temporada 2").resolve("01_ENG.cache.json"));

        assertEquals(segunda, encontrado(temp.resolve("animes/Temporada 2/01_PT-BR.ass"), cacheDir));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o cache das letras de música mora em {@code cache/karaoke} com quase o mesmo
     * nome do cache das falas.
     * <p>INVARIANTES DO DOMÍNIO: ele nunca é devolvido, nem quando é o único, nem quando a raiz informada
     * é a própria pasta dele, nem quando a legenda está numa pasta com esse nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer arquivo daquela pasta reprova.
     */
    @Test
    @DisplayName("o cache das letras de música nunca é devolvido")
    void cacheDasLetrasNuncaEDevolvido() throws Exception {
        Path cacheDir = temp.resolve("cache");
        arquivo(cacheDir.resolve("karaoke").resolve("Serie - 01_Track3_PT-BR.cache.json"));
        arquivo(cacheDir.resolve("karaoke").resolve("Serie - 01_Track3.cache.json"));
        Path legenda = temp.resolve("animes/Serie/traducao_ptbr/Serie - 01_Track3_PT-BR.ass");

        assertInstanceOf(CacheDoEpisodio.Ausente.class, resolvedor.resolverArquivoCache(legenda, cacheDir));
        assertInstanceOf(CacheDoEpisodio.Ausente.class,
            resolvedor.resolverArquivoCache(legenda, cacheDir.resolve("karaoke")));
        assertInstanceOf(CacheDoEpisodio.Ausente.class, resolvedor.resolverArquivoCache(
            temp.resolve("animes/karaoke/traducao_ptbr/Serie - 01_Track3_PT-BR.ass"), cacheDir));

        Path falas = arquivo(cacheDir.resolve("Serie").resolve("Serie - 01_Track3.cache.json"));
        assertEquals(falas, encontrado(legenda, cacheDir), "CONTROLE: o das falas, ao lado, é achado");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: {@code X_Track4_PT-BR} saiu da faixa 4; o cache da faixa 3 tem outras falas.
     * <p>INVARIANTES DO DOMÍNIO: faixa escrita nos dois nomes e diferente nunca casa; faixa escrita só
     * num deles ainda casa, porque a legenda que saiu do vídeo pronto traz a faixa de lá.
     * <p>COMPORTAMENTO EM CASO DE FALHA: faixa trocada reprova.
     */
    @Test
    @DisplayName("a faixa escrita no nome da legenda é a do cache")
    void faixaDaLegendaEADoCache() throws Exception {
        Path cacheDir = temp.resolve("cache");
        Path faixa3 = arquivo(cacheDir.resolve("Serie").resolve("Serie - 01_Track3.cache.json"));
        Path legenda = temp.resolve("animes/Serie/traducao_ptbr/Serie - 01_Track4_PT-BR.ass");

        assertInstanceOf(CacheDoEpisodio.Ausente.class, resolvedor.resolverArquivoCache(legenda, cacheDir));
        assertEquals(faixa3, encontrado(
            temp.resolve("animes/Serie/traducao_ptbr/Serie - 01_PT-BR_Track2.ass"), cacheDir),
            "CONTROLE: faixa do vídeo pronto não é a faixa de origem");

        Path faixa4 = arquivo(cacheDir.resolve("Serie").resolve("Serie - 01_Track4.cache.json"));
        assertEquals(faixa4, encontrado(legenda, cacheDir));
        CacheDoEpisodio.EmDuvida duvida = assertInstanceOf(CacheDoEpisodio.EmDuvida.class,
            resolvedor.resolverArquivoCache(
                temp.resolve("animes/Serie/traducao_ptbr/Serie - 01_PT-BR_Track2.ass"), cacheDir));
        assertEquals(List.of(faixa3, faixa4), duvida.candidatos(), "sem a faixa de origem no nome, as duas servem");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fora da pasta da obra, o nome completo vale mais que o código de episódio, e
     * dois candidatos iguais em pastas diferentes são dúvida.
     * <p>INVARIANTES DO DOMÍNIO: nenhum candidato em dúvida é escolhido; todos são citados, em ordem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: escolha por ordem alfabética reprova.
     */
    @Test
    @DisplayName("nome completo vence código de episódio; empate entre pastas é dúvida")
    void empateEntrePastasEDuvida() throws Exception {
        Path cacheDir = temp.resolve("cache");
        Path legenda = temp.resolve("soltas/Cidade Alta S01E02_PT-BR.ass");
        Path abreviadoA = arquivo(cacheDir.resolve("A").resolve("Alta S01E02_ENG.cache.json"));
        assertEquals(abreviadoA, encontrado(legenda, cacheDir), "CONTROLE: candidato único pelo código");

        Path abreviadoB = arquivo(cacheDir.resolve("B").resolve("Cidade S01E02_ENG.cache.json"));
        assertEquals(List.of(abreviadoA, abreviadoB), assertInstanceOf(CacheDoEpisodio.EmDuvida.class,
            resolvedor.resolverArquivoCache(legenda, cacheDir)).candidatos());

        Path completoC = arquivo(cacheDir.resolve("C").resolve("Cidade Alta S01E02_ENG.cache.json"));
        assertEquals(completoC, encontrado(legenda, cacheDir), "o nome completo vence os abreviados");

        Path completoD = arquivo(cacheDir.resolve("D").resolve("Cidade Alta S01E02_ENG.cache.json"));
        CacheDoEpisodio.EmDuvida duvida = assertInstanceOf(CacheDoEpisodio.EmDuvida.class,
            resolvedor.resolverArquivoCache(legenda, cacheDir));
        assertEquals(List.of(completoC, completoD), duvida.candidatos());
        assertEquals(cacheDir.resolve("Cidade Alta S01E02_ENG.cache.json"), duvida.caminho());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nomes reais do acervo em que a obra só era parecida no que o grupo de
     * lançamento escreve entre colchetes, ou numa partícula.
     * <p>INVARIANTES DO DOMÍNIO: etiqueta entre colchetes ou parênteses não identifica obra; o nome mais
     * curto tem de caber inteiro no mais longo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: obras diferentes dadas como a mesma reprova.
     */
    @Test
    @DisplayName("etiqueta do grupo de lançamento e partícula não fazem duas obras serem a mesma")
    void etiquetaNaoIdentificaObra() {
        String serie = "[Sokudo] Dungeon ni Deai wo Motomeru no wa Machigatteiru Darou ka - S01E01 "
            + "[1080p BD][AV1][dual audio]_ENG";
        assertFalse(ResolvedorArtefatosRevisao.mesmaObra(serie,
            "[Sokudo] DanMachi Sword Oratoria - S01E01 [1080p BD][AV1][dual audio]"));
        assertFalse(ResolvedorArtefatosRevisao.mesmaObra(serie,
            "[Sav1or] Sidonia no Kishi (Knights of Sidonia) - S00E02 -  [BD][1080p][AV1][OPUS][Dual Audio]"));
        assertTrue(ResolvedorArtefatosRevisao.mesmaObra(serie,
            "[Outro] Dungeon ni Deai wo Motomeru no wa Machigatteiru Darou ka - S01E01 [720p]"),
            "CONTROLE: mesma obra de outro grupo de lançamento");
        assertFalse(ResolvedorArtefatosRevisao.correspondeCache(
            "Serie Longa S1E12_ENG.cache.json", "Serie Longa - S1E1", "S1E1"),
            "episódio 12 não é o 1");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: na pasta em inglês ficam todas as faixas extraídas do vídeo. Comparar a
     * tradução da faixa 4 com a faixa 2 acusa defeito onde não há.
     * <p>INVARIANTES DO DOMÍNIO: a faixa escrita no nome da legenda é a escolhida; outra faixa nunca a
     * substitui; arquivo sem faixa no nome ainda serve.
     * <p>COMPORTAMENTO EM CASO DE FALHA: faixa trocada reprova.
     */
    @Test
    @DisplayName("resolverArquivoOriginal escolhe a faixa que deu origem à legenda")
    void originalDaMesmaFaixa() throws Exception {
        Path pasta = Files.createDirectories(temp.resolve("en"));
        Path pt = temp.resolve("Serie S01E01_Track4_PT-BR.ass");
        Files.createFile(pasta.resolve("Serie S01E01_Track2.ass"));
        assertFalse(Files.exists(resolvedor.resolverArquivoOriginal(pt, pasta)),
            "a faixa 2 não é o original da faixa 4");

        Path semFaixa = Files.createFile(pasta.resolve("Serie S01E01_ENG.ass"));
        assertEquals(semFaixa, resolvedor.resolverArquivoOriginal(pt, pasta), "CONTROLE: sem faixa no nome");

        Path faixa4 = Files.createFile(pasta.resolve("Serie S01E01_Track4.ass"));
        assertEquals(faixa4, resolvedor.resolverArquivoOriginal(pt, pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: duas obras na mesma pasta de legendas em inglês, com o mesmo código de
     * episódio.
     * <p>INVARIANTES DO DOMÍNIO: vale a legenda da mesma obra; sem ela e com mais de uma obra na pasta,
     * nenhuma serve.
     * <p>COMPORTAMENTO EM CASO DE FALHA: original de outra obra reprova.
     */
    @Test
    @DisplayName("resolverArquivoOriginal não atravessa obras que dividem a mesma pasta")
    void originalDaMesmaObra() throws Exception {
        Path pasta = Files.createDirectories(temp.resolve("en"));
        Path pt = temp.resolve("Cidade Alta S01E01 final_PT-BR.ass");
        Files.createFile(pasta.resolve("Mar do Norte S01E01_Track2.ass"));
        Files.createFile(pasta.resolve("Outra Serie S01E01_Track2.ass"));
        assertFalse(Files.exists(resolvedor.resolverArquivoOriginal(pt, pasta)), "duas obras, nenhuma é a da legenda");

        Path certa = Files.createFile(pasta.resolve("Cidade Alta S01E01_ENG.ass"));
        assertEquals(certa, resolvedor.resolverArquivoOriginal(pt, pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução decide onde o cache e a legenda são gravados; a revisão tem de
     * achar o cache por essa mesma regra. Se uma mudar sem a outra, a revisão deixa de ver as correções.
     * <p>INVARIANTES DO DOMÍNIO: os dois caminhos vêm das classes da própria tradução, com a pasta de
     * saída padrão; um cache de mesmo nome em outra obra está presente; o cache da tradução sem lore e o
     * das letras também.
     * <p>COMPORTAMENTO EM CASO DE FALHA: caminho diferente do que a tradução gravou reprova.
     */
    @Test
    @DisplayName("a revisão acha o cache exatamente onde a tradução o grava")
    void achaOndeATraducaoGrava() throws Exception {
        for (String nome : List.of("Serie S01E01_ENG.ass", "[Grupo] Serie - 01 [BD 1080p]_Track4.ass",
                "S01E01_Track2.ssa", "filme.ass")) {
            Path raiz = Files.createTempDirectory(temp, "caso");
            Path cacheDir = raiz.resolve("cache");
            Path origem = raiz.resolve("animes").resolve("Serie [BD]").resolve("legendas_eng").resolve(nome);
            PastasExecucao pastas = new PastasExecucao();
            pastas.configurar(origem.getParent().toString(), "", cacheDir.toString(), new TradutorProperties());
            ResolvedorSaidaLegenda saida = new ResolvedorSaidaLegenda();
            ResolvedorCacheTraducao traducao = new ResolvedorCacheTraducao(pastas, saida, null, null, null);

            Path gravado = arquivo(traducao.resolverArquivoCache(origem));
            arquivo(traducao.resolverArquivoCache(origem, "sem_lore"));
            arquivo(cacheDir.resolve("Antes na ordem").resolve(gravado.getFileName()));
            Path legenda = saida.resolverSaidaFinal(origem, pastas.diretorioSaida());
            arquivo(cacheDir.resolve(ProvenienciaCache.SUBPASTA_KARAOKE).resolve(
                ResolvedorArtefatosRevisao.nomeBaseLegenda(legenda) + ".cache.json"));

            assertEquals(gravado, encontrado(legenda, cacheDir), nome);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a busca tem de terminar num arquivo só; dúvida ou ausência não servem a
     * estes testes.
     * <p>INVARIANTES DO DOMÍNIO: devolve o caminho do desfecho de cache encontrado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: outro desfecho reprova mostrando qual foi.
     */
    private Path encontrado(Path legenda, Path cacheDir) {
        return assertInstanceOf(CacheDoEpisodio.Encontrado.class,
            resolvedor.resolverArquivoCache(legenda, cacheDir)).caminho();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cria um arquivo vazio e as pastas acima dele; aqui só o nome importa.
     * <p>INVARIANTES DO DOMÍNIO: devolve o próprio caminho.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo que já existe, ou erro de disco, reprova o teste.
     */
    private static Path arquivo(Path caminho) throws java.io.IOException {
        Files.createDirectories(caminho.getParent());
        return Files.createFile(caminho);
    }

    @Test
    @DisplayName("resolverArquivoOriginal NUNCA devolve outra legenda traduzida")
    void nuncaDevolveTraducaoComoOriginal() throws Exception {
        Path pasta = Files.createDirectories(temp.resolve("en"));
        Path pt = Files.createFile(pasta.resolve("Serie S01E01_PT-BR.ass"));
        Files.createFile(pasta.resolve("Serie S01E01_PTBR_Track3.ass"));
        Path ingles = Files.createFile(pasta.resolve("Serie S01E01_Track2.ass"));

        Path achado = resolvedor.resolverArquivoOriginal(pt, pasta);

        assertEquals(ingles, achado,
            "comparar tradução com tradução produziria correções sem original");
    }

    @Test
    @DisplayName("resolverArquivoOriginal aplica a preferência de faixa entre vários candidatos")
    void preferenciaEntreCandidatosDoMesmoEpisodio() throws Exception {
        Path pasta = Files.createDirectories(temp.resolve("en"));
        Path pt = Files.createFile(pasta.resolve("Obra Sem Base Comum S02E07_PT-BR.ass"));
        Files.createFile(pasta.resolve("outro nome S02E07_Track1.ass"));
        Path preferido = Files.createFile(pasta.resolve("outro nome S02E07_Track2.ass"));

        Path achado = resolvedor.resolverArquivoOriginal(pt, pasta);

        assertEquals(preferido, achado, "_Track2 vence _Track1 na varredura por código de episódio");
    }

    // ---------- frescor ----------

    @Test
    @DisplayName("compararFrescor: cache mais novo autoriza; empate NÃO autoriza")
    void frescor() throws Exception {
        Path cache = Files.createFile(temp.resolve("ep.cache.json"));
        Path legenda = Files.createFile(temp.resolve("ep.ass"));

        FileTime antigo = FileTime.fromMillis(1_000_000);
        FileTime novo = FileTime.fromMillis(2_000_000);

        Files.setLastModifiedTime(cache, novo);
        Files.setLastModifiedTime(legenda, antigo);
        assertEquals(FrescorCache.CACHE_MAIS_NOVO, resolvedor.compararFrescor(cache, legenda));

        Files.setLastModifiedTime(cache, antigo);
        assertEquals(FrescorCache.LEGENDA_ATUAL, resolvedor.compararFrescor(cache, legenda),
            "empate de data NÃO autoriza sobrescrever a legenda");
    }

    @Test
    @DisplayName("compararFrescor: arquivo ausente é INDETERMINADO, não 'legenda atual'")
    void frescorIndeterminado() throws Exception {
        Path legenda = Files.createFile(temp.resolve("ep.ass"));

        assertEquals(FrescorCache.INDETERMINADO,
            resolvedor.compararFrescor(temp.resolve("nao-existe.cache.json"), legenda),
            "o desfecho 'não deu para saber' é o que o caso de uso avisa ao operador; "
                + "colapsá-lo em 'legenda atual' desligaria a sincronização em silêncio");
    }
}

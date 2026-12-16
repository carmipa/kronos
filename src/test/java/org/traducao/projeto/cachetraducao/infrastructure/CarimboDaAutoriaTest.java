package org.traducao.projeto.cachetraducao.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.domain.EntradaCache;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.cachetraducao.infrastructure.CacheTraducaoService.ResultadoCarga;
import org.traducao.projeto.core.io.DiretorioBaseKronos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: prova que o programa deixa a impressão dele no que grava, e só nisso, para a edição
 * feita depois por uma pessoa ser reconhecida sem ela marcar nada.
 *
 * <p>INVARIANTES DO DOMÍNIO: tudo é gravado em disco e relido; a edição é feita no texto do arquivo, como num
 * editor. Ao lado da fala carimbada está sempre a fala que não pode ser.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: reprova dizendo que fala ganhou o autor errado ou que arquivo mudou sem
 * motivo.
 */
class CarimboDaAutoriaTest {

    private static final ProvenienciaCache ATUAL = new ProvenienciaCache(
        ProvenienciaCache.SCHEMA_ATUAL, "danmachi", "0123456789abcdef", "gemma", "en", "pt-BR");

    @TempDir
    Path dir;

    private final CacheTraducaoService servico = new CacheTraducaoService(new ObjectMapper());
    private final CacheManutencaoService manutencao = new CacheManutencaoService(new ObjectMapper());

    /**
     * PROPÓSITO DE NEGÓCIO: uma entrada como a tradução a monta, sem dizer quem escreveu.
     * <p>INVARIANTES DO DOMÍNIO: estilo e idiomas fixos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static EntradaCache nova(int indice, String original, String traduzido) {
        return new EntradaCache(indice, "Default", original, traduzido, "en", "pt-BR");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma execução inteira: abre o cache do disco e grava estas falas nele.
     * <p>INVARIANTES DO DOMÍNIO: grava com a versão que a própria execução leu.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que não abre ou não grava propaga e reprova.
     */
    private void rodar(Path arquivo, EntradaCache... falas) {
        ResultadoCarga carga = servico.carregar(arquivo, ATUAL);
        servico.salvar(arquivo, ATUAL, List.of(falas), "traducao-fim", null, carga.versaoLida());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a autoria de cada fala que está no disco agora.
     * <p>INVARIANTES DO DOMÍNIO: lida por outro serviço, na ordem do arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que não abre propaga e reprova.
     */
    private static List<AutoriaDaFala> autorias(Path arquivo) {
        return reler(arquivo).stream().map(AutoriaDaFala::de).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as entradas que estão no disco agora.
     * <p>INVARIANTES DO DOMÍNIO: lidas por outro serviço, sem nada em memória da gravação.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cache que não abre propaga e reprova.
     */
    private static List<EntradaCache> reler(Path arquivo) {
        return new CacheTraducaoService(new ObjectMapper()).carregar(arquivo, ATUAL).falasDoArquivo();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pessoa troca um texto do arquivo num editor.
     * <p>INVARIANTES DO DOMÍNIO: o trecho existe uma vez só; nada mais muda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: trecho ausente ou repetido reprova.
     */
    private static void editar(Path arquivo, String de, String para) throws IOException {
        String texto = Files.readString(arquivo);
        assertEquals(texto.indexOf(de), texto.lastIndexOf(de), de);
        assertTrue(texto.contains(de), texto);
        Files.writeString(arquivo, texto.replace(de, para));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala traduzida pelo programa sai carimbada, e mudar uma vírgula dela no editor
     * basta para ela passar a ser da pessoa.
     * <p>INVARIANTES DO DOMÍNIO: a pendente, gravada vazia, também é carimbada: preenchê-la à mão é revisão; a
     * que ninguém mudou continua do programa; mudar só o recuo do JSON não muda autoria.
     * <p>COMPORTAMENTO EM CASO DE FALHA: edição não reconhecida, ou fala intacta tomada por revisão, reprova.
     */
    @Test
    @DisplayName("o que o programa grava sai carimbado, e a edição feita depois é reconhecida sem marcar nada")
    void edicaoDepoisDoCarimboEhReconhecida() throws IOException {
        Path arquivo = dir.resolve("ep.cache.json");
        rodar(arquivo, nova(0, "Hi", "Oi"), nova(1, "Bye, you", "Tchau você"), nova(2, "Go", ""));
        assertEquals(List.of(AutoriaDaFala.PROGRAMA, AutoriaDaFala.PROGRAMA, AutoriaDaFala.SEM_TRADUCAO),
            autorias(arquivo));

        editar(arquivo, "\"Tchau você\"", "\"Tchau, você\"");
        editar(arquivo, "\"traduzido\" : \"\"", "\"traduzido\" :    \"Vai\"");
        editar(arquivo, "\"traduzido\" : \"Oi\"", "\"traduzido\"   :   \"Oi\"");

        assertEquals(List.of(AutoriaDaFala.PROGRAMA, AutoriaDaFala.REVISAO_HUMANA, AutoriaDaFala.REVISAO_HUMANA),
            autorias(arquivo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: no cache antigo, ninguém sabe que falas uma pessoa já revisou. O programa não pode
     * assinar como dele o que só encontrou lá.
     * <p>INVARIANTES DO DOMÍNIO: a fala antiga que volta igual continua sem registro, também em outra posição;
     * a nova e a que o programa mudou ganham a impressão; a vazia que continuou vazia fica como estava.
     * <p>COMPORTAMENTO EM CASO DE FALHA: fala antiga carimbada, ou fala nova sem carimbo, reprova.
     */
    @Test
    @DisplayName("no cache antigo, só ganha impressão o que esta execução escreveu")
    void falaAntigaQueNaoMudouContinuaSemRegistro() {
        Path arquivo = dir.resolve("ep.cache.json");
        servico.salvar(arquivo, ATUAL, List.of(nova(0, "Hi", "Oi"), nova(1, "Bye", "Tchau"), nova(2, "Run", "Corra"),
            nova(3, "Go", "")));

        rodar(arquivo, nova(0, "Hi", "Oi"), nova(1, "Bye", "Até logo"), nova(3, "Go", ""), nova(5, "Run", "Corra"),
            nova(6, "Wait", "Espere"));

        List<EntradaCache> falas = reler(arquivo);
        assertEquals(List.of(AutoriaDaFala.NAO_REGISTRADA, AutoriaDaFala.PROGRAMA, AutoriaDaFala.SEM_TRADUCAO,
            AutoriaDaFala.NAO_REGISTRADA, AutoriaDaFala.PROGRAMA), falas.stream().map(AutoriaDaFala::de).toList());
        assertNull(falas.get(2).impressao(), "a pendente antiga não foi escrita por esta execução");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: rodar de novo sem novidade não pode gravar o cache: a data mudaria, e a revisão de
     * legendas passaria a levar o cache por cima da legenda.
     * <p>INVARIANTES DO DOMÍNIO: vale para o cache carimbado, para o antigo e para o que tem revisão; a
     * gravação que muda uma fala refaz só a impressão dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo regravado sem mudança reprova.
     */
    @Test
    @DisplayName("rodar de novo sem novidade não regrava o arquivo")
    void rodarSemNovidadeNaoRegrava() throws IOException {
        Path carimbado = dir.resolve("ep.cache.json");
        rodar(carimbado, nova(0, "Hi", "Oi"), nova(1, "Bye", "Tchau"));
        Path antigo = dir.resolve("antigo.cache.json");
        servico.salvar(antigo, ATUAL, List.of(nova(0, "Hi", "Oi"), nova(1, "Bye", "Tchau")));
        Path revisado = dir.resolve("revisado.cache.json");
        rodar(revisado, nova(0, "Hi", "Olá"), nova(1, "Bye", "Tchau"));
        editar(revisado, "\"Olá\"", "\"Oi\"");
        rodar(revisado, nova(0, "Hi", "Oi"), nova(1, "Bye", "Tchau"));

        for (Path arquivo : List.of(carimbado, antigo, revisado)) {
            byte[] antes = Files.readAllBytes(arquivo);
            rodar(arquivo, nova(0, "Hi", "Oi"), nova(1, "Bye", "Tchau"));
            assertArrayEquals(antes, Files.readAllBytes(arquivo), arquivo.toString());
        }
        assertEquals(List.of(AutoriaDaFala.REVISAO_HUMANA, AutoriaDaFala.PROGRAMA), autorias(revisado));

        String impressaoDaOutra = reler(carimbado).get(1).impressao();
        rodar(carimbado, nova(0, "Hi", "Olá"), nova(1, "Bye", "Tchau"));
        assertEquals(List.of(AutoriaDaFala.PROGRAMA, AutoriaDaFala.PROGRAMA), autorias(carimbado));
        assertEquals(impressaoDaOutra, reler(carimbado).get(1).impressao());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as telas de correção do cache também escrevem tradução, e o que elas escrevem é do
     * programa, inclusive o vazio que devolve a fala ao modelo.
     * <p>INVARIANTES DO DOMÍNIO: o valor novo leva a impressão e perde a marca de revisão antiga; o valor igual
     * não muda nada na entrada; os campos que o programa não conhece continuam nela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: marca velha num texto novo, ou campo perdido, reprova.
     */
    @Test
    @DisplayName("a correção do cache carimba o que escreve e não mexe na fala que ficou igual")
    void correcaoDoCacheCarimbaOQueEscreve() throws IOException {
        Path arquivo = dir.resolve("ep.cache.json");
        rodar(arquivo, nova(0, "Hi", "Oi"), nova(1, "Bye", "Tchau"), nova(2, "Go", "Vai"));
        editar(arquivo, "\"Oi\",", "\"E aí\",\n    \"nota\" : \"conferir\",\n    \"origem\" : \"REVISAO_HUMANA\",");
        CacheManutencaoService.DocumentoEditavel doc = manutencao.carregar(arquivo);

        CacheManutencaoService.gravarTraducao((ObjectNode) doc.entradas().get(0), "Olá");
        CacheManutencaoService.gravarTraducao((ObjectNode) doc.entradas().get(1), "");
        String intacta = doc.entradas().get(2).toString();
        CacheManutencaoService.gravarTraducao((ObjectNode) doc.entradas().get(2), "Vai");
        assertEquals(intacta, doc.entradas().get(2).toString());
        ObjectNode revisada = ((ObjectNode) doc.entradas().get(2)).deepCopy().put("origem", "REVISAO_HUMANA");
        revisada.remove("impressao");
        String revisadaAntes = revisada.toString();
        CacheManutencaoService.gravarTraducao(revisada, "Vai");
        assertEquals(revisadaAntes, revisada.toString(), "regravar o mesmo texto não tira a marca de ninguém");
        manutencao.salvarAtomico(doc, manutencao.iniciarSessao(dir, "teste"));

        assertTrue(Files.readString(arquivo).contains("\"nota\" : \"conferir\""));
        assertFalse(Files.readString(arquivo).contains("origem"));
        editar(arquivo, "\"nota\" : \"conferir\",", "");
        assertEquals(List.of(AutoriaDaFala.PROGRAMA, AutoriaDaFala.SEM_TRADUCAO, AutoriaDaFala.PROGRAMA),
            autorias(arquivo));
        editar(arquivo, "\"traduzido\" : \"\"", "\"traduzido\" : \"Até\"");
        assertEquals(AutoriaDaFala.REVISAO_HUMANA, autorias(arquivo).get(1));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o manifesto mostra quantas falas revisadas havia antes e depois de cada gravação,
     * para quem procura uma cópia saber qual ainda tem as revisões.
     * <p>INVARIANTES DO DOMÍNIO: conta a marcada e a reconhecida pela impressão; "+?" aparece quando há fala
     * sem registro, porque ali o número pode ser maior.
     * <p>COMPORTAMENTO EM CASO DE FALHA: contagem errada, ou certeza onde não há registro, reprova.
     */
    @Test
    @DisplayName("o manifesto conta as falas revisadas antes e depois, e diz quando há falas sem registro")
    void manifestoContaAsRevisoes() throws IOException {
        Path arquivo = dir.resolve("ep.cache.json");
        rodar(arquivo, nova(0, "Hi", "Oi"), nova(1, "Bye", "Tchau"));
        editar(arquivo, "\"Oi\"", "\"E aí\"");
        rodar(arquivo, nova(0, "Hi", "E aí"), nova(1, "Bye", "Até logo"));
        rodar(arquivo, nova(0, "Hi", "Olá"), nova(1, "Bye", "Até logo"));

        Path antigo = dir.resolve("antigo.cache.json");
        servico.salvar(antigo, ATUAL, List.of(nova(0, "Hi", "Oi"), nova(1, "Bye", "Tchau")));
        rodar(antigo, nova(0, "Hi", "Oi"), nova(1, "Bye", "Até logo"));

        List<String> colunas = Files.readAllLines(DiretorioBaseKronos.resolver("backups", "traducao-cache",
                "MANIFESTO.tsv")).stream().map(linha -> linha.split("\t"))
            .filter(linha -> linha[3].contains(dir.getFileName().toString()))
            .map(linha -> linha[10] + " " + linha[11]).toList();
        assertEquals(List.of("ausente 0", "1 1", "1 0", "ausente 0+?", "0+? 0+?"), colunas);
    }
}

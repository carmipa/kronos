package org.traducao.projeto.legendasExtracao.infrastructure.adapters;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.legendasExtracao.domain.ExtratorException;
import org.traducao.projeto.legendasExtracao.domain.FaixaLegenda;
import org.traducao.projeto.legendasExtracao.infrastructure.config.ExtratorProperties;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cobre a identificação de faixas de legenda a partir do JSON do
 * {@code mkvmerge --identify}, sem MKVToolNix real: substitui o seam de processo
 * externo ({@code executarIdentificacao}) por saída canônica.
 */
class MkvToolNixAdapterTest {

    private static MkvToolNixAdapter comJson(String json) {
        return new MkvToolNixAdapter(new ExtratorProperties(), new ObjectMapper()) {
            @Override
            protected String executarIdentificacao(Path mkvPath) {
                return json;
            }
        };
    }

    @Test
    void identificaSomenteFaixasDeLegendaComSuasPropriedades() {
        String json = """
            {"tracks":[
              {"id":0,"type":"video","codec":"HEVC","properties":{}},
              {"id":1,"type":"audio","codec":"FLAC","properties":{"language":"jpn"}},
              {"id":2,"type":"subtitles","codec":"SubStationAlpha",
               "properties":{"codec_id":"S_TEXT/ASS","language":"eng","track_name":"Full",
                             "default_track":true,"forced_track":false,"tag_number_of_frames":"3740"}},
              {"id":3,"type":"subtitles","codec":"HDMV PGS",
               "properties":{"codec_id":"S_HDMV/PGS","language":"por","forced_track":true}}
            ]}
            """;

        List<FaixaLegenda> faixas = comJson(json).identificarFaixas(Path.of("ep.mkv"));

        assertEquals(2, faixas.size());

        FaixaLegenda ass = faixas.get(0);
        assertEquals(2, ass.id());
        assertEquals("S_TEXT/ASS", ass.codecId());
        assertEquals("eng", ass.idioma());
        assertEquals("Full", ass.nome());
        assertTrue(ass.isDefault());
        assertFalse(ass.isForced());
        assertEquals(3740, ass.falasDeclaradas());

        FaixaLegenda pgs = faixas.get(1);
        assertEquals("S_HDMV/PGS", pgs.codecId());
        assertEquals("por", pgs.idioma());
        assertTrue(pgs.isForced());
        assertEquals("", pgs.nome()); // track_name ausente
        assertEquals(0, pgs.falasDeclaradas()); // não declarado
    }

    @Test
    void semLegendasRetornaListaVazia() {
        String json = """
            {"tracks":[{"id":0,"type":"video","codec":"H264","properties":{}}]}
            """;
        assertTrue(comJson(json).identificarFaixas(Path.of("raw.mkv")).isEmpty());
    }

    @Test
    void idiomaAusenteCaiEmUnd() {
        String json = """
            {"tracks":[{"id":1,"type":"subtitles","codec":"ASS","properties":{"codec_id":"S_TEXT/ASS"}}]}
            """;
        List<FaixaLegenda> faixas = comJson(json).identificarFaixas(Path.of("x.mkv"));
        assertEquals(1, faixas.size());
        assertEquals("und", faixas.get(0).idioma());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: arquivo que o MKVToolNix não reconhece como vídeo é falha, e não "vídeo sem
     * legenda" (que manda a pessoa procurar legenda queimada na imagem).
     *
     * <p>INVARIANTES DO DOMÍNIO: o mkvmerge responde com código 0 e lista de faixas vazia nos dois casos;
     * o que separa é o campo {@code recognized}. MP4 com nome de MKV é reconhecido e segue valendo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia para o não reconhecido reprova.
     */
    @Test
    void arquivoNaoReconhecidoNaoViraVideoSemLegenda() {
        ExtratorException erro = assertThrows(ExtratorException.class, () -> comJson(
            "{\"container\":{\"recognized\":false,\"supported\":false},\"tracks\":[]}")
            .identificarFaixas(Path.of("x.mkv")));
        assertEquals("O MKVToolNix não reconheceu este arquivo como vídeo.", erro.getMessage());

        assertTrue(comJson("{\"container\":{\"recognized\":true,\"type\":\"QuickTime/MP4\"},\"tracks\":[]}")
            .identificarFaixas(Path.of("x.mkv")).isEmpty());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tela recebe o motivo, e não a saída inteira do mkvextract (num filme real
     * eram 307 avisos e 46 KB, sem dizer o que fazer).
     *
     * <p>INVARIANTES DO DOMÍNIO: código 1 é vídeo com trechos danificados e continua sendo recusa; nos
     * outros vale a linha de erro do programa. O progresso nunca aparece.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: progresso na mensagem, ou erro sem causa, reprova.
     */
    @Test
    void falhaDaExtracaoDizOMotivoSemDespejarASaida() {
        String avisos = "Extraindo faixa 3\r\nProgresso: 0%\rAviso: x.mkv: Erro na estrutura\r\nProgresso: 100%\r\n";
        assertEquals("Vídeo com trechos danificados: a legenda sairia com buracos e não foi gravada. Baixe de "
            + "novo; se for a única cópia que existe, regrave-o no MKVToolNix. O detalhe está no log.",
            MkvToolNixAdapter.motivoDaFalha(1, avisos));

        String erro = "Extraindo faixa 3\r\nProgresso: 5%\rProgresso: 6%\rErro: o disco está cheio.\r\n";
        assertEquals("O mkvextract não conseguiu extrair a legenda: o disco está cheio.",
            MkvToolNixAdapter.motivoDaFalha(2, erro));
        assertEquals("O mkvextract não conseguiu extrair a legenda: código 2, sem explicação.",
            MkvToolNixAdapter.motivoDaFalha(2, "Progresso: 5%\r"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quando o mkvmerge recusa ler o vídeo, a causa que ele escreve chega à tela.
     *
     * <p>INVARIANTES DO DOMÍNIO: a causa vem do campo {@code errors}, só a primeira, numa linha.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: resposta que não é JSON sai com o código, sem exceção nova.
     */
    @Test
    void identificacaoRecusadaDizACausaDoPrograma() {
        MkvToolNixAdapter adaptador = comJson("{}");
        assertEquals("O mkvmerge não conseguiu ler o vídeo: Os cabeçalhos estão incompletos.",
            adaptador.motivoDaIdentificacao(2, "{\"errors\":[\"Os cabeçalhos\\nestão incompletos.\\n\",\"outro\"]}"));
        assertEquals("O mkvmerge não conseguiu ler o vídeo (código 2).", adaptador.motivoDaIdentificacao(2, "quebrou"));
        assertEquals("O mkvmerge não conseguiu ler o vídeo (código 2).", adaptador.motivoDaIdentificacao(2, "{\"errors\":[]}"));
    }

    @Test
    void jsonInvalidoViraExtratorException() {
        assertThrows(ExtratorException.class,
            () -> comJson("nao e json").identificarFaixas(Path.of("x.mkv")));
    }

    @Test
    void suportaApenasMkvEWebm() {
        MkvToolNixAdapter a = comJson("{}");
        assertTrue(a.suporta(Path.of("a.mkv")));
        assertTrue(a.suporta(Path.of("a.webm")));
        assertFalse(a.suporta(Path.of("a.mp4")));
    }
}

package org.traducao.projeto.legenda.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.core.util.ProcessoExternoUtil;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.FaixaUnicaPtBr;
import org.traducao.projeto.legenda.domain.SemLegendaEmPortuguesException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: tira de dentro do vídeo a legenda completa em português, sem pedir o arquivo solto. Quem gera a
 * faixa única e quem a monta no vídeo usam a mesma escolha; se cada um tivesse a sua, a conferência da faixa erraria.
 *
 * <p>INVARIANTES DO DOMÍNIO: o vídeo só é lido. Havendo mais de uma legenda em português, só vale a que o KRONOS nomeou;
 * na dúvida nenhuma é escolhida, porque a errada geraria uma faixa boa do texto errado.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: vídeo sem a legenda é recusado; MKVToolNix ausente, demorado ou com erro deixa o
 * arquivo sem verificar.
 */
@Component
public class LegendaDoVideo {

    private static final Logger log = LoggerFactory.getLogger(LegendaDoVideo.class);
    private static final Map<String, String> EXTENSOES = Map.of("S_TEXT/ASS", ".ass", "S_TEXT/SSA", ".ass", "S_TEXT/UTF8", ".srt");
    private static final Duration PRAZO_PARA_LISTAR = Duration.ofSeconds(60);
    private static final Duration PRAZO_PARA_EXTRAIR = Duration.ofMinutes(5);

    private final String mkvmerge;
    private final String mkvextract;
    private final ObjectMapper json;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe onde estão os dois programas do MKVToolNix.
     * <p>INVARIANTES DO DOMÍNIO: só o nome do programa também serve: aí ele é procurado na instalação padrão e no PATH.
     * <p>COMPORTAMENTO EM CASO DE FALHA: programa que não existe só falha ao ler o primeiro vídeo.
     */
    public LegendaDoVideo(@ConfigProperty(name = "faixa-unica.mkvmerge-path", defaultValue = "mkvmerge") String mkvmerge,
                          @ConfigProperty(name = "faixa-unica.mkvextract-path", defaultValue = "mkvextract") String mkvextract,
                          ObjectMapper json) {
        this.mkvmerge = mkvmerge;
        this.mkvextract = mkvextract;
        this.json = json;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda de texto do vídeo.
     * <p>INVARIANTES DO DOMÍNIO: o número é o que o mkvextract usa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda os dados.
     */
    private record Faixa(int numero, String extensao, String nome, boolean emPortugues) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: entrega a legenda em português do vídeo, como arquivo, a quem vai lê-la.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo só existe durante a leitura; a extensão dele diz o formato da legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link SemLegendaEmPortuguesException} quando a legenda não serve e
     * {@link ArquivoLegendaException} quando não deu para ler. A pasta temporária é apagada nos dois casos.
     */
    public <T> T comLegenda(Path video, Function<Path, T> leitura) {
        Path pasta = null;
        try {
            pasta = Files.createTempDirectory("kronos-legenda-do-video");
            return leitura.apply(extrair(video, pasta));
        } catch (IOException e) {
            throw new ArquivoLegendaException("a pasta temporária não pôde ser criada: " + MotivoDaFalha.doSistema(e), e);
        } finally {
            apagar(pasta);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: extrai a legenda em português do vídeo para a pasta indicada.
     * <p>INVARIANTES DO DOMÍNIO: a extensão do arquivo devolvido diz o formato da legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: as mesmas exceções de {@link #comLegenda}; quem chama apaga a pasta.
     */
    private Path extrair(Path video, Path pasta) {
        Faixa faixa = escolher(legendas(video));
        Path destino = pasta.resolve("legenda" + faixa.extensao());
        ProcessoExternoUtil.Resultado r = rodar(List.of(programa(mkvextract), "tracks", video.toString(),
            faixa.numero() + ":" + destino), PRAZO_PARA_EXTRAIR);
        // Saída 1 é aviso de vídeo danificado: a legenda pode ter vindo cortada.
        if (r.codigoSaida() != 0 || !Files.isRegularFile(destino)) {
            throw semVerificar("a legenda não pôde ser tirada do vídeo: " + ultimaLinha(r));
        }
        return destino;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: apaga a pasta temporária da extração.
     * <p>INVARIANTES DO DOMÍNIO: só a pasta criada nesta leitura.
     * <p>COMPORTAMENTO EM CASO DE FALHA: avisa no log e segue; a legenda já foi lida.
     */
    private static void apagar(Path pasta) {
        if (pasta == null) {
            return;
        }
        try (var conteudo = Files.list(pasta)) {
            for (Path arquivo : conteudo.toList()) {
                Files.delete(arquivo);
            }
            Files.delete(pasta);
        } catch (IOException e) {
            log.warn("A pasta temporária {} não pôde ser apagada", pasta, e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as legendas de texto do vídeo, menos a faixa única que já esteja nele.
     * <p>INVARIANTES DO DOMÍNIO: legenda em imagem não entra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: vídeo que o mkvmerge não reconhece fica sem verificar.
     */
    private List<Faixa> legendas(Path video) {
        ProcessoExternoUtil.Resultado r = rodar(List.of(programa(mkvmerge), "--identification-format", "json",
            "--identify", video.toString()), PRAZO_PARA_LISTAR);
        JsonNode raiz;
        try {
            raiz = json.readTree(r.stdout());
        } catch (IOException e) {
            throw semVerificar("o vídeo não pôde ser lido: " + ultimaLinha(r));
        }
        if (r.codigoSaida() != 0 || !raiz.path("container").path("recognized").asBoolean()) {
            throw semVerificar("o vídeo não pôde ser lido: "
                + raiz.path("errors").path(0).asText("o arquivo não parece ser um vídeo MKV"));
        }
        List<Faixa> faixas = new ArrayList<>();
        for (JsonNode trilha : raiz.path("tracks")) {
            JsonNode dados = trilha.path("properties");
            String extensao = EXTENSOES.get(dados.path("codec_id").asText());
            String nome = dados.path("track_name").asText("").strip();
            if (extensao != null && !nome.equals(FaixaUnicaPtBr.NOME_DA_FAIXA)) {
                faixas.add(new Faixa(trilha.path("id").asInt(), extensao, nome,
                    dados.path("language").asText().equals("por") || dados.path("language_ietf").asText().startsWith("pt")));
            }
        }
        return faixas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide de qual legenda sai a faixa.
     * <p>INVARIANTES DO DOMÍNIO: legenda sem idioma marcado só vale quando é a única; a língua dela é conferida depois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma ou várias possíveis é recusa, com os nomes encontrados.
     */
    private static Faixa escolher(List<Faixa> faixas) {
        if (faixas.isEmpty()) {
            throw recusa("o vídeo não tem legenda de texto");
        }
        List<Faixa> possiveis = faixas.stream().filter(Faixa::emPortugues).toList();
        if (possiveis.isEmpty() && faixas.size() == 1) {
            return faixas.getFirst();
        }
        if (possiveis.size() > 1) {
            List<Faixa> doKronos = possiveis.stream()
                .filter(f -> f.nome().equals(FaixaUnicaPtBr.NOME_DA_LEGENDA_COMPLETA)).toList();
            possiveis = doKronos.isEmpty() ? possiveis : doKronos;
        }
        if (possiveis.size() == 1) {
            return possiveis.getFirst();
        }
        throw recusa(possiveis.isEmpty() ? "nenhuma das " + faixas.size() + " legendas do vídeo está marcada como português"
            : "o vídeo tem mais de uma legenda em português (" + possiveis.stream()
                .map(f -> f.nome().isEmpty() ? "sem nome" : f.nome()).collect(Collectors.joining(", "))
                + "). Indique o arquivo da legenda certa");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: roda um programa do MKVToolNix.
     * <p>INVARIANTES DO DOMÍNIO: o pedido de parada continua valendo depois daqui.
     * <p>COMPORTAMENTO EM CASO DE FALHA: programa ausente, prazo vencido ou parada pedida deixam o arquivo sem verificar.
     */
    private static ProcessoExternoUtil.Resultado rodar(List<String> comando, Duration prazo) {
        try {
            return ProcessoExternoUtil.executar(comando, prazo);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw semVerificar("a operação foi interrompida durante a leitura do vídeo");
        } catch (TimeoutException e) {
            throw semVerificar("o MKVToolNix demorou mais de " + prazo.toSeconds() + " segundos para ler o vídeo");
        } catch (IOException e) {
            throw semVerificar("o MKVToolNix não pôde ser aberto. Confira se ele está instalado. Detalhe: "
                + MotivoDaFalha.doSistema(e));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: onde está o programa nesta máquina.
     * <p>INVARIANTES DO DOMÍNIO: caminho configurado que existe vale antes da instalação padrão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem achar, devolve o configurado, e o sistema o procura no PATH.
     */
    private static String programa(String configurado) {
        for (String raiz : new String[] {System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)")}) {
            if (raiz != null && !Files.isRegularFile(Path.of(configurado))) {
                Path instalado = Path.of(raiz, "MKVToolNix", configurado + ".exe");
                if (Files.isRegularFile(instalado)) {
                    return instalado.toString();
                }
            }
        }
        return configurado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que o programa disse por último, que é onde ele explica o erro.
     * <p>INVARIANTES DO DOMÍNIO: uma linha só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem texto, diz o código de saída.
     */
    private static String ultimaLinha(ProcessoExternoUtil.Resultado r) {
        String saida = new String(r.stdout(), StandardCharsets.UTF_8).strip();
        return saida.isEmpty() ? "código de saída " + r.codigoSaida() : saida.substring(saida.lastIndexOf('\n') + 1).strip();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a recusa de um vídeo cuja legenda não serve.
     * <p>INVARIANTES DO DOMÍNIO: o vídeo foi lido por inteiro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só monta a exceção.
     */
    private static SemLegendaEmPortuguesException recusa(String motivo) {
        return new SemLegendaEmPortuguesException(motivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a falha de leitura, que não diz nada sobre a legenda.
     * <p>INVARIANTES DO DOMÍNIO: nunca sai como recusa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só monta a exceção.
     */
    private static ArquivoLegendaException semVerificar(String motivo) {
        return new ArquivoLegendaException(motivo);
    }
}

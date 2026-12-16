package org.traducao.projeto.traducaoCorrige.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.core.io.DiretorioBaseKronos;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.traducaoCorrige.domain.ports.SituacaoDoEpisodioPort;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: lê do disco a última legenda de um episódio e o registro das falas que a tradução não resolveu, para a
 * tela mostrar em que momento cada fala aparece e por que ficou sem tradução.
 *
 * <p>INVARIANTES DO DOMÍNIO: não grava nada. A frase que as versões antigas escreviam em toda fala sem tradução não é um motivo,
 * e não é mostrada como se fosse.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo que não existe ou não abre vale como não sabido, com a causa no log.
 */
@Component
public class SituacaoDoEpisodioNoDisco implements SituacaoDoEpisodioPort {

    private static final Logger log = LoggerFactory.getLogger(SituacaoDoEpisodioNoDisco.class);

    private static final Pattern INDICE = Pattern.compile("^\\{\"indice\":(\\d+),");
    private static final Pattern HORA = Pattern.compile("^\\d+:\\d\\d:\\d\\d");
    private static final String SEM_CAUSA = "sem traducao aproveitavel";

    private final LeitorLegendaAss leitorAss;
    private final LeitorLegendaSrt leitorSrt;
    private final ObjectMapper json;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem lê cada formato.
     * <p>INVARIANTES DO DOMÍNIO: guarda as referências recebidas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação.
     */
    public SituacaoDoEpisodioNoDisco(LeitorLegendaAss leitorAss, LeitorLegendaSrt leitorSrt, ObjectMapper json) {
        this.leitorAss = leitorAss;
        this.leitorSrt = leitorSrt;
        this.json = json;
    }

    /** {@inheritDoc} */
    @Override
    public boolean parouNaParcial(Path arquivoCache) {
        return RegistrosDaPublicacao.ultima(arquivoCache).map(RegistrosDaPublicacao.Ultima::parcial).orElse(false);
    }

    /** {@inheritDoc} */
    @Override
    public Map<Integer, FalaPublicada> falasDaUltimaLegenda(Path arquivoCache) {
        RegistrosDaPublicacao.Ultima ultima = RegistrosDaPublicacao.ultima(arquivoCache).orElse(null);
        DocumentoLegenda registrada = ultima == null ? null : ler(ultima.registro());
        if (registrada == null) {
            return Map.of();
        }
        DocumentoLegenda naPasta = ultima.legenda() == null || !Files.isRegularFile(ultima.legenda())
            ? null : ler(ultima.legenda());
        return falas(naPasta != null && naPasta.eventos().size() == registrada.eventos().size() ? naPasta : registrada);
    }

    /** {@inheritDoc} */
    @Override
    public Map<Integer, FalaPublicada> falasComoForamPublicadas(Path arquivoCache) {
        return RegistrosDaPublicacao.ultima(arquivoCache).map(ultima -> falas(ler(ultima.registro()))).orElse(Map.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas de uma legenda, cada uma no lugar dela.
     * <p>INVARIANTES DO DOMÍNIO: só diálogo com texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda que não abriu devolve vazio.
     */
    private static Map<Integer, FalaPublicada> falas(DocumentoLegenda legenda) {
        Map<Integer, FalaPublicada> falas = new HashMap<>();
        if (legenda == null) {
            return falas;
        }
        legenda.eventos().stream().filter(evento -> evento.isDialogo() && evento.temTexto())
            .forEach(evento -> falas.put(evento.indice(), new FalaPublicada(evento.estilo(), evento.texto())));
        return falas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: abre uma legenda pelo tipo dela.
     * <p>INVARIANTES DO DOMÍNIO: usa os leitores que a tradução usa, para a fala ter a mesma posição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a que não abre devolve nulo, com a causa no log.
     */
    private DocumentoLegenda ler(Path legenda) {
        try {
            return legenda.getFileName().toString().endsWith(".srt") ? leitorSrt.ler(legenda) : leitorAss.ler(legenda);
        } catch (RuntimeException naoAbriu) {
            log.warn("Legenda {} não lida para a lista de falas sem tradução: {}", legenda, naoAbriu.getMessage());
            return null;
        }
    }

    /** {@inheritDoc} */
    @Override
    public Map<Integer, FalaRegistrada> falasRegistradas(Path arquivoCache, Set<Integer> falas) {
        Path registro = DiretorioBaseKronos.resolver("logs", "falas-nao-traduzidas",
            arquivoCache.toAbsolutePath().getParent().getFileName().toString(),
            RegistrosDaPublicacao.nomeDaLegenda(arquivoCache) + ".jsonl");
        if (!Files.isRegularFile(registro)) {
            return Map.of();
        }
        Map<Integer, FalaRegistrada> achadas = new HashMap<>();
        try (BufferedReader linhas = Files.newBufferedReader(registro)) {
            for (String linha = linhas.readLine(); linha != null; linha = linhas.readLine()) {
                Matcher indice = INDICE.matcher(linha);
                if (indice.find() && falas.contains(Integer.valueOf(indice.group(1)))) {
                    JsonNode fala = json.readTree(linha);
                    String detalhe = fala.path("detalhe").asText("");
                    boolean temCausa = "PENDENTE".equals(fala.path("motivo").asText()) && !detalhe.isBlank()
                        && !detalhe.startsWith(SEM_CAUSA);
                    Matcher hora = HORA.matcher(fala.path("instante").asText(""));
                    achadas.put(fala.path("indice").asInt(),
                        new FalaRegistrada(hora.find() ? hora.group() : null, temCausa ? detalhe : null));
                }
            }
        } catch (IOException | UncheckedIOException | NumberFormatException naoAbriu) {
            log.warn("Registro {} não lido para a lista de falas sem tradução: {}", registro, naoAbriu.getMessage());
        }
        return achadas;
    }
}

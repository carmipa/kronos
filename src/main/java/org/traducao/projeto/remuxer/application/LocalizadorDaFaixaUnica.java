package org.traducao.projeto.remuxer.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.traducao.projeto.core.io.ArquivosDaPasta;
import org.traducao.projeto.core.io.MotivoDaFalha;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.FaixaUnicaPtBr;
import org.traducao.projeto.legenda.domain.ImpressaoDasFalas;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.remuxer.domain.FaixaUnicaPendenteException;
import org.traducao.projeto.remuxer.domain.FaixaUnicaPendenteException.Situacao;
import org.traducao.projeto.remuxer.domain.PastaDeLegendaDoRemux;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: acha, entre as faixas pt_br_unica já geradas, a que saiu da legenda que vai para o vídeo.
 *
 * <p>INVARIANTES DO DOMÍNIO: a faixa é reconhecida pela marca da legenda de onde saiu, nunca só pelo nome do arquivo. O
 * nome serve para explicar por que ela não entrou.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: sem a faixa certa, lança {@link FaixaUnicaPendenteException} com o que fazer.
 */
@Service
public class LocalizadorDaFaixaUnica {

    private static final Logger log = LoggerFactory.getLogger(LocalizadorDaFaixaUnica.class);
    private static final String COMO_RESOLVER = " Gere a faixa na tela 1.6 Faixa Única para TV e rode de novo.";

    private final LeitorLegendaAss ass;
    private final LeitorLegendaSrt srt;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe os leitores de legenda do KRONOS.
     * <p>INVARIANTES DO DOMÍNIO: são os mesmos de quem gera a faixa; com outros, a marca não bateria.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo só falha no primeiro uso.
     */
    public LocalizadorDaFaixaUnica(LeitorLegendaAss ass, LeitorLegendaSrt srt) {
        this.ass = ass;
        this.srt = srt;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as faixas encontradas, lidas uma vez só por lote.
     * <p>INVARIANTES DO DOMÍNIO: nomes em minúsculas. Faixa que não pôde ser lida fica com o motivo, à parte.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só guarda os dados.
     */
    public record FaixasProntas(Map<String, Path> porLegenda, Set<String> nomes, Map<String, String> semLeitura,
                                List<String> pastasComErro) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: onde a tela 1.6 pode ter gravado as faixas destes vídeos.
     * <p>INVARIANTES DO DOMÍNIO: só pastas com o nome reservado para as faixas, dentro ou ao lado dos vídeos, das
     * legendas e da pasta padrão da tradução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não existe fica de fora depois, na leitura.
     */
    public static List<Path> pastasHabituais(Path videos, Path legendas) {
        List<Path> pastas = new ArrayList<>();
        for (Path base : new Path[] {legendas, videos}) {
            if (base != null) {
                Path absoluta = base.toAbsolutePath().normalize();
                pastas.add(absoluta.resolve(FaixaUnicaPtBr.PASTA));
                pastas.add(absoluta.resolve(PastaDeLegendaDoRemux.PADRAO).resolve(FaixaUnicaPtBr.PASTA));
                if (absoluta.getParent() != null) {
                    pastas.add(absoluta.resolveSibling(FaixaUnicaPtBr.PASTA));
                    pastas.add(absoluta.resolveSibling(PastaDeLegendaDoRemux.PADRAO).resolve(FaixaUnicaPtBr.PASTA));
                }
            }
        }
        return pastas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê as faixas que estão nas pastas indicadas e nas subpastas.
     * <p>INVARIANTES DO DOMÍNIO: faixa sem fala nenhuma conta como não lida. Cada pasta é lida uma vez.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo ou pasta ilegível não interrompe; o motivo fica guardado.
     */
    public FaixasProntas ler(Collection<Path> pastas) {
        FaixasProntas prontas = new FaixasProntas(new HashMap<>(), new HashSet<>(), new HashMap<>(), new ArrayList<>());
        Set<Path> arquivos = new LinkedHashSet<>();
        for (Path pasta : new LinkedHashSet<>(pastas)) {
            if (!Files.isDirectory(pasta)) {
                continue;
            }
            try {
                ArquivosDaPasta achados = ArquivosDaPasta.sob(pasta);
                achados.arquivos().stream().filter(a -> nome(a).endsWith(FaixaUnicaPtBr.SUFIXO)).forEach(arquivos::add);
                achados.naoAbriram().forEach(p -> prontas.pastasComErro().add(p.toString()));
            } catch (IOException e) {
                prontas.pastasComErro().add(MotivoDaFalha.aoLerPasta(pasta, e));
            }
        }
        for (Path arquivo : arquivos) {
            prontas.nomes().add(nome(arquivo));
            try {
                DocumentoLegenda faixa = ass.ler(arquivo);
                if (faixa.eventos().stream().noneMatch(EventoLegenda::isDialogo)) {
                    prontas.semLeitura().put(nome(arquivo), "o arquivo não tem nenhuma fala");
                } else {
                    FaixaUnicaPtBr.impressaoDaOrigem(faixa.cabecalho())
                        .ifPresent(origem -> prontas.porLegenda().putIfAbsent(origem, arquivo));
                }
            } catch (RuntimeException e) {
                log.warn("A faixa única {} não pôde ser lida", arquivo, e);
                prontas.semLeitura().put(nome(arquivo), MotivoDaFalha.doSistema(e));
            }
        }
        return prontas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a faixa que saiu desta legenda.
     * <p>INVARIANTES DO DOMÍNIO: as fontes são a legenda e o vídeo, cujos nomes a faixa pode ter herdado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link FaixaUnicaPendenteException}: velha, ilegível ou inexistente.
     */
    public Path exigir(FaixasProntas prontas, DocumentoLegenda legenda, Path... fontes) {
        Path pronta = prontas.porLegenda().get(ImpressaoDasFalas.de(legenda));
        if (pronta != null) {
            return pronta;
        }
        List<String> nomes = Stream.of(fontes).map(f -> FaixaUnicaPtBr.nomeDoArquivo(f.getFileName().toString())).toList();
        for (String nome : nomes) {
            String motivo = prontas.semLeitura().get(nome.toLowerCase(Locale.ROOT));
            if (motivo != null) {
                throw new FaixaUnicaPendenteException(Situacao.NAO_VERIFICADA,
                    "A faixa " + nome + " não pôde ser lida: " + motivo + "." + COMO_RESOLVER);
            }
        }
        for (String nome : nomes) {
            if (prontas.nomes().contains(nome.toLowerCase(Locale.ROOT))) {
                throw new FaixaUnicaPendenteException(Situacao.DESATUALIZADA,
                    "A faixa " + nome + " foi feita de outra versão da legenda." + COMO_RESOLVER);
            }
        }
        if (!prontas.pastasComErro().isEmpty()) {
            throw new FaixaUnicaPendenteException(Situacao.NAO_VERIFICADA,
                "Não deu para procurar a faixa única: " + prontas.pastasComErro().getFirst());
        }
        if (!prontas.nomes().isEmpty()) {
            throw new FaixaUnicaPendenteException(Situacao.AUSENTE, "Foram achadas " + prontas.nomes().size()
                + " faixa(s) " + FaixaUnicaPtBr.NOME_DA_FAIXA + ", mas nenhuma foi feita desta legenda: o texto ou os tempos"
                + " são outros. Gere a faixa na tela 1.6 Faixa Única para TV a partir desta mesma legenda e rode de novo.");
        }
        throw new FaixaUnicaPendenteException(Situacao.AUSENTE, "A faixa " + FaixaUnicaPtBr.NOME_DA_FAIXA
            + " deste episódio ainda não existe." + COMO_RESOLVER);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê a legenda completa, para comparar com a marca da faixa.
     * <p>INVARIANTES DO DOMÍNIO: o formato vem da extensão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda ilegível deixa a faixa sem verificar.
     */
    public DocumentoLegenda legenda(Path arquivo) {
        try {
            return nome(arquivo).endsWith(".srt") ? srt.ler(arquivo) : ass.ler(arquivo);
        } catch (RuntimeException e) {
            log.warn("A legenda {} não pôde ser lida para conferir a faixa única", arquivo, e);
            throw new FaixaUnicaPendenteException(Situacao.NAO_VERIFICADA,
                "A legenda não pôde ser lida para conferir a faixa única: " + MotivoDaFalha.doSistema(e));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do arquivo para comparar.
     * <p>INVARIANTES DO DOMÍNIO: em minúsculas, como o Windows trata.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String nome(Path arquivo) {
        return arquivo.getFileName().toString().toLowerCase(Locale.ROOT);
    }
}

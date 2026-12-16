package org.traducao.projeto.traducao.application;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.traducao.projeto.cachetraducao.domain.AutoriaDaFala;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService;
import org.traducao.projeto.cachetraducao.infrastructure.CacheManutencaoService.DocumentoEditavel;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.CarimboCabecalhoLegenda;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaSrt;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.qualidadeTraducao.application.RemovedorItalico;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCase.OrigemDaFala;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: quando a última fala que faltava é traduzida por uma pessoa, a legenda final já pode sair. Este caso de
 * uso a monta com o cache e com a cópia da última legenda publicada, sem modelo, sem a legenda em inglês e sem refazer fala
 * pronta.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Com uma fala sem tradução no cache, não sai legenda final.</li>
 *   <li>O cache não é alterado, e a legenda parcial também não. O que alguém mudou direto na legenda continua valendo, porque
 *       quem grava é {@link PublicadorLegendaMescla}, com as mesmas regras da tradução.</li>
 *   <li>A fala sai como a tradução a publicaria: quem cuida disso nos dois casos é {@link SaidaNaLegenda}.</li>
 *   <li>O texto de uma pessoa no cache sempre entra. O do programa só entra se o cache foi mudado depois da última publicação:
 *       uma entrada mais velha que difere dela é um texto que a legenda já tinha trocado por outro.</li>
 *   <li>Cada tradução cai na fala dela: toda entrada do cache tem de ter o seu lugar na legenda, com o mesmo estilo, e os textos
 *       não podem estar deslocados. Na dúvida, nada é gravado.</li>
 *   <li>A legenda só é gravada na pasta em que a última ainda está.</li>
 * </ul>
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: o que impede a legenda vem em {@link Resultado#situacao()}, com nada gravado; arquivo que
 * não abre ou disco que recusa lança, como em {@link #gerar}.
 */
@Service
public class GerarLegendaDoCacheUseCase {

    /**
     * Quantas falas com o texto de outra fazem o cache e a legenda serem de versões diferentes do episódio. Nos 217 caches com
     * registro, medidos em 16/12/2026, a maior conta é 1.
     */
    static final int DESLOCADAS = 5;

    private final CacheManutencaoService manutencao;
    private final LeitorLegendaAss leitorAss;
    private final LeitorLegendaSrt leitorSrt;
    private final RemovedorItalico removedorItalico;
    private final PublicadorLegendaMescla publicador;
    private final ResolvedorSaidaLegenda saidas = new ResolvedorSaidaLegenda();

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem lê o cache e as legendas e o que a publicação usa.
     * <p>INVARIANTES DO DOMÍNIO: não recebe o modelo: este caminho não traduz nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: dependência ausente impede a criação.
     */
    public GerarLegendaDoCacheUseCase(CacheManutencaoService manutencao, LeitorLegendaAss leitorAss,
            LeitorLegendaSrt leitorSrt, EscritorLegendaAss escritorAss, EscritorLegendaSrt escritorSrt,
            ConsoleUILogger uiLogger, PoliticaBackupTraducao politicaBackup, RemovedorItalico removedorItalico) {
        this.manutencao = manutencao;
        this.leitorAss = leitorAss;
        this.leitorSrt = leitorSrt;
        this.removedorItalico = removedorItalico;
        this.publicador = new PublicadorLegendaMescla(leitorAss, leitorSrt, escritorAss, escritorSrt, uiLogger, politicaBackup);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que aconteceu com o pedido, para a tela dizer o que fazer em seguida.
     * <p>INVARIANTES DO DOMÍNIO: só {@link #GERADA} grava alguma coisa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; tipo fechado.
     */
    public enum Situacao {
        GERADA,
        /** O cache ainda tem fala sem tradução. */
        FALTAM_FALAS,
        /** Não há cópia da última legenda, ou ela é antiga e não diz em que pasta a legenda está. */
        SEM_COPIA,
        /** A última legenda não está mais onde foi gravada: disco desligado, ou arquivo movido ou apagado. */
        LEGENDA_FORA,
        /** A cópia da última legenda é de outra versão do episódio. */
        NAO_CORRESPONDE
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o desfecho, com o que a tela mostra.
     * <p>INVARIANTES DO DOMÍNIO: {@code legenda} é a final gerada ou, em {@link Situacao#LEGENDA_FORA}, a que falta; nos outros
     * casos é nula.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só carrega os valores.
     *
     * @param faltam falas sem tradução; a repetida conta uma vez
     * @param comOutroTexto falas que a pessoa escreveu no cache e que na legenda têm outro texto, mudado direto nela
     * @param avisos o que pede a atenção de uma pessoa
     */
    public record Resultado(Situacao situacao, String legenda, int faltam, int comOutroTexto, List<String> avisos) {

        /**
         * PROPÓSITO DE NEGÓCIO: o desfecho em que nada foi gravado.
         * <p>INVARIANTES DO DOMÍNIO: sem aviso e sem fala em disputa.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        private static Resultado de(Situacao situacao, Path legenda, int faltam) {
            return new Resultado(situacao, legenda == null ? null : legenda.toString(), faltam, 0, List.of());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: gera a legenda final de um episódio.
     * <p>INVARIANTES DO DOMÍNIO: ver a classe. Repetir com tudo igual não grava de novo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo que não é cache desta pasta lança {@link IllegalArgumentException}; cache que
     * não abre, {@link IOException}; legenda que não abre ou não grava,
     * {@link ArquivoLegendaException}, com a anterior no lugar.
     *
     * @param cache o caminho do cache, a partir da pasta
     */
    public Resultado gerar(Path raizCache, String cache) throws IOException {
        Path arquivo = manutencao.cacheDaPasta(raizCache, cache);
        DocumentoEditavel documento = manutencao.carregar(arquivo);
        int faltam = (int) documento.entradas().valueStream().filter(GerarLegendaDoCacheUseCase::semTraducao)
            .map(entrada -> entrada.path("original").asText()).distinct().count();
        if (faltam > 0) {
            return Resultado.de(Situacao.FALTAM_FALAS, null, faltam);
        }
        RegistrosDaPublicacao.Ultima ultima = RegistrosDaPublicacao.ultima(arquivo).orElse(null);
        if (ultima == null || ultima.legenda() == null) {
            return Resultado.de(Situacao.SEM_COPIA, null, 0);
        }
        if (!Files.isRegularFile(ultima.legenda())) {
            return Resultado.de(Situacao.LEGENDA_FORA, ultima.legenda(), 0);
        }
        String extensao = saidas.extensaoLegenda(ultima.registro().getFileName().toString());
        boolean ehSrt = extensao.equals(".srt");
        Map<Integer, JsonNode> entradas = documento.entradas().valueStream()
            .collect(Collectors.toMap(entrada -> entrada.path("indice").asInt(-1), entrada -> entrada, (a, b) -> b));
        DocumentoLegenda publicada = ler(ultima.registro(), ehSrt);
        SaidaNaLegenda saida = new SaidaNaLegenda(removedorItalico);
        if (entradas.size() != documento.entradas().size() || !corresponde(publicada, entradas, saida, ehSrt)) {
            return Resultado.de(Situacao.NAO_CORRESPONDE, null, 0);
        }

        Path destino = ultima.legenda().resolveSibling(RegistrosDaPublicacao.nomeDaLegenda(arquivo) + extensao);
        Map<Integer, String> textos = textos(publicada, entradas, saida,
            RegistrosDaPublicacao.maisNovoQue(arquivo, ultima));
        Map<Integer, OrigemDaFala> origens = new HashMap<>();
        entradas.forEach((indice, entrada) -> origens.put(indice,
            daPessoa(entrada) ? OrigemDaFala.REVISAO_DE_PESSOA : OrigemDaFala.ENTRADA_DO_CACHE));
        List<String> avisos = new ArrayList<>();
        PublicadorLegendaMescla.ResultadoPublicacao publicacao = publicador.publicar(destino,
            montar(publicada, entradas, textos, saida, origens), ehSrt, false, avisos, arquivo, origens);
        int comOutroTexto = conferir(destino, ehSrt, entradas, textos, saida, publicacao, avisos);
        return new Resultado(Situacao.GERADA, destino.toString(), 0, comOutroTexto, avisos);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê uma legenda ou a cópia registrada dela, no formato do episódio.
     * <p>INVARIANTES DO DOMÍNIO: só lê.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga o erro do leitor.
     */
    private DocumentoLegenda ler(Path legenda, boolean ehSrt) {
        return ehSrt ? leitorSrt.ler(legenda) : leitorAss.ler(legenda);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a entrada espera tradução.
     * <p>INVARIANTES DO DOMÍNIO: tradução em branco de uma fala com texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean semTraducao(JsonNode entrada) {
        return entrada.path("traduzido").asText("").isBlank() && !entrada.path("original").asText("").isBlank();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se foi uma pessoa que escreveu a tradução da entrada.
     * <p>INVARIANTES DO DOMÍNIO: quem decide é {@link AutoriaDaFala}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean daPessoa(JsonNode entrada) {
        return AutoriaDaFala.de(entrada.path("original").asText(), entrada.path("traduzido").asText(),
            entrada.path("origem").textValue(), entrada.path("impressao").textValue()).revisao();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o cache e a cópia da legenda são da mesma versão do episódio.
     * <p>INVARIANTES DO DOMÍNIO: toda entrada tem a fala dela, no mesmo estilo. Se uma linha entrou ou saiu no meio, dali em
     * diante cada texto do cache está na legenda em outro lugar: é isso que denuncia o deslocamento. A fala que saiu em inglês
     * não entra na conta: a tradução dela é nova, e pode repetir a de outra.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private boolean corresponde(DocumentoLegenda publicada, Map<Integer, JsonNode> entradas, SaidaNaLegenda saida,
            boolean ehSrt) {
        Set<String> naLegenda = publicada.eventos().stream().map(EventoLegenda::texto).collect(Collectors.toSet());
        Set<Integer> comLugar = new HashSet<>();
        int deslocadas = 0;
        for (EventoLegenda fala : publicada.eventos()) {
            JsonNode entrada = entradas.get(fala.indice());
            if (entrada == null || !fala.isDialogo() || !Objects.equals(fala.estilo(), entrada.path("estilo").textValue())) {
                continue;
            }
            comLugar.add(fala.indice());
            String doCache = saida.noDisco(entrada.path("traduzido").asText(), ehSrt);
            if (!doCache.equals(fala.texto()) && naLegenda.contains(doCache)
                    && !saida.noDisco(entrada.path("original").asText(), ehSrt).equals(fala.texto())) {
                deslocadas++;
            }
        }
        return comLugar.size() == entradas.size() && deslocadas < DESLOCADAS;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto de cada fala traduzida na legenda nova.
     * <p>INVARIANTES DO DOMÍNIO: o da pessoa é o do cache; o do programa, só quando o cache é mais novo que a legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; a correspondência já foi conferida.
     */
    private Map<Integer, String> textos(DocumentoLegenda publicada, Map<Integer, JsonNode> entradas,
            SaidaNaLegenda saida, boolean cacheMaisNovo) {
        Map<Integer, String> textos = new HashMap<>();
        for (EventoLegenda fala : publicada.eventos()) {
            JsonNode entrada = entradas.get(fala.indice());
            if (entrada != null) {
                textos.put(fala.indice(), cacheMaisNovo || daPessoa(entrada)
                    ? saida.texto(entrada.path("traduzido").asText()) : fala.texto());
            }
        }
        return textos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta a legenda nova sobre a última publicada.
     * <p>INVARIANTES DO DOMÍNIO: o que não está no cache fica como foi publicado, menos o quadro de transição, que segue a fala
     * que copia e entra em {@code origens} com a origem dela: ele pode estar em inglês, ou com a tradução de antes. O cabeçalho
     * deixa de dizer que há falas pendentes e conta os quadros de novo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private DocumentoLegenda montar(DocumentoLegenda publicada, Map<Integer, JsonNode> entradas, Map<Integer, String> textos,
            SaidaNaLegenda saida, Map<Integer, OrigemDaFala> origens) {
        for (EventoLegenda fala : publicada.eventos()) {
            JsonNode entrada = entradas.get(fala.indice());
            if (entrada != null && entrada.path("original").asText().indexOf('{') < 0) {
                saida.fala(fala, textos.get(fala.indice()));
                saida.fala(fala.comTexto(entrada.path("original").asText()), textos.get(fala.indice()));
            }
        }
        List<EventoLegenda> eventos = new ArrayList<>();
        for (EventoLegenda evento : publicada.eventos()) {
            String texto = textos.get(evento.indice());
            Optional<SaidaNaLegenda.Quadro> quadro = texto == null ? saida.quadro(evento) : Optional.empty();
            quadro.ifPresent(copia -> origens.put(evento.indice(), origens.get(copia.fala())));
            eventos.add(texto != null ? evento.comTexto(texto) : quadro.map(SaidaNaLegenda.Quadro::evento).orElse(evento));
        }
        List<String> carimbo = new ArrayList<>(publicada.cabecalho().lines()
            .filter(linha -> linha.startsWith(CarimboCabecalhoLegenda.PREFIXO))
            .filter(linha -> !linha.startsWith(CarimboCabecalhoLegenda.PREFIXO + "pendentes:"))
            .filter(linha -> !linha.startsWith(CarimboCabecalhoLegenda.PREFIXO + SaidaNaLegenda.CARIMBO_DOS_QUADROS)).toList());
        if (!carimbo.isEmpty()) {
            saida.carimboDosQuadros().ifPresent(quadros -> carimbo.add(1, quadros));
        }
        return new DocumentoLegenda(CarimboCabecalhoLegenda.aplicar(publicada.cabecalho(), carimbo), eventos,
            publicada.quebraDeLinha(), publicada.comBom());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: relê a legenda gravada e confere cada fala.
     * <p>INVARIANTES DO DOMÍNIO: a fala que alguém mudou na legenda pode ter outro texto, e só é contada quando a pessoa também
     * escreveu uma tradução para ela no cache: são dois textos dela, e ela precisa saber qual ficou. Qualquer outra diferença é
     * aviso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo que não abre, como a diferença, vai para {@code avisos}: a legenda já saiu.
     *
     * @return quantas falas escritas pela pessoa ficaram com o texto que já estava na legenda
     */
    private int conferir(Path destino, boolean ehSrt, Map<Integer, JsonNode> entradas, Map<Integer, String> textos,
            SaidaNaLegenda saida, PublicadorLegendaMescla.ResultadoPublicacao publicacao, List<String> avisos) {
        Map<Integer, String> gravadas = new HashMap<>();
        try {
            ler(destino, ehSrt).eventos().forEach(fala -> gravadas.put(fala.indice(), fala.texto()));
        } catch (ArquivoLegendaException naoAbriu) {
            avisos.add(destino.getFileName() + ": a legenda foi gravada, mas não consegui abri-la para conferir ("
                + naoAbriu.getMessage() + "). Abra e confira.");
            return 0;
        }
        List<Integer> diferentes = textos.keySet().stream().sorted().filter(indice -> !saida.noDisco(textos.get(indice), ehSrt)
            .equals(gravadas.get(publicacao.lugarDe(indice)))).toList();
        long foraDoEsperado = diferentes.stream().filter(indice -> !publicacao.preservadasDoArquivo().contains(indice)).count();
        if (foraDoEsperado > 0) {
            avisos.add(destino.getFileName() + ": " + foraDoEsperado + " fala(s) ficaram no arquivo com um texto diferente do que"
                + " devia ter sido gravado. Confira a legenda.");
        }
        return (int) diferentes.stream().filter(publicacao.preservadasDoArquivo()::contains)
            .filter(indice -> daPessoa(entradas.get(indice))).count();
    }
}

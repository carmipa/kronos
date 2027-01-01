package org.traducao.projeto.faixaUnica.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.traducao.projeto.core.execucao.RodadaAtual;
import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.util.DuracaoUtil;
import org.traducao.projeto.faixaUnica.domain.EstadoDaFaixa;
import org.traducao.projeto.faixaUnica.domain.FatiaDaFaixa;
import org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase;
import org.traducao.projeto.faixaUnica.domain.PapelDaFala;
import org.traducao.projeto.faixaUnica.domain.RelatorioDaFaixa;
import org.traducao.projeto.faixaUnica.domain.ResultadoDaFaixa;
import org.traducao.projeto.faixaUnica.domain.Selecao;
import org.traducao.projeto.faixaUnica.domain.exceptions.FaixaUnicaException;
import org.traducao.projeto.faixaUnica.domain.ports.ConsoleFaixaPort;
import org.traducao.projeto.faixaUnica.domain.ports.FonteDaLegendaPort;
import org.traducao.projeto.faixaUnica.domain.ports.IdiomaDaFrasePort;
import org.traducao.projeto.faixaUnica.domain.ports.SaidaDaFaixaPort;
import org.traducao.projeto.faixaUnica.domain.ports.TelemetriaFaixaPort;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.domain.CarimboCabecalhoLegenda;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.FaixaUnicaPtBr;
import org.traducao.projeto.legenda.domain.ImpressaoDasFalas;
import org.traducao.projeto.legenda.domain.JanelaDoEvento;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: gera, para cada legenda em português de uma pasta, a faixa única para televisores que se perdem
 * com duas legendas ao mesmo tempo. A legenda completa continua como está: esta é uma faixa a mais.
 *
 * <p>INVARIANTES DO DOMÍNIO: examinar nunca grava. Gerar só dá o nome definitivo à faixa depois de relê-la do disco e
 * conferi-la contra a origem. Repetir sobre uma origem que não mudou não regrava nada.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: cada arquivo termina num {@link EstadoDaFaixa} com o motivo, e a falha de um não para
 * os outros. Pasta inválida lança {@link FaixaUnicaException} antes de qualquer gravação.
 */
@Service
public class GerarFaixaUnicaUseCase {

    private static final Logger log = LoggerFactory.getLogger(GerarFaixaUnicaUseCase.class);
    private static final String REGUA = "=".repeat(72);
    /** Nas legendas traduzidas, 92% das frases ou mais saem como português; nas originais, no máximo 29%. */
    private static final double PARTE_EM_PORTUGUES = 0.60;
    /** O que o televisor mostrou inteiro na menor letra. */
    private static final int LINHAS_NA_TELA = 6;
    private static final int EXEMPLOS = 3;
    /** Nas 1.333 legendas traduzidas medidas, no máximo 3,6% das falas têm jeito de inglês, e são nomes próprios. */
    private static final double PARTE_EM_INGLES = 0.05;

    private final FonteDaLegendaPort fonte;
    private final SaidaDaFaixaPort gravador;
    private final IdiomaDaFrasePort dicionario;
    private final ConsoleFaixaPort console;
    private final TelemetriaFaixaPort telemetria;
    private final SeletorDeFalas seletor;
    private final MontadorDeTempos montador = new MontadorDeTempos();
    private final EscritaDaFaixa escrita = new EscritaDaFaixa();
    private final ConferenciaDaFaixa conferencia;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe de onde ler, onde gravar e quem reconhece a língua e a letra cantada.
     * <p>INVARIANTES DO DOMÍNIO: a escolha das falas e a conferência são peças separadas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo só falha no primeiro uso.
     */
    public GerarFaixaUnicaUseCase(FonteDaLegendaPort fonte, SaidaDaFaixaPort gravador, IdiomaDaFrasePort dicionario,
                                  ConsoleFaixaPort console, TelemetriaFaixaPort telemetria,
                                  DetectorEfeitoKaraokeService detector) {
        this.fonte = fonte;
        this.gravador = gravador;
        this.dicionario = dicionario;
        this.console = console;
        this.telemetria = telemetria;
        this.seletor = new SeletorDeFalas(detector);
        this.conferencia = new ConferenciaDaFaixa(detector);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pasta das faixas quando a pessoa não escolhe outra.
     * <p>INVARIANTES DO DOMÍNIO: fica dentro da pasta de entrada, ou ao lado do arquivo indicado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    public static Path pastaDeSaida(Path entrada) {
        Path pasta = Files.isRegularFile(entrada) ? entrada.toAbsolutePath().getParent() : entrada;
        return pasta.resolve(FaixaUnicaPtBr.PASTA);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra como cada arquivo terminaria, sem gravar.
     * <p>INVARIANTES DO DOMÍNIO: faz todo o caminho de gerar, menos a gravação, e olha a mesma pasta de saída.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta inválida ou sem legendas lança {@link FaixaUnicaException}.
     */
    public RelatorioDaFaixa examinar(Path entrada, Path saida) {
        return percorrer(entrada, saida, false);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: gera e grava as faixas.
     * <p>INVARIANTES DO DOMÍNIO: as subpastas da entrada se repetem na saída; a origem nunca é alterada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: saída igual à entrada, pasta inválida ou sem legendas lança
     * {@link FaixaUnicaException} antes de gravar.
     */
    public RelatorioDaFaixa gerar(Path entrada, Path saida) {
        Path pasta = Files.isRegularFile(entrada) ? entrada.toAbsolutePath().getParent() : entrada.toAbsolutePath();
        if (pasta.normalize().equals(saida.toAbsolutePath().normalize())) {
            throw new FaixaUnicaException(EstadoDaFaixa.RECUSADA,
                "A pasta de saída é a mesma da entrada. Escolha outra, para as duas legendas não se misturarem.");
        }
        return percorrer(entrada, saida, true);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: trata os arquivos da pasta um a um e dá o resumo.
     * <p>INVARIANTES DO DOMÍNIO: todo arquivo encontrado aparece no relatório ou na conta dos não tratados.
     * <p>COMPORTAMENTO EM CASO DE FALHA: a falha de um arquivo vira resultado dele.
     */
    private RelatorioDaFaixa percorrer(Path entrada, Path saida, boolean gravar) {
        long inicio = System.currentTimeMillis();
        List<Path> arquivos = fonte.arquivos(entrada).stream().filter(a -> !faixaDaSaida(a, saida)).toList();
        if (arquivos.isEmpty()) {
            throw new FaixaUnicaException(EstadoDaFaixa.RECUSADA,
                "Nenhuma legenda .ass ou .srt e nenhum vídeo .mkv em " + entrada + ".");
        }
        String operacao = gravar ? "Gerar faixa única" : "Examinar faixa única";
        console.titulo(REGUA);
        console.titulo(operacao + " — " + entrada);
        console.titulo(REGUA);
        Map<Path, Integer> nomes = new HashMap<>();
        arquivos.forEach(a -> nomes.merge(destino(entrada, saida, a), 1, Integer::sum));
        List<ResultadoDaFaixa> resultados = new ArrayList<>();
        try {
            for (Path arquivo : arquivos) {
                if (Thread.currentThread().isInterrupted()) {
                    break;
                }
                RodadaAtual.arquivo(arquivo);
                ResultadoDaFaixa r = umArquivo(arquivo, naEntrada(entrada, arquivo).toString(),
                    destino(entrada, saida, arquivo), nomes, gravar);
                resultados.add(r);
                mostrar(r, gravar);
            }
        } finally {
            RodadaAtual.arquivo(null);
        }
        RelatorioDaFaixa relatorio = new RelatorioDaFaixa(resultados, arquivos.size() - resultados.size());
        resumir(relatorio, operacao, saida, gravar, inicio);
        return relatorio;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: onde fica a faixa de um arquivo.
     * <p>INVARIANTES DO DOMÍNIO: repete a subpasta, para dois episódios 1 de temporadas diferentes não se cruzarem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo indicado direto fica na raiz da saída.
     */
    private static Path destino(Path entrada, Path saida, Path arquivo) {
        Path nome = Path.of(FaixaUnicaPtBr.nomeDoArquivo(arquivo.getFileName().toString()));
        return saida.resolve(naEntrada(entrada, arquivo)).resolveSibling(nome);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o arquivo como a pessoa o vê a partir da pasta que escolheu.
     * <p>INVARIANTES DO DOMÍNIO: leva a subpasta, que é o que separa dois episódios 1 de temporadas diferentes.
     * <p>COMPORTAMENTO EM CASO DE FALHA: arquivo indicado direto devolve só o nome.
     */
    private static Path naEntrada(Path entrada, Path arquivo) {
        return arquivo.equals(entrada) || !arquivo.startsWith(entrada)
            ? arquivo.getFileName() : entrada.relativize(arquivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o desfecho de um arquivo.
     * <p>INVARIANTES DO DOMÍNIO: nenhuma falha passa daqui.
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha prevista sai no estado que ela diz; imprevista, como não verificada.
     */
    private ResultadoDaFaixa umArquivo(Path arquivo, String nome, Path destino, Map<Path, Integer> nomes,
                                       boolean gravar) {
        try {
            if (nomes.get(destino) > 1) {
                throw recusa("há mais de um arquivo com este nome na pasta. Deixe só o que deve virar faixa");
            }
            if (arquivo.getFileName().toString().toLowerCase(Locale.ROOT).contains(".parcial.")) {
                throw recusa("a tradução está incompleta. Termine a tradução antes");
            }
            return montar(nome, fonte.ler(arquivo), destino, gravar);
        } catch (FaixaUnicaException e) {
            log.warn("Faixa única: {} {}: {}", nome, e.estado().rotulo(), e.getMessage(), e.getCause());
            return new ResultadoDaFaixa(nome, e.estado(), List.of(e.getMessage()), 0);
        } catch (RuntimeException e) {
            log.error("Faixa única: falha em {}", nome, e);
            return new ResultadoDaFaixa(nome, EstadoDaFaixa.NAO_VERIFICADA, List.of("falha inesperada: " + e), 0);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: da legenda lida à faixa conferida.
     * <p>INVARIANTES DO DOMÍNIO: a faixa em dia é reconhecida antes de consultar o dicionário, que é a parte demorada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link FaixaUnicaException} com o motivo.
     */
    private ResultadoDaFaixa montar(String nome, DocumentoLegenda origem, Path destino, boolean gravar) {
        if (FaixaUnicaPtBr.temCarimbo(origem.cabecalho())) {
            throw recusa("este arquivo já é uma faixa única. Indique a pasta da legenda completa");
        }
        exigirTempos(origem);
        String impressao = ImpressaoDasFalas.de(origem);
        Optional<DocumentoLegenda> existente = gravador.existente(destino);
        if (existente.isPresent()) {
            String cabecalho = existente.get().cabecalho();
            if (!FaixaUnicaPtBr.temCarimbo(cabecalho)) {
                throw recusa("o arquivo " + destino.getFileName()
                    + " já existe na saída e não tem a marca do KRONOS: foi feito por outro programa, ou salvo num"
                    + " editor que apagou a marca. Ele ficou como estava. Para gerar de novo, renomeie ou apague esse arquivo");
            }
            if (existente.get().eventos().stream().anyMatch(EventoLegenda::isDialogo)
                && FaixaUnicaPtBr.impressaoDaOrigem(cabecalho).filter(impressao::equals).isPresent()) {
                return new ResultadoDaFaixa(nome, EstadoDaFaixa.EM_DIA, List.of(), existente.get().eventos().size());
            }
        }
        Set<String> cobradas = conferencia.frases(origem);
        Set<String> frases = new LinkedHashSet<>(cobradas);
        frases.addAll(seletor.frases(origem));
        Map<String, IdiomaDaFrase> idiomas = dicionario.idiomas(frases).orElseThrow(() -> new FaixaUnicaException(
            EstadoDaFaixa.NAO_VERIFICADA, "o dicionário não respondeu, e sem ele não dá para separar a tradução da letra original"));
        Selecao selecao = seletor.selecionar(origem, idiomas);
        exigirPortugues(cobradas, selecao, idiomas);
        List<FatiaDaFaixa> fatias = montador.montar(selecao.falas());
        if (fatias.isEmpty()) {
            throw recusa("não sobrou nenhuma fala para mostrar");
        }
        DocumentoLegenda limpa = escrita.escrever(fatias);
        DocumentoLegenda faixa = new DocumentoLegenda(CarimboCabecalhoLegenda.aplicar(limpa.cabecalho(),
            FaixaUnicaPtBr.carimbo(impressao)), limpa.eventos(), limpa.quebraDeLinha(), limpa.comBom());
        if (gravar) {
            gravarConferida(origem, faixa, destino, idiomas);
        } else {
            exigirSemDefeitos(conferencia.defeitos(origem, faixa, idiomas));
        }
        if (!selecao.descartes().isEmpty()) {
            console.info("  Fora da faixa em " + nome + ": " + selecao.descartes().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(d -> d.getValue() + " " + d.getKey().rotulo()).collect(Collectors.joining(", ")));
        }
        List<String> avisos = avisos(selecao, fatias);
        avisos.addAll(falasEmIngles(selecao, idiomas));
        return new ResultadoDaFaixa(nome, avisos.isEmpty() ? EstadoDaFaixa.GERADA : EstadoDaFaixa.GERADA_COM_AVISO,
            avisos, fatias.size());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a faixa que o próprio KRONOS gravou na pasta de saída não é legenda para tratar.
     * <p>INVARIANTES DO DOMÍNIO: só sai da conta o arquivo que está na saída e tem o final de nome da faixa; legenda
     * completa guardada na mesma pasta continua sendo tratada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean faixaDaSaida(Path arquivo, Path saida) {
        return arquivo.toAbsolutePath().normalize().startsWith(saida.toAbsolutePath().normalize())
            && arquivo.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(FaixaUnicaPtBr.SUFIXO);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede a fala com a linha do tempo estragada de sumir da faixa sem ninguém saber.
     * <p>INVARIANTES DO DOMÍNIO: só o tempo ilegível impede; linha sem texto e fala de duração zero não mostram nada e
     * não impedem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança {@link FaixaUnicaException} com a quantidade e a primeira fala.
     */
    private static void exigirTempos(DocumentoLegenda origem) {
        List<EventoLegenda> semTempo = origem.eventos().stream()
            .filter(e -> e.isDialogo() && e.temTexto() && !e.texto().isBlank() && JanelaDoEvento.de(e).isEmpty()).toList();
        if (!semTempo.isEmpty()) {
            throw new FaixaUnicaException(EstadoDaFaixa.NAO_VERIFICADA, semTempo.size()
                + (semTempo.size() == 1 ? " fala sem tempo legível, que ficaria" : " falas sem tempo legível, que ficariam")
                + " fora da faixa. A primeira: \"" + semTempo.getFirst().texto()
                + "\". Corrija o tempo num editor de legenda e examine de novo");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: avisa quando um pedaço da conversa ficou sem tradução no meio da legenda em português.
     * <p>INVARIANTES DO DOMÍNIO: conta frases diferentes de duas palavras ou mais, e só as que têm palavra de ligação
     * inglesa: nome próprio estrangeiro também parece inglês ao dicionário. Música tem o aviso dela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: abaixo do limite não avisa; um trecho pequeno pode passar sem aviso.
     */
    private static List<String> falasEmIngles(Selecao selecao, Map<String, IdiomaDaFrase> idiomas) {
        List<String> frases = selecao.falas().stream().filter(f -> f.papel() != PapelDaFala.MUSICA)
            .flatMap(f -> Stream.of(f.texto().split("\\\\N"))).distinct()
            .filter(f -> CorretorOrtograficoLegenda.palavrasDe(f).size() > 1).toList();
        List<String> emIngles = frases.stream().filter(f -> idiomas.get(f) == IdiomaDaFrase.INGLES
            && PalavrasDeLigacao.saldo(CorretorOrtograficoLegenda.palavrasDe(f)) < 0).toList();
        List<String> avisos = new ArrayList<>();
        if (emIngles.size() >= PARTE_EM_INGLES * frases.size()) {
            exemplos(avisos, "falas em inglês, sem tradução", emIngles);
        }
        return avisos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: impede gerar a faixa da legenda que ainda não foi traduzida.
     * <p>INVARIANTES DO DOMÍNIO: conta as frases diferentes que vão para a tela. A letra original com a tradução embaixo
     * não vai, e por isso não conta contra a legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pouca frase em português é recusa; nenhuma frase para julgar é não verificada.
     */
    private static void exigirPortugues(Set<String> cobradas, Selecao selecao, Map<String, IdiomaDaFrase> idiomas) {
        Set<String> frases = selecao.falas().stream().flatMap(f -> Stream.of(f.texto().split("\\\\N")))
            .filter(cobradas::contains).collect(Collectors.toSet());
        if (frases.isEmpty()) {
            throw new FaixaUnicaException(EstadoDaFaixa.NAO_VERIFICADA,
                "a legenda não tem nenhuma frase para saber se está em português");
        }
        long emPortugues = frases.stream().filter(f -> idiomas.get(f) == IdiomaDaFrase.PORTUGUES).count();
        if (emPortugues < PARTE_EM_PORTUGUES * frases.size()) {
            throw recusa("a legenda não está em português. Frases reconhecidas como português: " + emPortugues
                + " de " + frases.size());
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: grava, relê do disco, confere e só então dá o nome definitivo.
     * <p>INVARIANTES DO DOMÍNIO: a faixa anterior continua no lugar até a nova passar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: apaga o arquivo provisório e lança o motivo.
     */
    private void gravarConferida(DocumentoLegenda origem, DocumentoLegenda faixa, Path destino,
                                 Map<String, IdiomaDaFrase> idiomas) {
        Path provisorio = gravador.preparar(destino, faixa);
        boolean publicada = false;
        try {
            exigirSemDefeitos(conferencia.defeitos(origem, gravador.reler(provisorio), idiomas));
            gravador.publicar(provisorio, destino);
            publicada = true;
        } finally {
            if (!publicada) {
                gravador.descartar(provisorio);
            }
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: barra a faixa reprovada na conferência.
     * <p>INVARIANTES DO DOMÍNIO: um defeito basta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lança a recusa com todos os defeitos.
     */
    private static void exigirSemDefeitos(List<String> defeitos) {
        if (!defeitos.isEmpty()) {
            throw recusa("a faixa não passou na conferência — " + String.join("; ", defeitos));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a pessoa deve olhar numa faixa que foi aceita.
     * <p>INVARIANTES DO DOMÍNIO: um aviso por assunto, com a quantidade e até três exemplos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nada a avisar devolve lista vazia.
     */
    private static List<String> avisos(Selecao selecao, List<FatiaDaFaixa> fatias) {
        List<String> avisos = new ArrayList<>();
        exemplos(avisos, "versos só em inglês, sem tradução ao lado", selecao.versosSemTraducao());
        exemplos(avisos, "versos em língua não reconhecida", selecao.versosIncertos());
        exemplos(avisos, "palavras de música em português fora da faixa, porque a letra está desenhada palavra por palavra",
            selecao.palavrasPerdidas());
        long altas = fatias.stream().filter(f -> f.linhas() > LINHAS_NA_TELA).count();
        if (altas > 0) {
            int maior = fatias.stream().mapToInt(FatiaDaFaixa::linhas).max().orElse(0);
            avisos.add(altas + " legenda(s) com mais de " + LINHAS_NA_TELA + " linhas; a maior tem " + maior
                + " linhas e pode não caber no televisor");
        }
        return avisos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acrescenta o aviso de um assunto, com a conta e os primeiros versos.
     * <p>INVARIANTES DO DOMÍNIO: verso repetido conta uma vez.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem versos, não acrescenta nada.
     */
    private static void exemplos(List<String> avisos, String assunto, List<String> versos) {
        List<String> diferentes = versos.stream().distinct().toList();
        if (!diferentes.isEmpty()) {
            avisos.add(diferentes.size() + " " + assunto + ": "
                + String.join(" | ", diferentes.subList(0, Math.min(EXEMPLOS, diferentes.size()))));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra um arquivo no console, com a cor do desfecho.
     * <p>INVARIANTES DO DOMÍNIO: todo motivo aparece.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private void mostrar(ResultadoDaFaixa r, boolean gravar) {
        String linha = "  [" + rotulo(r.estado(), gravar).toUpperCase(Locale.ROOT) + "] " + r.arquivo()
            + (r.legendas() > 0 ? " — " + r.legendas() + (r.legendas() == 1 ? " legenda" : " legendas") : "");
        switch (r.estado()) {
            case GERADA -> console.sucesso(linha);
            case EM_DIA -> console.info(linha);
            case GERADA_COM_AVISO -> console.aviso(linha);
            case RECUSADA, NAO_VERIFICADA -> console.erro(linha);
        }
        r.motivos().forEach(m -> console.info("      • " + m));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do estado para a operação em andamento.
     * <p>INVARIANTES DO DOMÍNIO: no exame nada aparece como gerado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String rotulo(EstadoDaFaixa estado, boolean gravar) {
        return gravar ? estado.rotulo() : estado.rotuloNoExame();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fecha a operação com a conta de cada estado.
     * <p>INVARIANTES DO DOMÍNIO: recusado, não verificado ou não tratado impede o banner de sucesso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: telemetria que falha não muda o resultado.
     */
    private void resumir(RelatorioDaFaixa r, String operacao, Path saida, boolean gravar, long inicio) {
        int pendentes = r.quantos(EstadoDaFaixa.RECUSADA) + r.quantos(EstadoDaFaixa.NAO_VERIFICADA) + r.naoTratados();
        int comAviso = r.quantos(EstadoDaFaixa.GERADA_COM_AVISO);
        int prontas = r.quantos(EstadoDaFaixa.GERADA) + comAviso;
        String banner = (pendentes > 0 ? "[AVISO] " : "[SUCESSO] ") + operacao
            + (gravar ? ": " + saida : ": nada foi gravado");
        for (String linha : List.of(REGUA, banner, REGUA)) {
            if (pendentes > 0) {
                console.aviso(linha);
            } else {
                console.sucesso(linha);
            }
        }
        for (EstadoDaFaixa estado : EstadoDaFaixa.values()) {
            console.info("  • Arquivos (" + rotulo(estado, gravar) + "): " + r.quantos(estado));
        }
        if (r.naoTratados() > 0) {
            console.aviso("  • Arquivos não tratados, porque a operação foi interrompida: " + r.naoTratados());
        }
        long duracao = System.currentTimeMillis() - inicio;
        telemetria.registrar(operacao, "geradas " + prontas + ", com aviso " + comAviso + ", em dia "
            + r.quantos(EstadoDaFaixa.EM_DIA) + ", recusadas " + r.quantos(EstadoDaFaixa.RECUSADA) + ", não verificadas "
            + r.quantos(EstadoDaFaixa.NAO_VERIFICADA) + ", não tratadas " + r.naoTratados(), duracao,
            r.resultados().size(), comAviso + pendentes, gravar ? prontas : 0);
        console.info(DuracaoUtil.linhaRelatorioFinal(operacao, inicio));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a recusa de um arquivo, com o motivo que aparece na tela.
     * <p>INVARIANTES DO DOMÍNIO: recusa é decisão sobre a legenda; falha de leitura usa outro estado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: só monta a exceção; quem chama lança.
     */
    private static FaixaUnicaException recusa(String motivo) {
        return new FaixaUnicaException(EstadoDaFaixa.RECUSADA, motivo);
    }
}

package org.traducao.projeto.traducao.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.cachetraducao.infrastructure.RegistrosDaPublicacao;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaSrt;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.traducao.application.ProcessarArquivoUseCase.OrigemDaFala;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: publica a legenda traduzida da 2.1 sem desfazer o que outras telas e
 * pessoas corrigiram direto no arquivo — mescla de três vias contra a base da publicação
 * anterior, backup antes de toda substituição e troca atômica. Também traz para a legenda final o que
 * foi corrigido na parcial, que sai em outro arquivo.
 *
 * <h2>Por que é uma classe à parte (auditoria de 28/10/2026)</h2>
 * Morava dentro do {@link ProcessarArquivoUseCase}, que passava de 1.600 linhas e 30
 * dependências: a mescla só era testável montando o caso de uso inteiro. A mecânica é a
 * mesma de antes, movida sem mudança de comportamento; o caso de uso a monta com as dependências
 * que já recebe, então o grafo CDI e os construtores não mudam.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>A base é a última geração publicada NAQUELA pasta de saída (INV-MESCLA-001). Quando a legenda que está lá saiu
 *       de outra publicação, é a dela ({@link RegistrosDaPublicacao}).</li>
 *   <li>A conta de quem mudou o quê é da {@link MesclaDeTresVias}; aqui ficam o disco, as cópias e a tela.</li>
 *   <li>Toda substituição é precedida de backup; falha no backup aborta a publicação.</li>
 *   <li>Conteúdo idêntico não é regravado; o carimbo do cabeçalho é sempre o da execução.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Falha ao gerar, comparar ou fazer backup lança {@link ArquivoLegendaException} antes de o
 * destino ser tocado. Falha ao ler a base degrada para a substituição com backup; parcial que não deu
 * para comparar e falha ao gravar a base só são avisadas.
 */
final class PublicadorLegendaMescla {

    private static final Logger log = LoggerFactory.getLogger(PublicadorLegendaMescla.class);

    /** Por que uma mudança da pessoa não foi levada; completa a frase que diz quantas e onde estão. */
    private static final String INGLESA_MUDOU =
        " não foram levadas, porque a legenda em inglês mudou nesse trecho.";

    private final LeitorLegendaAss leitor;
    private final LeitorLegendaSrt leitorSrt;
    private final EscritorLegendaAss escritor;
    private final EscritorLegendaSrt escritorSrt;
    private final ConsoleUILogger uiLogger;
    private final PoliticaBackupTraducao politicaBackup;
    private final ResolvedorSaidaLegenda saidas = new ResolvedorSaidaLegenda();
    private final RegistrosDaPublicacao registros;

    PublicadorLegendaMescla(LeitorLegendaAss leitor, LeitorLegendaSrt leitorSrt, EscritorLegendaAss escritor,
            EscritorLegendaSrt escritorSrt, ConsoleUILogger uiLogger, PoliticaBackupTraducao politicaBackup) {
        this.leitor = leitor;
        this.leitorSrt = leitorSrt;
        this.escritor = escritor;
        this.escritorSrt = escritorSrt;
        this.uiLogger = uiLogger;
        this.politicaBackup = politicaBackup;
        this.registros = new RegistrosDaPublicacao(arquivo -> ler(arquivo,
            saidas.extensaoLegenda(arquivo.getFileName().toString()).equals(".srt")).eventos().stream()
            .map(EventoLegenda::texto).toList());
    }

    private void escreverLegenda(Path destino, DocumentoLegenda documento, boolean ehSrt) {
        if (ehSrt) {
            escritorSrt.escrever(destino, documento);
        } else {
            escritor.escrever(destino, documento);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a publicação fez: o backup da versão anterior (quando houve
     * substituição) e os índices das falas mantidas da legenda ou da parcial — mudadas lá por outra
     * tela ou à mão —, que a conferência pós-gravação não pode tratar como divergência.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code preservadasDoArquivo} usa os índices do cache e nunca é nulo;
     * {@code backup} é nulo quando nada foi substituído; {@code lugares} diz em que posição do arquivo
     * está a fala que tem aquele índice no cache, e só traz as que saíram do lugar, porque a legenda da
     * pasta tem anotação ou linha do editor a mais ou a menos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; publicação que falha lança e não devolve nada.
     */
    record ResultadoPublicacao(Path backup, Set<Integer> preservadasDoArquivo, Map<Integer, Integer> lugares) {

        /**
         * PROPÓSITO DE NEGÓCIO: a posição, no arquivo gravado, da fala que tem este índice no cache.
         * <p>INVARIANTES DO DOMÍNIO: fala que não saiu do lugar devolve o próprio índice.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        int lugarDe(int indiceNoCache) {
            return lugares.getOrDefault(indiceNoCache, indiceNoCache);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que a legenda parcial ao lado tem a dizer à final que vai sair.
     *
     * <p>INVARIANTES DO DOMÍNIO: ou a parcial não interessa ({@code arquivo} nulo), ou foi comparada
     * ({@code mescla}), ou não deu para comparar ({@code motivo}); nunca duas coisas ao mesmo tempo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; a falha da leitura já vem como {@code motivo}.
     */
    private record DaParcial(Path arquivo, MesclaDeTresVias.Resultado mescla, String motivo) {
        static final DaParcial NADA = new DaParcial(null, null, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: publica a legenda PT-BR sem destruir o que foi corrigido nela depois da
     * última publicação, e sem deixar de entregar o que foi corrigido no cache.
     *
     * <h2>O prejuízo que originou (auditoria de 25/09/2026)</h2>
     * A Tradução Local regenera a legenda a partir do CACHE. As telas que corrigem a legenda depois
     * dela — Revisão de Lore, Concordância, a correção de tags, a troca de fonte e o Aegisub —
     * escrevem direto no {@code .ass} e não tocam no cache. Reexecutar a 2.1 com a proteção LIGADA
     * regravava o {@code _PT-BR} e desfazia essas correções sem backup (medido no 0080 E02). E
     * reexecutar é justamente o que a tela da 2.3 manda fazer para publicar o cache corrigido — os
     * dois fluxos legítimos colidiam no mesmo arquivo.
     *
     * <h2>Invariantes do domínio</h2>
     * <ul>
     *   <li>MESCLAGEM DE TRÊS VIAS por linha ({@link MesclaDeTresVias}), com a BASE = o que o cache gerou
     *       na publicação anterior DESTA pasta de saída (gravada a cada publicação em
     *       {@code cache/<obra>/.publicado/}): linha que o arquivo não mudou recebe a do cache (fluxo da
     *       2.3); linha que o arquivo mudou e o cache não é MANTIDA (correção humana ou de outra tela);
     *       texto mudado nos dois lados é conflito, mantido o do arquivo e avisado em toda publicação, até os
     *       dois ficarem iguais. Tempo, estilo e posição são decididos à parte do texto.</li>
     *   <li>Mudança feita na legenda num trecho em que a legenda em inglês mudou de lugar não é levada:
     *       cairia em outra fala. A tela e {@code avisos} dizem quantas são e onde está a cópia.</li>
     *   <li>A LEGENDA PARCIAL VALE PARA A FINAL. Enquanto falta fala, a legenda sai em outro arquivo
     *       ({@code .parcial}), e é nele que a pessoa corrige. Quando a última versão publicada foi a
     *       parcial, o que foi mudado nela vai para a final, pela mesma regra de três vias. A parcial nunca
     *       é alterada.</li>
     *   <li>Sem base, ou com fala incluída ou apagada no arquivo, não há como separar os dois casos:
     *       substitui pelo cache COM backup obrigatório e aviso. Da parcial
     *       nessa situação nada é trazido, e o aviso diz onde ela está.</li>
     *   <li>Conteúdo final idêntico ao publicado não é regravado — uma reexecução sem mudança
     *       produz o arquivo byte a byte igual, então não há backup por ruído.</li>
     *   <li>Toda substituição é precedida de backup; falha no backup aborta a publicação.</li>
     *   <li>Retradução liberada é substituição PEDIDA: não mescla, faz backup e publica o cache. O que foi
     *       mudado na legenda fica só na cópia, e o que foi mudado na parcial, só nela; a tela conta quantas
     *       falas são.</li>
     *   <li>A base registrada é sempre o que o programa gerou, sem o que veio do arquivo ou da parcial: é o
     *       que faz a correção continuar valendo na publicação seguinte. O texto que a fala em conflito tinha
     *       antes fica ao lado da base, e é ele que faz o aviso voltar ({@link #conflitosAoLadoDe}).</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Falha ao gerar, comparar ou fazer backup lança {@link ArquivoLegendaException} antes de o
     * destino ser tocado. Falha ao ler a base ou o arquivo para mesclar degrada para a substituição
     * com backup (declarada no console). Parcial que não deu para comparar não para a publicação: vira
     * {@code [ ATENÇÃO ]} na tela e em {@code avisos}. Falha ao gravar a base só é avisada — a legenda já
     * foi publicada, e a próxima reexecução compara com a base que havia antes.
     *
     * @param destino onde a legenda vai ficar, com o nome da final ou da parcial
     * @param gerado o que a tradução gerou agora
     * @param ehSrt o formato da legenda
     * @param substituicaoPedida o operador mandou refazer tudo
     * @param avisos recebe o que precisa de atenção de uma pessoa
     * @param arquivoCache o cache do episódio; a base mora ao lado dele
     * @param origens de onde veio o texto de cada fala, pelo índice dela no cache; a linha que sai com o texto da
     *     legenda de entrada fica de fora
     */
    ResultadoPublicacao publicar(Path destino, DocumentoLegenda gerado, boolean ehSrt, boolean substituicaoPedida,
            List<String> avisos, Path arquivoCache, Map<Integer, OrigemDaFala> origens) {
        Path base = RegistrosDaPublicacao.basePorPastaDeSaida(arquivoCache, destino);
        boolean jaHaviaFinal = Files.exists(destino);
        DaParcial parcial = compararComAParcial(destino, gerado, ehSrt, arquivoCache);
        Set<Integer> preservadas = new LinkedHashSet<>();
        DocumentoLegenda novo = gerado;
        List<MesclaDeTresVias.Conflito> conflitos = new ArrayList<>();
        MesclaDeTresVias.Resultado daParcial = substituicaoPedida ? null : parcial.mescla();
        if (daParcial != null) {
            novo = daParcial.documento();
            conflitos.addAll(daParcial.conflitos());
            preservadas.addAll(daParcial.mantidas());
        }
        Path backup = null;
        MesclaDeTresVias.Resultado daFinal = null;
        if (jaHaviaFinal) {
            // Refazendo tudo, a comparação só conta o que fica na cópia. Se não der para comparar, a cópia está lá.
            daFinal = mesclar(destino, novo, ehSrt, registros.queGerou(arquivoCache, destino),
                substituicaoPedida ? motivo -> { } : uiLogger::log);
            if (daFinal != null && !substituicaoPedida) {
                novo = daFinal.documento();
                // Na fala que está nas duas listas, vale o que a final tinha antes: é ela que fica na pasta.
                conflitos.addAll(daFinal.conflitos());
                preservadas.addAll(daFinal.mantidas());
                contarDaMescla(destino, daFinal, daParcial, origens);
            }
            backup = publicarPreservandoAnterior(destino, novo, ehSrt, substituicaoPedida, avisos, daFinal != null);
            if (daFinal != null) {
                contarOQueFicouNaCopia(destino, daFinal, substituicaoPedida, backup, avisos);
            }
        } else {
            escreverLegenda(destino, novo, ehSrt);
        }
        registrarBase(base, gerado, conflitos, ehSrt, destino);
        contarDaParcial(destino, parcial, daFinal, jaHaviaFinal, substituicaoPedida, avisos, origens);
        if (!jaHaviaFinal) {
            avisarDoQueFicouEmOutraPasta(destino, novo, ehSrt, arquivoCache, avisos);
        }
        return new ResultadoPublicacao(backup, preservadas, ehSrt ? Map.of() : lugaresDe(novo));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha as falas que estão no {@code .ass} em posição diferente da que têm no cache, para a
     * conferência do arquivo gravado procurar cada uma onde ela está.
     *
     * <p>INVARIANTES DO DOMÍNIO: a posição é a que o leitor dá ao reler o arquivo. O {@code .srt} traz o número
     * escrito em cada fala e não precisa disto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem fala fora do lugar, devolve vazio.
     */
    private static Map<Integer, Integer> lugaresDe(DocumentoLegenda publicado) {
        Map<Integer, Integer> lugares = new HashMap<>();
        for (int posicao = 0; posicao < publicado.eventos().size(); posicao++) {
            int noCache = publicado.eventos().get(posicao).indice();
            if (noCache != posicao) {
                lugares.put(noCache, posicao);
            }
        }
        return lugares;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha o que foi mudado na legenda parcial, quando foi ela a última versão publicada desta
     * legenda nesta pasta. É o arquivo que a pessoa abre e corrige enquanto há fala pendente, e a final sai em outro.
     *
     * <p>INVARIANTES DO DOMÍNIO: só lê. Com a final já publicada depois dela, a parcial é coisa velha e não é
     * consultada: o que ela tinha já foi trazido, e trazê-lo de novo desfaria o que veio depois. Publicar a própria
     * parcial não consulta nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem registro, sem leitura ou com outro número de linhas, devolve o
     * motivo, para a tela dizer que pode haver correção ali.
     */
    private DaParcial compararComAParcial(Path destino, DocumentoLegenda gerado, boolean ehSrt, Path arquivoCache) {
        Path parcial = saidas.resolverParcial(destino);
        if (!Files.isRegularFile(parcial)) {
            return DaParcial.NADA;
        }
        Path registro = registros.queGerou(arquivoCache, parcial);
        try {
            if (!foiAUltimaPublicada(parcial, registro, destino, registros.queGerou(arquivoCache, destino))) {
                return DaParcial.NADA;
            }
            if (registro == null) {
                return new DaParcial(parcial, null, "falta o registro do que o programa tinha gravado nela");
            }
            return MesclaDeTresVias.mesclar(ler(parcial, ehSrt), ler(registro, ehSrt),
                    textosDeAntes(registro, destino), gerado)
                .map(mescla -> new DaParcial(parcial, mescla, null))
                .orElseGet(() -> new DaParcial(parcial, null, "o número de falas mudou desde que ela foi gravada"));
        } catch (RuntimeException | IOException naoDeu) {
            return new DaParcial(parcial, null, "não consegui ler ("
                + TextoEmUmaLinha.semControles(naoDeu.getMessage()) + ")");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a parcial é mais nova que a final, ou seja, se é nela que a pessoa trabalhou por
     * último.
     *
     * <p>INVARIANTES DO DOMÍNIO: compara as datas dos registros, que só a publicação grava; abrir ou salvar a legenda
     * num editor não muda a ordem. Final sem registro, como a de uma queda logo depois de gravá-la, não conta como
     * publicada depois. Parcial sem registro vale pela data do próprio arquivo. No empate a parcial é consultada:
     * trazer a mesma correção duas vezes não muda nada, e perdê-la muda.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: data ilegível propaga a {@link IOException}, e quem chama avisa.
     */
    private static boolean foiAUltimaPublicada(Path parcial, Path registroDaParcial, Path destino,
            Path registroDaFinal) throws IOException {
        if (!Files.exists(destino) || (registroDaFinal == null && registroDaParcial != null)) {
            return true;
        }
        FileTime daParcial = Files.getLastModifiedTime(registroDaParcial != null ? registroDaParcial : parcial);
        FileTime daFinal = Files.getLastModifiedTime(registroDaFinal != null ? registroDaFinal : destino);
        return daParcial.compareTo(daFinal) >= 0;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta na tela o que veio da parcial, o que ficou só nela e o que não deu para conferir.
     *
     * <p>INVARIANTES DO DOMÍNIO: parcial que ninguém mudou não gera linha nenhuma; a fala mudada também na final fica
     * como está na final, não conta como trazida, e a tela diz onde a da parcial continua; o que não deu para conferir
     * vai também para {@code avisos}; os textos e as causas citados saem numa linha só.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     *
     * @param daFinal a mescla com a final que já existia, ou {@code null} se ela não existia ou não deu para mesclar
     * @param origens as de {@link #publicar}
     */
    private void contarDaParcial(Path destino, DaParcial parcial, MesclaDeTresVias.Resultado daFinal, boolean jaHaviaFinal,
            boolean substituicaoPedida, List<String> avisos, Map<Integer, OrigemDaFala> origens) {
        String nome = destino.getFileName() + ": ";
        if (parcial.motivo() != null) {
            pedirAtencao(nome + "nada foi trazido de " + parcial.arquivo() + ", porque " + parcial.motivo()
                + ". Se alguém mudou falas nela, as mudanças continuam só lá: confira e passe para a legenda final o"
                + " que faltar.", avisos);
            return;
        }
        if (parcial.mescla() == null) {
            return;
        }
        MesclaDeTresVias.Resultado mescla = parcial.mescla();
        int mudadas = mescla.comAlgoDaLegenda().size() + mescla.naoLevadas().size();
        if (substituicaoPedida) {
            if (mudadas > 0) {
                contar(nome + "refeita do zero, a pedido. " + mudadas + " fala(s) mudada(s) direto na parcial não"
                    + " vieram e continuam só nela: " + parcial.arquivo());
            }
            return;
        }
        if (!mescla.naoLevadas().isEmpty()) {
            pedirAtencao(nome + mescla.naoLevadas().size() + " fala(s) mudada(s) direto na parcial" + INGLESA_MUDOU
                + " Elas continuam só nela: " + parcial.arquivo(), avisos);
        }
        Set<Integer> mudadasNasDuas = mudadasNasDuas(mescla, daFinal);
        long trazidas = mescla.comAlgoDaLegenda().stream().filter(i -> !mudadasNasDuas.contains(i)).count();
        if (trazidas == 0 && mudadasNasDuas.isEmpty() && !mescla.cabecalhoMantido()) {
            return;
        }
        List<MesclaDeTresVias.Conflito> conflitos = conflitosComOCache(mescla, origens).stream()
            .filter(c -> !mudadasNasDuas.contains(c.gerada().indice())).toList();
        contar(nome + (jaHaviaFinal ? "a última versão publicada tinha sido a parcial." : "primeira versão final.")
            + (trazidas > 0 ? " " + trazidas + " fala(s) mudada(s) direto em " + parcial.arquivo().getFileName()
                + " vieram para ela." : "")
            + (conflitos.isEmpty() ? "" : " Em " + conflitos.size() + " delas o cache tem outro texto, e ficou o da"
                + " parcial. Ex.: " + exemplo(conflitos.getFirst(), "na parcial", "no cache") + ".")
            + (mudadasNasDuas.isEmpty() ? "" : " " + mudadasNasDuas.size() + " fala(s) tinham outra mudança na final, e"
                + " ficou a da final; a da parcial continua só em " + parcial.arquivo() + "."
                + daFinal.conflitos().stream().filter(c -> mescla.mantidas().contains(c.gerada().indice())).findFirst()
                    .map(c -> " Ex.: " + exemplo(c, "na final", "na parcial") + ".").orElse(""))
            + (!mescla.cabecalhoMantido() ? "" : trazidas > 0
                ? " O cabeçalho mudado lá (estilos ou fonte) também veio."
                : " O cabeçalho mudado em " + parcial.arquivo().getFileName() + " (estilos ou fonte) veio para ela."));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda saiu numa pasta nova, e em outra pasta há a mesma legenda com correções de uma pessoa.
     * Elas não vêm junto, porque cada pasta tem a sua versão; a tela diz quantas são e onde estão.
     *
     * <p>INVARIANTES DO DOMÍNIO: só lê a outra pasta. Conta a fala mudada lá que difere da que saiu aqui. É a mesma legenda
     * quando o programa gravou lá o número de falas daqui; e, se as falas e os tempos são outros, nenhuma é contada. O
     * cabeçalho só é dito quando foi a única coisa mudada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda ou registro que não abre não gera aviso, com a causa no log: nada se
     * perdeu, e a legenda daqui já está gravada.
     *
     * @param publicado o que ficou gravado em {@code destino}
     */
    private void avisarDoQueFicouEmOutraPasta(Path destino, DocumentoLegenda publicado, boolean ehSrt, Path arquivoCache,
            List<String> avisos) {
        List<String> nomes = List.of(destino.getFileName().toString(),
            saidas.resolverParcial(destino).getFileName().toString());
        registros.emOutrasPastas(arquivoCache, destino, nomes).forEach((legenda, registro) -> {
            try {
                DocumentoLegenda la = ler(legenda, ehSrt);
                DocumentoLegenda geradaLa = ler(registro, ehSrt);
                var mescla = MesclaDeTresVias.mesclar(la, geradaLa, Map.of(), publicado).orElse(null);
                String aqui = null;
                if (mescla == null) {
                    aqui = falas(geradaLa) != falas(publicado) ? null
                        : "teve falas incluídas ou apagadas, e isso NÃO veio para cá.";
                } else if (!mescla.comAlgoDaLegenda().isEmpty()) {
                    aqui = "tem " + mescla.comAlgoDaLegenda().size() + " fala(s) mudada(s) direto nela, que o cache não tem e"
                        + " que NÃO vieram para cá." + mescla.mantidas().stream().findFirst().map(fala -> " Ex.: "
                            + exemplo(textoDe(mescla.documento(), fala), textoDe(publicado, fala), "lá", "aqui")).orElse("");
                } else if (mescla.cabecalhoMantido()) {
                    aqui = "tem o cabeçalho mudado (estilos ou fonte), e ele NÃO veio para cá.";
                }
                if (aqui != null) {
                    pedirAtencao(destino.getFileName() + " foi gravada numa pasta nova. Em " + legenda.getParent()
                        + ", a mesma legenda " + aqui, avisos);
                }
            } catch (RuntimeException naoDeu) {
                log.info("[ MESCLA ] não comparei {} com a legenda de {}: {}", destino.getFileName(), legenda,
                    TextoEmUmaLinha.semControles(naoDeu.getMessage()));
            }
        });
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as falas que a pessoa mudou na parcial e também na final, e em que a da final prevaleceu.
     *
     * <p>INVARIANTES DO DOMÍNIO: conta quando as duas mudaram o texto, ou quando as duas mudaram o tempo, o estilo ou a
     * posição. Texto mudado numa e tempo na outra não disputam nada: a fala sai com os dois.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem mescla com a final, devolve vazio; não lança.
     */
    private static Set<Integer> mudadasNasDuas(MesclaDeTresVias.Resultado daParcial,
            MesclaDeTresVias.Resultado daFinal) {
        Set<Integer> nasDuas = new LinkedHashSet<>();
        if (daFinal != null) {
            daParcial.mantidas().stream().filter(daFinal.mantidas()::contains).forEach(nasDuas::add);
            daParcial.ajustadas().stream().filter(daFinal.ajustadas()::contains).forEach(nasDuas::add);
        }
        return nasDuas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: avisa o que precisa de uma pessoa: na tela, no log e na lista de avisos do episódio.
     * <p>INVARIANTES DO DOMÍNIO: o mesmo texto nos três.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private void pedirAtencao(String aviso, List<String> avisos) {
        log.warn("[ ATENÇÃO ] {}", aviso);
        uiLogger.log("[ ATENÇÃO ] " + aviso);
        avisos.add(aviso);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha da mescla na tela e no log.
     * <p>INVARIANTES DO DOMÍNIO: o mesmo texto nos dois.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private void contar(String recado) {
        log.info("[ MESCLA ] {}", recado);
        uiLogger.log("[ MESCLA ] " + recado);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mostra os dois textos de uma fala que mudou dos dois lados.
     * <p>INVARIANTES DO DOMÍNIO: cada texto com até 60 caracteres, numa linha só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem texto aparece vazia.
     */
    private static String exemplo(MesclaDeTresVias.Conflito conflito, String deUm, String doOutro) {
        return exemplo(conflito.daLegenda().texto(), conflito.gerada().texto(), deUm, doOutro);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo, para dois textos quaisquer.
     * <p>INVARIANTES DO DOMÍNIO: cada texto com até 60 caracteres, numa linha só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo aparece vazio.
     */
    private static String exemplo(String umTexto, String outroTexto, String deUm, String doOutro) {
        return TextoEmUmaLinha.semControles(
            deUm + ": \"" + recortar(umTexto) + "\" | " + doOutro + ": \"" + recortar(outroTexto) + "\"");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o texto da fala que tem este índice.
     * <p>INVARIANTES DO DOMÍNIO: procura pelo índice, e não pela posição.
     * <p>COMPORTAMENTO EM CASO DE FALHA: índice que não há devolve vazio.
     */
    private static String textoDe(DocumentoLegenda documento, int fala) {
        return documento.eventos().stream().filter(evento -> evento.indice() == fala).map(EventoLegenda::texto).findFirst()
            .orElse("");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê uma legenda publicada ou um registro, no formato do episódio.
     * <p>INVARIANTES DO DOMÍNIO: só lê.
     * <p>COMPORTAMENTO EM CASO DE FALHA: propaga o erro do leitor.
     */
    private DocumentoLegenda ler(Path arquivo, boolean ehSrt) {
        return ehSrt ? leitorSrt.ler(arquivo) : leitor.ler(arquivo);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: junta a legenda recém-gerada com a que já estava publicada, usando a
     * publicação anterior como base, para a correção feita direto no arquivo não ser desfeita.
     *
     * <p>INVARIANTES DO DOMÍNIO: no conflito vale a fala do arquivo; a causa citada sai numa linha só, e a legenda
     * devolvida leva o texto como ele é.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem base, com arquivo ou base ilegível, ou com outro número de
     * falas, devolve {@code null} e entrega o motivo a {@code naoMesclou}.
     *
     * @param naoMesclou recebe a linha, pronta para a tela, que diz por que a mesclagem não foi feita
     */
    private MesclaDeTresVias.Resultado mesclar(Path destino, DocumentoLegenda gerado, boolean ehSrt, Path base,
            Consumer<String> naoMesclou) {
        if (base == null) {
            naoMesclou.accept("[ MESCLA ] " + destino.getFileName() + ": sem registro da publicação anterior"
                + " — não dá para separar correção feita no arquivo de correção feita no cache.");
            return null;
        }
        DocumentoLegenda noArquivo;
        DocumentoLegenda publicadoAntes;
        try {
            noArquivo = ler(destino, ehSrt);
            publicadoAntes = ler(base, ehSrt);
        } catch (RuntimeException naoDeu) {
            naoMesclou.accept("[ MESCLA ] " + destino.getFileName() + ": não consegui ler o arquivo ou a base ("
                + TextoEmUmaLinha.semControles(naoDeu.getMessage()) + ") — mesclagem NÃO feita.");
            return null;
        }
        MesclaDeTresVias.Resultado mescla =
            MesclaDeTresVias.mesclar(noArquivo, publicadoAntes, textosDeAntes(base, destino), gerado).orElse(null);
        if (mescla == null) {
            naoMesclou.accept("[ MESCLA ] " + destino.getFileName() + ": o número de falas não é o mesmo no arquivo ("
                + falas(noArquivo) + "), na publicação anterior (" + falas(publicadoAntes) + ") e na de agora ("
                + falas(gerado) + ") — não dá para saber qual é qual, mesclagem NÃO feita.");
        }
        return mescla;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: de onde veio uma fala atualizada, como a tela diz. Quem corrigiu o cache confere ali que a
     * correção chegou, e não a confunde com o que o modelo refez agora.
     *
     * <p>INVARIANTES DO DOMÍNIO: a ordem é a da tela.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; tipo fechado.
     */
    private enum DeOndeVeio {
        REVISAO("revisada(s) por você no cache"),
        MODELO("refeita(s) agora pelo modelo"),
        TRADUTOR_DE_MAQUINA("refeita(s) agora pelo tradutor de máquina"),
        CACHE("do cache ou dos corretores"),
        ENTRADA("da legenda de entrada");

        private final String naTela;

        DeOndeVeio(String naTela) {
            this.naTela = naTela;
        }

        /**
         * PROPÓSITO DE NEGÓCIO: junta as origens da tradução nas que interessam a quem lê a tela.
         * <p>INVARIANTES DO DOMÍNIO: só o que saiu do modelo nesta execução é dito refeito por ele.
         * <p>COMPORTAMENTO EM CASO DE FALHA: sem origem, o texto é o da legenda de entrada; não lança.
         */
        static DeOndeVeio de(OrigemDaFala origem) {
            return switch (origem) {
                case null -> ENTRADA;
                case FONTE_NO_IDIOMA_ALVO -> ENTRADA;
                case REVISAO_DE_PESSOA -> REVISAO;
                case MODELO -> MODELO;
                case TRADUTOR_DE_MAQUINA -> TRADUTOR_DE_MAQUINA;
                case ENTRADA_DO_CACHE, CONSERTO_DO_CACHE, RECUO_PARA_O_CACHE, GLOSSARIO -> CACHE;
            };
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta na tela o que a mescla fez com a legenda que já existia: o que entrou e de onde veio, o
     * que ficou como a pessoa deixou, e as falas em que os dois lados mudaram.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada fala entra numa conta só, e as origens somam o total de atualizadas. O texto e o
     * tempo que vieram da parcial não entram aqui: deles fala {@link #contarDaParcial}. Todo conflito vai ao log e, até o
     * teto, ao painel. Mescla em que nada mudou nem foi mantido não escreve linha nenhuma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     *
     * @param daParcial a mescla com a parcial, ou {@code null} se ela não entrou
     * @param origens as de {@link #publicar}
     */
    private void contarDaMescla(Path destino, MesclaDeTresVias.Resultado mescla, MesclaDeTresVias.Resultado daParcial,
            Map<Integer, OrigemDaFala> origens) {
        Predicate<Integer> textoDaParcial = fala -> daParcial != null && daParcial.mantidas().contains(fala);
        Predicate<Integer> ajusteDaParcial = fala -> daParcial != null && daParcial.ajustadas().contains(fala);
        List<Integer> atualizadas = Stream.concat(
            mescla.comTextoNovo().stream().filter(textoDaParcial.negate()),
            mescla.soComTempoNovo().stream().filter(ajusteDaParcial.negate())).toList();
        String arquivo = destino.getFileName().toString();
        if (!atualizadas.isEmpty()) {
            Map<DeOndeVeio, Long> porOrigem = atualizadas.stream().collect(Collectors.groupingBy(
                fala -> mescla.comTextoNovo().contains(fala) ? DeOndeVeio.de(origens.get(fala)) : DeOndeVeio.ENTRADA,
                () -> new EnumMap<>(DeOndeVeio.class), Collectors.counting()));
            long ajustadas = atualizadas.stream().filter(mescla.ajustadas()::contains).count();
            contar(arquivo + ": " + atualizadas.size() + " fala(s) atualizada(s): " + porOrigem.entrySet().stream()
                .map(parte -> parte.getValue() + " " + parte.getKey().naTela).collect(Collectors.joining(", "))
                + (ajustadas == 0 ? "" : "; " + ajustadas + " dela(s) com tempo, estilo ou posição da legenda") + ".");
        }
        List<MesclaDeTresVias.Conflito> conflitos = conflitosComOCache(mescla, origens).stream()
            .filter(conflito -> !textoDaParcial.test(conflito.gerada().indice())).toList();
        Set<Integer> emConflito = conflitos.stream().map(conflito -> conflito.gerada().indice()).collect(Collectors.toSet());
        long mantidas = mescla.mantidas().stream().filter(textoDaParcial.or(emConflito::contains).negate()).count();
        long soAjustadas = mescla.ajustadas().stream().filter(ajusteDaParcial.negate())
            .filter(fala -> !mescla.mantidas().contains(fala) && !atualizadas.contains(fala)).count();
        List<String> ficou = new ArrayList<>();
        if (mantidas > 0) {
            ficou.add(mantidas + " fala(s) mudada(s) direto na legenda e mantida(s)");
        }
        if (soAjustadas > 0) {
            ficou.add(soAjustadas + " fala(s) com o tempo, o estilo ou a posição da legenda");
        }
        if (mescla.cabecalhoMantido()) {
            ficou.add("cabeçalho da legenda (estilos ou fonte) mantido");
        }
        if (!ficou.isEmpty()) {
            contar(arquivo + ": " + String.join("; ", ficou) + ".");
        }
        if (!conflitos.isEmpty()) {
            contar(arquivo + ": " + conflitos.size() + " fala(s) mudada(s) na legenda e também no cache. Ficou o texto da"
                + " legenda, e este aviso volta até os dois ficarem iguais:");
            List<Function<UnaryOperator<String>, String>> linhas = new ArrayList<>();
            conflitos.forEach(conflito -> linhas.add(citar -> arquivo + ", " + comecoDe(conflito.daLegenda())
                + ": legenda: \"" + citar.apply(conflito.daLegenda().texto()) + "\" | cache: \""
                + citar.apply(conflito.gerada().texto()) + "\""));
            RevisoesDoCache.escreverAteOTeto(arquivo, linhas, (noLog, naTela) -> {
                log.info("[ MESCLA ] {}", noLog);
                if (naTela != null) {
                    uiLogger.log("[ MESCLA ] " + naTela);
                }
            });
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os conflitos em que há um texto no cache para a pessoa comparar com o da legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fala sem tradução sai com o texto da legenda de entrada, que não está no cache: a
     * correção dela é só mantida.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem conflito, devolve vazio; não lança.
     */
    private static List<MesclaDeTresVias.Conflito> conflitosComOCache(MesclaDeTresVias.Resultado mescla,
            Map<Integer, OrigemDaFala> origens) {
        return mescla.conflitos().stream().filter(conflito -> origens.containsKey(conflito.gerada().indice())).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a hora em que a fala começa, para achá-la no editor.
     * <p>INVARIANTES DO DOMÍNIO: escrita como está na legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem tempo devolve o que houver antes do texto; não lança.
     */
    private static String comecoDe(EventoLegenda fala) {
        String[] campos = fala.prefixo().split(",");
        return fala.prefixo().contains("-->") || campos.length < 2 ? fala.prefixo().split("-->")[0].strip() : campos[1];
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz quantas falas mudadas na legenda ficaram só na cópia, e onde ela está: todas, quando a
     * pessoa mandou refazer, ou as de um trecho em que a legenda em inglês mudou de lugar.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem fala mudada, não escreve nada. Refazer foi pedido, e por isso só é contado; a fala
     * que o programa não levou vai também para {@code avisos}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private void contarOQueFicouNaCopia(Path destino, MesclaDeTresVias.Resultado mescla, boolean substituicaoPedida,
            Path backup, List<String> avisos) {
        int naoLevadas = mescla.naoLevadas().size();
        int refeitas = mescla.comAlgoDaLegenda().size() + naoLevadas;
        if (substituicaoPedida && refeitas > 0) {
            contar(destino.getFileName() + ": refeita do zero, a pedido. " + refeitas + " fala(s) mudada(s) direto na"
                + " legenda também foram refeitas, e agora só estão na cópia: " + backup);
        } else if (!substituicaoPedida && naoLevadas > 0) {
            pedirAtencao(destino.getFileName() + ": " + naoLevadas + " fala(s) mudada(s) direto na legenda"
                + INGLESA_MUDOU + " Elas estão na cópia: " + backup, avisos);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas falas a legenda tem.
     * <p>INVARIANTES DO DOMÍNIO: comentário, linha vazia e seção do editor não contam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static long falas(DocumentoLegenda documento) {
        return documento.eventos().stream().filter(EventoLegenda::isDialogo).count();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: encurta a fala citada na tela.
     * <p>INVARIANTES DO DOMÍNIO: até 60 caracteres, com reticências quando corta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto nulo vira vazio.
     */
    private static String recortar(String texto) {
        if (texto == null) {
            return "";
        }
        return texto.length() > 60 ? texto.substring(0, 60) + "…" : texto;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se o que foi corrigido nesta legenda tem como ser mantido na próxima publicação.
     * <p>INVARIANTES DO DOMÍNIO: usa o mesmo registro que a publicação usaria.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; legenda que {@code falasDe} não abre fica com o registro da pasta.
     */
    static boolean temRegistro(Path arquivoCache, Path legenda, Function<Path, ? extends Collection<String>> falasDe) {
        return new RegistrosDaPublicacao(falasDe).queGerou(arquivoCache, legenda) != null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: onde fica, para cada fala em conflito, o texto que ela tinha antes de mudar na legenda e no
     * cache. Com ele a próxima publicação vê o conflito de novo. Sem ele o aviso saía uma vez só, e a correção do cache
     * ficava fora da legenda sem a tela dizer.
     *
     * <p>INVARIANTES DO DOMÍNIO: um arquivo de texto ao lado da base, uma linha por fala: o índice dela, uma tabulação e o
     * texto. Só existe enquanto houver conflito.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static Path conflitosAoLadoDe(Path base) {
        return base.resolveSibling(base.getFileName() + ".conflitos");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: lê o que {@link #conflitosAoLadoDe} guardou na publicação anterior.
     *
     * <p>INVARIANTES DO DOMÍNIO: as chaves são os índices das falas na base.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o arquivo, devolve vazio. Arquivo que não abre ou está estragado não para a
     * publicação nem desfaz correção: vale o que deu para ler, e a tela diz que o aviso pode faltar.
     */
    private Map<Integer, String> textosDeAntes(Path base, Path destino) {
        Map<Integer, String> textos = new HashMap<>();
        Path conflitos = conflitosAoLadoDe(base);
        if (Files.isRegularFile(conflitos)) {
            try {
                for (String linha : Files.readAllLines(conflitos)) {
                    String[] partes = linha.split("\t", 2);
                    textos.put(Integer.valueOf(partes[0]), partes[1]);
                }
            } catch (RuntimeException | IOException naoDeu) {
                contar(destino.getFileName() + ": não consegui ler " + conflitos + " ("
                    + TextoEmUmaLinha.semControles(naoDeu.getMessage()) + "): uma fala que mudou na legenda e também no"
                    + " cache pode ficar sem aviso.");
            }
        }
        return textos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda a legenda gerada como base da próxima mesclagem, e o texto antigo das falas em
     * conflito ao lado dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: registra o que foi gerado, não o que foi publicado; sem conflito, o arquivo deles
     * sai; sem caminho de base não faz nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; avisa no painel e no log, com a causa numa linha só. A base
     * anterior continua lá: a próxima execução mantém o que foi corrigido no arquivo, mas a fala que entrou agora
     * difere dela e parece mudada por alguém.
     */
    private void registrarBase(Path base, DocumentoLegenda gerado, List<MesclaDeTresVias.Conflito> conflitos,
            boolean ehSrt, Path destino) {
        if (base == null) {
            return;
        }
        try {
            Files.createDirectories(base.getParent());
            if (conflitos.isEmpty()) {
                Files.deleteIfExists(conflitosAoLadoDe(base));
            } else {
                Files.write(conflitosAoLadoDe(base), conflitos.stream()
                    .map(conflito -> conflito.gerada().indice() + "\t" + conflito.textoDeAntes()).toList());
            }
            escreverLegenda(base, gerado, ehSrt);
            RegistrosDaPublicacao.anotarPasta(base, destino);
        } catch (RuntimeException | java.io.IOException naoDeu) {
            String causa = TextoEmUmaLinha.semControles(naoDeu.getMessage());
            log.warn("Registro da publicação {} não gravado: {}", base, causa);
            uiLogger.log("[ MESCLA ] registro da publicação NÃO gravado (" + causa
                + "): na próxima execução, uma fala atualizada agora pode aparecer como mudada na legenda.");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: substitui a legenda existente pelo conteúdo já decidido, com backup
     * obrigatório quando ela muda e sem tocar no arquivo quando é idêntica.
     *
     * <p>INVARIANTES DO DOMÍNIO: backup antes de qualquer substituição; troca atômica; conteúdo
     * idêntico não é regravado; sem mesclagem ({@code mesclado == false}) a diferença é avisada com
     * os dois casos possíveis, porque aí o sistema não sabe separar correção do cache de correção
     * feita no arquivo. O exemplo citado nesse aviso sai numa linha só no painel e no log, e vai como é
     * para a lista de avisos.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: falha ao gerar, comparar ou fazer backup lança
     * {@link ArquivoLegendaException} antes de o destino ser tocado; o temporário é sempre apagado.
     *
     * @return o caminho do backup criado, ou {@code null} quando nada precisou ser substituído
     */
    private Path publicarPreservandoAnterior(Path destino, DocumentoLegenda documento, boolean ehSrt,
            boolean substituicaoPedida, List<String> avisos, boolean mesclado) {
        Path gerado;
        try {
            gerado = Files.createTempFile(destino.toAbsolutePath().getParent(),
                destino.getFileName().toString(), ".gerando.tmp");
        } catch (java.io.IOException e) {
            throw new ArquivoLegendaException("Não consegui preparar a nova versão de " + destino, e);
        }
        try {
            escreverLegenda(gerado, documento, ehSrt);
            boolean identico = Files.mismatch(gerado, destino) == -1L;
            if (identico && !substituicaoPedida) {
                uiLogger.log("[ SAIDA ] " + destino.getFileName()
                    + ": conteúdo idêntico ao já publicado — mantido sem regravar.");
                return null;
            }
            Path backup = politicaBackup.criarBackupAntesSobrescrita(destino);
            if (!identico && !substituicaoPedida && !mesclado) {
                // Decodificação TOLERANTE: o arquivo anterior pode ter sido salvo por outro programa
                // com byte inválido, e o aviso nunca pode ser o motivo de a publicação falhar.
                List<String> antes = new String(Files.readAllBytes(destino),
                    java.nio.charset.StandardCharsets.UTF_8).lines().toList();
                List<String> depois = new String(Files.readAllBytes(gerado),
                    java.nio.charset.StandardCharsets.UTF_8).lines().toList();
                int diferentes = Math.abs(antes.size() - depois.size());
                String exemplo = null;
                for (int i = 0; i < Math.min(antes.size(), depois.size()); i++) {
                    if (!antes.get(i).equals(depois.get(i))) {
                        diferentes++;
                        if (exemplo == null && antes.get(i).startsWith("Dialogue:")) {
                            exemplo = "no arquivo: \"" + textoDaLinha(antes.get(i))
                                + "\" → agora: \"" + textoDaLinha(depois.get(i)) + "\"";
                        }
                    }
                }
                // Os DOIS casos legítimos que produzem esta diferença pedem reações opostas, e o
                // aviso tem de dizer os dois: se foi o cache que mudou (Correção de Cache, 2.3), a
                // diferença É a correção chegando; se foi a legenda corrigida direto no .ass, a
                // correção acabou de ser substituída. Sem o registro da publicação anterior, o
                // sistema não sabe qual dos dois aconteceu.
                String aviso = "A legenda já publicada " + destino.getFileName() + " DIFERIA do que o cache"
                    + " gera em " + diferentes + " linha(s) e foi substituída pela versão do cache; a anterior"
                    + " está no backup. Se você corrigiu o cache (Correção de Cache), é a correção chegando."
                    + " Se a legenda tinha sido corrigida direto no .ass (Revisão de Lore, Concordância,"
                    + " edição manual), essa correção está no backup e não no arquivo."
                    + (exemplo != null ? " Exemplo: " + exemplo : "");
                String linhaDoAviso = TextoEmUmaLinha.semControles(aviso);
                log.warn("{} Backup: {}", linhaDoAviso, backup);
                uiLogger.log("[ ATENÇÃO ] " + linhaDoAviso + " Backup: " + backup);
                avisos.add(aviso);
            }
            org.traducao.projeto.core.util.ArquivoAtomicoUtil.substituirAtomico(gerado, destino);
            return backup;
        } catch (java.io.IOException e) {
            throw new ArquivoLegendaException("Falha ao publicar " + destino + " preservando a versão anterior", e);
        } finally {
            try {
                Files.deleteIfExists(gerado);
            } catch (java.io.IOException ignorada) {
                log.warn("Temporário {} não pôde ser apagado", gerado);
            }
        }
    }

    private static String textoDaLinha(String linhaAss) {
        String[] campos = linhaAss.split(",", 10);
        String texto = campos.length == 10 ? campos[9] : linhaAss;
        return texto.length() > 60 ? texto.substring(0, 60) + "…" : texto;
    }
}

package org.traducao.projeto.traducao.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traducao.projeto.cachetraducao.domain.ProvenienciaCache;
import org.traducao.projeto.core.texto.TextoEmUmaLinha;
import org.traducao.projeto.legenda.domain.ArquivoLegendaException;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaSrt;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaSrt;
import org.traducao.projeto.traducao.presentation.ui.ConsoleUILogger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 *   <li>A base é a última geração publicada NAQUELA pasta de saída (INV-MESCLA-001).</li>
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

    PublicadorLegendaMescla(LeitorLegendaAss leitor, LeitorLegendaSrt leitorSrt, EscritorLegendaAss escritor,
            EscritorLegendaSrt escritorSrt, ConsoleUILogger uiLogger, PoliticaBackupTraducao politicaBackup) {
        this.leitor = leitor;
        this.leitorSrt = leitorSrt;
        this.escritor = escritor;
        this.escritorSrt = escritorSrt;
        this.uiLogger = uiLogger;
        this.politicaBackup = politicaBackup;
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
     *       texto mudado nos dois lados é conflito, mantido o do arquivo e avisado. Tempo, estilo e posição
     *       são decididos à parte do texto.</li>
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
     *       mudado na parcial fica só nela, e a tela conta quantas falas são.</li>
     *   <li>A base registrada é sempre o que o programa gerou, sem o que veio do arquivo ou da parcial: é o
     *       que faz a correção continuar valendo na publicação seguinte.</li>
     * </ul>
     *
     * <h2>Comportamento em caso de falha</h2>
     * Falha ao gerar, comparar ou fazer backup lança {@link ArquivoLegendaException} antes de o
     * destino ser tocado. Falha ao ler a base ou o arquivo para mesclar degrada para a substituição
     * com backup (declarada no console). Parcial que não deu para comparar não para a publicação: vira
     * {@code [ ATENÇÃO ]} na tela e em {@code avisos}. Falha ao gravar a base só é avisada — a legenda já
     * foi publicada, e a próxima reexecução cai no caminho sem base.
     *
     * @param destino onde a legenda vai ficar, com o nome da final ou da parcial
     * @param gerado o que a tradução gerou agora
     * @param ehSrt o formato da legenda
     * @param substituicaoPedida o operador mandou refazer tudo
     * @param avisos recebe o que precisa de atenção de uma pessoa
     * @param arquivoCache o cache do episódio; a base mora ao lado dele
     */
    ResultadoPublicacao publicar(Path destino, DocumentoLegenda gerado, boolean ehSrt,
            boolean substituicaoPedida, List<String> avisos, Path arquivoCache) {
        Path base = basePorPastaDeSaida(arquivoCache, destino);
        boolean jaHaviaFinal = Files.exists(destino);
        DaParcial parcial = compararComAParcial(destino, gerado, ehSrt, arquivoCache);
        Set<Integer> preservadas = new LinkedHashSet<>();
        DocumentoLegenda novo = gerado;
        Set<Integer> textosDaParcial = Set.of();
        if (parcial.mescla() != null && !substituicaoPedida) {
            novo = parcial.mescla().documento();
            textosDaParcial = parcial.mescla().mantidas();
            preservadas.addAll(textosDaParcial);
        }
        Path backup = null;
        MesclaDeTresVias.Resultado daFinal = null;
        if (jaHaviaFinal) {
            MesclaDeTresVias.Resultado mescla = substituicaoPedida ? null
                : mesclar(destino, novo, ehSrt, registroDe(arquivoCache, destino), textosDaParcial);
            if (mescla != null) {
                novo = mescla.documento();
                preservadas.addAll(mescla.mantidas());
                daFinal = mescla;
            }
            backup = publicarPreservandoAnterior(destino, novo, ehSrt, substituicaoPedida, avisos, mescla != null);
            if (mescla != null && !mescla.naoLevadas().isEmpty()) {
                pedirAtencao(destino.getFileName() + ": " + mescla.naoLevadas().size() + " fala(s) mudada(s) direto na"
                    + " legenda" + INGLESA_MUDOU + " Elas estão na cópia: " + backup, avisos);
            }
        } else {
            escreverLegenda(destino, novo, ehSrt);
        }
        registrarBase(base, gerado, ehSrt, destino);
        contarDaParcial(destino, parcial, daFinal, jaHaviaFinal, substituicaoPedida, avisos);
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
        Path registro = registroDe(arquivoCache, parcial);
        try {
            if (!foiAUltimaPublicada(parcial, registro, destino, registroDe(arquivoCache, destino))) {
                return DaParcial.NADA;
            }
            if (registro == null) {
                return new DaParcial(parcial, null, "falta o registro do que o programa tinha gravado nela");
            }
            return MesclaDeTresVias.mesclar(ler(parcial, ehSrt), ler(registro, ehSrt), gerado)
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
     */
    private void contarDaParcial(Path destino, DaParcial parcial, MesclaDeTresVias.Resultado daFinal, boolean jaHaviaFinal,
            boolean substituicaoPedida, List<String> avisos) {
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
        List<MesclaDeTresVias.Conflito> conflitos = mescla.conflitos().stream()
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
        return TextoEmUmaLinha.semControles(deUm + ": \"" + recortar(conflito.daLegenda().texto()) + "\" | "
            + doOutro + ": \"" + recortar(conflito.gerada().texto()) + "\"");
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
     * <p>INVARIANTES DO DOMÍNIO: no conflito vale a fala do arquivo; a fala e a causa citadas no resumo
     * saem numa linha só, no painel e no log, e a legenda devolvida leva o texto como ele é. O texto que veio da parcial
     * não é mostrado aqui como se fosse do cache; dele fala {@link #contarDaParcial}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem base, com arquivo ou base ilegível, ou com outro número de
     * falas, devolve {@code null} e diz no painel que a mesclagem não foi feita.
     *
     * @param textosDaParcial as falas de {@code gerado} cujo texto foi trazido da parcial
     */
    private MesclaDeTresVias.Resultado mesclar(Path destino, DocumentoLegenda gerado, boolean ehSrt, Path base,
            Set<Integer> textosDaParcial) {
        if (base == null) {
            uiLogger.log("[ MESCLA ] " + destino.getFileName() + ": sem registro da publicação anterior"
                + " — não dá para separar correção feita no arquivo de correção feita no cache.");
            return null;
        }
        DocumentoLegenda noArquivo;
        DocumentoLegenda publicadoAntes;
        try {
            noArquivo = ler(destino, ehSrt);
            publicadoAntes = ler(base, ehSrt);
        } catch (RuntimeException naoDeu) {
            uiLogger.log("[ MESCLA ] " + destino.getFileName() + ": não consegui ler o arquivo ou a base ("
                + TextoEmUmaLinha.semControles(naoDeu.getMessage()) + ") — mesclagem NÃO feita.");
            return null;
        }
        MesclaDeTresVias.Resultado mescla =
            MesclaDeTresVias.mesclar(noArquivo, publicadoAntes, gerado).orElse(null);
        if (mescla == null) {
            uiLogger.log("[ MESCLA ] " + destino.getFileName() + ": o número de falas não é o mesmo no arquivo ("
                + falas(noArquivo) + "), na publicação anterior (" + falas(publicadoAntes) + ") e na de agora ("
                + falas(gerado) + ") — não dá para saber qual é qual, mesclagem NÃO feita.");
            return null;
        }
        int daLegenda = mescla.comAlgoDaLegenda().size();
        if (daLegenda > 0 || mescla.cabecalhoMantido() || mescla.atualizadas() > 0) {
            List<MesclaDeTresVias.Conflito> conflitos = mescla.conflitos().stream()
                .filter(c -> !textosDaParcial.contains(c.gerada().indice())).toList();
            String exemplo = conflitos.stream().filter(c -> c.daLegenda().temTexto() && c.gerada().temTexto())
                .findFirst().map(c -> ". Ex.: " + exemplo(c, "no arquivo", "o cache gera agora")).orElse("");
            contar(destino.getFileName() + ": " + daLegenda
                + " fala(s) corrigida(s) direto no arquivo mantida(s) (o cache não as conhece), "
                + (mescla.ajustadas().isEmpty() ? "" : mescla.ajustadas().size()
                    + " com tempo, estilo ou posição da legenda, ")
                + mescla.atualizadas() + " atualizada(s) pelo cache"
                + (conflitos.isEmpty() ? "" : ", " + conflitos.size()
                    + " CONFLITO(s) — mudou no arquivo E no cache; mantida a do arquivo" + exemplo)
                + (mescla.cabecalhoMantido() ? "; cabeçalho editado no arquivo (estilos/fonte) mantido" : "")
                + ".");
        }
        return mescla;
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
     * PROPÓSITO DE NEGÓCIO: endereço da base da mescla de três vias PARA ESTA PASTA DE SAÍDA
     * (INV-MESCLA-001). A base era só {@code .publicado/<nome>}: duas pastas de saída para a
     * mesma entrada (a padrão e uma escolhida na tela, ou o reuso entre modelos) dividiam a base, e
     * a correção da 2.3 publicada numa virava "correção feita no arquivo" na outra — nunca chegava
     * lá, e o console dizia "mantida" (auditoria de 28/10/2026).
     *
     * <p>INVARIANTES DO DOMÍNIO: a pasta vira um identificador estável (SHA-256 do caminho absoluto
     * normalizado, em minúsculas porque o Windows não distingue caixa); o caminho legível fica em
     * {@code ORIGEM.txt} ao lado, para quem abrir a pasta.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; sem pasta-mãe, usa a raiz {@code .publicado}.
     */
    static Path basePorPastaDeSaida(Path arquivoCache, Path arquivoSaida) {
        Path pasta = arquivoSaida.toAbsolutePath().normalize().getParent();
        Path publicado = arquivoCache.getParent().resolve(".publicado");
        if (pasta == null) {
            return publicado.resolve(arquivoSaida.getFileName().toString());
        }
        return publicado.resolve(ProvenienciaCache.hashDe(pasta.toString().toLowerCase(java.util.Locale.ROOT)).substring(0, 12))
            .resolve(arquivoSaida.getFileName().toString());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha o registro do que o programa gerou na última publicação deste arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale o da pasta de saída; sem ele, o antigo, que era só pelo nome do arquivo
     * (antes de 28/10/2026). O antigo não é apagado: serve a toda pasta que ainda não tem o seu.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhum dos dois, devolve {@code null}.
     */
    private static Path registroDe(Path arquivoCache, Path arquivoSaida) {
        Path daPasta = basePorPastaDeSaida(arquivoCache, arquivoSaida);
        if (Files.isRegularFile(daPasta)) {
            return daPasta;
        }
        Path porNome = arquivoCache.getParent().resolve(".publicado").resolve(arquivoSaida.getFileName().toString());
        return Files.isRegularFile(porNome) ? porNome : null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: guarda a legenda gerada como base da próxima mesclagem.
     *
     * <p>INVARIANTES DO DOMÍNIO: registra o que foi gerado, não o que foi publicado; sem caminho de base
     * não faz nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; avisa no painel e no log, com a causa numa linha só,
     * que a próxima execução não vai preservar correções feitas no arquivo.
     */
    private void registrarBase(Path base, DocumentoLegenda gerado, boolean ehSrt, Path destino) {
        if (base == null) {
            return;
        }
        try {
            Files.createDirectories(base.getParent());
            escreverLegenda(base, gerado, ehSrt);
            Path origem = base.getParent().resolve("ORIGEM.txt");
            if (!base.getParent().getFileName().toString().equals(".publicado") && !Files.exists(origem)) {
                Files.writeString(origem, "pasta de saida desta base: "
                    + destino.toAbsolutePath().normalize().getParent() + System.lineSeparator(),
                    java.nio.charset.StandardCharsets.UTF_8);
            }
        } catch (RuntimeException | java.io.IOException naoDeu) {
            String causa = TextoEmUmaLinha.semControles(naoDeu.getMessage());
            log.warn("Registro da publicação {} não gravado: {}", base, causa);
            uiLogger.log("[ MESCLA ] registro da publicação NÃO gravado (" + causa
                + ") — a próxima reexecução não conseguirá preservar correções feitas no arquivo.");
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

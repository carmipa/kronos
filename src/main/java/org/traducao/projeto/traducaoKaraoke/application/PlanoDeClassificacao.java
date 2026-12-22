package org.traducao.projeto.traducaoKaraoke.application;

import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.core.texto.dicionarioOrtografia.IdiomaDaLetra;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.PadraoEstiloMusical;
import org.traducao.projeto.traducaoKaraoke.domain.ClasseLinhaKaraoke;
import org.traducao.projeto.traducaoKaraoke.domain.SinaisDeKaraoke;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * PROPÓSITO DE NEGÓCIO: decide a classe de TODOS os eventos de um arquivo de legenda de uma vez
 * só, e passa a ser o único lugar que sabe ler do ASS as duas evidências externas de karaokê —
 * o campo {@code Effect} e a existência de camada romaji no mesmo instante.
 *
 * <h2>O desperdício que originou, medido</h2>
 * {@code TraduzirKaraokeUseCase} percorria o documento DUAS vezes e chamava
 * {@code classificar} nas duas — uma no pré-passe que descobre os instantes com romaji, outra no
 * laço que emite os eventos. No acervo isso é <b>3,95 milhões de classificações onde 1,98 milhão
 * basta</b>. Nenhum JIT conserta trabalho feito duas vezes de propósito.
 *
 * <p>E o ganho maior nem é esse: com a decisão isolada aqui, mexer no critério de música deixa de
 * exigir tocar num método que também grava cache e escreve arquivo.
 *
 * <h2>A ORDEM dos dois passes, que não é arbitrária</h2>
 * O pré-passe classifica com <b>apenas</b> o campo {@code Effect} — nunca com a evidência de
 * "romaji no mesmo instante". Se ele usasse, a regra se alimentaria da própria conclusão e uma
 * linha puxaria a vizinha para dentro da música em cascata. Só o passe final recebe as duas.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>A classe é indexada por POSIÇÃO no documento, não por igualdade de evento: duas linhas
 *       idênticas em instantes diferentes são eventos diferentes, e karaokê é cheio delas — no
 *       86 a mesma frase aparece 650 vezes.</li>
 *   <li>Evento que não é diálogo ou não tem texto é {@link ClasseLinhaKaraoke#FORA_DE_MUSICA},
 *       sem consultar o classificador.</li>
 *   <li>É imutável depois de montado. Quem consulta não pode mudar a decisão.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Índice fora da faixa devolve {@code FORA_DE_MUSICA} — o lado que não traduz e não altera.
 * Prefixo malformado devolve evidência ausente, que é o lado restritivo. Nunca lança.
 */
public final class PlanoDeClassificacao {

    /**
     * Folga em centésimos nos DOIS lados do casamento de instante entre o pedaço e a frase: o
     * fill de karaokê adianta e atrasa a linha por frações (medido no OPL2 do Unicorn — 0,15s no
     * início, 0,10s no fim). Um só valor para os dois lados, porque a assimetria era o defeito.
     */
    private static final long FOLGA_INSTANTE_CS = 100;

    /**
     * Folga, em centésimos, para duas camadas serem do MESMO momento da música — em cada ponta da
     * janela (início e fim), separadamente.
     *
     * <h2>O prejuízo que originou, medido em 24/09/2026</h2>
     * O pareamento era por instante EXATO. Na abertura do 86 E01 a camada romaji do verso termina
     * em 22:54.48 e a inglesa em 22:54.60 — 12 centésimos —, então a inglesa "não tinha original
     * preservada", empilhava {@code inglês\Nportuguês} e a tela mostrava romaji + inglês + português.
     * Um verso dura segundos; dois versos DIFERENTES nunca têm as duas pontas a menos de meio segundo.
     */
    static final long FOLGA_PAR_DE_CAMADAS_CS = 50;

    private final List<ClasseLinhaKaraoke> classePorPosicao;
    /** Janelas [início, fim] em centésimos das camadas com a letra ORIGINAL preservada. */
    private final List<long[]> janelasComOriginalPreservada;
    /**
     * Janelas do verso cantado em inglês que ficou intacto na camada do romaji
     * ({@link #inglesCantadoNaCamadaOriginal}), por camada PARCEIRA: só a tradução dessa camada
     * encontra a original preservada. Filme do Macross 7, 22/12/2026: com a janela valendo para
     * todas as camadas, o verso de outra música cantada junto era trocado no lugar.
     */
    private final Map<String, List<long[]>> janelasPorCamadaParceira;
    /**
     * Posição da FRASE inteira → posições das sílabas/palavras do KFX que a pintam por cima. Só
     * entra frase cujos pedaços reconstroem o texto dela (ver {@link #posicoesDeSilaba}).
     */
    private final Map<Integer, List<Integer>> silabasPorFrase;
    /** Posições traduzíveis com a letra original acesa em SÍLABAS no meio delas (ver {@link #originalEmSilabas}). */
    private final Set<Integer> comOriginalEmSilabas;
    /** Posição do verso de duas línguas → o verso e o que fazer com a linha de baixo. */
    private final Map<Integer, VersosBilingues.Achado> versos;
    /** Se toda pergunta feita ao dicionário para classificar este arquivo teve resposta. */
    private final boolean dicionarioRespondeu;

    /**
     * Mínimo de sílabas distintas acesas para contar como letra cantada: com menos, uma sílaba solta
     * de outra camada decidiria sozinha.
     */
    static final int MINIMO_SILABAS_DO_ORIGINAL = 4;
    /** O limiar de romaji do detector do peer legenda (70), aplicado às sílabas acesas juntas. */
    static final int LIMIAR_ROMAJI_DAS_SILABAS = 70;

    private PlanoDeClassificacao(List<ClasseLinhaKaraoke> classePorPosicao,
                                 List<long[]> janelasComOriginalPreservada,
                                 Map<String, List<long[]>> janelasPorCamadaParceira,
                                 Map<Integer, List<Integer>> silabasPorFrase,
                                 Set<Integer> comOriginalEmSilabas,
                                 Map<Integer, VersosBilingues.Achado> versos,
                                 boolean dicionarioRespondeu) {
        this.classePorPosicao = List.copyOf(classePorPosicao);
        this.janelasComOriginalPreservada = List.copyOf(janelasComOriginalPreservada);
        Map<String, List<long[]>> copia = new HashMap<>();
        janelasPorCamadaParceira.forEach((camada, janelas) -> copia.put(camada, List.copyOf(janelas)));
        this.janelasPorCamadaParceira = Map.copyOf(copia);
        this.silabasPorFrase = Map.copyOf(silabasPorFrase);
        this.comOriginalEmSilabas = Set.copyOf(comOriginalEmSilabas);
        this.versos = Map.copyOf(versos);
        this.dicionarioRespondeu = dicionarioRespondeu;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: monta o plano do arquivo inteiro — dois passes, uma decisão por
     * evento.
     *
     * <p>INVARIANTES DO DOMÍNIO: o pré-passe usa SÓ o campo {@code Effect}; o passe final usa
     * {@code Effect} mais o pareamento por instante. Ver a nota de ORDEM no topo da classe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: documento nulo devolve um plano vazio, que responde
     * {@code FORA_DE_MUSICA} para tudo.
     */
    public static PlanoDeClassificacao montar(DocumentoLegenda documento,
                                              ClassificadorLetraKaraokeService classificador) {
        return montar(documento, classificador, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo plano, agora aplicando a regra de Paulo de 24/09/2026 para a
     * camada ORIGINAL: <i>"a linha de cima mistura inglês e japonês e a de baixo é a que o texto
     * todo é inglês da música e vira português"</i>.
     *
     * <h2>O que muda</h2>
     * Uma linha que o classificador chamou de ORIGINAL (pelo NOME do estilo — {@code Song JP},
     * {@code JP Song}, {@code ED-ROM} — ou pelo desempate silábico) mas cujo texto é todo inglês
     * passa a ser traduzida. Sem romaji irmão no instante ela é a letra cantada e empilha
     * {@code inglês\Nportuguês} (Zeta "I wanna have a pure time!", 0083 "Men of destiny!"); com
     * romaji irmão ela é a tradução do fansub posta no estilo JP e é trocada no lugar (08th "I was
     * watching you as you were watching the sun rise."). Linha que MISTURA as duas línguas
     * ("Kagayaku my history", "Stay together sono toki") continua intacta.
     *
     * <h2>"Todo inglês", medido com os três dicionários ({@link IdiomaDaLetra})</h2>
     * Toda palavra reconhecida pelo português ou pelo inglês E (ao menos DUAS que só o inglês
     * reconhece, OU todas elas só-inglesas — o verso de uma palavra "Dreamer...", "One,": 5 de 21
     * linhas de uma palavra no acervo, todas inglês). O rótulo ROMAJI não serve de prova: o {@code ja_ROMAJI} deixa {@code wa},
     * {@code ga}, {@code shitemo}, {@code kawaranai} como DESCONHECIDA — então palavra que nenhum
     * dos dois reconhece é tratada como possível japonês e barra a conversão. O piso de duas é o que
     * barra "ai suru anata ni sou yo", em que o pt_BR aceita todas menos "yo". Medido no acervo em
     * 24/09/2026: 523 linhas originais distintas, 105 convertidas, todas inglês na leitura, zero
     * romaji. LIMITAÇÃO DECLARADA: o piso foi escolhido olhando esse mesmo acervo.
     *
     * <p>INVARIANTES DO DOMÍNIO: sem corretor, ou com o dicionário inglês fora do ar, NADA muda —
     * o plano sai idêntico ao da versão sem este parâmetro (falha fechada). A linha convertida sai
     * das janelas de "original preservada", senão acharia a SI MESMA como irmã e trocaria o inglês
     * cantado em vez de empilhar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro do corretor devolve o plano sem a conversão.
     */
    public static PlanoDeClassificacao montar(DocumentoLegenda documento,
                                              ClassificadorLetraKaraokeService classificador,
                                              org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda corretor) {
        return montar(documento, classificador, corretor, LetrasDoCache.VAZIO);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o mesmo plano, agora separando as duas linhas do verso que traz o romaji em cima e o
     * inglês do fansub embaixo ({@link VersosBilingues}). Inteiro, ele ia ao modelo com o romaji junto, ou ficava
     * em inglês por causa das partículas japonesas.
     *
     * <p>INVARIANTES DO DOMÍNIO: o verso a traduzir e o que ficou em dúvida são {@code TRADUZIVEL_INGLES}; o que
     * o cache confirma como publicado é {@code JA_PORTUGUES}. As outras perguntas do plano não veem nenhum deles, mas a
     * linha de cima conta como a letra original na tela para as linhas vizinhas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem o dicionário o verso que o cache não conhece fica em dúvida, e a
     * pergunta sem resposta impede a limpeza do cache.
     *
     * @param cache o que o cache desta legenda já sabe das letras dela
     */
    static PlanoDeClassificacao montar(DocumentoLegenda documento, ClassificadorLetraKaraokeService classificador,
                                       CorretorOrtograficoLegenda corretor, LetrasDoCache cache) {
        if (documento == null || documento.eventos() == null) {
            return new PlanoDeClassificacao(List.of(), List.of(), Map.of(), Map.of(), Set.of(), Map.of(), true);
        }
        List<EventoLegenda> eventos = documento.eventos();

        // As sílabas de fill do KFX são calculadas ANTES do conjunto comRomaji, porque uma
        // sílaba solta engana a deteccao de original neste primeiro passe (que ainda nao tem o
        // sinal silabaDeFraseIrma). Medido em 21/09/2026 no OPL2 do Unicorn: o fragmento "I" de
        // "I know that all the lies..." e de "I wonder how long..." (a letra "i", que casa o
        // padrao de silaba japonesa) saia ORIGINAL_JAPONES aqui e marcava o instante da frase
        // como "tem original preservada" — a frase INGLESA no mesmo instante entao NAO empilhava
        // o ingles original, e a abertura saia so em PT (2 de 16 frases). A original de verdade
        // (romaji do ED) e FRASE, nunca fragmento, entao continua contando: o scar das 22/23
        // linhas do ED single-layer segue protegido.
        Map<Integer, List<Integer>> silabasPorFrase = new HashMap<>();
        Set<Integer> silabas = posicoesDeSilaba(eventos, silabasPorFrase);

        // Duas perguntas diferentes, com réguas diferentes de propósito:
        //  - "há romaji no MESMO instante?" é EVIDÊNCIA DE MÚSICA para linhas cujo estilo não diz
        //    nada. Continua exigindo o instante EXATO. Com folga, fala de DIÁLOGO que coincide com
        //    um verso passava a ser tratada como letra e ia ao LLM — medido em 24/09/2026 no acervo:
        //    "Como posso pilotar o Zeta Gundam..." (ZZ) e "Aina Sakhalin... Ela tem um namorado?"
        //    (08th), as duas em português.
        //  - "já existe a letra original preservada?" decide só EMPILHAR ou não uma linha que JÁ é
        //    música, e aqui a folga é a correção (F6, ver FOLGA_PAR_DE_CAMADAS_CS).
        Set<String> instantesExatosComRomaji = new HashSet<>();
        List<long[]> janelasComRomaji = new ArrayList<>();
        for (int i = 0; i < eventos.size(); i++) {
            EventoLegenda ev = eventos.get(i);
            if (!classificavel(ev) || silabas.contains(i)) {
                continue;
            }
            ClasseLinhaKaraoke previa = classificador.classificar(
                ev.estilo(), ev.texto(), new SinaisDeKaraoke(campoEfeitoDe(ev), false));
            // Crédito ("OP Credits", "Staff") em kanji é japonês e casa "op", mas não é a LETRA: se
            // contasse como original preservada, a camada única inglesa trocaria no lugar e a letra
            // sumiria da tela — a classe do Unicorn 22/23 (auditoria de 28/10/2026).
            if (previa != ClasseLinhaKaraoke.ORIGINAL_JAPONES || ESTILO_DE_CREDITOS.matcher(
                    ev.estilo() == null ? "" : ev.estilo()).find()) {
                continue;
            }
            instantesExatosComRomaji.add(instanteExato(ev));
            long ini = inicioCs(ev);
            long fim = fimCs(ev);
            if (ini >= 0 && fim >= 0) {
                janelasComRomaji.add(new long[] {ini, fim, i});
            }
        }

        List<ClasseLinhaKaraoke> classes = new ArrayList<>(eventos.size());
        for (int i = 0; i < eventos.size(); i++) {
            EventoLegenda ev = eventos.get(i);
            if (!classificavel(ev)) {
                classes.add(ClasseLinhaKaraoke.FORA_DE_MUSICA);
                continue;
            }
            classes.add(classificador.classificar(ev.estilo(), ev.texto(),
                new SinaisDeKaraoke(campoEfeitoDe(ev), instantesExatosComRomaji.contains(instanteExato(ev)),
                    silabas.contains(i))));
        }

        Map<Integer, VersosBilingues.Achado> versos =
            VersosBilingues.reconhecer(eventos, classes, classificador, corretor, cache);
        versos.forEach((i, achado) -> {
            classes.set(i, ClasseLinhaKaraoke.JA_PORTUGUES);
            janelasComRomaji.add(new long[] {inicioCs(eventos.get(i)), fimCs(eventos.get(i)), i});
        });

        AtomicBoolean semResposta = new AtomicBoolean(versos.values().stream()
            .anyMatch(achado -> achado.destino() == VersosBilingues.Destino.SEM_DICIONARIO));
        Set<Integer> todaInglesa = new HashSet<>(originaisTodaInglesas(eventos, classes, silabas, corretor, semResposta));
        todaInglesa.removeAll(comTraducaoDoFansubNoMesmoMomento(eventos, classes, todaInglesa));
        if (!todaInglesa.isEmpty()) {
            for (int i : todaInglesa) {
                classes.set(i, ClasseLinhaKaraoke.TRADUZIVEL_INGLES);
            }
            janelasComRomaji.removeIf(j -> todaInglesa.contains((int) j[2]));
        }
        for (int i : traduziveisJaEmPortugues(eventos, classes, todaInglesa, corretor, semResposta)) {
            classes.set(i, ClasseLinhaKaraoke.JA_PORTUGUES);
        }
        Map<String, List<long[]>> janelasPorCamadaParceira = new HashMap<>();
        inglesCantadoNaCamadaOriginal(eventos, classes, versos.keySet()).forEach((i, parceiras) -> {
            classes.set(i, ClasseLinhaKaraoke.ORIGINAL_JAPONES);
            long[] janela = {inicioCs(eventos.get(i)), fimCs(eventos.get(i)), i};
            for (String parceira : parceiras) {
                janelasPorCamadaParceira.computeIfAbsent(parceira, c -> new ArrayList<>()).add(janela);
            }
        });
        for (int i : letraAoLadoDaTraducaoRotulada(eventos, classes)) {
            classes.set(i, ClasseLinhaKaraoke.ORIGINAL_JAPONES);
            janelasComRomaji.add(new long[] {inicioCs(eventos.get(i)), fimCs(eventos.get(i)), i});
        }
        Set<Integer> comOriginalEmSilabas = originalEmSilabas(eventos, classes, silabasPorFrase, classificador);
        versos.forEach((i, achado) -> classes.set(i, achado.destino() == VersosBilingues.Destino.PUBLICADO
            ? ClasseLinhaKaraoke.JA_PORTUGUES : ClasseLinhaKaraoke.TRADUZIVEL_INGLES));
        return new PlanoDeClassificacao(classes, janelasComRomaji, janelasPorCamadaParceira, silabasPorFrase,
            comOriginalEmSilabas, versos, !semResposta.get());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconhece a letra ORIGINAL que está na tela desenhada SÍLABA A SÍLABA,
     * sem nenhuma linha inteira — para a tradução inglesa do fansub virar só português no lugar, em
     * vez de empilhar o inglês.
     *
     * <h2>O prejuízo que originou, medido em 12/10/2026</h2>
     * No encerramento do 86 (Partes 1 e 2) o romaji ("Silent haze kasumi gachi ni toraeru kage",
     * "kimi no koto wo kangaeru") é desenhado sílaba por sílaba em três camadas, no alto da tela, e
     * não existe a linha inteira. As janelas de "original preservada" só conhecem linha inteira, e
     * a 4.1 empilhava {@code inglês\Nportuguês}: a tela mostrava romaji + inglês + português — o
     * inglês do fansub que Paulo manda sair ("removemos o inglês e deixamos só o português").
     *
     * <p>INVARIANTES DO DOMÍNIO: olha o MEIO de cada linha traduzível; conta os eventos de efeito
     * acesos ali, tirando os pedaços da PRÓPRIA frase ({@link #silabasDaFrase}) e as cópias de
     * camada (mesmo instante e texto). Com {@value #MINIMO_SILABAS_DO_ORIGINAL} sílabas ou mais e
     * romaji pelo critério do detector ({@value #LIMIAR_ROMAJI_DAS_SILABAS}), o original está na
     * tela. Sílaba inglesa ("Do", "you", "feel", "a", "lone") não chega ao limiar: a letra cantada
     * em inglês, sem romaji, continua empilhando (o encerramento ED2 do Unicorn).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo ilegível ou classificador ausente deixam a posição
     * de fora — o lado que empilha, preservando a letra.
     */
    private static Set<Integer> originalEmSilabas(List<EventoLegenda> eventos, List<ClasseLinhaKaraoke> classes,
                                                  Map<Integer, List<Integer>> silabasPorFrase,
                                                  ClassificadorLetraKaraokeService classificador) {
        if (classificador == null) {
            return Set.of();
        }
        List<Integer> efeitos = new ArrayList<>();
        for (int j = 0; j < eventos.size(); j++) {
            if (classes.get(j) == ClasseLinhaKaraoke.EFEITO_KFX && inicioCs(eventos.get(j)) >= 0
                && fimCs(eventos.get(j)) >= 0) {
                efeitos.add(j);
            }
        }
        if (efeitos.isEmpty()) {
            return Set.of();
        }
        efeitos.sort(Comparator.comparingLong((Integer j) -> inicioCs(eventos.get(j))).thenComparingInt(j -> j));
        Set<Integer> resultado = new HashSet<>();
        for (int i = 0; i < eventos.size(); i++) {
            if (classes.get(i) != ClasseLinhaKaraoke.TRADUZIVEL_INGLES) {
                continue;
            }
            long ini = inicioCs(eventos.get(i));
            long fim = fimCs(eventos.get(i));
            if (ini < 0 || fim <= ini) {
                continue;
            }
            long meio = (ini + fim) / 2;
            Set<Integer> daPropriaFrase = new HashSet<>(silabasPorFrase.getOrDefault(i, List.of()));
            Set<String> vistas = new HashSet<>();
            StringBuilder silabas = new StringBuilder();
            int distintas = 0;
            for (int j : efeitos) {
                EventoLegenda ef = eventos.get(j);
                long iniJ = inicioCs(ef);
                if (iniJ > meio) {
                    break;
                }
                if (fimCs(ef) <= meio || daPropriaFrase.contains(j)) {
                    continue;
                }
                String visivel = visivelDe(ef);
                if (visivel.isEmpty() || !vistas.add(iniJ + "|" + fimCs(ef) + "|" + visivel)) {
                    continue;
                }
                silabas.append(visivel).append(' ');
                distintas++;
            }
            if (distintas >= MINIMO_SILABAS_DO_ORIGINAL
                && classificador.proporcaoRomaji(silabas.toString()) >= LIMIAR_ROMAJI_DAS_SILABAS) {
                resultado.add(i);
            }
        }
        return resultado;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: das linhas originais todas em inglês (F8), as que têm a TRADUÇÃO DO
     * FANSUB no mesmo momento — essas são a letra cantada em inglês e ficam intactas, e a tradução
     * do fansub ao lado vira só português (ela encontra o original preservado e não empilha).
     *
     * <h2>A decisão que originou, 12/10/2026</h2>
     * Encerramento do Break Blade 1-5: o último verso é cantado em inglês ("ALIVE SERIOUS AGE", na
     * altura do romaji) e o fansub pôs embaixo "Alive in this serious age". Com o F8 as duas linhas
     * viravam {@code inglês\Nportuguês} e a tela mostrava quatro linhas. Paulo escolheu: o original
     * intacto em cima e só o português embaixo — a regra geral dele (a camada original sempre fica;
     * o inglês do fansub é traduzido e sai).
     *
     * <p>INVARIANTES DO DOMÍNIO: "tradução do fansub" é linha {@code TRADUZIVEL_INGLES} que não é
     * candidata do F8, com as DUAS pontas a até {@link #FOLGA_PAR_DE_CAMADAS_CS} das pontas do
     * original — o mesmo critério de "mesmo momento" do F6. Linha cantada sozinha (Zeta, 0083)
     * continua no F8 e empilha. Romaji irmão (08th) não é tradução do fansub e não muda nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem candidatas, ou tempo ilegível, nenhuma posição sai —
     * o F8 segue como era.
     */
    private static Set<Integer> comTraducaoDoFansubNoMesmoMomento(List<EventoLegenda> eventos,
            List<ClasseLinhaKaraoke> classes, Set<Integer> candidatas) {
        if (candidatas.isEmpty()) {
            return Set.of();
        }
        List<long[]> doFansub = new ArrayList<>();
        for (int j = 0; j < eventos.size(); j++) {
            if (classes.get(j) == ClasseLinhaKaraoke.TRADUZIVEL_INGLES && !candidatas.contains(j)) {
                long ini = inicioCs(eventos.get(j));
                long fim = fimCs(eventos.get(j));
                if (ini >= 0 && fim >= 0) {
                    doFansub.add(new long[] {ini, fim});
                }
            }
        }
        Set<Integer> intactas = new HashSet<>();
        for (int i : candidatas) {
            long ini = inicioCs(eventos.get(i));
            long fim = fimCs(eventos.get(i));
            if (ini < 0 || fim < 0) {
                continue;
            }
            for (long[] f : doFansub) {
                if (Math.abs(f[0] - ini) <= FOLGA_PAR_DE_CAMADAS_CS && Math.abs(f[1] - fim) <= FOLGA_PAR_DE_CAMADAS_CS) {
                    intactas.add(i);
                    break;
                }
            }
        }
        return intactas;
    }

    /** Linhas originais com a mesma posição para uma camada contar como a camada ORIGINAL da música. */
    static final int MINIMO_ORIGINAIS_DA_CAMADA = 3;
    /** Linhas originais traduzidas no mesmo momento para uma camada contar como a PARCEIRA dela. */
    static final int MINIMO_PARES_DA_CAMADA_PARCEIRA = 3;
    private static final java.util.regex.Pattern POS_Y =
        java.util.regex.Pattern.compile("\\\\pos\\(\\s*-?[0-9.]+\\s*,\\s*(-?[0-9.]+)\\s*\\)");
    private static final java.util.regex.Pattern MOVE = java.util.regex.Pattern.compile("\\\\move\\(");
    /** {@code \an<1-9>}, ou o {@code \a<n>} legado do SSA; nunca casa {@code \alpha}. */
    private static final java.util.regex.Pattern ALINHAMENTO =
        java.util.regex.Pattern.compile("\\\\an([1-9])|\\\\a([0-9]{1,2})");
    /** Posição do MarginV no prefixo do evento (Layer, Start, End, Style, Name, MarginL, MarginR, MarginV). */
    private static final int CAMPO_MARGEM_VERTICAL = 7;

    /**
     * PROPÓSITO DE NEGÓCIO: a linha em inglês que está NA CAMADA DA LETRA ORIGINAL (mesmo estilo e
     * mesma altura do romaji) e tem, no mesmo momento, a tradução do fansub em OUTRA camada — é o
     * verso cantado em inglês, e fica intacto; a tradução do fansub ao lado encontra o original
     * preservado e vira só português.
     *
     * <h2>A decisão que originou, 12/10/2026</h2>
     * Break Blade 1-5, encerramento: o romaji é desenhado em {@code \pos(502.5,165)} e a tradução
     * do fansub em {@code \pos(502.5,930)}, os dois no estilo "Ending". O último verso é cantado em
     * inglês, "ALIVE SERIOUS AGE", na altura do romaji, e o fansub pôs embaixo "Alive in this
     * serious age". O classificador chama as duas de tradução (texto inglês) e a tela mostrava
     * quatro linhas. Paulo: o original intacto em cima, e embaixo só o português.
     *
     * <h2>Camada sem {@code \pos}, medido em 22/12/2026</h2>
     * Kabaneri, especiais 1 e 2: o romaji vem em "ED Top" e a tradução do fansub em "ED Bottom",
     * no mesmo instante e sem {@code \pos}. Dois versos do romaji misturam palavras inglesas (3
     * de 4 palavras silabáveis, abaixo do desempate) e o classificador os chamava de tradução: a
     * simulação da 4.1 ia traduzir no lugar a letra cantada. Antes desta data, linha sem
     * {@code \pos} não tinha camada e a regra não a alcançava; agora a camada dela é o estilo
     * mais a posição declarada na própria linha ({@link #camadaDe}).
     *
     * <h2>Camada parceira, medido em 22/12/2026 no acervo do SSD</h2>
     * Duas obras fora do Kabaneri mostraram que estilo sozinho não basta. Reconguista, filme IV: o
     * fansub põe o romaji e a tradução no MESMO estilo "OP Top", separados só pelo {@code \an1} da
     * tradução, e repete tudo em "OP Top Glow" — a tradução caía na camada do romaji, a cópia Glow
     * virava a irmã, e a tradução do OP ficaria em inglês. Filme do Macross 7: duas músicas tocam
     * juntas; o verso inglês de uma, sem tradução própria naquele instante, casava com a tradução
     * da OUTRA música e saía intacto. Por isso a irmã tem de estar numa camada PARCEIRA — a que
     * traduz aquela camada original no mesmo momento mais vezes no arquivo.
     *
     * <h2>Tradução do fansub já em português, medido em 22/12/2026 no acervo do SSD</h2>
     * A 4.1 também roda sobre arquivo já publicado (Macross 7 Encore): a tradução do fansub está
     * em português e sai do plano como {@code JA_PORTUGUES}. Contada só com as linhas ainda em
     * inglês, a camada parceira nunca chegava a três pares, e o grito em inglês e os versos mistos de
     * romaji com inglês voltavam a ser tradução — a letra cantada seria trocada. Na
     * escolha da parceira e da irmã, a tradução do fansub conta em inglês OU já em português; o
     * verso que fica intacto continua tendo de ser uma linha ainda em inglês.
     *
     * <p>INVARIANTES DO DOMÍNIO: a camada é a de {@link #camadaDe}. Camada original é a que tem
     * pelo menos {@value #MINIMO_ORIGINAIS_DA_CAMADA} linhas ORIGINAL. Linha de tradução é a
     * {@code TRADUZIVEL_INGLES} ou {@code JA_PORTUGUES} que não é verso de duas línguas
     * ({@code versosBilingues}). A parceira de uma camada original é a camada de tradução com o
     * MAIOR número de linhas originais dela traduzidas no mesmo momento (as duas pontas a até
     * {@link #FOLGA_PAR_DE_CAMADAS_CS}), e esse número tem de chegar a
     * {@value #MINIMO_PARES_DA_CAMADA_PARCEIRA}; empate deixa as duas (a cópia Glow). O verso que
     * fica intacto é {@code TRADUZIVEL_INGLES} na camada original, com uma linha de tradução de
     * camada parceira no mesmo momento. Inglês na camada original SEM essa tradução ao lado
     * continua tradução (empilha, preservando a letra — o lado do prejuízo do Unicorn). Só muda a
     * classe para original, nunca o contrário.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo ilegível, linha com {@code \move}, ou estilo
     * nulo/em branco, deixa a linha fora da regra, como estava. Devolve a posição de cada verso
     * que fica intacto com as camadas parceiras dele — onde a original preservada vale.
     */
    private static Map<Integer, Set<String>> inglesCantadoNaCamadaOriginal(List<EventoLegenda> eventos,
                                                                         List<ClasseLinhaKaraoke> classes,
                                                                         Set<Integer> versosBilingues) {
        Map<String, Integer> originaisPorCamada = new HashMap<>();
        String[] camada = new String[eventos.size()];
        List<Integer> originais = new ArrayList<>();
        for (int i = 0; i < eventos.size(); i++) {
            camada[i] = camadaDe(eventos.get(i));
            if (camada[i] != null && classes.get(i) == ClasseLinhaKaraoke.ORIGINAL_JAPONES) {
                originaisPorCamada.merge(camada[i], 1, Integer::sum);
                originais.add(i);
            }
        }
        List<Integer> traducoes = new ArrayList<>();
        for (int j = 0; j < eventos.size(); j++) {
            ClasseLinhaKaraoke classe = classes.get(j);
            boolean deTraducao = classe == ClasseLinhaKaraoke.TRADUZIVEL_INGLES
                || (classe == ClasseLinhaKaraoke.JA_PORTUGUES && !versosBilingues.contains(j));
            if (deTraducao && camada[j] != null
                && inicioCs(eventos.get(j)) >= 0 && fimCs(eventos.get(j)) >= 0) {
                traducoes.add(j);
            }
        }
        if (originaisPorCamada.isEmpty() || traducoes.isEmpty()) {
            return Map.of();
        }
        traducoes.sort(Comparator.comparingLong((Integer j) -> inicioCs(eventos.get(j))));
        long[] inicios = new long[traducoes.size()];
        for (int k = 0; k < inicios.length; k++) {
            inicios[k] = inicioCs(eventos.get(traducoes.get(k)));
        }
        Map<String, Map<String, Integer>> paresPorCamada = new HashMap<>();
        for (int o : originais) {
            if (originaisPorCamada.get(camada[o]) < MINIMO_ORIGINAIS_DA_CAMADA) {
                continue;
            }
            Set<String> traduzidaEm = new HashSet<>();
            for (int j : irmasNoMesmoMomento(eventos, o, traducoes, inicios)) {
                if (!camada[o].equals(camada[j])) {
                    traduzidaEm.add(camada[j]);
                }
            }
            Map<String, Integer> pares = paresPorCamada.computeIfAbsent(camada[o], c -> new HashMap<>());
            traduzidaEm.forEach(c -> pares.merge(c, 1, Integer::sum));
        }
        Map<String, Set<String>> parceiras = new HashMap<>();
        paresPorCamada.forEach((original, pares) -> {
            int maior = pares.values().stream().mapToInt(Integer::intValue).max().orElse(0);
            if (maior >= MINIMO_PARES_DA_CAMADA_PARCEIRA) {
                Set<String> empatadas = new HashSet<>();
                pares.forEach((c, n) -> {
                    if (n == maior) {
                        empatadas.add(c);
                    }
                });
                parceiras.put(original, Set.copyOf(empatadas));
            }
        });
        Map<Integer, Set<String>> intactas = new HashMap<>();
        for (int i : traducoes) {
            Set<String> daCamada = parceiras.get(camada[i]);
            if (daCamada == null || classes.get(i) != ClasseLinhaKaraoke.TRADUZIVEL_INGLES) {
                continue;
            }
            for (int j : irmasNoMesmoMomento(eventos, i, traducoes, inicios)) {
                if (j != i && daCamada.contains(camada[j])) {
                    intactas.put(i, daCamada);
                    break;
                }
            }
        }
        return intactas;
    }

    /**
     * Linhas de tradução cujas duas pontas ficam a até {@link #FOLGA_PAR_DE_CAMADAS_CS} das da
     * linha na posição {@code i}. {@code traducoes} vem ordenada por início, com os inícios em
     * {@code inicios}. Tempo ilegível na linha {@code i} devolve lista vazia.
     */
    private static List<Integer> irmasNoMesmoMomento(List<EventoLegenda> eventos, int i,
                                                     List<Integer> traducoes, long[] inicios) {
        long ini = inicioCs(eventos.get(i));
        long fim = fimCs(eventos.get(i));
        if (ini < 0 || fim < 0) {
            return List.of();
        }
        List<Integer> irmas = new ArrayList<>();
        for (int k = primeiroAPartirDe(inicios, ini - FOLGA_PAR_DE_CAMADAS_CS);
             k < inicios.length && inicios[k] <= ini + FOLGA_PAR_DE_CAMADAS_CS; k++) {
            int j = traducoes.get(k);
            if (Math.abs(fimCs(eventos.get(j)) - fim) <= FOLGA_PAR_DE_CAMADAS_CS) {
                irmas.add(j);
            }
        }
        return irmas;
    }

    /** Pares (estilo da letra, estilo rotulado de tradução) para o par de estilos contar como camada. */
    static final int MINIMO_PARES_COM_TRADUCAO_ROTULADA = 3;

    /**
     * PROPÓSITO DE NEGÓCIO: a letra CANTADA que está num estilo comum e tem, no mesmo momento, a
     * tradução do fansub num estilo que se DECLARA tradução ({@code Insert Song} ×
     * {@code Insert Song - TL}). Ela é a letra original, em qualquer língua, e fica intacta; a
     * tradução rotulada ao lado encontra o original preservado e vira só português.
     *
     * <h2>O prejuízo que originou, medido em 22/12/2026</h2>
     * Kabaneri, episódio 12: a música de inserção é cantada em ALEMÃO no estilo "Insert Song", e
     * o fansub pôs a tradução inglesa em "Insert Song - TL", no mesmo instante e sem {@code \pos}.
     * O classificador chama o alemão de tradução (não é romaji nem português), e a simulação da
     * 4.1 marcou as 52 linhas como "a traduzir": a tela sairia com o alemão, o português do
     * alemão, o inglês e o português do inglês, com a letra cantada reescrita. As regras irmãs
     * não alcançam o caso: {@link #inglesCantadoNaCamadaOriginal} exige uma camada que já tenha
     * original, e o F8 só olha linha que já saiu original.
     *
     * <p>INVARIANTES DO DOMÍNIO: a candidata é {@code TRADUZIVEL_INGLES} num estilo que NÃO se
     * declara tradução; a irmã é {@code TRADUZIVEL_INGLES} num estilo que SE declara (dono único:
     * {@link PadraoEstiloMusical#nomeDeclaraIngles}), com as duas pontas a até
     * {@link #FOLGA_PAR_DE_CAMADAS_CS}. O par de estilos precisa se repetir pelo menos
     * {@value #MINIMO_PARES_COM_TRADUCAO_ROTULADA} vezes no arquivo: coincidência isolada de
     * instante não vira camada. A letra cantada sozinha, sem a tradução rotulada ao lado, continua
     * como era (empilha, preservando a letra). Só muda a classe para original, nunca o contrário.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: tempo ilegível ou estilo nulo/em branco deixam a linha
     * fora da regra, como estava.
     */
    private static Set<Integer> letraAoLadoDaTraducaoRotulada(List<EventoLegenda> eventos,
                                                              List<ClasseLinhaKaraoke> classes) {
        List<Integer> rotuladas = new ArrayList<>();
        List<Integer> candidatas = new ArrayList<>();
        for (int i = 0; i < eventos.size(); i++) {
            EventoLegenda ev = eventos.get(i);
            if (classes.get(i) != ClasseLinhaKaraoke.TRADUZIVEL_INGLES || ev.estilo() == null
                || ev.estilo().isBlank() || inicioCs(ev) < 0 || fimCs(ev) < 0) {
                continue;
            }
            if (PadraoEstiloMusical.nomeDeclaraIngles(ev.estilo())) {
                rotuladas.add(i);
            } else {
                candidatas.add(i);
            }
        }
        if (rotuladas.isEmpty() || candidatas.isEmpty()) {
            return Set.of();
        }
        rotuladas.sort(Comparator.comparingLong((Integer j) -> inicioCs(eventos.get(j))));
        long[] inicios = new long[rotuladas.size()];
        for (int k = 0; k < inicios.length; k++) {
            inicios[k] = inicioCs(eventos.get(rotuladas.get(k)));
        }
        Map<String, List<Integer>> letrasPorParDeEstilos = new HashMap<>();
        for (int i : candidatas) {
            long ini = inicioCs(eventos.get(i));
            long fim = fimCs(eventos.get(i));
            for (int k = primeiroAPartirDe(inicios, ini - FOLGA_PAR_DE_CAMADAS_CS);
                 k < inicios.length && inicios[k] <= ini + FOLGA_PAR_DE_CAMADAS_CS; k++) {
                int j = rotuladas.get(k);
                if (Math.abs(fimCs(eventos.get(j)) - fim) <= FOLGA_PAR_DE_CAMADAS_CS) {
                    String par = eventos.get(i).estilo().trim().toLowerCase(Locale.ROOT) + "|"
                        + eventos.get(j).estilo().trim().toLowerCase(Locale.ROOT);
                    letrasPorParDeEstilos.computeIfAbsent(par, p -> new ArrayList<>()).add(i);
                    break;
                }
            }
        }
        Set<Integer> intactas = new HashSet<>();
        for (List<Integer> letras : letrasPorParDeEstilos.values()) {
            if (letras.size() >= MINIMO_PARES_COM_TRADUCAO_ROTULADA) {
                intactas.addAll(letras);
            }
        }
        return intactas;
    }

    /** Primeiro índice com valor maior ou igual ao limite, num vetor ordenado (busca binária). */
    private static int primeiroAPartirDe(long[] ordenado, long limite) {
        int lo = 0;
        int hi = ordenado.length;
        while (lo < hi) {
            int meio = (lo + hi) >>> 1;
            if (ordenado[meio] < limite) {
                lo = meio + 1;
            } else {
                hi = meio;
            }
        }
        return lo;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz em que camada da tela a linha está — a do romaji ou a da tradução
     * — para a regra do inglês cantado na camada original.
     *
     * <p>INVARIANTES DO DOMÍNIO: com {@code \pos}, a camada é (estilo, altura do primeiro
     * {@code \pos}), como era antes de 22/12. Sem {@code \pos}, é o estilo mais a posição que a
     * própria linha declara: o alinhamento ({@code \an}, ou o {@code \a} legado convertido para a
     * mesma numeração) e o MarginV do evento quando não é zero (zero = o do estilo). Reconguista,
     * filme IV, 22/12: romaji e tradução no mesmo estilo, a tradução em {@code \an1} — sem o
     * alinhamento na chave, as duas eram a mesma camada. O estilo é comparado sem caixa e sem
     * espaço nas pontas. As duas formas nunca se confundem: a com {@code \pos} termina em
     * "|altura", a sem {@code \pos} em "|sem-pos|...". O MarginV é lido na posição padrão do
     * formato de evento ({@value #CAMPO_MARGEM_VERTICAL}); valor que não é número inteiro de até 6
     * dígitos é ignorado — nunca lança exceção, que derrubaria o plano do arquivo inteiro.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: evento, texto ou estilo nulo, estilo em branco, ou linha
     * com {@code \move} (a posição muda durante a linha), devolvem {@code null} — a linha fica fora
     * da regra.
     */
    private static String camadaDe(EventoLegenda ev) {
        if (ev == null || ev.texto() == null || ev.estilo() == null || ev.estilo().isBlank()) {
            return null;
        }
        String estilo = ev.estilo().trim().toLowerCase(Locale.ROOT);
        java.util.regex.Matcher m = POS_Y.matcher(ev.texto());
        if (m.find()) {
            return estilo + "|" + m.group(1);
        }
        if (MOVE.matcher(ev.texto()).find()) {
            return null;
        }
        java.util.regex.Matcher a = ALINHAMENTO.matcher(ev.texto());
        String alinhamento = !a.find() ? "" : a.group(1) != null ? a.group(1) : alinhamentoLegado(a.group(2));
        String margem = campoDoPrefixo(ev, CAMPO_MARGEM_VERTICAL);
        String margemV = margem != null && margem.matches("-?[0-9]{1,6}") && Integer.parseInt(margem) != 0 ? margem : "";
        return estilo + "|sem-pos|an" + alinhamento + "|mv" + margemV;
    }

    /** O {@code \a} legado do SSA na numeração do {@code \an}; valor fora da tabela fica marcado como legado. */
    private static String alinhamentoLegado(String valor) {
        return switch (valor) {
            case "1", "2", "3" -> valor;
            case "5" -> "7";
            case "6" -> "8";
            case "7" -> "9";
            case "9" -> "4";
            case "10" -> "5";
            case "11" -> "6";
            default -> "a" + valor;
        };
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as posições das linhas ORIGINAL cujo texto é todo inglês (regra de
     * Paulo de 24/09/2026), decididas pelos dicionários numa consulta em LOTE por arquivo.
     *
     * <p>INVARIANTES DO DOMÍNIO: linha que mistura as duas línguas não entra; a pergunta que o dicionário
     * não respondeu fica anotada em {@code semResposta}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem corretor, sem candidata, dicionário inglês fora do ar
     * ou erro na consulta devolvem conjunto vazio — o plano fica como era.
     */
    private static Set<Integer> originaisTodaInglesas(
            List<EventoLegenda> eventos, List<ClasseLinhaKaraoke> classes, Set<Integer> silabas,
            org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda corretor,
            AtomicBoolean semResposta) {
        java.util.Map<Integer, List<String>> candidatas = new java.util.LinkedHashMap<>();
        Set<String> todasAsPalavras = new HashSet<>();
        for (int i = 0; i < eventos.size(); i++) {
            if (classes.get(i) != ClasseLinhaKaraoke.ORIGINAL_JAPONES || silabas.contains(i)) {
                continue;
            }
            String visivel = visivelDe(eventos.get(i));
            if (ClassificadorLetraKaraokeService.temEscritaJaponesa(visivel)) {
                continue;
            }
            // Tokenização do DONO do dicionário (core) — a mesma do achatador, sem cópia.
            List<String> palavras =
                org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda.palavrasDe(visivel);
            if (!palavras.isEmpty()) {
                candidatas.put(i, palavras);
                todasAsPalavras.addAll(palavras);
            }
        }
        if (candidatas.isEmpty()) {
            return Set.of();
        }
        IdiomaDaLetra idioma = consultar(corretor, todasAsPalavras, semResposta);
        Set<Integer> todaInglesa = new HashSet<>();
        candidatas.forEach((posicao, palavras) -> {
            if (idioma.todaInglesa(palavras)) {
                todaInglesa.add(posicao);
            }
        });
        return todaInglesa;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a pergunta ao dicionário ({@link IdiomaDaLetra}), anotando quando ela ficou sem
     * resposta: a classe que sai daí não serve para tirar tradução do cache.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma palavra sem resposta basta para a anotação.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: corretor ausente, erro ou inglês fora do ar não dão veredicto nenhum;
     * não lança.
     */
    private static IdiomaDaLetra consultar(CorretorOrtograficoLegenda corretor, Set<String> palavras,
            AtomicBoolean semResposta) {
        IdiomaDaLetra idioma = IdiomaDaLetra.consultar(corretor, palavras);
        if (!idioma.respondeu(palavras)) {
            semResposta.set(true);
        }
        return idioma;
    }

    /** Estilo de créditos da música (não é camada de letra). */
    private static final java.util.regex.Pattern ESTILO_DE_CREDITOS =
        java.util.regex.Pattern.compile("(?i)(?<!\\p{L})(credits?|cr[eé]ditos?|staff)(?!\\p{L})");

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas TRADUZÍVEIS que já estão em português, reconhecidas pelos
     * dicionários — para não irem ao LLM como se fossem inglês. F91, auditoria de 28/10/2026: num
     * estilo "Eng", 37 letras já traduzidas iam ao modelo e voltavam reescritas ("aos recuerdos" =>
     * "aos lembranças", "um milagre" => "uma bênção"), gravadas no cache como inglês. O classificador
     * só reconhece português por acento ou por duas palavras de uma lista de 26.
     *
     * <p>INVARIANTES DO DOMÍNIO: a letra é toda portuguesa ({@link IdiomaDaLetra#todaPortuguesa}) e tem ao menos
     * UMA palavra que não é silabável em romaji (o pt_BR aceita "ai suru anata ni sou" inteiro). As linhas que a
     * regra F8 acabou de converter não entram. Sem corretor, ou com o inglês fora do ar, nada muda: "nenhuma
     * palavra inglesa" sem o dicionário inglês não prova nada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro na consulta devolve conjunto vazio — o plano fica
     * como era —, e a pergunta sem resposta fica anotada em {@code semResposta}.
     */
    private static Set<Integer> traduziveisJaEmPortugues(
            List<EventoLegenda> eventos, List<ClasseLinhaKaraoke> classes, Set<Integer> convertidasPeloF8,
            org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda corretor,
            AtomicBoolean semResposta) {
        java.util.Map<Integer, List<String>> candidatas = new java.util.LinkedHashMap<>();
        Set<String> todasAsPalavras = new HashSet<>();
        for (int i = 0; i < eventos.size(); i++) {
            if (classes.get(i) != ClasseLinhaKaraoke.TRADUZIVEL_INGLES || convertidasPeloF8.contains(i)) {
                continue;
            }
            List<String> palavras = org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda
                .palavrasDe(visivelDe(eventos.get(i)));
            if (palavras.size() < IdiomaDaLetra.MINIMO_PALAVRAS_PORTUGUESAS
                || IdiomaDaLetra.temGramaticaInglesa(palavras)
                || palavras.stream().allMatch(ClassificadorLetraKaraokeService::ehSilabavelEmRomaji)) {
                continue;
            }
            candidatas.put(i, palavras);
            todasAsPalavras.addAll(palavras);
        }
        if (candidatas.isEmpty()) {
            return Set.of();
        }
        IdiomaDaLetra idioma = consultar(corretor, todasAsPalavras, semResposta);
        candidatas.values().removeIf(palavras -> !idioma.todaPortuguesa(palavras));
        return candidatas.keySet();
    }

    /**
     * {@code início,fim} do prefixo, como TEXTO — a chave da evidência de música por camada romaji
     * simultânea. NÃO usar o prefixo inteiro: ele carrega o ESTILO, e camadas irmãs têm estilos
     * diferentes por definição. Prefixo ilegível devolve vazio (sem irmã, lado que preserva).
     */
    private static String instanteExato(EventoLegenda evento) {
        if (evento == null || evento.prefixo() == null) {
            return "";
        }
        String[] campos = evento.prefixo().split(",");
        return campos.length >= 3 ? campos[1] + "," + campos[2] : "";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: há uma camada original na tela durante TODO este evento? Responde de
     * duas formas, e as duas significam "a letra original já aparece, não empilhe":
     * <ul>
     *   <li><b>mesmo momento</b> — início e fim, cada um dentro de {@link #FOLGA_PAR_DE_CAMADAS_CS}
     *       (o F6 de 24/09/2026);</li>
     *   <li><b>fatia</b> — o evento cabe INTEIRO dentro da janela da camada original, com a mesma
     *       folga em cada ponta. Guilty Crown, OP_S2, 09/10/2026: o fansub partiu "that your eyes
     *       were given to you to acknowledge others," em CINCO eventos curtos (o efeito de pulsar)
     *       dentro de UM romaji de 5,4 s. Pelas pontas nenhuma fatia casava, e as cinco empilhariam
     *       o inglês sobre o português com o romaji já na tela — três camadas, o defeito do F6.</li>
     * </ul>
     *
     * <p>INVARIANTES DO DOMÍNIO: evento que só ENCOSTA na janela (começa antes ou termina depois
     * dela além da folga) continua sem irmã — a original não cobre o evento inteiro, e trocar no
     * lugar apagaria a letra da tela no trecho descoberto. É o lado do prejuízo do Unicorn (22 de
     * 23 linhas sumindo), e por isso é o lado que a dúvida escolhe.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: prefixo ilegível devolve {@code false} — o evento é
     * tratado como sem irmã, o lado que PRESERVA a original (empilha).
     */
    private static boolean temJanelaDoMesmoMomento(List<long[]> janelas, EventoLegenda evento) {
        long ini = inicioCs(evento);
        long fim = fimCs(evento);
        if (ini < 0 || fim < 0) {
            return false;
        }
        for (long[] j : janelas) {
            boolean mesmoMomento = Math.abs(j[0] - ini) <= FOLGA_PAR_DE_CAMADAS_CS
                && Math.abs(j[1] - fim) <= FOLGA_PAR_DE_CAMADAS_CS;
            boolean fatia = ini >= j[0] - FOLGA_PAR_DE_CAMADAS_CS
                && fim <= j[1] + FOLGA_PAR_DE_CAMADAS_CS;
            if (mesmoMomento || fatia) {
                return true;
            }
        }
        return false;
    }

    /** A decisão já tomada para o evento naquela posição do documento. */
    public ClasseLinhaKaraoke classeNaPosicao(int posicao) {
        if (posicao < 0 || posicao >= classePorPosicao.size()) {
            return ClasseLinhaKaraoke.FORA_DE_MUSICA;
        }
        return classePorPosicao.get(posicao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: já existe uma camada com a letra ORIGINAL neste instante?
     *
     * <p>É a pergunta que decide se a tradução precisa empilhar a original com {@code \N}. O
     * prejuízo de errar está medido: nos episódios 13-22 do Unicorn o encerramento tem UMA
     * camada só, e traduzir sem empilhar apagava a letra da tela — 22 de 23 linhas, em 10
     * episódios.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale a janela de qualquer camada original (romaji, verso
     * bilíngue, letra ao lado da tradução rotulada) e, além delas, a do verso cantado em inglês
     * que ficou intacto na camada do romaji — esta SÓ para a camada parceira dele
     * ({@link #inglesCantadoNaCamadaOriginal}). Filme do Macross 7, 22/12/2026: com essa janela
     * valendo para todas as camadas, o verso de outra música cantada no mesmo instante era trocado
     * no lugar, e a letra cantada sumia da tela. O evento tem de ser o do documento ORIGINAL: a
     * camada dele é lida do estilo, do {@code \pos}/{@code \an} e do MarginV.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: evento nulo ou prefixo ilegível devolvem {@code false}
     * — o lado que PRESERVA a original (empilha).
     */
    public boolean temOriginalPreservadaNoInstante(EventoLegenda evento) {
        if (evento == null) {
            return false;
        }
        if (temJanelaDoMesmoMomento(janelasComOriginalPreservada, evento)) {
            return true;
        }
        String camada = camadaDe(evento);
        List<long[]> doParceiro = camada == null ? null : janelasPorCamadaParceira.get(camada);
        return doParceiro != null && temJanelaDoMesmoMomento(doParceiro, evento);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as sílabas/palavras do KFX que pintam ESTA frase por cima, no mesmo
     * lugar da tela.
     *
     * <h2>O prejuízo que originou, medido em 12/10/2026</h2>
     * Na abertura do Unicorn ({@code OPL2}) a frase "Do you feel alone" e as palavras "Do", "you",
     * "feel", "a", "lone" são desenhadas em {@code \pos(960,1050)}. Empilhar
     * {@code inglês\Nportuguês} na frase fazia o português ocupar a altura 1050 e as palavras
     * continuarem lá, escrevendo o inglês EM CIMA do português — visto na TV (Kodi) e no PC
     * (MPC-HC e libass), 336 frases em 21 dos 22 episódios.
     *
     * <p>INVARIANTES DO DOMÍNIO: lista vazia quando a frase não tem pedaços que a reconstroem; a
     * resposta é por POSIÇÃO no documento, como o resto do plano.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: posição desconhecida devolve lista vazia — o lado que não
     * silencia nada.
     */
    public List<Integer> silabasDaFrase(int posicao) {
        return silabasPorFrase.getOrDefault(posicao, List.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se dá para confiar neste plano para dizer que uma letra do cache não serve mais.
     *
     * <p>INVARIANTES DO DOMÍNIO: arquivo em que nenhuma linha precisou do dicionário responde que sim, com ele
     * instalado ou não.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma pergunta sem resposta basta para responder que não.
     */
    public boolean dicionarioRespondeu() {
        return dicionarioRespondeu;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a letra original está na tela, desenhada sílaba a sílaba, no meio desta
     * linha traduzível? Se está, a tradução do fansub vira só português — o caso do encerramento do
     * 86, 12/10/2026 (ver {@link #originalEmSilabas}).
     *
     * <p>INVARIANTES DO DOMÍNIO: resposta por POSIÇÃO, como o resto do plano.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: posição desconhecida devolve {@code false} — o lado que
     * empilha e preserva a letra.
     */
    public boolean temOriginalEmSilabasNaPosicao(int posicao) {
        return comOriginalEmSilabas.contains(posicao);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o verso de duas línguas desta posição, com o que fazer com a linha de baixo.
     * <p>INVARIANTES DO DOMÍNIO: resposta por posição, como o resto do plano.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha que não é verso de duas línguas devolve {@code null}.
     */
    VersosBilingues.Achado versoNaPosicao(int posicao) {
        return versos.get(posicao);
    }

    /** Quantos eventos o plano decidiu — para o resumo por arquivo. */
    public int total() {
        return classePorPosicao.size();
    }

    private static boolean classificavel(EventoLegenda ev) {
        return ev != null && ev.isDialogo() && ev.temTexto();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: acha as linhas que são PEDAÇO de uma frase que também está no
     * arquivo — karaokê pintado sílaba a sílaba com a letra inteira desenhada por cima.
     *
     * <h2>O prejuízo que originou</h2>
     * Ver {@link SinaisDeKaraoke#silabaDeFraseIrma()}: no {@code OPL2} do Unicorn as duas
     * camadas convivem, as duas iam ao LLM, e 78 dos 131 textos distintos traduzidos eram
     * fragmento — {@code cant} virou "Cantar.".
     *
     * <h2>O critério, e as DUAS armadilhas que ele já tropeçou</h2>
     * Os pedaços irmãos, ordenados por instante, têm de CONCATENAR exatamente no texto da frase
     * (normalizado para letra e dígito). {@code Do|you|feel|a|lone} reconstrói
     * {@code doyoufeelalone}; {@code i|to} não reconstrói nada.
     * <ul>
     *   <li><b>Substring não é evidência.</b> A primeira versão só exigia que o fragmento
     *       aparecesse na frase. Medido: trocando o texto pela letra {@code a}, 2.752 dos 2.835
     *       continuavam cobertos — e no 86 Part 2 os 875 "cobertos" eram a letra {@code i}.</li>
     *   <li><b>Cópia de tipografia reconstrói a si mesma.</b> A segunda versão marcou 75,6% do
     *       Zeta, incluindo as frases inteiras de {@code Song JP}, porque a mesma linha desenhada
     *       duas vezes "reconstruía" a frase sozinha. Por isso todo pedaço precisa ter MENOS
     *       palavras que a frase (a cópia da frase inteira tem o MESMO número e é barrada), e
     *       precisa haver pelo menos dois pedaços.</li>
     * </ul>
     *
     * <p><b>Correção de 2026-09-21:</b> o corte era "MENOS de DUAS palavras" e abortava o grupo
     * inteiro ao topar um pedaço de duas palavras — no {@code OPL2} do Unicorn o pedaço
     * {@code "you are"} derrubava os 9 fragmentos de <i>"If you are holding holding onto fear"</i>,
     * que iam ao LLM e viravam lixo ({@code hol}→"Olá", {@code on}→"começando", {@code dnt}→
     * meta-resposta). O corte passou a ser "MENOS palavras que a frase", que barra a cópia da
     * frase inteira (Zeta) e admite o pedaço de duas palavras (Unicorn). A concatenação exata
     * continua sendo a prova.
     *
     * <p>Efeito medido com o critério final: Unicorn 2.562 de 3.280 fragmentos (78,1%), e
     * <b>ZERO</b> no Zeta, no 86 Part 1 e no 86 Part 2 — nenhuma obra saudável é tocada.
     *
     * <p>INVARIANTES DO DOMÍNIO: a comparação é dentro do MESMO estilo. Camadas irmãs têm estilos
     * diferentes por definição, e cruzá-las faria a letra em inglês "reconstruir" o romaji. Cada
     * frase que se reconstrói deixa em {@code silabasPorFrase} QUAIS pedaços são os dela — é o que
     * permite silenciar exatamente esses pedaços quando a frase vira português (12/10/2026).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: prefixo ilegível devolve tempo negativo e o evento fica
     * de fora — o lado que NÃO veta, preservando o viés de traduzir o que não se entendeu.
     */
    private static Set<Integer> posicoesDeSilaba(List<EventoLegenda> eventos,
                                                 Map<Integer, List<Integer>> silabasPorFrase) {
        // Tempo, texto visível e número de palavras são calculados UMA vez por evento. A versão
        // anterior refazia o parse do prefixo e a limpeza de tags a cada PAR de eventos e comparava
        // cada frase com TODOS os candidatos: O(n²) com string no laço. Medido em 24/09/2026: o
        // arquivo do Char's Counterattack tem 55.983 eventos, e a medição ficou 45 min de CPU presa
        // aqui — na produção isso prenderia a fila ÚNICA do pipeline por horas. Agora as irmãs
        // são buscadas por estilo e pela janela de FIM, com busca binária.
        Set<Integer> silabas = new HashSet<>();
        int n = eventos.size();
        String[] visivel = new String[n];
        long[] ini = new long[n];
        long[] fim = new long[n];
        List<Integer> candidatos = new ArrayList<>();
        java.util.Map<String, List<Integer>> porEstiloOrdemDeFim = new java.util.HashMap<>();
        for (int i = 0; i < n; i++) {
            EventoLegenda ev = eventos.get(i);
            if (!classificavel(ev)) {
                continue;
            }
            visivel[i] = visivelDe(ev);
            if (visivel[i].isEmpty()) {
                continue;
            }
            ini[i] = inicioCs(ev);
            fim[i] = fimCs(ev);
            candidatos.add(i);
            porEstiloOrdemDeFim.computeIfAbsent(ev.estilo(), k -> new ArrayList<>()).add(i); // HashMap aceita chave nula: mesma semantica do Objects.equals antigo
        }
        for (List<Integer> doEstilo : porEstiloOrdemDeFim.values()) {
            doEstilo.sort(Comparator.comparingLong((Integer id) -> fim[id]));
        }
        for (int idFrase : candidatos) {
            String textoFrase = visivel[idFrase];
            int palavrasFrase = palavras(textoFrase);
            if (palavrasFrase < 2) {
                continue;
            }
            long iniFrase = ini[idFrase];
            long fimFrase = fim[idFrase];
            if (iniFrase < 0 || fimFrase < 0) {
                continue;
            }
            List<Integer> doEstilo = porEstiloOrdemDeFim.get(eventos.get(idFrase).estilo());
            List<Integer> irmas = new ArrayList<>();
                // A âncora do pareamento é o FIM, não o início. Todo pedaço do fill de karaokê
                // termina JUNTO com a frase (fica aceso até a linha acabar), então casar pelo fim é
                // o que reconhece o pedaço e, ao mesmo tempo, exclui o fill da frase VIZINHA.
                // Medido em 21/09/2026 no OPL2 do Unicorn: em "We didnt see all its meaning" o
                // primeiro pedaço ("We") começa 0,15s ANTES da frase (39.38 < 39.53) — ancorar no
                // INÍCIO o excluía e os 8 fragmentos vazavam (dnt=>"Nao ha contexto", all=>"Eu sou a
                // Audrey"). Mas ancorar no início com folga puxava o ÚLTIMO pedaço da frase anterior
                // e poluía a reconstrução — medido, o leak subiu de 6 para 32. Pelo fim, "We"
                // termina com a frase (44.79 ≈ 44.69, dentro da folga) e é incluído, enquanto
                // "vive" (fim 39.23, o fill da frase anterior) fica a 5s do fim desta e é excluído.
                // A folga de 1s absorve os centésimos de diferença entre o held e o fill.
            int k = primeiroComFimAPartirDe(doEstilo, fim, fimFrase - FOLGA_INSTANTE_CS);
            for (; k < doEstilo.size() && fim[doEstilo.get(k)] <= fimFrase + FOLGA_INSTANTE_CS; k++) {
                int idIrma = doEstilo.get(k);
                if (idIrma != idFrase && ini[idIrma] <= fimFrase) {
                    irmas.add(idIrma);
                }
            }
            if (irmas.size() < 2) {
                continue;
            }
            // Desempate pela posição no documento: é a ordem que a versão O(n²) produzia (ela
            // coletava na ordem do arquivo e o sort é estável).
            irmas.sort(Comparator.comparingLong((Integer id) -> ini[id])
                .thenComparingLong(id -> fim[id])
                .thenComparingInt(id -> id));

            StringBuilder reconstruido = new StringBuilder();
            Set<String> jaVistos = new HashSet<>();
            int pedacos = 0;
            boolean algumEhFrase = false;
            for (int id : irmas) {
                String visivelIrma = visivel[id];
                // O corte é "MENOS palavras que a frase", não "< 2 palavras". O fansub divide a
                // letra em pedaços que às vezes têm duas palavras ("you are" no OPL2 do Unicorn),
                // e o corte antigo abortava o grupo inteiro ao encontrá-los — os 9 pedaços de
                // "If you are holding holding onto fear" ficavam sem veto e iam ao LLM como
                // fragmento (medido 21/09/2026: hol=>"Olá", on=>"começando", dnt=>meta-resposta).
                // O que o corte precisa barrar é a CÓPIA DE TIPOGRAFIA — a frase inteira desenhada
                // duas vezes, que "reconstruía a si mesma" (Zeta Song JP): essa tem o MESMO número
                // de palavras da frase, então >= palavrasFrase continua abortando-a. A prova forte
                // segue sendo a concatenação exata abaixo, não o número de palavras do pedaço.
                if (palavras(visivelIrma) >= palavrasFrase) {
                    algumEhFrase = true;
                    break;
                }
                String chave = ini[id] + "|" + fim[id] + "|" + visivelIrma;
                if (!jaVistos.add(chave)) {
                    continue; // cópia de tipografia: mesmo texto, mesmo instante
                }
                reconstruido.append(visivelIrma);
                pedacos++;
            }
            if (algumEhFrase || pedacos < 2) {
                continue;
            }
            if (normalizar(reconstruido.toString()).equals(normalizar(textoFrase))) {
                silabas.addAll(irmas);
                silabasPorFrase.put(idFrase, List.copyOf(irmas));
            }
        }
        return silabas;
    }

    /** Primeira posição da lista (ordenada por fim) cujo fim é >= {@code limite}. */
    private static int primeiroComFimAPartirDe(List<Integer> ordemDeFim, long[] fim, long limite) {
        int lo = 0;
        int hi = ordemDeFim.size();
        while (lo < hi) {
            int meio = (lo + hi) >>> 1;
            if (fim[ordemDeFim.get(meio)] < limite) {
                lo = meio + 1;
            } else {
                hi = meio;
            }
        }
        return lo;
    }

    private static String visivelDe(EventoLegenda ev) {
        String texto = ev.texto();
        if (texto == null) {
            return "";
        }
        return ClassificadorLetraKaraokeService.extrairTextoVisivel(texto).trim();
    }

    private static int palavras(String texto) {
        if (texto.isBlank()) {
            return 0;
        }
        return texto.trim().split("\\s+").length;
    }

    private static String normalizar(String texto) {
        return texto.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
    }

    /** {@code h:mm:ss.cc} do prefixo em centésimos; -1 quando ilegível. */
    private static long inicioCs(EventoLegenda ev) {
        return centesimos(campoDoPrefixo(ev, 1));
    }

    private static long fimCs(EventoLegenda ev) {
        return centesimos(campoDoPrefixo(ev, 2));
    }

    private static String campoDoPrefixo(EventoLegenda ev, int indice) {
        if (ev == null || ev.prefixo() == null) {
            return null;
        }
        String[] campos = ev.prefixo().split(",", -1);
        return campos.length > indice ? campos[indice].trim() : null;
    }

    private static long centesimos(String tempo) {
        if (tempo == null || tempo.isBlank()) {
            return -1;
        }
        String[] partes = tempo.split(":");
        if (partes.length != 3) {
            return -1;
        }
        try {
            long h = Long.parseLong(partes[0].trim());
            long m = Long.parseLong(partes[1].trim());
            double s = Double.parseDouble(partes[2].trim().replace(',', '.'));
            return h * 360000L + m * 6000L + Math.round(s * 100);
        } catch (NumberFormatException e) {
            return -1;
        }
    }


    /**
     * PROPÓSITO DE NEGÓCIO: o campo {@code Effect} da linha {@code Dialogue:} — o carimbo que o
     * Kara Templater do Aegisub deixa nas linhas que ELE gera.
     *
     * <p>INVARIANTES DO DOMÍNIO: o formato é
     * {@code Layer,Start,End,Style,Name,MarginL,MarginR,MarginV,Effect}, e o campo é o NONO. O
     * {@code split} usa limite negativo porque campo vazio no meio é o caso NORMAL — sem ele o
     * Java descarta os vazios do fim e o índice escorrega.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: prefixo nulo ou com menos de nove campos devolve
     * {@code null}, que {@code SinaisDeKaraoke} lê como "sem evidência".
     */
    static String campoEfeitoDe(EventoLegenda evento) {
        if (evento == null || evento.prefixo() == null) {
            return null;
        }
        String[] campos = evento.prefixo().split(",", -1);
        return campos.length >= 9 ? campos[8].trim() : null;
    }
}

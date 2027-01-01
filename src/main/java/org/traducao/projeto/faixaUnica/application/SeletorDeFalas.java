package org.traducao.projeto.faixaUnica.application;

import org.traducao.projeto.core.texto.dicionarioOrtografia.CorretorOrtograficoLegenda;
import org.traducao.projeto.faixaUnica.domain.FalaNoTempo;
import org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase;
import org.traducao.projeto.faixaUnica.domain.MotivoDescarte;
import org.traducao.projeto.faixaUnica.domain.PapelDaFala;
import org.traducao.projeto.faixaUnica.domain.Selecao;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.JanelaDoEvento;
import org.traducao.projeto.legenda.domain.PadraoEstiloMusical;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * PROPÓSITO DE NEGÓCIO: escolhe, da legenda completa, o que vai para a faixa única: as falas, as placas e a tradução das
 * músicas. Desenhos, sílabas de karaokê e letra original ficam de fora.
 *
 * <p>INVARIANTES DO DOMÍNIO: fala comum entra sempre, em qualquer língua. Da música entra o verso em português, mesmo de
 * uma palavra; verso sem tradução ao lado também entra, e é avisado. Todo texto deixado de fora é contado com o motivo.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: frase sobre a qual o dicionário não respondeu conta como incerta: entra e é avisada.
 */
public class SeletorDeFalas {

    private static final Pattern SILABA_COM_TEMPO = Pattern.compile("\\\\[kK][fo]?0*[1-9]");
    private static final Pattern LETRA_LATINA = Pattern.compile("\\p{IsLatin}");
    private static final int ROMAJI_QUASE_CERTO = 70;
    private static final int SILABAS_DE_UMA_LETRA_DE_MUSICA = 2;
    private static final int LETRAS_DE_UMA_SILABA = 2;
    private static final int PALAVRAS_DE_UM_VERSO = 3;
    private static final int OUTRAS_SILABAS_NA_TELA = 3;
    /** Abaixo disto a palavra costuma existir também em inglês, e não prova que a linha de baixo é tradução. */
    private static final int LETRAS_DE_UMA_TRADUCAO = 4;
    /** Palavra japonesa que o dicionário português também aceita é curta: "sono", "ano", "nai". */
    private static final int LETRAS_ALEM_DO_ROMAJI = 5;

    private final DetectorEfeitoKaraokeService detector;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem conhece os estilos e os efeitos de karaokê.
     * <p>INVARIANTES DO DOMÍNIO: o reconhecimento de estilo musical tem dono, e não é repetido aqui.
     * <p>COMPORTAMENTO EM CASO DE FALHA: detector nulo só falha no primeiro uso.
     */
    public SeletorDeFalas(DetectorEfeitoKaraokeService detector) {
        this.detector = detector;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as frases de música cuja língua precisa ser conhecida antes de escolher.
     * <p>INVARIANTES DO DOMÍNIO: traz a frase inteira e, quando há mais de uma linha, também cada linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda sem música devolve conjunto vazio.
     */
    public Set<String> frases(DocumentoLegenda legenda) {
        Set<String> frases = new LinkedHashSet<>();
        for (Candidata c : candidatas(legenda, new EnumMap<>(MotivoDescarte.class))) {
            if (c.papel == PapelDaFala.MUSICA) {
                frases.addAll(c.linhas);
                frases.add(juntas(c.linhas));
            }
        }
        return frases;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: faz a escolha.
     * <p>INVARIANTES DO DOMÍNIO: a ordem de saída é a da legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda sem nada a mostrar devolve seleção vazia com os descartes contados.
     *
     * @param idiomas a língua de cada frase pedida em {@link #frases}
     */
    public Selecao selecionar(DocumentoLegenda legenda, Map<String, IdiomaDaFrase> idiomas) {
        Map<MotivoDescarte, Integer> descartes = new EnumMap<>(MotivoDescarte.class);
        List<Candidata> candidatas = candidatas(legenda, descartes);
        List<Candidata> ficam = new ArrayList<>();
        List<Candidata> portugues = new ArrayList<>();
        for (Candidata c : candidatas) {
            Candidata limpa = c.papel == PapelDaFala.MUSICA ? semLetraOriginal(c, idiomas) : c;
            if (limpa == null) {
                descartes.merge(motivoDaMusica(c), 1, Integer::sum);
                continue;
            }
            ficam.add(limpa);
            if (limpa.papel == PapelDaFala.MUSICA && limpa.palavras() > 1
                && idioma(limpa, idiomas) == IdiomaDaFrase.PORTUGUES) {
                portugues.add(limpa);
            }
        }
        TempoCoberto coberto = new TempoCoberto(portugues.stream().map(Candidata::janela).toList());
        List<FalaNoTempo> falas = new ArrayList<>();
        Set<String> semTraducao = new LinkedHashSet<>();
        Set<String> incertos = new LinkedHashSet<>();
        Set<String> perdidas = new LinkedHashSet<>();
        for (Candidata c : ficam) {
            String texto = juntas(c.linhas);
            if (c.papel == PapelDaFala.MUSICA) {
                IdiomaDaFrase idioma = idioma(c, idiomas);
                boolean solta = c.palavras() == 1;
                boolean silaba = solta && entreSilabas(c, candidatas);
                boolean verso = solta ? versoDeUmaPalavra(c, idioma, portugues) : idioma != IdiomaDaFrase.INGLES;
                boolean coberta = coberto.aoMenosMetade(c.janela);
                if (silaba || !verso && coberta) {
                    if (silaba && verso && !coberta && entrePalavrasPortuguesas(c, candidatas, idiomas)) {
                        perdidas.add(texto);
                    }
                    descartes.merge(solta ? MotivoDescarte.SILABA : MotivoDescarte.INGLES_REPETIDO, 1, Integer::sum);
                    continue;
                }
                if (idioma == IdiomaDaFrase.INGLES) {
                    semTraducao.add(texto);
                } else if (idioma == IdiomaDaFrase.INCERTO) {
                    incertos.add(texto);
                }
            }
            falas.add(new FalaNoTempo(c.janela.inicioMs(), c.janela.fimMs(), c.papel, c.altura, c.lado, texto));
        }
        return new Selecao(falas, descartes, List.copyOf(semTraducao), List.copyOf(incertos),
            List.copyOf(perdidas));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que há para ler na legenda, antes de olhar a língua das músicas.
     * <p>INVARIANTES DO DOMÍNIO: linha de comentário não é texto da tela e nem é contada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: evento sem tempo legível é descartado como sem tempo de tela.
     */
    private List<Candidata> candidatas(DocumentoLegenda legenda, Map<MotivoDescarte, Integer> descartes) {
        LugarNaTela lugar = new LugarNaTela(legenda.cabecalho());
        int colunaDoEfeito = colunaDoEfeito(legenda.cabecalho());
        List<Candidata> saida = new ArrayList<>();
        for (EventoLegenda e : legenda.eventos()) {
            if (!e.isDialogo() || e.texto() == null) {
                continue;
            }
            TextoDaFala t = TextoDaFala.de(e.texto());
            Optional<JanelaDoEvento> janela = JanelaDoEvento.de(e)
                .map(j -> new JanelaDoEvento(j.inicioMs() / 10 * 10, j.fimMs() / 10 * 10));
            boolean musica = eMusica(e, colunaDoEfeito);
            boolean marcado = LugarNaTela.marcado(t.comandos());
            MotivoDescarte motivo = motivo(t, janela, musica, marcado);
            if (motivo != null) {
                descartes.merge(motivo, 1, Integer::sum);
                continue;
            }
            saida.add(new Candidata(janela.orElseThrow(), musica ? PapelDaFala.MUSICA : marcado ? PapelDaFala.PLACA
                : PapelDaFala.FALA, lugar.altura(e.estilo(), t.comandos()), lugar.lado(e.estilo(), t.comandos()),
                t.linhas(), e.estilo()));
        }
        return saida;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: por que o texto não serve para ler, seja qual for a língua da música.
     * <p>INVARIANTES DO DOMÍNIO: o primeiro motivo encontrado é o que vale.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code null} quando o texto serve.
     */
    private MotivoDescarte motivo(TextoDaFala t, Optional<JanelaDoEvento> janela, boolean musica, boolean marcado) {
        if (!t.temLeitura()) {
            return t.temDesenho() ? MotivoDescarte.DESENHO : MotivoDescarte.SEM_TEXTO;
        }
        if (t.invisivel()) {
            return MotivoDescarte.INVISIVEL;
        }
        if (janela.isEmpty() || janela.get().duracaoMs() == 0) {
            return MotivoDescarte.SEM_DURACAO;
        }
        String texto = t.texto();
        if (musica) {
            return null;
        }
        if (detector.temEscritaJaponesa(texto) && !LETRA_LATINA.matcher(texto.replace("\\N", " ")).find()) {
            return MotivoDescarte.ESCRITA_JAPONESA;
        }
        boolean umaLetra = texto.codePointCount(0, texto.length()) == 1 && Character.isLetter(texto.codePointAt(0));
        return marcado && umaLetra ? MotivoDescarte.LETRA_SOLTA : null;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se o texto é letra de música.
     * <p>INVARIANTES DO DOMÍNIO: vale o nome do estilo, o efeito declarado ou duas sílabas com tempo; uma sílaba só
     * também aparece em placa animada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem nenhum dos sinais, é fala.
     */
    private boolean eMusica(EventoLegenda e, int colunaDoEfeito) {
        String[] campos = e.prefixo().split(",", -1);
        return PadraoEstiloMusical.nomeDeclaraMusica(e.estilo()) || PadraoEstiloMusical.nomeSugereMusica(e.estilo())
            || detector.eEstiloDeRomaji(e.estilo())
            || colunaDoEfeito >= 0 && colunaDoEfeito < campos.length && detector.efeitoDeclaraKaraoke(campos[colunaDoEfeito])
            || SILABA_COM_TEMPO.matcher(e.texto()).results().limit(SILABAS_DE_UMA_LETRA_DE_MUSICA).count()
                == SILABAS_DE_UMA_LETRA_DE_MUSICA;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira do verso as linhas da letra original, e deixa a tradução.
     * <p>INVARIANTES DO DOMÍNIO: linha em português nunca sai; verso em inglês só sai daqui quando a linha de baixo é a
     * tradução dele.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve {@code null} quando não sobra nada além da letra original.
     */
    private Candidata semLetraOriginal(Candidata c, Map<String, IdiomaDaFrase> idiomas) {
        String texto = juntas(c.linhas);
        boolean versoPortugues = idiomas.get(texto) == IdiomaDaFrase.PORTUGUES;
        boolean pontuada = !Character.isLetterOrDigit(texto.codePointBefore(texto.length()));
        if (c.palavras() == 1 && c.letras() <= LETRAS_DE_UMA_SILABA && !(versoPortugues && pontuada)) {
            return null;
        }
        boolean temPortugues = c.linhas.stream().anyMatch(l -> idiomas.get(l) == IdiomaDaFrase.PORTUGUES
            && (TextoDaFala.palavras(l) > 1 || letras(List.of(l)) >= LETRAS_DE_UMA_TRADUCAO));
        List<String> linhas = new ArrayList<>(c.linhas);
        while (!linhas.isEmpty() && (original(c, linhas.getFirst(), idiomas)
            || temPortugues && linhas.size() > 1 && idiomas.get(linhas.getFirst()) == IdiomaDaFrase.INGLES)) {
            linhas.removeFirst();
        }
        while (!versoPortugues && !linhas.isEmpty() && original(c, linhas.getLast(), idiomas)) {
            linhas.removeLast();
        }
        return linhas.isEmpty() ? null : c.comLinhas(linhas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a linha é a letra como se canta em japonês.
     * <p>INVARIANTES DO DOMÍNIO: português ou inglês pelo dicionário não é letra original, a menos que o estilo se chame
     * romaji e a linha também pareça romaji: várias palavras curtas, como "me" e "take", existem nas duas línguas. Pelo
     * mesmo motivo, palavra sozinha numa linha de um verso maior não é salva pelo dicionário. Linha com palavra de ligação
     * portuguesa nunca é original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida a linha não é original, e entra.
     */
    private boolean original(Candidata c, String linha, Map<String, IdiomaDaFrase> idiomas) {
        if (detector.temEscritaJaponesa(linha)) {
            return true;
        }
        if (PalavrasDeLigacao.portuguesa(linha)) {
            return false;
        }
        boolean pareceRomaji = detector.proporcaoRomaji(linha) >= ROMAJI_QUASE_CERTO;
        boolean estiloRomaji = detector.eEstiloDeRomaji(c.estilo);
        boolean restoDeVerso = c.linhas.size() > 1 && TextoDaFala.palavras(linha) == 1;
        boolean conhecida = idiomas.getOrDefault(linha, IdiomaDaFrase.INCERTO) != IdiomaDaFrase.INCERTO
            && !(restoDeVerso && pareceRomaji);
        return conhecida ? pareceRomaji && estiloRomaji : pareceRomaji || estiloRomaji;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa, no relatório, a sílaba solta do verso original inteiro.
     * <p>INVARIANTES DO DOMÍNIO: uma palavra só é sílaba; em japonês, que não separa palavras, só até duas letras.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private MotivoDescarte motivoDaMusica(Candidata c) {
        boolean versoJapones = c.letras() > LETRAS_DE_UMA_SILABA && detector.temEscritaJaponesa(juntas(c.linhas));
        return c.palavras() == 1 && !versoJapones ? MotivoDescarte.SILABA : MotivoDescarte.LETRA_ORIGINAL;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a palavra é um pedaço da letra que aparece sílaba a sílaba, e não um verso de uma palavra.
     * <p>INVARIANTES DO DOMÍNIO: conta só palavras diferentes, do mesmo estilo e na tela ao mesmo tempo; camadas do mesmo
     * texto não contam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: com poucas palavras em volta, a palavra fica.
     */
    private static boolean entreSilabas(Candidata c, List<Candidata> candidatas) {
        String texto = juntas(c.linhas);
        return candidatas.stream()
            .filter(o -> o.papel == PapelDaFala.MUSICA && o.estilo.equals(c.estilo) && o.aoMesmoTempo(c)
                && o.palavras() == 1)
            .map(o -> juntas(o.linhas)).filter(o -> !o.equals(texto)).distinct()
            .limit(OUTRAS_SILABAS_NA_TELA).count() == OUTRAS_SILABAS_NA_TELA;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a palavra solta faz parte de um verso em português desenhado palavra por palavra.
     * <p>INVARIANTES DO DOMÍNIO: sílaba japonesa ou pedaço de palavra inglesa às vezes é igual a uma palavra portuguesa;
     * por isso o resto do que está na tela também tem de ser português, com pelo menos três palavras que não sejam curtas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida devolve {@code false}, e a palavra só aparece na conta do que saiu.
     */
    private boolean entrePalavrasPortuguesas(Candidata c, List<Candidata> candidatas, Map<String, IdiomaDaFrase> idiomas) {
        Map<String, Candidata> naTela = new HashMap<>();
        candidatas.stream().filter(o -> o.papel == PapelDaFala.MUSICA && o.estilo.equals(c.estilo) && o.aoMesmoTempo(c)
            && o.palavras() == 1).forEach(o -> naTela.putIfAbsent(juntas(o.linhas), o));
        List<Candidata> portuguesas = naTela.values().stream().filter(o -> idioma(o, idiomas) == IdiomaDaFrase.PORTUGUES).toList();
        return portuguesas.size() * 2 >= naTela.size()
            && portuguesas.stream().filter(o -> o.letras() > LETRAS_DE_UMA_SILABA).count() >= PALAVRAS_DE_UM_VERSO;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a palavra traduzida é um verso próprio, e não um pedaço do verso que está ao lado.
     * <p>INVARIANTES DO DOMÍNIO: palavra que outro verso em português já diz naquele momento, ou que é curta e também
     * soa japonesa, não é verso próprio.
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra que o dicionário não reconhece devolve {@code false}.
     */
    private boolean versoDeUmaPalavra(Candidata c, IdiomaDaFrase idioma, List<Candidata> portugues) {
        boolean curtaERomaji = c.letras() < LETRAS_ALEM_DO_ROMAJI
            && detector.proporcaoRomaji(juntas(c.linhas)) >= ROMAJI_QUASE_CERTO;
        if (idioma != IdiomaDaFrase.PORTUGUES || curtaERomaji) {
            return false;
        }
        Set<String> palavra = palavrasDe(c);
        return portugues.stream().noneMatch(p -> p.aoMesmoTempo(c) && palavrasDe(p).containsAll(palavra));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as palavras do verso, para saber se um repete o outro.
     * <p>INVARIANTES DO DOMÍNIO: maiúscula e pontuação não diferenciam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: verso sem letras devolve conjunto vazio.
     */
    private static Set<String> palavrasDe(Candidata c) {
        return CorretorOrtograficoLegenda.palavrasDe(juntas(c.linhas)).stream().map(p -> p.toLowerCase(Locale.ROOT))
            .collect(Collectors.toSet());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: quantas letras há nas linhas.
     * <p>INVARIANTES DO DOMÍNIO: sinais e a marca de quebra não contam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem linhas, devolve zero.
     */
    private static long letras(List<String> linhas) {
        return linhas.stream().flatMapToInt(String::codePoints).filter(Character::isLetterOrDigit).count();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a língua do verso que ficou.
     * <p>INVARIANTES DO DOMÍNIO: verso de que sobrou só uma parte é português se alguma linha for, e inglês se todas
     * forem.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem resposta do dicionário, é incerta.
     */
    private static IdiomaDaFrase idioma(Candidata c, Map<String, IdiomaDaFrase> idiomas) {
        IdiomaDaFrase inteira = idiomas.get(juntas(c.linhas));
        if (inteira != null) {
            return inteira;
        }
        List<IdiomaDaFrase> cada = c.linhas.stream().map(l -> idiomas.getOrDefault(l, IdiomaDaFrase.INCERTO)).toList();
        return cada.contains(IdiomaDaFrase.PORTUGUES) ? IdiomaDaFrase.PORTUGUES
            : cada.stream().allMatch(IdiomaDaFrase.INGLES::equals) ? IdiomaDaFrase.INGLES : IdiomaDaFrase.INCERTO;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: em que coluna a legenda guarda o efeito.
     * <p>INVARIANTES DO DOMÍNIO: vale a última linha {@code Format:}, que é a das falas.
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve -1 quando não há essa coluna, como no {@code .srt}.
     */
    private static int colunaDoEfeito(String cabecalho) {
        int onde = cabecalho.lastIndexOf("Format:");
        if (onde < 0) {
            return -1;
        }
        String linha = cabecalho.substring(onde + "Format:".length()).lines().findFirst().orElse("");
        return List.of(linha.strip().split("\\s*,\\s*")).indexOf("Effect");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas num texto só.
     * <p>INVARIANTES DO DOMÍNIO: a separação é a marca de quebra da legenda.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia dá texto vazio.
     */
    private static String juntas(List<String> linhas) {
        return String.join("\\N", linhas);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um texto da legenda a caminho da escolha.
     * <p>INVARIANTES DO DOMÍNIO: tem ao menos uma linha legível e tempo de tela.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida; é criado depois dos descartes.
     */
    private record Candidata(JanelaDoEvento janela, PapelDaFala papel, int altura, int lado, List<String> linhas,
                             String estilo) {

        /**
         * PROPÓSITO DE NEGÓCIO: o mesmo texto com menos linhas.
         * <p>INVARIANTES DO DOMÍNIO: tempo, papel e lugar não mudam.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
         */
        private Candidata comLinhas(List<String> outras) {
            return new Candidata(janela, papel, altura, lado, List.copyOf(outras), estilo);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: quantas palavras o texto tem.
         * <p>INVARIANTES DO DOMÍNIO: conta todas as linhas.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
         */
        private long palavras() {
            return TextoDaFala.palavras(juntas(linhas));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: quantas letras o texto tem, para reconhecer sílaba.
         * <p>INVARIANTES DO DOMÍNIO: conta todas as linhas.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
         */
        private long letras() {
            return SeletorDeFalas.letras(linhas);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: se os dois textos estão juntos na tela em algum momento.
         * <p>INVARIANTES DO DOMÍNIO: um que começa quando o outro acaba não está junto.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
         */
        private boolean aoMesmoTempo(Candidata outra) {
            return janela.inicioMs() < outra.janela.fimMs() && janela.fimMs() > outra.janela.inicioMs();
        }
    }
}

package org.traducao.projeto.traducao.application;

import org.traducao.projeto.legenda.domain.CarimboCabecalhoLegenda;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/**
 * PROPÓSITO DE NEGÓCIO: junta a legenda que está na pasta com a que a tradução acabou de gerar. A base, que é o que
 * o programa gerou na publicação anterior, diz quem mudou cada fala: se a legenda difere da base, alguém mexeu nela;
 * se a gerada difere da base, o cache ou o modelo trouxe texto novo.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Só faz a conta, sem disco nem tela; quem publica decide o que gravar e o que dizer.</li>
 *   <li>Cada parte da linha é de quem a mudou: o texto, o tempo, o estilo, o nome, cada margem, o efeito e o tipo da
 *       linha com a camada. Mudada na legenda, fica a da legenda, mesmo quando a gerada também mudou. O começo e o fim
 *       da fala são uma parte só.</li>
 *   <li>A margem {@code 0000} e a margem {@code 0} são a mesma: o editor de legendas reescreve todas ao salvar.</li>
 *   <li>O texto é comparado como fica gravado: a quebra de linha crua do cache vale a marca {@code \N}.</li>
 *   <li>Quando o número de linhas difere, compara só as que são fala ou comentário e, se ainda diferir, só as falas.
 *       Anotação, seção do editor e linha vazia a mais ou a menos não impedem a mescla.</li>
 *   <li>Onde a legenda em inglês mudou de lugar, a mudança feita na legenda não é levada: cairia em outra fala. O
 *       resultado diz quantas ficaram de fora.</li>
 *   <li>Cada fala publicada guarda o índice que tem no cache, mesmo quando a anotação a mais a tira do lugar.</li>
 *   <li>O carimbo do cabeçalho é sempre o da gerada.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Não lança; legendas com outro número de falas devolvem vazio, porque as falas não têm mais par.
 */
final class MesclaDeTresVias {

    /**
     * Os critérios para achar o par de cada linha, do mais exato para o mais tolerante. O do meio guarda a fala que
     * a pessoa escondeu como comentário quando o editor também mexeu nas linhas vazias.
     */
    private static final List<Predicate<EventoLegenda>> O_QUE_TEM_PAR = List.of(
        evento -> true, evento -> !evento.tipoLinha().isEmpty(), EventoLegenda::isDialogo);

    /** Quantos pedaços tem o começo de uma linha do {@code .ass}, no mínimo, para dar para decidir campo a campo. */
    private static final int CAMPOS_DO_ASS = 9;

    /** O campo do tipo da linha, que vem junto da camada. */
    private static final int TIPO = 0;

    /** O campo do começo da fala; o seguinte é o do fim. */
    private static final int COMECO = 1;

    /** O campo do estilo. */
    private static final int ESTILO = 3;

    /** O primeiro e o último dos três campos de margem. */
    private static final int PRIMEIRA_MARGEM = 5;
    private static final int ULTIMA_MARGEM = 7;

    /**
     * PROPÓSITO DE NEGÓCIO: a classe é só a conta; não há o que guardar entre uma mescla e outra.
     * <p>INVARIANTES DO DOMÍNIO: ninguém a instancia.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica.
     */
    private MesclaDeTresVias() {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma fala cujo texto mudou na legenda e também no que o programa gera agora, para a tela
     * mostrar os dois.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale a da legenda; a gerada é para mostrar. {@code textoDeAntes} é o que os dois lados
     * tinham antes de mudar, e é o que faz a próxima mescla ver o conflito de novo.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; só guarda os três textos.
     */
    record Conflito(EventoLegenda daLegenda, String textoDeAntes, EventoLegenda gerada) {}

    /**
     * PROPÓSITO DE NEGÓCIO: a legenda a publicar e a conta de onde veio cada mudança.
     *
     * <p>INVARIANTES DO DOMÍNIO: os índices são os da gerada. {@code mantidas}: o texto é o da legenda e difere do
     * gerado, inclusive nos conflitos. {@code ajustadas}: o tempo, o estilo ou outro campo é da legenda e difere do
     * gerado, qualquer que seja o texto. {@code naoLevadas}: mudadas na legenda e publicadas como geradas, porque a
     * inglesa mudou de lugar ali. {@code comTextoNovo}: entrou o texto da gerada. {@code soComTempoNovo}: o texto já era
     * o mesmo, e entrou o tempo ou outro campo dela. Nenhuma fala está em duas destas três: {@code mantidas},
     * {@code comTextoNovo} e {@code soComTempoNovo}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não se aplica; só guarda o resultado.
     */
    record Resultado(DocumentoLegenda documento, Set<Integer> mantidas, Set<Integer> ajustadas,
            Set<Integer> naoLevadas, Set<Integer> comTextoNovo, Set<Integer> soComTempoNovo,
            List<Conflito> conflitos, boolean cabecalhoMantido) {

        /**
         * PROPÓSITO DE NEGÓCIO: as falas em que ficou alguma coisa da legenda.
         * <p>INVARIANTES DO DOMÍNIO: cada fala uma vez, mesmo com texto e tempo mudados.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
         */
        Set<Integer> comAlgoDaLegenda() {
            Set<Integer> todas = new LinkedHashSet<>(mantidas);
            todas.addAll(ajustadas);
            return todas;
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma linha vista dos três lados.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code legenda} está na pasta, {@code base} é a da publicação anterior e
     * {@code gerada} é a de agora; o texto é comparado sem a quebra crua, e o resto sem os zeros da margem.
     * {@code textoDeAntes} é o da base, menos na fala que já estava em conflito: nela é o de antes de os dois lados
     * mudarem. Para saber se a inglesa trocou a fala, vale sempre o da base: conflito antigo não é fala trocada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem texto é comparada como nula; não lança.
     */
    private record Trio(EventoLegenda legenda, EventoLegenda base, String textoDeAntes, EventoLegenda gerada) {
        boolean textoMudouNaLegenda() {
            return !mesmoTexto(legenda.texto(), textoDeAntes);
        }

        boolean textoMudouNaGerada() {
            return !mesmoTexto(gerada.texto(), textoDeAntes);
        }

        boolean textoMudouDesdeABase() {
            return !mesmoTexto(gerada, base);
        }

        boolean prefixoMudouNaLegenda() {
            return !mesmoPrefixo(legenda, base);
        }

        boolean tempoMudouNaGerada() {
            return !tempoDe(gerada).equals(tempoDe(base));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: faz a mescla.
     *
     * <p>INVARIANTES DO DOMÍNIO: nenhum dos três documentos é alterado. As linhas que não têm par vêm da legenda
     * quando alguém mexeu nelas desde a base; senão, vêm da gerada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve vazio quando o número de falas não é o mesmo nos três.
     *
     * @param legenda o que está na pasta de saída
     * @param base o que o programa gerou na publicação anterior dessa legenda
     * @param textosDeAntes o {@code textoDeAntes} das falas que ficaram em conflito na publicação anterior, pelo índice
     *     delas na base
     * @param gerada o que o programa gerou agora
     */
    static Optional<Resultado> mesclar(DocumentoLegenda legenda, DocumentoLegenda base,
            Map<Integer, String> textosDeAntes, DocumentoLegenda gerada) {
        for (Predicate<EventoLegenda> temPar : O_QUE_TEM_PAR) {
            List<EventoLegenda> d = legenda.eventos().stream().filter(temPar).toList();
            List<EventoLegenda> b = base.eventos().stream().filter(temPar).toList();
            List<EventoLegenda> n = gerada.eventos().stream().filter(temPar).toList();
            if (saoDosMesmosTipos(d, b) && saoDosMesmosTipos(b, n)) {
                List<Trio> trios = new ArrayList<>(n.size());
                for (int i = 0; i < n.size(); i++) {
                    EventoLegenda daBase = b.get(i);
                    trios.add(new Trio(d.get(i), daBase,
                        textosDeAntes.getOrDefault(daBase.indice(), daBase.texto()), n.get(i)));
                }
                return Optional.of(mesclar(legenda, base, gerada, trios, temPar));
            }
        }
        return Optional.empty();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se as duas listas podem ser pareadas linha a linha.
     *
     * <p>INVARIANTES DO DOMÍNIO: têm o mesmo tamanho, e linha com fala ou comentário só faz par com outra assim. Sem
     * isso, uma anotação a mais e a linha vazia do fim a menos davam o mesmo total com tudo fora do lugar.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean saoDosMesmosTipos(List<EventoLegenda> a, List<EventoLegenda> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i).tipoLinha().isEmpty() != b.get(i).tipoLinha().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide cada linha já pareada e monta a legenda.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma linha entra em cada conta no máximo uma vez.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static Resultado mesclar(DocumentoLegenda legenda, DocumentoLegenda base, DocumentoLegenda gerada,
            List<Trio> trios, Predicate<EventoLegenda> temPar) {
        List<EventoLegenda> linhas = new ArrayList<>(trios.size());
        Set<Integer> mantidas = new LinkedHashSet<>();
        Set<Integer> ajustadas = new LinkedHashSet<>();
        Set<Integer> naoLevadas = new LinkedHashSet<>();
        Set<Integer> comTextoNovo = new LinkedHashSet<>();
        Set<Integer> soComTempoNovo = new LinkedHashSet<>();
        List<Conflito> conflitos = new ArrayList<>();
        for (int i = 0; i < trios.size(); i++) {
            Trio trio = trios.get(i);
            EventoLegenda nova = trio.gerada();
            boolean textoDaLegenda = trio.textoMudouNaLegenda();
            boolean prefixoDaLegenda = trio.prefixoMudouNaLegenda();
            if ((textoDaLegenda || prefixoDaLegenda) && !mesmoTexto(trio.legenda(), nova) && mudouDeLugar(trios, i)) {
                naoLevadas.add(nova.indice());
                comTextoNovo.add(nova.indice());
                linhas.add(nova);
                continue;
            }
            EventoLegenda comPrefixo = juntarCampos(trio);
            EventoLegenda comTexto = textoDaLegenda ? trio.legenda() : nova;
            linhas.add(new EventoLegenda(nova.indice(), comPrefixo.tipoLinha(), comPrefixo.estilo(),
                comPrefixo.prefixo(), comTexto.texto()));
            if (mesmoTexto(trio.legenda(), nova)) {
                if (!mesmoPrefixo(comPrefixo, trio.legenda())) {
                    soComTempoNovo.add(nova.indice());
                }
            } else if (textoDaLegenda) {
                mantidas.add(nova.indice());
                if (trio.textoMudouNaGerada()) {
                    conflitos.add(new Conflito(trio.legenda(), trio.textoDeAntes(), nova));
                }
            } else {
                comTextoNovo.add(nova.indice());
            }
            if (!mesmoPrefixo(comPrefixo, nova)) {
                ajustadas.add(nova.indice());
            }
        }
        // O CARIMBO NÃO ENTRA NA COMPARAÇÃO (auditoria de 28/10/2026). Ele muda a cada execução, e
        // comparado junto fazia o cabeçalho editado no arquivo (1.3 trocando fonte) valer INTEIRO,
        // com o carimbo antigo — "pendentes: 5" para sempre, depois de a 2.3 resolver as cinco.
        // É a classe do "carimbo mentiroso" de 09/09: o artefato tem de declarar o que ESTA
        // execução fez (decisão de 07/08).
        String hn = gerada.cabecalho();
        String hd = CarimboCabecalhoLegenda.remover(legenda.cabecalho());
        boolean cabecalhoMantido = !hd.equals(CarimboCabecalhoLegenda.remover(base.cabecalho()))
            && !hd.equals(CarimboCabecalhoLegenda.remover(hn));
        String cabecalho = cabecalhoMantido ? CarimboCabecalhoLegenda.aplicar(hd, linhasDoCarimbo(hn)) : hn;
        List<EventoLegenda> montada = linhasSemPar(legenda, temPar).equals(linhasSemPar(base, temPar))
            ? encaixar(gerada.eventos(), linhas, temPar) : encaixar(legenda.eventos(), linhas, temPar);
        return new Resultado(
            new DocumentoLegenda(cabecalho, montada, gerada.quebraDeLinha(), gerada.comBom()),
            mantidas, ajustadas, naoLevadas, comTextoNovo, soComTempoNovo, conflitos, cabecalhoMantido);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: decide o que vem antes do texto, campo a campo. Quem só trocou o estilo de uma fala fica com
     * ele e recebe o tempo novo da inglesa, em vez de uma linha fora de sincronia no meio das outras.
     *
     * <p>INVARIANTES DO DOMÍNIO: o começo e o fim vêm do mesmo lado. O tipo e o estilo da linha devolvida são os
     * escritos nela. O campo que só muda no jeito de escrever a margem fica como está na legenda: trocá-lo faria
     * regravar o arquivo e gastar uma cópia sem mudar nada na tela. O texto devolvido é o da gerada.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: com outro número de campos, ou sem campos, como no {@code .srt}, vale o começo
     * da linha inteiro, da legenda se alguém mexeu nele; não lança.
     */
    private static EventoLegenda juntarCampos(Trio trio) {
        EventoLegenda nova = trio.gerada();
        String[] legenda = campos(trio.legenda());
        String[] base = campos(trio.base());
        String[] junto = campos(nova);
        if (junto.length < CAMPOS_DO_ASS || legenda.length != junto.length || base.length != junto.length) {
            return trio.prefixoMudouNaLegenda() ? trio.legenda() : nova;
        }
        boolean tempoDaLegenda = !tempoDe(trio.legenda()).equals(tempoDe(trio.base()));
        EventoLegenda doTipo = nova;
        EventoLegenda doEstilo = nova;
        for (int i = 0; i < junto.length; i++) {
            boolean doTempo = i == COMECO || i == COMECO + 1;
            boolean daLegenda = doTempo ? tempoDaLegenda
                : !mesmoCampo(i, legenda[i], base[i]) || mesmoCampo(i, legenda[i], junto[i]);
            if (daLegenda) {
                junto[i] = legenda[i];
                doTipo = i == TIPO ? trio.legenda() : doTipo;
                doEstilo = i == ESTILO ? trio.legenda() : doEstilo;
            }
        }
        return new EventoLegenda(
            nova.indice(), doTipo.tipoLinha(), doEstilo.estilo(), String.join(",", junto), nova.texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as anotações, as linhas vazias e as do editor, com o lugar de cada uma, para saber se
     * alguém mexeu nelas.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada linha que tem par entra como vazio, só para guardar a posição.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static List<Optional<String>> linhasSemPar(DocumentoLegenda documento, Predicate<EventoLegenda> temPar) {
        return documento.eventos().stream().map(linha -> temPar.test(linha) ? Optional.<String>empty()
            : Optional.of(linha.prefixo() + Objects.toString(linha.texto(), ""))).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: põe as linhas decididas no lugar das que têm par, e deixa as outras onde estavam.
     *
     * <p>INVARIANTES DO DOMÍNIO: a ordem é a de {@code estrutura}.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança; quem chama garante uma linha decidida para cada par.
     */
    private static List<EventoLegenda> encaixar(List<EventoLegenda> estrutura, List<EventoLegenda> decididas,
            Predicate<EventoLegenda> temPar) {
        List<EventoLegenda> montada = new ArrayList<>(estrutura.size());
        int proxima = 0;
        for (EventoLegenda linha : estrutura) {
            montada.add(temPar.test(linha) ? decididas.get(proxima++) : linha);
        }
        return montada;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se, nesta linha, a legenda em inglês de agora traz outra fala, e não a mesma fala com
     * outro tempo ou outra tradução.
     *
     * <p>INVARIANTES DO DOMÍNIO: é preciso que o tempo e o texto gerados tenham mudado juntos, e que pelo menos uma
     * das vizinhas também tenha mudado de texto. Só o tempo mudado é a inglesa sincronizada de novo; só o texto mudado
     * é tradução nova; com as duas vizinhas no lugar, a fala do meio também está.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: na ponta da legenda vale a única vizinha que existe; não lança.
     */
    private static boolean mudouDeLugar(List<Trio> trios, int i) {
        Trio trio = trios.get(i);
        return trio.tempoMudouNaGerada() && trio.textoMudouDesdeABase()
            && (i > 0 && trios.get(i - 1).textoMudouDesdeABase()
                || i + 1 < trios.size() && trios.get(i + 1).textoMudouDesdeABase());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: compara o texto de duas linhas como ele fica gravado.
     * <p>INVARIANTES DO DOMÍNIO: a quebra crua que veio do cache vale a marca que a gravação põe no lugar.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha sem texto só é igual a outra sem texto; não lança.
     */
    private static boolean mesmoTexto(EventoLegenda a, EventoLegenda b) {
        return mesmoTexto(a.texto(), b.texto());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma comparação, para o texto que não está numa linha de legenda.
     * <p>INVARIANTES DO DOMÍNIO: os de {@link #mesmoTexto(EventoLegenda, EventoLegenda)}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nulo só é igual a nulo; não lança.
     */
    private static boolean mesmoTexto(String a, String b) {
        return Objects.equals(EventoLegenda.semQuebraCrua(a), EventoLegenda.semQuebraCrua(b));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: compara tudo o que vem antes do texto: tipo da linha, tempo, estilo e posição.
     * <p>INVARIANTES DO DOMÍNIO: os zeros à esquerda da margem não contam.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static boolean mesmoPrefixo(EventoLegenda a, EventoLegenda b) {
        String[] deA = campos(a);
        String[] deB = campos(b);
        return deA.length == deB.length && IntStream.range(0, deA.length).allMatch(i ->
            deA.length < CAMPOS_DO_ASS ? deA[i].equals(deB[i]) : mesmoCampo(i, deA[i], deB[i]));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: compara o mesmo campo de duas linhas do {@code .ass}.
     * <p>INVARIANTES DO DOMÍNIO: na margem, {@code 0000} e {@code 0} são iguais; nos outros, vale o que está escrito.
     * <p>COMPORTAMENTO EM CASO DE FALHA: margem que não é número é comparada como está; não lança.
     */
    private static boolean mesmoCampo(int campo, String a, String b) {
        return a.equals(b) || campo >= PRIMEIRA_MARGEM && campo <= ULTIMA_MARGEM && semZeros(a).equals(semZeros(b));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: escreve a margem de um jeito só, para comparar.
     * <p>INVARIANTES DO DOMÍNIO: a margem zero fica com um zero.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lança.
     */
    private static String semZeros(String margem) {
        return margem.strip().replaceFirst("^0+(?=\\d)", "");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa o que vem antes do texto em campos.
     * <p>INVARIANTES DO DOMÍNIO: juntá-los com vírgula devolve o que estava escrito.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem vírgula, devolve um campo só; não lança.
     */
    private static String[] campos(EventoLegenda linha) {
        return linha.prefixo().split(",", -1);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o começo e o fim da fala.
     * <p>INVARIANTES DO DOMÍNIO: no {@code .ass} são o segundo e o terceiro campos; no {@code .srt}, a linha inteira.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha com menos campos volta inteira; não lança.
     */
    private static String tempoDe(EventoLegenda evento) {
        String[] campos = campos(evento);
        return campos.length < CAMPOS_DO_ASS ? evento.prefixo() : campos[COMECO] + "," + campos[COMECO + 1];
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as linhas do carimbo {@code ; KRONOS} de um cabeçalho, para o da execução de agora ir ao
     * cabeçalho mantido.
     * <p>INVARIANTES DO DOMÍNIO: sem o fim de linha, na ordem em que estão.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cabeçalho sem carimbo devolve lista vazia.
     */
    private static List<String> linhasDoCarimbo(String cabecalho) {
        return cabecalho.lines()
            .filter(l -> l.startsWith(CarimboCabecalhoLegenda.PREFIXO))
            .map(String::strip)
            .toList();
    }
}

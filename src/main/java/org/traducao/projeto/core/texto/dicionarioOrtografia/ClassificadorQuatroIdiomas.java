package org.traducao.projeto.core.texto.dicionarioOrtografia;

import java.text.Normalizer;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: classifica cada palavra de uma legenda consultando os QUATRO idiomas que
 * aparecem no acervo — português (o alvo), inglês (a origem), alemão (a lore) e japonês (a obra).
 *
 * <h2>A ordem das perguntas é a garantia</h2>
 * Só o português DECIDE. Os outros três rotulam o que já não é português, e isso muda a AÇÃO, não
 * o veredito. A cicatriz que fixou essa ordem foi medida: {@code Resonância} está errada (o certo
 * é <i>ressonância</i>), o pt_BR reprovou, e o de_DE aceitou. Se o alemão pudesse aprovar, um erro
 * real teria passado — e quanto mais dicionários, mais chances disso.
 *
 * <p>Correção factual de 09/10/2026: o de_DE nunca aceitou {@code Resonância}. O adaptador
 * conversava em UTF-8 com um dicionário ISO8859-1 e toda palavra com acento saía partida e
 * "conhecida" — {@link VeredictoPalavra#TERMO_ALEMAO} para a invenção {@code Açãoaria} também.
 * Consertado no {@link HunspellDicionarioAdapter}; a ordem continua certa pelo motivo que ela
 * declara, só o exemplo era artefato.
 *
 * <h2>Um processo por idioma, por LOTE</h2>
 * São no máximo três chamadas ao hunspell para um episódio inteiro, não uma por palavra: o custo é
 * o arranque do processo. Medido: 7.432 formas em 12,6 s. E o japonês nem consulta nada — kana e
 * kanji são faixas Unicode, resolvidas em memória.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Idioma sem dicionário nesta máquina não rotula nada: a palavra fica
 *       {@link VeredictoPalavra#DESCONHECIDA} em vez de virar aprovação silenciosa.</li>
 *   <li>Idioma que tem dicionário e falhou nesta palavra não é idioma ausente: sem saber se era dele,
 *       a palavra fica {@link VeredictoPalavra#NAO_VERIFICADO}. Até 16/12/2026 a consulta que falhava
 *       no meio virava {@link VeredictoPalavra#RESIDUO_INGLES}.</li>
 *   <li>Nenhum dicionário disponível devolve tudo como {@link VeredictoPalavra#NAO_VERIFICADO}.</li>
 *   <li>Não corrige nada: classifica. Quem corrige é {@link CorretorAcentoPorDicionario}, e só o
 *       veredicto de acento autoriza.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * Nunca lança. Entrada vazia devolve mapa vazio.
 */
public final class ClassificadorQuatroIdiomas {

    // \p{IsHan} para o kanji, e NÃO \p{IsCJKUnifiedIdeographs}: aquela é sintaxe .NET, que
    // funciona no PowerShell da medição e explode em Java com PatternSyntaxException. Descoberto
    // portando a mesma regex do script para cá.
    private static final Pattern JAPONES = Pattern.compile(
        "[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}]");

    private final DicionarioOrtograficoPort portugues;
    private final DicionarioOrtograficoPort ingles;
    private final DicionarioOrtograficoPort alemao;
    private final DicionarioOrtograficoPort frances;
    private final DicionarioOrtograficoPort romaji;
    private final DicionarioOrtograficoPort espanhol;

    /** Os dicionários que já responderam: o que falha depois disso falhou, não está ausente. */
    private final Set<DicionarioOrtograficoPort> jaResponderam = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * PROPÓSITO DE NEGÓCIO: recebe um verificador por idioma ocidental; o japonês não precisa de
     * dicionário porque se reconhece pela escrita.
     *
     * <p>INVARIANTES DO DOMÍNIO: qualquer um pode estar indisponível, e o classificador continua
     * funcionando com o que sobrou — declarando o que não pôde julgar. O francês pode ser
     * {@code null} nas chamadas antigas, e nesse caso simplesmente não rotula.
     */
    public ClassificadorQuatroIdiomas(DicionarioOrtograficoPort portugues,
            DicionarioOrtograficoPort ingles, DicionarioOrtograficoPort alemao) {
        this(portugues, ingles, alemao, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: mesma coisa, com o francês — necessário desde que o acervo passou a
     * ter obra traduzida A PARTIR do francês.
     *
     * <h2>O prejuízo que obrigou a existir</h2>
     * No primeiro run do {@code Memories} a partir da faixa francesa, o detector de nome próprio
     * acusou seis palavras e CINCO eram francês comum — {@code Dieu}, {@code Octobre},
     * {@code Juillet}, {@code Maman}, {@code Californie}. Sem dicionário francês elas não são
     * palavra de idioma nenhum, que é exatamente a assinatura de nome inventado da obra.
     */
    public ClassificadorQuatroIdiomas(DicionarioOrtograficoPort portugues,
            DicionarioOrtograficoPort ingles, DicionarioOrtograficoPort alemao,
            DicionarioOrtograficoPort frances) {
        this(portugues, ingles, alemao, frances, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a forma completa, com o dicionário de ROMAJI — japonês escrito em
     * alfabeto latino, que nenhum dos outros reconhece e que aparece em toda legenda de anime.
     *
     * <p>INVARIANTES DO DOMÍNIO: o romaji é consultado por ÚLTIMO e produz
     * {@link VeredictoPalavra#ROMAJI}, que NÃO isenta a palavra da checagem de nome próprio — o
     * dicionário do IPADIC é cheio de sobrenome japonês e trata-lo como "palavra comum" cegaria o
     * detector no caso mais frequente do acervo.
     */
    public ClassificadorQuatroIdiomas(DicionarioOrtograficoPort portugues,
            DicionarioOrtograficoPort ingles, DicionarioOrtograficoPort alemao,
            DicionarioOrtograficoPort frances, DicionarioOrtograficoPort romaji) {
        this(portugues, ingles, alemao, frances, romaji, null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a forma completa, com o ESPANHOL — a língua para a qual o modelo
     * deriva sozinho.
     *
     * <h2>O prejuízo que obrigou a existir, medido em 26/08/2026</h2>
     * A medição do alcance da tela 3.3 sobre 85.503 falas encontrou <b>54 ocorrências</b> de
     * espanhol na tradução — {@code misil}, {@code pasaje}, {@code francotirador},
     * {@code desplegada}, {@code matanza}. Todas caíam em {@link VeredictoPalavra#DESCONHECIDA},
     * no mesmo balde de {@code psycommu} (termo da franquia) e {@code Kitchman} (personagem).
     *
     * <p>O espanhol é DIFERENTE do alemão e do francês: nenhuma obra deste acervo foi traduzida a
     * partir dele. Quando aparece, é deriva do modelo — e a proveniência confirma um único
     * tradutor, {@code aya-expanse-8b}, em todas as obras.
     *
     * <h2>Por que ele vem DEPOIS da checagem de acento, e isso não é detalhe</h2>
     * O espanhol aceita {@code territorio}, {@code capitulo}, {@code servicio} — que em português
     * são a MESMA palavra sem o acento. Se ele fosse consultado antes, {@code territorio} sairia
     * como {@link VeredictoPalavra#TERMO_ESPANHOL} e o corretor pararia de escrever
     * {@code território}. A ordem que protege está congelada em teste.
     *
     * <p>INVARIANTES DO DOMÍNIO: {@code null} é aceito e simplesmente não rotula, como nos outros.
     */
    public ClassificadorQuatroIdiomas(DicionarioOrtograficoPort portugues,
            DicionarioOrtograficoPort ingles, DicionarioOrtograficoPort alemao,
            DicionarioOrtograficoPort frances, DicionarioOrtograficoPort romaji,
            DicionarioOrtograficoPort espanhol) {
        this.portugues = portugues;
        this.ingles = ingles;
        this.alemao = alemao;
        this.frances = frances;
        this.romaji = romaji;
        this.espanhol = espanhol;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o veredicto de cada palavra recebida.
     *
     * <p>INVARIANTES DO DOMÍNIO: uma consulta por idioma para o lote inteiro; a ordem das perguntas
     * é português, depois acento, depois inglês, depois alemão.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra que o português não respondeu vira
     * {@link VeredictoPalavra#NAO_VERIFICADO}; sem o português, são todas.
     */
    public Map<String, VeredictoPalavra> classificar(Collection<String> palavras) {
        Map<String, VeredictoPalavra> fora = new LinkedHashMap<>();
        if (palavras == null || palavras.isEmpty()) {
            return fora;
        }
        Set<String> todas = new LinkedHashSet<>(palavras);

        Set<String> comJapones = separarJapones(todas, fora);
        Set<String> paraConsultar = new LinkedHashSet<>(todas);
        paraConsultar.removeAll(comJapones);

        DicionarioOrtograficoPort.Resposta doPortugues = portugues.consultar(paraConsultar);
        Set<String> comAcento = CorretorAcentoPorDicionario.apenasAcentuacoes(doPortugues.sugestoes()).keySet();
        Set<String> restantes = new LinkedHashSet<>(doPortugues.desconhecidas());
        restantes.removeAll(comAcento);

        // A ORDEM É A REGRA. O francês vem depois do inglês e do alemão porque há palavra que existe
        // em mais de um idioma (o clássico "important", que é inglês e francês), e o rótulo dela não
        // pode mudar. O romaji vem depois deles, e o rótulo NÃO isenta de nada: quem lê este veredicto
        // para decidir sobre nome próprio precisa tratá-lo como candidato, porque o IPADIC reconhece
        // sobrenome japonês (Aoshima, e o .dic abre em aarajima/aatsukawa). O espanhol fecha a fila:
        // ele aceita `territorio`, `capitulo` e `servicio`, que em português são a mesma palavra sem
        // acento — e o acento já foi decidido acima, antes de qualquer um destes.
        Map<VeredictoPalavra, DicionarioOrtograficoPort.Resposta> rotulos = new LinkedHashMap<>();
        consultarParaRotular(rotulos, VeredictoPalavra.RESIDUO_INGLES, ingles, restantes);
        consultarParaRotular(rotulos, VeredictoPalavra.TERMO_ALEMAO, alemao, restantes);
        consultarParaRotular(rotulos, VeredictoPalavra.TERMO_FRANCES, frances, restantes);
        consultarParaRotular(rotulos, VeredictoPalavra.ROMAJI, romaji, restantes);
        consultarParaRotular(rotulos, VeredictoPalavra.TERMO_ESPANHOL, espanhol, restantes);

        for (String p : paraConsultar) {
            if (doPortugues.semResposta().contains(p)) {
                fora.put(p, VeredictoPalavra.NAO_VERIFICADO);
            } else if (comAcento.contains(p)) {
                fora.put(p, VeredictoPalavra.ACENTO_FALTANDO);
            } else {
                fora.put(p, restantes.contains(p) ? rotuloDe(p, rotulos) : VeredictoPalavra.PORTUGUES_OK);
            }
        }
        return fora;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: pergunta a um idioma secundário sobre o que o português recusou, para
     * {@link #rotuloDe} rotular.
     *
     * <p>INVARIANTES DO DOMÍNIO: só entra nos rótulos o idioma que respondeu alguma coisa, agora ou
     * antes. Não rotula sozinho.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: dicionário nulo, ou que nunca respondeu, fica de fora.
     */
    private void consultarParaRotular(Map<VeredictoPalavra, DicionarioOrtograficoPort.Resposta> rotulos,
            VeredictoPalavra rotulo, DicionarioOrtograficoPort dicionario, Set<String> restantes) {
        if (dicionario == null || restantes.isEmpty()) {
            return;
        }
        DicionarioOrtograficoPort.Resposta resposta = dicionario.consultar(restantes);
        if (resposta.semResposta().size() < restantes.size()) {
            jaResponderam.add(dicionario);
        }
        if (jaResponderam.contains(dicionario)) {
            rotulos.put(rotulo, resposta);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: tira do caminho o que se reconhece pela ESCRITA, antes de gastar
     * consulta.
     *
     * <p>INVARIANTES DO DOMÍNIO: kana e kanji não passam por dicionário nenhum — nenhum
     * verificador de lista funciona para japonês, que não separa palavras por espaço.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: nunca lança.
     */
    private Set<String> separarJapones(Set<String> todas, Map<String, VeredictoPalavra> fora) {
        Set<String> japonesas = new LinkedHashSet<>();
        for (String p : todas) {
            if (JAPONES.matcher(p).find()) {
                japonesas.add(p);
                fora.put(p, VeredictoPalavra.JAPONES);
            }
        }
        return japonesas;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: de que idioma é UMA palavra que o português recusou.
     *
     * <p>INVARIANTES DO DOMÍNIO: vale o primeiro idioma da ordem que a conhece.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: idioma que não respondeu sobre ela encerra a procura em
     * {@link VeredictoPalavra#NAO_VERIFICADO}, porque podia ser dele. Nenhum a conhece:
     * {@link VeredictoPalavra#DESCONHECIDA}.
     */
    private static VeredictoPalavra rotuloDe(String palavra,
            Map<VeredictoPalavra, DicionarioOrtograficoPort.Resposta> rotulos) {
        for (var rotulo : rotulos.entrySet()) {
            if (rotulo.getValue().semResposta().contains(palavra)) {
                return VeredictoPalavra.NAO_VERIFICADO;
            }
            if (rotulo.getValue().conhece(palavra)) {
                return rotulo.getKey();
            }
        }
        return VeredictoPalavra.DESCONHECIDA;
    }

    /** Forma sem diacrítico — usada pelos testes para comparar identidade de palavra. */
    static String semAcento(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD)
            .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
    }
}

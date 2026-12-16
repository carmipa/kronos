package org.traducao.projeto.qualidadeTraducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * PROPÓSITO DE NEGÓCIO: prova que o corretor acerta os dois homógrafos que Paulo leu na tela do
 * Gundam ZZ, e — o que importa mais — que ele NÃO estraga o texto que já está certo.
 *
 * <h2>Todo caso aqui saiu do acervo, não da minha cabeça</h2>
 * Os pares EN/PT são falas reais do ZZ S01E01 e das obras onde a medição de 03/09/2026 achou o
 * defeito. Caso inventado prova que o código faz o que eu quis; caso do acervo prova que ele faz
 * o que a legenda precisa.
 *
 * <h2>Comportamento em caso de falha</h2>
 * Reprova apontando a fala. Não há estado entre testes.
 */
@DisplayName("corretor de homografo com o original ingles como prova")
class CorretorHomografoComOriginalTest {

    private final CorretorHomografoComOriginal corretor = new CorretorHomografoComOriginal();

    @Nested
    @DisplayName("acerta o defeito real")
    class AcertaODefeito {

        @Test
        @DisplayName("`tambem e motivo` -- a fala que a lista fechada da 3.3 deixa passar")
        void aFalaQueA33DeixaPassar() {
            // A 3.3 exige que a palavra ANTERIOR esteja numa lista fechada, e `também` não está.
            assertEquals("E o estado de Kamille também é motivo de preocupação.",
                corretor.corrigir("And Kamille's condition is also cause for concern.",
                    "E o estado de Kamille também e motivo de preocupação."));
        }

        @Test
        @DisplayName("a conjuncao que ABRE a fala sobrevive, e so o `e` do meio muda")
        void aberturaSobrevive() {
            // Contar caracteres `é` aqui e armadilha: `também` ja tem um, e a primeira versao
            // deste teste reprovou por isso, apontando para o codigo quando o erro era meu.
            // A pergunta certa e sobre o `e` SOLTO, que e o unico que o corretor toca.
            String saida = corretor.corrigir("And Kamille's condition is also cause for concern.",
                "E o estado de Kamille também e motivo de preocupação.");
            assertEquals('E', saida.charAt(0), "o E de abertura foi acentuado indevidamente");
            assertEquals(0, contarSoltos(saida, "e"), "sobrou um `e` solto sem acento");
            assertEquals(1, contarSoltos(saida, "é"), "devia haver exatamente um `é` solto");
        }

        private long contarSoltos(String texto, String palavra) {
            return java.util.regex.Pattern
                .compile("(?<![\\p{L}\\p{N}])" + palavra + "(?![\\p{L}\\p{N}])")
                .matcher(texto).results().count();
        }

        @Test
        @DisplayName("`voce e candidato` (ZZ ep01, linha 169)")
        void voceECandidato() {
            assertEquals("É verdade que você é candidato a piloto?",
                corretor.corrigir("Is it true you're a candidate to be a pilot?",
                    "É verdade que você e candidato a piloto?"));
        }

        @Test
        @DisplayName("`esta` verbo sem demonstrativo no ingles (ZZ ep01)")
        void estaVerbo() {
            assertEquals("Judau está voando na nossa frente!",
                corretor.corrigir("Judau's flying in front of us!",
                    "Judau esta voando na nossa frente!"));
        }

        @Test
        @DisplayName("preserva a caixa: `Esta` vira `Está`")
        void preservaACaixa() {
            assertEquals("Está tudo bem?",
                corretor.corrigir("Is everything all right?", "Esta tudo bem?"));
        }

        @Test
        @DisplayName("acha o `e` colado na quebra \\N do ASS")
        void coladoNaQuebra() {
            // A quebra ocupa DOIS caracteres e o N e letra: sem FronteiraTermoAss o `e` colado
            // a ela vira sufixo de um "Ne" inexistente e nunca e visto. Medido em 04/08: 11 das
            // 12 formas do dicionario sobreviveram exatamente assim.
            assertEquals("Incrível. A ganancia de energia\\Né mais de cinco vezes!",
                corretor.corrigir("Incredible. The energy gain is more than five times!",
                    "Incrível. A ganancia de energia\\Ne mais de cinco vezes!"));
        }
    }

    @Nested
    @DisplayName("se ABSTEM quando o original nao prova")
    class SeAbstem {

        @Test
        @DisplayName("ha coordenador no ingles: qual `e` e o verbo vira adivinhacao")
        void coordenadorNoIngles() {
            // "The armor is hot and heavy" -> "A armadura e quente e pesada": o primeiro `e` e o
            // verbo e o segundo e a conjuncao, e nada no texto diz qual e qual. Medido: a regra
            // estrita recusa 21 falas das 371, e essas ficam para a rota do LLM.
            String pt = "A armadura e quente e pesada.";
            assertSame(pt, corretor.corrigir("The armor is hot and heavy.", pt));
        }

        @Test
        @DisplayName("o `e` E conjuncao de verdade: nao pode virar verbo")
        void conjuncaoDeVerdade() {
            String pt = "Venha aqui e sente-se.";
            assertSame(pt, corretor.corrigir("Come here and sit down.", pt));
        }

        @Test
        @DisplayName("o `and` colado na quebra \\N do INGLES tambem e coordenador")
        void coordenadorColadoNaQuebraDoIngles() {
            // 14/10/2026, Reconguista I (falas 344 e 1223): "He just hates losing\Nand is quick to
            // act." -> a revisao escreveu "perder\Ne age rapido" e a 2.1 publicou "perder\Né age".
            // O \b de "and" nao existe entre o N da quebra e o "a", entao o ingles parecia nao ter
            // coordenador e todo `e` solto virou verbo.
            String pt = "Ele só odeia perder\\Ne age rápido.";
            assertSame(pt, corretor.corrigir("He just hates losing\\Nand is quick to act.", pt));
            String pt2 = "vamos esmagar os que se aproximarem\\Ne iniciar a operação de distração.";
            assertSame(pt2, corretor.corrigir(
                "let's crush those that approach\\Nand commence the decoy operation.", pt2));
        }

        @Test
        @DisplayName("FRONTEIRA: `is` colado na quebra \\N do ingles continua prova e corrige o `e`")
        void verboColadoNaQuebraDoIngles() {
            assertEquals("Ele\\Né rápido.", corretor.corrigir("He\\Nis fast.", "Ele\\Ne rápido."),
                "o mesmo \\b cegava o verbo: sem enxergar `is`, a correcao certa nao acontecia");
        }

        @Test
        @DisplayName("virgula do ingles tambem faz abster -- e isso CUSTA correcao real")
        void virgulaTambemFazAbster() {
            // "In other words, my job is to collect" tem virgula, entao o corretor se abstem --
            // e aqui a fala PRECISAVA de correcao. E o preco declarado da regra estrita: 21 das
            // 371 falas ficam de fora.
            //
            // Tentei refinar, ignorando clausula introdutoria curta terminada em virgula
            // ("In other words,", "Look,", vocativo). O CASO-CONTROLE derrubou antes de virar
            // codigo: em "He is tall, strong." o refino tratava "He is tall" como introducao,
            // sobrava "strong." sem coordenador, e "Ele é alto e forte." teria virado
            // "Ele é alto é forte.". Corretor que estraga texto certo e pior que corretor
            // nenhum, entao o refino ficou fora e estas 21 vao para a rota que consulta o LLM.
            String pt = "Em outras palavras, meu trabalho e coletar mechas descartados.";
            assertSame(pt, corretor.corrigir(
                "In other words, my job is to collect scrapped mobile suits.", pt));
        }

        @Test
        @DisplayName("o ingles nao tem verbo `to be`: nao ha `e` a acentuar")
        void semVerboSer() {
            String pt = "Judau, saia daí e corra!";
            assertSame(pt, corretor.corrigir("Judau, get out and run!", pt));
        }

        @Test
        @DisplayName("`esta` E demonstrativo, porque o ingles traz `this`")
        void estaDemonstrativo() {
            String pt = "Esta é uma colônia espacial.";
            assertSame(pt, corretor.corrigir("This is a space colony.", pt));
        }

        @Test
        @DisplayName("original ausente NAO autoriza palpite -- falha fechada")
        void semOriginalNaoAdivinha() {
            String pt = "Isso e importante.";
            assertSame(pt, corretor.corrigir(null, pt));
            assertSame(pt, corretor.corrigir("   ", pt));
        }

        @Test
        @DisplayName("texto ja correto volta intacto, e na MESMA instancia")
        void jaCorretoNaoMuda() {
            String pt = "Ele é meu irmão e ela está bem.";
            assertSame(pt, corretor.corrigir("He is my brother and she is fine.", pt));
        }
    }

    @Nested
    @DisplayName("nao invade o que nao e dele")
    class NaoInvade {

        @Test
        @DisplayName("nao toca em tag do ASS")
        void naoTocaEmTag() {
            // O `e` de `\be` dentro de uma tag nao tem fronteira de palavra a esquerda.
            String pt = "{\\be1\\blur2}Isso e verdade.";
            assertEquals("{\\be1\\blur2}Isso é verdade.",
                corretor.corrigir("That's true.", pt));
        }

        @Test
        @DisplayName("nao toca em `e` dentro de palavra")
        void naoTocaDentroDePalavra() {
            assertEquals("Ele é de Side 3.",
                corretor.corrigir("He is from Side 3.", "Ele e de Side 3."));
        }

        @Test
        @DisplayName("nao toca em `esta` dentro de `estava` nem de `estas`")
        void naoTocaEmFlexao() {
            String pt = "Ela estava bem e as estatísticas confirmam.";
            assertSame(pt, corretor.corrigir("She was fine and the statistics confirm.", pt));
        }

        @Test
        @DisplayName("nulo e vazio nao lancam")
        void nuloEVazio() {
            assertEquals(null, corretor.corrigir("It is.", null));
            assertEquals("", corretor.corrigir("It is.", ""));
        }
    }

    /**
     * O {@code e} que liga numerais por extenso é conjunção do NÚMERO. O inglês não coordena
     * número ({@code "Eighty-Six"}, {@code "one hundred twenty"}), então a ausência de
     * {@code and} no original não prova verbo ali. Falas do cache de 28/10/2026.
     */
    @Nested
    @DisplayName("numeral por extenso (28/10/2026)")
    class NumeralPorExtenso {

        @Test
        @DisplayName("`Oitenta e Seis` nao vira `Oitenta é Seis` (86 E01)")
        void oitentaESeis() {
            String pt = "Por que temos que\\Nsuportar esses porcos do Setor Oitenta e Seis?";
            assertSame(pt, corretor.corrigir(
                "We're from the First Sector. Why do we have to put up \\Nwith those pigs from "
                    + "the Eighty-Sixth Sector?!", pt));
        }

        @Test
        @DisplayName("`cento e vinte` e `duas e meia` ficam")
        void centoEVinteEDuasEMeia() {
            assertEquals("Cento e vinte Gardes foram destruídos!",
                corretor.corrigir("One hundred twenty Gardes were destroyed!",
                    "Cento e vinte Gardes foram destruídos!"));
            assertEquals("São duas e meia.", corretor.corrigir("It's two thirty.", "São duas e meia."));
        }

        @Test
        @DisplayName("REPARA o que o cache guardou: `Oitenta é Seis`, `Cem é vinte`")
        void reparaOCache() {
            assertEquals("pela\\NLegion do que permitir que os Oitenta e Seis entrem no Gran Mur.",
                corretor.corrigir("The people of the Republic would \\Nrather be destroyed by the Legion",
                    "pela\\NLegion do que permitir que os Oitenta é Seis entrem no Gran Mur."));
            assertEquals("Cento e vinte Gardes foram destruídos!",
                corretor.corrigir("One hundred twenty Gardes were destroyed!",
                    "Cem é vinte Gardes foram destruídos!"));
        }

        @Test
        @DisplayName("FRONTEIRA: `um` depois do `e` nao veta o verbo (`Ele e um piloto`)")
        void umComoArtigoNaoVeta() {
            assertEquals("Ele é um piloto.", corretor.corrigir("He is a pilot.", "Ele e um piloto."));
        }

        @Test
        @DisplayName("`Cem e vinte` vira `Cento e vinte` (Sidonia S00E02)")
        void cemViraCento() {
            assertEquals("Cento e vinte Gardes foram destruídos!",
                corretor.corrigir("One hundred twenty Gardes were destroyed!",
                    "Cem é vinte Gardes foram destruídos!"));
            String sozinho = "Cem soldados chegaram.";
            assertSame(sozinho, corretor.corrigir("A hundred soldiers are here.", sozinho));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: depois de dezena ou centena, "um" pode ser o número ou o artigo, e só o inglês diz
         * qual. "Vinte é uma boa idade" perdia o verbo a cada execução.
         *
         * <p>INVARIANTES DO DOMÍNIO: com "one", "first" ou o algarismo no inglês, o reparo continua.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a fala que sairia.
         */
        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
            "Twenty is a good age.|Vinte é uma boa idade.|Vinte é uma boa idade.",
            "A hundred is a good number.|Cem é um bom número.|Cem é um bom número.",
            "She is twenty-one years old.|Ela tem vinte é um anos.|Ela tem vinte e um anos.",
            "It is the twenty-first century.|É o século vinte é um.|É o século vinte e um.",
            "There are 101 of them.|São cem é um deles.|São cento e um deles."
        })
        @DisplayName("FRONTEIRA: `Vinte é uma boa idade` fica; `vinte é um anos` e numero e volta a ter o `e`")
        void umDepoisDeDezenaPodeSerArtigo(String original, String traduzido, String esperado) {
            assertEquals(esperado, corretor.corrigir(original, traduzido));
        }

        @Test
        @DisplayName("FRONTEIRA: `três é seis` nao tem estrutura de numeral e o `é` fica")
        void verboEntreNumeraisFica() {
            String pt = "Duas vezes três é seis.";
            assertSame(pt, corretor.corrigir("Two times three is six.", pt));
        }
    }

    /**
     * {@code "Esta será uma missão"} traduz {@code "It'll be a mission"}: o {@code esta} faz as
     * vezes do {@code it}, que não é demonstrativo em inglês. {@code "Está será"} não é português.
     */
    @Nested
    @DisplayName("`esta` sujeito de verbo (28/10/2026)")
    class EstaSujeito {

        @Test
        @DisplayName("`Esta será uma missão` fica (Zeta E25)")
        void estaSeraFica() {
            String pt = "Certo. Esta será uma\\Nmissão perigosa para você.";
            assertSame(pt, corretor.corrigir("R-Right.\\NIt'll be a dangerous mission for you.", pt));
        }

        @Test
        @DisplayName("`Esta é a porta` fica (Guilty Crown 21)")
        void estaEFica() {
            String pt = "Aqui está! Esta é a porta dos fundos de Haruka.";
            assertSame(pt, corretor.corrigir("There it is! Haruka's back door.", pt));
        }

        @Test
        @DisplayName("REPARA `Está é` quando o ingles prova o demonstrativo (ZZ E10, Zeta E17)")
        void reparaEstaEComDemonstrativo() {
            assertEquals("Certo. \"Novo modelo\\Nchegando.\" Esta é a Argama!",
                corretor.corrigir("Right. \"New model coming.\"\\NThis is the Argama!",
                    "Certo. \"Novo modelo\\Nchegando.\" Está é a Argama!"));
            assertEquals("Mirai, deixe-me apresentá-la.\\NEsta é Beltorchika Irma.",
                corretor.corrigir("Mirai, let me introduce you.\\NThis is Beltorchika Irma.",
                    "Mirai, deixe-me apresentá-la.\\NEstá é Beltorchika Irma."));
            assertEquals("aposto\\Nque esta é sua primeira batalha na Lua!",
                corretor.corrigir("Even if you are a Newtype, I bet\\Nthis is your first battle on the Moon!",
                    "aposto\\Nque está é sua primeira batalha na Lua!"));
        }

        @Test
        @DisplayName("FRONTEIRA: `você está é parte` tem sujeito antes e fica (ZZ E11)")
        void estaComSujeitoFica() {
            String pt = "O núcleo de combate que você\\Nestá é parte do novo traje!";
            assertSame(pt, corretor.corrigir("The core fighter you're in is part\\Nof the new suit!", pt));
        }

        @Test
        @DisplayName("FRONTEIRA: `Esta tudo bem?` continua virando `Está`")
        void estaSemVerboContinuaVirando() {
            assertEquals("Está tudo bem?", corretor.corrigir("Is everything all right?", "Esta tudo bem?"));
        }

        @Test
        @DisplayName("`esta noite` fica: `tonight` e demonstrativo sem `this` (karaoke)")
        void estaNoiteFica() {
            String pt = "Não venha até mim só porque está sozinho esta noite...";
            assertSame(pt, corretor.corrigir("Don't come to me just 'cause you're lonely tonight...", pt));
        }

        @Test
        @DisplayName("FRONTEIRA: `Esta tarde` vira `Está tarde` (`It's late`)")
        void estaTardeVira() {
            assertEquals("Está tarde.", corretor.corrigir("It's late.", "Esta tarde."));
        }
    }

    /**
     * O que vem depois decide quando o inglês não decide: fala inglesa da 2.1 pode ser só um
     * PEDAÇO da frase, e o {@code and} mora no evento seguinte. Falas do cache de 28/10/2026, que
     * a regra antiga estragava toda vez que a 2.1 republicava.
     */
    @Nested
    @DisplayName("o que vem depois do `e` nao admite verbo (28/10/2026)")
    class NaoAdmiteVerbo {

        @Test
        @DisplayName("`e manipulando` fica (Unicorn)")
        void gerundio() {
            String pt = "a Vist Foundation está conspirando com o Quartel-General\\Ndo Estado-Maior "
                + "e manipulando as forças militares ao seu bel-prazer.";
            assertSame(pt, corretor.corrigir(
                "We don't like how the Vist Foundation\\Nis conspiring with General Staff HQ", pt));
        }

        @Test
        @DisplayName("`e passaram` fica (Unicorn)")
        void preteritoPlural() {
            String pt = "Mas apenas aqueles que esvaziaram a si mesmos\\Ne passaram pela loucura.";
            assertSame(pt, corretor.corrigir(
                "But the only ones who can become vessels\\Nare those who have emptied themselves", pt));
        }

        @Test
        @DisplayName("`Senhoras e senhores` fica (0083)")
        void binomio() {
            String pt = "Senhoras e senhores! Esta revisão\\Nnaval é uma excelente oportunidade...";
            assertSame(pt, corretor.corrigir("Gentlemen! This naval review\\Nis an excellent opportunity...", pt));
        }

        @Test
        @DisplayName("FRONTEIRA: `Ele e alto` continua virando `é` (adjetivo nao veta)")
        void adjetivoNaoVeta() {
            assertEquals("Ele é alto.", corretor.corrigir("He is tall.", "Ele e alto."));
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o inglês diz quantos verbos "ser/estar" a fala tem. Quando o português já tem todos, o
     * {@code e} que sobra é conjunção, mesmo sem {@code and} no original. As falas são do acervo, já revisadas, e
     * a regra antiga as estragava a cada nova execução da tradução.
     *
     * <p>INVARIANTES DO DOMÍNIO: ao lado do que não pode mudar está o que tem de continuar sendo corrigido.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: mostra a fala esperada e a devolvida.
     */
    @Nested
    @DisplayName("o ingles diz quantos verbos faltam")
    class VerbosQueFaltam {

        /**
         * PROPÓSITO DE NEGÓCIO: fala certa que o português coordenou por conta própria fica como está.
         *
         * <p>INVARIANTES DO DOMÍNIO: nenhuma destas falas inglesas tem coordenador nem demonstrativo que já
         * segurasse a troca pelas regras antigas.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a fala alterada.
         */
        @ParameterizedTest(name = "[{index}] {1}")
        @CsvSource(delimiter = '|', value = {
            "One of my fiancés is over there. \\NThe one who sent me those fancy new sweets.|Um dos meus noivos está ali. O que me mandou aqueles doces novos e sofisticados.",
            "you're one crazy dumb ass.|você é um cara louco e burro.",
            "She {\\i0}is{\\i1} a blonde inside out.|Ela é loira por dentro e por fora.",
            "It would be outright offensive not\\N to take advantage of this situation.|Não aproveitar essa situação\\Nseria uma ofensa e tanto.",
            "She's the first comrade I had \\Nwho was always there for me.|Ela é a primeira companheira que tive\\Ne que sempre esteve ao meu lado.",
            "Because all I had to do was go pluck\\Nher flower with my own hands.|Porque tudo o que eu tinha que fazer era ir lá\\Ne colher sua flor com as minhas próprias mãos.",
            "8.5 million. That's my limit.|Oito milhões e meio. Esse é o meu limite.",
            "The thing's a regular gourmet. Shit!|Essa coisa é um gourmet e tanto. Merda!",
            "Those were banned at the last PTA meeting.|Eles foram proibidos na última reunião de pais e mestres.",
            "I don't want to grow up to be an adult like this!|Eu não quero crescer e me tornar um adulto assim!",
            "This is really something.|Isso é algo e tanto.",
            "But that was quite the scene when he\\Nrammed the enemy with the freighter.|Mas foi uma cena e tanto quando ele jogou o cargueiro contra o inimigo.",
            "I'm telling you that the A.E.U.G. hinges\\Non the Argama plus the Gundam Mk-II...|Estou dizendo a vocês que a AEUG depende da Argama e do Gundam Mk-II...",
            "Why are you raising her into such\\Na narrow-minded person?!|Por que você a está criando para ser uma pessoa tão fechada e preconceituosa?!",
            "Are you trying to wreck this mission?! That was a stupid damned stunt!|Você está tentando estragar esta missão?! Foi uma manobra estúpida e maldita!",
            "But what if the commander's really in here?|Mas e se o comandante estiver mesmo aqui?",
            "The other is a dummy that's linked to the trigger.|O outro é falso e está ligado ao gatilho.",
            "The Apsaras is mine alone!|O Apsalus é meu e só meu!",
            "So what? Is that wrong?|Então, e daí? Isso está errado?"
        })
        void eQueSobraEConjuncao(String original, String traducao) {
            assertSame(traducao, corretor.corrigir(original, traducao));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o {@code e} sem acento que o modelo escreveu no lugar do verbo continua virando
         * {@code é}, inclusive quando a fala já tem outro verbo "ser/estar" traduzido.
         *
         * <p>INVARIANTES DO DOMÍNIO: há no inglês um verbo que o português ainda não tem.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a fala que ficou sem o acento.
         */
        @ParameterizedTest(name = "[{index}] {2}")
        @CsvSource(delimiter = '|', value = {
            "He's the pilot.|Ele e o piloto.|Ele é o piloto.",
            "That's dangerous! Get off that!|Isso e perigoso! Desça dessa!|Isso é perigoso! Desça dessa!",
            "This is no time for jokes!|Este não e o momento para piadas!|Este não é o momento para piadas!",
            "But \"meaningless\" isn't quite\\Nthe right word.|Mas \"insignificante\"\\Nnão e a palavra certa.|Mas \"insignificante\"\\Nnão é a palavra certa.",
            "That's strange! It's the same pattern\\Nas back on Earth.|Isso e estranho! O padrão\\Ne o mesmo que la em Terra.|Isso é estranho! O padrão\\Né o mesmo que la em Terra.",
            "The other is a dummy that's linked to the trigger.|O outro e falso que está ligado ao gatilho.|O outro é falso que está ligado ao gatilho.",
            "That ain't new because it was old.|Isso não e novo porque era velho.|Isso não é novo porque era velho.",
            "The reason is obvious.|A razão e obvia.|A razão é obvia."
        })
        void verboQueFaltaGanhaOAcento(String original, String traducao, String esperada) {
            assertEquals(esperada, corretor.corrigir(original, traducao));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: qualquer forma de "ser/estar" já escrita em português ocupa o lugar do verbo inglês,
         * e o {@code e} da fala fica como conjunção.
         *
         * <p>INVARIANTES DO DOMÍNIO: um verbo no inglês, um no português, e um {@code e} que junta dois adjetivos.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a forma que não foi contada.
         */
        @ParameterizedTest
        @ValueSource(strings = {"é", "são", "sou", "somos", "era", "eram", "éramos", "foi", "foram", "fui", "fomos",
            "será", "serão", "serei", "seremos", "seria", "seriam", "seja", "sejam", "fosse", "fossem", "for", "forem",
            "está", "estão", "estou", "estamos", "estava", "estavam", "estávamos", "esteve", "estive", "estiveram",
            "estará", "estarão", "estaria", "estariam", "esteja", "estejam", "estivesse", "estivessem", "estiver",
            "estiverem", "tá", "tô", "É", "ESTÁ"})
        void verboJaEscritoEmPortuguesConta(String verbo) {
            String fala = "Tudo aqui " + verbo + " novo e bonito.";
            assertSame(fala, corretor.corrigir("It's all brand new here.", fala));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: cada forma de "to be" que o português traduz conjugada entra na conta do inglês, e
         * sobra um verbo para o {@code e}.
         *
         * <p>INVARIANTES DO DOMÍNIO: dois verbos no inglês; em português um está escrito ({@code está}) e o outro
         * saiu sem acento.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta o trecho inglês cujo verbo não foi contado.
         */
        @ParameterizedTest
        @ValueSource(strings = {"he is here", "they are here", "I am here", "he was here", "they were here",
            "he isn't here", "they aren't here", "he wasn't here", "they weren't here", "he ain't here", "he's here",
            "they're here", "I'm here", "they have been here", "he will be here", "we shall be here", "he would be here",
            "he won't be here", "he'll be here", "he'd be here", "he will not be here", "it seems to be here",
            "they appear to be here"})
        void verboDoInglesConta(String trecho) {
            assertEquals("Isso é estranho porque está aqui.",
                corretor.corrigir("That is odd because " + trecho + ".", "Isso e estranho porque está aqui."));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: {@code "to be"} e {@code "being"} viram "ser", "estar" e "sendo", que não ocupam o
         * lugar de nenhum {@code é}: não contam, e a conjunção fica.
         *
         * <p>INVARIANTES DO DOMÍNIO: o português já tem o único verbo conjugado do inglês.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a fala alterada.
         */
        @ParameterizedTest(name = "[{index}] {1}")
        @CsvSource(delimiter = '|', value = {
            "He is here to be trained.|Ele está aqui para crescer e aprender.",
            "He is tired of being alone.|Ele está cansado e sozinho."
        })
        void infinitivoEGerundioDoInglesNaoContam(String original, String traducao) {
            assertSame(traducao, corretor.corrigir(original, traducao));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: só o presente inglês, fora a primeira pessoa, pode ter virado {@code é}.
         *
         * <p>INVARIANTES DO DOMÍNIO: a tradução é a mesma em todas as falas e não tem outro verbo.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a fala inglesa que autorizou ou segurou a troca por engano.
         */
        @ParameterizedTest(name = "[{index}] {0} -> {1}")
        @CsvSource({
            "This is new., é", "These are new., é", "This isn't new., é", "These aren't new., é",
            "It's new., é", "They're new., é",
            "It was new., e", "They were new., e", "I am new., e", "I'm new., e", "It will be new., e"
        })
        void soOPresenteVira(String original, String esperado) {
            assertEquals("Isso " + esperado + " novo.", corretor.corrigir(original, "Isso e novo."));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: quem fala no passado em inglês não é traduzido por {@code é}, que é presente.
         *
         * <p>INVARIANTES DO DOMÍNIO: falta um verbo na conta, mas ele é passado.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a fala alterada.
         */
        @ParameterizedTest(name = "[{index}] {1}")
        @CsvSource(delimiter = '|', value = {
            "But awaiting them there was a\\Npowerful new enemy.|Mas aguardando-os havia um novo e poderoso inimigo.",
            "Then what about that missile of yours\\Nthat you've been parading around?|Então, e aquele seu míssil que\\Nvocê anda exibindo por aí?"
        })
        void verboNoPassadoNaoViraPresente(String original, String traducao) {
            assertSame(traducao, corretor.corrigir(original, traducao));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: a fala em que o verbo falta mesmo, mas o {@code e} não pode ser ele, pelo que está
         * escrito dos dois lados.
         *
         * <p>INVARIANTES DO DOMÍNIO: cada fala é recusada por uma regra de português: dois plurais, {@code não} ou
         * pronome com verbo conjugado, gerúndio com pronome, {@code é} vizinho e número interrompido no meio.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a fala alterada.
         */
        @ParameterizedTest(name = "[{index}] {1}")
        @CsvSource(delimiter = '|', value = {
            "I'm so happy you're back safe!|Estou tão feliz que vocês voltaram sãos e salvos!",
            "But Adventurers are constantly fightin'\\Nby the skins o' their teeth.|Mas os aventureiros lutam\\Nconstantemente com unhas e dentes.",
            "Most monsters are too scared of the Black \\NDragon's scales to come any closer.|A maioria dos monstros tem medo das escamas\\Ndo Dragão Negro e não se aproxima mais.",
            "Stop beating around the bush.\\NWhat is it that you want?|Pare de enrolar e me\\Ndiga o que você quer.",
            "They're taking colonies that were damaged\\Nin the war over from Side 1 to Side 3.|Eles tomam colônias danificadas durante a\\Nguerra e transferindo-as do Lado 1 para o Lado 3.",
            "It's a message from the Gwadan!\\N\"Requesting backup\" ...that's all.|Recebemos uma mensagem do Gwadan!\\N\"Pedindo reforços\" ...e é só isso.",
            "He is the hero he's always been.|Ele é e sempre será um herói.",
            "It's because there's someone\\Nwho knows you that you're able to live life!|Há alguém que te conhece e é por\\Nisso que você pode viver a vida!",
            "Maybe we can find a lead that'll point us to\\Nwherever Ais is on Level Twenty fo-|Talvez possamos encontrar uma pista que\\Nnos leve ao paradeiro de Ais no Nível Vinte e qua..."
        })
        void oQueEstaAoLadoNaoAdmiteOVerbo(String original, String traducao) {
            assertSame(traducao, corretor.corrigir(original, traducao));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: o par de cada fala do teste anterior, com as mesmas palavras por perto, em que o
         * {@code e} é o verbo e tem de ganhar o acento.
         *
         * <p>INVARIANTES DO DOMÍNIO: palavra terminada em "s" que não é plural, infinitivo depois de {@code não} ou
         * do pronome, infinitivo com pronome, e dezena que não foi interrompida não seguram a correção.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a fala que ficou sem o acento.
         */
        @ParameterizedTest(name = "[{index}] {2}")
        @CsvSource(delimiter = '|', value = {
            "Less is more.|Menos e mais.|Menos é mais.",
            "English is simple.|Inglês e simples.|Inglês é simples.",
            "The problem is the monsters.|O problema e os monstros.|O problema é os monstros.",
            "The secret is not getting close.|O segredo e não se aproximar.|O segredo é não se aproximar.",
            "What he wants is to kill me.|O que ele quer e me matar.|O que ele quer é me matar.",
            "The plan is to infiltrate.|O plano e infiltrar-se.|O plano é infiltrar-se.",
            "The gas is the rebels'.|O gás e dos rebeldes.|O gás é dos rebeldes.",
            "What we have is problems.|O que temos e problemas.|O que temos é problemas.",
            "Level Twenty is Bell's.|O Nível Vinte e do Bell.|O Nível Vinte é do Bell.",
            "Level Twenty is the... last one.|O Nível Vinte e o... último.|O Nível Vinte é o... último.",
            "Level Twenty is do-or-die...|O Nível Vinte e tudo...|O Nível Vinte é tudo..."
        })
        void oParecidoQueEVerboContinuaCorrigido(String original, String traducao, String esperada) {
            assertEquals(esperada, corretor.corrigir(original, traducao));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: {@code esta} que já é pronome na tradução fica, mesmo sem {@code this} no inglês.
         *
         * <p>INVARIANTES DO DOMÍNIO: a fala já tem todos os verbos do original.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a fala alterada.
         */
        @ParameterizedTest(name = "[{index}] {1}")
        @CsvSource(delimiter = '|', value = {
            "but I guess it's not our homeland after all.|mas acho que, afinal, esta não é a nossa pátria.",
            "She should be at the\\NGate of Zedan by now.|Ela já deveria estar no Gate of Zedan a esta altura.",
            "...was at fault for staging\\Na demonstration here.|\"Ele foi o responsável por\\Norganizar esta demonstração aqui.\""
        })
        void estaQueEPronomeFica(String original, String traducao) {
            assertSame(traducao, corretor.corrigir(original, traducao));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: {@code esta} no lugar do verbo continua virando {@code está}. Antes de gerúndio é
         * sempre verbo, mesmo quando a conta diz que não falta nenhum.
         *
         * <p>INVARIANTES DO DOMÍNIO: nas três últimas falas o português já tem tantos verbos quanto o inglês.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a fala que ficou sem o acento.
         */
        @ParameterizedTest(name = "[{index}] {2}")
        @CsvSource(delimiter = '|', value = {
            "How's Kamille doing?|Como esta Kamille?|Como está Kamille?",
            "Here's your disk back.|Aqui esta o seu disco de volta.|Aqui está o seu disco de volta.",
            "Why are you being so careless?!|Por que você esta sendo tão descuidado?|Por que você está sendo tão descuidado?",
            "I'm not the one piloting the ZZ!|Eu não sou quem esta pilotando o ZZ!|Eu não sou quem está pilotando o ZZ!",
            "You're still being easy on yourself,\\Nas a victim who lost his parents, right?|Você ainda esta sendo gentil consigo mesmo,\\Ncomo uma vitima que perdeu seus pais, não é?|Você ainda está sendo gentil consigo mesmo,\\Ncomo uma vitima que perdeu seus pais, não é?",
            "Just because you're on a new model...!|Porque voce acha que e melhor do que os outros apenas porque esta pilotando um novo modelo?!|Porque voce acha que é melhor do que os outros apenas porque está pilotando um novo modelo?!"
        })
        void estaQueEVerboGanhaOAcento(String original, String traducao, String esperada) {
            assertEquals(esperada, corretor.corrigir(original, traducao));
        }

        /**
         * PROPÓSITO DE NEGÓCIO: conserta o número que uma versão antiga deste corretor estragou e deixou gravado no
         * cache: "Cem é vinte" volta a ser "Cento e vinte".
         *
         * <p>INVARIANTES DO DOMÍNIO: o {@code e} devolvido ao número não volta a virar verbo na mesma passada nem
         * na seguinte.
         *
         * <p>COMPORTAMENTO EM CASO DE FALHA: aponta a fala devolvida.
         */
        @Test
        @DisplayName("`Cem é vinte` gravado no cache volta a `Cento e vinte`, e a segunda passada nao mexe")
        void numeroEstragadoNoCacheEConsertado() {
            String original = "One hundred twenty Gardes were destroyed!";
            String esperada = "Cento e vinte Gardes foram destruídos!";
            assertEquals(esperada, corretor.corrigir(original, "Cem é vinte Gardes foram destruídos!"));
            assertSame(esperada, corretor.corrigir(original, esperada));
        }
    }
}

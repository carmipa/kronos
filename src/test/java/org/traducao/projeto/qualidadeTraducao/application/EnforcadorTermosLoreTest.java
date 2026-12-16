package org.traducao.projeto.qualidadeTraducao.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: fixa o contrato do {@link EnforcadorTermosLore} — restaurar a
 * grafia canônica de termos de lore SEM nunca deixar a linha pior.
 *
 * <p>INVARIANTES DO DOMÍNIO: só restaura quando o original contém o termo canônico;
 * não altera traduções legítimas; mapa vazio é no-op.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer desvio de guarda ou de fronteira reprova.
 */
class EnforcadorTermosLoreTest {

    private final EnforcadorTermosLore enforcador = new EnforcadorTermosLore();

    /**
     * PROPÓSITO DE NEGÓCIO: o reforço numa obra que não declara nomes, para os casos que não dependem deles.
     * <p>INVARIANTES DO DOMÍNIO: passa pelo reforço de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro do reforço propaga.
     */
    private String reforcar(String original, String traduzido, Map<String, String> correcoes) {
        return enforcador.reforcar(original, traduzido, correcoes, Set.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o reforço, com a contagem, numa obra que não declara nomes, para os casos que não dependem deles.
     * <p>INVARIANTES DO DOMÍNIO: passa pelo reforço de produção.
     * <p>COMPORTAMENTO EM CASO DE FALHA: erro do reforço propaga.
     */
    private EnforcadorTermosLore.Reforco reforcarContando(
        String original, String traduzido, Map<String, String> correcoes) {
        return enforcador.reforcarContando(original, traduzido, correcoes, Set.of());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o teto de ocorrências protege o HOMÓGRAFO COMUM MINÚSCULO, e só ele.
     * Aplicá-lo também às capitalizadas produzia falas MEIO corrigidas — o pior desfecho, porque
     * a auditoria seguinte da revisão de lore aprova a linha (basta UMA ocorrência canônica para o
     * detector parar de acusar) e o defeito é gravado no {@code .ass} e logado em verde.
     *
     * <p>Caso medido com o mapa real de ZZ ({@code "Eixo"→"Axis"}).
     */
    @Test
    @DisplayName("duas formas-ruim CAPITALIZADAS são ambas restauradas, mesmo com o canônico 1x no EN")
    void capitalizadasNaoSaoLimitadasPeloTeto() {
        assertEquals("Precisamos deter o Axis antes que o Axis caia!",
            reforcar("We must stop Axis before it falls!",
                "Precisamos deter o Eixo antes que o Eixo caia!", Map.of("Eixo", "Axis")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prende o furo que a revisão externa achou no teto por caixa. Em
     * português TODA frase começa com maiúscula, então a caixa na abertura de período é
     * obrigatória e não distingue o nome próprio da palavra comum. Tratá-la como evidência fazia
     * o teto vazar exatamente onde ele existe para segurar.
     */
    @Test
    @DisplayName("maiúscula de INÍCIO DE FRASE não é evidência: o teto continua valendo")
    void maiusculaDeAberturaDePeriodoNaoEscapaDoTeto() {
        // O inglês traz "Void" UMA vez; as duas ocorrências em PT abrem período.
        assertEquals("Void é perigoso. Vazio deve ser destruído.",
            reforcar("We must destroy the Void.",
                "Vazio é perigoso. Vazio deve ser destruído.", Map.of("Vazio", "Void")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a distinção tem de ser POSICIONAL, não de caixa. Maiúscula no MEIO
     * da frase foi escolha de quem escreveu — é prova de nome próprio — e continua isenta do
     * teto, que é o que conserta a fala meio corrigida do caso Axis.
     */
    @Test
    @DisplayName("maiúscula no MEIO da frase segue sendo prova: as duas são restauradas")
    void maiusculaNoMeioDaFraseSegueIsentaDoTeto() {
        assertEquals("Precisamos deter o Axis antes que o Axis caia!",
            reforcar("We must stop Axis before it falls!",
                "Precisamos deter o Eixo antes que o Eixo caia!", Map.of("Eixo", "Axis")));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a contrapartida — a proteção do homógrafo minúsculo NÃO pode
     * afrouxar junto. São os dois casos que motivaram o teto.
     */
    @Test
    @DisplayName("o homógrafo comum MINÚSCULO continua protegido pelo teto")
    void minusculaSegueProtegidaPeloTeto() {
        assertEquals("O Void deixou tudo vazio.",
            reforcar("The Void left everything void.",
                "O Vazio deixou tudo vazio.", Map.of("Vazio", "Void")));
        assertEquals("Quattro, há quatro inimigos.",
            reforcar("Quattro, there are four enemies.",
                "Quatro, há quatro inimigos.", Map.of("Quatro", "Quattro")));
    }

    private static final Map<String, String> MAPA_86 = Map.of(
        "Legião", "Legion",
        "Handler Um", "Handler One",
        "Processador", "Processor",
        "Coveiro", "Undertaker",
        "Cavaleiro da Morte", "Undertaker");

    @Test
    @DisplayName("restaurar termo partido pela quebra mantem a quebra (log de 17/09: a fala saiu numa linha so)")
    void restauracaoPreservaQuebraDentroDoTermo() {
        String r = reforcar("Deploy the Mobile\\NSuit.", "Lance o traje\\Nmóvel.",
            Map.of("traje móvel", "Mobile Suit"));
        assertEquals("Lance o Mobile\\NSuit.", r);
        // controle: sem quebra, a restauracao de sempre
        assertEquals("Lance o Mobile Suit.",
            reforcar("Deploy the Mobile Suit.", "Lance o traje móvel.", Map.of("traje móvel", "Mobile Suit")));
    }

    @Test
    @DisplayName("traduzir termo obrigatorio partido pela quebra mantem a quebra")
    void traducaoObrigatoriaPreservaQuebraDentroDoTermo() {
        assertEquals("Século\\NUniversal 0096.", enforcador.traduzirObrigatorios(
            "Universal\\NCentury 0096.", "Universal\\NCentury 0096.", Map.of("Universal Century", "Século Universal")));
        assertEquals("Século Universal 0096.", enforcador.traduzirObrigatorios(
            "Universal Century 0096.", "Universal Century 0096.", Map.of("Universal Century", "Século Universal")));
    }

    private static final Map<String, String> MASMORRA = Map.of("Dungeon", "Masmorra");

    /**
     * PROPÓSITO DE NEGÓCIO: o comentário que o fansub deixou entre chaves não aparece na tela, e trocar o termo
     * nele fazia a conferência seguinte desfazer a fala inteira: o termo visível voltava para o inglês.
     * <p>INVARIANTES DO DOMÍNIO: a fala é traduzida e o comentário fica como veio, em qualquer lugar da linha.
     * <p>COMPORTAMENTO EM CASO DE FALHA: comentário mudado, ou fala que ficou em inglês, reprova.
     */
    @Test
    @DisplayName("termo obrigatório: a fala é traduzida e o comentário entre chaves fica como veio")
    void traducaoObrigatoriaNaoEntraNoComentario() {
        assertEquals("Rumo à Masmorra?{Heading to the Dungeon?}", enforcador.traduzirObrigatorios(
            "Off to the Dungeon?{Heading to the Dungeon?}", "Rumo à Dungeon?{Heading to the Dungeon?}", MASMORRA));
        assertEquals("Rumo à Masmorra?{Heading to the Dungeon?}", enforcador.traduzirObrigatorios(
            "Off to the Dungeon?{Heading to the Dungeon?}", "Rumo à Masmorra?{Heading to the Dungeon?}", MASMORRA));
        assertEquals("{Dungeon}A Masmorra {the Dungeon}e a\\NMasmorra.", enforcador.traduzirObrigatorios(
            "The Dungeon and the Dungeon.", "{Dungeon}A Dungeon {the Dungeon}e a\\NDungeon.", MASMORRA));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala sem comentário, a que tem marcação de posição ou de itálico e a que tem uma
     * chave solta continuam traduzidas como antes.
     * <p>INVARIANTES DO DOMÍNIO: chave sem par aparece na tela, e por isso é fala.
     * <p>COMPORTAMENTO EM CASO DE FALHA: termo que deixou de ser traduzido, ou marcação mudada, reprova.
     */
    @Test
    @DisplayName("termo obrigatório: marcação ao redor do termo não impede a tradução")
    void traducaoObrigatoriaSegueAoRedorDaMarcacao() {
        assertEquals("Rumo à Masmorra?",
            enforcador.traduzirObrigatorios("Off to the Dungeon?", "Rumo à Dungeon?", MASMORRA));
        assertEquals("{\\an8}Rumo à {\\i1}Masmorra{\\i0}?", enforcador.traduzirObrigatorios(
            "{\\an8}Off to the {\\i1}Dungeon{\\i0}?", "{\\an8}Rumo à {\\i1}Dungeon{\\i0}?", MASMORRA));
        assertEquals("Rumo à {Masmorra?",
            enforcador.traduzirObrigatorios("Off to the {Dungeon?", "Rumo à {Dungeon?", MASMORRA));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o termo que só aparece no comentário não foi dito, e por isso não autoriza trocar
     * palavra nenhuma da fala.
     * <p>INVARIANTES DO DOMÍNIO: vale para os dois sentidos da troca; na fala que tem o termo, a palavra do
     * comentário traduzido também não é contada nem trocada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: "vazio" trocado pelo nome do poder reprova.
     */
    @Test
    @DisplayName("termo só no comentário não troca palavra da fala")
    void termoSoNoComentarioNaoTrocaAFala() {
        assertEquals("Está tudo vazio.", reforcar(
            "Everything is empty.{not the Void}", "Está tudo vazio.", Map.of("Vazio", "Void")));
        assertEquals("Fique na Dungeon Street.", enforcador.traduzirObrigatorios(
            "Stay here.{Dungeon}", "Fique na Dungeon Street.", MASMORRA));
        EnforcadorTermosLore.Reforco comComentario = reforcarContando(
            "It is the Void!{the Void}", "É o Vazio!{o Vazio}", Map.of("Vazio", "Void"));
        assertEquals("É o Void!{o Vazio}", comComentario.texto());
        assertEquals(Map.of("Void", 1), comComentario.restauracoesPorTermo());
    }

    private static final Map<String, String> ZETA =
        org.traducao.projeto.lore.LoreDeTeste.terminologia("gundam_zeta");

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que já está certa não é estragada pela palavra comum igual ao nome mal
     * traduzido. "Fa, abra fogo!" virava "Fa, abra Fa!", porque o nome escrito certo não era descontado.
     * <p>INVARIANTES DO DOMÍNIO: com o termo certo tantas vezes quantas o inglês o diz, nada é trocado; a fala
     * errada é corrigida uma vez, e a segunda passada devolve o mesmo texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: palavra comum trocada pelo nome reprova.
     */
    @Test
    @DisplayName("o termo que já está certo desconta do teto: a palavra comum fica, também na segunda passada")
    void termoJaCertoDescontaDoTeto() {
        String[][] falas = {
            {"Fa, open fire!", "Fa, abra fogo!", "Fa, abra fogo!"},
            {"Fa, open fire!", "Fogo, abra fogo!", "Fa, abra fogo!"},
            {"Quattro, there are four enemies.", "Quattro, há quatro inimigos.", "Quattro, há quatro inimigos."},
            {"Quattro! Quattro!", "Quattro! quatro!", "Quattro! Quattro!"}};
        for (String[] fala : falas) {
            String umaVez = reforcar(fala[0], fala[1], ZETA);
            assertEquals(fala[2], umaVez);
            assertEquals(umaVez, reforcar(fala[0], umaVez, ZETA), "segunda passada");
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a mesma garantia para todos os pares de termo de todas as obras do catálogo.
     * <p>INVARIANTES DO DOMÍNIO: em cada par, a fala com o termo certo e a palavra comum ao lado não muda; a que só
     * tem a forma errada passa a ter o termo certo, e a segunda passada com a terminologia inteira da obra não
     * muda mais nada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista os primeiros pares que mudam; catálogo vazio também reprova.
     */
    @Test
    @DisplayName("todos os pares do catálogo: reforçar duas vezes dá o mesmo texto")
    void reforcarDuasVezesDaOMesmoTexto() {
        java.util.List<String> errados = new java.util.ArrayList<>();
        int pares = 0;
        for (var obra : new org.traducao.projeto.lore.infrastructure.CatalogoLoreSqlite().obras()) {
            Map<String, String> daObra = obra.correcoesTerminologia();
            for (var par : daObra.entrySet()) {
                pares++;
                String ingles = "Look, " + par.getValue() + " is here.";
                String certa = "Olhe, " + par.getValue() + " e " + par.getKey().toLowerCase(java.util.Locale.ROOT) + ".";
                String mantida = reforcar(ingles, certa, Map.of(par.getKey(), par.getValue()));
                if (!mantida.equals(certa)) {
                    errados.add(obra.getId() + ": " + certa + " -> " + mantida);
                }
                String errada = "Olhe, " + par.getKey() + " e " + par.getKey().toLowerCase(java.util.Locale.ROOT) + ".";
                String umaVez = reforcar(ingles, errada, daObra);
                if (!umaVez.contains(par.getValue()) || !umaVez.equals(reforcar(ingles, umaVez, daObra))) {
                    errados.add(obra.getId() + ": " + errada + " -> " + umaVez + " -> "
                        + reforcar(ingles, umaVez, daObra));
                }
            }
        }
        assertTrue(pares > 2000, "pares examinados: " + pares);
        assertEquals(java.util.List.of(), errados.stream().limit(12).toList(), errados.size() + " falas erradas em " + pares + " pares");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o console e o registro de falas contam trocas. Pôr "Trans-Am" no lugar de "Trans-Am" não
     * é troca, e aparecia como ajuste em toda fala que tinha o termo certo.
     * <p>INVARIANTES DO DOMÍNIO: só a grafia que muda é contada; a forma errada que está dentro do termo certo não é
     * trocada, e o termo certo que faz parte da forma errada não desconta do teto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: contagem com o texto igual, ou troca não contada, reprova.
     */
    @Test
    @DisplayName("só conta a troca que muda o texto")
    void soContaATrocaQueMudaOTexto() {
        Map<String, String> transAm = Map.of("Trans-AM", "Trans-Am");
        assertEquals(new EnforcadorTermosLore.Reforco("O Trans-Am!", Map.of()),
            reforcarContando("Trans-Am!", "O Trans-Am!", transAm));
        assertEquals(new EnforcadorTermosLore.Reforco("O Trans-Am!", Map.of("Trans-Am", 1)),
            reforcarContando("Trans-Am!", "O Trans-AM!", transAm));
        Map<String, String> suit = Map.of("Suit", "Mobile Suit", "Golems mágicos", "Golems");
        assertEquals(new EnforcadorTermosLore.Reforco("O Mobile\\NSuit caiu.", Map.of()),
            reforcarContando("The Mobile Suit fell.", "O Mobile\\NSuit caiu.", suit));
        assertEquals(new EnforcadorTermosLore.Reforco("O Mobile Suit caiu.", Map.of("Mobile Suit", 1)),
            reforcarContando("The Mobile Suit fell.", "O Suit caiu.", suit));
        assertEquals(new EnforcadorTermosLore.Reforco("os Golems chegaram", Map.of("Golems", 1)),
            reforcarContando("the Golems are here", "os golems mágicos chegaram", suit));
        assertEquals(new EnforcadorTermosLore.Reforco("os Golems chegaram", Map.of("Golems", 1)),
            reforcarContando("the Golems are here", "os Golems mágicos chegaram", suit));
        assertEquals(new EnforcadorTermosLore.Reforco("os Golems e os Golems", Map.of("Golems", 2)),
            reforcarContando("the Golems and the Golems", "os Golems mágicos e os golems mágicos", suit));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: às vezes o erro conhecido de um termo é o nome certo de outra coisa da obra. Se a fala em
     * inglês diz os dois, os dois estão certos: "Londo Bell chegou a Londenion." virava "Londo Bell chegou a Londo
     * Bell.".
     * <p>INVARIANTES DO DOMÍNIO: só vale quando o inglês usa a palavra fora do próprio termo, e com a mesma
     * maiúscula; a fala em que ela é mesmo erro continua corrigida.
     * <p>COMPORTAMENTO EM CASO DE FALHA: um nome trocado pelo outro, ou erro que ficou, reprova.
     */
    @Test
    @DisplayName("a palavra que o inglês usa como outro nome não é erro de tradução")
    void outroNomeDaObraNaoETrocado() {
        Map<String, String> cca = org.traducao.projeto.lore.LoreDeTeste.terminologia("gundam_cca");
        assertEquals("Londo Bell chegou a Londenion.",
            reforcar("Londo Bell arrived at Londenion.", "Londo Bell chegou a Londenion.", cca));
        assertEquals("Londo Bell chegou a Londenion.",
            reforcar("Londo Bell arrived at Londenion.", "Londo Bell chegou a Londres.", cca));
        assertEquals("A Londo Bell chegou.",
            reforcar("Londo Bell arrived.", "A Londenion chegou.", cca), "aqui a palavra e erro");
        assertEquals("O Axis é só um eixo.",
            reforcar("The Axis is just an eixo.", "O Eixo é só um eixo.", Map.of("Eixo", "Axis")),
            "a palavra comum do ingles nao e nome");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a fala que começa com marcação de posição também começa com maiúscula por ser começo de
     * frase, e isso não prova que a palavra é um nome.
     * <p>INVARIANTES DO DOMÍNIO: vale para uma ou mais marcações; no meio da frase, com ou sem marcação, a maiúscula
     * continua sendo prova; o nome mal traduzido no começo continua corrigido.
     * <p>COMPORTAMENTO EM CASO DE FALHA: "Quatro naves" trocado por "Quattro naves", ou nome que ficou errado,
     * reprova.
     */
    @Test
    @DisplayName("marcação no começo não esconde que a frase está começando")
    void marcacaoNoComecoNaoEscondeOComecoDaFrase() {
        assertEquals("{\\an8}Quatro naves, Quattro!",
            reforcar("{\\an8}Four ships, Quattro!", "{\\an8}Quatro naves, Quattro!", ZETA));
        assertEquals("{\\an8}{\\i1}Quatro naves, Quattro!",
            reforcar("{\\an8}{\\i1}Four ships, Quattro!", "{\\an8}{\\i1}Quatro naves, Quattro!", ZETA));
        assertEquals("{\\an8}Quattro Bajeena! Lançando!",
            reforcar("{\\an8}Quattro Bajeena! Launching!", "{\\an8}Quatro Bajeena! Lançando!", ZETA));
        assertEquals("Deter o {\\i1}Axis{\\i0} antes que o {\\i1}Axis{\\i0} caia!",
            reforcar("Stop {\\i1}Axis{\\i0} before it falls!",
                "Deter o {\\i1}Eixo{\\i0} antes que o {\\i1}Eixo{\\i0} caia!", Map.of("Eixo", "Axis")));
    }

    @Test
    @DisplayName("restaura Legião->Legion quando o original tem Legion")
    void restauraLegion() {
        String r = reforcar("The Legion's out in full force again.",
            "A Legião voltou com tudo outra vez.", MAPA_86);
        assertEquals("A Legion voltou com tudo outra vez.", r);
    }

    @Test
    @DisplayName("restaura dois termos na mesma linha (Handler Um e Cavaleiro da Morte)")
    void restauraDoisTermos() {
        String r = reforcar("Handler One to Undertaker:",
            "Handler Um para Cavaleiro da Morte:", MAPA_86);
        assertEquals("Handler One para Undertaker:", r);
    }

    @Test
    @DisplayName("NÃO altera 'Legião' quando o original não tem 'Legion' (tradução legítima)")
    void naoAlteraSemCanonicoNoOriginal() {
        String r = reforcar("The Roman legion marched.",
            "A legião romana marchou.", MAPA_86);
        assertEquals("A legião romana marchou.", r,
            "sem 'Legion' no original, a forma comum não pode ser tocada");
    }

    @Test
    @DisplayName("ignora caixa na forma-ruim (legião minúsculo também é restaurado)")
    void ignoraCaixa() {
        String r = reforcar("They fear the Legion.",
            "Eles temem a legião.", MAPA_86);
        assertEquals("Eles temem a Legion.", r);
    }

    @Test
    @DisplayName("mapa vazio é no-op")
    void mapaVazioNoOp() {
        assertEquals("A Legião voltou.",
            reforcar("The Legion is back.", "A Legião voltou.", Map.of()));
    }

    @Test
    @DisplayName("não casa fragmento parcial de palavra")
    void naoCasaFragmento() {
        // "Processador" como fragmento dentro de outra palavra não deve casar isoladamente;
        // aqui o original não tem 'Processor', então nada muda de qualquer forma.
        String r = reforcar("Reprocess the data.", "Reprocessar os dados.", MAPA_86);
        assertEquals("Reprocessar os dados.", r);
    }

    private static final Map<String, String> MAPA_ZETA = Map.of(
        "Titãs", "Titans",
        "Titas", "Titans",
        "Quatro", "Quattro",
        "Eixo", "Axis");

    @Test
    @DisplayName("Zeta: restaura Titãs->Titans quando o original tem Titans")
    void restauraTitansZeta() {
        String r = reforcar(
            "She was killed by the Titans.",
            "Ela foi morta pelos Titãs.",
            MAPA_ZETA);
        assertEquals("Ela foi morta pelos Titans.", r);
    }

    @Test
    @DisplayName("Zeta: NÃO altera Titãs mitológico sem Titans no original")
    void naoAlteraTitasMitologicos() {
        String r = reforcar(
            "The Greek titans rose against Olympus.",
            "Os titãs gregos se ergueram contra o Olimpo.",
            MAPA_ZETA);
        assertEquals("Os titãs gregos se ergueram contra o Olimpo.", r);
    }

    @Test
    @DisplayName("Zeta: restaura Quatro->Quattro quando o original tem Quattro")
    void restauraQuattro() {
        String r = reforcar(
            "Lt. Quattro's not the type of person you think he is.",
            "Tenente Quatro não é o tipo de pessoa que você pensa que ele é.",
            MAPA_ZETA);
        assertEquals("Tenente Quattro não é o tipo de pessoa que você pensa que ele é.", r);
    }

    @Test
    @DisplayName("Zeta: NÃO altera numeral quatro sem Quattro no original")
    void naoAlteraNumeralQuatro() {
        String r = reforcar(
            "There are four mobile suits left.",
            "Restam quatro mobile suits.",
            MAPA_ZETA);
        assertEquals("Restam quatro mobile suits.", r);
    }

    @Test
    @DisplayName("Zeta: restaura Eixo->Axis quando o original tem Axis")
    void restauraAxis() {
        String r = reforcar(
            "It must be the Axis?",
            "Pode ser o Eixo?",
            MAPA_ZETA);
        assertEquals("Pode ser o Axis?", r);
    }

    private static final Map<String, String> MAPA_ZZ = Map.of(
        "Eixo", "Axis",
        "Titãs", "Titans",
        "Novo Tipo", "Newtype",
        "Plê", "Ple",
        "Plee", "Ple");

    @Test
    @DisplayName("ZZ: restaura Eixo->Axis e Plê->Ple")
    void restauraAxisEPleZz() {
        assertEquals(
            "Tripulantes da Argama, eu sou Mashymre Cello do Axis.",
            reforcar(
                "Crew of the Argama, I am Mashymre Cello of Axis.",
                "Tripulantes da Argama, eu sou Mashymre Cello do Eixo.",
                MAPA_ZZ));
        assertEquals(
            "Por favor, Ple!",
            reforcar("Please, Ple!", "Por favor, Plê!", MAPA_ZZ));
    }

    private static final Map<String, String> MAPA_MACROSS = Map.of(
        "Valquíria", "Valkyrie",
        "Valquiria", "Valkyrie",
        "Veritech", "Valkyrie",
        "Zentraedi", "Zentradi");

    @Test
    @DisplayName("Macross: restaura Valquíria->Valkyrie e bloqueia Veritech")
    void restauraValkyrieMacross() {
        assertEquals(
            "A Valkyrie transformou em Battroid.",
            reforcar(
                "The Valkyrie transformed into Battroid.",
                "A Valquíria transformou em Battroid.",
                MAPA_MACROSS));
        assertEquals(
            "Pilote a Valkyrie.",
            reforcar("Pilot the Valkyrie.", "Pilote a Veritech.", MAPA_MACROSS));
    }

    @Test
    @DisplayName("Break Blade: restaura un-sorcerer/Delphine/Valkyrie Squadron")
    void restauraBreakBlade() {
        var mapa = org.traducao.projeto.lore.LoreDeTeste.terminologia("break_blade_1");
        assertEquals(
            "Rygart é un-sorcerer e pilota a Delphine.",
            reforcar(
                "Rygart is an un-sorcerer and pilots the Delphine.",
                "Rygart é Não-feiticeiro e pilota a Delfine.",
                mapa));
        assertEquals(
            "O Valkyrie Squadron serve a Athens Commonwealth.",
            reforcar(
                "The Valkyrie Squadron serves the Athens Commonwealth.",
                "O Esquadrão Valquíria serve a Comunidade de Atenas.",
                mapa));
        assertEquals(
            "Hykelion enfrenta o Heavy Knight.",
            reforcar(
                "Hykelion faces the Heavy Knight.",
                "Hykélion enfrenta o Cavaleiro Pesado.",
                mapa));
    }

    @Test
    @DisplayName("Macross Delta: restaura Walküre/Var Syndrome/Delta Flight")
    void restauraMacrossDelta() {
        var mapa = org.traducao.projeto.lore.LoreDeTeste.terminologia("macross_delta");
        assertEquals(
            "A Walküre canta contra a Var Syndrome.",
            reforcar(
                "Walküre sings against the Var Syndrome.",
                "A Walkure canta contra a Síndrome Var.",
                mapa));
        assertEquals(
            "Delta Flight protege o show.",
            reforcar(
                "Delta Flight protects the show.",
                "Esquadrão Delta protege o show.",
                mapa));
        assertEquals(
            "Yami_Q_Ray enfrenta Heimdall na Macross Gigant.",
            reforcar(
                "Yami_Q_Ray faces Heimdall on the Macross Gigant.",
                "Yami Q-Ray enfrenta Heimdal na Gigante Macross.",
                mapa));
    }

    @Test
    @DisplayName("Origin/Zeta/Unicorn/DYRL: restaura formas-ruim canônicas")
    void restauraUcEMacrossClasse() {
        var origin = comNucleoUc(
            Map.ofEntries(
                Map.entry("Base Branca", "White Base"),
                Map.entry("Zion", "Zeon"),
                Map.entry("Triângulo Negro", "Black Tri-Stars"),
                Map.entry("Eduardo Mass", "Edouard Mass")
            ));
        assertEquals(
            "A White Base partiu de Zeon.",
            reforcar(
                "The White Base left Zeon.",
                "A Base Branca partiu de Zion.",
                origin));
        assertEquals(
            "Black Tri-Stars e Edouard Mass.",
            reforcar(
                "Black Tri-Stars and Edouard Mass.",
                "Triângulo Negro e Eduardo Mass.",
                origin));

        var zeta = comNucleoUc(Map.of("Cem Estilos", "Hyaku Shiki", "Titãs", "Titans"));
        assertEquals(
            "Titans pilotam o Hyaku Shiki.",
            reforcar(
                "Titans pilot the Hyaku Shiki.",
                "Titãs pilotam o Cem Estilos.",
                zeta));

        var unicorn = comNucleoUc(Map.of("Mangas", "Sleeves", "Caixa de Laplace", "Laplace's Box"));
        assertEquals(
            "Os Sleeves querem a Laplace's Box.",
            reforcar(
                "The Sleeves want Laplace's Box.",
                "Os Mangas querem a Caixa de Laplace.",
                unicorn));

        var dyrl = org.traducao.projeto.lore.LoreDeTeste.terminologia("macross_filme1");
        assertEquals(
            "Protoculture une Zentradi e Meltrandi.",
            reforcar(
                "Protoculture unites Zentradi and Meltrandi.",
                "Protocultura une Zentradi e Meltrandi.",
                dyrl));

        var m2 = org.traducao.projeto.lore.LoreDeTeste.terminologia("macross_2");
        assertEquals(
            "A Emulator canta o Minmay Attack.",
            reforcar(
                "The Emulator sings the Minmay Attack.",
                "A Emulador canta o Ataque Minmay.",
                m2));
    }

    @Test
    @DisplayName("Guilty Crown: restaura Funerária/Vazio/Coveiro canônicos")
    void restauraGuiltyCrown() {
        var mapa = org.traducao.projeto.lore.LoreDeTeste.terminologia("guilty_crown");
        assertEquals(
            "Ele entrou na Funeral Parlor com o Void Genome.",
            reforcar(
                "He joined Funeral Parlor with the Void Genome.",
                "Ele entrou na Funerária com o Genoma do Vazio.",
                mapa));
        assertEquals(
            "Undertaker lidera o ataque.",
            reforcar(
                "Undertaker leads the attack.",
                "Coveiro lidera o ataque.",
                mapa));
        // Regressão real (Guilty Crown E14): o LLM manteve "Void" em inglês e só traduziu
        // "Genome" -> "Genoma Void", forma que escapava do mapa ("Genoma do Vazio"/"Genoma Vazio").
        assertEquals(
            "Shu herdou o Void Genome.",
            reforcar(
                "Shu inherited the Void Genome.",
                "Shu herdou o Genoma Void.",
                mapa));
        assertEquals(
            "Anti Bodies vigiam o Second Hand.",
            reforcar(
                "Anti Bodies watch the Second Hand.",
                "Anticorpos vigiam o Segunda Mão.",
                mapa));
        assertEquals(
            "Piloto de Endlave com Genomic Resonance.",
            reforcar(
                "Endlave pilot with Genomic Resonance.",
                "Piloto de Endslave com Ressonância Genômica.",
                mapa));
    }

    @Test
    @DisplayName("#2: não corrompe homógrafo comum — só a forma capitalizada (Void) é restaurada")
    void naoCorrompeHomografoComum() {
        // 'Vazio' = Void (nome próprio); 'vazio' = empty (palavra comum). Só o 1º vira Void.
        String r = reforcar(
            "The Void made everything empty.",
            "O Vazio deixou tudo vazio.",
            Map.of("Vazio", "Void"));
        assertEquals("O Void deixou tudo vazio.", r);
    }

    @Test
    @DisplayName("#2: restaura no máximo tantas formas-ruim quanto o canônico aparece no original")
    void restauraNoMaximoOcorrenciasDoCanonico() {
        // 'Void' aparece 2x no original -> restaura os 2 'Vazio' capitalizados; 'vazio' (empty) fica.
        String r = reforcar(
            "Void here, Void there, all empty.",
            "Vazio aqui, Vazio ali, tudo vazio.",
            Map.of("Vazio", "Void"));
        assertEquals("Void aqui, Void ali, tudo vazio.", r);
    }

    @Test
    @DisplayName("08th: composto meio-traduzido 'Móveis Suits' -> 'Mobile Suits' mesmo com EN minúsculo")
    void restauraCompostoMeioTraduzidoMobileSuits() {
        // O LLM meio-traduziu ("Mobile"->"Móveis", manteve "Suits") e o EN veio minúsculo
        // ("Mobile suits!"). Termo multi-palavra é reconhecido case-insensitive no original.
        var mapa = org.traducao.projeto.lore.LoreDeTeste.terminologia("gundam_ms_igloo");
        assertEquals("Mobile Suits!",
            reforcar("Mobile suits!", "Móveis Suits!", mapa));
    }

    @Test
    @DisplayName("multi-palavra: 'Mobile Suit' minúsculo no EN dispara restauração de 'traje móvel'")
    void restauraMobileSuitComEnMinusculo() {
        // Termo técnico composto não colide com palavra comum como um nome próprio de 1 palavra;
        // por isso a checagem do canônico é case-insensitive para multi-palavra (Void/Titans, de
        // 1 palavra, seguem SENSÍVEIS à caixa — cobertos por naoAlteraTitasMitologicos/homografo).
        var mapa = org.traducao.projeto.lore.LoreDeTeste.terminologia("gundam_ms_igloo");
        assertEquals("Lance o Mobile Suit.",
            reforcar("Deploy the mobile suit.", "Lance o traje móvel.", mapa));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reconstrói o que {@code CorrecoesTerminologiaGundamUc.comExtras()}
     * fazia, agora que aquela classe não existe — a lore virou o arquivo único em 2026-08-15.
     *
     * <p>INVARIANTES DO DOMÍNIO: núcleo UC + extras, extras vencendo, exatamente como o método
     * deletado. O núcleo vem de {@code gundam_ms_igloo}, que é uma das quatro obras que usavam
     * o núcleo PURO, sem extras próprios — logo o mapa dela NO ARQUIVO é o núcleo.
     *
     * <p>Por que não usar a obra real (ex.: {@code gundam_unicorn}) e pronto: estes casos testam
     * o ENFORCADOR com um mapa montado à mão, não o conteúdo do catálogo. Um deles usa
     * {@code "Caixa de Laplace" -> "Laplace's Box"}, que a lore real do Unicorn NÃO tem — trocar
     * pelo mapa da obra mudaria silenciosamente o que está sendo provado, e o teste passaria a
     * falar de outra coisa.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: id ausente reprova em {@code LoreDeTeste}.
     */
    private static Map<String, String> comNucleoUc(Map<String, String> extras) {
        Map<String, String> combinado =
            new java.util.LinkedHashMap<>(org.traducao.projeto.lore.LoreDeTeste.terminologia("gundam_ms_igloo"));
        combinado.putAll(extras);
        return java.util.Collections.unmodifiableMap(combinado);
    }}

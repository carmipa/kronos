package org.traducao.projeto.lore;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.traducao.projeto.lore.domain.IdentidadeObra;
import org.traducao.projeto.lore.domain.ProvedorContexto;
import org.traducao.projeto.lore.infrastructure.GerenciadorContexto;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: TESTE DE CATÁLOGO — percorre TODAS as lores registradas contra os
 * NOMES REAIS DE PASTA desta árvore e prova que cada pasta resolve para UMA obra, a certa. É a
 * rede que substitui a inspeção manual: até este passo, só duas obras declaravam vocabulário de
 * pasta, e o incidente medido (15 caches de Gundam 0083 gravados sob {@code guilty_crown},
 * ~4.442 entradas traduzidas com a lore errada) era possível em todas as outras 57.
 *
 * <h2>Invariantes do domínio</h2>
 * <ul>
 *   <li>Nenhuma COLISÃO de nome canônico entre obras — se houvesse, o boot já teria falhado
 *       (o {@code GerenciadorContexto} valida na construção); aqui a colisão é reafirmada com
 *       mensagem legível, para o diagnóstico não depender de um stack trace de CDI.</li>
 *   <li>Nenhuma pasta real é AMBÍGUA: cada uma resolve para no máximo um id.</li>
 *   <li>Os pares mínimos de NÚMERO/ANO/SIGLA ficam presos contra nomes de pasta reais:
 *       {@code 0083}×{@code 0080}, {@code 86}×o ano {@code (1986)} da pasta de ZZ,
 *       {@code Z Gundam}×{@code Gundam ZZ}, e {@code Gundam 00} (no catálogo desde 13/12/2026)
 *       reconhece só a si mesma, nunca {@code 0080}/{@code 0083} por parecença.</li>
 *   <li>Cobertura: 100% das obras têm identidade não vazia e se reconhecem pelo próprio id e
 *       pelo próprio nome de exibição. As LACUNAS conhecidas (pastas reais que ainda não
 *       resolvem) são declaradas nominalmente e valem como INDETERMINADO — avisam e não
 *       bloqueiam, que é o contrato da fase de migração.</li>
 * </ul>
 *
 * <h2>Comportamento em caso de falha</h2>
 * O inventário de pastas é LITERAL, capturado da árvore real ({@code cache/}, que é
 * gitignorada e não existe em clone limpo), justamente para o teste ser um registro estável do
 * mundo real em vez de depender do disco. Uma pasta que passe a resolver para a obra errada, a
 * empatar entre obras ou a deixar de resolver reprova aqui — antes da primeira chamada ao LLM,
 * não depois de milhares de entradas gravadas.
 */
@QuarkusTest
@DisplayName("catálogo de identidade de obra: todas as lores × nomes REAIS de pasta")
class CatalogoIdentidadeObraTest {

    @Inject
    List<ProvedorContexto> provedores;

    @Inject
    GerenciadorContexto gerenciador;

    /**
     * PROPÓSITO DE NEGÓCIO: inventário LITERAL das pastas de obra desta árvore, com a obra que
     * cada uma deve identificar. Conjunto VAZIO significa lacuna conhecida e aceita nesta fase:
     * a pasta não resolve, a guarda AVISA e a tradução segue.
     *
     * <p>INVARIANTES DO DOMÍNIO: os nomes são exatamente os que o sistema de arquivos entrega —
     * com grupo de fansub, ano, resolução e codec em volta do título. Normalizar ou encurtar
     * qualquer um deles aqui esvaziaria o teste: é justamente o ruído em volta que o
     * reconhecimento precisa atravessar.
     */
    private static final Map<String, Set<String>> PASTAS_REAIS = pastasReais();

    private static Map<String, Set<String>> pastasReais() {
        Map<String, Set<String>> mapa = new LinkedHashMap<>();
        mapa.put("86 Part 1", Set.of("eight_six"));
        mapa.put("86 Part 2", Set.of("eight_six"));
        mapa.put("Gundam Narrative NT", Set.of("gundam_nt"));
        mapa.put("[Anime Time] Guilty Crown + OVA [BD][Dual Audio][1080p][HEVC 10bit x265][Opus][Eng Sub]",
            Set.of("guilty_crown"));
        mapa.put("[Anime Time - Mistral Nemo] Guilty Crown + OVA [BD][Dual Audio][1080p][HEVC 10bit x265][Opus][Eng Sub]",
            Set.of("guilty_crown"));
        mapa.put("[Anime Time - Tower Mistral] Guilty Crown + OVA [BD][Dual Audio][1080p][HEVC 10bit x265][Opus][Eng Sub]",
            Set.of("guilty_crown"));
        mapa.put("[Joseki] Mobile Suit Gundam 0080 War in the Pocket COMPLETE (1989)(BD AV1 1080p Opus)[Sub Eng]",
            Set.of("gundam_0080"));
        mapa.put("[Joseki] Mobile Suit Gundam 0083 Stardust Memory COMPLETE (1991)(BD AV1 1080p Opus)[Sub Eng]",
            Set.of("gundam_0083"));
        mapa.put("[Joseki] Mobile Suit Gundam The 08th MS Team COMPLETE (1996)(BD AV1 1080p Opus)[Sub Eng]",
            Set.of("gundam_08ms"));
        mapa.put("[Joseki] Mobile Suit Gundam ZZ COMPLETE (1986)(BD AV1 1080p Opus)[Eng Sub][v2]",
            Set.of("gundam_zz"));
        mapa.put("[Joseki] Mobile Suit Z Gundam COMPLETE (1985)(BD AV1 1080p Opus)[Sub Eng][v2]",
            Set.of("gundam_zeta"));
        // Pastas de ORIGEM (C:\animes), de onde sai a obra que a guarda julga — a pasta-avó do
        // .ass, via ResolvedorCacheTraducao.animeAPartirDoArquivo. Estavam nomeadas "ZETA" e
        // "zeta_zz" e NENHUM nome canônico as alcançava: a guarda caía em INDETERMINADO e apenas
        // avisava, deixando o mesmo clique errado do incidente passar direto. Foram renomeadas
        // para o nome de exibição de cada obra, e é por isso que resolvem sem apelido novo.
        mapa.put("Mobile Suit Zeta Gundam", Set.of("gundam_zeta"));
        mapa.put("Mobile Suit Gundam ZZ", Set.of("gundam_zz"));
        // LACUNA CONHECIDA: uma única pasta guarda os SEIS filmes de Break Blade, que são seis
        // entradas distintas do catálogo. Nenhuma regra determinística escolhe qual delas é —
        // e declarar "Break Blade" nas seis seria colisão de identidade, que derruba o boot.
        // Fica INDETERMINADO de propósito: avisa e deixa a tradução seguir.
        mapa.put("[Lulu] Break Blade Movies [BD 1080p Hi10 FLAC][Dual-Audio]", Set.of());
        // LACUNA CONHECIDA: pasta nomeada pelo operador ("filme1"), sem nada do título da obra.
        // Nenhum vocabulário pode alcançá-la — é o caso que prova que ausência vira aviso.
        mapa.put("filme1", Set.of());
        // Code Geass: as pastas do lote de filmes, e a da série como o lançamento a nomeia.
        mapa.put("Code Geass Movies Collection BD.1080p.x264.Audio.Flac.Subs.Ita.Eng [Rady].mkv",
            Set.of("code_geass_lelouch"));
        mapa.put("1 Code Geass Hangyaku no Lelouch", Set.of("code_geass_lelouch"));
        mapa.put("2 Code Geass Fukkatsu no Lelouch", Set.of("code_geass_lelouch"));
        mapa.put("[SubZero] Code Geass Lelouch of the Resurrection [BD Hi10P 1080p][x264 AC3 5.1][ITA].mkv",
            Set.of("code_geass_lelouch"));
        return mapa;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o teste central — toda pasta real do disco tem de resolver para a
     * obra certa, atravessando grupo de fansub, ano, resolução e codec.
     *
     * <p>INVARIANTES DO DOMÍNIO: consulta o MESMO caminho que a guarda usa em produção
     * ({@code idsQueReconhecem}), e não uma reimplementação — auditar uma cópia da regra
     * provaria a cópia, não o sistema.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: acumula TODAS as divergências e as reporta juntas, para
     * um ajuste de vocabulário não ser descoberto uma pasta por vez.
     */
    @Test
    @DisplayName("cada pasta REAL resolve para a obra certa (ou para a lacuna declarada)")
    void pastasReaisResolvemParaAObraCerta() {
        List<String> divergencias = new ArrayList<>();
        PASTAS_REAIS.forEach((pasta, esperado) -> {
            Set<String> resolvido = gerenciador.idsQueReconhecem(pasta);
            if (!resolvido.equals(esperado)) {
                divergencias.add("\"" + pasta + "\"\n      esperado: " + esperado + "\n      obtido:   " + resolvido);
            }
        });

        assertTrue(divergencias.isEmpty(),
            () -> "Pastas reais resolvendo para a obra errada (ou deixando de resolver). Cada linha é um "
                + "arquivo que seria traduzido sob a lore errada, ou uma tradução legítima que seria "
                + "bloqueada:\n  " + String.join("\n  ", divergencias));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: nenhuma pasta real pode empatar entre duas obras. Empate é bloqueio
     * em runtime — uma tradução legítima parada por defeito de catálogo.
     */
    @Test
    @DisplayName("nenhuma pasta REAL é ambígua entre duas obras")
    void nenhumaPastaRealEhAmbigua() {
        List<String> ambiguas = new ArrayList<>();
        PASTAS_REAIS.keySet().forEach(pasta -> {
            Set<String> resolvido = gerenciador.idsQueReconhecem(pasta);
            if (resolvido.size() > 1) {
                ambiguas.add("\"" + pasta + "\" -> " + resolvido);
            }
        });

        assertTrue(ambiguas.isEmpty(),
            () -> "Pastas reais reivindicadas por MAIS DE UMA obra com a mesma especificidade — a guarda "
                + "bloquearia a tradução delas. Desempate: apelido de pasta mais específico em uma das "
                + "lores.\n  " + String.join("\n  ", ambiguas));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reafirma, com mensagem legível, a invariante que o
     * {@code GerenciadorContexto} já impõe no boot — nenhum nome canônico pertence a duas obras.
     * Sem este teste, uma colisão introduzida por um apelido novo apareceria como uma falha de
     * deploy CDI em todo teste do projeto, sem apontar o culpado.
     */
    @Test
    @DisplayName("nenhuma COLISÃO de nome canônico entre obras do catálogo")
    void nenhumaColisaoDeNomeCanonicoEntreObras() {
        Map<String, Set<String>> idsPorNome = new TreeMap<>();
        for (IdentidadeObra identidade : gerenciador.identidades()) {
            for (String nome : identidade.nomesCanonicos()) {
                idsPorNome.computeIfAbsent(nome, chave -> new TreeSet<>()).add(identidade.contextoId());
            }
        }

        List<String> colisoes = idsPorNome.entrySet().stream()
            .filter(entrada -> entrada.getValue().size() > 1)
            .map(entrada -> "\"" + entrada.getKey() + "\" -> " + entrada.getValue())
            .toList();

        assertTrue(colisoes.isEmpty(),
            () -> "Colisão de identidade canônica: o mesmo nome identifica obras diferentes, então nenhuma "
                + "pasta com esse nome resolveria para uma obra única. É erro de CONFIGURAÇÃO do catálogo "
                + "e derruba o startup.\n  " + String.join("\n  ", colisoes));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: cobertura de 100% do catálogo — nenhuma obra fica sem identidade
     * agora que ela é DERIVADA. Uma lore sem identidade seria um ponto cego permanente da
     * guarda, exatamente como as 57 obras eram antes deste passo.
     */
    @Test
    @DisplayName("cobertura: toda obra registrada tem identidade e se reconhece pelo próprio id e nome")
    void todaObraTemIdentidadeESeReconhece() {
        List<String> semIdentidade = new ArrayList<>();
        List<String> naoSeReconhece = new ArrayList<>();

        for (ProvedorContexto provedor : provedores) {
            IdentidadeObra identidade = IdentidadeObra.de(provedor);
            if (identidade.nomesCanonicos().isEmpty()) {
                semIdentidade.add(provedor.getId());
                continue;
            }
            if (!identidade.reconhece(provedor.getId()) || !identidade.reconhece(provedor.getNomeExibicao())) {
                naoSeReconhece.add(provedor.getId());
            }
        }

        assertTrue(semIdentidade.isEmpty(),
            () -> "Obras sem identidade canônica (ponto cego permanente da guarda): " + semIdentidade);
        assertTrue(naoSeReconhece.isEmpty(),
            () -> "Obras que não se reconhecem pelo próprio id/nome de exibição — a derivação não está "
                + "cobrindo o catálogo: " + naoSeReconhece);
        assertEquals(provedores.size(), gerenciador.identidades().size(),
            "o gerenciador deve derivar UMA identidade por obra registrada");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: par mínimo do INCIDENTE, com os dois nomes de pasta reais. É o
     * cenário exato que gravou 15 caches errados: pasta de Gundam 0083, combo em Guilty Crown.
     */
    @Test
    @DisplayName("par mínimo do incidente: pasta de 0083 nunca é Guilty Crown, e vice-versa")
    void parMinimoDoIncidente() {
        String pasta0083 = "[Joseki] Mobile Suit Gundam 0083 Stardust Memory COMPLETE (1991)(BD AV1 1080p Opus)[Sub Eng]";
        String pastaGuilty = "[Anime Time] Guilty Crown + OVA [BD][Dual Audio][1080p][HEVC 10bit x265][Opus][Eng Sub]";

        assertEquals(Set.of("gundam_0083"), gerenciador.idsQueReconhecem(pasta0083));
        assertFalse(gerenciador.idsQueReconhecem(pasta0083).contains("guilty_crown"));
        assertEquals(Set.of("guilty_crown"), gerenciador.idsQueReconhecem(pastaGuilty));
        assertFalse(gerenciador.idsQueReconhecem(pastaGuilty).contains("gundam_0083"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: pares mínimos de NÚMERO, ANO e SIGLA contra pastas reais. Existem
     * para proibir, de forma executável, qualquer "limpeza de ruído de release" que apague
     * dígitos: no catálogo desta árvore o dígito É o nome da obra.
     */
    @Test
    @DisplayName("pares mínimos número/ano/sigla: 0083×0080, 86×(1986), Z Gundam×Gundam ZZ, e Gundam 00×0080/0083")
    void paresMinimosDeNumeroAnoESigla() {
        String pasta0080 = "[Joseki] Mobile Suit Gundam 0080 War in the Pocket COMPLETE (1989)(BD AV1 1080p Opus)[Sub Eng]";
        String pasta0083 = "[Joseki] Mobile Suit Gundam 0083 Stardust Memory COMPLETE (1991)(BD AV1 1080p Opus)[Sub Eng]";
        String pastaZZ = "[Joseki] Mobile Suit Gundam ZZ COMPLETE (1986)(BD AV1 1080p Opus)[Eng Sub][v2]";
        String pastaZeta = "[Joseki] Mobile Suit Z Gundam COMPLETE (1985)(BD AV1 1080p Opus)[Sub Eng][v2]";

        // Número: 0080 e 0083 só diferem no último dígito e são obras distintas.
        assertEquals(Set.of("gundam_0080"), gerenciador.idsQueReconhecem(pasta0080));
        assertEquals(Set.of("gundam_0083"), gerenciador.idsQueReconhecem(pasta0083));

        // Ano: o (1986) da pasta de ZZ NÃO pode ser lido como a obra "86".
        assertEquals(Set.of("gundam_zz"), gerenciador.idsQueReconhecem(pastaZZ));
        assertFalse(gerenciador.idsQueReconhecem(pastaZZ).contains("eight_six"),
            "1986 é uma palavra inteira: o ano jamais identifica a obra 86");
        assertEquals(Set.of("eight_six"), gerenciador.idsQueReconhecem("86 Part 1"));

        // Sigla: Z Gundam e Gundam ZZ são obras diferentes; a ordem das palavras separa as duas.
        assertEquals(Set.of("gundam_zeta"), gerenciador.idsQueReconhecem(pastaZeta));
        assertFalse(gerenciador.idsQueReconhecem(pastaZeta).contains("gundam_zz"));
        assertFalse(gerenciador.idsQueReconhecem(pastaZZ).contains("gundam_zeta"));

        // Gundam 00 entrou no catálogo em 13/12/2026: a pasta dela reconhece SÓ gundam_00, nunca
        // 0080/0083 por parecença, e as pastas de 0080/0083 continuam sem reconhecer gundam_00
        // (as duas igualdades acima já provam o segundo lado).
        assertEquals(Set.of("gundam_00"), gerenciador.idsQueReconhecem("Mobile Suit Gundam 00 Season 2"),
            "Gundam 00 é obra própria: a pasta reconhece só gundam_00, nunca 0080/0083");
        assertEquals(Set.of("gundam_00"), gerenciador.idsQueReconhecem(
            "[AnimeRG] Mobile Suit Gundam 00 (Complete Seasons 01 & 02) [1080p] [DUAL-AUDIO] [BD] [Batch] [x265] [pseudo]"),
            "pasta real do lote de Gundam 00");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: prende o ponto cego encontrado ao preparar as retraduções de Zeta e
     * ZZ. A obra julgada pela guarda NÃO vem da pasta de cache, e sim da pasta-avó do arquivo de
     * origem ({@code ResolvedorCacheTraducao.animeAPartirDoArquivo}). As pastas de origem estavam
     * nomeadas {@code "ZETA"} e {@code "zeta_zz"} — que normalizam para {@code "zeta"} e
     * {@code "zeta zz"} e não são alcançadas por nenhum nome canônico de nenhuma das duas obras.
     * O desfecho era INDETERMINADO: aviso, sem bloqueio. Ou seja, para estas duas obras a guarda
     * do incidente estava DESLIGADA na prática, embora o catálogo as cobrisse pelo nome do grupo
     * de fansub.
     *
     * <p>INVARIANTES DO DOMÍNIO: a correção é de NOMEAÇÃO, não de vocabulário — as pastas foram
     * renomeadas para o nome de exibição de cada obra, que a identidade já deriva. Declarar
     * {@code apelidosPasta("zeta_zz")} teria "consertado" o sintoma cravando na lore do ZZ um
     * nome que anuncia Zeta, e essa mentira sobreviveria a todos nós.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: se alguém renomear as pastas de volta para a forma
     * curta, este teste continua verde (as formas curtas seguem sendo lacuna declarada) mas
     * {@link #pastasReaisResolvemParaAObraCerta()} reprova nas duas entradas canônicas — que é
     * onde o diagnóstico deve aparecer.
     */
    @Test
    @DisplayName("origem de Zeta e ZZ: o nome canônico resolve; a forma curta do operador não alcança")
    void pastasDeOrigemDeZetaEZZResolvemPeloNomeCanonico() {
        assertEquals(Set.of("gundam_zeta"), gerenciador.idsQueReconhecem("Mobile Suit Zeta Gundam"));
        assertEquals(Set.of("gundam_zz"), gerenciador.idsQueReconhecem("Mobile Suit Gundam ZZ"));

        // As duas obras não podem se reivindicar mutuamente: é o par mínimo Z Gundam × Gundam ZZ
        // aplicado agora aos nomes de ORIGEM, não só aos do grupo de fansub.
        assertFalse(gerenciador.idsQueReconhecem("Mobile Suit Zeta Gundam").contains("gundam_zz"));
        assertFalse(gerenciador.idsQueReconhecem("Mobile Suit Gundam ZZ").contains("gundam_zeta"));

        // Registro do ponto cego: as formas curtas NÃO resolvem. Enquanto as pastas tiverem esses
        // nomes, a guarda apenas avisa — e um contexto errado no combo grava cache errado.
        assertEquals(Set.of(), gerenciador.idsQueReconhecem("ZETA"),
            "\"ZETA\" normaliza para \"zeta\", que nenhum nome canônico de gundam_zeta alcança");
        assertEquals(Set.of(), gerenciador.idsQueReconhecem("zeta_zz"),
            "\"zeta_zz\" normaliza para \"zeta zz\", que nenhum nome canônico de gundam_zz alcança");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as duas franquias com mais de um contexto. A pasta que diz o título leva ao
     * contexto certo; a que só diz a franquia não leva a nenhum, porque pode guardar qualquer um dos arcos.
     *
     * <p>INVARIANTES DO DOMÍNIO: escolher um arco pela pasta genérica bloquearia a tradução dos outros.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a pasta e as obras que a reconheceram.
     */
    @Test
    @DisplayName("Gall Force e Code Geass: o título leva ao contexto certo, e só a franquia não escolhe nenhum")
    void gallForceECodeGeassPeloTitulo() {
        Map<String, Set<String>> esperado = new LinkedHashMap<>();
        esperado.put("[Grupo] Gall Force - Eternal Story (1986) [BD 1080p]", Set.of("gall_force_espacial"));
        esperado.put("Gall Force 2 - Destruction", Set.of("gall_force_espacial"));
        esperado.put("Gall Force 3: Stardust War [DVD]", Set.of("gall_force_espacial"));
        esperado.put("Ten Little Gall Force", Set.of("gall_force_espacial"));
        esperado.put("Rhea Gall Force (1989)", Set.of("gall_force_terra"));
        esperado.put("Gall Force - Earth Chapter 01-03", Set.of("gall_force_terra"));
        esperado.put("Gall Force: New Era", Set.of("gall_force_terra"));
        esperado.put("Gall Force - The Revolution (1996)", Set.of("gall_force_revolution"));
        esperado.put("Gall Force", Set.of());
        esperado.put("Code Geass R2 [BD]", Set.of("code_geass_lelouch"));
        esperado.put("Code Geass - Lelouch of the Rebellion R2", Set.of("code_geass_lelouch"));
        esperado.put("Code Geass - Akito the Exiled [OVA 1-5]", Set.of("code_geass_akito"));
        esperado.put("Code Geass: Rozé of the Recapture", Set.of("code_geass_roze"));
        esperado.put("Code Geass - Dakkan no Roze", Set.of("code_geass_roze"));
        esperado.put("Code Geass", Set.of());
        esperado.put("The Super Dimension Fortress Macross (1982)", Set.of("macross_anime"));
        esperado.put("[Bunny Hat] Super Dimension Fortress Macross [BD 1080p]", Set.of("macross_anime"));
        esperado.forEach((pasta, obras) ->
            assertEquals(obras, gerenciador.idsQueReconhecem(pasta), pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as pastas reais dos dois lançamentos de Kabaneri (Tenrai-Sensei e SCY), a de
     * trabalho e a do filme levam ao único contexto da obra, que cobre série, resumos e The Battle of Unato.
     *
     * <p>INVARIANTES DO DOMÍNIO: "Iron Fortress" sozinho não é Kabaneri: o nome em inglês da fortaleza
     * aparece em outras obras de mecha, e a pasta que só o diz não pode escolher este contexto.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a pasta e as obras que a reconheceram.
     */
    @Test
    @DisplayName("Kabaneri: as pastas da série, dos lançamentos e do filme levam ao contexto kabaneri")
    void kabaneriPeloTitulo() {
        Map<String, Set<String>> esperado = new LinkedHashMap<>();
        esperado.put("Kabaneri of the Iron Fortress [BD][1080p][HEVC 10bit x265][Dual Audio][Tenrai-Sensei]",
            Set.of("kabaneri"));
        esperado.put("[SCY] Kabaneri of the Iron Fortress (BD 1080p Hi10 FLAC) [Dual-Audio]", Set.of("kabaneri"));
        esperado.put("Kabaneri of the Iron Fortress", Set.of("kabaneri"));
        esperado.put("Koutetsujou no Kabaneri - Unato Kessen", Set.of("kabaneri"));
        esperado.put("Kabaneri of the Iron Fortress - The Battle of Unato (2019)", Set.of("kabaneri"));
        esperado.put("Iron Fortress", Set.of());
        esperado.forEach((pasta, obras) ->
            assertEquals(obras, gerenciador.idsQueReconhecem(pasta), pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as cinco obras de 24/12/2026 — Kill la Kill, Gurren Lagann, Magical Girl Spec-Ops
     * Asuka, a série TV de Gundam Wing e Iron-Blooded Orphans — saem do nome de pasta de lançamento para o
     * contexto certo, sem ninguém escolher à mão.
     *
     * <p>INVARIANTES DO DOMÍNIO: a fronteira que importa é Wing × Endless Waltz. Toda pasta do filme também traz
     * o nome da série, então cada apelido da série tem o seu gêmeo "... Endless Waltz" no filme, com mais
     * palavras — o filme nunca cai no contexto da série, em nenhuma das grafias. E o nome solto da franquia
     * ("Mobile Suit Gundam", "Orphans") não escolhe estas obras.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a pasta e as obras que a reconheceram.
     */
    @Test
    @DisplayName("Kill la Kill, Gurren Lagann, Asuka, Gundam Wing e IBO: a pasta leva ao contexto certo, e o filme do Wing não cai na série")
    void obrasDe24DeDezembroPeloTitulo() {
        Map<String, Set<String>> esperado = new LinkedHashMap<>();
        esperado.put("[Grupo] Kill la Kill [BD 1080p] [Dual Audio]", Set.of("kill_la_kill"));
        esperado.put("KILL la KILL - The Sequel (OVA)", Set.of("kill_la_kill"));
        esperado.put("[Grupo] Tengen Toppa Gurren Lagann (BD 1080p)", Set.of("gurren_lagann"));
        esperado.put("Gurren Lagann The Movie - Lagann-hen", Set.of("gurren_lagann"));
        esperado.put("[Grupo] Magical Girl Spec-Ops Asuka [1080p]", Set.of("mahou_shoujo_asuka"));
        esperado.put("Mahou Shoujo Tokushusen Asuka - 01-12", Set.of("mahou_shoujo_asuka"));
        esperado.put("[Grupo] Mobile Suit Gundam Wing [BD 1080p] Ep 01-49", Set.of("gundam_wing"));
        esperado.put("Shin Kidou Senki Gundam W (1995)", Set.of("gundam_wing"));
        esperado.put("[AnimeRG] Mobile Suit Gundam Wing - Endless Waltz (1998) [1080p]", Set.of("gundam_endless_waltz"));
        esperado.put("Shin Kidou Senki Gundam Wing - Endless Waltz", Set.of("gundam_endless_waltz"));
        esperado.put("New Mobile Report Gundam Wing - Endless Waltz [BD]", Set.of("gundam_endless_waltz"));
        esperado.put("Gundam Wing Endless Waltz Special Edition", Set.of("gundam_endless_waltz"));
        esperado.put("[Grupo] Mobile Suit Gundam Wing (1998 Movie) Endless Waltz - Special Edition [1080p]",
            Set.of("gundam_endless_waltz"));
        esperado.put("[Grupo] Mobile Suit Gundam - Iron-Blooded Orphans S1+S2 [BD 1080p]", Set.of("gundam_ibo"));
        esperado.put("Kidou Senshi Gundam - Tekketsu no Orphans", Set.of("gundam_ibo"));
        esperado.put("Orphans", Set.of());
        esperado.forEach((pasta, obras) ->
            assertEquals(obras, gerenciador.idsQueReconhecem(pasta), pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a linha Gundam SEED (série, Destiny, Astray, Stargazer e Freedom) chega em pastas
     * cujo nome sempre começa por "Gundam SEED", e cada uma precisa resolver para a própria lore.
     *
     * <p>INVARIANTES DO DOMÍNIO: a continuação e os especiais nunca caem na lore da série de 2002, com o título
     * curto ou com o completo; a edição de compilação fica na lore da série que ela resume; e o nome solto da
     * franquia não escolhe nenhuma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção nomeia a pasta que resolveu errado.
     */
    @Test
    @DisplayName("Gundam SEED: série, Destiny, Astray, Stargazer e Freedom resolvem cada um para a sua lore")
    void gundamSeedPeloTitulo() {
        Map<String, Set<String>> esperado = new LinkedHashMap<>();
        esperado.put("Mobile Suit Gundam SEED HD Remaster", Set.of("gundam_seed"));
        esperado.put("Mobile Suit Gundam SEED Special Edition", Set.of("gundam_seed"));
        esperado.put("[Grupo] Gundam SEED [BD 1080p]", Set.of("gundam_seed"));
        esperado.put("Mobile Suit Gundam SEED Destiny HD Remaster", Set.of("gundam_seed_destiny"));
        esperado.put("Mobile Suit Gundam SEED Destiny Special Edition", Set.of("gundam_seed_destiny"));
        esperado.put("Gundam SEED Destiny", Set.of("gundam_seed_destiny"));
        esperado.put("Mobile Suit Gundam SEED Astray", Set.of("gundam_seed_astray"));
        esperado.put("Gundam SEED MSV Astray", Set.of("gundam_seed_astray"));
        esperado.put("Mobile Suit Gundam SEED C.E. 73 - Stargazer", Set.of("gundam_seed_stargazer"));
        esperado.put("Mobile Suit Gundam SEED Freedom (2024)", Set.of("gundam_seed_freedom"));
        esperado.put("Kidou Senshi Gundam SEED Freedom", Set.of("gundam_seed_freedom"));
        esperado.put("Mobile Suit Gundam", Set.of());
        esperado.forEach((pasta, obras) ->
            assertEquals(obras, gerenciador.idsQueReconhecem(pasta), pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as pastas de Evangelion (série, os dois filmes de 1997 e os quatro
     * do Rebuild) chegam com o título e a numeração do lançamento, e cada uma precisa resolver
     * para a SUA lore — Asuka Langley Soryu (série e filmes de 1997) não é Asuka Shikinami
     * Langley (Rebuild), e a capa mostrada também depende disso.
     *
     * <p>INVARIANTES DO DOMÍNIO: a numeração do Rebuild é identidade ({@code 3.0+1.01} é o
     * filme final, nunca o {@code 3.33}); o filme que traz "Neon Genesis Evangelion" no nome
     * resolve para o filme, nunca para a série; só "Evangelion" não identifica obra nenhuma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção nomeia a pasta que resolveu errado.
     */
    @Test
    @DisplayName("Evangelion: série, filmes de 1997 e Rebuild resolvem cada um para a sua lore")
    void evangelionPeloTitulo() {
        Map<String, Set<String>> esperado = new LinkedHashMap<>();
        esperado.put("[Grupo] Neon Genesis Evangelion (1995) [BD 1080p] 01-26", Set.of("evangelion_tv"));
        esperado.put("Shin Seiki Evangelion", Set.of("evangelion_tv"));
        esperado.put("Neon Genesis Evangelion - The End of Evangelion (1997) [BD]", Set.of("evangelion_eoe"));
        esperado.put("Shin Seiki Evangelion Gekijouban - Air - Magokoro wo, Kimi ni", Set.of("evangelion_eoe"));
        esperado.put("Neon Genesis Evangelion - Death & Rebirth (1997)", Set.of("evangelion_dr"));
        esperado.put("Evangelion Death and Rebirth", Set.of("evangelion_dr"));
        esperado.put("Evangelion 1.11 You Are (Not) Alone (2007) [BD 1080p]", Set.of("evangelion_111"));
        esperado.put("Evangelion 1.0 You Are (Not) Alone", Set.of("evangelion_111"));
        esperado.put("Evangelion 2.22 You Can (Not) Advance [BD]", Set.of("evangelion_222"));
        esperado.put("Evangelion Shin Gekijouban Ha", Set.of("evangelion_222"));
        esperado.put("Evangelion 3.33 You Can (Not) Redo (2012)", Set.of("evangelion_333"));
        esperado.put("Evangelion 3.0 You Can (Not) Redo", Set.of("evangelion_333"));
        esperado.put("Evangelion 3.0+1.01 Thrice Upon a Time (2021) [AMZN]", Set.of("evangelion_3010"));
        esperado.put("Evangelion 3.0+1.0", Set.of("evangelion_3010"));
        esperado.put("Shin Evangelion Gekijouban", Set.of("evangelion_3010"));
        esperado.put("Evangelion", Set.of());
        esperado.forEach((pasta, obras) ->
            assertEquals(obras, gerenciador.idsQueReconhecem(pasta), pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: Sword Art Online tem cinco lores (série de 2012, SAO II, Ordinal Scale,
     * Alicization e Progressive), e o nome da pasta precisa escolher a parte certa — a Yuuki de Mother's
     * Rosario não é a Asuna Yuuki, e o Underworld só existe em Alicization.
     *
     * <p>INVARIANTES DO DOMÍNIO: o nome mais específico vence "Sword Art Online"; as pastas reais do SSD
     * ({@code SAO-Ordinal-Scale}, {@code SAO-Progressive-1} e {@code SAO-Progessive-2}, com o erro de
     * digitação) resolvem; "Sword Art Offline" (os especiais de paródia) e "Season 2" (a subpasta do
     * pacote) não identificam obra nenhuma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção nomeia a pasta que resolveu errado.
     */
    @Test
    @DisplayName("Sword Art Online: cada parte resolve para a sua lore, inclusive as pastas do SSD")
    void swordArtOnlinePeloTitulo() {
        Map<String, Set<String>> esperado = new LinkedHashMap<>();
        esperado.put("[Tenrai-Sensei] Sword Art Online [BD][1080p][HEVC 10bit x265][Dual Audio]",
            Set.of("sword_art_online"));
        esperado.put("SWORD-ART-ONLINE", Set.of("sword_art_online"));
        esperado.put("Sword Art Online Extra Edition", Set.of("sword_art_online"));
        esperado.put("Sword Art Online II", Set.of("sword_art_online_ii"));
        esperado.put("Sword Art Online II - Mother's Rosario", Set.of("sword_art_online_ii"));
        esperado.put("Sword Art Online - Alicization - War of Underworld", Set.of("sword_art_online_alicization"));
        esperado.put("Sword Art Online Alicization", Set.of("sword_art_online_alicization"));
        esperado.put("Sword Art Online the Movie - Ordinal Scale (2017)", Set.of("sword_art_online_ordinal_scale"));
        esperado.put("SAO-Ordinal-Scale", Set.of("sword_art_online_ordinal_scale"));
        esperado.put("SAO-Progressive-1", Set.of("sword_art_online_progressive"));
        esperado.put("SAO-Progessive-2", Set.of("sword_art_online_progressive"));
        esperado.put("Sword Art Online the Movie -Progressive- Aria of a Starless Night",
            Set.of("sword_art_online_progressive"));
        esperado.put("Sword Art Offline", Set.of());
        esperado.put("Season 2", Set.of());
        esperado.forEach((pasta, obras) ->
            assertEquals(obras, gerenciador.idsQueReconhecem(pasta), pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: fase de migração — pasta que nenhuma obra alcança fica
     * INDETERMINADA e a tradução SEGUE com aviso. Falhar fechado aqui pararia toda obra cujo
     * nome de pasta o catálogo ainda não cobre.
     */
    @Test
    @DisplayName("lacunas de cobertura não bloqueiam: pasta irreconhecível resolve para vazio")
    void lacunasDeCoberturaNaoBloqueiam() {
        assertEquals(Set.of(), gerenciador.idsQueReconhecem("[Lulu] Break Blade Movies [BD 1080p Hi10 FLAC][Dual-Audio]"),
            "os seis filmes de Break Blade dividem uma pasta só; nenhuma regra determinística escolhe um");
        assertEquals(Set.of(), gerenciador.idsQueReconhecem("filme1"));
        assertEquals(Set.of(), gerenciador.idsQueReconhecem("Pasta Que Nao Existe No Catalogo"));
        assertEquals(Set.of(), gerenciador.idsQueReconhecem(""));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as três obras de 25/12/2026 — Gasaraki, Project A-Ko e Queen Emeraldas — saem do
     * nome de pasta de lançamento para o contexto certo, sem ninguém escolher à mão.
     *
     * <p>INVARIANTES DO DOMÍNIO: Project A-Ko é uma lore só para o filme, os OVAs e o Versus, porque o pacote
     * em DVD traz tudo na mesma pasta; e pedaço de título ("Project", "Queen") não escolhe obra nenhuma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a pasta e as obras que a reconheceram.
     */
    @Test
    @DisplayName("Gasaraki, Project A-Ko e Queen Emeraldas: a pasta leva ao contexto certo")
    void obrasDe25DeDezembroPeloTitulo() {
        Map<String, Set<String>> esperado = new LinkedHashMap<>();
        esperado.put("[`] Gasaraki VOSTFR+EN [DVDRIP][x264 Jap AC3]-[ALBTRD]", Set.of("gasaraki"));
        esperado.put("[Xanth]_Project_A-ko_Complete_R2JDVDrip_AC3_x264_10b", Set.of("project_ako"));
        esperado.put("Project A-Ko (1986) (BDRip 1488x1080p x265 HEVC x265 FLACx2, AC3x2 2.0x4)(Dual Audio)[sxales]",
            Set.of("project_ako"));
        esperado.put("Project A-ko 2 - Plot of the Daitokuji Financial Group", Set.of("project_ako"));
        esperado.put("Queen Emeraldas", Set.of("queen_emeraldas"));
        esperado.put("[Temuchin]_Queen_Emeraldas_01_[H.264]", Set.of("queen_emeraldas"));
        esperado.put("Project", Set.of());
        esperado.put("Queen", Set.of());
        esperado.forEach((pasta, obras) ->
            assertEquals(obras, gerenciador.idsQueReconhecem(pasta), pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as cinco obras de 26/12/2026 — Last Exile, Fafner, Shangri-La, The Galaxy Railways
     * e Captain Harlock — saem do nome de pasta de lançamento para o contexto certo.
     *
     * <p>INVARIANTES DO DOMÍNIO: o título em japonês também reconhece a obra; Queen Emeraldas, do mesmo
     * universo de Harlock, continua na lore dela; e pedaço de título ("Exile", "Harlock", "Railways") ou outra
     * obra de Leiji Matsumoto (Galaxy Express 999) não escolhe nenhuma destas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a pasta e as obras que a reconheceram.
     */
    @Test
    @DisplayName("Last Exile, Fafner, Shangri-La, Galaxy Railways e Captain Harlock: a pasta leva ao contexto certo")
    void obrasDe26DeDezembroPeloTitulo() {
        Map<String, Set<String>> esperado = new LinkedHashMap<>();
        esperado.put("[Grupo] Last Exile (2003) [BD 1080p][Dual Audio]", Set.of("last_exile"));
        esperado.put("Last_Exile_01_[DVDRip]", Set.of("last_exile"));
        esperado.put("Fafner in the Azure - Dead Aggressor [1080p]", Set.of("fafner"));
        esperado.put("[Grupo] Soukyuu no Fafner - Dead Aggressor (BD)", Set.of("fafner"));
        esperado.put("Shangri-La (2009) [BDRip]", Set.of("shangri_la"));
        esperado.put("[Grupo] Shangri_La - 01", Set.of("shangri_la"));
        esperado.put("The Galaxy Railways [DVDRip]", Set.of("galaxy_railways"));
        esperado.put("Ginga Tetsudou Monogatari", Set.of("galaxy_railways"));
        esperado.put("Space Pirate Captain Harlock (1978)", Set.of("captain_harlock"));
        esperado.put("Uchuu Kaizoku Captain Harlock", Set.of("captain_harlock"));
        esperado.put("Queen Emeraldas", Set.of("queen_emeraldas"));
        esperado.put("Exile", Set.of());
        esperado.put("Harlock", Set.of());
        esperado.put("Railways", Set.of());
        esperado.put("Galaxy Express 999", Set.of());
        esperado.forEach((pasta, obras) ->
            assertEquals(obras, gerenciador.idsQueReconhecem(pasta), pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a continuação e o filme têm elenco próprio; a pasta deles leva à lore deles, e a
     * da série de origem continua levando à dela.
     *
     * <p>INVARIANTES DO DOMÍNIO: cada continuação vence a obra de origem por ter mais palavras no nome; o ano
     * separa o Harlock de 2013 do de 1978, que têm o mesmo título; os nomes são os das pastas de lançamento,
     * inclusive com pontuação no meio ("Gin`yoku", "(Movie)"); e Blood-C sem subtítulo, a série de TV, não é
     * reconhecida como o filme.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a pasta e as obras que a reconheceram.
     */
    @Test
    @DisplayName("Continuações e filmes de Last Exile, Fafner, Galaxy Railways e Harlock não caem na lore da série")
    void continuacoesEFilmesDe27DeDezembroPeloTitulo() {
        Map<String, Set<String>> esperado = new LinkedHashMap<>();
        esperado.put("Last Exile - Gin`yoku no Fam [BD JP, 1080p, HEVC x265 10-bit, FLAC] [DEXA]", Set.of("last_exile_fam"));
        esperado.put("[Grupo] Last Exile Fam The Silver Wing", Set.of("last_exile_fam"));
        esperado.put("[Grupo] Last Exile - Fam The Silver Wing [1080p]", Set.of("last_exile_fam"));
        esperado.put("[Grupo] LAST EXILE [Ma10p_1080p]", Set.of("last_exile"));
        esperado.put("[Grupo][Soukyuu_no_Fafner_Exodus][1080P][BDRIP]", Set.of("fafner_exodus"));
        esperado.put("Fafner in the Azure - Dead Aggressor - Exodus", Set.of("fafner_exodus"));
        esperado.put("Fafner in the Azure - Dead Aggressor", Set.of("fafner"));
        esperado.put("The Galaxy Railways II", Set.of("galaxy_railways_ii"));
        esperado.put("Ginga Tetsudou Monogatari - Eien he no Bunkiten", Set.of("galaxy_railways_ii"));
        esperado.put("[Grupo] The Galaxy Railways", Set.of("galaxy_railways"));
        esperado.put("The Galaxy Railways - A Letter from the Abandoned Planet", Set.of("galaxy_railways_filme"));
        esperado.put("The Galaxy Railways Movie (2006)", Set.of("galaxy_railways_filme"));
        esperado.put("Space Pirate Captain Herlock - Outside Legend - The Endless Odyssey", Set.of("harlock_endless_odyssey"));
        esperado.put("Space Pirate Captain Harlock - The Endless Odyssey", Set.of("harlock_endless_odyssey"));
        esperado.put("Space Pirate Captain Harlock (2013) [BD 1080p]", Set.of("harlock_2013"));
        esperado.put("Harlock Space Pirate", Set.of("harlock_2013"));
        esperado.put("[Grupo] Space Pirate Captain Harlock (DVD, 480p)", Set.of("captain_harlock"));
        esperado.put("Arcadia of My Youth (1982)", Set.of("arcadia_of_my_youth"));
        esperado.put("Captain Harlock - Arcadia of My Youth", Set.of("arcadia_of_my_youth"));
        esperado.put("[Grupo] Blood-C (Movie) The Last Dark", Set.of("blood_c_last_dark"));
        esperado.put("Blood-C The Last Dark (2012)", Set.of("blood_c_last_dark"));
        esperado.put("Blood-C", Set.of());
        esperado.put("Arcadia", Set.of());
        esperado.put("Exodus", Set.of());
        esperado.forEach((pasta, obras) ->
            assertEquals(obras, gerenciador.idsQueReconhecem(pasta), pasta));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: Legend of the Galactic Heroes tem duas versões com o mesmo título; a pasta de 1988 (OVA,
     * filmes e Gaiden) leva à lore de 1988, e a de 2018 leva à de Die Neue These.
     *
     * <p>INVARIANTES DO DOMÍNIO: "Die Neue These", o ano 2018 ou o nome japonês da temporada vencem o título comum; o
     * título sem nada disso é a obra de 1988; "Galaxy Heroes", como o Paulo escreve, vale igual a "Galactic Heroes"
     * dentro do título inteiro; e pedaço solto do nome ("Golden Wings", "Gaiden") não reconhece obra nenhuma.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a mensagem traz a pasta e as obras que a reconheceram.
     */
    @Test
    @DisplayName("Legend of the Galactic Heroes: a de 1988 e a Die Neue These não se confundem")
    void legendOfTheGalacticHeroesSeparaAsDuasVersoes() {
        Map<String, Set<String>> esperado = new LinkedHashMap<>();
        esperado.put("[Grupo] Legend of the Galactic Heroes (1988) [BD 1080p]", Set.of("logh"));
        esperado.put("Legend of the Galaxy Heroes", Set.of("logh"));
        esperado.put("[Grupo] Ginga Eiyuu Densetsu - OVA", Set.of("logh"));
        esperado.put("Legend of the Galactic Heroes Gaiden", Set.of("logh"));
        esperado.put("Legend of the Galactic Heroes - My Conquest is the Sea of Stars", Set.of("logh"));
        esperado.put("Legend of the Galactic Heroes - Golden Wings", Set.of("logh"));
        esperado.put("Ginga Eiyuu Densetsu - Arata Naru Tatakai no Overture", Set.of("logh"));
        esperado.put("[Grupo] LoGH [DVD]", Set.of("logh"));
        esperado.put("[Grupo] Legend of the Galactic Heroes - Die Neue These [1080p]", Set.of("logh_die_neue_these"));
        esperado.put("Legend of the Galaxy Heroes (2018)", Set.of("logh_die_neue_these"));
        esperado.put("Legend of the Galactic Heroes - Die Neue These Second", Set.of("logh_die_neue_these"));
        esperado.put("Ginga Eiyuu Densetsu - Die Neue These - Kaikou", Set.of("logh_die_neue_these"));
        esperado.put("Ginga Eiyuu Densetsu Seiran", Set.of("logh_die_neue_these"));
        esperado.put("Ginga Eiyuu Densetsu Gekitotsu", Set.of("logh_die_neue_these"));
        esperado.put("Ginga Eiyuu Densetsu Sakubou", Set.of("logh_die_neue_these"));
        esperado.put("Golden Wings", Set.of());
        esperado.put("Galaxy Heroes", Set.of());
        esperado.put("Gaiden", Set.of());
        esperado.forEach((pasta, obras) ->
            assertEquals(obras, gerenciador.idsQueReconhecem(pasta), pasta));
    }
}

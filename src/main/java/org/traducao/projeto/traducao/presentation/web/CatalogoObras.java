package org.traducao.projeto.traducao.presentation.web;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * PROPÓSITO DE NEGÓCIO: metadados de APRESENTAÇÃO das obras no seletor de contexto —
 * a qual franquia cada obra pertence (para agrupar com {@code <optgroup>}), a ordem
 * cronológica dentro do grupo e o rótulo padronizado do grupo Gundam. Resolve o
 * problema do select alfabético que enterrava, por exemplo, o Zeta no meio de 18
 * "Mobile Suit...".
 *
 * <p>INVARIANTES DO DOMÍNIO: opera só sobre {@code id}/nome (String) — sem dependência
 * da fatia {@code contexto}; grupo por palavra-chave no nome; ordem por {@code id}; a
 * padronização Gundam é um transform de EXIBIÇÃO (não renomeia o contexto).
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem palavra-chave conhecida vira título solto
 * (grupo vazio); {@code id} sem ordem cadastrada vai para o fim do grupo
 * ({@link Integer#MAX_VALUE}); nome/id nulos são tratados como vazios.
 */
@Component
public class CatalogoObras {

    /** Franquias reconhecidas por palavra-chave no nome, na ordem de verificação. */
    private static final List<Map.Entry<String, String>> GRUPOS_POR_PALAVRA = List.of(
        // "Gundam SEED" ANTES de "Gundam": a Cosmic Era (SEED) tem submenu próprio.
        // Todos os títulos SEED contêm a substring "Gundam SEED" no nome de exibição.
        Map.entry("Gundam SEED", "Gundam SEED"),
        // Reconguista in G (Regild Century) também tem submenu próprio — antes de "Gundam".
        Map.entry("Reconguista", "Gundam Reconguista in G"),
        Map.entry("Gundam", "Gundam"),
        Map.entry("Macross", "Macross"),
        Map.entry("Evangelion", "Evangelion"),
        Map.entry("DanMachi", "DanMachi"),
        Map.entry("Sidonia", "Knights of Sidonia"),
        // Break Blade (título comum JP) e Broken Blade (título EN dos 6 filmes) — mesma franquia.
        Map.entry("Break Blade", "Break Blade"),
        Map.entry("Broken Blade", "Break Blade"),
        Map.entry("Gall Force", "Gall Force"),
        Map.entry("Code Geass", "Code Geass"),
        Map.entry("Sword Art Online", "Sword Art Online")
    );

    /**
     * Rótulo de exibição com o ANO da era (UC/CE/RC) na frente, para o select sair em
     * ordem cronológica legível. UC = Universal Century; C.E. = Cosmic Era (SEED, submenu
     * próprio); RC = Regild Century (Reconguista, fora da UC). Os ids IGLOO/Thunderbolt
     * são o contrato de nome para quando a lore deles for criada.
     */
    private static final Map<String, String> NOME_GUNDAM_PADRONIZADO = Map.ofEntries(
        // Universal Century (UC) — grupo "Gundam"
        Map.entry("gundam_origin", "UC 0068 - Mobile Suit Gundam: The Origin"),
        Map.entry("gundam_0079", "UC 0079 - Mobile Suit Gundam (0079)"),
        Map.entry("gundam_08ms", "UC 0079 - Mobile Suit Gundam: The 08th MS Team"),
        Map.entry("gundam_ms_igloo", "UC 0079 - Mobile Suit Gundam MS IGLOO"),
        Map.entry("gundam_ms_igloo_2", "UC 0079 - Mobile Suit Gundam MS IGLOO 2: Gravity Front"),
        Map.entry("gundam_thunderbolt", "UC 0079 - Mobile Suit Gundam Thunderbolt"),
        Map.entry("gundam_thunderbolt_bandit", "UC 0079 - Mobile Suit Gundam Thunderbolt: Bandit Flower"),
        Map.entry("gundam_0080", "UC 0079 - Mobile Suit Gundam 0080: War in the Pocket"),
        Map.entry("gundam_0083", "UC 0083 - Mobile Suit Gundam 0083: Stardust Memory"),
        Map.entry("gundam_zeta", "UC 0087 - Mobile Suit Zeta Gundam"),
        Map.entry("gundam_zz", "UC 0088 - Mobile Suit Gundam ZZ"),
        Map.entry("gundam_cca", "UC 0093 - Mobile Suit Gundam: Char's Counterattack"),
        Map.entry("gundam_unicorn", "UC 0096 - Mobile Suit Gundam Unicorn"),
        Map.entry("gundam_nt", "UC 0097 - Mobile Suit Gundam Narrative"),
        Map.entry("gundam_hathaway", "UC 0105 - Mobile Suit Gundam Hathaway"),
        Map.entry("gundam_f91", "UC 0123 - Mobile Suit Gundam F91"),
        Map.entry("gundam_victory", "UC 0153 - Mobile Suit Victory Gundam"),
        // After Colony (A.C.) — Gundam Wing: a série TV (24/12/2026) e o filme Endless Waltz (12/12/2026).
        Map.entry("gundam_wing", "A.C. 195 - Mobile Suit Gundam Wing"),
        Map.entry("gundam_endless_waltz", "A.C. 196 - Mobile Suit Gundam Wing: Endless Waltz"),
        // Anno Domini (A.D.) — Gundam 00, as duas temporadas num contexto só (13/12/2026).
        Map.entry("gundam_00", "A.D. 2307 - Mobile Suit Gundam 00"),
        // Post Disaster (P.D.) — Iron-Blooded Orphans, as duas temporadas num contexto só (24/12/2026).
        Map.entry("gundam_ibo", "P.D. 323 - Mobile Suit Gundam: Iron-Blooded Orphans"),
        // Especiais (10/12/2026): fecham o grupo "Gundam". O Evolve tem 15 curtas de universos
        // diferentes e o Light of Life percorre a UC inteira — nenhum dos dois tem um ano só.
        Map.entry("gundam_evolve", "Especial - Gundam Evolve (15 curtas em CG)"),
        Map.entry("gundam_light_of_life", "Especial - Mobile Suit Gundam: The Light of Life"),
        // Regild Century (RC) — grupo "Gundam Reconguista in G" (TV + 5 filmes).
        // Contrato p/ lore: ids gundam_greco_1..5, nome contendo "Reconguista".
        Map.entry("gundam_greco", "RC 1014 - Reconguista in G (Série TV)"),
        Map.entry("gundam_greco_1", "RC 1014 - Reconguista in G I: Go! Core Fighter"),
        Map.entry("gundam_greco_2", "RC 1014 - Reconguista in G II: Bellri's Fierce Charge"),
        Map.entry("gundam_greco_3", "RC 1014 - Reconguista in G III: Legacy from Space"),
        Map.entry("gundam_greco_4", "RC 1014 - Reconguista in G IV: Love That Cries Out in Battle"),
        Map.entry("gundam_greco_5", "RC 1014 - Reconguista in G V: Crossing the Line"),
        // Cosmic Era (CE) — grupo "Gundam SEED"
        Map.entry("gundam_seed", "C.E. 71 - Mobile Suit Gundam SEED"),
        Map.entry("gundam_seed_astray", "C.E. 71 - Mobile Suit Gundam SEED MSV Astray (Side Story)"),
        Map.entry("gundam_seed_destiny", "C.E. 73 - Mobile Suit Gundam SEED Destiny"),
        Map.entry("gundam_seed_stargazer", "C.E. 73 - Mobile Suit Gundam SEED C.E. 73: Stargazer"),
        Map.entry("gundam_seed_freedom", "C.E. 75 - Mobile Suit Gundam SEED Freedom")
    );

    /** Ordem cronológica (release) dentro de cada grupo — id na sequência final desejada. */
    private static final List<String> ORDEM_CRONOLOGICA = List.of(
        // Gundam — Universal Century (UC), ordem cronológica; Reconguista (RC) ao fim.
        // gundam_ms_igloo/gundam_thunderbolt: slots reservados (UC 0079), lore pendente.
        "gundam_origin", "gundam_0079", "gundam_08ms",
        "gundam_ms_igloo", "gundam_ms_igloo_2",
        "gundam_thunderbolt", "gundam_thunderbolt_bandit",
        "gundam_0080", "gundam_0083", "gundam_zeta", "gundam_zz", "gundam_cca",
        "gundam_unicorn", "gundam_nt", "gundam_hathaway", "gundam_f91", "gundam_victory",
        "gundam_wing", "gundam_endless_waltz", "gundam_00", "gundam_ibo",
        "gundam_evolve", "gundam_light_of_life",
        // Gundam Reconguista in G — Regild Century (RC), submenu próprio (TV + 5 filmes)
        "gundam_greco", "gundam_greco_1", "gundam_greco_2", "gundam_greco_3",
        "gundam_greco_4", "gundam_greco_5",
        // Gundam SEED — Cosmic Era (CE), submenu próprio
        "gundam_seed", "gundam_seed_astray", "gundam_seed_destiny",
        "gundam_seed_stargazer", "gundam_seed_freedom",
        // DanMachi
        "danmachi", "danmachi_s1", "danmachi_so", "danmachi_s2", "danmachi_movie",
        "danmachi_s3", "danmachi_s4", "danmachi_s5",
        // Evangelion
        "evangelion_tv", "evangelion_dr", "evangelion_eoe", "evangelion_111", "evangelion_222", "evangelion_333", "evangelion_3010",
        // Knights of Sidonia
        "sidonia", "sidonia_movie",
        // Macross
        "macross_anime", "macross_filme1", "macross_dyrl", "macross_filme2", "macross_2",
        "macross_plus", "macross_7", "macross_7_encore", "macross_7_filme", "macross_dynamite_7",
        "macross_7_filmes", "macross_zero", "macross_frontier", "macross_frontier_filme1",
        "macross_frontier_filme2", "macross_frontier_filme3", "macross_frontier_filmes", "macross_delta",
        "macross_delta_filme1", "macross_delta_filme2", "macross_delta_filmes",
        // Break Blade (Broken Blade) — 6 filmes na ordem de lançamento.
        // Contrato: ids break_blade_1..6; nome contendo "Break Blade"
        // (ex.: "Break Blade - Filme 1 - O Tempo do Despertar").
        "break_blade_1", "break_blade_2", "break_blade_3",
        "break_blade_4", "break_blade_5", "break_blade_6",
        // Gall Force: um contexto por continuidade, e não por filme — os três arcos têm elenco e vocabulário
        // diferentes, e dentro de cada arco o elenco é o mesmo.
        "gall_force_espacial", "gall_force_terra", "gall_force_revolution",
        // Code Geass: a história do Lelouch (séries, resumos e Resurrection) num contexto só; Akito e Rozé à parte.
        "code_geass_lelouch", "code_geass_akito", "code_geass_roze",
        // Sword Art Online (25/12/2026): um contexto por parte, na ordem de estreia — a série de 2012 (com o
        // Extra Edition), SAO II, o filme Ordinal Scale, Alicization (com War of Underworld) e os filmes Progressive.
        "sword_art_online", "sword_art_online_ii", "sword_art_online_ordinal_scale",
        "sword_art_online_alicization", "sword_art_online_progressive",
        // Títulos solos (ordem interna irrelevante — cada um é uma opção única).
        // megazone_23: um contexto só para os três OVAs (Part I, Part II e III), mesma lore.
        // patlabor_early_days: um contexto só para os sete OVAs (Early Days), mesma lore.
        // interstella_5555: o filme musical do Daft Punk; under_the_dog: o OVA de 2016.
        // kabaneri: a série, os dois resumos e o filme The Battle of Unato num contexto só, mesma lore.
        // kill_la_kill (série + OVA), gurren_lagann (série + os filmes Gurren-hen e Lagann-hen) e
        // mahou_shoujo_asuka (série de 2019): um contexto por obra, 24/12/2026.
        // gasaraki (série de 1998), project_ako (o filme de 1986, os OVAs e o Versus, mesma lore) e
        // queen_emeraldas (os quatro OVAs): um contexto por obra, 25/12/2026.
        // last_exile (2003), fafner (Dead Aggressor, 2004), shangri_la (2009), galaxy_railways (2003) e
        // captain_harlock (a série de TV de 1978): um contexto por obra, 26/12/2026.
        // As continuações e os filmes delas têm elenco próprio, por isso contexto próprio, 27/12/2026.
        "eight_six", "guilty_crown", "megazone_23", "patlabor_early_days",
        "interstella_5555", "under_the_dog", "kabaneri",
        "kill_la_kill", "gurren_lagann", "mahou_shoujo_asuka",
        "gasaraki", "project_ako", "queen_emeraldas",
        "last_exile", "last_exile_fam", "fafner", "fafner_exodus", "shangri_la",
        "galaxy_railways", "galaxy_railways_ii", "galaxy_railways_filme",
        "captain_harlock", "arcadia_of_my_youth", "harlock_endless_odyssey", "harlock_2013",
        "blood_c_last_dark",
        // Legend of the Galactic Heroes: a de 1988 (OVA, filmes e Gaiden) e a releitura de 2018, 27/12/2026.
        "logh", "logh_die_neue_these"
    );

    private static final Map<String, Integer> ORDEM_POR_ID = new HashMap<>();
    static {
        for (int i = 0; i < ORDEM_CRONOLOGICA.size(); i++) {
            ORDEM_POR_ID.put(ORDEM_CRONOLOGICA.get(i), i);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: os ids que esta tabela conhece, na ordem cronológica cadastrada.
     *
     * <p>INVARIANTES DO DOMÍNIO: existe para a catraca poder conferir a lista contra os
     * provedores VIVOS. Alguns ids aqui não têm contexto de lore — são slots reservados com
     * lore pendente, e a única coisa que registrava isso eram comentários no meio da lista,
     * que nenhum teste lê. Expor a lista é o que transforma essa dívida em algo verificável.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: devolve a lista imutável; nunca nula.
     */
    public List<String> idsCadastrados() {
        return ORDEM_CRONOLOGICA;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a franquia da obra, para virar o rótulo do {@code <optgroup>}.
     * <p>INVARIANTES DO DOMÍNIO: primeira palavra-chave encontrada no nome vence; obras sem
     * franquia conhecida (86, Guilty Crown, Megazone 23, Patlabor Early Days, Interstella 5555,
     * Under the Dog, Kabaneri, Kill la Kill, Gurren Lagann, Magical Girl Spec-Ops Asuka,
     * Gasaraki, Project A-Ko, Queen Emeraldas, Last Exile, Fafner, Shangri-La, The Galaxy Railways,
     * Captain Harlock e as continuações e filmes deles, Blood-C: The Last Dark, Legend of the Galactic Heroes) devolvem string vazia (viram opção solta).
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome nulo/vazio devolve "".
     */
    public String grupo(String nome) {
        if (nome == null || nome.isBlank()) {
            return "";
        }
        for (Map.Entry<String, String> par : GRUPOS_POR_PALAVRA) {
            if (nome.contains(par.getKey())) {
                return par.getValue();
            }
        }
        return "";
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o rótulo de exibição — para as obras Gundam, prefixa o ano da
     * era ("UC 0087 - ...", "C.E. 71 - ...", "RC 1014 - ...") para o select sair legível em
     * ordem cronológica; demais obras mantêm o nome original.
     * <p>INVARIANTES DO DOMÍNIO: transform apenas visual; não altera o contexto nem o id.
     * <p>COMPORTAMENTO EM CASO DE FALHA: id sem padronização devolve {@code nomeOriginal}.
     */
    public String nomePadronizado(String id, String nomeOriginal) {
        if (id == null) {
            return nomeOriginal;
        }
        return NOME_GUNDAM_PADRONIZADO.getOrDefault(id, nomeOriginal);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: posição cronológica da obra dentro do grupo, para ordenar as
     * opções do {@code <optgroup>}.
     * <p>INVARIANTES DO DOMÍNIO: menor valor aparece antes; ids na tabela seguem a ordem
     * de lançamento revisada.
     * <p>COMPORTAMENTO EM CASO DE FALHA: id nulo ou não cadastrado vai para o fim
     * ({@link Integer#MAX_VALUE}).
     */
    public int ordem(String id) {
        if (id == null) {
            return Integer.MAX_VALUE;
        }
        return ORDEM_POR_ID.getOrDefault(id, Integer.MAX_VALUE);
    }
}

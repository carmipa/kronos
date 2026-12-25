package org.traducao.projeto.traducao.presentation.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: fixa o agrupamento por franquia, a ordem cronológica e a
 * padronização Gundam do seletor de obras, cobrindo os casos "fujões" que a ordenação
 * alfabética separava (Reconguista, The Super Dimension Fortress Macross).
 *
 * <p>INVARIANTES DO DOMÍNIO: grupo por palavra-chave; título solo tem grupo vazio; ordem
 * de lançamento dentro do grupo; padronização só de exibição.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: qualquer desvio de grupo, ordem ou rótulo reprova.
 */
class CatalogoObrasTest {

    private final CatalogoObras catalogo = new CatalogoObras();

    @Test
    @DisplayName("grupo: Gundam e Macross capturam ate os fujoes da ordem alfabetica")
    void grupoCapturaFujoes() {
        assertEquals("Gundam", catalogo.grupo("Mobile Suit Gundam Unicorn"));
        assertEquals("Gundam", catalogo.grupo("Mobile Suit Zeta Gundam"));
        assertEquals("Macross", catalogo.grupo("The Super Dimension Fortress Macross"));
        assertEquals("Macross", catalogo.grupo("Macross Plus"));
        assertEquals("DanMachi", catalogo.grupo("DanMachi (Season 1)"));
        assertEquals("Evangelion", catalogo.grupo("Evangelion (Série TV Clássica)"));
        assertEquals("Knights of Sidonia", catalogo.grupo("Knights of Sidonia"));
    }

    @Test
    @DisplayName("grupo: titulos solos (86, Guilty Crown) tem grupo vazio")
    void tituloSoloSemGrupo() {
        assertEquals("", catalogo.grupo("86 (Eighty-Six)"));
        assertEquals("", catalogo.grupo("Guilty Crown"));
        assertEquals("", catalogo.grupo(null));
    }

    @Test
    @DisplayName("nomePadronizado: Gundam ganha prefixo de ano UC/CE; demais mantem original")
    void nomePadronizadoGundam() {
        assertEquals("UC 0087 - Mobile Suit Zeta Gundam",
            catalogo.nomePadronizado("gundam_zeta", "Mobile Suit Zeta Gundam"));
        assertEquals("UC 0088 - Mobile Suit Gundam ZZ",
            catalogo.nomePadronizado("gundam_zz", "Mobile Suit Gundam ZZ"));
        assertEquals("C.E. 71 - Mobile Suit Gundam SEED",
            catalogo.nomePadronizado("gundam_seed", "Mobile Suit Gundam SEED"));
        // Nao-Gundam mantem o nome original.
        assertEquals("Macross Plus", catalogo.nomePadronizado("macross_plus", "Macross Plus"));
        assertEquals("86 (Eighty-Six)", catalogo.nomePadronizado("eight_six", "86 (Eighty-Six)"));
    }

    @Test
    @DisplayName("grupo: Cosmic Era (SEED) vai para o submenu 'Gundam SEED', UC continua 'Gundam'")
    void seedTemSubmenuProprio() {
        assertEquals("Gundam SEED", catalogo.grupo("Mobile Suit Gundam SEED"));
        assertEquals("Gundam SEED", catalogo.grupo("Mobile Suit Gundam SEED Destiny"));
        assertEquals("Gundam SEED", catalogo.grupo("Mobile Suit Gundam SEED MSV Astray (Mangá/Side Story)"));
        // Universal Century permanece no grupo Gundam.
        assertEquals("Gundam", catalogo.grupo("Mobile Suit Gundam Unicorn"));
        assertEquals("Gundam", catalogo.grupo("Mobile Suit Gundam: The Origin"));
        // Ordem: SEED em ordem CE; UC com Origin antes de 0079.
        assertTrue(catalogo.ordem("gundam_origin") < catalogo.ordem("gundam_0079"));
        assertTrue(catalogo.ordem("gundam_seed") < catalogo.ordem("gundam_seed_destiny"));
        assertTrue(catalogo.ordem("gundam_seed_destiny") < catalogo.ordem("gundam_seed_freedom"));
    }

    @Test
    @DisplayName("grupo: Reconguista in G (Regild Century) tem submenu proprio, fora da UC")
    void reconguistaTemSubmenuProprio() {
        assertEquals("Gundam Reconguista in G", catalogo.grupo("Gundam: Reconguista in G"));
        assertEquals("Gundam Reconguista in G",
            catalogo.grupo("Gundam Reconguista in G I: Go! Core Fighter"));
        // TV antes dos 5 filmes; filmes I->V em ordem.
        assertTrue(catalogo.ordem("gundam_greco") < catalogo.ordem("gundam_greco_1"));
        assertTrue(catalogo.ordem("gundam_greco_1") < catalogo.ordem("gundam_greco_5"));
    }

    @Test
    @DisplayName("ordem: cronologica de lancamento dentro do grupo (Zeta antes de ZZ antes de CCA)")
    void ordemCronologica() {
        assertTrue(catalogo.ordem("gundam_0079") < catalogo.ordem("gundam_zeta"));
        assertTrue(catalogo.ordem("gundam_zeta") < catalogo.ordem("gundam_zz"));
        assertTrue(catalogo.ordem("gundam_zz") < catalogo.ordem("gundam_cca"));
        assertEquals(Integer.MAX_VALUE, catalogo.ordem("id_inexistente"));
        assertEquals(Integer.MAX_VALUE, catalogo.ordem(null));
    }

    @Test
    @DisplayName("Break Blade: grupo por 'Break Blade'/'Broken Blade' e os 6 filmes ordenados 1->6")
    void breakBladeGrupoEOrdem() {
        assertEquals("Break Blade", catalogo.grupo("Break Blade - Filme 1 - O Tempo do Despertar"));
        assertEquals("Break Blade", catalogo.grupo("Broken Blade Movie 6: Fortress of Lamentation"));
        // Os 6 filmes reservados saem em ordem de lançamento crescente.
        assertTrue(catalogo.ordem("break_blade_1") < catalogo.ordem("break_blade_2"));
        assertTrue(catalogo.ordem("break_blade_2") < catalogo.ordem("break_blade_3"));
        assertTrue(catalogo.ordem("break_blade_3") < catalogo.ordem("break_blade_4"));
        assertTrue(catalogo.ordem("break_blade_4") < catalogo.ordem("break_blade_5"));
        assertTrue(catalogo.ordem("break_blade_5") < catalogo.ordem("break_blade_6"));
    }

    @Test
    @DisplayName("Gall Force e Code Geass: um grupo para cada franquia, na ordem da historia")
    void gallForceECodeGeassGrupoEOrdem() {
        assertEquals("Gall Force", catalogo.grupo("Gall Force - Arco da Terra (Rhea, Earth Chapter e New Era)"));
        assertEquals("Gall Force", catalogo.grupo("Gall Force: The Revolution"));
        assertEquals("Code Geass", catalogo.grupo("Code Geass - Akito the Exiled"));
        assertEquals("Gundam", catalogo.grupo("Mobile Suit Gundam Unicorn"));
        assertTrue(catalogo.ordem("gall_force_espacial") < catalogo.ordem("gall_force_terra"));
        assertTrue(catalogo.ordem("gall_force_terra") < catalogo.ordem("gall_force_revolution"));
        assertTrue(catalogo.ordem("code_geass_lelouch") < catalogo.ordem("code_geass_akito"));
        assertTrue(catalogo.ordem("code_geass_akito") < catalogo.ordem("code_geass_roze"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as cinco lores de Sword Art Online saem no menu num grupo só, na ordem de
     * estreia, para Paulo achar a parte certa sem procurar entre títulos soltos.
     *
     * <p>INVARIANTES DO DOMÍNIO: todo nome de exibição das cinco contém "Sword Art Online"; a ordem é
     * 2012, 2014, 2017 (Ordinal Scale), 2018 (Alicization) e 2021 (Progressive).
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: a asserção nomeia o par fora de ordem ou o grupo errado.
     */
    @Test
    @DisplayName("Sword Art Online: as cinco partes num grupo, na ordem de estreia")
    void swordArtOnlineGrupoEOrdem() {
        assertEquals("Sword Art Online", catalogo.grupo("Sword Art Online (série de 2012 e o Extra Edition)"));
        assertEquals("Sword Art Online", catalogo.grupo("Sword Art Online: Ordinal Scale (filme de 2017)"));
        assertEquals("Sword Art Online", catalogo.grupo(
            "Sword Art Online Progressive (filmes Aria of a Starless Night e Scherzo of Deep Night)"));
        assertTrue(catalogo.ordem("sword_art_online") < catalogo.ordem("sword_art_online_ii"));
        assertTrue(catalogo.ordem("sword_art_online_ii") < catalogo.ordem("sword_art_online_ordinal_scale"));
        assertTrue(catalogo.ordem("sword_art_online_ordinal_scale") < catalogo.ordem("sword_art_online_alicization"));
        assertTrue(catalogo.ordem("sword_art_online_alicization") < catalogo.ordem("sword_art_online_progressive"));
    }
}

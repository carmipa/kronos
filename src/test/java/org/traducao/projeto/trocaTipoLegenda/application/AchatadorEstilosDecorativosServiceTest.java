package org.traducao.projeto.trocaTipoLegenda.application;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.application.ProtecaoCamadasMusicaisService;
import org.traducao.projeto.trocaTipoLegenda.infrastructure.ClassificadorCamadaMusicalLegendaAdapter;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.infrastructure.EscritorLegendaAss;
import org.traducao.projeto.legenda.infrastructure.LeitorLegendaAss;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PROPÓSITO DE NEGÓCIO: caracteriza o achatamento de estilos decorativos usando o
 * leitor/escritor .ass REAIS sobre um cabeçalho fiel ao do Gundam Unicorn (o caso
 * que motivou a correção: a fala "Nós não vimos todo o seu significado" no estilo
 * OPL2/Dash Horizon com {@code \pos}/{@code \fad}).
 *
 * <p>INVARIANTES DO DOMÍNIO: falas de estilo decorativo (fonte ≠ Default) viram
 * Default e perdem o override inicial; diálogo comum e a saída "Karaoke Simples"
 * ficam intactos.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: uma regressão que deixe de reatribuir o estilo
 * ou de remover o {@code \{...\}} inicial reprova o teste com o valor observado.
 */
class AchatadorEstilosDecorativosServiceTest {

    private static final String ASS = String.join("\n",
        "[Script Info]",
        "Title: Teste",
        "ScriptType: v4.00+",
        "PlayResX: 1920",
        "PlayResY: 1080",
        "",
        "[V4+ Styles]",
        "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, "
            + "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, "
            + "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
        "Style: Default,Gandhi Sans,70,&H00FFFFFF,&H000000FF,&H00020713,&H00000000,-1,0,0,0,"
            + "100,100,0,0,1,2,1,2,0,0,30,1",
        "Style: Sign,Althea,150,&H00FFFFFE,&H000000FF,&H00000000,&H7C1D1D1D,0,0,0,0,"
            + "100,100,0,0,1,0,5,5,10,10,10,1",
        "Style: OPL2,Dash Horizon,130,&H00000000,&HFF363636,&H00FFFFFF,&H00FFFFFF,0,0,0,0,"
            + "100,100,0,0,1,2,0,2,10,10,30,1",
        "Style: Karaoke Simples,Arial,49,&H00FFFFFF,&H000000FF,&H00000000,&H96000000,0,-1,0,0,"
            + "100,100,0,0,1,2,1,8,30,30,20,1",
        "",
        "[Events]",
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
        "Dialogue: 0,0:00:10.00,0:00:12.00,Default,,0,0,0,,Ola mundo",
        "Dialogue: 0,0:01:56.51,0:02:01.68,OPL2,,0,0,0,fx,"
            + "{\\fad(50,200)\\bord0\\c&HFFFFFF&\\1a&H00&\\3c&H000000&\\pos(960,1050)}"
            + "Nós não vimos todo o seu significado",
        "Dialogue: 0,0:03:00.00,0:03:04.00,Sign,,0,0,0,,{\\pos(500,200)}CARTAZ",
        "Dialogue: 0,0:04:00.00,0:04:03.00,Karaoke Simples,,0,0,0,,Romaji da musica",
        "");

    private final LeitorLegendaAss leitor = new LeitorLegendaAss();
    private final EscritorLegendaAss escritor = new EscritorLegendaAss();
    private AchatadorEstilosDecorativosService achatador;

    @BeforeEach
    void setUp() {
        // O achatador não conhece mais o peer `legenda`: recebe a porta. O adaptador real é
        // montado aqui só porque este teste quer o comportamento ponta a ponta; um teste de
        // regra pura pode passar uma classificação fixa, sem levantar o peer.
        DetectorEfeitoKaraokeService detector = new DetectorEfeitoKaraokeService();
        achatador = new AchatadorEstilosDecorativosService(
            new AuditoriaFontesService(),
            new ClassificadorCamadaMusicalLegendaAdapter(detector, new ProtecaoCamadasMusicaisService(detector)));
    }

    @Test
    @DisplayName("acha estilos decorativos (OPL2/Sign) e reatribui ao Default sem override inicial")
    void achataDecorativosParaDefault(@TempDir Path dir) throws IOException {
        DocumentoLegenda doc = lerAss(dir);

        AchatadorEstilosDecorativosService.Resultado r = achatador.achatar(doc);

        assertTrue(r.houveAchatamento(), "deveria ter achatado ao menos uma fala");
        assertEquals(2, r.falasAchatadas(), "OPL2 e Sign devem ser achatados; Default e Karaoke Simples não");
        assertTrue(r.estilosDecorativos().contains("OPL2"));
        assertTrue(r.estilosDecorativos().contains("Sign"));

        EventoLegenda opl2 = r.documento().eventos().get(1);
        assertEquals("Default", opl2.estilo(), "estilo OPL2 deve virar Default");
        assertEquals("Nós não vimos todo o seu significado", opl2.texto(),
            "o bloco {\\fad...\\pos...} inicial deve ser removido, preservando o texto");
        assertTrue(opl2.prefixo().contains(",Default,"), "a coluna Style do prefixo deve ser Default");
        assertFalse(opl2.prefixo().contains("OPL2"), "não pode sobrar OPL2 no prefixo");

        EventoLegenda sign = r.documento().eventos().get(2);
        assertEquals("Default", sign.estilo());
        assertEquals("CARTAZ", sign.texto());
    }

    @Test
    @DisplayName("preserva diálogo comum e a saída protegida Karaoke Simples")
    void preservaDialogoEKaraokeSimples(@TempDir Path dir) throws IOException {
        DocumentoLegenda doc = lerAss(dir);

        AchatadorEstilosDecorativosService.Resultado r = achatador.achatar(doc);

        EventoLegenda dialogo = r.documento().eventos().get(0);
        assertEquals("Default", dialogo.estilo());
        assertEquals("Ola mundo", dialogo.texto(), "diálogo comum não deve ser tocado");

        EventoLegenda karaoke = r.documento().eventos().get(3);
        assertEquals("Karaoke Simples", karaoke.estilo(), "a saída Karaoke Simples é protegida");
        assertEquals("Romaji da musica", karaoke.texto());
    }

    @Test
    @DisplayName("a legenda regravada tem a fala OPL2 sem estilo decorativo nem override")
    void regravaSemFrescura(@TempDir Path dir) throws IOException {
        DocumentoLegenda doc = lerAss(dir);

        AchatadorEstilosDecorativosService.Resultado r = achatador.achatar(doc);
        Path saida = dir.resolve("saida.ass");
        escritor.escrever(saida, r.documento());
        String texto = Files.readString(saida, StandardCharsets.UTF_8);

        assertTrue(texto.contains(
                "Dialogue: 0,0:01:56.51,0:02:01.68,Default,,0,0,0,fx,Nós não vimos todo o seu significado"),
            "a linha OPL2 regravada deve estar em Default e sem o bloco {...}");
    }

    @Test
    @DisplayName("romaji NÃO é achatado, mesmo com fonte própria — e o letreiro comum continua sendo")
    void naoAchataRomajiMasContinuaAchatandoLetreiro(@TempDir Path dir) throws IOException {
        DocumentoLegenda doc = lerKaraoke(dir);

        AchatadorEstilosDecorativosService.Resultado r = achatador.achatar(doc);

        EventoLegenda romaji = r.documento().eventos().get(1);
        assertEquals("OP_S2_roma", romaji.estilo(),
            "achatar o romaji o joga no estilo do diálogo: rodapé, em cima da fala, e some a pista "
                + "que separa as duas camadas do karaokê");
        assertTrue(romaji.prefixo().contains(",OP_S2_roma,"), "o prefixo do romaji deve ficar intacto");
        assertFalse(r.estilosDecorativos().contains("OP_S2_roma"));

        EventoLegenda letreiro = r.documento().eventos().get(3);
        assertEquals("Default", letreiro.estilo(), "letreiro comum continua sendo achatado");
        assertTrue(r.estilosDecorativos().contains("Sign"));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o arquivo achatado tem de DIZER que foi achatado e o
     * que existia antes.
     *
     * <p>O PREJUÍZO: auditado o acervo em 07/08/2026, o Gundam 0080 tinha
     * {@code Default 226 · Signs 150 · OP 21} na origem e {@code Default 397} na
     * saída. Depois de achatar, nada no arquivo distingue diálogo de letreiro ou
     * música. Foi assim que 18.431 falas foram classificadas como resíduo de
     * tradução numa auditoria quando eram letra de música com o estilo apagado.
     */
    @Test
    @DisplayName("o arquivo achatado registra no cabecalho o que foi colapsado")
    void carimbaNoCabecalho(@TempDir Path dir) throws IOException {
        DocumentoLegenda doc = lerAss(dir);

        String cabecalho = achatador.achatar(doc).documento().cabecalho();

        assertTrue(cabecalho.contains("; KRONOS achatou:"), "o carimbo tem de existir");
        assertTrue(cabecalho.contains("backups/"), "tem de apontar onde esta o original");

        // A asserção olha a LINHA do carimbo, não o cabeçalho inteiro. Procurar
        // "OPL2" no todo passava sozinha: o nome também aparece em [V4+ Styles],
        // e a primeira versão deste teste sobreviveu à mutação que apagava a
        // listagem — mesmo defeito de assertiva larga demais que já custou caro
        // nesta base.
        String linhaEstilos = cabecalho.lines()
            .filter(l -> l.startsWith("; KRONOS estilos originais:"))
            .findFirst()
            .orElse("");
        assertTrue(linhaEstilos.contains("OPL2"),
            "o estilo OPL2 tem de estar NA LINHA do carimbo: [" + linhaEstilos + "]");
        assertTrue(linhaEstilos.contains("Sign"),
            "o estilo Sign tem de estar NA LINHA do carimbo: [" + linhaEstilos + "]");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o carimbo é comentário do formato, não conteúdo.
     * Player e libass ignoram linha iniciada por {@code ;} — o Aegisub usa a mesma
     * convenção no cabeçalho que ele próprio gera.
     */
    @Test
    @DisplayName("o carimbo entra como COMENTARIO, dentro de [Script Info]")
    void carimboEhComentarioNaSecaoCerta(@TempDir Path dir) throws IOException {
        DocumentoLegenda doc = lerAss(dir);

        String cabecalho = achatador.achatar(doc).documento().cabecalho();

        for (String linha : cabecalho.split("\n")) {
            if (linha.contains("KRONOS")) {
                assertTrue(linha.startsWith(";"),
                    "linha do carimbo que nao comeca com ';' vira conteudo para o player: " + linha);
            }
        }
        int scriptInfo = cabecalho.indexOf("[Script Info]");
        int carimbo = cabecalho.indexOf("; KRONOS achatou:");
        int estilos = cabecalho.indexOf("[V4+ Styles]");
        assertTrue(scriptInfo < carimbo && carimbo < estilos,
            "o carimbo tem de ficar DENTRO de [Script Info], nao solto entre secoes");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: achatar duas vezes não pode empilhar carimbo. Sem
     * isto o cabeçalho cresceria a cada execução e o carimbo antigo — já falso —
     * continuaria no arquivo ao lado do novo.
     */
    @Test
    @DisplayName("achatar arquivo que JA tem carimbo substitui, nao empilha")
    void carimboEhIdempotente(@TempDir Path dir) throws IOException {
        // A primeira versão deste teste reachatava o resultado da primeira
        // passada — e um documento já achatado sai por "nada a achatar" ANTES de
        // carimbar, então o caminho da idempotência nunca era exercitado e a
        // mutação que a removia passava verde.
        //
        // O caso real: um arquivo com carimbo antigo que AINDA tem estilo
        // decorativo a achatar — acontece quando a lista de decorativos muda ou
        // quando o operador reprocessa uma pasta com arquivos em estados
        // diferentes.
        Path arquivo = dir.resolve("ja-carimbado.ass");
        String comCarimboAntigo = ASS.replace("[Script Info]", String.join("\n",
            "[Script Info]",
            "; KRONOS achatou: 999 fala(s) para o estilo \"Antigo\"",
            "; KRONOS estilos originais: EstiloQueNaoExisteMais",
            "; KRONOS original preservado em backups/ desta execucao"));
        Files.writeString(arquivo, comCarimboAntigo, StandardCharsets.UTF_8);

        String cabecalho = achatador.achatar(leitor.ler(arquivo)).documento().cabecalho();

        int ocorrencias = cabecalho.split("; KRONOS achatou:", -1).length - 1;
        assertEquals(1, ocorrencias,
            "o cabecalho ficou com " + ocorrencias + " carimbos; o antigo tinha de ser substituido");
        assertFalse(cabecalho.contains("EstiloQueNaoExisteMais"),
            "o carimbo ANTIGO ficou no arquivo ao lado do novo, afirmando algo que nao e mais verdade");
        assertFalse(cabecalho.contains("999 fala(s)"),
            "a contagem antiga sobreviveu e agora mente sobre o arquivo");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: sem estilo {@code Default} no cabeçalho, quem vira base do
     * achatamento é o estilo que mais OCUPA A TELA — nunca o que tem mais linhas.
     *
     * <p>O PREJUÍZO: o critério antigo era "estilo mais frequente", e o logo de abertura
     * do Zeta Gundam é animado quadro a quadro: 297 eventos de {@code Zeta Episode Title},
     * 0,04 s cada. Nos episódios 1, 8 e 14 esses quadros superavam as 205/291/275 falas do
     * episódio, a decoração ganhava a votação e o achatamento rodava AO CONTRÁRIO — o
     * diálogo inteiro ia parar no estilo do letreiro (corpo 100, contorno 0, sombra 0,
     * cinza), ilegível sobre cena clara. Nos outros 47 episódios escapou por uma linha: no
     * episódio 2 foram 298 falas contra 297 quadros.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: uma regressão que volte a contar eventos elege
     * {@code Zeta Episode Title} (5 quadros contra 3 falas) e o teste reprova mostrando o
     * estilo em que cada linha parou.
     */
    @Test
    @DisplayName("sem Default, a base e' o estilo com mais TEMPO DE TELA, nao o mais numeroso")
    void baseEhOEstiloComMaisTempoDeTela(@TempDir Path dir) throws IOException {
        // Fiel ao Zeta: nao existe estilo "Default"; o diálogo tem MENOS linhas (3) que a
        // animação do logo (5 quadros), mas 9 s de tela contra 0,20 s.
        String ass = String.join("\n",
            "[Script Info]",
            "ScriptType: v4.00+",
            "",
            "[V4+ Styles]",
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, "
                + "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, "
                + "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
            "Style: Dialogue,VnBook-Antiqua,75,&H00FFFFFF,&H000000FF,&H0007071A,&HDC060618,0,0,0,0,"
                + "95,100,0,0,1,3.6,1.8,2,56,56,50,1",
            "Style: Zeta Episode Title,Arial,100,&H00DDDBDB,&H000000FF,&H00000000,&H00000000,0,0,0,0,"
                + "100,100,2,0,1,0,0,2,10,10,45,1",
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: 0,0:00:02.31,0:00:02.35,Zeta Episode Title,,0,0,0,,{\\fs130\\pos(-178,570)}Mobile Suit",
            "Dialogue: 0,0:00:02.35,0:00:02.39,Zeta Episode Title,,0,0,0,,{\\fs130\\pos(-146,570)}Mobile Suit",
            "Dialogue: 0,0:00:02.39,0:00:02.43,Zeta Episode Title,,0,0,0,,{\\fs130\\pos(-130,570)}Mobile Suit",
            "Dialogue: 0,0:00:02.43,0:00:02.47,Zeta Episode Title,,0,0,0,,{\\fs150\\pos(1424,972)}Gundam",
            "Dialogue: 0,0:00:02.47,0:00:02.51,Zeta Episode Title,,0,0,0,,{\\fs150\\pos(1420,970)}Gundam",
            "Dialogue: 0,0:02:10.20,0:02:13.20,Dialogue,,0,0,0,,Tenente Apolly. Como vai?",
            "Dialogue: 0,0:02:13.20,0:02:16.20,Dialogue,,0,0,0,,Ele esta louco?!",
            "Dialogue: 0,0:02:16.20,0:02:19.20,Dialogue,,0,0,0,,Voce nao precisa da permissao de ninguem.",
            "");
        Path arquivo = dir.resolve("zeta.ass");
        Files.writeString(arquivo, ass, StandardCharsets.UTF_8);

        AchatadorEstilosDecorativosService.Resultado r = achatador.achatar(leitor.ler(arquivo));

        for (EventoLegenda evento : r.documento().eventos()) {
            assertEquals("Dialogue", evento.estilo(),
                "a fala [" + evento.texto() + "] parou no estilo \"" + evento.estilo()
                    + "\"; a base tinha de ser \"Dialogue\", que ocupa 9 s de tela contra 0,20 s"
                    + " dos 5 quadros do logo");
        }
        assertTrue(r.estilosDecorativos().contains("Zeta Episode Title"),
            "os quadros do logo e' que deveriam ter sido achatados, nao o dialogo");
        assertEquals("Tenente Apolly. Como vai?", r.documento().eventos().get(5).texto(),
            "dialogo que ja' esta' na base nao pode ser tocado");
        assertEquals("Mobile Suit", r.documento().eventos().get(0).texto(),
            "o quadro do logo perde o \\pos e o \\fs ao ser achatado");
    }

    /**
     * T1 da auditoria de 08/10/2026: fiel ao Patlabor Early Days ep03, onde o achatamento de
     * 06/08 entregou 363 linhas de lixo — máscara {@code \p1} e textura {@code \clip}+{@code \fn}
     * viraram fala no Default. Os três controles de FRONTEIRA carregam o mesmo sinal
     * superficial (recorte, fonte inline, {@code \pos} que começa com "p") e têm de continuar
     * sendo achatados, senão a regra só provou que enxerga, não que discrimina.
     */
    @Test
    @DisplayName("desenho \\p1 e textura \\clip+\\fn nao viram texto; recorte, fonte inline e \\pos sozinhos continuam achatando")
    void desenhoETexturaNaoViramTextoNoDefault(@TempDir Path dir) throws IOException {
        String ass = String.join("\n",
            "[Script Info]",
            "ScriptType: v4.00+",
            "",
            "[V4+ Styles]",
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, "
                + "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, "
                + "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
            "Style: Default,Gandhi Sans,70,&H00FFFFFF,&H000000FF,&H00020713,&H00000000,-1,0,0,0,"
                + "100,100,0,0,1,2,1,2,0,0,30,1",
            "Style: Mask,Arial,20,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,"
                + "100,100,0,0,1,0,0,7,0,0,0,1",
            "Style: Signs,Althea,60,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,"
                + "100,100,0,0,1,2,0,5,10,10,10,1",
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: 0,0:00:10.00,0:00:12.00,Default,,0,0,0,,Ola mundo",
            "Dialogue: 1,0:00:20.00,0:00:21.00,Mask,,0,0,0,,{=6}{\\an7\\pos(155.69,96.85)\\p1\\bord0}"
                + "m -144.93 -22.09 l 145.28 -22.09 145.28 22.05",
            "Dialogue: 2,0:00:20.00,0:00:21.00,Signs,,0,0,0,,{\\clip(10,10,50,50)\\fnsplatter\\pos(865,484)}ABCDEF",
            "Dialogue: 0,0:00:30.00,0:00:33.00,Signs,,0,0,0,,{\\clip(0,0,1920,540)\\pos(960,300)}A flower blooms",
            "Dialogue: 0,0:00:40.00,0:00:43.00,Signs,,0,0,0,,{\\fnAlthea\\pos(960,300)}Maritime Safety Agency",
            "Dialogue: 0,0:00:50.00,0:00:53.00,Signs,,0,0,0,,{\\p1\\p0\\pos(9,9)}Linha real",
            "Dialogue: 2,0:00:55.00,0:00:56.00,Signs,,0,0,0,,{=83}{\\alpha&H00&\\fnGrain\\b1\\pos(865.44,484.71)}ccccc",
            "Dialogue: 0,0:00:57.00,0:00:58.00,Signs,,0,0,0,,{\\fnAlthea\\pos(960,300)}Hahaha",
            "");
        Path arquivo = dir.resolve("patlabor.ass");
        Files.writeString(arquivo, ass, StandardCharsets.UTF_8);

        AchatadorEstilosDecorativosService.Resultado r = achatador.achatar(leitor.ler(arquivo));
        var ev = r.documento().eventos();

        assertEquals("Mask", ev.get(1).estilo(), "a mascara \\p1 tem de ficar no estilo dela");
        assertTrue(ev.get(1).texto().startsWith("{=6}{\\an7"),
            "o bloco do desenho tem de ficar intacto, senao as coordenadas viram texto: " + ev.get(1).texto());
        assertEquals("Signs", ev.get(2).estilo(), "a textura \\clip+\\fn tem de ficar no estilo dela");
        assertEquals("{\\clip(10,10,50,50)\\fnsplatter\\pos(865,484)}ABCDEF", ev.get(2).texto());

        assertEquals("Default", ev.get(3).estilo(), "CONTROLE: \\clip SEM troca de fonte e letra real, continua achatando");
        assertEquals("A flower blooms", ev.get(3).texto());
        assertEquals("Default", ev.get(4).estilo(), "CONTROLE: fonte inline SEM \\clip e placa real, continua achatando");
        assertEquals("Maritime Safety Agency", ev.get(4).texto());
        assertEquals("Default", ev.get(5).estilo(),
            "CONTROLE: \\p1 desligado por \\p0 no proprio bloco lider — o texto e real, continua achatando");
        assertEquals("Linha real", ev.get(5).texto());

        // Textura \fnGrain SEM \clip (527 linhas no Patlabor ep05 viravam "ccccc" no Default).
        assertEquals("Signs", ev.get(6).estilo(), "textura de glifo repetido sem \\clip tem de ficar no estilo dela");
        assertTrue(ev.get(6).texto().startsWith("{=83}{\\alpha"), ev.get(6).texto());
        assertEquals("Default", ev.get(7).estilo(),
            "CONTROLE: fonte inline com palavra que so PARECE repeticao (Ha/ha) e placa real, continua achatando");
    }

    /**
     * T2 da auditoria de 08/10/2026: fiel ao DanMachi Sword Oratoria S01E01 — {@code Default}
     * declarado (Arial 30, canto superior direito) mas SEM nenhuma fala, e o diálogo em
     * {@code Dungeons}. O Default vazio vencia a eleição e o diálogo inteiro ia para o canto
     * superior direito. O CONTROLE é o mesmo arquivo com UMA fala no Default: aí ele é usado
     * e continua sendo a base.
     */
    @Test
    @DisplayName("Default declarado e sem fala nao e' base; Default usado continua sendo")
    void defaultSemFalaNaoVenceABase(@TempDir Path dir) throws IOException {
        String cabecalho = String.join("\n",
            "[Script Info]",
            "ScriptType: v4.00+",
            "",
            "[V4+ Styles]",
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, "
                + "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, "
                + "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
            "Style: Default,Arial,30,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,"
                + "100,100,0,0,1,3,3,9,15,15,15,1",
            "Style: Dungeons,CarrefourMetis,78,&H00FFFFFF,&HFF0000FF,&H00441111,&H00000000,-1,0,0,0,"
                + "85,100,0.75,0,1,5,0,2,200,200,42,1",
            "Style: Signs,Althea,60,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,"
                + "100,100,0,0,1,2,0,5,10,10,10,1",
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text");
        String dialogo = String.join("\n",
            "Dialogue: 0,0:00:10.00,0:00:14.00,Dungeons,,0,0,0,,Bell, cuidado!",
            "Dialogue: 0,0:00:15.00,0:00:19.00,Dungeons,,0,0,0,,Eu vou voltar.",
            "Dialogue: 0,0:00:20.00,0:00:21.00,Signs,,0,0,0,,{\\pos(960,200)}Orario");

        Path semUso = dir.resolve("sem_uso.ass");
        Files.writeString(semUso, cabecalho + "\n" + dialogo + "\n", StandardCharsets.UTF_8);
        var ev = achatador.achatar(leitor.ler(semUso)).documento().eventos();
        assertEquals("Dungeons", ev.get(0).estilo(),
            "o dialogo foi parar no estilo \"" + ev.get(0).estilo() + "\"; o Default vazio nao pode ser base");
        assertEquals("Dungeons", ev.get(2).estilo(), "a placa vai para a base real (Dungeons)");

        Path comUso = dir.resolve("com_uso.ass");
        Files.writeString(comUso, cabecalho + "\n"
            + "Dialogue: 0,0:00:05.00,0:00:06.00,Default,,0,0,0,,Fala no Default\n" + dialogo + "\n",
            StandardCharsets.UTF_8);
        var evControle = achatador.achatar(leitor.ler(comUso)).documento().eventos();
        assertEquals("Default", evControle.get(3).estilo(),
            "CONTROLE: com o Default em uso ele continua sendo a base, e a placa vai para ele");
    }

    // Achado ao reverificar o T2 EM EXECUÇÃO (08/10/2026): sem o Default, a base era eleita pela
    // SOMA das durações, e as camadas sobrepostas do karaokê somavam mais que o diálogo — no
    // DanMachi Sword Oratoria as 15.482 linhas do "ED - Romaji" (90 s de encerramento) venciam as
    // 298 falas, e o diálogo era achatado PARA o estilo do karaokê. A base é a UNIÃO do tempo no ar.
    @Test
    void camadasSobrepostasDeKaraokeNaoVencemODialogoNaEleicaoDaBase(@TempDir Path dir) throws IOException {
        StringBuilder eventos = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            eventos.append(String.format("Dialogue: 0,0:00:%02d.00,0:00:%02d.00,Dungeons,,0,0,0,,Fala %d%n",
                i * 5, i * 5 + 4, i));
        }
        // 300 camadas de 3 s empilhadas no mesmo trecho de 20 s: soma 900 s, união 20 s.
        for (int i = 0; i < 300; i++) {
            int ini = 60 + (i % 17);
            eventos.append(String.format("Dialogue: 0,0:01:%02d.00,0:01:%02d.00,ED - Romaji,,0,0,0,,{\\fad(80,0)}hana%n",
                ini, ini + 3));
        }
        eventos.append("Dialogue: 0,0:00:51.00,0:00:52.00,Signs,,0,0,0,,{\\pos(960,200)}Orario\n");
        Path arquivo = dir.resolve("kfx.ass");
        Files.writeString(arquivo, String.join("\n",
            "[Script Info]", "ScriptType: v4.00+", "", "[V4+ Styles]",
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, "
                + "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, "
                + "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
            "Style: Dungeons,CarrefourMetis,78,&H00FFFFFF,&HFF0000FF,&H00441111,&H00000000,-1,0,0,0,"
                + "85,100,0.75,0,1,5,0,2,200,200,42,1",
            "Style: ED - Romaji,Constantia,50,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,"
                + "100,100,0,0,1,2,0,8,10,10,10,1",
            "Style: Signs,Althea,60,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,"
                + "100,100,0,0,1,2,0,5,10,10,10,1",
            "", "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
            + "\n" + eventos, StandardCharsets.UTF_8);

        AchatadorEstilosDecorativosService.Resultado r = achatador.achatar(leitor.ler(arquivo));

        assertEquals("Dungeons", r.estiloBase(), "a base tem de ser o estilo do diálogo");
        assertTrue(r.documento().eventos().stream().noneMatch(e -> e.texto().startsWith("Fala") && !"Dungeons".equals(e.estilo())),
            "nenhuma fala de diálogo pode ir para o estilo do karaokê");
    }

    @Test
    void tempoDeTelaEAUniaoDosIntervalos() {
        assertEquals(25L, AchatadorEstilosDecorativosService.uniaoEmCentesimos(
            new java.util.ArrayList<>(java.util.List.of(new long[] {20, 30}, new long[] {0, 10}, new long[] {5, 15}))));
        assertEquals(30L, AchatadorEstilosDecorativosService.uniaoEmCentesimos(
            new java.util.ArrayList<>(java.util.List.of(new long[] {0, 10}, new long[] {10, 20}, new long[] {25, 35}))),
            "CONTROLE: intervalos que só se encostam ou são disjuntos somam como antes");
    }

    private DocumentoLegenda lerAss(Path dir) throws IOException {
        Path arquivo = dir.resolve("unicorn.ass");
        Files.writeString(arquivo, ASS, StandardCharsets.UTF_8);
        return leitor.ler(arquivo);
    }

    /** Estrutura real do OP: romaji e tradução no MESMO tempo, cada um com sua fonte. */
    private DocumentoLegenda lerKaraoke(Path dir) throws IOException {
        String ass = String.join("\n",
            "[Script Info]",
            "ScriptType: v4.00+",
            "",
            "[V4+ Styles]",
            "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, "
                + "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, "
                + "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
            "Style: Default,Gandhi Sans,70,&H00FFFFFF,&H000000FF,&H00020713,&H00000000,-1,0,0,0,"
                + "100,100,0,0,1,2,1,2,0,0,30,1",
            "Style: OP_S2_roma,Amienne,60,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,"
                + "100,100,0,0,1,2,1,8,10,10,10,1",
            "Style: OP_S2,Amienne,60,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,"
                + "100,100,0,0,1,2,1,8,10,10,40,1",
            "Style: Sign,Althea,150,&H00FFFFFE,&H000000FF,&H00000000,&H7C1D1D1D,0,0,0,0,"
                + "100,100,0,0,1,0,5,5,10,10,10,1",
            "",
            "[Events]",
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text",
            "Dialogue: 0,0:00:10.00,0:00:12.00,Default,,0,0,0,,Ola mundo",
            "Dialogue: 0,0:01:23.45,0:01:26.78,OP_S2_roma,,0,0,0,,Sonna sekai ni nokosareta boku wa",
            "Dialogue: 0,0:01:23.40,0:01:26.90,OP_S2,,0,0,0,,In this world I was left behind",
            "Dialogue: 0,0:03:00.00,0:03:04.00,Sign,,0,0,0,,{\\pos(500,200)}CARTAZ",
            "");
        Path arquivo = dir.resolve("karaoke.ass");
        Files.writeString(arquivo, ass, StandardCharsets.UTF_8);
        return leitor.ler(arquivo);
    }
}

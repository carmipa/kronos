package org.traducao.projeto.faixaUnica.application;

import org.traducao.projeto.faixaUnica.domain.IdiomaDaFrase;
import org.traducao.projeto.legenda.application.DetectorEfeitoKaraokeService;
import org.traducao.projeto.legenda.domain.DocumentoLegenda;
import org.traducao.projeto.legenda.domain.EventoLegenda;
import org.traducao.projeto.legenda.domain.JanelaDoEvento;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: confere a faixa pronta contra a legenda de onde ela saiu, antes de gravar. Uma frase traduzida
 * que não chegou à faixa, ou uma legenda que o televisor não aguenta, impede a gravação.
 *
 * <p>INVARIANTES DO DOMÍNIO: parte da legenda original, e não do que a escolha das falas decidiu. Limpa o texto do seu
 * próprio jeito, para um erro de lá não se esconder aqui.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: frase sem resposta do dicionário é defeito, e não aprovação.
 */
public class ConferenciaDaFaixa {

    private static final Pattern ENTRE_CHAVES = Pattern.compile("\\{[^}]*\\}");
    /** Itálico, negrito e cor da legenda .srt, que ficam no texto quando ela é lida. */
    private static final Pattern MARCA_DE_ESTILO = Pattern.compile("(?i)</?(?:[ibus]|font)\\b[^<>]*>");
    private static final Pattern QUEBRA = Pattern.compile("\\\\[Nn]");
    private static final Pattern DESENHO = Pattern.compile("\\\\p0*[1-9]");
    private static final long FOLGA_MS = 200;
    private static final int ROMAJI_QUASE_CERTO = 70;

    private final DetectorEfeitoKaraokeService detector;

    /**
     * PROPÓSITO DE NEGÓCIO: recebe quem reconhece a letra cantada em japonês.
     * <p>INVARIANTES DO DOMÍNIO: serve só para não cobrar a letra original como se fosse tradução.
     * <p>COMPORTAMENTO EM CASO DE FALHA: detector nulo só falha no primeiro uso.
     */
    public ConferenciaDaFaixa(DetectorEfeitoKaraokeService detector) {
        this.detector = detector;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as frases da legenda original cuja língua a conferência precisa saber.
     * <p>INVARIANTES DO DOMÍNIO: frase tem ao menos duas palavras; cada linha é uma frase.
     * <p>COMPORTAMENTO EM CASO DE FALHA: legenda vazia devolve conjunto vazio.
     */
    public Set<String> frases(DocumentoLegenda origem) {
        Set<String> frases = new LinkedHashSet<>();
        cobradas(origem).forEach(c -> frases.add(c.frase));
        return frases;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o que há de errado com a faixa.
     * <p>INVARIANTES DO DOMÍNIO: cada tipo de defeito sai uma vez, com a quantidade e o primeiro caso.
     * <p>COMPORTAMENTO EM CASO DE FALHA: lista vazia quer dizer que tudo foi conferido e está certo.
     */
    public List<String> defeitos(DocumentoLegenda origem, DocumentoLegenda faixa, Map<String, IdiomaDaFrase> idiomas) {
        Achados achados = new Achados();
        List<Trecho> trechos = new ArrayList<>();
        for (EventoLegenda e : faixa.eventos()) {
            Optional<JanelaDoEvento> janela = JanelaDoEvento.de(e);
            String texto = e.texto() == null ? "" : e.texto();
            String semQuebra = texto.replace("\\N", " ");
            if (!e.isDialogo() || !EscritaDaFaixa.ESTILO.equals(e.estilo())) {
                achados.soma("linhas de outro estilo ou tipo", e.estilo());
            }
            if (janela.isEmpty() || janela.get().duracaoMs() == 0 || semQuebra.isBlank()) {
                achados.soma("legendas vazias ou sem tempo", e.prefixo());
                continue;
            }
            if (semQuebra.contains("{") || semQuebra.contains("}") || semQuebra.contains("\\")) {
                achados.soma("legendas com comando ou chave", texto);
            }
            trechos.add(new Trecho(janela.get(), soLetras(semQuebra)));
        }
        trechos.sort(Comparator.comparingLong(t -> t.janela.inicioMs()));
        for (int i = 1; i < trechos.size(); i++) {
            if (trechos.get(i).janela.inicioMs() < trechos.get(i - 1).janela.fimMs()) {
                achados.soma("legendas ao mesmo tempo que outra", tempo(trechos.get(i).janela.inicioMs()));
            }
        }
        for (Cobrada c : cobradas(origem)) {
            IdiomaDaFrase idioma = idiomas.get(c.frase);
            if (idioma == null) {
                achados.soma("frases sem resposta do dicionário", c.frase);
            } else if (idioma == IdiomaDaFrase.PORTUGUES && !presente(c, trechos)) {
                achados.soma("frases em português perdidas", tempo(c.janela.inicioMs()) + " " + c.frase);
            }
        }
        return achados.lista();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as frases que a legenda original põe na tela.
     * <p>INVARIANTES DO DOMÍNIO: ficam de fora desenho, texto invisível, texto sem tempo e letra japonesa. O nome
     * do estilo não dispensa a frase com palavra de ligação portuguesa.
     * <p>COMPORTAMENTO EM CASO DE FALHA: linha ilegível não vira frase.
     */
    private List<Cobrada> cobradas(DocumentoLegenda origem) {
        List<Cobrada> saida = new ArrayList<>();
        for (EventoLegenda e : origem.eventos()) {
            Optional<JanelaDoEvento> janela = JanelaDoEvento.de(e);
            if (!e.isDialogo() || !e.temTexto() || janela.isEmpty() || janela.get().duracaoMs() < 10
                || DESENHO.matcher(e.texto()).find() || TextoDaFala.de(e.texto()).invisivel()) {
                continue;
            }
            boolean romaji = detector.eEstiloDeRomaji(e.estilo());
            String semComando = ENTRE_CHAVES.matcher(e.texto()).replaceAll("");
            for (String linha : QUEBRA.split(MARCA_DE_ESTILO.matcher(semComando).replaceAll(""))) {
                String frase = linha.replace("\\h", " ").replaceAll("\\s+", " ").strip();
                if (TextoDaFala.palavras(frase) > 1 && !detector.temEscritaJaponesa(frase)
                    && (PalavrasDeLigacao.portuguesa(frase)
                    || !(romaji && detector.proporcaoRomaji(frase) >= ROMAJI_QUASE_CERTO))) {
                    saida.add(new Cobrada(janela.get(), frase));
                }
            }
        }
        return saida;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: se a frase está na faixa na hora em que foi dita.
     * <p>INVARIANTES DO DOMÍNIO: compara só letras e números, com folga de 200 ms; estar em outra cena não vale.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem legenda naquele momento, devolve {@code false}.
     */
    private static boolean presente(Cobrada c, List<Trecho> trechos) {
        String procurada = soLetras(c.frase);
        int de = 0;
        int ate = trechos.size();
        while (de < ate) {
            int meio = (de + ate) >>> 1;
            if (trechos.get(meio).janela.fimMs() < c.janela.inicioMs() - FOLGA_MS) {
                de = meio + 1;
            } else {
                ate = meio;
            }
        }
        for (int i = de; i < trechos.size() && trechos.get(i).janela.inicioMs() <= c.janela.fimMs() + FOLGA_MS; i++) {
            if (trechos.get(i).letras.contains(procurada)) {
                return true;
            }
        }
        return false;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: reduz o texto ao que importa para comparar.
     * <p>INVARIANTES DO DOMÍNIO: acento conta; maiúscula, sinal e espaço, não.
     * <p>COMPORTAMENTO EM CASO DE FALHA: texto sem letras vira vazio.
     */
    private static String soLetras(String texto) {
        StringBuilder s = new StringBuilder();
        texto.codePoints().filter(Character::isLetterOrDigit).map(Character::toLowerCase).forEach(s::appendCodePoint);
        return s.toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: um instante para a pessoa achar a cena.
     * <p>INVARIANTES DO DOMÍNIO: horas, minutos e segundos.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    private static String tempo(long ms) {
        return String.format("%d:%02d:%02d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma frase que tem de estar na faixa se for português.
     * <p>INVARIANTES DO DOMÍNIO: guarda o tempo em que aparece na legenda original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida; só é criada aqui.
     */
    private record Cobrada(JanelaDoEvento janela, String frase) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma legenda da faixa reduzida às letras.
     * <p>INVARIANTES DO DOMÍNIO: tem duração.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não valida; só é criado aqui.
     */
    private record Trecho(JanelaDoEvento janela, String letras) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: conta os defeitos por tipo e guarda o primeiro de cada um.
     * <p>INVARIANTES DO DOMÍNIO: a ordem é a de descoberta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem defeitos, a lista é vazia.
     */
    private static final class Achados {

        private final Map<String, Integer> quantos = new LinkedHashMap<>();
        private final Map<String, String> primeiro = new LinkedHashMap<>();

        /**
         * PROPÓSITO DE NEGÓCIO: registra um caso.
         * <p>INVARIANTES DO DOMÍNIO: só o primeiro exemplo de cada tipo é guardado.
         * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
         */
        private void soma(String tipo, String exemplo) {
            quantos.merge(tipo, 1, Integer::sum);
            primeiro.putIfAbsent(tipo, exemplo);
        }

        /**
         * PROPÓSITO DE NEGÓCIO: os defeitos em frases para o relatório.
         * <p>INVARIANTES DO DOMÍNIO: uma frase por tipo.
         * <p>COMPORTAMENTO EM CASO DE FALHA: sem defeitos, devolve lista vazia.
         */
        private List<String> lista() {
            return quantos.entrySet().stream()
                .map(e -> e.getKey() + ": " + e.getValue() + " (a primeira: " + primeiro.get(e.getKey()) + ")").toList();
        }
    }
}

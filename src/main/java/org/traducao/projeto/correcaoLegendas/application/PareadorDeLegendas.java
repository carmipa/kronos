package org.traducao.projeto.correcaoLegendas.application;

import org.traducao.projeto.core.io.MotivoDaFalha;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * PROPÓSITO DE NEGÓCIO: diz qual legenda traduzida é de qual original. A correção devolve a marcação
 * de uma na outra; com o par errado, um episódio recebe a posição e o efeito das falas de outro.
 *
 * <p>INVARIANTES DO DOMÍNIO: a traduzida sai sempre de dentro da pasta escolhida e nunca é a própria
 * original. Vale primeiro a que está no lugar da original; fora dele, só quando há uma com aquele nome.
 * Uma traduzida serve a uma original só. Tradução incompleta ({@code .parcial}) e cópia guardada pelo
 * programa não são corrigidas.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: na dúvida não escolhe: a original sai sem traduzida e com o aviso
 * do que fazer. Pasta que não pode ser lida lança {@link IOException}.
 */
final class PareadorDeLegendas {

    private static final Pattern MARCA_INGLESA = Pattern.compile("(?i)_(?:eng|en)(?=_|$)");
    private static final String INCOMPLETA = ".parcial.ass";
    private static final String PASTA_DE_COPIA = "backup_";

    private final Path pastaOriginal;
    private final Path pastaTraduzida;
    private final List<Path> originais;
    private final Map<String, List<Path>> traduzidasPorNome;

    /**
     * PROPÓSITO DE NEGÓCIO: lê as duas pastas uma vez só, em vez de varrer o disco a cada original.
     * <p>INVARIANTES DO DOMÍNIO: a traduzida que está na pasta das originais não vira original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não pode ser lida lança {@link IOException}.
     */
    private PareadorDeLegendas(Path pastaOriginal, Path pastaTraduzida) throws IOException {
        this.pastaOriginal = pastaOriginal.toAbsolutePath().normalize();
        this.pastaTraduzida = pastaTraduzida.toAbsolutePath().normalize();
        this.originais = legendas(this.pastaOriginal).stream().filter(p -> !ehTraduzida(p)).toList();
        this.traduzidasPorNome = legendas(this.pastaTraduzida).stream()
            .filter(p -> ehTraduzida(p) && !ehCopiaDoPrograma(p))
            .collect(Collectors.groupingBy(p -> nome(p).toLowerCase()));
    }

    /**
     * PROPÓSITO DE NEGÓCIO: uma original e a traduzida dela, ou o motivo de não haver par.
     * <p>INVARIANTES DO DOMÍNIO: ou há {@code traduzida}, ou há {@code aviso}; nunca os dois. O mesmo
     * aviso pode valer para mais de uma original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não há caminho de falha.
     */
    record Par(List<Path> originais, Path traduzida, String aviso) {
    }

    /**
     * PROPÓSITO DE NEGÓCIO: todos os pares das duas pastas, na ordem em que a tela vai trabalhar.
     *
     * <p>INVARIANTES DO DOMÍNIO: o lugar certo é decidido para todas as originais antes da busca por
     * nome, para que a traduzida de uma temporada não seja dada a outra que não foi traduzida. A pasta
     * das originais pode ser a mesma das traduzidas.
     *
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta que não pode ser lida lança {@link IOException}.
     */
    static List<Par> parear(Path pastaOriginal, Path pastaTraduzida) throws IOException {
        return new PareadorDeLegendas(pastaOriginal, pastaTraduzida).pares();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as duas passadas do pareamento, o lugar certo e depois o nome único, e a
     * conferência de que uma traduzida não ficou para duas originais.
     * <p>INVARIANTES DO DOMÍNIO: toda original aparece em um par, e em um só.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem original, devolve lista vazia.
     */
    private List<Par> pares() {
        Map<Path, List<Path>> candidatas = new LinkedHashMap<>();
        Set<Path> comDono = new HashSet<>();
        for (Path original : originais) {
            List<Path> noLugar = comONomeDe(original).stream().filter(t -> estaNoLugar(original, t)).toList();
            candidatas.put(original, noLugar);
            comDono.addAll(noLugar);
        }
        candidatas.replaceAll((original, noLugar) -> noLugar.isEmpty()
            ? comONomeDe(original).stream().filter(t -> !comDono.contains(t)).toList() : noLugar);

        Map<Path, List<Path>> originaisDaTraduzida = new LinkedHashMap<>();
        candidatas.forEach((original, achadas) -> {
            if (achadas.size() == 1) {
                originaisDaTraduzida.computeIfAbsent(achadas.getFirst(), t -> new ArrayList<>()).add(original);
            }
        });
        List<Par> pares = new ArrayList<>();
        candidatas.forEach((original, achadas) -> {
            List<Path> donas = achadas.size() == 1 ? originaisDaTraduzida.get(achadas.getFirst()) : List.of(original);
            if (donas.getFirst().equals(original)) {
                pares.add(par(donas, achadas));
            }
        });
        return pares;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transforma o que foi achado no par, ou no aviso que a pessoa lê.
     * <p>INVARIANTES DO DOMÍNIO: só há par com uma traduzida inteira e uma original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: cada situação duvidosa tem a frase do que fazer.
     */
    private Par par(List<Path> donas, List<Path> achadas) {
        String quem = donas.stream().map(o -> relativo(pastaOriginal, o)).collect(Collectors.joining(" e "));
        if (achadas.isEmpty()) {
            return new Par(donas, null, quem + ": não há legenda traduzida com esse nome na pasta traduzida.");
        }
        if (achadas.stream().allMatch(PareadorDeLegendas::ehIncompleta)) {
            return new Par(donas, null, quem + ": a tradução ainda está incompleta (.parcial). Termine na 2.1 ou na 2.3.");
        }
        String quais = achadas.stream().map(t -> relativo(pastaTraduzida, t)).collect(Collectors.joining(", "));
        if (achadas.size() > 1) {
            return new Par(donas, null, quem + ": há " + achadas.size() + " legendas traduzidas com esse nome (" + quais
                + "). Nenhuma foi mexida. Deixe só uma ou escolha a pasta exata.");
        }
        if (donas.size() > 1) {
            return new Par(donas, null, quem + " são originais da mesma " + quais + ". Deixe só uma delas na pasta.");
        }
        return new Par(donas, achadas.getFirst(), null);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as traduzidas que têm o nome que a tradução dá a esta original.
     * <p>INVARIANTES DO DOMÍNIO: a 2.1 tira o {@code _ENG} e acrescenta {@code _PT-BR}; valem também
     * {@code _PTBR}, {@code _EN} e a marca no meio do nome. A incompleta ao lado da final não conta: a
     * final é a que o vídeo usa. A própria original, por outro caminho, não conta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nenhuma com o nome devolve lista vazia.
     */
    private List<Path> comONomeDe(Path original) {
        String base = nome(original).substring(0, nome(original).length() - ".ass".length()).toLowerCase();
        Set<Path> achadas = new HashSet<>();
        for (String marca : List.of("_pt-br", "_ptbr")) {
            for (String esperado : List.of(base + marca, MARCA_INGLESA.matcher(base).replaceAll(marca))) {
                achadas.addAll(traduzidasPorNome.getOrDefault(esperado + ".ass", List.of()));
                achadas.addAll(traduzidasPorNome.getOrDefault(esperado + INCOMPLETA, List.of()));
            }
        }
        Set<Path> pastasComFinal = achadas.stream().filter(t -> !ehIncompleta(t)).map(Path::getParent).collect(Collectors.toSet());
        return achadas.stream()
            .filter(t -> !ehIncompleta(t) || !pastasComFinal.contains(t.getParent()))
            .sorted(Comparator.comparing(Path::toString)).toList();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: diz se a traduzida está onde se espera: ao lado da original, ou na mesma
     * subpasta dentro da pasta traduzida.
     * <p>INVARIANTES DO DOMÍNIO: compara pastas, sem olhar o nome do arquivo.
     * <p>COMPORTAMENTO EM CASO DE FALHA: não lê o disco e não lança.
     */
    private boolean estaNoLugar(Path original, Path traduzida) {
        Path pasta = traduzida.getParent();
        return pasta.equals(original.getParent())
            || pasta.equals(pastaTraduzida.resolve(pastaOriginal.relativize(original.getParent())).normalize());
    }

    /**
     * PROPÓSITO DE NEGÓCIO: as legendas {@code .ass} de uma pasta e das subpastas dela.
     * <p>INVARIANTES DO DOMÍNIO: ordem estável, para o aviso sair igual em toda rodada. Lista pela
     * metade não serve: a legenda que faltou poderia ser a segunda com o mesmo nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: pasta ou subpasta que não pode ser lida lança
     * {@link IOException} com o caminho dela e o motivo, pronta para a tela.
     */
    private static List<Path> legendas(Path pasta) throws IOException {
        try (Stream<Path> tudo = Files.walk(pasta)) {
            return tudo.filter(p -> nome(p).toLowerCase().endsWith(".ass")).filter(Files::isRegularFile)
                .sorted(Comparator.comparing(Path::toString)).toList();
        } catch (IOException | UncheckedIOException e) {
            Throwable causa = e instanceof UncheckedIOException ? e.getCause() : e;
            String onde = causa instanceof FileSystemException f && f.getFile() != null ? f.getFile() : pasta.toString();
            throw new IOException("A pasta " + onde + " não pôde ser lida: " + MotivoDaFalha.doSistema(e), e);
        }
    }

    /**
     * PROPÓSITO DE NEGÓCIO: separa a traduzida da original quando as duas moram na mesma pasta.
     * <p>INVARIANTES DO DOMÍNIO: há vídeo com {@code PTBR} no próprio nome; a legenda em inglês tirada
     * dele termina em {@code _ENG} e é original.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem marca nenhuma é original.
     */
    private static boolean ehTraduzida(Path legenda) {
        String nome = nome(legenda).toLowerCase();
        return (nome.contains("_pt-br") || nome.contains("_ptbr")) && !nome.endsWith("_eng.ass") && !nome.endsWith("_en.ass");
    }

    /**
     * PROPÓSITO DE NEGÓCIO: outras telas guardam cópias em subpastas {@code backup_...} da pasta da
     * legenda; cópia não disputa com a legenda.
     * <p>INVARIANTES DO DOMÍNIO: só olha as subpastas; a pasta escolhida pela pessoa pode ter qualquer nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: sem subpasta, não é cópia.
     */
    private boolean ehCopiaDoPrograma(Path legenda) {
        for (Path parte : pastaTraduzida.relativize(legenda.getParent())) {
            if (parte.toString().toLowerCase().startsWith(PASTA_DE_COPIA)) {
                return true;
            }
        }
        return false;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: a tradução que a 2.1 gravou com falas pendentes não é entrega.
     * <p>INVARIANTES DO DOMÍNIO: quem diz é o nome que a própria 2.1 dá, {@code .parcial.ass}.
     * <p>COMPORTAMENTO EM CASO DE FALHA: nome sem a marca é legenda inteira.
     */
    private static boolean ehIncompleta(Path legenda) {
        return nome(legenda).toLowerCase().endsWith(INCOMPLETA);
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o nome do arquivo, como aparece no Explorer.
     * <p>INVARIANTES DO DOMÍNIO: sem a pasta.
     * <p>COMPORTAMENTO EM CASO DE FALHA: raiz de disco, que não tem nome, devolve vazio.
     */
    private static String nome(Path legenda) {
        return legenda.getFileName() == null ? "" : legenda.getFileName().toString();
    }

    /**
     * PROPÓSITO DE NEGÓCIO: o caminho a partir da pasta escolhida, para a pessoa achar o arquivo.
     * <p>INVARIANTES DO DOMÍNIO: na raiz da pasta, é só o nome.
     * <p>COMPORTAMENTO EM CASO DE FALHA: os dois caminhos são absolutos e do mesmo disco; não lança.
     */
    private static String relativo(Path raiz, Path legenda) {
        return raiz.relativize(legenda).toString();
    }
}

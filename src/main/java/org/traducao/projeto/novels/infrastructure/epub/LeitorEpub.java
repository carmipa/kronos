package org.traducao.projeto.novels.infrastructure.epub;

import org.traducao.projeto.novels.domain.DivisorDeCapitulos;
import org.traducao.projeto.novels.domain.DivisorDeCapitulos.Marca;
import org.traducao.projeto.novels.domain.IdiomaDeOrigem;
import org.traducao.projeto.novels.domain.Leitura;
import org.traducao.projeto.novels.domain.LivroLido;
import org.traducao.projeto.novels.domain.NovelException;
import org.traducao.projeto.novels.domain.Paragrafo;

import javax.xml.stream.XMLStreamReader;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * PROPÓSITO DE NEGÓCIO: lê uma novel em EPUB na ordem do livro e sugere os capítulos pelo índice dele.
 *
 * <p>INVARIANTES DO DOMÍNIO: livro com texto cifrado é recusado; fonte embaralhada não conta como proteção, porque o
 * texto continua legível. A ordem é a do livro, e não a dos arquivos no pacote. Imagem que não foi trazida vira aviso.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: {@link NovelException} com o motivo; nunca devolve metade do livro.
 */
public final class LeitorEpub {

    private static final Set<String> EMBARALHAMENTO_DE_FONTE =
        Set.of("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC");

    private record Item(String caminho, String tipo, boolean indice) {
    }

    /** Onde cada página do livro começa, contando os parágrafos do livro inteiro. */
    private record PaginaLida(int inicio, TextoDaPagina texto) {
    }

    private record Entrada(String titulo, String caminho, String ancora) {
    }

    private final ZipDoLivro zip;
    private String titulo = "";
    private String caminhoNcx;
    private final Map<String, Item> itens = new HashMap<>();
    private final List<String> ordem = new ArrayList<>();

    private LeitorEpub(ZipDoLivro zip) {
        this.zip = zip;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: abre o EPUB e devolve o texto dividido em capítulos.
     * <p>INVARIANTES DO DOMÍNIO: o arquivo é fechado em qualquer caso, e nada é gravado.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link NovelException} com o motivo.
     */
    public static Leitura ler(Path arquivo) {
        try (ZipDoLivro zip = new ZipDoLivro(arquivo)) {
            return Leitura.de(new LeitorEpub(zip).montar());
        }
    }

    private LivroLido montar() {
        recusarCifrado();
        lerPacote(caminhoDoPacote());

        List<Paragrafo> paragrafos = new ArrayList<>();
        Map<String, PaginaLida> paginas = new LinkedHashMap<>();
        for (String id : ordem) {
            Item item = itens.get(id);
            if (item == null) {
                throw new NovelException("O EPUB está incompleto: a ordem do livro cita uma página que não existe.");
            }
            // O índice é gerado do próprio livro; como texto ele só repetiria os títulos.
            if (item.indice() || paginas.containsKey(item.caminho())) {
                continue;
            }
            TextoDaPagina texto = TextoDaPagina.de(zip.ler(item.caminho()));
            paginas.put(item.caminho(), new PaginaLida(paragrafos.size(), texto));
            paragrafos.addAll(texto.paragrafos);
        }
        if (paragrafos.isEmpty()) {
            throw new NovelException("O EPUB não tem texto, só imagens. O KRONOS ainda não lê livro digitalizado.");
        }
        List<Marca> marcas = marcasDoIndice(paginas);
        if (marcas.size() < 2) {
            marcas = marcasDasPaginas(paginas);
        }
        return new LivroLido(titulo, null, paragrafos, DivisorDeCapitulos.cortar(marcas, paragrafos.size()),
            avisos(paginas), IdiomaDeOrigem.doTexto(paragrafos));
    }

    private void recusarCifrado() {
        if (!zip.tem("META-INF/encryption.xml")) {
            return;
        }
        Deque<String> abertas = new ArrayDeque<>();
        XmlSeguro.percorrer(zip.ler("META-INF/encryption.xml"), (leitor, evento) -> {
            if (evento == XMLStreamReader.END_ELEMENT) {
                abertas.pop();
            } else if (evento == XMLStreamReader.START_ELEMENT) {
                String marca = leitor.getLocalName();
                boolean doConteudo = marca.equals("EncryptionMethod") && "EncryptedData".equals(abertas.peek());
                if (doConteudo && !EMBARALHAMENTO_DE_FONTE.contains(XmlSeguro.atributo(leitor, "Algorithm"))) {
                    throw new NovelException("Este EPUB é protegido contra cópia (DRM). O KRONOS não abre livro protegido.");
                }
                abertas.push(marca);
            }
        });
    }

    private String caminhoDoPacote() {
        if (!zip.tem("META-INF/container.xml")) {
            throw new NovelException("O arquivo não é um EPUB: falta a ficha que todo EPUB tem.");
        }
        String[] caminho = new String[1];
        XmlSeguro.percorrer(zip.ler("META-INF/container.xml"), (leitor, evento) -> {
            if (evento == XMLStreamReader.START_ELEMENT && leitor.getLocalName().equals("rootfile") && caminho[0] == null) {
                caminho[0] = XmlSeguro.atributo(leitor, "full-path");
            }
        });
        if (caminho[0] == null) {
            throw new NovelException("O EPUB está estragado: não diz onde está o livro.");
        }
        return caminho[0];
    }

    private void lerPacote(String caminho) {
        String[] idNcx = new String[1];
        boolean[] noTitulo = new boolean[1];
        StringBuilder primeiroTitulo = new StringBuilder();
        XmlSeguro.percorrer(zip.ler(caminho), (leitor, evento) -> {
            if (evento == XMLStreamReader.START_ELEMENT) {
                switch (leitor.getLocalName()) {
                    case "title" -> noTitulo[0] = primeiroTitulo.isEmpty();
                    case "item" -> guardarItem(leitor, caminho);
                    case "spine" -> idNcx[0] = XmlSeguro.atributo(leitor, "toc");
                    case "itemref" -> ordem.add(XmlSeguro.atributo(leitor, "idref"));
                    default -> {
                    }
                }
            } else if (evento == XMLStreamReader.END_ELEMENT) {
                noTitulo[0] = noTitulo[0] && !leitor.getLocalName().equals("title");
            } else if (noTitulo[0]) {
                primeiroTitulo.append(leitor.getText());
            }
        });
        titulo = TextoDaPagina.limpar(primeiroTitulo.toString());
        Item ncx = idNcx[0] == null ? null : itens.get(idNcx[0]);
        caminhoNcx = ncx != null ? ncx.caminho() : itens.values().stream()
            .filter(item -> "application/x-dtbncx+xml".equals(item.tipo())).map(Item::caminho).findFirst().orElse(null);
        if (ordem.isEmpty()) {
            throw new NovelException("O EPUB está estragado: não diz a ordem das páginas.");
        }
    }

    private void guardarItem(XMLStreamReader leitor, String caminhoDoPacote) {
        String id = XmlSeguro.atributo(leitor, "id");
        String destino = XmlSeguro.atributo(leitor, "href");
        String propriedades = XmlSeguro.atributo(leitor, "properties");
        if (id != null && destino != null) {
            itens.put(id, new Item(resolver(caminhoDoPacote, destino), XmlSeguro.atributo(leitor, "media-type"),
                propriedades != null && List.of(propriedades.trim().split("\\s+")).contains("nav")));
        }
    }

    private List<Marca> marcasDoIndice(Map<String, PaginaLida> paginas) {
        String nav = itens.values().stream().filter(Item::indice).map(Item::caminho).filter(zip::tem).findFirst().orElse(null);
        List<Entrada> entradas = nav != null ? entradasDoNav(nav) : List.of();
        if (entradas.isEmpty() && caminhoNcx != null && zip.tem(caminhoNcx)) {
            entradas = entradasDoNcx(caminhoNcx);
        }
        TreeMap<Integer, String> marcas = new TreeMap<>();
        for (Entrada entrada : entradas) {
            PaginaLida pagina = paginas.get(entrada.caminho());
            // Entrada que aponta para página só de imagem não tem texto para começar capítulo.
            if (pagina == null || pagina.texto().paragrafos.isEmpty() || entrada.titulo().isBlank()) {
                continue;
            }
            int dentro = entrada.ancora() == null ? 0 : pagina.texto().ancoras.getOrDefault(entrada.ancora(), 0);
            // Âncora no fim da página, depois do último parágrafo, começaria na página seguinte.
            int inicio = pagina.inicio() + Math.min(dentro, pagina.texto().paragrafos.size() - 1);
            marcas.merge(inicio, entrada.titulo(), (antes, novo) -> antes.equals(novo) ? antes : antes + " " + novo);
        }
        return marcas.entrySet().stream().map(marca -> new Marca(marca.getKey(), marca.getValue())).toList();
    }

    private List<Entrada> entradasDoNav(String caminho) {
        List<Entrada> entradas = new ArrayList<>();
        int[] profundidade = new int[1];
        int[] doIndice = {-1};
        int[] leitura = new int[1];
        String[] destino = new String[1];
        StringBuilder texto = new StringBuilder();
        XmlSeguro.percorrer(zip.ler(caminho), (leitor, evento) -> {
            if (evento == XMLStreamReader.START_ELEMENT) {
                profundidade[0]++;
                String marca = leitor.getLocalName();
                if (marca.equals("nav") && doIndice[0] < 0 && ehIndice(XmlSeguro.atributo(leitor, "type"))) {
                    doIndice[0] = profundidade[0];
                } else if (marca.equals("a") && doIndice[0] >= 0) {
                    destino[0] = XmlSeguro.atributo(leitor, "href");
                    texto.setLength(0);
                } else if (marca.equals("rt") || marca.equals("rp")) {
                    leitura[0]++;
                }
            } else if (evento == XMLStreamReader.END_ELEMENT) {
                String marca = leitor.getLocalName();
                if (marca.equals("a") && destino[0] != null) {
                    entradas.add(entrada(caminho, destino[0], texto));
                    destino[0] = null;
                } else if (marca.equals("rt") || marca.equals("rp")) {
                    leitura[0]--;
                } else if (profundidade[0] == doIndice[0]) {
                    doIndice[0] = -1;
                }
                profundidade[0]--;
            } else if (destino[0] != null && leitura[0] == 0) {
                texto.append(leitor.getText());
            }
        });
        return entradas;
    }

    private static boolean ehIndice(String tipo) {
        return tipo != null && List.of(tipo.trim().split("\\s+")).contains("toc");
    }

    private List<Entrada> entradasDoNcx(String caminho) {
        List<Entrada> entradas = new ArrayList<>();
        boolean[] noMapa = new boolean[1];
        boolean[] noTexto = new boolean[1];
        StringBuilder texto = new StringBuilder();
        XmlSeguro.percorrer(zip.ler(caminho), (leitor, evento) -> {
            if (evento == XMLStreamReader.START_ELEMENT) {
                switch (leitor.getLocalName()) {
                    case "navMap" -> noMapa[0] = true;
                    case "navLabel" -> texto.setLength(0);
                    case "text" -> noTexto[0] = noMapa[0];
                    case "content" -> {
                        String destino = XmlSeguro.atributo(leitor, "src");
                        if (noMapa[0] && destino != null) {
                            entradas.add(entrada(caminho, destino, texto));
                        }
                    }
                    default -> {
                    }
                }
            } else if (evento == XMLStreamReader.END_ELEMENT) {
                noMapa[0] = noMapa[0] && !leitor.getLocalName().equals("navMap");
                noTexto[0] = noTexto[0] && !leitor.getLocalName().equals("text");
            } else if (noTexto[0]) {
                texto.append(leitor.getText());
            }
        });
        return entradas;
    }

    private static Entrada entrada(String daPagina, String destino, StringBuilder texto) {
        int marca = destino.indexOf('#');
        String arquivo = marca < 0 ? destino : destino.substring(0, marca);
        String ancora = marca < 0 ? null : decodificar(destino.substring(marca + 1));
        return new Entrada(TextoDaPagina.limpar(texto.toString()),
            arquivo.isEmpty() ? daPagina : resolver(daPagina, arquivo), ancora);
    }

    /** Sem índice que ajude, cada página com texto é um capítulo; a que não tem título leva o número. */
    private static List<Marca> marcasDasPaginas(Map<String, PaginaLida> paginas) {
        List<Marca> marcas = new ArrayList<>();
        for (PaginaLida pagina : paginas.values()) {
            if (!pagina.texto().paragrafos.isEmpty()) {
                String primeiro = pagina.texto().primeiroTitulo;
                marcas.add(new Marca(pagina.inicio(), primeiro != null ? primeiro : "Parte " + (marcas.size() + 1)));
            }
        }
        return marcas;
    }

    private static List<String> avisos(Map<String, PaginaLida> paginas) {
        List<String> avisos = new ArrayList<>();
        int imagens = paginas.values().stream().mapToInt(pagina -> pagina.texto().imagens).sum();
        int letras = paginas.values().stream().mapToInt(pagina -> pagina.texto().letrasDesenhadas).sum();
        if (imagens > 0) {
            avisos.add(imagens + (imagens == 1 ? " imagem não foi trazida." : " imagens não foram trazidas."));
        }
        if (letras > 0) {
            avisos.add(letras + (letras == 1 ? " letra é um desenho no livro e saiu" : " letras são desenhos no livro e saíram")
                + " como 〓.");
        }
        return avisos;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: transforma um endereço de dentro do livro no nome do arquivo no pacote.
     * <p>INVARIANTES DO DOMÍNIO: o resultado nunca sai do livro.
     * <p>COMPORTAMENTO EM CASO DE FALHA: endereço que sobe além da raiz lança {@link NovelException}.
     */
    private static String resolver(String daPagina, String destino) {
        String base = daPagina.contains("/") ? daPagina.substring(0, daPagina.lastIndexOf('/') + 1) : "";
        String limpo = decodificar(destino);
        Deque<String> partes = new ArrayDeque<>();
        for (String parte : (limpo.startsWith("/") ? limpo : base + limpo).split("/")) {
            if (parte.equals("..")) {
                if (partes.pollLast() == null) {
                    throw new NovelException("O EPUB tem um caminho que aponta para fora do livro. Ele não foi aberto.");
                }
            } else if (!parte.isEmpty() && !parte.equals(".")) {
                partes.addLast(parte);
            }
        }
        return String.join("/", partes);
    }

    private static String decodificar(String endereco) {
        try {
            return URLDecoder.decode(endereco.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException _) {
            return endereco;
        }
    }
}

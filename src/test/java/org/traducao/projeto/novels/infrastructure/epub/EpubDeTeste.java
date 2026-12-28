package org.traducao.projeto.novels.infrastructure.epub;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * PROPÓSITO DE NEGÓCIO: monta EPUBs pequenos com texto inventado, para os testes não dependerem de livro nenhum.
 *
 * <p>INVARIANTES DO DOMÍNIO: sem mudança nenhuma, o livro montado é válido: duas páginas, índice e ordem.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: erro de disco passa adiante.
 */
public final class EpubDeTeste {

    private final Map<String, byte[]> arquivos = new LinkedHashMap<>();
    private final StringBuilder itens = new StringBuilder();
    private final StringBuilder ordem = new StringBuilder();

    public EpubDeTeste() {
        com("META-INF/container.xml", """
            <?xml version="1.0"?>
            <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>
            <rootfile full-path="OEBPS/livro.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""");
    }

    /** O livro usado quando o teste não é sobre o conteúdo. */
    public static EpubDeTeste valido() {
        return new EpubDeTeste().pagina("p1", "<h1>第一章</h1><p><ruby>猫<rt>ねこ</rt></ruby>がいた。</p><p>朝だった。</p>")
            .pagina("p2", "<h1>第二章</h1><p>雨だった。</p>")
            .nav("<li><a href=\"p1.xhtml\">第一章</a></li><li><a href=\"p2.xhtml\">第二章</a></li>");
    }

    public EpubDeTeste com(String nome, String texto) {
        arquivos.put(nome, texto.getBytes(StandardCharsets.UTF_8));
        return this;
    }

    public EpubDeTeste sem(String nome) {
        arquivos.remove(nome);
        return this;
    }

    public EpubDeTeste com(String nome, byte[] bytes) {
        arquivos.put(nome, bytes);
        return this;
    }

    public EpubDeTeste pagina(String id, String corpo) {
        return paginaCrua(id, """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE html>
            <html xmlns="http://www.w3.org/1999/xhtml"><head><title>não é texto</title></head><body>%s</body></html>"""
            .formatted(corpo));
    }

    public EpubDeTeste paginaCrua(String id, String xhtml) {
        item(id, id + ".xhtml", "application/xhtml+xml", "");
        ordem.append("<itemref idref=\"").append(id).append("\"/>");
        return com("OEBPS/" + id + ".xhtml", xhtml);
    }

    public EpubDeTeste nav(String entradas) {
        item("nav", "nav.xhtml", "application/xhtml+xml", " properties=\"nav\"");
        ordem.append("<itemref idref=\"nav\"/>");
        return com("OEBPS/nav.xhtml", """
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>
            <nav epub:type="landmarks"><ol><li><a href="p2.xhtml">não é capítulo</a></li></ol></nav>
            <nav epub:type="toc"><ol>%s</ol></nav></body></html>""".formatted(entradas));
    }

    public EpubDeTeste ncx(String pontos) {
        item("ncx", "toc.ncx", "application/x-dtbncx+xml", "");
        return com("OEBPS/toc.ncx", """
            <?xml version="1.0"?>
            <!DOCTYPE ncx PUBLIC "-//NISO//DTD ncx 2005-1//EN" "http://www.daisy.org/z3986/2005/ncx-2005-1.dtd">
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><docTitle><text>não é capítulo</text></docTitle>
            <navMap>%s</navMap></ncx>""".formatted(pontos));
    }

    private void item(String id, String caminho, String tipo, String resto) {
        itens.append("<item id=\"%s\" href=\"%s\" media-type=\"%s\"%s/>".formatted(id, caminho, tipo, resto));
    }

    public Path gravar(Path arquivo) throws IOException {
        Map<String, byte[]> todos = new LinkedHashMap<>(arquivos);
        todos.putIfAbsent("OEBPS/livro.opf", """
            <package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/" version="3.0">
            <metadata><dc:title>猫の本</dc:title><dc:title>segundo</dc:title></metadata>
            <manifest>%s</manifest><spine>%s</spine></package>""".formatted(itens, ordem).getBytes(StandardCharsets.UTF_8));
        try (OutputStream saida = Files.newOutputStream(arquivo); ZipOutputStream zip = new ZipOutputStream(saida)) {
            for (Map.Entry<String, byte[]> entrada : todos.entrySet()) {
                zip.putNextEntry(new ZipEntry(entrada.getKey()));
                zip.write(entrada.getValue());
                zip.closeEntry();
            }
        }
        return arquivo;
    }
}

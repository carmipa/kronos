package org.traducao.projeto.novels.infrastructure.epub;

import org.traducao.projeto.novels.domain.NovelException;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.StringReader;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PROPÓSITO DE NEGÓCIO: lê o XML de dentro do EPUB sem deixar o arquivo buscar nada fora dele nem se multiplicar na
 * memória.
 *
 * <p>INVARIANTES DO DOMÍNIO: DTD e entidade externa desligadas; livro que declara as próprias entidades é recusado. Os
 * nomes comuns do HTML ({@code &nbsp;}, {@code &hellip;}) viram a letra que representam, porque livro de verdade os usa.
 *
 * <p>COMPORTAMENTO EM CASO DE FALHA: XML torto lança {@link NovelException}; nunca devolve um pedaço do texto.
 */
final class XmlSeguro {

    /** O que fazer a cada passo da leitura. */
    @FunctionalInterface
    interface Visita {
        void passo(XMLStreamReader leitor, int evento) throws XMLStreamException;
    }

    private static final XMLInputFactory FABRICA = fabrica();
    private static final Pattern DOCTYPE = Pattern.compile("(?i)<!DOCTYPE[^>\\[]*>");
    private static final Pattern DECLARA_ENTIDADE = Pattern.compile("(?i)<!DOCTYPE[^>]*\\[|<!ENTITY");
    private static final Pattern NOMEADA = Pattern.compile("&([A-Za-z][A-Za-z0-9]*);");
    private static final Map<String, String> LETRAS = Map.ofEntries(
        Map.entry("nbsp", "\u00A0"), Map.entry("ensp", "\u2002"), Map.entry("emsp", "\u2003"), Map.entry("thinsp", "\u2009"),
        Map.entry("hellip", "…"), Map.entry("mdash", "—"), Map.entry("ndash", "–"), Map.entry("horbar", "―"),
        Map.entry("ldquo", "“"), Map.entry("rdquo", "”"), Map.entry("lsquo", "‘"), Map.entry("rsquo", "’"),
        Map.entry("laquo", "«"), Map.entry("raquo", "»"), Map.entry("middot", "·"), Map.entry("bull", "•"),
        Map.entry("times", "×"), Map.entry("divide", "÷"), Map.entry("deg", "°"), Map.entry("copy", "©"),
        Map.entry("reg", "®"), Map.entry("trade", "™"), Map.entry("hearts", "♥"), Map.entry("rarr", "→"),
        Map.entry("larr", "←"), Map.entry("eacute", "é"), Map.entry("shy", ""), Map.entry("zwnj", ""), Map.entry("zwj", ""));

    private XmlSeguro() {
    }

    private static XMLInputFactory fabrica() {
        XMLInputFactory fabrica = XMLInputFactory.newDefaultFactory();
        fabrica.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        fabrica.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        fabrica.setProperty(XMLInputFactory.IS_COALESCING, true);
        return fabrica;
    }

    /**
     * PROPÓSITO DE NEGÓCIO: percorre um XML do livro do começo ao fim.
     * <p>INVARIANTES DO DOMÍNIO: a visita só recebe começo de marca, fim de marca e texto.
     * <p>COMPORTAMENTO EM CASO DE FALHA: {@link NovelException} dizendo que o livro está estragado.
     */
    static void percorrer(String xml, Visita visita) {
        if (DECLARA_ENTIDADE.matcher(xml).find()) {
            throw new NovelException("O EPUB declara entidades próprias, o que um livro não precisa. Ele não foi aberto.");
        }
        try {
            XMLStreamReader leitor;
            synchronized (FABRICA) {
                leitor = FABRICA.createXMLStreamReader(new StringReader(preparar(xml)));
            }
            while (leitor.hasNext()) {
                int evento = leitor.next();
                if (evento == XMLStreamReader.START_ELEMENT || evento == XMLStreamReader.END_ELEMENT
                    || evento == XMLStreamReader.CHARACTERS || evento == XMLStreamReader.CDATA) {
                    visita.passo(leitor, evento);
                }
            }
        } catch (XMLStreamException e) {
            throw new NovelException("O EPUB está estragado: o texto de uma parte dele não segue o formato.", e);
        }
    }

    private static String preparar(String xml) {
        // A declaração de codificação já foi usada para montar o texto e só atrapalharia aqui.
        String semDoctype = DOCTYPE.matcher(xml.stripLeading().replaceFirst("^<\\?xml[^>]*\\?>", "")).replaceAll("");
        return NOMEADA.matcher(semDoctype).replaceAll(nome -> Matcher.quoteReplacement(switch (nome.group(1)) {
            case "amp", "lt", "gt", "quot", "apos" -> nome.group();
            default -> LETRAS.getOrDefault(nome.group(1), "&amp;" + nome.group(1) + ";");
        }));
    }

    static String atributo(XMLStreamReader leitor, String nome) {
        for (int i = 0; i < leitor.getAttributeCount(); i++) {
            if (leitor.getAttributeLocalName(i).equals(nome)) {
                return leitor.getAttributeValue(i);
            }
        }
        return null;
    }
}

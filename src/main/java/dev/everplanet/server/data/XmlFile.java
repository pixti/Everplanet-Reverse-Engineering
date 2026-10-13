package dev.everplanet.server.data;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A GameDb / map file of the client ({@code *.bml.xml}, decoded to UTF-8 XML by the reference project).
 *
 * <p>The Python reference reads these files with regular expressions; here the JDK's DOM parser is used, which handles
 * attribute order, quoting and nesting correctly. All 446 map files and the GameDb files used parse as well-formed XML
 * (checked 2026-10-13).
 */
public final class XmlFile {

    private final Path path;
    private final Element root;

    private XmlFile(Path path, Element root) {
        this.path = path;
        this.root = root;
    }

    public static XmlFile load(Path file) {
        if (!Files.isRegularFile(file)) {
            throw new DataException("XML data file not found: " + file);
        }
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            Document doc = b.parse(file.toFile());
            return new XmlFile(file, doc.getDocumentElement());
        } catch (Exception e) {
            throw new DataException("cannot parse " + file + ": " + e.getMessage(), e);
        }
    }

    public Element root() {
        return root;
    }

    public Path path() {
        return path;
    }

    /** every element with this tag, in document order. */
    public List<Element> all(String tag) {
        return all(root, tag);
    }

    public static List<Element> all(Element scope, String tag) {
        NodeList nl = scope.getElementsByTagName(tag);
        List<Element> out = new ArrayList<>(nl.getLength());
        for (int i = 0; i < nl.getLength(); i++) {
            out.add((Element) nl.item(i));
        }
        return out;
    }

    /** the first element with this tag, or null. */
    public Element first(String tag) {
        return first(root, tag);
    }

    public static Element first(Element scope, String tag) {
        if (scope.getTagName().equals(tag)) {
            return scope;
        }
        NodeList nl = scope.getElementsByTagName(tag);
        return nl.getLength() > 0 ? (Element) nl.item(0) : null;
    }

    /** direct child elements. */
    public static List<Element> children(Element e) {
        List<Element> out = new ArrayList<>();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c) {
                out.add(c);
            }
        }
        return out;
    }

    /** attributes in document order. */
    public static Map<String, String> attributes(Element e) {
        Map<String, String> out = new LinkedHashMap<>();
        NamedNodeMap a = e.getAttributes();
        for (int i = 0; i < a.getLength(); i++) {
            out.put(a.item(i).getNodeName(), a.item(i).getNodeValue());
        }
        return out;
    }

    /** attribute value, or null when absent (DOM returns "" for both absent and empty). */
    public static String attr(Element e, String name) {
        return e.hasAttribute(name) ? e.getAttribute(name) : null;
    }

    /**
     * GameDb float text: plain ("0.4") or with the serializer's 'F' prefix ("F0.15"). Parsed as a double like Python's
     * {@code float(v.lstrip('F'))}.
     */
    public static double number(String text) {
        String t = text.trim();
        if (t.startsWith("F")) {
            t = t.substring(1);
        }
        return Double.parseDouble(t);
    }
}

package dev.everplanet.server.data;

import org.w3c.dom.Element;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Korean StringBag (GameDb/@kr/StringBag.bml.xml): [S k v] at the top and inside [Group k]. Script lines in the
 * map files write "#sb(Group.Key)" (PiSay msg="#sb(TextInRes.Tiger1)" = '거기 서라, 좀!'); the server puts the sentence
 * itself into PdZoSay (T3 #320). Unknown keys are left as written.
 */
public final class StringBag {

    private static final Pattern REF = Pattern.compile("#sb\\(([^)]*)\\)");

    private final Lazy<Map<String, String>> texts;

    public StringBag(DataRoot root) {
        this.texts = Lazy.of(() -> load(root));
    }

    private static Map<String, String> load(DataRoot root) {
        Map<String, String> out = new HashMap<>();
        if (!root.exists(DataRoot.GAMEDB_K + "StringBag.bml.xml")) {
            return out;
        }
        Element top = root.kGameDb("StringBag").root();
        for (Element e : XmlFile.children(top)) {
            if (e.getTagName().equals("S")) {
                out.put(e.getAttribute("k"), e.getAttribute("v"));
            } else if (e.getTagName().equals("Group")) {
                String g = e.getAttribute("k");
                for (Element s : XmlFile.all(e, "S")) {
                    out.put(g + "." + s.getAttribute("k"), s.getAttribute("v"));
                }
            }
        }
        return out;
    }

    /** the sentence of a key (a top-level key, else 'Group.key' of any group), or null. */
    public String text(String key) {
        Map<String, String> t = texts.get();
        String v = t.get(key);
        if (v == null) {
            String suffix = "." + key;
            v = t.entrySet().stream().filter(e -> e.getKey().endsWith(suffix)).map(Map.Entry::getValue).findFirst().orElse(null);
        }
        return v;
    }

    /** the text with every #sb(key) replaced by its sentence. */
    public String resolve(String text) {
        if (text == null || !text.contains("#sb(")) {
            return text;
        }
        Matcher m = REF.matcher(text);
        StringBuilder b = new StringBuilder();
        while (m.find()) {
            String v = texts.get().get(m.group(1));
            m.appendReplacement(b, Matcher.quoteReplacement(v != null ? v : m.group()));
        }
        m.appendTail(b);
        return b.toString();
    }
}

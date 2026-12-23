package gqlsuite;

import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.Frame;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import opensuite.core.ExtensionHooks;
import opensuite.core.HttpMessage;
import opensuite.core.HttpService;
import opensuite.core.SuiteContext;
import opensuite.core.ToolModule;
import opensuite.ui.ToolHost;

public class GqlSuite implements ToolModule {

    private SuiteContext ctx;

    private final ExtensionHooks.EditorTabFactory factory =
            (isRequest, editable) -> isRequest ? new GqlTab(editable) : null;

    @Override public String name() { return "gql suite"; }

    @Override public void init(SuiteContext ctx) {
        this.ctx = ctx;
        ctx.registerEditorTab(factory);
    }

    private final class VanishingTab extends JPanel {
        @Override public void addNotify() {
            super.addNotify();
            SwingUtilities.invokeLater(this::vanish);
        }

        private void vanish() {
            Frame frame = ctx == null ? null : ctx.frame();
            if (frame instanceof ToolHost host) {
                for (ToolModule t : List.copyOf(ctx.tools()))
                    if (t != GqlSuite.this && name().equals(t.name())) {
                        host.toolRemoved(t);
                        return;
                    }
            }
            if (getParent() instanceof JTabbedPane strip) {
                int at = strip.indexOfComponent(this);
                if (at >= 0) strip.remove(at);
            }
        }
    }

    @Override public ToolModule.Tab[] tabs() {
        return new Tab[]{ new Tab(name(), new VanishingTab()) };
    }

    private final class GqlTab implements ExtensionHooks.EditorTab {
        private final boolean editable;
        private final JTextArea queryArea;
        private final JTextArea variablesArea;
        private final JSplitPane split;
        private HttpMessage message;
        private volatile boolean loading, queryDirty, variablesDirty;

        GqlTab(boolean editable) {
            this.editable = editable;
            queryArea = area();
            variablesArea = area();
            DocumentListener mark = new DocumentListener() {
                @Override public void insertUpdate(DocumentEvent e) { touched(e); }
                @Override public void removeUpdate(DocumentEvent e) { touched(e); }
                @Override public void changedUpdate(DocumentEvent e) { touched(e); }
            };
            queryArea.getDocument().addDocumentListener(mark);
            variablesArea.getDocument().addDocumentListener(mark);
            split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                    titled("query", queryArea), titled("variables", variablesArea));
            split.setResizeWeight(0.6);
        }

        private void touched(DocumentEvent e) {
            if (loading) return;
            if (e.getDocument() == queryArea.getDocument()) queryDirty = true;
            else variablesDirty = true;
        }

        @Override public String caption() { return "GraphQL"; }

        @Override public JComponent component() { return split; }

        @Override public boolean enabledFor(HttpService svc, HttpMessage request) {
            return isGraphQL(request);
        }

        @Override public void setMessage(HttpService svc, HttpMessage request) {
            message = request;
            LinkedHashMap<String, String> fields =
                    Json.topLevelFields(request == null ? null : request.bodyText());
            String query = fields.get("query");
            String unquoted = query != null && Json.isQuotedString(query) ? Json.unquote(query) : "";
            loading = true;
            queryArea.setText(GraphQL.pretty(unquoted));
            queryArea.setCaretPosition(0);
            variablesArea.setText(displayOf(fields.get("variables")));
            variablesArea.setCaretPosition(0);
            loading = false;
            queryDirty = false;
            variablesDirty = false;
        }

        @Override public HttpMessage edited() {
            if (message == null || (!queryDirty && !variablesDirty)) return null;
            String query = queryArea.getText();
            String variables = variablesArea.getText().strip();
            LinkedHashMap<String, String> fields = Json.topLevelFields(message.bodyText());
            if (fields.isEmpty()) return null;
            StringBuilder body = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<String, String> f : fields.entrySet()) {
                String value = f.getValue();
                if (f.getKey().equals("query") && queryDirty) value = Json.quote(query);
                else if (f.getKey().equals("variables") && variablesDirty) value = variablesJson(variables);
                if (!first) body.append(',');
                first = false;
                body.append(Json.quote(f.getKey())).append(':').append(value);
            }
            if (queryDirty && !fields.containsKey("query")) {
                if (!first) body.append(',');
                body.append("\"query\":").append(Json.quote(query));
            }
            if (variablesDirty && !fields.containsKey("variables")) {
                if (body.length() > 1) body.append(',');
                body.append("\"variables\":").append(variablesJson(variables));
            }
            body.append('}');
            HttpMessage out = message.copy();
            out.setBody(body.toString().getBytes(StandardCharsets.UTF_8));
            out.updateContentLength();
            return out;
        }

        private static String displayOf(String raw) {
            if (raw == null || raw.equals("null")) return "";
            raw = raw.strip();
            if (Json.isQuotedString(raw)) return Json.unquote(raw);
            if (raw.startsWith("{") || raw.startsWith("[")) return Json.pretty(raw);
            return raw;
        }

        private static String variablesJson(String variables) {
            if (variables.isEmpty()) return "null";
            if (variables.startsWith("{") || variables.startsWith("[")) return variables;
            return Json.quote(variables);
        }

        private static JTextArea area() {
            JTextArea a = new JTextArea();
            a.setFont(new Font("Monospaced", Font.PLAIN, 12));
            a.setLineWrap(true);
            a.setWrapStyleWord(true);
            return a;
        }

        private static JComponent titled(String title, JTextArea area) {
            JPanel p = new JPanel(new BorderLayout());
            p.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
            p.add(new JLabel(title), BorderLayout.NORTH);
            p.add(new JScrollPane(area), BorderLayout.CENTER);
            return p;
        }
    }

    private static boolean isGraphQL(HttpMessage request) {
        if (request == null || !request.isRequest()) return false;
        String query = Json.topLevelFields(request.bodyText()).get("query");
        return query != null && !query.isEmpty() && Json.isQuotedString(query);
    }

    static final class GraphQL {
        static String pretty(String q) {
            StringBuilder out = new StringBuilder();
            int depth = 0;
            boolean lineHas = false;
            for (int i = 0; i < q.length(); ) {
                char c = q.charAt(i);
                if (c == '#') { int e = q.indexOf('\n', i); if (e < 0) e = q.length(); append(out, depth, q.substring(i, e)); i = e; lineHas = true; continue; }
                if (c == '"') {
                    // """ opens a block string: everything up to the closing
                    // """ is the value, braces, commas and newlines included, and
                    // its indentation is part of what the field means, so it is
                    // copied through untouched.
                    int e = q.startsWith("\"\"\"", i) ? blockStringEnd(q, i) : stringEnd(q, i, '"');
                    append(out, depth, q.substring(i, Math.min(e + 1, q.length())));
                    i = e + 1;
                    lineHas = true;
                    continue;
                }
                if (c == '\'') { int e = stringEnd(q, i, '\''); append(out, depth, q.substring(i, Math.min(e + 1, q.length()))); i = e + 1; lineHas = true; continue; }
                if (c == '{' || c == '[') { if (!lineHas) append(out, depth, ""); out.append(c).append('\n'); depth++; lineHas = false; i++; continue; }
                if (c == '}' || c == ']') { if (lineHas) out.append('\n'); depth = Math.max(0, depth - 1); append(out, depth, ""); out.append(c); lineHas = true; i++;
                    if (i < q.length() && (q.charAt(i) == ',')) { out.append(','); i++; }
                    out.append('\n'); lineHas = false; continue; }
                if (c == ',') { out.append(",\n"); lineHas = false; i++; continue; }
                if (c == '\n' || c == '\r') { i++; continue; }
                if (Character.isWhitespace(c)) { if (lineHas) out.append(' '); i++; continue; }
                if (!lineHas) append(out, depth, "");
                out.append(c);
                lineHas = true;
                i++;
            }
            return out.toString().stripTrailing();
        }

        private static int stringEnd(String s, int from, char quote) {
            for (int i = from + 1; i < s.length(); i++) {
                if (s.charAt(i) == '\\') i++;
                else if (s.charAt(i) == quote) return i;
            }
            return s.length();
        }

        /** The index of the last quote of the block string opened at {@code from}, or the end of the text when it is not closed. */
        private static int blockStringEnd(String s, int from) {
            for (int i = from + 3; i < s.length(); i++) {
                if (s.startsWith("\\\"\"\"", i)) { i += 3; continue; }
                if (s.startsWith("\"\"\"", i)) return i + 2;
            }
            return s.length() - 1;
        }

        private static void append(StringBuilder out, int depth, String text) {
            if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append(' ');
            out.append("  ".repeat(depth)).append(text);
        }
    }

    static final class Json {
        static LinkedHashMap<String, String> topLevelFields(String text) {
            LinkedHashMap<String, String> out = new LinkedHashMap<>();
            if (text == null) return out;
            int i = skip(text, 0);
            if (i >= text.length() || text.charAt(i) != '{') return out;
            i++;
            while (true) {
                i = skip(text, i);
                if (i >= text.length()) return out;
                char c = text.charAt(i);
                if (c == '}') return out;
                if (c != '"') { i++; continue; }
                int nameEnd = stringEnd(text, i);
                String name = unquote(text.substring(i, Math.min(nameEnd + 1, text.length())));
                if (name == null) name = "";
                i = skip(text, nameEnd + 1);
                if (i >= text.length() || text.charAt(i) != ':') return out;
                int valueStart = skip(text, i + 1);
                int valueEnd = valueEnd(text, valueStart);
                out.put(name, text.substring(valueStart, Math.max(valueStart, valueEnd)));
                i = valueEnd;
            }
        }

        static String pretty(String s) {
            StringBuilder out = new StringBuilder();
            int depth = 0;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '"') {
                    int end = stringEnd(s, i);
                    out.append(s, i, Math.min(end + 1, s.length()));
                    i = end;
                    continue;
                }
                if (c == '{' || c == '[') {
                    out.append(c).append('\n');
                    out.append("  ".repeat(++depth));
                } else if (c == '}' || c == ']') {
                    out.append('\n');
                    out.append("  ".repeat(Math.max(0, --depth)));
                    out.append(c);
                } else if (c == ',') {
                    out.append(",\n");
                    out.append("  ".repeat(depth));
                } else if (c == ':') {
                    out.append(": ");
                } else if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                } else {
                    out.append(c);
                }
            }
            return out.toString().strip();
        }

        static boolean isQuotedString(String raw) {
            return raw != null && raw.length() >= 2 && raw.charAt(0) == '"' && raw.charAt(raw.length() - 1) == '"';
        }

        static String unquote(String raw) {
            if (!isQuotedString(raw)) return null;
            StringBuilder out = new StringBuilder();
            for (int i = 1; i < raw.length() - 1; i++) {
                char c = raw.charAt(i);
                if (c != '\\') { out.append(c); continue; }
                if (i + 1 >= raw.length() - 1) { out.append('\\'); break; }
                char n = raw.charAt(++i);
                switch (n) {
                    case 'n' -> out.append('\n');
                    case 't' -> out.append('\t');
                    case 'r' -> out.append('\r');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case '/' -> out.append('/');
                    case '"' -> out.append('"');
                    case '\\' -> out.append('\\');
                    case 'u' -> {
                        int code = hex4(raw, i + 1);
                        if (code < 0) out.append("\\u");
                        else { out.append((char) code); i += 4; }
                    }
                    default -> out.append('\\').append(n);
                }
            }
            return out.toString();
        }

        /** The value of four hex digits at {@code at}, or -1 when they are not four hex digits. */
        private static int hex4(String s, int at) {
            if (at + 4 > s.length()) return -1;
            int value = 0;
            for (int i = at; i < at + 4; i++) {
                int digit = Character.digit(s.charAt(i), 16);
                if (digit < 0) return -1;
                value = value * 16 + digit;
            }
            return value;
        }

        static String quote(String s) {
            StringBuilder out = new StringBuilder("\"");
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    default -> { if (c < 0x20) out.append(String.format("\\u%04x", (int) c)); else out.append(c); }
                }
            }
            return out.append('"').toString();
        }

        private static int skip(String s, int i) {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
            return i;
        }

        private static int valueEnd(String s, int i) {
            if (i >= s.length()) return i;
            char c = s.charAt(i);
            if (c == '"') return Math.min(stringEnd(s, i) + 1, s.length());
            int depth = 0;
            boolean inString = false;
            char quote = 0;
            for (int k = i; k < s.length(); k++) {
                char d = s.charAt(k);
                if (inString) {
                    if (d == '\\') k++;
                    else if (d == quote) inString = false;
                    continue;
                }
                if (d == '"' || d == '\'') { inString = true; quote = d; continue; }
                if (d == '{' || d == '[') { depth++; continue; }
                if (d == '}' || d == ']') { depth--; if (depth == 0) return k + 1; continue; }
                if (depth == 0 && (d == ',' || d == ':')) return k;
                if (depth == 0 && Character.isWhitespace(d)) {
                    int j = skip(s, k);
                    if (j < s.length() && (s.charAt(j) == ',' || s.charAt(j) == '}')) return k;
                }
            }
            return s.length();
        }

        private static int stringEnd(String s, int fromQuote) {
            for (int i = fromQuote + 1; i < s.length(); i++) {
                if (s.charAt(i) == '\\') i++;
                else if (s.charAt(i) == '"') return i;
            }
            return s.length();
        }
    }
}

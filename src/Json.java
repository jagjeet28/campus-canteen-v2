import java.util.*;

/** Tiny JSON writer/parser so the project needs no external libraries besides the MySQL driver. */
public class Json {
    public static String toJson(Object o) { StringBuilder sb = new StringBuilder(); write(sb, o); return sb.toString(); }

    static void write(StringBuilder sb, Object o) {
        if (o == null) sb.append("null");
        else if (o instanceof Number || o instanceof Boolean) sb.append(o);
        else if (o instanceof Map<?, ?> m) {
            sb.append('{'); boolean f = true;
            for (var e : m.entrySet()) { if (!f) sb.append(','); f = false; write(sb, String.valueOf(e.getKey())); sb.append(':'); write(sb, e.getValue()); }
            sb.append('}');
        } else if (o instanceof Collection<?> c) {
            sb.append('['); boolean f = true;
            for (var x : c) { if (!f) sb.append(','); f = false; write(sb, x); }
            sb.append(']');
        } else {
            sb.append('"');
            for (char ch : o.toString().toCharArray()) {
                switch (ch) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> { if (ch < 32) sb.append(String.format("\\u%04x", (int) ch)); else sb.append(ch); }
                }
            }
            sb.append('"');
        }
    }

    private final String s; private int i;
    private Json(String s) { this.s = s; }

    public static Object parse(String s) {
        if (s == null || s.isBlank()) return new HashMap<String, Object>();
        try { return new Json(s).val(); } catch (RuntimeException e) { throw new ApiException(400, "Invalid JSON"); }
    }

    private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

    private Object val() {
        ws(); char c = s.charAt(i);
        if (c == '{') {
            i++; Map<String, Object> m = new LinkedHashMap<>(); ws();
            if (s.charAt(i) == '}') { i++; return m; }
            while (true) { ws(); String k = str(); ws(); i++; m.put(k, val()); ws(); if (s.charAt(i++) == '}') return m; }
        }
        if (c == '[') {
            i++; List<Object> l = new ArrayList<>(); ws();
            if (s.charAt(i) == ']') { i++; return l; }
            while (true) { l.add(val()); ws(); if (s.charAt(i++) == ']') return l; }
        }
        if (c == '"') return str();
        if (s.startsWith("true", i)) { i += 4; return true; }
        if (s.startsWith("false", i)) { i += 5; return false; }
        if (s.startsWith("null", i)) { i += 4; return null; }
        int st = i; while (i < s.length() && "+-.eE0123456789".indexOf(s.charAt(i)) >= 0) i++;
        return Double.parseDouble(s.substring(st, i));
    }

    private String str() {
        StringBuilder b = new StringBuilder(); i++;
        while (s.charAt(i) != '"') {
            char c = s.charAt(i++);
            if (c == '\\') {
                char n = s.charAt(i++);
                switch (n) {
                    case 'n' -> b.append('\n');
                    case 't' -> b.append('\t');
                    case 'r' -> b.append('\r');
                    case 'u' -> { b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; }
                    default -> b.append(n);
                }
            } else b.append(c);
        }
        i++; return b.toString();
    }
}

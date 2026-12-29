package com.venombanchecker.app;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal JSON parser/serializer (objects, arrays, strings, numbers,
 * booleans, null). Keeps the app dependency-free and lets the checker
 * response validation be unit-tested on a plain JVM.
 */
final class Json {
    private final String s;
    private int i;
    private int depth;
    static final int MAX_DEPTH = 64;
    static final int MAX_TEXT = 4_000_000;

    private Json(String s) {
        String v = s == null ? "" : s;
        if (!v.isEmpty() && v.charAt(0) == '\uFEFF') v = v.substring(1);
        if (v.length() > MAX_TEXT) throw new IllegalArgumentException("too large");
        this.s = v;
    }

    static Object parse(String text) {
        Json p = new Json(text);
        p.ws();
        Object v = p.value();
        p.ws();
        if (p.i != p.s.length()) throw new IllegalArgumentException("trailing data");
        return v;
    }

    private void ws() {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++;
            else break;
        }
    }

    private Object value() {
        if (i >= s.length()) throw new IllegalArgumentException("unexpected end");
        char c = s.charAt(i);
        if (c == '{' || c == '[') {
            if (++depth > MAX_DEPTH) throw new IllegalArgumentException("too deep");
            try { return c == '{' ? object() : array(); }
            finally { depth--; }
        }
        if (c == '"') return string();
        if (c == 't') { expect("true"); return Boolean.TRUE; }
        if (c == 'f') { expect("false"); return Boolean.FALSE; }
        if (c == 'n') { expect("null"); return null; }
        return number();
    }

    private void expect(String lit) {
        if (!s.startsWith(lit, i)) throw new IllegalArgumentException("bad literal");
        i += lit.length();
    }

    private Map<String, Object> object() {
        Map<String, Object> m = new LinkedHashMap<>();
        i++; ws();
        if (i < s.length() && s.charAt(i) == '}') { i++; return m; }
        while (true) {
            ws();
            String k = string();
            ws();
            if (i >= s.length() || s.charAt(i) != ':') throw new IllegalArgumentException("expected :");
            i++; ws();
            m.put(k, value());
            ws();
            if (i >= s.length()) throw new IllegalArgumentException("unterminated object");
            char c = s.charAt(i++);
            if (c == '}') return m;
            if (c != ',') throw new IllegalArgumentException("expected , or }");
        }
    }

    private List<Object> array() {
        List<Object> l = new ArrayList<>();
        i++; ws();
        if (i < s.length() && s.charAt(i) == ']') { i++; return l; }
        while (true) {
            ws();
            l.add(value());
            ws();
            if (i >= s.length()) throw new IllegalArgumentException("unterminated array");
            char c = s.charAt(i++);
            if (c == ']') return l;
            if (c != ',') throw new IllegalArgumentException("expected , or ]");
        }
    }

    private String string() {
        if (i >= s.length() || s.charAt(i) != '"') throw new IllegalArgumentException("expected string");
        i++;
        StringBuilder b = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c == '\\') {
                if (i >= s.length()) break;
                char e = s.charAt(i++);
                switch (e) {
                    case '"': b.append('"'); break;
                    case '\\': b.append('\\'); break;
                    case '/': b.append('/'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw new IllegalArgumentException("bad unicode");
                        b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: throw new IllegalArgumentException("bad escape");
                }
            } else {
                b.append(c);
            }
        }
        throw new IllegalArgumentException("unterminated string");
    }

    private Number number() {
        int start = i;
        while (i < s.length() && "-+0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        if (start == i) throw new IllegalArgumentException("bad value");
        String n = s.substring(start, i);
        if (!n.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?"))
            throw new IllegalArgumentException("bad number");
        try {
            if (n.indexOf('.') >= 0 || n.indexOf('e') >= 0 || n.indexOf('E') >= 0) {
                double d = Double.parseDouble(n);
                if (Double.isNaN(d) || Double.isInfinite(d))
                    throw new IllegalArgumentException("bad number");
                return d;
            }
            try { return Long.parseLong(n); }
            catch (NumberFormatException big) {
                double d = Double.parseDouble(n);
                if (Double.isInfinite(d)) throw new IllegalArgumentException("bad number");
                return d;
            }
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("bad number");
        }
    }

    // ---- typed accessors (null-safe) ----
    @SuppressWarnings("unchecked")
    static Map<String, Object> obj(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    static String str(Map<String, Object> m, String k) {
        if (m == null) return null;
        Object v = m.get(k);
        if (v instanceof String) return (String) v;
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) return null;
            if (d == Math.floor(d) && Math.abs(d) < 9.0e15)
                return String.valueOf(((Number) v).longValue());
            return String.valueOf(v);
        }
        if (v instanceof Boolean) return String.valueOf(v);
        return null;
    }

    static Boolean bool(Map<String, Object> m, String k) {
        if (m == null) return null;
        Object v = m.get(k);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) {
            String t = ((String) v).trim().toLowerCase(java.util.Locale.ROOT);
            if ("true".equals(t) || "1".equals(t) || "yes".equals(t)) return Boolean.TRUE;
            if ("false".equals(t) || "0".equals(t) || "no".equals(t)) return Boolean.FALSE;
        }
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (d == 1.0) return Boolean.TRUE;
            if (d == 0.0) return Boolean.FALSE;
        }
        return null;
    }

    /** Credential-like key, spelling/case/separator variants included. */
    static boolean sensitiveKey(String key) {
        if (key == null) return true;
        String k = key.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9]", "");
        String[] bad = {"apikey","authcode","authtoken","accesstoken",
            "refreshtoken","session","sessionid","sessiontoken","cookie",
            "setcookie","credential","credentials","token","secret",
            "password","passwd","authorization","bearer","privatekey",
            "linkkey","synckey","confirmcode","otp","pin"};
        for (String b : bad) if (k.equals(b) || k.contains(b)) return true;
        return false;
    }

    /** Deep copy keeping only allowlisted scalar/nested keys, depth-capped. */
    static Object sanitize(Object v, java.util.Set<String> allow, int depth) {
        if (depth > 6) return null;
        if (v == null || v instanceof Boolean || v instanceof String) return v;
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            return (Double.isNaN(d) || Double.isInfinite(d)) ? null : v;
        }
        if (v instanceof Map) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                String k = String.valueOf(e.getKey());
                if (sensitiveKey(k)) continue;
                if (allow != null && !allow.contains(k)) continue;
                Object sv = sanitize(e.getValue(), null, depth + 1);
                if (sv != null) out.put(k, sv);
                if (out.size() >= 64) break;
            }
            return out;
        }
        if (v instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object o : (List<?>) v) {
                Object sv = sanitize(o, null, depth + 1);
                if (sv != null) out.add(sv);
                if (out.size() >= 128) break;
            }
            return out;
        }
        return null;
    }

    // ---- serializer ----
    static String write(Object o) {
        StringBuilder b = new StringBuilder();
        write(o, b);
        return b.toString();
    }

    private static void write(Object o, StringBuilder b) {
        if (o == null) { b.append("null"); return; }
        if (o instanceof String) { quote((String) o, b); return; }
        if (o instanceof Boolean) { b.append(o.toString()); return; }
        if (o instanceof Number) {
            double d = ((Number) o).doubleValue();
            b.append(Double.isNaN(d) || Double.isInfinite(d) ? "null" : o.toString());
            return;
        }
        if (o instanceof Map) {
            b.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                if (!first) b.append(',');
                first = false;
                quote(String.valueOf(e.getKey()), b);
                b.append(':');
                write(e.getValue(), b);
            }
            b.append('}');
            return;
        }
        if (o instanceof List) {
            b.append('[');
            boolean first = true;
            for (Object v : (List<?>) o) {
                if (!first) b.append(',');
                first = false;
                write(v, b);
            }
            b.append(']');
            return;
        }
        quote(String.valueOf(o), b);
    }

    private static void quote(String s, StringBuilder b) {
        b.append('"');
        for (int j = 0; j < s.length(); j++) {
            char c = s.charAt(j);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        b.append('"');
    }

    /** True when a stored value is a valid JSON list (corrupt guard). */
    static boolean isValidStoredList(String raw) {
        if (raw == null || raw.trim().isEmpty()) return true;
        try {
            return parse(raw) instanceof java.util.List;
        } catch (Exception e) {
            return false;
        }
    }

    /** True when a stored value is a valid JSON object. */
    static boolean isValidStoredObject(String raw) {
        if (raw == null || raw.trim().isEmpty()) return true;
        try {
            return parse(raw) instanceof java.util.Map;
        } catch (Exception e) {
            return false;
        }
    }
}

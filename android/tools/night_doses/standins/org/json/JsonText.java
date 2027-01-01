package org.json;

/** Reads and writes JSON for the two classes above. */
final class JsonText {
    private final String s;
    private int at = 0;

    JsonText(String text) {
        s = text;
    }

    Object whole() throws JSONException {
        Object v = value();
        if (peek() != 0) throw new JSONException("text after the end at " + at);
        return v;
    }

    private char peek() {
        while (at < s.length() && Character.isWhitespace(s.charAt(at))) at++;
        return at < s.length() ? s.charAt(at) : 0;
    }

    private void expect(char c) throws JSONException {
        if (peek() != c) throw new JSONException("expected " + c + " at " + at);
        at++;
    }

    private Object value() throws JSONException {
        char c = peek();
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return string();
        int from = at;
        while (at < s.length() && ",]} \n\t".indexOf(s.charAt(at)) < 0) at++;
        String word = s.substring(from, at);
        if (word.equals("null")) return JSONObject.NULL;
        if (word.equals("true") || word.equals("false")) return Boolean.valueOf(word);
        try {
            if (word.matches("-?[0-9]+")) {
                long n = Long.parseLong(word);
                if (n == (int) n) return (int) n;
                return n;
            }
            return Double.valueOf(word);
        } catch (NumberFormatException e) {
            throw new JSONException("not a value: " + word);
        }
    }

    private JSONObject object() throws JSONException {
        JSONObject o = new JSONObject();
        expect('{');
        while (peek() != '}') {
            if (!o.values.isEmpty()) expect(',');
            peek();
            String key = string();
            expect(':');
            o.values.put(key, value());
        }
        at++;
        return o;
    }

    private JSONArray array() throws JSONException {
        JSONArray a = new JSONArray();
        expect('[');
        while (peek() != ']') {
            if (!a.values.isEmpty()) expect(',');
            a.values.add(value());
        }
        at++;
        return a;
    }

    private String string() throws JSONException {
        expect('"');
        StringBuilder b = new StringBuilder();
        while (at < s.length() && s.charAt(at) != '"') {
            char c = s.charAt(at++);
            if (c != '\\') {
                b.append(c);
                continue;
            }
            char e = s.charAt(at++);
            if (e == 'u') {
                b.append((char) Integer.parseInt(s.substring(at, at + 4), 16));
                at += 4;
            } else {
                b.append(e == 'n' ? '\n' : e == 't' ? '\t' : e == 'r' ? '\r' : e);
            }
        }
        expect('"');
        return b.toString();
    }

    static String write(Object v) {
        if (v == null) return "null";
        if (!(v instanceof String)) return v.toString();
        StringBuilder b = new StringBuilder("\"");
        for (char c : ((String) v).toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < ' ') b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
}

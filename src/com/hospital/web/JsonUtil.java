package com.hospital.web;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class JsonUtil {

    private JsonUtil() {
    }

    public static String quote(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(value.length() + 2);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    public static String joinArray(List<String> jsonItems) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < jsonItems.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(jsonItems.get(i));
        }
        sb.append(']');
        return sb.toString();
    }

    public static Map<String, String> parseFlatObject(String json) {
        Map<String, String> result = new HashMap<>();
        if (json == null) {
            return result;
        }
        int len = json.length();
        int idx = skipWs(json, 0);
        if (idx >= len || json.charAt(idx) != '{') {
            return result;
        }
        idx++;

        while (idx < len) {
            idx = skipWs(json, idx);
            if (idx >= len || json.charAt(idx) == '}') {
                break;
            }
            if (json.charAt(idx) == ',') {
                idx++;
                continue;
            }
            if (json.charAt(idx) != '"') {
                break;
            }
            StringBuilder key = new StringBuilder();
            idx = readString(json, idx + 1, key);
            idx = skipWs(json, idx);
            if (idx >= len || json.charAt(idx) != ':') {
                break;
            }
            idx = skipWs(json, idx + 1);
            if (idx >= len) {
                break;
            }

            if (json.charAt(idx) == '"') {
                StringBuilder val = new StringBuilder();
                idx = readString(json, idx + 1, val);
                result.put(key.toString(), val.toString());
            } else {
                int start = idx;
                while (idx < len && json.charAt(idx) != ',' && json.charAt(idx) != '}' && !Character.isWhitespace(json.charAt(idx))) {
                    idx++;
                }
                String raw = json.substring(start, idx).trim();
                if (!"null".equals(raw)) {
                    result.put(key.toString(), raw);
                }
            }
        }
        return result;
    }

    private static int skipWs(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    private static int readString(String s, int i, StringBuilder out) {
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') {
                return i;
            }
            if (c == '\\' && i < s.length()) {
                char esc = s.charAt(i++);
                switch (esc) {
                    case '"', '\\', '/' -> out.append(esc);
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'u' -> {
                        if (i + 4 <= s.length()) {
                            int code = Integer.parseInt(s.substring(i, i + 4), 16);
                            out.append((char) code);
                            i += 4;
                        }
                    }
                    default -> out.append(esc);
                }
            } else {
                out.append(c);
            }
        }
        return i;
    }
}

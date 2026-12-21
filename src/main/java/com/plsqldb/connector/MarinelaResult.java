package com.plsqldb.connector;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimal JSON response model for MarinelaConnector.
 */
public final class MarinelaResult {
    public final boolean ok;
    public final String error;
    public final int statusCode;
    public final String rawJson;
    public final List<StatementResult> statements = new ArrayList<>();

    public MarinelaResult(boolean ok, String error, int statusCode, String rawJson) {
        this.ok = ok;
        this.error = error;
        this.statusCode = statusCode;
        this.rawJson = rawJson;
    }

    public static MarinelaResult fromJson(String json, int statusCode) {
        boolean ok = parseBoolean(json, "ok");
        String error = parseString(json, "error");
        MarinelaResult r = new MarinelaResult(ok, error, statusCode, json);
        // Parse statement objects minimally for columns/rows/messages/errors.
        r.statements.addAll(parseStatements(json));
        return r;
    }

    public static final class StatementResult {
        public String message;
        public String error;
        public List<String> columns = new ArrayList<>();
        public List<List<String>> rows = new ArrayList<>();
        public List<String> dbmsOutput = new ArrayList<>();
    }

    private static List<StatementResult> parseStatements(String json) {
        List<StatementResult> out = new ArrayList<>();
        String key = "\"statements\"";
        int i = json.indexOf(key);
        if (i < 0) return out;
        int arrStart = json.indexOf('[', i);
        if (arrStart < 0) return out;
        int arrEnd = matchingBracket(json, arrStart, '[', ']');
        if (arrEnd < 0) return out;
        int p = arrStart + 1;
        while (p < arrEnd) {
            int objStart = json.indexOf('{', p);
            if (objStart < 0 || objStart >= arrEnd) break;
            int objEnd = matchingBracket(json, objStart, '{', '}');
            if (objEnd < 0 || objEnd > arrEnd) break;
            String obj = json.substring(objStart, objEnd + 1);
            StatementResult sr = new StatementResult();
            sr.message = parseString(obj, "message");
            sr.error = parseString(obj, "error");
            sr.columns = parseStringArray(obj, "columns");
            sr.dbmsOutput = parseStringArray(obj, "dbmsOutput");
            sr.rows = parseRows(obj);
            out.add(sr);
            p = objEnd + 1;
        }
        return out;
    }

    private static List<List<String>> parseRows(String obj) {
        List<List<String>> rows = new ArrayList<>();
        String key = "\"rows\"";
        int i = obj.indexOf(key);
        if (i < 0) return rows;
        int arrStart = obj.indexOf('[', i);
        if (arrStart < 0) return rows;
        int arrEnd = matchingBracket(obj, arrStart, '[', ']');
        if (arrEnd < 0) return rows;
        int p = arrStart + 1;
        while (p < arrEnd) {
            int rowStart = obj.indexOf('[', p);
            if (rowStart < 0 || rowStart >= arrEnd) break;
            int rowEnd = matchingBracket(obj, rowStart, '[', ']');
            if (rowEnd < 0 || rowEnd > arrEnd) break;
            rows.add(parseStringArrayFromArray(obj.substring(rowStart, rowEnd + 1)));
            p = rowEnd + 1;
        }
        return rows;
    }

    private static List<String> parseStringArray(String obj, String field) {
        String key = "\"" + field + "\"";
        int i = obj.indexOf(key);
        if (i < 0) return new ArrayList<>();
        int arrStart = obj.indexOf('[', i);
        if (arrStart < 0) return new ArrayList<>();
        int arrEnd = matchingBracket(obj, arrStart, '[', ']');
        if (arrEnd < 0) return new ArrayList<>();
        return parseStringArrayFromArray(obj.substring(arrStart, arrEnd + 1));
    }

    private static List<String> parseStringArrayFromArray(String arr) {
        List<String> out = new ArrayList<>();
        int p = 0;
        while (p < arr.length()) {
            char c = arr.charAt(p);
            if (c == '"') {
                int[] next = parseJsonStringAt(arr, p);
                out.add(arr.substring(next[1], next[2])); // placeholder not used
                // parseJsonStringAt returns [endIndex, dummy, dummy] isn't convenient; use different approach
            }
            p++;
        }
        // simpler robust parse
        out.clear();
        p = 1; // skip [
        while (p < arr.length() - 1) {
            while (p < arr.length() && Character.isWhitespace(arr.charAt(p))) p++;
            if (p >= arr.length() || arr.charAt(p) == ']') break;
            if (arr.charAt(p) == ',') { p++; continue; }
            if (arr.startsWith("null", p)) { out.add(null); p += 4; continue; }
            if (arr.charAt(p) == '"') {
                StringParseResult spr = parseJsonString(arr, p);
                out.add(spr.value);
                p = spr.endIndex;
            } else {
                p++;
            }
        }
        return out;
    }

    private static int[] parseJsonStringAt(String s, int start) { return new int[] {start, 0, 0}; }

    private static String parseString(String json, String field) {
        String key = "\"" + field + "\"";
        int i = json.indexOf(key);
        if (i < 0) return null;
        int colon = json.indexOf(':', i + key.length());
        if (colon < 0) return null;
        int p = colon + 1;
        while (p < json.length() && Character.isWhitespace(json.charAt(p))) p++;
        if (p >= json.length()) return null;
        if (json.startsWith("null", p)) return null;
        if (json.charAt(p) != '"') return null;
        return parseJsonString(json, p).value;
    }

    private static boolean parseBoolean(String json, String field) {
        String key = "\"" + field + "\"";
        int i = json.indexOf(key);
        if (i < 0) return false;
        int colon = json.indexOf(':', i + key.length());
        if (colon < 0) return false;
        int p = colon + 1;
        while (p < json.length() && Character.isWhitespace(json.charAt(p))) p++;
        return json.startsWith("true", p);
    }

    private static final class StringParseResult {
        final String value;
        final int endIndex;
        StringParseResult(String value, int endIndex) { this.value = value; this.endIndex = endIndex; }
    }

    private static StringParseResult parseJsonString(String s, int quoteIndex) {
        StringBuilder sb = new StringBuilder();
        int p = quoteIndex + 1;
        while (p < s.length()) {
            char c = s.charAt(p++);
            if (c == '"') return new StringParseResult(sb.toString(), p);
            if (c == '\\') {
                if (p >= s.length()) break;
                char e = s.charAt(p++);
                switch (e) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'u' -> {
                        if (p + 4 <= s.length()) {
                            String hex = s.substring(p, p + 4);
                            try { sb.append((char) Integer.parseInt(hex, 16)); } catch (Exception ignored) { sb.append("\\u").append(hex); }
                            p += 4;
                        }
                    }
                    default -> sb.append(e);
                }
            } else {
                sb.append(c);
            }
        }
        return new StringParseResult(sb.toString(), p);
    }

    private static int matchingBracket(String s, int start, char open, char close) {
        int depth = 0;
        boolean inString = false;
        boolean esc = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (esc) { esc = false; continue; }
                if (c == '\\') { esc = true; continue; }
                if (c == '"') inString = false;
                continue;
            }
            if (c == '"') { inString = true; continue; }
            if (c == open) depth++;
            else if (c == close) {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }
}

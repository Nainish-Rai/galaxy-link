package local.galaxylink;

import java.util.*;

/** Flat test frames only. Writes what the Mac would send, and reads what Blood wrote. */
class JSONObject {
    final Map<String,Object> map = new LinkedHashMap<>();
    int length() { return map.size(); }
    Object opt(String k) { return map.get(k); }
    boolean optBoolean(String k) { return Boolean.TRUE.equals(opt(k)); }
    String optString(String k) { return String.valueOf(opt(k)); }
    int optInt(String k) { return ((Number)opt(k)).intValue(); }
    JSONObject put(String k, Object v) { map.put(k,v); return this; }

    static JSONObject message(String kind, Object... args) {
        JSONObject o = new JSONObject().put("kind",kind);
        for (int i = 0; i < args.length; i += 2) o.put((String)args[i],args[i+1]);
        return o;
    }
    byte[] line() {
        StringBuilder s = new StringBuilder("{");
        for (Map.Entry<String,Object> e : map.entrySet()) {
            if (s.length() > 1) s.append(',');
            quote(s,e.getKey());
            s.append(':');
            if (e.getValue() instanceof String) quote(s,(String)e.getValue()); else s.append(e.getValue());
        }
        return Core.utf8(s.append('}').toString());
    }
    private static void quote(StringBuilder out, String s) {
        out.append('"');
        for (char c : s.toCharArray()) {
            if (c < 32 || c == '"' || c == '\\' || Character.isSurrogate(c)) out.append(String.format("\\u%04x",(int)c));
            else out.append(c);
        }
        out.append('"');
    }
    static JSONObject parse(byte[] frame) {
        String s = new String(frame,java.nio.charset.StandardCharsets.UTF_8);
        if (!s.startsWith("{") || !s.endsWith("}\n")) throw new AssertionError("Not one line: " + s);
        JSONObject o = new JSONObject();
        for (int i = 1; s.charAt(i) != '}';) {
            if (s.charAt(i) == ',') i++;
            int end = s.indexOf('"',i+1);
            String key = s.substring(i+1,end);
            i = end + 2;
            if (s.charAt(i) == '"') {
                end = s.indexOf('"',i+1);
                String value = s.substring(i+1,end);
                if (value.indexOf('\\') >= 0) throw new AssertionError("Escapes are not used by these fixtures");
                o.put(key,value);
                i = end + 1;
            } else {
                end = i;
                while (",}".indexOf(s.charAt(end)) < 0) end++;
                String value = s.substring(i,end);
                o.put(key,value.equals("true") || value.equals("false") ? (Object)Boolean.valueOf(value) : (Object)Integer.valueOf(value));
                i = end;
            }
        }
        return o;
    }
}

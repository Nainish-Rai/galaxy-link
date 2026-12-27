package local.galaxylink;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** Reads the flat objects this app sends, so the 2.0 tests can keep looking at fields. */
class JSONObject extends HashMap<String,Object> {
    private static final Pattern FIELD = Pattern.compile("\"(\\w+)\":(\"((?:[^\"\\\\]|\\\\.)*)\"|true|false|-?\\d+)");
    static JSONObject parse(byte[] frame) {
        String s = new String(frame, StandardCharsets.UTF_8);
        if (!s.endsWith("}\n")) throw new AssertionError(s);
        JSONObject out = new JSONObject();
        for (Matcher m = FIELD.matcher(s); m.find();) {
            String v = m.group(2);
            out.put(m.group(1), m.group(3) != null ? m.group(3) : v.equals("true") || v.equals("false") ? (Object)Boolean.valueOf(v) : (Object)Integer.valueOf(v));
        }
        return out;
    }
    byte[] line() {
        StringBuilder s = new StringBuilder("{");
        for (Map.Entry<String,Object> e : entrySet()) {
            if (s.length() > 1) s.append(',');
            s.append('"').append(e.getKey()).append("\":");
            if (e.getValue() instanceof String) s.append('"').append(((String)e.getValue()).replace("\n", "\\n")).append('"');
            else s.append(e.getValue());
        }
        return Core.utf8(s.append('}').toString());
    }
}

package local.galaxylink;

import java.util.HashMap;

/** Small stable numbers for system objects, so Blood can compare them. Main thread only. */
final class Ids<T> {
    private HashMap<T,Long> before = new HashMap<>(), now = new HashMap<>();
    private long last;
    /** Starts a new reading. Objects missing from two readings in a row are forgotten. */
    void next() { before = now; now = new HashMap<>(); }
    long of(T value) {
        if (value == null) return 0;
        Long id = now.get(value);
        if (id == null) {
            id = before.get(value);
            if (id == null) id = ++last;
            now.put(value, id);
        }
        return id;
    }
    T find(long id) {
        for (HashMap.Entry<T,Long> e : now.entrySet()) if (e.getValue() == id) return e.getKey();
        return null;
    }
}

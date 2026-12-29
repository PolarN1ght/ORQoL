package com.linguafranca.core;

import java.util.concurrent.ConcurrentHashMap;

/** Session and service scoped. Only a new caller can initiate an attempt. */
public final class TranslationFailures {
    private record Failure(int count, long until) {}
    private final ConcurrentHashMap<String, Failure> entries = new ConcurrentHashMap<>();

    public boolean blocked(String key) {
        Failure f = entries.get(key);
        return f != null && (f.count >= 3 || System.currentTimeMillis() < f.until);
    }

    public synchronized void fail(String key) {
        Failure prior = entries.get(key);
        if (prior == null && entries.size() >= 8192) {
            var it = entries.keySet().iterator();
            if (it.hasNext()) entries.remove(it.next());
        }
        int count = prior == null ? 1 : Math.min(3, prior.count + 1);
        entries.put(key, new Failure(count, System.currentTimeMillis() + count * 60_000L));
    }

    public void success(String key) {
        entries.remove(key);
    }
}

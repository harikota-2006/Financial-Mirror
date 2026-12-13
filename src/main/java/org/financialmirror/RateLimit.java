package org.financialmirror;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class RateLimit {
    private record Window(long start, int count) {}
    private final Map<String, Window> windows = new HashMap<>();
    private final Clock clock;
    private long lastSweep;

    RateLimit(Clock clock) { this.clock = clock; }

    synchronized void check(String key, int limit) {
        long now = clock.instant().getEpochSecond();
        if (now < lastSweep || now - lastSweep >= 60) {
            windows.values().removeIf(window -> now < window.start() || now - window.start() >= 60);
            lastSweep = now;
        }
        Window window = windows.get(key);
        if (window == null || now - window.start() >= 60) {
            if (windows.size() >= 30_000) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
            windows.put(key, new Window(now, 1));
        } else {
            if (window.count() >= limit) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
            windows.put(key, new Window(window.start(), window.count() + 1));
        }
    }
}

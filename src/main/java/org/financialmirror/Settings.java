package org.financialmirror;

import java.net.URI;
import java.time.ZoneId;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
record Settings(URI origin, ZoneId zone, byte[] key, String from, int sessionHours, int reportHour) {
    @org.springframework.beans.factory.annotation.Autowired
    Settings(@Value("${mirror.origin}") String origin, @Value("${mirror.zone}") String zone,
             @Value("${mirror.secret-key}") String key, @Value("${mirror.mail-from}") String from,
             @Value("${mirror.session-hours}") int hours, @Value("${mirror.report-hour}") int reportHour,
             @Value("${server.servlet.session.cookie.secure}") boolean secure) {
        this(URI.create(origin), ZoneId.of(zone), Base64.getDecoder().decode(key), from, hours, reportHour);
        boolean local = "localhost".equals(this.origin.getHost()) || "127.0.0.1".equals(this.origin.getHost());
        if (this.origin.getHost() == null || this.origin.getRawUserInfo() != null || this.origin.getRawQuery() != null
            || this.origin.getRawFragment() != null || !this.origin.getPath().isEmpty()
            || !"https".equals(this.origin.getScheme()) && !(local && "http".equals(this.origin.getScheme()))
            || !local && !secure || this.key.length != 32 || hours < 1 || hours > 24 || reportHour < 0 || reportHour > 23) {
            throw new IllegalArgumentException("Invalid site origin, MFA key, session lifetime or report hour");
        }
    }
}

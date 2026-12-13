package org.financialmirror;

import java.io.IOException;
import java.util.Collections;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
class WebhookController {
    static final String TOKEN_HEADER = "X-Mirror-Token";
    private final Integration integration;
    private final RateLimit rate;
    private final Settings settings;

    WebhookController(Integration integration, RateLimit rate, Settings settings) {
        this.integration = integration;
        this.rate = rate;
        this.settings = settings;
    }

    @PostMapping(path={"/webhook/pennywise/test", "/webhook/pennywise/live"}, consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> receive(HttpServletRequest request) throws IOException {
        rate.check("webhook-ip:" + request.getRemoteAddr(), 500);
        var tokens = Collections.list(request.getHeaders(TOKEN_HEADER));
        if (tokens.size() != 1 || !tokens.getFirst().matches("[A-Za-z0-9_-]{43}")) return error(HttpStatus.UNAUTHORIZED);
        String token = tokens.getFirst();
        if (!"http".equals(settings.origin().getScheme()) && !request.isSecure() && !request.getLocalAddr().equals("127.0.0.1"))
            return error(HttpStatus.FORBIDDEN);
        String contentEncoding = request.getHeader(HttpHeaders.CONTENT_ENCODING);
        if (contentEncoding != null && !contentEncoding.equalsIgnoreCase("identity")) return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        if (request.getContentLengthLong() > PennyWise.MAX_BYTES) return error(HttpStatus.CONTENT_TOO_LARGE);
        rate.check("webhook-token:" + java.util.HexFormat.of().formatHex(Secrets.hash(token)), 450);
        byte[] body = request.getInputStream().readNBytes(PennyWise.MAX_BYTES + 1);
        if (body.length > PennyWise.MAX_BYTES) return error(HttpStatus.CONTENT_TOO_LARGE);
        HttpStatus status = integration.ingest(token, request.getRequestURI().endsWith("/test"), body);
        return status == HttpStatus.NO_CONTENT ? ResponseEntity.noContent().build() : error(status);
    }

    private static ResponseEntity<?> error(HttpStatus status) {
        return ResponseEntity.status(status).body(java.util.Map.of("code", switch (status) {
            case UNAUTHORIZED -> "INVALID_CREDENTIAL";
            case CONFLICT -> "SYNC_CONFLICT";
            case CONTENT_TOO_LARGE -> "PAYLOAD_TOO_LARGE";
            case UNSUPPORTED_MEDIA_TYPE -> "UNSUPPORTED_ENCODING";
            case FORBIDDEN -> "HTTPS_REQUIRED";
            default -> "INVALID_PAYLOAD";
        }));
    }
}

package org.financialmirror;

import java.io.Serializable;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class Security {
    private static final String ACTIVE = "lastUserActivity";
    record Identity(UUID owner, long version, Instant started, UUID view) implements Serializable {
        Identity(UUID owner, long version, Instant started) {
            this(owner, version, started, UUID.randomUUID());
        }
    }

    @Bean
    PasswordEncoder passwords() { return new Argon2PasswordEncoder(16, 32, 1, 19456, 2); }

    @Bean
    HttpSessionSecurityContextRepository contexts() { return new HttpSessionSecurityContextRepository(); }

    @Bean
    SecurityFilterChain securityChain(HttpSecurity http, Accounts accounts, Clock clock, Settings settings,
                                      @Value("${server.servlet.session.timeout}") String idleTimeout,
                                      HttpSessionSecurityContextRepository contexts) throws Exception {
        Duration idle = DurationStyle.detectAndParse(idleTimeout);
        if (idle.isNegative() || idle.isZero()) throw new IllegalArgumentException("Configure a positive session idle timeout");
        http.securityContext(config -> config.securityContextRepository(contexts))
            .requestCache(cache -> cache.disable())
            .csrf(csrf -> csrf.ignoringRequestMatchers("/webhook/pennywise/test", "/webhook/pennywise/live"))
            .cors(cors -> cors.disable())
            .headers(headers -> headers
                .contentSecurityPolicy(policy -> policy.policyDirectives(
                    "default-src 'none'; style-src 'self'; script-src 'self'; img-src 'self' data:; connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'"))
                .referrerPolicy(policy -> policy.policy(ReferrerPolicy.NO_REFERRER))
                .permissionsPolicyHeader(policy -> policy.policy("camera=(), microphone=(), geolocation=()"))
                .httpStrictTransportSecurity(hsts -> hsts.requestMatcher(request -> "https".equals(settings.origin().getScheme()))))
            .authorizeHttpRequests(auth -> auth.requestMatchers("/", "/error", "/health", "/privacy", "/assets/**",
                    "/simulation", "/auth/**", "/webhook/pennywise/test", "/webhook/pennywise/live").permitAll()
                .anyRequest().authenticated())
            .exceptionHandling(errors -> errors.authenticationEntryPoint((req, res, error) -> {
                if (req.getRequestURI().startsWith("/api/")) res.sendError(401);
                else res.sendRedirect("/auth/login");
            }))
            .logout(logout -> logout.logoutUrl("/logout").logoutSuccessUrl("/").deleteCookies("MIRROR_SESSION"))
            .addFilterBefore(new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                    response.setHeader("Cache-Control", "no-store");
                    response.setHeader("X-Request-ID", UUID.randomUUID().toString());
                    if (request.getServletPath().startsWith("/assets/")) {
                        chain.doFilter(request, response);
                        return;
                    }
                    if ("POST".equals(request.getMethod()) && request.getQueryString() != null) {
                        response.sendError(400);
                        return;
                    }
                    var authentication = SecurityContextHolder.getContext().getAuthentication();
                    if (authentication != null && authentication.getPrincipal() instanceof Identity identity
                        && (idleExpired(request, identity, clock.instant(), idle)
                        || Duration.between(identity.started(), clock.instant()).toHours() >= settings.sessionHours()
                        || !validSession(accounts, identity, response))) {
                        if (response.getStatus() == 503) return;
                        SecurityContextHolder.clearContext();
                        HttpSession session = request.getSession(false);
                        if (session != null) {
                            try { session.invalidate(); }
                            catch (IllegalStateException ignored) { /* Another request already ended the session. */ }
                        }
                    }
                    chain.doFilter(request, response);
                }
            }, AnonymousAuthenticationFilter.class);
        return http.build();
    }

    private static boolean validSession(Accounts accounts, Identity identity, HttpServletResponse response) {
        try {
            return accounts.validSession(identity.owner(), identity.version());
        } catch (org.springframework.dao.DataAccessResourceFailureException unavailable) {
            response.setStatus(503);
            response.setHeader("Retry-After", "5");
            return false;
        }
    }

    private static boolean idleExpired(HttpServletRequest request, Identity identity, Instant now, Duration idle) {
        HttpSession session = request.getSession(false);
        if (session == null) return !now.isBefore(identity.started().plus(idle));
        synchronized (session) {
            try {
                Instant last = session.getAttribute(ACTIVE) instanceof Instant time ? time : identity.started();
                if (!now.isBefore(last.plus(idle))) return true;
                String route = request.getRequestURI();
                if (!route.startsWith("/api/") && !route.startsWith("/assets/") && !route.equals("/health") && now.isAfter(last))
                    session.setAttribute(ACTIVE, now);
                return false;
            } catch (IllegalStateException e) { return true; }
        }
    }

    static void signIn(Identity identity, HttpServletRequest request, HttpServletResponse response,
                       HttpSessionSecurityContextRepository repository) {
        request.getSession().invalidate();
        request.getSession(true).setAttribute(ACTIVE, identity.started());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(identity, null, List.of()));
        SecurityContextHolder.setContext(context);
        repository.saveContext(context, request, response);
    }
}

package org.financialmirror;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties={"spring.datasource.url=${TEST_DATABASE_URL}", "mirror.origin=http://127.0.0.1:8080",
    "server.servlet.session.cookie.secure=false", "mirror.report-hour=0", "REPORT_FIRST_POLL_MILLIS=3600000"})
@AutoConfigureMockMvc
@Import(DatabaseFlowsTest.ClockConfig.class)
@EnabledIfEnvironmentVariable(named="RUN_DB_TESTS", matches="true")
class DatabaseFlowsTest {
    static final String PASSWORD = "A fictional test account passphrase";
    static final Instant START = Instant.parse("2026-12-14T05:00:00Z");
    static final class MutableClock extends Clock {
        volatile Instant now = START;
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        public Instant instant() { return now; }
    }

    @org.springframework.boot.test.context.TestConfiguration
    static class ClockConfig {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
        @Bean CaptureMail captureMail() { return new CaptureMail(); }
    }

    static class CaptureMail extends JavaMailSenderImpl {
        final List<SimpleMailMessage> sent = new ArrayList<>();
        int attempts;
        boolean failNext;
        @Override public void send(SimpleMailMessage message) {
            attempts++;
            if (failNext) {
                failNext = false;
                throw new MailSendException("Local test failure");
            }
            sent.add(message);
        }
        void clear() { sent.clear(); attempts = 0; failNext = false; }
    }

    @Autowired MutableClock clock;
    @Autowired Accounts accounts;
    @Autowired Integration sync;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired WeeklyReports reports;
    @Autowired CaptureMail mail;

    private final List<UUID> disposable = new ArrayList<>();

    @BeforeEach void fixedTime() { clock.now = START; mail.clear(); }

    @AfterEach void purgeDisposable() {
        disposable.forEach(id -> db.update("delete from owner where id=?", id));
    }

    private record User(Security.Identity identity, String email, byte[] key, List<String> codes) {}
    private record Link(String live, String test, String profile) {}

    private User person() {
        String email = "sample-" + UUID.randomUUID() + "@example.invalid";
        accounts.register(email, PASSWORD);
        UUID id = db.queryForObject("select id from owner where email=?", UUID.class, email);
        disposable.add(id);
        accounts.issue(email, "VERIFY");
        String verificationCode = mail.sent.getLast().getText().strip().lines().reduce((a,b) -> b).orElseThrow();
        assertThat(accounts.verify(verificationCode, PASSWORD)).isTrue();
        assertThat(accounts.verify(verificationCode, PASSWORD)).isFalse();
        byte[] testKey = Secrets.random(20);
        var identity = new Security.Identity(id, 0, clock.now);
        var codes = accounts.enroll(id, 0, testKey, code(testKey));
        assertThat(codes).hasSize(8);
        accounts.profile(identity, "Fictional profile", "student", "regular");
        return new User(identity, email, testKey, codes);
    }

    private String code(byte[] key) { return Secrets.totp(key, clock.now.getEpochSecond() / 30); }

    private Link setup(User user) {
        String profile = UUID.randomUUID().toString();
        String test = sync.configure(user.identity(), true, "Asia/Kolkata").token();
        assertThat(sync.ingest(test, true, body(profile, "test", UUID.randomUUID(), 1, 1,
            transaction("test_txn_1", "upsert", "250", clock.now), bank("test_account")))).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.status(user.identity().owner()).state()).isEqualTo("TESTED");
        assertThat(sync.status(user.identity().owner()).lastSuccess()).isNull();
        assertThat(count("ledger_entry", user)).isZero();
        String live = sync.configure(user.identity(), false, "Asia/Kolkata").token();
        return new Link(live, test, profile);
    }

    @Test void authMfaReplayResetAndSessionExpiry() throws Exception {
        User user = person();
        assertThat(accounts.passwordLogin(user.email(), PASSWORD)).isNotNull();
        assertThat(accounts.secondFactor(user.identity().owner(), 0, code(user.key()))).isFalse();
        clock.now = clock.now.plusSeconds(30);
        assertThat(accounts.secondFactor(user.identity().owner(), 0, code(user.key()))).isTrue();
        assertThat(accounts.secondFactor(user.identity().owner(), 0, code(user.key()))).isFalse();
        assertThat(accounts.secondFactor(user.identity().owner(), 0, user.codes().getFirst())).isTrue();
        assertThat(accounts.secondFactor(user.identity().owner(), 0, user.codes().getFirst())).isFalse();
        mvc.perform(post("/auth/login").param("email",user.email()).param("password",PASSWORD)).andExpect(status().isForbidden());
        var authentication = UsernamePasswordAuthenticationToken.authenticated(user.identity(), null, List.of());
        mvc.perform(get("/api/connection").with(authentication(authentication))).andExpect(status().isOk());
        clock.now = START.plus(Duration.ofHours(8));
        var recent = new org.springframework.mock.web.MockHttpSession();
        recent.setAttribute("lastUserActivity", clock.now.minusSeconds(10));
        mvc.perform(get("/api/connection").session(recent).with(authentication(authentication))).andExpect(status().isUnauthorized());

        accounts.issue(user.email(), "RESET");
        assertThat(mail.attempts).isEqualTo(2);
        String token = mail.sent.getLast().getText().strip().lines().reduce((a,b) -> b).orElseThrow();
        String replacement = "A different fictional passphrase";
        assertThat(accounts.reset(token, replacement, "invalid")).isFalse();
        assertThat(accounts.reset(token, replacement, user.codes().get(1))).isTrue();
        assertThat(accounts.reset(token, PASSWORD, user.codes().get(2))).isFalse();
        assertThat(accounts.validSession(user.identity().owner(), 0)).isFalse();
        assertThat(accounts.passwordLogin(user.email(), replacement)).isNotNull();
    }

    @Test void preauthCannotReadPrivateStateAndPollingDoesNotExtendIdleSession() throws Exception {
        User user = person();
        var pending = mvc.perform(post("/auth/login").with(csrf())
            .param("email", user.email()).param("password", PASSWORD))
            .andExpect(redirectedUrl("/auth/mfa")).andReturn().getRequest().getSession();
        String oldId = pending.getId();
        mvc.perform(get("/api/connection").session((org.springframework.mock.web.MockHttpSession) pending))
            .andExpect(status().isUnauthorized());
        var full = (org.springframework.mock.web.MockHttpSession) mvc.perform(post("/auth/mfa").with(csrf())
            .session((org.springframework.mock.web.MockHttpSession) pending).param("code", user.codes().getFirst()))
            .andExpect(redirectedUrl("/dashboard")).andReturn().getRequest().getSession();
        assertThat(full.getId()).isNotEqualTo(oldId);

        clock.now = START.plusSeconds(1199);
        mvc.perform(get("/api/connection").session(full)).andExpect(status().isOk());
        clock.now = START.plusSeconds(1200);
        mvc.perform(get("/api/connection").session(full)).andExpect(status().isUnauthorized());
    }

    @Test void webhookHttpLimitsRejectBeforeFinancialWrites() throws Exception {
        User user = person();
        Link link = setup(user);
        byte[] valid = live(link, transaction("txn_1", "upsert", "18.50", clock.now), "");
        mvc.perform(post("/webhook/pennywise/live").contentType(MediaType.TEXT_PLAIN)
            .header(WebhookController.TOKEN_HEADER, link.live()).content(valid)).andExpect(status().isUnsupportedMediaType());
        mvc.perform(post("/webhook/pennywise/live").contentType(MediaType.APPLICATION_JSON)
            .header(WebhookController.TOKEN_HEADER, Secrets.token(32)).content(valid)).andExpect(status().isUnauthorized());
        mvc.perform(post("/webhook/pennywise/live").contentType(MediaType.APPLICATION_JSON)
            .header(WebhookController.TOKEN_HEADER, link.live()).content(new byte[PennyWise.MAX_BYTES + 1]))
            .andExpect(status().is(413));
        assertThat(count("ledger_entry", user)).isZero();
        assertThat(sync.status(user.identity().owner()).state()).isEqualTo("AWAITING_FIRST_SYNC");

        for (int i=0; i<10; i++) {
            mvc.perform(post("/auth/verify").with(csrf()).with(request -> {
                request.setRemoteAddr("198.51.100.42");
                return request;
            }).param("token", "wrong").param("password", PASSWORD)).andExpect(status().isOk());
        }
        mvc.perform(post("/auth/verify").with(csrf()).with(request -> {
            request.setRemoteAddr("198.51.100.42");
            return request;
        }).param("token", "wrong").param("password", PASSWORD)).andExpect(status().isTooManyRequests());
    }

    @Test void ingestionIsolationReplaysStaleUpdatesAndLock() throws Exception {
        User first = person();
        User second = person();
        Link firstLink = setup(first);
        Link secondLink = setup(second);
        assertThat(sync.ingest(Secrets.token(32), false, new byte[0])).isEqualTo(HttpStatus.UNAUTHORIZED);
        var testBody = body(firstLink.profile(), "test", UUID.randomUUID(), 1, 1, transaction("test_txn_1", "upsert", "250", clock.now), bank("test_account"));
        assertThat(sync.ingest(firstLink.live(), false, testBody)).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(sync.status(first.identity().owner()).lastSuccess()).isNull();

        byte[] original = live(firstLink, transaction("txn_1", "upsert", "42.53", clock.now), bank("account_Sample_1234"));
        assertThat(sync.ingest(firstLink.live(), false, original)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.ingest(secondLink.live(), false, live(secondLink, transaction("txn_2", "upsert", "9.91", clock.now), ""))).isEqualTo(HttpStatus.NO_CONTENT);
        clock.now = clock.now.plusSeconds(1);
        assertThat(sync.ingest(firstLink.live(), false, original)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.status(first.identity().owner()).lastSuccess()).isEqualTo(START);
        assertThat(count("ledger_entry", first)).isEqualTo(1);
        assertThat(count("account_snapshot", first)).isEqualTo(1);
        assertThat(count("account_snapshot", second)).isZero();
        var firstAuth = UsernamePasswordAuthenticationToken.authenticated(first.identity(), null, List.of());
        var secondAuth = UsernamePasswordAuthenticationToken.authenticated(second.identity(), null, List.of());
        mvc.perform(get("/dashboard").with(authentication(firstAuth))).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store")).andExpect(content().string(org.hamcrest.Matchers.containsString("42.53")));
        mvc.perform(get("/dashboard").with(authentication(secondAuth))).andExpect(status().isOk())
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("42.53"))));
        mvc.perform(post("/transactions/category").with(authentication(secondAuth)).with(csrf())
            .param("id","txn_1").param("category","Shopping")).andExpect(status().isNotFound());
        mvc.perform(post("/transactions/category").with(authentication(firstAuth))
            .param("id","txn_1").param("category","Shopping")).andExpect(status().isForbidden());
        mvc.perform(post("/transactions/category").with(authentication(firstAuth)).with(csrf())
            .param("id","txn_1").param("category","Shopping")).andExpect(status().is3xxRedirection());

        assertThat(sync.ingest(firstLink.live(), false, live(firstLink, transaction("txn_1", "upsert", "10.00", clock.now), ""))).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(db.queryForObject("select category_override from ledger_entry where owner_id=?", String.class, first.identity().owner())).isEqualTo("Shopping");
        clock.now = clock.now.plusSeconds(1);
        assertThat(sync.ingest(firstLink.live(), false, live(firstLink, transaction("txn_1", "delete", "", clock.now), ""))).isEqualTo(HttpStatus.NO_CONTENT);
        clock.now = clock.now.plusSeconds(1);
        assertThat(sync.ingest(firstLink.live(), false, live(firstLink, transaction("txn_1", "upsert", "1", START), ""))).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(db.queryForObject("select deleted from ledger_entry where owner_id=?", Boolean.class, first.identity().owner())).isTrue();
        assertThat(count("account_snapshot", first)).isZero();

        Instant success = sync.status(first.identity().owner()).lastSuccess();
        clock.now = success.plusSeconds(86399);
        assertThat(sync.status(first.identity().owner()).state()).isEqualTo("CONNECTED");
        clock.now = success.plusSeconds(86400);
        var reauth = UsernamePasswordAuthenticationToken.authenticated(new Security.Identity(first.identity().owner(), 0, clock.now), null, List.of());
        mvc.perform(get("/reports").with(authentication(reauth))).andExpect(status().isForbidden())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("Financial views paused")));
        mvc.perform(post("/transactions/category").with(authentication(reauth)).with(csrf())
            .param("id","txn_1").param("category","Shopping")).andExpect(status().isForbidden());
        assertThat(sync.ingest(firstLink.live(), false, live(firstLink, transaction("txn_3", "upsert", "2.999", clock.now), ""))).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(sync.status(first.identity().owner()).state()).isEqualTo("LOCKED");
        assertThat(sync.ingest(firstLink.live(), false, live(firstLink, "", ""))).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.status(first.identity().owner()).state()).isEqualTo("CONNECTED");
    }

    @Test void multipartSnapshotAndConcurrentDeleteRevokeAccess() throws Exception {
        User user = person();
        Link link = setup(user);
        UUID run = UUID.randomUUID();
        byte[] partOne = body(link.profile(), "since_last_success", run, 1, 2, "", bank("account_Sample_1234"));
        byte[] partTwo = body(link.profile(), "since_last_success", run, 2, 2, transaction("txn_9", "upsert", "7", clock.now), "");
        assertThat(sync.ingest(link.live(), false, partTwo)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.status(user.identity().owner()).lastSuccess()).isNull();
        assertThat(count("account_snapshot", user)).isZero();
        assertThat(sync.ingest(link.live(), false, partOne)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(count("account_snapshot", user)).isEqualTo(1);
        clock.now = clock.now.plusSeconds(1);
        byte[] upcoming = live(link, transaction("txn_10", "upsert", "10", clock.now), "");
        var release = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<HttpStatus> delivery = pool.submit(() -> { release.await(); return sync.ingest(link.live(), false, upcoming); });
            Future<Boolean> deletion = pool.submit(() -> { release.await(); return accounts.secureAction(user.identity(), PASSWORD, user.codes().getFirst(), null); });
            release.countDown();
            assertThat(delivery.get(10, TimeUnit.SECONDS)).isIn(HttpStatus.NO_CONTENT, HttpStatus.UNAUTHORIZED);
            assertThat(deletion.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(accounts.validSession(user.identity().owner(), 0)).isFalse();
        assertThat(sync.ingest(link.live(), false, upcoming)).isEqualTo(HttpStatus.UNAUTHORIZED);
        for (String table : List.of("integration","ledger_entry","account_snapshot","source_batch","recovery_code","auth_token","weekly_report","report_mail"))
            assertThat(count(table, user)).as(table).isZero();
    }

    @Test void reportRevisionsAreIdempotentAndSmtpRetries() {
        User user = person();
        Link link = setup(user);
        Instant prior = clock.now.minus(Duration.ofDays(2));
        assertThat(sync.ingest(link.live(), false, live(link, transaction("txn_1", "upsert", "10", prior), ""))).isEqualTo(HttpStatus.NO_CONTENT);
        mail.clear();
        mail.failNext = true;
        reports.run();
        reports.run();
        assertThat(count("weekly_report",user)).isEqualTo(1);
        assertThat(count("report_mail",user)).isEqualTo(1);
        assertThat(mail.attempts).isEqualTo(1);
        clock.now = clock.now.plusSeconds(61);
        reports.run();
        reports.run();
        assertThat(mail.attempts).isEqualTo(2);
        db.update("update ledger_entry set category_override='Shopping' where owner_id=?",user.identity().owner());
        sync.reportsDirty(user.identity().owner());
        reports.run();
        assertThat(count("weekly_report",user)).isEqualTo(2);
        assertThat(count("report_mail",user)).isEqualTo(1);
        assertThat(mail.attempts).isEqualTo(2);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"uninstall", "phone offline", "delivery disabled", "Android delay"})
    void silentPhoneCannotBeDiagnosedFromMissingRuns(String cause) throws Exception {
        User user = person();
        Link link = setup(user);
        UUID id = user.identity().owner();
        byte[] initial = live(link, transaction("txn_31","upsert","78.40", START), bank("account_Sample_1234"));
        assertThat(sync.ingest(link.live(), false, initial)).isEqualTo(HttpStatus.NO_CONTENT);
        mail.clear();
        // Each phone-side cause has the same wire trace, until delivery resumes.
        clock.now = START.plusSeconds(86399);
        var actor = authentication(UsernamePasswordAuthenticationToken.authenticated(new Security.Identity(id, 0, clock.now), null, List.of()));
        mvc.perform(get("/dashboard").with(actor)).andExpect(status().isOk())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("78.40")));
        String test = sync.configure(user.identity(), true, "Asia/Kolkata").token();
        byte[] synthetic = body(link.profile(), "test", UUID.randomUUID(), 1, 1,
            transaction("test_txn_1", "upsert", "250", clock.now), bank("test_account"));
        assertThat(sync.ingest(test, true, synthetic)).isEqualTo(HttpStatus.NO_CONTENT);
        clock.now = START.plusSeconds(86400);
        assertThat(sync.ingest(link.live(), false, initial)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.ingest(link.live(), false, synthetic)).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(sync.ingest(test, true, synthetic)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.ingest(Secrets.token(32), false, live(link,"",""))).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(sync.ingest(link.live(), false, "{".getBytes(StandardCharsets.UTF_8))).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(sync.status(id).lastSuccess()).as(cause).isEqualTo(START);
        for (String route : List.of("/dashboard","/reports","/dashboard?period=year","/reports?period=past",
                "/dashboard?category=Shopping","/dashboard?period=custom&from=2026-12-01&to=2026-12-31")) {
            mvc.perform(get(route).with(actor)).andExpect(status().isForbidden()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().string(org.hamcrest.Matchers.allOf(org.hamcrest.Matchers.containsString("Resynchronize"),
                    org.hamcrest.Matchers.containsString("Delete account"),org.hamcrest.Matchers.containsString("Log out"),
                    org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Fictional Cafe")),
                    org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("78.40")))));
        }
        clock.now = START.plus(Duration.ofDays(17));
        reports.run();
        assertThat(mail.attempts).isZero();
        assertThat(count("ledger_entry", user)).isOne();
        assertThat(count("account_snapshot", user)).isOne();
        assertThat(sync.status(id).state()).isEqualTo("LOCKED");
        assertThat(sync.ingest(link.live(), false, live(link, "", bank("account_Sample_1234")))).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.status(id).state()).isEqualTo("CONNECTED");
        assertThat(sync.status(id).lastSuccess()).isEqualTo(clock.now);
        assertThat(count("ledger_entry", user)).isOne();
    }

    @Test void rotationMustNotCombineOldAndCurrentCredentialBatches() {
        User user = person();
        Link link = setup(user);
        UUID run = UUID.randomUUID();
        byte[] one = body(link.profile(),"since_last_success",run,1,2,"",bank("account_Sample_1234"));
        byte[] two = body(link.profile(),"since_last_success",run,2,2,"","");
        assertThat(sync.ingest(link.live(),false,one)).isEqualTo(HttpStatus.NO_CONTENT);
        String renewed = sync.configure(user.identity(),false,"Asia/Kolkata").token();
        assertThat(sync.ingest(link.live(),false,two)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(sync.ingest(renewed,false,two)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.status(user.identity().owner()).lastSuccess()).isNull();
        assertThat(count("account_snapshot",user)).isZero();
        assertThat(sync.ingest(renewed,false,one)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.status(user.identity().owner()).state()).isEqualTo("CONNECTED");
    }

    @Test void invalidConfigurationAndCategoryReturnClientErrors() throws Exception {
        User user = person();
        var actor = authentication(UsernamePasswordAuthenticationToken.authenticated(user.identity(), null, List.of()));
        mvc.perform(post("/connection").with(actor).with(csrf()).param("consent","true").param("action","test")
            .param("zone","invalid/time")).andExpect(status().isBadRequest());
        Link link = setup(user);
        sync.ingest(link.live(),false,live(link, transaction("txn_1","upsert","40", START),""));
        mvc.perform(post("/transactions/category").with(actor).with(csrf()).param("category","bad")
            .param("id","txn_1")).andExpect(status().isBadRequest());
    }

    @Test void incompleteOrInvalidDeliveryDoesNotChangeLastSuccess() {
        User user = person();
        Link link = setup(user);
        UUID id = user.identity().owner();
        assertThat(sync.ingest(link.live(),false,live(link, "",bank("account_Sample_1234")))).isEqualTo(HttpStatus.NO_CONTENT);
        clock.now = START.plusSeconds(86400);
        byte[] first = body(link.profile(),"since_last_success",UUID.randomUUID(),1,2,"","");
        assertThat(sync.ingest(link.live(),false,first)).isEqualTo(HttpStatus.NO_CONTENT);
        String good = transaction("txn_1","upsert","500",clock.now);
        String bad = transaction("txn_2","upsert","3.012",clock.now);
        assertThat(sync.ingest(link.live(),false,live(link, good + "," + bad,""))).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(sync.status(id).state()).isEqualTo("LOCKED");
        assertThat(count("ledger_entry",user)).isZero();
        assertThat(count("account_snapshot",user)).isOne();
    }

    @Test void accountSecurityChangeRevokesExistingWebhook() {
        User user = person();
        Link link = setup(user);
        byte[] replacement = Secrets.random(20);
        var codes = accounts.replaceFactor(user.identity(), PASSWORD, user.codes().getFirst(), replacement, code(replacement));
        assertThat(codes).hasSize(8);
        assertThat(accounts.validSession(user.identity().owner(),0)).isFalse();
        assertThat(sync.ingest(link.live(),false,live(link,"",""))).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test void concurrentRetryAndCorrectionAreIdempotent() throws Exception {
        User user = person();
        Link link = setup(user);
        String rows = java.util.stream.IntStream.rangeClosed(1, 250)
            .mapToObj(i -> transaction("txn_"+i,"upsert","0.01",clock.now))
            .collect(java.util.stream.Collectors.joining(","));
        byte[] request = live(link,rows,bank("account_Sample_1234"));
        var gate = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = java.util.stream.IntStream.range(0,12).mapToObj(i -> workers.submit(() -> {
                gate.await();
                return sync.ingest(link.live(),false,request);
            })).toList();
            gate.countDown();
            for (var result : results) assertThat(result.get(20,TimeUnit.SECONDS)).isEqualTo(HttpStatus.NO_CONTENT);
        }
        assertThat(count("source_batch",user)).isOne();
        assertThat(count("ledger_entry",user)).isEqualTo(250);
        assertThat(count("account_snapshot",user)).isOne();
        assertThat(db.queryForObject("select sum(amount) from ledger_entry where owner_id=?",
            java.math.BigDecimal.class,user.identity().owner())).isEqualByComparingTo("2.50");
        var actor = authentication(UsernamePasswordAuthenticationToken.authenticated(user.identity(),null,List.of()));
        mvc.perform(get("/dashboard").with(actor).param("category","Food & dining").param("page","21")
            .param("account","Sample •1234").param("sort","amount-asc"))
            .andExpect(status().isOk()).andExpect(model().attribute("count",250))
            .andExpect(model().attribute("pages",21)).andExpect(model().attribute("rows",org.hamcrest.Matchers.hasSize(10)));
        for (String filter : List.of("page","sort","period","category"))
            mvc.perform(get("/dashboard").with(actor).param(filter,"invalid")).andExpect(status().isBadRequest());
    }

    @Test void invalidOrForeignDeliveryCannotKeepAccountFresh() throws Exception {
        User user = person();
        Link link = setup(user);
        UUID batch = UUID.randomUUID();
        byte[] data = body(link.profile(),"since_last_success",batch,1,1,"","");
        assertThat(sync.ingest(link.live(),false,data)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.ingest(link.live(),false,body(link.profile(),"since_last_success",batch,1,1,
            transaction("txn_4","upsert","1",clock.now),""))).isEqualTo(HttpStatus.CONFLICT);
        clock.now = START.plusSeconds(86400);
        Instant last = sync.status(user.identity().owner()).lastSuccess();
        assertThat(sync.ingest(link.test(),true,data)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(sync.ingest(link.live(),false,body(UUID.randomUUID().toString(),"since_last_success",UUID.randomUUID(),
            1,1,"",""))).isEqualTo(HttpStatus.CONFLICT);
        mvc.perform(post("/webhook/pennywise/live").header(WebhookController.TOKEN_HEADER,link.live(),link.live())
            .contentType(MediaType.APPLICATION_JSON).content(data)).andExpect(status().isUnauthorized());
        mvc.perform(post("/webhook/pennywise/live").header(WebhookController.TOKEN_HEADER,link.live())
            .header("Content-Encoding","gzip").contentType(MediaType.APPLICATION_JSON).content(data))
            .andExpect(status().isUnsupportedMediaType());
        mvc.perform(post("/webhook/pennywise/live").header(WebhookController.TOKEN_HEADER,Secrets.token(32))
            .contentType(MediaType.APPLICATION_JSON).content(data)).andExpect(status().isUnauthorized());
        assertThat(sync.status(user.identity().owner()).lastSuccess()).isEqualTo(last);
        assertThat(sync.status(user.identity().owner()).state()).isEqualTo("LOCKED");
        sync.disconnect(user.identity());
        assertThat(sync.ingest(link.live(),false,data)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(sync.status(user.identity().owner()).state()).isEqualTo("NOT_CONFIGURED");
    }

    @Test void reportBoundaryAndEarliestSupportedTransaction() {
        User user = person();
        Link link = setup(user);
        String oldest = transaction("txn_1","upsert","1.25",Instant.parse("1970-01-01T00:00:00Z"));
        String sunday = transaction("txn_2","upsert","2.30",Instant.parse("2026-12-13T18:29:59Z"));
        String monday = transaction("txn_3","upsert","3.50",Instant.parse("2026-12-13T18:30:00Z"));
        assertThat(sync.ingest(link.live(),false,live(link,String.join(",",oldest,sunday,monday),"")))
            .isEqualTo(HttpStatus.NO_CONTENT);
        reports.run();
        assertThat(count("weekly_report",user)).isEqualTo(2);
        assertThat(db.queryForObject("select expenses from weekly_report where owner_id=? and week_start='2026-12-07'",
            java.math.BigDecimal.class,user.identity().owner())).isEqualByComparingTo("2.30");
    }

    @Test void accountCodesHaveCooldownExpiryAndPasswordRevocation() throws Exception {
        User user = person();
        mail.clear();
        accounts.issue(user.email(),"RESET");
        accounts.issue(user.email(),"RESET");
        assertThat(mail.sent).hasSize(1);
        String token = mail.sent.getFirst().getText().strip().lines().reduce((a,b)->b).orElseThrow();
        clock.now = START.plusSeconds(900);
        assertThat(accounts.reset(token,PASSWORD,user.codes().getFirst())).isFalse();
        assertThat(accounts.secondFactor(user.identity().owner(),0,user.codes().getFirst())).isTrue();
        var actor = authentication(UsernamePasswordAuthenticationToken.authenticated(
            new Security.Identity(user.identity().owner(),0,clock.now),null,List.of()));
        mvc.perform(post("/account/delete").with(actor).with(csrf()).param("code",user.codes().get(1))
            .param("password",PASSWORD)).andExpect(status().isOk()).andExpect(model().attribute("page","delete"));
        mvc.perform(post("/settings/password").with(actor).with(csrf()).param("password",PASSWORD)
            .param("newPassword","Replacement password for testing").param("code",user.codes().get(1)))
            .andExpect(redirectedUrl("/auth/login"));
        mvc.perform(get("/api/connection").with(actor)).andExpect(status().isUnauthorized());
        assertThat(accounts.passwordLogin(user.email(),PASSWORD)).isNull();
        assertThat(accounts.passwordLogin(user.email(),"Replacement password for testing")).isNotNull();
    }

    @Test void malformedJsonAndInvalidFinancialShapesAreRejected() {
        User user = person();
        Link link = setup(user);
        String original = new String(live(link,transaction("txn_1","upsert","4.50",clock.now),
            bank("account_Sample_1234")),StandardCharsets.UTF_8);
        for (String malformed : List.of("", "{", "null", original+"{}", original.replace("4.50","1e3"),
            original.replace("4.50","0.00"), original.replace("4.50","-1.00"), original.replace("INR","EUR"),
            original.replace("2.28.0","1.0.0"), original.replace("txn_1","test_txn_1"),
            original.replace("account_Sample_1234","test_account"), original.replace("EXPENSE","UNKNOWN"),
            original.replace("\"index\":1","\"index\":1,\"index\":1"), original.replace("\"count\":1","\"count\":401"),
            original.replace("\"merchant\"","\"unexpected\""),original.replace("\"is_wallet\":false","\"is_wallet\":true"))) {
            assertThat(sync.ingest(link.live(),false,malformed.getBytes(StandardCharsets.UTF_8))).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(sync.status(user.identity().owner()).lastSuccess()).isNull();
        assertThat(count("ledger_entry",user)).isZero();
    }

    @Test void publicAndAuthenticatedRoutesCoverFiltersAndLifecycle() throws Exception {
        for (String route : List.of("/", "/health", "/privacy", "/auth/login", "/auth/register",
                "/auth/forgot", "/auth/verify", "/auth/reset", "/simulation", "/simulation?period=history",
                "/simulation?period=past&sort=date-asc", "/simulation?period=month&sort=amount-desc",
                "/simulation?period=year&page=2", "/simulation?period=custom&from=2026-12-01&to=2026-12-14"))
            mvc.perform(get(route)).andExpect(status().isOk());
        mvc.perform(get("/auth/mfa")).andExpect(redirectedUrl("/auth/login"));
        mvc.perform(get("/auth/enroll")).andExpect(redirectedUrl("/auth/login"));
        mvc.perform(get("/auth/unknown")).andExpect(status().isNotFound());
        mvc.perform(get("/simulation?period=past&from=2026-12-13")).andExpect(status().isBadRequest());
        mvc.perform(get("/simulation?period=custom&from=2025-01-01&to=2026-01-01")).andExpect(status().isBadRequest());
        mvc.perform(get("/simulation?period=custom&from=2025-02-29&to=2025-03-01")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/connection")).andExpect(status().isUnauthorized());
        mvc.perform(get("/dashboard")).andExpect(redirectedUrl("/auth/login"));
        mvc.perform(post("/auth/login?email=invalid").with(csrf())).andExpect(status().isBadRequest());
        User user = person();
        var actor = authentication(UsernamePasswordAuthenticationToken.authenticated(user.identity(),null,List.of()));
        for (String route : List.of("/profile","/settings","/connection","/account/delete"))
            mvc.perform(get(route).with(actor)).andExpect(status().isOk());
        mvc.perform(get("/dashboard").with(actor)).andExpect(redirectedUrl("/connection"));
        mvc.perform(post("/profile").with(actor).with(csrf()).param("employment","invalid"))
            .andExpect(model().attribute("page","profile"));
        mvc.perform(post("/profile").with(actor).with(csrf()).param("name","Example"))
            .andExpect(redirectedUrl("/dashboard"));
        mvc.perform(post("/connection").with(actor).with(csrf()).param("action","test")).andExpect(status().isBadRequest());
        mvc.perform(post("/connection").with(actor).with(csrf()).param("action","live").param("consent","true"))
            .andExpect(status().isConflict());
        mvc.perform(post("/connection").with(actor).with(csrf()).param("action","test").param("consent","true"))
            .andExpect(model().attributeExists("credential"));
        mvc.perform(post("/connection").with(actor).with(csrf()).param("action","disconnect"))
            .andExpect(redirectedUrl("/connection"));
        var pending = (org.springframework.mock.web.MockHttpSession) mvc.perform(get("/settings/factor").with(actor))
            .andExpect(model().attributeExists("qr","key")).andReturn().getRequest().getSession();
        mvc.perform(post("/settings/factor").session(pending).with(actor).with(csrf()).param("password",PASSWORD)
            .param("code","invalid").param("newCode","invalid")).andExpect(model().attribute("page","replace"));
        mvc.perform(post("/logout/everywhere").with(actor).with(csrf())).andExpect(redirectedUrl("/"));
        mvc.perform(get("/api/connection").with(actor)).andExpect(status().isUnauthorized());
    }

    @Test void sameTimestampRetriesAndClockPrecision() throws Exception {
        User user = person();
        Link link = setup(user);
        clock.now = START.plusNanos(123456100);
        byte[] initial = live(link, transaction("txn_1","upsert","0.01",clock.now), "");
        byte[] repeated = live(link, transaction("txn_1","upsert","0.01",clock.now), "");
        assertThat(sync.ingest(link.live(),false,initial)).isEqualTo(HttpStatus.NO_CONTENT);
        Instant receipt = sync.status(user.identity().owner()).lastSuccess();
        clock.now = clock.now.plusSeconds(86400);
        assertThat(sync.ingest(link.live(),false,repeated)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(sync.status(user.identity().owner()).lastSuccess()).isEqualTo(receipt);
        assertThat(sync.status(user.identity().owner()).state()).isEqualTo("LOCKED");
        clock.now = START.plus(Duration.ofDays(4));
        assertThat(sync.ingest(link.live(),false,initial)).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(sync.ingest(link.live(),false,live(link,"",""))).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(count("source_batch",user)).isOne();
        assertThat(count("ledger_entry",user)).isOne();
    }

    @Test void successfulReportsAndEscapedMerchantRenderForCorrectOwner() throws Exception {
        User user = person();
        Link link = setup(user);
        String past = transaction("txn_1","upsert","95.15",START.minus(Duration.ofDays(3)))
            .replace("Fictional Cafe","<b>Fictional 123456789</b>");
        byte[] body = live(link,past,bank("account_Sample_1234"));
        mvc.perform(post("/webhook/pennywise/live").contentType(MediaType.APPLICATION_JSON)
            .header(WebhookController.TOKEN_HEADER,link.live()).content(body)).andExpect(status().isNoContent());
        reports.run();
        var actor = authentication(UsernamePasswordAuthenticationToken.authenticated(user.identity(),null,List.of()));
        mvc.perform(get("/reports").with(actor)).andExpect(status().isOk()).andExpect(model().attribute("versions",org.hamcrest.Matchers.hasSize(1)));
        String output = mvc.perform(get("/dashboard?period=past").with(actor)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(output).contains("95.15","&lt;b&gt;Fictional").doesNotContain("<b>Fictional","123456789");
        assertThat(mail.sent.getLast().getText()).contains("Your weekly financial report is ready. Sign in to view it.")
            .doesNotContain("95.15","Fictional");
    }

    private Integer count(String table, User user) {
        return db.queryForObject("select count(*) from " + table + " where owner_id=?", Integer.class, user.identity().owner());
    }

    private byte[] live(Link link, String rows, String balances) {
        return body(link.profile(), "since_last_success", UUID.randomUUID(), 1, 1, rows, balances);
    }

    private byte[] body(String profile, String range, UUID run, int index, int count, String rows, String balances) {
        return """
            {"schema_version":"1.0","generated_at":"%1$s","app":{"name":"PennyWise","version":"2.28.0"},
             "profile":{"id":"%2$s","name":"Sample"},"request":{"range":"%3$s","start":"1970-01-01T00:00",
             "end":"%1$s","currency":"INR","data_types":["transactions","accounts"]},
             "batch":{"id":"%4$s","index":%5$d,"count":%6$d},
             "transactions":[%7$s],"accounts":[%8$s],"budgets":[],"subscriptions":[]}
            """.formatted(local(clock.now),profile,range,run,index,count,rows,balances).getBytes(StandardCharsets.UTF_8);
    }

    private String transaction(String id, String action, String amount, Instant time) {
        if (action.equals("delete")) return """
            {"id":"%s","action":"delete","updated_at":"%s"}
            """.formatted(id,local(time));
        return """
            {"id":"%1$s","action":"upsert","updated_at":"%3$s","amount":"%2$s","date_time":"%3$s","currency":"INR",
             "category":"Food","merchant":"Fictional Cafe","bank_name":"Sample","account_last4":"1234","transaction_type":"EXPENSE"}
            """.formatted(id,amount,local(time));
    }

    private String bank(String id) {
        return """
            {"id":"%s","bank_name":"Sample","account_last4":"1234","balance":"2500.10","currency":"INR",
             "is_credit_card":false,"is_wallet":false,"is_loan":false,"timestamp":"%s"}
            """.formatted(id,local(clock.now));
    }

    private String local(Instant instant) { return instant.atZone(ZoneId.of("Asia/Kolkata")).toLocalDateTime().toString(); }
}

package org.financialmirror;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Accounts {
    record Owner(UUID id, String email, String hash, boolean verified, byte[] mfa, long lastStep,
                 long version, String name, String employment, String income, boolean profiled) {}
    private final JdbcTemplate db;
    private final PasswordEncoder encoder;
    private final Secrets secrets;
    private final Clock clock;
    private final Settings settings;
    private final JavaMailSender mail;
    private final String dummyHash;

    Accounts(JdbcTemplate db, PasswordEncoder encoder, Secrets secrets, Clock clock, Settings settings, JavaMailSender mail) {
        this.db = db;
        this.encoder = encoder;
        this.secrets = secrets;
        this.clock = clock;
        this.settings = settings;
        this.mail = mail;
        dummyHash = encoder.encode(Secrets.token(32));
    }

    static String email(String input) {
        String cleaned = input.strip().toLowerCase(Locale.ROOT);
        if (cleaned.length() > 254 || !cleaned.matches("[a-z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}@[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+"))
            throw new IllegalArgumentException("Enter a valid email address.");
        return cleaned;
    }

    static void passwordPolicy(String value) {
        if (value.codePointCount(0, value.length()) < 15 || value.length() > 256 || value.isBlank()
            || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Use a password of 15 to 256 characters.");
        }
    }

    private Owner find(String predicate, Object identifier, boolean lock) {
        return db.query("select * from owner where " + predicate + (lock ? " for update" : ""), (rs, row) ->
            new Owner(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("password_hash"),
                rs.getBoolean("verified"), rs.getBytes("mfa_secret"), rs.getLong("last_mfa_step"), rs.getLong("session_version"),
                rs.getString("display_name"), rs.getString("employment"), rs.getString("income_pattern"), rs.getBoolean("profiled")),
            identifier).stream().findFirst().orElse(null);
    }

    Owner owner(UUID id) { return find("id = ?", id, false); }
    Owner lock(UUID id) { return find("id = ?", id, true); }

    boolean validSession(UUID id, long version) {
        return Boolean.TRUE.equals(db.queryForObject(
            "select exists(select 1 from owner where id = ? and session_version = ? and verified and mfa_secret is not null)",
            Boolean.class, id, version));
    }

    void register(String email, String password) {
        passwordPolicy(password);
        db.update("insert into owner(id,email,password_hash,created_at) values(?,?,?,?) on conflict(email) do nothing",
            UUID.randomUUID(), email, encoder.encode(password), now());
    }

    Owner passwordLogin(String email, String password) {
        Owner owner = find("email = ?", email, false);
        boolean matches = matches(owner, password);
        return matches && owner != null && owner.verified() ? owner : null;
    }

    private boolean matches(Owner owner, String password) {
        return password.length() <= 256 && encoder.matches(password, owner == null ? dummyHash : owner.hash());
    }

    OffsetDateTime now() { return OffsetDateTime.ofInstant(clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS), ZoneOffset.UTC); }

    @Transactional
    public void issue(String email, String purpose) {
        Owner owner = find("email = ?", email, true);
        if (owner == null || owner.verified() != purpose.equals("RESET")) return;
        String token = Secrets.token(24);
        OffsetDateTime now = now();
        int changed = db.update("""
                insert into auth_token(digest,owner_id,purpose,expires_at,created_at) values(?,?,?,?,?)
                on conflict(owner_id,purpose) do update set digest=excluded.digest,expires_at=excluded.expires_at,created_at=excluded.created_at
                where auth_token.created_at <= ?
                """, Secrets.hash(token), owner.id(), purpose, now.plusMinutes(15), now, now.minusMinutes(1));
        if (changed == 1) {
            String path = purpose.equals("RESET") ? "/auth/reset" : "/auth/verify";
            try {
                send(email, "Financial Mirror account code", "Open " + settings.origin() + path
                    + " and enter the following code within 15 minutes:\n\n" + token);
            } catch (MailException e) {
                db.update("delete from auth_token where digest=?", Secrets.hash(token));
            }
        }
    }

    void send(String to, String subject, String body) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(settings.from());
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        mail.send(message);
    }

    private UUID tokenOwner(String token, String purpose) {
        if (!token.matches("[A-Za-z0-9_-]{32}")) return null;
        return db.query("select owner_id from auth_token where digest=? and purpose=? and expires_at > ?",
            (rs, i) -> rs.getObject(1, UUID.class), Secrets.hash(token), purpose, now()).stream().findFirst().orElse(null);
    }

    private boolean consume(String token, String purpose) {
        return db.update("delete from auth_token where digest=? and purpose=? and expires_at > ?", Secrets.hash(token), purpose, now()) == 1;
    }

    @Transactional
    public boolean verify(String token, String password) {
        passwordPolicy(password);
        UUID id = tokenOwner(token, "VERIFY");
        if (id == null || lock(id) == null || !consume(token, "VERIFY")) return false;
        db.update("update owner set verified=true,password_hash=? where id=?", encoder.encode(password), id);
        return true;
    }

    @Transactional
    public boolean reset(String token, String newPassword, String code) {
        passwordPolicy(newPassword);
        UUID id = tokenOwner(token, "RESET");
        if (id == null) return false;
        Owner owner = lock(id);
        if (owner == null || tokenOwner(token, "RESET") == null) return false;
        // Unenrolled accounts have no usable financial session or integration.
        if (owner.mfa() != null && !verifyFactor(owner, code)) return false;
        if (!consume(token, "RESET")) throw new IllegalStateException("Reset token changed");
        updatePassword(id, newPassword);
        return true;
    }

    @Transactional
    public List<String> enroll(UUID id, long version, byte[] secret, String code) {
        Owner owner = lock(id);
        if (owner == null || !owner.verified() || owner.version() != version || owner.mfa() != null) return List.of();
        long step = Secrets.acceptedStep(secret, clock.instant().getEpochSecond() / 30, -1, code);
        if (step < 0) return List.of();
        db.update("update owner set mfa_secret=?,last_mfa_step=? where id=?", secrets.encrypt(id, secret), step, id);
        return makeRecoveryCodes(id);
    }

    private List<String> makeRecoveryCodes(UUID id) {
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String recovery = Secrets.token(18);
            db.update("insert into recovery_code(owner_id,digest) values(?,?)", id, Secrets.hash(recovery));
            codes.add(recovery);
        }
        return codes;
    }

    @Transactional
    public boolean secondFactor(UUID id, long version, String code) {
        Owner owner = lock(id);
        return owner != null && owner.verified() && owner.version() == version && verifyFactor(owner, code);
    }

    private boolean verifyFactor(Owner owner, String code) {
        if (owner.mfa() == null) return false;
        if (code.matches("[A-Za-z0-9_-]{24}")) {
            return db.update("delete from recovery_code where owner_id=? and digest=?", owner.id(), Secrets.hash(code)) == 1;
        }
        long step = Secrets.acceptedStep(secrets.decrypt(owner.id(), owner.mfa()), clock.instant().getEpochSecond() / 30, owner.lastStep(), code);
        if (step < 0) return false;
        db.update("update owner set last_mfa_step=? where id=?", step, owner.id());
        return true;
    }

    @Transactional
    public List<String> replaceFactor(Security.Identity identity, String password, String code, byte[] secret, String newCode) {
        Owner owner = lock(identity.owner());
        long step = Secrets.acceptedStep(secret, clock.instant().getEpochSecond() / 30, -1, newCode);
        if (step < 0 || owner == null || owner.version() != identity.version() || !matches(owner, password)
            || !verifyFactor(owner, code)) return List.of();
        db.update("update owner set mfa_secret=?,last_mfa_step=?,session_version=session_version+1 where id=?",
            secrets.encrypt(owner.id(), secret), step, owner.id());
        db.update("delete from recovery_code where owner_id=?", owner.id());
        revokeWebhook(owner.id());
        return makeRecoveryCodes(owner.id());
    }

    // Called only inside a transaction holding the owner row lock.
    void revokeWebhook(UUID id) {
        discardPending(id);
        db.update("""
            update integration set live_digest=null,test_digest=null,test_expires=null,
                tested_at=null,last_success=null,last_error=null where owner_id=?
            """, id);
    }

    void discardPending(UUID id) {
        db.update("delete from source_batch where owner_id=? and snapshot is not null", id);
    }

    @Transactional
    public boolean secureAction(Security.Identity identity, String password, String code, String replacement) {
        UUID id = identity.owner();
        Owner owner = lock(id);
        if (owner == null || owner.version() != identity.version() || !matches(owner, password) || !verifyFactor(owner, code)) return false;
        if (replacement == null) return db.update("delete from owner where id=?", id) == 1;
        updatePassword(id, replacement);
        return true;
    }

    private void updatePassword(UUID id, String password) {
        db.update("update owner set password_hash=?,session_version=session_version+1 where id=?", encoder.encode(password), id);
        db.update("delete from auth_token where owner_id=? and purpose='RESET'", id);
    }

    @Transactional
    public void logoutEverywhere(Security.Identity identity) {
        db.update("update owner set session_version=session_version+1 where id=? and session_version=?",
            identity.owner(), identity.version());
    }

    void profile(Security.Identity identity, String name, String employment, String income) {
        if (name.length() > 80 || name.codePoints().anyMatch(Character::isISOControl)
            || !Set.of("", "student", "employed", "self-employed", "not working", "other").contains(employment)
            || !Set.of("", "regular", "irregular", "none").contains(income)) throw new IllegalArgumentException("Check profile fields.");
        db.update("update owner set display_name=?,employment=?,income_pattern=?,profiled=true where id=? and session_version=?",
            name.strip(), employment, income, identity.owner(), identity.version());
    }
}

package org.financialmirror;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class Integration {
    static final Duration FRESH_FOR = Duration.ofHours(24);
    record Link(UUID owner, byte[] test, byte[] live, Instant testExpiry, String profile, Instant tested, Instant last,
                Instant first, Instant greatest, Instant snapshot, Instant attempt, String error, String zone) {}
    record Status(String state, Instant lastSuccess, Instant deadline, Instant firstSuccess, Instant lastAttempt, String error) {}
    record Credential(String path, String token) {}
    private record Progress(int received, boolean consistent) {}

    private final JdbcTemplate db;
    private final Clock clock;
    private final Accounts accounts;
    private final ObjectMapper json;

    Integration(JdbcTemplate db, Clock clock, Accounts accounts, ObjectMapper json) {
        this.db = db;
        this.clock = clock;
        this.accounts = accounts;
        this.json = json;
    }

    static Status state(Link link, Instant now) {
        if (link == null) return new Status("NOT_CONFIGURED", null, null, null, null, null);
        Instant deadline = link.last() == null ? null : link.last().plus(FRESH_FOR);
        String state;
        if (deadline != null) state = !now.isBefore(link.last()) && now.isBefore(deadline) ? "CONNECTED" : "LOCKED";
        else if (link.live() != null) state = "AWAITING_FIRST_SYNC";
        else if (link.tested() != null) state = "TESTED";
        else state = "NOT_CONFIGURED";
        return new Status(state, link.last(), deadline, link.first(), link.attempt(), link.error());
    }

    Status status(UUID id) { return state(byOwner(id), clock.instant()); }

    void requireOwner(Security.Identity identity) {
        Accounts.Owner owner = accounts.lock(identity.owner());
        if (owner == null || owner.version() != identity.version()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    Status requireFresh(Security.Identity identity) {
        requireOwner(identity);
        Status status = status(identity.owner());
        if (!status.state().equals("CONNECTED")) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "SYNC_REQUIRED");
        return status;
    }

    @Transactional
    public Credential configure(Security.Identity identity, boolean test, String zone) {
        requireOwner(identity);
        if (!accounts.owner(identity.owner()).profiled()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        UUID id = identity.owner();
        Link existing = byOwner(id);
        // Existing revisions retain their original interpretation, so freeze the source zone after connection.
        String sourceZone;
        try {
            if (zone.length() > 80 || (existing == null && !ZoneId.getAvailableZoneIds().contains(zone)))
                throw new DateTimeException("Invalid time zone");
            sourceZone = existing == null ? ZoneId.of(zone).getId() : existing.zone();
        }
        catch (DateTimeException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST); }
        if (!test && (existing == null || existing.tested() == null)) throw new ResponseStatusException(HttpStatus.CONFLICT);
        String token = Secrets.token(32);
        byte[] digest = Secrets.hash(token);
        db.update("insert into integration(owner_id,source_zone,consent_at) values(?,?,?) on conflict(owner_id) do nothing",
            id, sourceZone, accounts.now());
        if (test) {
            db.update("update integration set test_digest=?,test_expires=? where owner_id=?", digest, accounts.now().plusHours(2), id);
        } else {
            accounts.discardPending(id);
            db.update("update integration set live_digest=?,last_success=null,last_error=null where owner_id=?", digest, id);
        }
        return new Credential("/webhook/pennywise/" + (test ? "test" : "live"), token);
    }

    @Transactional
    public void disconnect(Security.Identity identity) {
        requireOwner(identity);
        accounts.revokeWebhook(identity.owner());
    }

    private UUID ownerByDigest(byte[] digest, boolean test) {
        return db.query("select owner_id from integration where " + (test ? "test_digest" : "live_digest") + "=?",
            (rs, i) -> rs.getObject(1, UUID.class), digest).stream().findFirst().orElse(null);
    }

    private Link byOwner(UUID owner) {
        return db.query("select * from integration where owner_id=?", (rs, i) -> new Link(owner, rs.getBytes("test_digest"),
            rs.getBytes("live_digest"), instant(rs.getObject("test_expires", OffsetDateTime.class)), rs.getString("source_profile"),
            instant(rs.getObject("tested_at", OffsetDateTime.class)), instant(rs.getObject("last_success", OffsetDateTime.class)),
            instant(rs.getObject("first_success", OffsetDateTime.class)), instant(rs.getObject("greatest_run_at", OffsetDateTime.class)),
            instant(rs.getObject("snapshot_at", OffsetDateTime.class)), instant(rs.getObject("last_attempt", OffsetDateTime.class)),
            rs.getString("last_error"), rs.getString("source_zone")), owner).stream().findFirst().orElse(null);
    }

    private static Instant instant(OffsetDateTime value) { return value == null ? null : value.toInstant(); }

    @Transactional
    public HttpStatus ingest(String token, boolean test, byte[] bytes) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) return HttpStatus.UNAUTHORIZED;
        byte[] digest = Secrets.hash(token);
        UUID owner = ownerByDigest(digest, test);
        if (owner == null || accounts.lock(owner) == null) return HttpStatus.UNAUTHORIZED;
        Link link = byOwner(owner);
        byte[] active = test ? link.test() : link.live();
        if (active == null || !MessageDigest.isEqual(active, digest)
            || test && !clock.instant().isBefore(link.testExpiry())) return HttpStatus.UNAUTHORIZED;
        OffsetDateTime now = accounts.now();
        PennyWise.Run run;
        try { run = PennyWise.parse(bytes, ZoneId.of(link.zone()), now.toInstant(), test); }
        catch (IllegalArgumentException e) {
            if (!test) markAttempt(owner, now, "INVALID_PAYLOAD");
            return HttpStatus.BAD_REQUEST;
        }
        if (link.profile() != null && !link.profile().equals(run.profile())) {
            if (!test) markAttempt(owner, now, "PROFILE_MISMATCH");
            return HttpStatus.CONFLICT;
        }
        if (test) {
            db.update("update integration set tested_at=? where owner_id=?", now, owner);
            return HttpStatus.NO_CONTENT;
        }
        markAttempt(owner, now, null);
        // Scoping and mutation are serialized under the owner lock, including credential rotation and deletion.
        // The parser rejects deliveries older than two days. Keep an extra day of replay protection.
        db.update("delete from source_batch where owner_id=? and generated_at<?", owner, now.minusDays(3));
        byte[] bodyDigest = Secrets.hash(bytes);
        byte[] duplicate = db.query("select digest from source_batch where owner_id=? and run_id=? and batch_index=?",
            (rs, i) -> rs.getBytes(1), owner, run.id(), run.index()).stream().findFirst().orElse(null);
        if (duplicate != null) {
            if (MessageDigest.isEqual(duplicate, bodyDigest)) return HttpStatus.NO_CONTENT;
            markAttempt(owner, now, "BATCH_CONFLICT");
            return HttpStatus.CONFLICT;
        }
        Progress progress = db.queryForObject("""
            select count(*),coalesce(bool_and(batch_count=? and generated_at=? and snapshot is not null), true)
            from source_batch where owner_id=? and run_id=?
            """, (rs, i) -> new Progress(rs.getInt(1),rs.getBoolean(2)), run.count(),run.generated(),owner,run.id());
        boolean complete = progress.received() + 1 == run.count();
        if (!progress.consistent()) {
            markAttempt(owner, now, "BATCH_CONFLICT");
            return HttpStatus.CONFLICT;
        }
        List<PennyWise.Balance> snapshot = new ArrayList<>();
        if (complete) {
            snapshot.addAll(run.balances());
            if (progress.received() > 0) db.query("""
                select snapshot::text from source_batch where owner_id=? and run_id=? order by batch_index
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    snapshot.addAll(readBalances(rs.getString(1)));
                }, owner, run.id());
            if (snapshot.stream().map(PennyWise.Balance::id).distinct().count() != snapshot.size()) {
                markAttempt(owner, now, "BATCH_CONFLICT");
                return HttpStatus.CONFLICT;
            }
        }
        if (link.profile() == null) db.update("update integration set source_profile=? where owner_id=?", run.profile(), owner);
        db.update("""
            insert into source_batch(owner_id,run_id,batch_index,batch_count,generated_at,flags,digest,snapshot,received_at)
            values(?,?,?,?,?,'INR',?,cast(? as jsonb),?)
            """, owner, run.id(), run.index(), run.count(), run.generated(), bodyDigest, complete ? null : writeBalances(run.balances()), now);
        int changes = 0;
        for (PennyWise.Entry entry : run.entries()) changes += storeEntry(owner, entry);
        if (changes > 0) reportsDirty(owner);
        if (complete) {
            if (link.snapshot() == null || run.generated().toInstant().isAfter(link.snapshot())) replaceSnapshot(owner, run, snapshot);
            if (link.greatest() == null || run.generated().toInstant().isAfter(link.greatest())) {
                db.update("""
                    update integration set greatest_run_at=?, last_success=?, first_success=coalesce(first_success,?)
                    where owner_id=?
                    """, run.generated(), now, now, owner);
            }
            db.update("update source_batch set snapshot=null where owner_id=? and run_id=?", owner, run.id());
        }
        return HttpStatus.NO_CONTENT;
    }

    private void markAttempt(UUID owner, OffsetDateTime now, String error) {
        db.update("update integration set last_attempt=?,last_error=? where owner_id=?", now, error, owner);
    }

    void reportsDirty(UUID owner) {
        db.update("update integration set reports_dirty=true where owner_id=?", owner);
    }

    private String writeBalances(List<PennyWise.Balance> balances) {
        try { return json.writeValueAsString(balances); }
        catch (JacksonException e) { throw new IllegalStateException(e); }
    }

    private List<PennyWise.Balance> readBalances(String value) {
        try { return Arrays.asList(json.readValue(value, PennyWise.Balance[].class)); }
        catch (JacksonException e) { throw new IllegalStateException(e); }
    }

    private int storeEntry(UUID owner, PennyWise.Entry row) {
        return db.update("""
            insert into ledger_entry(owner_id,source_id,revision,deleted,occurred_at,source_offset,amount,kind,merchant,account_ref,category,currency)
            values(?,?,?,?,?,?,?,?,?,?,?,'INR')
            on conflict(owner_id,source_id) do update set revision=excluded.revision,deleted=excluded.deleted,
                occurred_at=excluded.occurred_at,source_offset=excluded.source_offset,amount=excluded.amount,kind=excluded.kind,
                merchant=excluded.merchant,account_ref=excluded.account_ref,category=excluded.category,
                category_override=case when excluded.deleted then null else ledger_entry.category_override end
            where excluded.revision>ledger_entry.revision
                or (excluded.revision=ledger_entry.revision and excluded.deleted and not ledger_entry.deleted)
            """, owner, row.id(), row.revision(), row.deleted(), row.occurred(), row.sourceOffset(), row.amount(),
            row.kind(), row.merchant(), row.account(), row.category());
    }

    private void replaceSnapshot(UUID owner, PennyWise.Run run, List<PennyWise.Balance> snapshot) {
        db.update("delete from account_snapshot where owner_id=?", owner);
        for (PennyWise.Balance row : snapshot) {
            db.update("""
                insert into account_snapshot(owner_id,source_id,label,last_four,account_type,balance,reported_at,currency)
                values(?,?,?,?,?,?,?,'INR')
                """, owner, row.id(), row.label(), row.lastFour(), row.type(), row.amount(), row.time());
        }
        db.update("update integration set snapshot_at=? where owner_id=?", run.generated(), owner);
    }
}

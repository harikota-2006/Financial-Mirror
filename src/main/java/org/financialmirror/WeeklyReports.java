package org.financialmirror;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class WeeklyReports {
    private static final Logger LOG = LoggerFactory.getLogger(WeeklyReports.class);
    private static final int MAX_ATTEMPTS = 7;
    private final JdbcTemplate db;
    private final Accounts accounts;
    private final Integration integration;
    private final Ledger ledger;
    private final Clock clock;
    private final Settings settings;
    private final TransactionTemplate transactions;

    WeeklyReports(JdbcTemplate db, Accounts accounts, Integration integration, Ledger ledger, Clock clock,
                  Settings settings, TransactionTemplate transactions) {
        this.db = db;
        this.accounts = accounts;
        this.integration = integration;
        this.ledger = ledger;
        this.clock = clock;
        this.settings = settings;
        this.transactions = transactions;
    }

    private record Existing(int version, byte[] fingerprint) {}
    private record Job(UUID owner, LocalDate week, int attempts) {}

    @Scheduled(initialDelayString = "${REPORT_FIRST_POLL_MILLIS:20000}", fixedDelayString = "${REPORT_POLL_MILLIS:30000}")
    void run() {
        try {
            processDueReports();
        } catch (org.springframework.dao.DataAccessResourceFailureException e) {
            LOG.warn("Report database unavailable. Will retry on the next scheduled run.");
        }
    }

    private void processDueReports() {
        ZonedDateTime now = clock.instant().atZone(settings.zone());
        LocalDate monday = Ledger.monday(now.toLocalDate());
        LocalDate dueWeek = now.toLocalDate().equals(monday) && now.getHour() < settings.reportHour()
            ? monday.minusWeeks(2) : monday.minusWeeks(1);
        List<UUID> candidates = db.query("""
            select owner_id from integration where first_success is not null and
            (reports_dirty or reports_through is null or reports_through<?)
            order by reports_through nulls first, owner_id limit 100
            """, (rs, i) -> rs.getObject(1, UUID.class), dueWeek);
        for (UUID owner : candidates) {
            try { transactions.executeWithoutResult(status -> generate(owner, dueWeek)); }
            catch (RuntimeException e) { LOG.warn("Weekly report generation failed ({})", e.getClass().getSimpleName()); }
        }
        List<Job> pending = db.query("""
            select r.owner_id,r.week_start,r.attempts from report_mail r join integration i using(owner_id)
            where r.delivered_at is null and r.due_at<=? and r.attempts<? and i.last_success>?
            order by r.due_at,r.week_start limit 100
            """, (rs, i) -> new Job(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class), rs.getInt(3)),
            accounts.now(), MAX_ATTEMPTS, accounts.now().minusHours(24));
        for (Job job : pending) {
            try { transactions.executeWithoutResult(status -> send(job)); }
            catch (RuntimeException e) { LOG.warn("Weekly report notice failed ({})", e.getClass().getSimpleName()); }
        }
    }

    private void generate(UUID id, LocalDate dueWeek) {
        Accounts.Owner owner = accounts.lock(id);
        if (owner == null || !owner.verified()) return;
        Integration.Status connection = integration.status(id);
        if (connection.firstSuccess() == null) return;
        LocalDate first = Ledger.monday(connection.firstSuccess().atZone(settings.zone()).toLocalDate());
        SortedSet<LocalDate> weeks = new TreeSet<>(db.query("""
            select distinct cast(date_trunc('week',occurred_at at time zone ?) as date) as week_start
            from ledger_entry where owner_id=? and not deleted and occurred_at<?
            union select distinct week_start from weekly_report where owner_id=? and week_start<=?
            """, (rs, i) -> rs.getObject(1, LocalDate.class), settings.zone().getId(), id,
            dueWeek.plusWeeks(1).atStartOfDay(settings.zone()).toOffsetDateTime(), id, dueWeek));
        for (LocalDate week = first; !week.isAfter(dueWeek); week = week.plusWeeks(1)) weeks.add(week);
        for (LocalDate week : weeks) recompute(id, week, !week.isBefore(first) || week.equals(first.minusWeeks(1)));
        db.update("update integration set reports_dirty=false,reports_through=? where owner_id=?", dueWeek, id);
    }

    private void recompute(UUID id, LocalDate week, boolean notify) {
        List<Ledger.Movement> rows = ledger.movements(id, new Ledger.Window(week, week.plusWeeks(1)));
        byte[] fingerprint = fingerprint(rows);
        Existing old = db.query("""
            select version,fingerprint from weekly_report where owner_id=? and week_start=? order by version desc limit 1
            """, (rs, i) -> new Existing(rs.getInt(1), rs.getBytes(2)), id, week).stream().findFirst().orElse(null);
        if (old != null && MessageDigest.isEqual(old.fingerprint(), fingerprint)) return;
        Ledger.Totals totals = Ledger.totals(rows);
        int version = old == null ? 1 : old.version() + 1;
        db.update("""
            insert into weekly_report(owner_id,week_start,version,fingerprint,created_at,income,expenses,transaction_count)
            values(?,?,?,?,?,?,?,?)
            """, id, week, version, fingerprint, accounts.now(), totals.income(), totals.expenses(), totals.count());
        if (notify) db.update("""
            insert into report_mail(owner_id,week_start,due_at) values(?,?,?) on conflict(owner_id,week_start) do nothing
            """, id, week, accounts.now());
    }

    private static byte[] fingerprint(List<Ledger.Movement> rows) {
        var serial = new StringBuilder();
        for (Ledger.Movement row : rows) {
            for (Object field : new Object[]{row.id(), row.time(), row.amount(), row.kind(), row.merchant(), row.account(), row.category()}) {
                String value = Objects.toString(field, "");
                serial.append(value.length()).append('#').append(value);
            }
        }
        return Secrets.hash(serial.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void send(Job job) {
        Accounts.Owner owner = accounts.lock(job.owner());
        if (owner == null || !owner.verified() || !integration.status(job.owner()).state().equals("CONNECTED")) return;
        Integer attempts = db.query("""
            select attempts from report_mail where owner_id=? and week_start=? and delivered_at is null and due_at<=? for update
            """, (rs, i) -> rs.getInt(1), job.owner(), job.week(), accounts.now()).stream().findFirst().orElse(null);
        if (attempts == null || attempts >= MAX_ATTEMPTS) return;
        try {
            accounts.send(owner.email(), "Weekly financial report",
                "Your weekly financial report is ready. Sign in to view it.\n\n" + settings.origin() + "/auth/login");
        } catch (MailException e) {
            db.update("update report_mail set attempts=attempts+1,due_at=? where owner_id=? and week_start=?",
                accounts.now().plusMinutes(1L << attempts), job.owner(), job.week());
            return;
        }
        db.update("update report_mail set attempts=attempts+1,delivered_at=? where owner_id=? and week_start=?",
            accounts.now(), job.owner(), job.week());
    }
}

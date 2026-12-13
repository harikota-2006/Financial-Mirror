package org.financialmirror;

import java.math.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class Ledger {
    static final List<String> CATEGORIES = List.of("Food & dining", "Shopping", "Groceries", "Transport", "Healthcare",
        "Education", "Entertainment", "Bills & utilities", "Subscriptions", "Essentials", "Miscellaneous", "Uncategorized");
    static final BigDecimal ZERO = new BigDecimal("0.00");
    private final JdbcTemplate db;
    private final Settings settings;

    Ledger(JdbcTemplate db, Settings settings) { this.db = db; this.settings = settings; }

    record Movement(String id, Instant time, BigDecimal amount, String kind, String merchant, String account, String category) {}
    record AccountView(String label, String type, BigDecimal amount, Instant time) {}
    record Window(LocalDate start, LocalDate end) {
        Window {
            // The week containing January 1, 1970 starts in December, as does its comparison week.
            if (start.isBefore(LocalDate.of(1969,12,22)) || end.getYear() > 2101
                    || !end.isAfter(start) || end.isAfter(start.plusYears(1)))
                throw new IllegalArgumentException("Choose a range of up to one year.");
        }
        Window previousWeek() { return new Window(start.minusWeeks(1), start); }
    }
    record Totals(BigDecimal income, BigDecimal expenses, BigDecimal net, BigDecimal other, BigDecimal transfers, BigDecimal refunds, int count) {}
    record Slice(String category, BigDecimal amount, BigDecimal percent, int count, String path, int index) {}
    record Recurrence(String merchant, long count) {}
    record Summary(Totals totals, List<Slice> slices, List<String> top, List<Recurrence> recurring) {}

    static LocalDate monday(LocalDate date) { return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); }

    static String category(String value) {
        if (value == null) return "Uncategorized";
        return switch (value.strip().toLowerCase(Locale.ROOT)) {
            case "food", "dining", "food & dining", "food and drinks", "restaurants", "food & drinks" -> "Food & dining";
            case "shopping" -> "Shopping";
            case "grocery", "groceries" -> "Groceries";
            case "transport", "transportation", "travel", "fuel" -> "Transport";
            case "health", "healthcare", "medical" -> "Healthcare";
            case "education" -> "Education";
            case "entertainment" -> "Entertainment";
            case "bills", "utilities", "bills & utilities", "bills & recharges" -> "Bills & utilities";
            case "subscriptions", "subscription" -> "Subscriptions";
            case "essentials" -> "Essentials";
            case "miscellaneous", "misc", "other" -> "Miscellaneous";
            default -> "Uncategorized";
        };
    }

    static String kind(String type, String category) {
        String label = category == null ? "" : category.strip().toLowerCase(Locale.ROOT);
        if ("TRANSFER".equals(type) || Set.of("transfer", "own transfer", "credit card payment", "credit card repayment").contains(label))
            return "TRANSFER";
        if (Set.of("refund", "refunds", "reversal").contains(label) && "INCOME".equals(type)) return "REFUND";
        if (Set.of("cash withdrawal", "atm", "atm withdrawal").contains(label)) return "OTHER";
        return switch (type) {
            case "EXPENSE", "CREDIT" -> "EXPENSE";
            case "INCOME" -> Set.of("salary", "income", "interest", "freelance", "business income").contains(label) ? "INCOME" : "OTHER";
            case "INVESTMENT" -> "OTHER";
            default -> throw new IllegalArgumentException("INVALID_PAYLOAD");
        };
    }

    List<Movement> movements(UUID owner, Window window) {
        OffsetDateTime start = window.start().atStartOfDay(settings.zone()).toOffsetDateTime();
        OffsetDateTime end = window.end().atStartOfDay(settings.zone()).toOffsetDateTime();
        return db.query("""
            select source_id, occurred_at, amount, kind, merchant, account_ref, coalesce(category_override,category) as label
            from ledger_entry where owner_id=? and not deleted and occurred_at>=? and occurred_at<?
            order by occurred_at desc, source_id
            """, (rs, row) -> new Movement(rs.getString(1), rs.getObject(2, OffsetDateTime.class).toInstant(),
                rs.getBigDecimal(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)), owner, start, end);
    }

    List<AccountView> balances(UUID owner) {
        return db.query("select label,account_type,balance,reported_at from account_snapshot where owner_id=? order by label",
            (rs, row) -> new AccountView(rs.getString(1), rs.getString(2), rs.getBigDecimal(3),
                rs.getObject(4, OffsetDateTime.class).toInstant()), owner);
    }

    Instant oldestMovement(UUID owner) {
        return db.query("select occurred_at from ledger_entry where owner_id=? and not deleted order by occurred_at limit 1",
            (rs, row) -> rs.getObject(1, OffsetDateTime.class).toInstant(), owner).stream().findFirst().orElse(null);
    }

    void override(UUID owner, String transaction, String override) {
        if (!override.isEmpty() && !CATEGORIES.contains(override))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST);
        if (db.update("update ledger_entry set category_override=? where owner_id=? and source_id=? and kind='EXPENSE' and not deleted",
            override.isEmpty() ? null : override, owner, transaction) != 1)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
    }

    static Totals totals(List<Movement> rows) {
        Map<String, BigDecimal> totals = new HashMap<>();
        for (Movement row : rows) totals.merge(row.kind(), row.amount(), BigDecimal::add);
        BigDecimal income = totals.getOrDefault("INCOME", ZERO);
        BigDecimal expenses = totals.getOrDefault("EXPENSE", ZERO);
        BigDecimal refunds = totals.getOrDefault("REFUND", ZERO);
        BigDecimal other = totals.getOrDefault("OTHER", ZERO);
        BigDecimal transfers = totals.getOrDefault("TRANSFER", ZERO);
        return new Totals(income, expenses, income.subtract(expenses), other, transfers, refunds, rows.size());
    }

    static Summary summarize(List<Movement> rows, ZoneId zone) {
        Totals totals = totals(rows);
        var spending = rows.stream().filter(row -> row.kind().equals("EXPENSE")).toList();
        var grouped = spending.stream().collect(Collectors.groupingBy(Movement::category));
        List<Slice> slices = new ArrayList<>();
        BigDecimal cumulative = ZERO;
        for (String category : CATEGORIES) {
            List<Movement> group = grouped.getOrDefault(category, List.of());
            BigDecimal amount = group.stream().map(Movement::amount).reduce(ZERO, BigDecimal::add);
            BigDecimal next = cumulative.add(amount);
            String path = amount.signum() == 0 ? null : arc(cumulative, next, totals.expenses());
            slices.add(new Slice(category, amount, percentage(amount, totals.expenses()), group.size(), path, slices.size()));
            cumulative = next;
        }
        BigDecimal high = slices.stream().map(Slice::amount).max(Comparator.naturalOrder()).orElse(ZERO);
        List<String> top = high.signum() == 0 ? List.of() : slices.stream()
            .filter(slice -> slice.amount().compareTo(high) == 0).map(Slice::category).toList();
        var recurring = spending.stream().filter(row -> row.merchant() != null)
            .collect(Collectors.groupingBy(row -> row.merchant().toLowerCase(Locale.ROOT)));
        List<Recurrence> patterns = recurring.values().stream().filter(group -> group.stream()
                .map(row -> monday(row.time().atZone(zone).toLocalDate())).distinct().count() >= 2)
            .map(group -> new Recurrence(group.getFirst().merchant(), group.size()))
            .sorted(Comparator.comparingLong(Recurrence::count).reversed().thenComparing(Recurrence::merchant))
            .limit(5).toList();
        return new Summary(totals, slices, top, patterns);
    }

    static BigDecimal percentage(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? null : part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP);
    }

    private static String arc(BigDecimal start, BigDecimal end, BigDecimal total) {
        if (end.subtract(start).compareTo(total) == 0) return "M110 29 A81 81 0 1 1 110 191 A81 81 0 1 1 110 29";
        double first = start.divide(total, 14, RoundingMode.HALF_UP).doubleValue() * 2 * Math.PI;
        double last = end.divide(total, 14, RoundingMode.HALF_UP).doubleValue() * 2 * Math.PI;
        return String.format(Locale.ROOT, "M%.14f %.14f A81 81 0 %d 1 %.14f %.14f",
            110 + 81 * Math.sin(first), 110 - 81 * Math.cos(first), last - first > Math.PI ? 1 : 0,
            110 + 81 * Math.sin(last), 110 - 81 * Math.cos(last));
    }

    String date(Instant instant) {
        return instant == null ? "Unknown" : DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm z", Locale.ENGLISH)
            .withZone(settings.zone()).format(instant);
    }

    static String money(BigDecimal amount) {
        if (amount == null) return "Unknown";
        return (amount.signum() < 0 ? "−" : "") + "₹" + String.format(Locale.forLanguageTag("en-IN"), "%,.2f", amount.abs());
    }
}

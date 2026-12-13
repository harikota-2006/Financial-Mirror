package org.financialmirror;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

final class PennyWise {
    static final int MAX_BYTES = 1024 * 1024;
    private static final ObjectMapper JSON = JsonMapper.builder(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(12).maxStringLength(4096).build()).build())
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build();

    record Entry(String id, boolean deleted, OffsetDateTime revision, OffsetDateTime occurred, String sourceOffset,
                 BigDecimal amount, String kind, String merchant, String account, String category) {}
    record Balance(String id, String label, String lastFour, String type, BigDecimal amount, OffsetDateTime time) {}
    record Run(String id, String profile, int index, int count, OffsetDateTime generated, List<Entry> entries, List<Balance> balances) {}

    private PennyWise() {}

    static Run parse(byte[] input, ZoneId sourceZone, Instant receipt, boolean test) {
        try {
            JsonNode root = JSON.readTree(input);
            fields(root, "schema_version generated_at app profile request batch summary transactions budgets accounts subscriptions");
            expect("1.0".equals(value(root, "schema_version", 8)));
            JsonNode app = root.path("app");
            fields(app, "name version");
            expect("PennyWise".equals(value(app, "name", 20)) && "2.28.0".equals(value(app, "version", 20)));
            JsonNode profile = root.path("profile");
            fields(profile, "id name");
            String profileId = uuid(profile, "id");
            value(profile, "name", 120);
            JsonNode request = root.path("request");
            fields(request, "range start end currency data_types");
            expect((test ? "test" : "since_last_success").equals(value(request, "range", 32)));
            inr(request);
            OffsetDateTime start = date(request, "start", sourceZone);
            OffsetDateTime end = date(request, "end", sourceZone);
            expect(!end.isBefore(start));
            OffsetDateTime generated = date(root, "generated_at", sourceZone);
            expect(!generated.toInstant().isAfter(receipt.plusSeconds(600))
                && !generated.toInstant().isBefore(receipt.minus(Duration.ofDays(2))) && !end.isAfter(generated));
            JsonNode types = array(request, "data_types");
            Set<String> names = new HashSet<>();
            for (JsonNode type : types) if (type.isString()) names.add(type.stringValue());
            expect(types.size() == 2 && names.equals(Set.of("transactions", "accounts")));
            expect(root.path("summary").isMissingNode() || root.path("summary").isNull());
            expect(array(root, "budgets").isEmpty() && array(root, "subscriptions").isEmpty());
            JsonNode batch = root.path("batch");
            fields(batch, "id index count");
            String id = uuid(batch, "id");
            int index = integer(batch, "index");
            int count = integer(batch, "count");
            expect(index >= 1 && index <= count && count <= 400 && (!test || count == 1));
            List<Entry> entries = new ArrayList<>();
            Set<String> entryIds = new HashSet<>();
            for (JsonNode row : array(root, "transactions")) {
                Entry entry = entry(row, sourceZone, test, receipt);
                expect(entryIds.add(entry.id()));
                entries.add(entry);
            }
            List<Balance> balances = new ArrayList<>();
            Set<String> balanceIds = new HashSet<>();
            for (JsonNode row : array(root, "accounts")) {
                Balance balance = balance(row, sourceZone, test, receipt);
                expect(balanceIds.add(balance.id()));
                balances.add(balance);
            }
            if (test) expect(entries.size() == 1 && balances.size() == 1);
            return new Run(id, profileId, index, count, generated, entries, balances);
        } catch (JacksonException | DateTimeException e) { throw invalid(); }
    }

    private static Entry entry(JsonNode row, ZoneId zone, boolean test, Instant receipt) {
        fields(row, "id action amount currency merchant description category subcategory transaction_type date_time updated_at bank_name account_last4");
        String id = value(row, "id", 40);
        expect(test ? id.equals("test_txn_1") : id.matches("txn_[1-9][0-9]{0,18}"));
        String action = value(row, "action", 8);
        OffsetDateTime revision = date(row, "updated_at", zone);
        expect(!revision.toInstant().isAfter(receipt.plusSeconds(600)));
        if (action.equals("delete") && !test) {
            expect(row.size() == 3);
            return new Entry(id, true, revision, null, null, null, null, null, null, null);
        }
        expect(action.equals("upsert"));
        inr(row);
        String type = value(row, "transaction_type", 12);
        expect(Set.of("EXPENSE", "CREDIT", "INCOME", "TRANSFER", "INVESTMENT").contains(type));
        String rawCategory = optional(row, "category", 120);
        String category = Ledger.category(rawCategory);
        String kind = Ledger.kind(type, rawCategory);
        String rawDate = value(row, "date_time", 48);
        OffsetDateTime occurred = date(row, "date_time", zone);
        expect(!occurred.toInstant().isAfter(receipt.plus(Duration.ofDays(1))));
        String offset = rawDate.matches(".*(?:Z|[+-][0-9]{2}:[0-9]{2})$") ? occurred.getOffset().getId() : null;
        String bank = safeLabel(optional(row, "bank_name", 72));
        String lastFour = optional(row, "account_last4", 8);
        String account = accountName(bank, lastFour);
        BigDecimal amount = money(row, "amount");
        expect(amount.signum() > 0);
        optional(row, "description", 4096);
        optional(row, "subcategory", 120);
        return new Entry(id, false, revision, occurred, offset, amount, kind, safeLabel(optional(row, "merchant", 120)), account, category);
    }

    private static Balance balance(JsonNode row, ZoneId zone, boolean test, Instant receipt) {
        fields(row, "id bank_name account_last4 balance currency credit_limit is_credit_card is_wallet timestamp is_loan");
        String source = value(row, "id", 180);
        expect(test ? source.equals("test_account") : source.startsWith("account_"));
        String bank = safeLabel(value(row, "bank_name", 72));
        String tail = value(row, "account_last4", 8);
        boolean card = bool(row, "is_credit_card");
        boolean wallet = bool(row, "is_wallet");
        boolean loan = row.has("is_loan") && bool(row, "is_loan");
        expect(!(card && wallet) && !(loan && wallet) && !(card && loan));
        expect(wallet == "WALLET".equals(tail));
        if (row.hasNonNull("credit_limit")) money(row, "credit_limit");
        inr(row);
        OffsetDateTime timestamp = date(row, "timestamp", zone);
        expect(!timestamp.toInstant().isAfter(receipt.plus(Duration.ofDays(1))));
        String type = loan ? "LOAN" : card ? "CARD" : wallet ? "WALLET" : "CASH";
        return new Balance(HexFormat.of().formatHex(Secrets.hash(source)), accountName(bank, tail), tail.matches("[0-9]{4}") ? tail : null, type,
            money(row, "balance"), timestamp);
    }

    private static String accountName(String bank, String tail) {
        String label = bank == null || bank.isBlank() ? "Unknown account" : bank;
        if (tail == null || tail.isBlank()) return label;
        if ("WALLET".equals(tail)) return label + " wallet";
        expect(tail.matches("[0-9]{2,4}"));
        return label + " •" + tail;
    }

    private static String safeLabel(String label) {
        if (label == null || label.isBlank()) return null;
        String cleaned = label.replaceAll("[\\p{Cc}\\p{Cf}]", " ").strip();
        return cleaned.replaceAll("(?<![0-9])[0-9](?:[ -]?[0-9]){4,}(?![0-9])", "••••");
    }

    private static BigDecimal money(JsonNode node, String field) {
        String value = value(node, field, 19);
        expect(value.matches("-?(?:0|[1-9][0-9]{0,13})(?:\\.[0-9]{1,2})?"));
        return new BigDecimal(value).setScale(2);
    }

    private static void inr(JsonNode node) { expect("INR".equals(value(node, "currency", 3))); }
    private static String uuid(JsonNode node, String field) {
        String id = value(node, field, 36);
        expect(id.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"));
        return id;
    }

    private static OffsetDateTime date(JsonNode node, String field, ZoneId zone) {
        String value = value(node, field, 48);
        OffsetDateTime time = value.matches(".*(?:Z|[+-][0-9]{2}:[0-9]{2})$")
            ? OffsetDateTime.parse(value) : LocalDateTime.parse(value).atZone(zone).toOffsetDateTime();
        expect(time.getYear() >= 1970 && time.getYear() <= 2100);
        // Match PostgreSQL timestamp precision before checking run ordering.
        return time.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    private static boolean bool(JsonNode node, String field) {
        expect(node.path(field).isBoolean());
        return node.path(field).booleanValue();
    }

    private static int integer(JsonNode node, String field) {
        expect(node.path(field).isIntegralNumber() && node.path(field).canConvertToInt());
        return node.path(field).intValue();
    }

    private static String optional(JsonNode node, String field, int limit) {
        if (!node.hasNonNull(field)) return null;
        return value(node, field, limit);
    }

    private static String value(JsonNode node, String field, int limit) {
        JsonNode value = node.path(field);
        expect(value.isString() && value.stringValue().length() <= limit);
        return value.stringValue();
    }

    private static JsonNode array(JsonNode node, String field) {
        JsonNode value = node.path(field);
        expect(value.isArray() && value.size() <= 250);
        return value;
    }

    private static void fields(JsonNode node, String allowed) {
        expect(node != null && node.isObject());
        Set<String> names = Set.of(allowed.split(" "));
        node.propertyNames().forEach(name -> expect(names.contains(name)));
    }

    private static void expect(boolean condition) { if (!condition) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("INVALID_PAYLOAD"); }
}

package org.financialmirror;

import static org.assertj.core.api.Assertions.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ChecksTest {
    @Test void totpMatchesRfcVectorAndRejectsUseOfSameStep() {
        byte[] key = "12345678901234567890".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertThat(Secrets.totp(key, 1)).isEqualTo("287082");
        assertThat(Secrets.acceptedStep(key, 2, 0, "287082")).isEqualTo(1);
        assertThat(Secrets.acceptedStep(key, 2, 1, "287082")).isEqualTo(-1);
        assertThat(Secrets.base32(new byte[]{102, 111, 111})).isEqualTo("MZXW6");
    }

    @Test void exactThresholdUsesInstantAcrossInputOffsets() {
        Instant last = OffsetDateTime.parse("2026-12-10T10:00:00+05:30").toInstant();
        var link = new Integration.Link(UUID.randomUUID(), null, new byte[32], null, null, last, last, last,
            last, last, last, null, "Asia/Kolkata");
        assertThat(Integration.state(link, last.plusSeconds(86399)).state()).isEqualTo("CONNECTED");
        assertThat(Integration.state(link, last.plusSeconds(86400)).state()).isEqualTo("LOCKED");
        assertThat(Integration.state(null, last).state()).isEqualTo("NOT_CONFIGURED");
    }

    @Test void totalsReconcileWithDrilldownAndReportTiesAndRecurrence() {
        Instant date = Instant.parse("2026-12-07T06:00:00Z");
        var rows = List.of(row("01", date, "0.10", "EXPENSE", "A", "Food & dining"),
            row("02", date.plus(Duration.ofDays(7)), "0.20", "EXPENSE", "A", "Food & dining"),
            row("03", date, "0.30", "EXPENSE", "B", "Shopping"),
            row("04", date, "0.89", "INCOME", "Studio", "Uncategorized"),
            row("05", date, "520.08", "TRANSFER", null, "Uncategorized"),
            row("06", date, "0.29", "REFUND", "A", "Food & dining"));
        var report = Ledger.summarize(rows, ZoneId.of("Asia/Kolkata"));
        assertThat(report.totals().net()).isEqualByComparingTo("0.29");
        assertThat(report.totals().transfers()).isEqualByComparingTo("520.08");
        assertThat(report.totals().other()).isEqualByComparingTo("0");
        assertThat(report.totals().refunds()).isEqualByComparingTo("0.29");
        assertThat(report.slices().stream().map(Ledger.Slice::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
            .isEqualByComparingTo(report.totals().expenses());
        assertThat(report.slices().getFirst().count()).isEqualTo(2);
        assertThat(report.slices().getFirst().percent()).isEqualByComparingTo("50.0");
        assertThat(report.top()).containsExactly("Food & dining", "Shopping");
        assertThat(report.recurring()).containsExactly(new Ledger.Recurrence("A", 2));
        assertThat(Ledger.summarize(List.of(), ZoneOffset.UTC).slices()).allSatisfy(slice -> assertThat(slice.percent()).isNull());
    }

    @Test void mappingsKeepAmbiguousCreditsAndCardRepaymentsOutOfTotals() {
        assertThat(Ledger.kind("INCOME", "Uncategorized")).isEqualTo("OTHER");
        assertThat(Ledger.kind("INCOME", "Salary")).isEqualTo("INCOME");
        assertThat(Ledger.kind("INCOME", "Refund")).isEqualTo("REFUND");
        assertThat(Ledger.kind("CREDIT", "Food")).isEqualTo("EXPENSE");
        assertThat(Ledger.kind("EXPENSE", "Credit card repayment")).isEqualTo("TRANSFER");
        assertThat(Ledger.category("Food")).isEqualTo("Food & dining");
        assertThat(Ledger.category("misc")).isEqualTo("Miscellaneous");
        assertThat(Ledger.category("unmapped")).isEqualTo("Uncategorized");
        assertThat(Ledger.monday(LocalDate.parse("2026-12-13"))).isEqualTo("2026-12-07");
    }

    @Test void clockRollbackRangeAndEncryptionBoundaries() {
        Instant now = Instant.parse("2026-12-13T05:00:00Z");
        var link = new Integration.Link(UUID.randomUUID(), null, new byte[32], null, null, now, now, now,
            now,now,now,null,"Asia/Kolkata");
        assertThat(Integration.state(link,now.minusNanos(1)).state()).isEqualTo("LOCKED");
        var local = new Settings("http://localhost:8080","Asia/Kolkata",Base64.getEncoder().encodeToString(Secrets.random(32)),
            "test@example.invalid",8,9,false);
        assertThatThrownBy(() -> new Settings("http://remote.invalid","UTC","AA==","test@example.invalid",8,9,false))
            .isInstanceOf(IllegalArgumentException.class);
        Secrets secrets = new Secrets(local);
        byte[] key = Secrets.random(20);
        byte[] cipher = secrets.encrypt(link.owner(),key);
        assertThat(secrets.decrypt(link.owner(),cipher)).isEqualTo(key);
        assertThatThrownBy(() -> secrets.decrypt(UUID.randomUUID(),cipher)).isInstanceOf(IllegalStateException.class);
        cipher[15] ^= 1;
        assertThatThrownBy(() -> secrets.decrypt(link.owner(),cipher)).isInstanceOf(IllegalStateException.class);
        LocalDate day = LocalDate.of(2024,1,1);
        assertThatThrownBy(() -> new Ledger.Window(day,day.plusYears(1).plusDays(1))).isInstanceOf(IllegalArgumentException.class);
    }

    private static Ledger.Movement row(String id, Instant time, String amount, String kind, String merchant, String category) {
        return new Ledger.Movement(id, time, new BigDecimal(amount), kind, merchant, "Sample account", category);
    }
}

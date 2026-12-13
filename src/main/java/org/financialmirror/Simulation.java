package org.financialmirror;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
class Simulation {
    private final Settings settings;
    private final Clock clock;
    Simulation(Settings settings, Clock clock) { this.settings = settings; this.clock = clock; }

    LocalDate today() { return LocalDate.now(clock.withZone(settings.zone())); }

    List<Ledger.Movement> movements(Ledger.Window window) {
        LocalDate monday = Ledger.monday(today());
        List<Ledger.Movement> sample = new ArrayList<>();
        for (int week = 0; week < 6; week++) {
            LocalDate start = monday.minusWeeks(week);
            add(sample, start, week, 0, "Fictional studio", 32800, "INCOME", "Uncategorized", "Sample checking •0421");
            add(sample, start, week, 0, "Corner cafe", 640 + week * 70, "EXPENSE", "Food & dining", "Sample checking •0421");
            add(sample, start, week, 0, "Parkside market", 1320 + week * 150, "EXPENSE", "Groceries", "Sample checking •0421");
            add(sample, start, week, 0, "City metro", 320, "EXPENSE", "Transport", "Sample wallet");
            add(sample, start, week, 0, "Book & paper", 925, "EXPENSE", "Shopping", "Sample checking •0421");
            add(sample, start, week, 0, "Grid utility", 1140, "EXPENSE", "Bills & utilities", "Sample checking •0421");
            add(sample, start, week, 0, "Studio cinema", 580, "EXPENSE", "Entertainment", "Sample wallet");
            add(sample, start, week, 2, "Corner cafe", 880 - week * 22, "EXPENSE", "Food & dining", "Sample checking •0421");
            add(sample, start, week, 4, "Parkside market", 460, "EXPENSE", "Groceries", "Sample checking •0421");
        }
        return sample.stream().filter(row -> {
            LocalDate day = row.time().atZone(settings.zone()).toLocalDate();
            return !day.isBefore(window.start()) && day.isBefore(window.end());
        }).toList();
    }

    List<Ledger.AccountView> balances() {
        return List.of(new Ledger.AccountView("Sample checking •0421", "CASH", new BigDecimal("28450.00"), clock.instant()),
            new Ledger.AccountView("Sample wallet", "WALLET", new BigDecimal("850.00"), clock.instant()));
    }

    private void add(List<Ledger.Movement> rows, LocalDate start, int week, int offset, String merchant,
                     int amount, String kind, String category, String account) {
        LocalDate day = start.plusDays(offset);
        if (!day.isAfter(today())) {
            Instant instant = day.atTime(0, 0).plusMinutes(rows.size() % 30).atZone(settings.zone()).toInstant();
            if (instant.isAfter(clock.instant())) instant = clock.instant();
            rows.add(new Ledger.Movement("sample-" + week + "-" + rows.size(), instant, BigDecimal.valueOf(amount, 0).setScale(2),
                kind, merchant, account, category));
        }
    }
}

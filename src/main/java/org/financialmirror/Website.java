package org.financialmirror;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@Controller
class Website {
    private static final int PAGE_SIZE = 12;
    private final Ledger ledger;
    private final Simulation simulation;
    private final Accounts accounts;
    private final Integration integration;
    private final JdbcTemplate db;
    private final Settings settings;
    private final Clock clock;

    Website(Ledger ledger, Simulation simulation, Accounts accounts, Integration integration, JdbcTemplate db, Settings settings, Clock clock) {
        this.ledger = ledger;
        this.simulation = simulation;
        this.accounts = accounts;
        this.integration = integration;
        this.db = db;
        this.settings = settings;
        this.clock = clock;
    }

    @ModelAttribute
    void currentView(@AuthenticationPrincipal Security.Identity identity, Model model) {
        if (identity != null) model.addAttribute("viewTag", identity.view());
    }

    @GetMapping("/") String landing() { return "landing"; }
    @GetMapping("/privacy") String privacy() { return "privacy"; }

    @GetMapping("/health")
    @ResponseBody Map<String,String> health() {
        db.queryForObject("select 1", Integer.class);
        return Map.of("status", "UP");
    }

    @GetMapping("/simulation")
    String simulation(@RequestParam(defaultValue="week") String period, @RequestParam(defaultValue="") String from,
                      @RequestParam(defaultValue="") String to, @RequestParam(defaultValue="") String account,
                      @RequestParam(defaultValue="") String category, @RequestParam(defaultValue="date-desc") String sort,
                      @RequestParam(defaultValue="1") int page, Model model) {
        return dashboard(true, period, from, to, account, category, sort, page, model, simulation::movements, simulation.balances(), null);
    }

    @GetMapping({"/dashboard", "/reports"})
    @Transactional
    public String privateDashboard(@AuthenticationPrincipal Security.Identity identity, @RequestParam(defaultValue="week") String period,
                            @RequestParam(defaultValue="") String from, @RequestParam(defaultValue="") String to,
                            @RequestParam(defaultValue="") String account, @RequestParam(defaultValue="") String category,
                            @RequestParam(defaultValue="date-desc") String sort, @RequestParam(defaultValue="1") int page,
                            jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response, Model model) {
        integration.requireOwner(identity);
        UUID user = identity.owner();
        Accounts.Owner owner = accounts.owner(user);
        if (!owner.profiled()) return "redirect:/profile";
        Integration.Status status = integration.status(user);
        if (!status.state().equals("CONNECTED")) {
            if (status.state().equals("LOCKED")) {
                response.setStatus(403);
                return connection(model, status, null);
            }
            return "redirect:/connection";
        }
        if (request.getRequestURI().equals("/reports") && period.equals("week")) period = "history";
        model.addAttribute("oldestMovement", ledger.oldestMovement(user))
            .addAttribute("stale", Duration.between(status.lastSuccess(), clock.instant()).toHours() >= 3);
        if (period.equals("history")) {
            model.addAttribute("versions", db.query("""
                select distinct on (week_start) week_start, version, created_at
                from weekly_report where owner_id=? order by week_start desc,version desc limit 104
                """, (rs, i) -> new ReportLink(rs.getObject(1, LocalDate.class), rs.getInt(2),
                    ledger.date(rs.getObject(3, OffsetDateTime.class).toInstant())), user));
        }
        model.addAttribute("remainingMs", remaining(status));
        String template = dashboard(false, period, from, to, account, category, sort, page, model,
            window -> ledger.movements(user, window), ledger.balances(user), status);
        // A large report may have crossed the cutoff during calculation.
        if (remaining(status) == 0) {
            model.asMap().clear();
            currentView(identity, model);
            response.setStatus(403);
            return connection(model, integration.status(user), null);
        }
        return template;
    }

    record ReportLink(LocalDate week, int version, String revised) {}
    record Option(String name, String href) {}
    record Chart(Ledger.Slice slice, String href) {}

    private String dashboard(boolean demo, String period, String from, String to, String account, String category,
                             String sort, int page, Model model, Function<Ledger.Window,List<Ledger.Movement>> provider,
                             List<Ledger.AccountView> balances, Integration.Status status) {
        try {
            if (!category.isEmpty() && !Ledger.CATEGORIES.contains(category) || account.length() > 80 || page < 1)
                throw new IllegalArgumentException();
            LocalDate today = LocalDate.now(clock.withZone(settings.zone()));
            LocalDate current = Ledger.monday(today);
            Ledger.Window window = switch (period) {
                case "week", "history" -> new Ledger.Window(current, current.plusWeeks(1));
                case "past" -> {
                    LocalDate start = from.isBlank() ? current.minusWeeks(1) : LocalDate.parse(from);
                    if (start.isBefore(LocalDate.of(1969,12,29)) || !start.equals(Ledger.monday(start)) || !start.isBefore(current)) throw new IllegalArgumentException();
                    yield new Ledger.Window(start, start.plusWeeks(1));
                }
                case "month" -> new Ledger.Window(today.withDayOfMonth(1), today.withDayOfMonth(1).plusMonths(1));
                case "year" -> new Ledger.Window(today.withDayOfYear(1), today.withDayOfYear(1).plusYears(1));
                case "custom" -> {
                    LocalDate start = LocalDate.parse(from);
                    if (start.getYear() < 1970) throw new IllegalArgumentException();
                    yield new Ledger.Window(start, LocalDate.parse(to).plusDays(1));
                }
                default -> throw new IllegalArgumentException();
            };
            Comparator<Ledger.Movement> order = switch (sort) {
                case "date-desc" -> Comparator.comparing(Ledger.Movement::time).reversed();
                case "date-asc" -> Comparator.comparing(Ledger.Movement::time);
                case "amount-desc" -> Comparator.comparing(Ledger.Movement::amount).reversed();
                case "amount-asc" -> Comparator.comparing(Ledger.Movement::amount);
                default -> throw new IllegalArgumentException();
            };
            String base = demo ? "/simulation" : "/dashboard";
            List<Ledger.Movement> all = provider.apply(window);
            List<String> accountNames = java.util.stream.Stream.concat(all.stream().map(Ledger.Movement::account),
                balances.stream().map(Ledger.AccountView::label)).filter(Objects::nonNull).distinct().sorted().toList();
            List<Ledger.Movement> scoped = filterAccount(all, account);
            Ledger.Summary summary = Ledger.summarize(scoped, settings.zone());
            List<Ledger.Movement> selected = scoped.stream().filter(row -> category.isEmpty()
                || row.kind().equals("EXPENSE") && category.equals(row.category())).sorted(order.thenComparing(Ledger.Movement::id)).toList();
            int last = Math.max(1, (selected.size() + PAGE_SIZE - 1) / PAGE_SIZE);
            int shown = Math.min(page, last);
            int firstIndex = (shown - 1) * PAGE_SIZE;
            List<Chart> chart = summary.slices().stream().map(slice -> new Chart(slice,
                url(base, period, from, to, account, slice.category(), sort, 1) + "#transactions")).toList();
            List<Option> periods = List.of(new Option("This week", url(base, "week", "", "", account, "", sort, 1)),
                new Option("Last week", url(base, "past", "", "", account, "", sort, 1)),
                new Option("This month", url(base, "month", "", "", account, "", sort, 1)),
                new Option("This year", url(base, "year", "", "", account, "", sort, 1)),
                new Option("Report history", url(base, "history", "", "", account, "", sort, 1)));
            if (demo && period.equals("history")) {
                model.addAttribute("versions", java.util.stream.IntStream.rangeClosed(1, 5)
                    .mapToObj(index -> new ReportLink(current.minusWeeks(index), 1, null)).toList());
            }
            model.addAttribute("demo", demo).addAttribute("base", base).addAttribute("period", period)
                .addAttribute("window", window).addAttribute("endInclusive", window.end().minusDays(1)).addAttribute("today", today)
                .addAttribute("partial", !window.end().isBefore(today.plusDays(1))).addAttribute("summary", summary)
                .addAttribute("chart", chart).addAttribute("periods", periods).addAttribute("category", category)
                .addAttribute("selectedSlice", chart.stream().map(Chart::slice).filter(s -> s.category().equals(category)).findFirst().orElse(null))
                .addAttribute("account", account).addAttribute("accountNames", accountNames).addAttribute("sort", sort)
                .addAttribute("from", from).addAttribute("to", to).addAttribute("categories", Ledger.CATEGORIES)
                .addAttribute("rows", selected.subList(firstIndex, Math.min(selected.size(), firstIndex + PAGE_SIZE)))
                .addAttribute("page", shown).addAttribute("pages", last).addAttribute("count", selected.size())
                .addAttribute("back", url(base, period, from, to, account, "", sort, 1))
                .addAttribute("prev", url(base, period, from, to, account, category, sort, shown - 1) + "#transactions")
                .addAttribute("next", url(base, period, from, to, account, category, sort, shown + 1) + "#transactions")
                .addAttribute("balances", balances.stream().filter(row -> account.isEmpty() || account.equals(row.label())).toList())
                .addAttribute("status", status).addAttribute("format", new Formatting(ledger));
            if (period.equals("week") || period.equals("past")) {
                BigDecimal baseline = Ledger.totals(filterAccount(provider.apply(window.previousWeek()), account)).expenses();
                BigDecimal difference = summary.totals().expenses().subtract(baseline);
                model.addAttribute("delta", difference).addAttribute("deltaPercent", Ledger.percentage(difference, baseline));
            }
            return "dashboard";
        } catch (DateTimeException | IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid report filters");
        }
    }

    public record Formatting(Ledger ledger) {
        public String money(BigDecimal amount) { return Ledger.money(amount); }
        public String date(Instant date) { return ledger.date(date); }
        public String day(LocalDate day) { return day.format(java.time.format.DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH)); }
    }

    private static List<Ledger.Movement> filterAccount(List<Ledger.Movement> rows, String account) {
        return rows.stream().filter(row -> account.isEmpty() || account.equals(row.account())).toList();
    }

    private static String url(String base, String period, String from, String to, String account, String category, String sort, int page) {
        return UriComponentsBuilder.fromPath(base).queryParam("period", "{period}").queryParam("from", "{start}")
            .queryParam("to", "{end}").queryParam("account", "{account}").queryParam("category", "{category}")
            .queryParam("sort", "{sort}").queryParam("page", "{page}").encode().buildAndExpand(period, from, to, account, category, sort, page).toUriString();
    }

    @PostMapping("/transactions/category")
    @Transactional
    public String correct(@AuthenticationPrincipal Security.Identity identity, @RequestParam String id, @RequestParam String category) {
        integration.requireFresh(identity);
        ledger.override(identity.owner(), id, category);
        integration.reportsDirty(identity.owner());
        return "redirect:/dashboard#transactions";
    }

    @GetMapping("/api/connection")
    @ResponseBody Map<String,Object> status(@AuthenticationPrincipal Security.Identity identity) {
        var status = integration.status(identity.owner());
        Map<String,Object> data = new LinkedHashMap<>();
        data.put("state", status.state());
        data.put("view", identity.view());
        data.put("remainingMs", remaining(status));
        data.put("lastSuccess", status.lastSuccess());
        return data;
    }

    private long remaining(Integration.Status status) {
        return !"CONNECTED".equals(status.state()) ? 0 : Math.max(0, Duration.between(clock.instant(), status.deadline()).toMillis());
    }

    @GetMapping("/connection")
    String connection(@AuthenticationPrincipal Security.Identity identity, Model model) {
        if (!accounts.owner(identity.owner()).profiled()) return "redirect:/profile";
        return connection(model, integration.status(identity.owner()), null);
    }

    @PostMapping("/connection")
    String configure(@AuthenticationPrincipal Security.Identity identity, @RequestParam String action,
                     @RequestParam(defaultValue="false") boolean consent, @RequestParam(defaultValue="Asia/Kolkata") String zone, Model model) {
        if (action.equals("disconnect")) {
            integration.disconnect(identity);
            return "redirect:/connection";
        }
        if (!Set.of("test", "live").contains(action) || !consent) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        Integration.Credential credential = integration.configure(identity, action.equals("test"), zone);
        return connection(model, integration.status(identity.owner()), credential);
    }

    private String connection(Model model, Integration.Status status, Integration.Credential credential) {
        model.addAttribute("status", status).addAttribute("credential", credential).addAttribute("origin", settings.origin().toString())
            .addAttribute("format", new Formatting(ledger));
        return "connection";
    }
}

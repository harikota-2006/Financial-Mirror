"use strict";

const FinancialMirrorSimulation = (() => {
  const DAY = 86_400_000;
  const IST_OFFSET = 330 * 60_000;
  const PAGE_SIZE = 12;
  const CATEGORY_NAMES = Object.freeze([
    "Food & dining", "Shopping", "Groceries", "Transport", "Healthcare",
    "Education", "Entertainment", "Bills & utilities", "Subscriptions",
    "Essentials", "Miscellaneous", "Uncategorized"
  ]);
  const PERIODS = Object.freeze([
    ["week", "This week"], ["past", "Last week"], ["month", "This month"],
    ["year", "This year"], ["history", "Report history"]
  ]);
  const SORTS = Object.freeze([
    ["date-desc", "Newest first"], ["date-asc", "Oldest first"],
    ["amount-desc", "Highest amount"], ["amount-asc", "Lowest amount"]
  ]);
  const CHECKING = "Sample checking •0421";
  const WALLET = "Sample wallet";
  const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

  // Calendar dates are stored as UTC midnights. Their displayed zone is Asia/Kolkata.
  function localDay(instant) {
    return Math.floor((instant + IST_OFFSET) / DAY) * DAY;
  }

  function monday(day) {
    return day - ((new Date(day).getUTCDay() + 6) % 7) * DAY;
  }

  function iso(day) {
    return new Date(day).toISOString().slice(0, 10);
  }

  function dayLabel(day) {
    const date = new Date(day);
    return date.getUTCDate() + " " + MONTHS[date.getUTCMonth()] + " " + date.getUTCFullYear();
  }

  function timestamp(instant) {
    const time = new Date(instant + IST_OFFSET);
    const hour = String(time.getUTCHours()).padStart(2, "0");
    const minute = String(time.getUTCMinutes()).padStart(2, "0");
    return dayLabel(time.getTime()) + ", " + hour + ":" + minute + " IST";
  }

  function parseDay(value) {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) throw new RangeError("Enter a valid date.");
    const day = Date.parse(value + "T00:00:00Z");
    if (!Number.isFinite(day) || iso(day) !== value) throw new RangeError("Enter a valid date.");
    return day;
  }

  function anniversary(day) {
    const d = new Date(day);
    const year = d.getUTCFullYear() + 1;
    const month = d.getUTCMonth();
    const last = new Date(Date.UTC(year, month + 1, 0)).getUTCDate();
    return Date.UTC(year, month, Math.min(last, d.getUTCDate()));
  }

  function reportWindow(params, today) {
    const current = monday(today);
    const date = new Date(today);
    const year = date.getUTCFullYear();
    const month = date.getUTCMonth();
    const out = { start: current, end: current + 7 * DAY, current };
    switch (params.period) {
      case "week":
      case "history":
        break;
      case "past":
        out.start = params.from ? parseDay(params.from) : current - 7 * DAY;
        if (out.start < Date.UTC(1969, 11, 29) || out.start >= current || monday(out.start) !== out.start) {
          throw new RangeError("Choose a completed week beginning on Monday.");
        }
        out.end = out.start + 7 * DAY;
        break;
      case "month":
        out.start = Date.UTC(year, month, 1);
        out.end = Date.UTC(year, month + 1, 1);
        break;
      case "year":
        out.start = Date.UTC(year, 0, 1);
        out.end = Date.UTC(year + 1, 0, 1);
        break;
      case "custom":
        out.start = parseDay(params.from);
        out.end = parseDay(params.to) + DAY;
        if (out.start < Date.UTC(1970, 0, 1)) throw new RangeError("Start dates must be in 1970 or later.");
        break;
      default:
        throw new RangeError("Choose a valid reporting period.");
    }
    if (out.end <= out.start || out.end > anniversary(out.start) || out.end >= Date.UTC(2102, 0, 1)) {
      throw new RangeError("Choose a valid date range of up to one year.");
    }
    return out;
  }

  function parameters(search) {
    const query = new URLSearchParams(search);
    const params = {
      period: query.get("period") || "week",
      from: query.get("from") || "",
      to: query.get("to") || "",
      account: query.get("account") || "",
      category: query.get("category") || "",
      sort: query.get("sort") || "date-desc",
      page: query.get("page") || "1"
    };
    if (params.account.length > 80 || (params.category && !CATEGORY_NAMES.includes(params.category))) {
      throw new RangeError("Choose a valid account and spending category.");
    }
    if (!SORTS.some(([key]) => key === params.sort) || !/^\+?\d+$/.test(params.page)) {
      throw new RangeError("Choose a valid sort order and page number.");
    }
    params.page = Number(params.page);
    if (!Number.isInteger(params.page) || params.page < 1 || params.page > 2_147_483_647) {
      throw new RangeError("Choose a valid page number.");
    }
    return params;
  }

  function sampleRows(now, today) {
    const anchor = monday(today);
    const rows = [];
    for (let week = 0; week < 6; week++) {
      const start = anchor - week * 7 * DAY;
      const recipes = [
        [0, "Fictional studio", 32_800, "INCOME", "Uncategorized", CHECKING],
        [0, "Corner cafe", 640 + week * 70, "EXPENSE", "Food & dining", CHECKING],
        [0, "Parkside market", 1320 + week * 150, "EXPENSE", "Groceries", CHECKING],
        [0, "City metro", 320, "EXPENSE", "Transport", WALLET],
        [0, "Book & paper", 925, "EXPENSE", "Shopping", CHECKING],
        [0, "Grid utility", 1140, "EXPENSE", "Bills & utilities", CHECKING],
        [0, "Studio cinema", 580, "EXPENSE", "Entertainment", WALLET],
        [2, "Corner cafe", 880 - week * 22, "EXPENSE", "Food & dining", CHECKING],
        [4, "Parkside market", 460, "EXPENSE", "Groceries", CHECKING]
      ];
      for (const [offset, merchant, rupees, kind, category, account] of recipes) {
        const day = start + offset * DAY;
        if (day > today) continue;
        const time = Math.min(now, day - IST_OFFSET + (rows.length % 30) * 60_000);
        rows.push({ id: "sample-" + week + "-" + rows.length, day, time,
          amount: BigInt(rupees) * 100n, kind, merchant, account, category });
      }
    }
    return rows;
  }

  function amountLabel(paise) {
    const absolute = paise < 0n ? -paise : paise;
    return (paise < 0n ? "−" : "") + "₹" + (absolute / 100n).toLocaleString("en-US")
      + "." + String(absolute % 100n).padStart(2, "0");
  }

  function divideHalfUp(numerator, denominator) {
    const negative = (numerator < 0n) !== (denominator < 0n);
    const n = numerator < 0n ? -numerator : numerator;
    const d = denominator < 0n ? -denominator : denominator;
    const rounded = (n + d / 2n) / d;
    return negative ? -rounded : rounded;
  }

  function percentage(part, whole) {
    if (whole === 0n) return null;
    const tenths = divideHalfUp(part * 1000n, whole);
    const absolute = tenths < 0n ? -tenths : tenths;
    return (tenths < 0n ? "-" : "") + (absolute / 10n) + "." + (absolute % 10n);
  }

  function arc(start, end, total) {
    if (end - start === total) return "M110 29 A81 81 0 1 1 110 191 A81 81 0 1 1 110 29";
    // Monetary arithmetic stays exact; only presentation coordinates use floats.
    const precision = 100_000_000_000_000n;
    const angle = value => Number(divideHalfUp(value * precision, total)) / Number(precision) * 2 * Math.PI;
    const first = angle(start);
    const last = angle(end);
    const point = a => (110 + 81 * Math.sin(a)).toFixed(14) + " " + (110 - 81 * Math.cos(a)).toFixed(14);
    return "M" + point(first) + " A81 81 0 " + (last - first > Math.PI ? 1 : 0) + " 1 " + point(last);
  }

  function totals(rows) {
    const byKind = new Map();
    for (const row of rows) byKind.set(row.kind, (byKind.get(row.kind) ?? 0n) + row.amount);
    const income = byKind.get("INCOME") ?? 0n;
    const expenses = byKind.get("EXPENSE") ?? 0n;
    return { income, expenses, net: income - expenses, count: rows.length, refunds: byKind.get("REFUND") ?? 0n,
      transfers: byKind.get("TRANSFER") ?? 0n, other: byKind.get("OTHER") ?? 0n };
  }

  function compare(a, b) {
    return a < b ? -1 : a > b ? 1 : 0;
  }

  function summarize(rows) {
    const numbers = totals(rows);
    const spending = rows.filter(row => row.kind === "EXPENSE");
    const merchants = new Map();
    for (const row of spending) {
      const key = row.merchant.toLowerCase();
      if (!merchants.has(key)) merchants.set(key, { merchant: row.merchant, count: 0, weeks: new Set() });
      const merchant = merchants.get(key);
      merchant.count++;
      merchant.weeks.add(monday(row.day));
    }
    let cumulative = 0n;
    const slices = CATEGORY_NAMES.map((name, index) => {
      const matches = spending.filter(row => row.category === name);
      const amount = matches.reduce((total, row) => total + row.amount, 0n);
      const next = cumulative + amount;
      const path = amount === 0n ? null : arc(cumulative, next, numbers.expenses);
      cumulative = next;
      return { category: name, amount, percent: percentage(amount, numbers.expenses), path, index };
    });
    const high = slices.reduce((max, slice) => slice.amount > max ? slice.amount : max, 0n);
    const top = high === 0n ? [] : slices.filter(slice => slice.amount === high).map(slice => slice.category);
    const recurring = Array.from(merchants.values()).filter(item => item.weeks.size >= 2)
      .sort((a, b) => b.count - a.count || compare(a.merchant, b.merchant)).slice(0, 5);
    return { totals: numbers, slices, top, recurring };
  }

  function report(search, now = Date.now()) {
    const params = parameters(search);
    const today = localDay(now);
    const window = reportWindow(params, today);
    const rows = sampleRows(now, today);
    const inScope = (start, end) => rows.filter(row => row.day >= start && row.day < end
      && (!params.account || params.account === row.account));
    const scope = inScope(window.start, window.end);
    const summary = summarize(scope);
    const orderBy = params.sort.startsWith("amount") ? "amount" : "time";
    const direction = params.sort.endsWith("desc") ? -1 : 1;
    const selected = scope.filter(row => !params.category || (row.kind === "EXPENSE" && row.category === params.category))
      .sort((a, b) => direction * compare(a[orderBy], b[orderBy]) || compare(a.id, b.id));
    const pages = Math.max(1, Math.ceil(selected.length / PAGE_SIZE));
    const page = Math.min(pages, params.page);
    const first = (page - 1) * PAGE_SIZE;
    let delta = null;
    let deltaPercent = null;
    if (params.period === "week" || params.period === "past") {
      const prior = totals(inScope(window.start - 7 * DAY, window.start)).expenses;
      delta = summary.totals.expenses - prior;
      deltaPercent = percentage(delta, prior);
    }
    const balances = [
      { label: CHECKING, type: "CASH", amount: 2_845_000n, time: now },
      { label: WALLET, type: "WALLET", amount: 85_000n, time: now }
    ].filter(balance => !params.account || params.account === balance.label);
    const history = Array.from({ length: 5 }, (_, index) => window.current - (index + 1) * 7 * DAY);
    return { params, summary, balances, page, pages, count: selected.length, rows: selected.slice(first, first + PAGE_SIZE),
      history, delta, deltaPercent, start: window.start, endInclusive: window.end - DAY, partial: window.end >= today + DAY };
  }

  return Object.freeze({ CATEGORY_NAMES, PERIODS, SORTS, CHECKING, WALLET, DAY, iso, dayLabel, timestamp,
    amountLabel, percentage, report });
})();

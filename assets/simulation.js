"use strict";

(() => {
  const model = FinancialMirrorSimulation;
  const svgNs = "http://www.w3.org/2000/svg";
  const byId = id => document.getElementById(id);
  const setText = (id, text) => { byId(id).textContent = text; };

  function element(tag, text) {
    const node = document.createElement(tag);
    if (text !== undefined) node.textContent = text;
    return node;
  }

  function anchor(label, href) {
    const link = element("a", label);
    link.href = href;
    return link;
  }

  function reportLink(params, changes, fragment = "") {
    const query = new URLSearchParams({ ...params, ...changes });
    return "./simulation.html?" + query + fragment;
  }

  function renderHeader(view) {
    const { params } = view;
    const history = params.period === "history";
    setText("overview-title", history ? "Weekly report history" : "Spending overview");
    byId("range").hidden = history;
    setText("range-label", " " + model.dayLabel(view.start) + " – " + model.dayLabel(view.endInclusive) + " ");
    byId("partial").hidden = !view.partial;
    const periods = document.querySelector(".periods");
    for (const [period, title] of model.PERIODS) {
      const link = anchor(title, reportLink(params, { period, from: "", to: "", category: "", page: 1 }));
      if (period === params.period) link.setAttribute("aria-current", "page");
      periods.append(link);
    }
    byId("dashboard-head").hidden = false;
    periods.hidden = false;
  }

  function renderHistory(view) {
    const list = document.querySelector(".history-list");
    for (const day of view.history) {
      const item = element("li");
      const query = new URLSearchParams({ period: "past", from: model.iso(day), account: view.params.account });
      item.append(anchor("Week of " + model.dayLabel(day), "./simulation.html?" + query));
      list.append(item);
    }
    byId("history").hidden = false;
  }

  function renderTotals(view) {
    const { totals } = view.summary;
    setText("income", model.amountLabel(totals.income));
    setText("expenses", model.amountLabel(totals.expenses));
    setText("net", model.amountLabel(totals.net));
    setText("total-count", totals.count);
    setText("chart-total", model.amountLabel(totals.expenses));
    if (view.delta !== null) {
      setText("expense-comparison", model.amountLabel(view.delta) + " vs prior week");
      const percent = view.deltaPercent === null ? "No prior baseline" : view.deltaPercent + "%";
      setText("delta", model.amountLabel(view.delta) + " · " + percent);
      byId("delta").hidden = false;
      byId("previous-week").hidden = false;
    }
  }

  function options(select, values) {
    for (const [value, label] of values) {
      const option = element("option", label);
      option.value = value;
      select.append(option);
    }
  }

  function renderFilters(view) {
    const { params } = view;
    const filter = byId("report-filters");
    options(filter.elements.account, [[model.CHECKING, model.CHECKING], [model.WALLET, model.WALLET]]);
    options(filter.elements.category, model.CATEGORY_NAMES.map(name => [name, name]));
    options(filter.elements.sort, model.SORTS);
    for (const field of ["period", "from", "to", "category", "sort"]) filter.elements[field].value = params[field];
    filter.elements.account.value = [model.CHECKING, model.WALLET].includes(params.account) ? params.account : "";

    const custom = byId("custom-filters");
    for (const field of ["account", "category", "sort"]) custom.elements[field].value = params[field];
    custom.elements.from.value = model.iso(view.start);
    custom.elements.to.value = model.iso(view.endInclusive);
    byId("custom-details").open = params.period === "custom";
  }

  function renderChart(view) {
    const svg = document.querySelector(".donut-wrap svg");
    const legend = document.querySelector(".legend");
    for (const slice of view.summary.slices) {
      const href = reportLink(view.params, { category: slice.category, page: 1 }, "#transactions");
      const amount = model.amountLabel(slice.amount);
      if (slice.path) {
        const link = document.createElementNS(svgNs, "a");
        link.setAttribute("href", href);
        link.setAttribute("tabindex", "0");
        link.setAttribute("aria-label", slice.category + ", " + amount + ", " + slice.percent + " percent");
        const path = document.createElementNS(svgNs, "path");
        path.setAttribute("d", slice.path);
        path.setAttribute("class", "segment c" + slice.index);
        link.append(path);
        svg.append(link);
      }
      const row = element("li");
      const link = anchor(undefined, href);
      if (slice.category === view.params.category) link.setAttribute("aria-current", "true");
      const swatch = element("i");
      swatch.className = "swatch c" + slice.index;
      link.append(swatch, element("span", slice.category), element("strong", amount),
        element("span", slice.percent === null ? "—" : slice.percent + "%"));
      row.append(link);
      legend.append(row);
    }
  }

  function renderInsights(view) {
    const { top, recurring, totals } = view.summary;
    setText("top-category", top.length ? top.join(", ") : "No spending");
    for (const kind of ["refunds", "transfers", "other"]) setText(kind, model.amountLabel(totals[kind]));
    byId("no-repeat").hidden = recurring.length !== 0;
    for (const item of recurring) {
      byId("recurring").append(element("li", item.merchant + " · " + item.count + " transactions"));
    }
    byId("no-balances").hidden = view.balances.length !== 0;
    for (const balance of view.balances) {
      const item = element("li");
      item.append(element("strong", balance.label), element("span", balance.type),
        element("b", model.amountLabel(balance.amount)), element("small", model.timestamp(balance.time)));
      byId("balances").append(item);
    }
  }

  function renderTransactions(view) {
    const { category } = view.params;
    const slice = view.summary.slices.find(item => item.category === category);
    setText("transaction-title", category || "Transactions");
    if (slice) {
      const percent = slice.percent === null ? "—" : slice.percent + "% of expenses";
      setText("row-count", model.amountLabel(slice.amount) + " · " + percent + " · " + view.count + " transactions");
      const back = byId("back-link");
      back.href = reportLink(view.params, { category: "", page: 1 }, "#transactions");
      back.hidden = false;
    } else {
      setText("row-count", view.count + " transactions in this view");
    }

    const table = document.querySelector(".table-wrap");
    byId("empty-rows").hidden = view.rows.length !== 0;
    table.hidden = view.rows.length === 0;
    const body = table.querySelector("tbody");
    for (const movement of view.rows) {
      const row = element("tr");
      const kind = element("td");
      kind.append(element("span", movement.kind === "EXPENSE" ? movement.category : movement.kind));
      row.append(element("td", movement.merchant), element("td", model.timestamp(movement.time)),
        element("td", movement.account), kind, element("td", model.amountLabel(movement.amount)));
      body.append(row);
    }
    if (view.pages > 1) {
      document.querySelector(".pagination").hidden = false;
      setText("page-count", "Page " + view.page + " of " + view.pages);
      const previous = byId("previous-page");
      const next = byId("next-page");
      previous.href = reportLink(view.params, { page: view.page - 1 }, "#transactions");
      next.href = reportLink(view.params, { page: view.page + 1 }, "#transactions");
      previous.hidden = view.page === 1;
      next.hidden = view.page === view.pages;
    }
  }

  let view;
  try {
    view = model.report(window.location.search);
  } catch (error) {
    if (!(error instanceof RangeError)) throw error;
    setText("report-error", error.message);
    byId("invalid-report").hidden = false;
    byId("script-fallback").hidden = true;
    return;
  }
  renderHeader(view);
  if (view.params.period === "history") {
    renderHistory(view);
  } else {
    renderTotals(view);
    renderFilters(view);
    renderChart(view);
    renderInsights(view);
    renderTransactions(view);
    byId("report-content").hidden = false;
    if (window.location.hash === "#transactions") {
      const target = byId("transactions");
      target.focus({ preventScroll: true });
      target.scrollIntoView();
    }
  }
  byId("script-fallback").hidden = true;
})();

"use strict";

const view = document.querySelector("[data-monitor]");
const pause = document.querySelector("#paused");
const copyStatus = document.querySelector("#copy-status");
let timer;
let pending;

async function copyValue(button) {
  const source = document.getElementById(button.dataset.copy);
  if (!source || !copyStatus) return;
  try {
    await navigator.clipboard.writeText(source.textContent);
    copyStatus.textContent = "Copied.";
  } catch {
    copyStatus.textContent = "Select the text to copy it manually.";
  }
}

for (const button of document.querySelectorAll("[data-copy]")) {
  button.addEventListener("click", () => copyValue(button));
}

const dashboard = view?.dataset.monitor === "dashboard";
let deadlineTimer;
let leaving = false;

function blankFinancialView() {
  clearTimeout(timer);
  clearTimeout(deadlineTimer);
  pending?.abort();
  pending = null;
  if (dashboard && view.isConnected) {
    view.replaceChildren();
    view.replaceWith(pause.content.cloneNode(true));
  }
}

function pollAfter(milliseconds) {
  clearTimeout(timer);
  timer = setTimeout(checkConnection, milliseconds);
}

// The response budget comes from the server. Subtract transit time conservatively.
function armDeadline(remaining, started) {
  clearTimeout(deadlineTimer);
  const delay = Math.max(0, remaining - (performance.now() - started));
  deadlineTimer = setTimeout(() => {
    blankFinancialView();
    checkConnection();
  }, delay);
}

async function checkConnection() {
  if (leaving) return;
  clearTimeout(timer);
  pending?.abort();
  const controller = new AbortController();
  pending = controller;
  const started = performance.now();
  const timeout = setTimeout(() => controller.abort(), 5000);
  try {
    const response = await fetch("/api/connection", { cache: "no-store", signal: controller.signal });
    if (controller !== pending) return;
    if (response.status === 401) {
      blankFinancialView();
      window.location.replace("/auth/login");
      return;
    }
    if (!response.ok) throw new Error("Connection unavailable");
    const status = await response.json();
    if (controller !== pending) return;
    // A different browser tab may have signed in under another account.
    if (status.view !== view.dataset.view) {
      blankFinancialView();
      document.querySelector(".credentials")?.remove();
      window.location.replace("/connection");
      return;
    }
    if (dashboard) {
      if (status.state !== "CONNECTED") {
        blankFinancialView();
        window.location.replace("/connection");
        return;
      }
      if (!view.isConnected) {
        // Avoid a refresh loop when only a fraction of a second remains.
        if (status.remainingMs > 1000) window.location.reload();
        else pollAfter(1100);
        return;
      }
      armDeadline(status.remainingMs, started);
    } else if (status.state !== view.dataset.state) {
      window.location.replace("/connection");
      return;
    }
    pollAfter(dashboard ? 15000 : 5000);
  } catch {
    if (controller !== pending) return;
    if (dashboard) blankFinancialView();
    pollAfter(5000);
  } finally {
    clearTimeout(timeout);
  }
}

if (view) {
  if (dashboard) armDeadline(Number(view.dataset.remaining), 0);
  window.addEventListener("pageshow", () => {
    leaving = false;
    checkConnection();
  });
  window.addEventListener("online", checkConnection);
  window.addEventListener("offline", () => {
    if (dashboard) blankFinancialView();
    pollAfter(5000);
  });
  document.addEventListener("visibilitychange", () => {
    if (document.visibilityState === "visible") checkConnection();
  });
  window.addEventListener("pagehide", () => {
    leaving = true;
    blankFinancialView();
    document.querySelector(".credentials")?.remove();
  });
}

"use strict";

const root = document.documentElement;
const preference = window.matchMedia("(prefers-color-scheme: dark)");
try {
  const saved = localStorage.getItem("mirror-theme");
  if (saved === "light" || saved === "dark") root.dataset.theme = saved;
} catch {
  // System preference still works when browser storage is unavailable.
}

document.addEventListener("DOMContentLoaded", () => {
  const button = document.querySelector("#theme");
  if (!button) return;
  function darkMode() {
    return root.dataset.theme ? root.dataset.theme === "dark" : preference.matches;
  }
  function labelTheme() {
    button.textContent = darkMode() ? "Light mode" : "Dark mode";
  }
  button.addEventListener("click", () => {
    root.dataset.theme = darkMode() ? "light" : "dark";
    try {
      localStorage.setItem("mirror-theme", root.dataset.theme);
    } catch {
      // Keep this page's selection even if it cannot be saved.
    }
    labelTheme();
  });
  preference.addEventListener("change", labelTheme);
  labelTheme();
  button.hidden = false;

  if (document.querySelector(".auth-card") && !document.querySelector("[data-monitor]")) {
    window.addEventListener("pagehide", () => document.querySelector(".auth-card")?.replaceChildren());
    window.addEventListener("pageshow", event => {
      if (event.persisted) window.location.replace("/auth/login");
    });
  }
});

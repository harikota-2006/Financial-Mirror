"use strict";

const themeRoot = document.documentElement;
const systemTheme = window.matchMedia("(prefers-color-scheme: dark)");
try {
  const saved = localStorage.getItem("mirror-theme");
  if (saved === "light" || saved === "dark") themeRoot.dataset.theme = saved;
} catch {
  // The system preference still works when browser storage is unavailable.
}

document.addEventListener("DOMContentLoaded", () => {
  const button = document.querySelector("#theme");
  const isDark = () => themeRoot.dataset.theme ? themeRoot.dataset.theme === "dark" : systemTheme.matches;
  const label = () => { button.textContent = isDark() ? "Light mode" : "Dark mode"; };
  button.addEventListener("click", () => {
    themeRoot.dataset.theme = isDark() ? "light" : "dark";
    try {
      localStorage.setItem("mirror-theme", themeRoot.dataset.theme);
    } catch {
      // The theme still applies to the current page.
    }
    label();
  });
  systemTheme.addEventListener("change", label);
  label();
  button.hidden = false;
});

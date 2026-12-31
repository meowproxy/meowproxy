// MeowProxy renderer logic. Works in Electron (via window.meowProxy)
// and as a plain browser UI prototype (falls back to local parsing).
"use strict";

const APP_VERSION = "27.0.1.2-alpha";
// pool-filter one-click import: public free node pool published by the
// pool-filter project. No private subscription links are baked in.
const POOL_FILTER_URL = "https://cheneva283-ops.github.io/pool-filter/nodes.txt";
const AUTO_UPDATE_INTERVAL_MS = 6 * 60 * 60 * 1000;
const LS = {
  lang: "meowproxy.lang",
  autoUpdate: "meowproxy.autoUpdate",
  subUrl: "meowproxy.subUrl",
  nodes: "meowproxy.nodes",
  selectedId: "meowproxy.selectedId",
  lastUpdate: "meowproxy.lastSubUpdate",
};

const state = {
  nodes: [],
  selectedId: null,
  mode: "rule",
  connected: false,
  isDemo: true,
  lang: localStorage.getItem(LS.lang) || "zh",
  autoUpdate: localStorage.getItem(LS.autoUpdate) !== "0",
  subUrl: localStorage.getItem(LS.subUrl) || "",
  lastUpdate: Number(localStorage.getItem(LS.lastUpdate) || 0),
  statusMsg: "",
};
if (!window.MeowI18n.strings[state.lang]) state.lang = "zh";

const $ = (id) => document.getElementById(id);
const bridge = window.meowProxy || null;

function t(key, vars) {
  let s = (window.MeowI18n.strings[state.lang] || {})[key]
    || window.MeowI18n.strings.zh[key] || key;
  for (const [k, v] of Object.entries(vars || {})) {
    s = s.split(`{${k}}`).join(String(v));
  }
  return s;
}

function demoNodes() {
  return [
    { id: "demo-1", name: t("demoTokyo"), protocol: "vmess", server: "example.com", port: 443, latencyMs: 38 },
    { id: "demo-2", name: t("demoSingapore"), protocol: "vless · reality", server: "example.com", port: 443, latencyMs: 72 },
    { id: "demo-3", name: t("demoLA"), protocol: "hysteria2", server: "example.com", port: 443, latencyMs: 141 },
  ];
}

function latencyClass(ms) {
  if (ms == null) return "";
  return ms < 150 ? "good" : ms > 400 ? "bad" : "";
}

function cleanError(e) {
  const raw = String((e && e.message) || e || "");
  if (raw.startsWith("MPERR:")) return t(raw.slice(6).split(":")[0]);
  // Never surface subscription URLs in status text.
  return raw.replace(/https?:\/\/\S+/gi, "[url]");
}

function applyI18n() {
  document.documentElement.lang =
    { zh: "zh-CN", en: "en", ja: "ja", ko: "ko", ru: "ru" }[state.lang];
  document.querySelectorAll("[data-i18n]").forEach((el) => {
    el.textContent = t(el.dataset.i18n);
  });
  document.querySelectorAll("[data-i18n-placeholder]").forEach((el) => {
    el.placeholder = t(el.dataset.i18nPlaceholder);
  });
  $("alphaBadge").textContent = t("alphaBadge", { version: APP_VERSION });
  $("aboutVersion").textContent = t("aboutVersion", { version: APP_VERSION });
  $("powerBtn").setAttribute("aria-label", t("powerAria"));
  if (state.isDemo) {
    const selectedIdx = Math.max(0,
      state.nodes.findIndex((n) => n.id === state.selectedId));
    state.nodes = demoNodes();
    state.selectedId = state.nodes[selectedIdx].id;
  }
  render();
}

function renderSubStatus() {
  const el = $("subStatus");
  if (state.statusMsg) { el.textContent = state.statusMsg; return; }
  if (!state.subUrl) { el.textContent = t("subNone"); return; }
  const when = state.lastUpdate
    ? new Date(state.lastUpdate).toLocaleString() : t("never");
  el.textContent = t("lastUpdate", { time: when });
}

function render() {
  const grid = $("nodeGrid");
  grid.innerHTML = "";
  $("emptyHint").hidden = state.nodes.length > 0;
  for (const node of state.nodes) {
    const card = document.createElement("button");
    card.className = "node-card" + (node.id === state.selectedId ? " selected" : "");
    card.innerHTML = `
      <div class="node-top">
        <span class="proto"></span>
        <span class="latency ${latencyClass(node.latencyMs)}">${
          node.latencyMs == null ? t("notTested") : node.latencyMs + " ms"
        }</span>
      </div>
      <div class="node-name"></div>
      <div class="node-server"></div><div class="node-check"></div>`;
    card.querySelector(".proto").textContent = node.protocol;
    card.querySelector(".node-name").textContent = node.name;
    card.querySelector(".node-server").textContent = `${node.server}:${node.port}`;
    card.querySelector(".node-check").textContent = t("selected");
    card.addEventListener("click", async () => {
      const changed = state.selectedId !== node.id;
      state.selectedId = node.id;
      persistNodes();
      render();
      // Node switch while connected: restart the core with the new
      // selection (SSTP endpoints only exist for the selected node,
      // so switching to/from SSTP needs a core restart).
      if (changed && state.connected && bridge) {
        await bridge.stopCore();
        const res = await bridge.startCore({
          nodes: state.nodes, mode: state.mode,
          selectedName: node.name, selectedId: node.id, tun: false,
        });
        state.connected = Boolean(res && res.ok);
        if (!state.connected) {
          alert(t("connectFail", { error: cleanError((res && res.error) || "") }));
        }
        render();
      }
    });
    grid.appendChild(card);
  }
  const selected = state.nodes.find((n) => n.id === state.selectedId);
  $("heroTitle").textContent = state.connected
    ? t("heroConnected", { name: selected ? selected.name : "" })
    : t("disconnected");
  $("heroSub").textContent = state.connected ? t("heroSubOn") : t("heroSubOff");
  $("powerBtn").classList.toggle("on", state.connected);
  $("statusDot").classList.toggle("on", state.connected);
  $("statusText").textContent = state.connected ? t("connected") : t("disconnected");
  $("powerLabel").textContent = state.connected ? t("powerOff") : t("powerOn");
  $("nodeCount").textContent = state.nodes.length
    ? t("nodeCount", { count: state.nodes.length }) : "";
  renderSubStatus();
}

function persistNodes() {
  if (state.isDemo) return;
  try {
    localStorage.setItem(LS.nodes, JSON.stringify(state.nodes));
    localStorage.setItem(LS.selectedId, state.selectedId || "");
  } catch { /* storage full/blocked: nodes stay in memory */ }
}

function restoreNodes() {
  try {
    const nodes = JSON.parse(localStorage.getItem(LS.nodes) || "[]");
    if (Array.isArray(nodes) && nodes.length) {
      state.nodes = nodes;
      state.isDemo = false;
      const savedId = localStorage.getItem(LS.selectedId);
      state.selectedId = nodes.some((n) => n.id === savedId)
        ? savedId : nodes[0].id;
      return true;
    }
  } catch { /* corrupted cache: fall back to demo */ }
  return false;
}

async function importFromUrl(url) {
  if (bridge) return bridge.fetchSubscription(url);
  return window.ProxySubscription.fetchSubscription(url);
}

async function importFromText(text) {
  if (bridge) return bridge.parseSubscription(text);
  return window.ProxySubscription.parseSubscription(text);
}

function applyImport(result, sourceUrl) {
  if (!result.nodes || !result.nodes.length) throw new Error(t("noNodes"));
  const prevSelected = state.nodes.find((n) => n.id === state.selectedId);
  state.nodes = result.nodes;
  state.isDemo = false;
  const keep = prevSelected
    && result.nodes.find((n) => n.name === prevSelected.name);
  state.selectedId = keep ? keep.id : result.nodes[0].id;
  if (sourceUrl) {
    state.subUrl = sourceUrl;
    state.lastUpdate = Date.now();
    localStorage.setItem(LS.subUrl, sourceUrl);
    localStorage.setItem(LS.lastUpdate, String(state.lastUpdate));
  }
  persistNodes();
  render();
}

// ---- subscription auto-update (every 6h, toggleable, default on) ----
let autoUpdating = false;
async function autoUpdateSubscription(force) {
  if (autoUpdating || !state.subUrl) return;
  if (!force && (!state.autoUpdate
      || Date.now() - state.lastUpdate < AUTO_UPDATE_INTERVAL_MS)) return;
  autoUpdating = true;
  try {
    const result = await importFromUrl(state.subUrl);
    applyImport(result, state.subUrl);
    state.statusMsg = t("autoUpdated", { count: state.nodes.length });
  } catch (e) {
    // Keep existing nodes untouched on failure.
    state.statusMsg = t("autoUpdateFail", { error: cleanError(e) });
  } finally {
    autoUpdating = false;
    renderSubStatus();
  }
}
setInterval(() => { autoUpdateSubscription(false); }, 60 * 1000);

// ---- import modal ----
$("importBtn").addEventListener("click", () => {
  $("subUrl").value = state.subUrl || "";
  $("importModal").hidden = false;
});
$("importCancel").addEventListener("click", () => { $("importModal").hidden = true; });

$("importConfirm").addEventListener("click", async () => {
  const msg = $("importMsg");
  msg.textContent = t("importing");
  try {
    const url = $("subUrl").value.trim();
    const text = $("subText").value.trim();
    const result = url ? await importFromUrl(url) : await importFromText(text);
    applyImport(result, url || null);
    state.statusMsg = "";
    msg.textContent = "";
    $("importModal").hidden = true;
    renderSubStatus();
  } catch (e) {
    msg.textContent = t("importFail", { error: cleanError(e) });
  }
});

// pool-filter one-click import (sing-box 1.15+ connects the pool's
// SSTP nodes as sstp-client endpoints).
if ($("poolBtn")) $("poolBtn").addEventListener("click", async () => {
  const msg = $("importMsg");
  msg.textContent = t("importing");
  try {
    applyImport(await importFromUrl(POOL_FILTER_URL), POOL_FILTER_URL);
    state.statusMsg = "";
    msg.textContent = "";
    $("importModal").hidden = true;
    renderSubStatus();
  } catch (e) {
    msg.textContent = t("importFail", { error: cleanError(e) });
  }
});

$("modeSwitch").addEventListener("click", (e) => {
  const btn = e.target.closest("button[data-mode]");
  if (!btn) return;
  state.mode = btn.dataset.mode;
  for (const b of $("modeSwitch").children) b.classList.toggle("active", b === btn);
});

$("testBtn").addEventListener("click", async () => {
  if (!state.nodes.length) return;
  if (bridge) {
    const results = await bridge.testNodes(state.nodes);
    for (const node of state.nodes) node.latencyMs = results[node.id] ?? null;
  } else {
    for (const node of state.nodes) {
      node.latencyMs = Math.round(40 + Math.random() * 220);
    }
  }
  render();
});

let powerBusy = false;
$("powerBtn").addEventListener("click", async () => {
  if (powerBusy) return;
  const selected = state.nodes.find((n) => n.id === state.selectedId);
  if (!bridge) {
    state.connected = !state.connected;
    render();
    return;
  }
  powerBusy = true;
  $("powerLabel").textContent = state.connected ? t("disconnecting") : t("connecting");
  try {
    if (!state.connected) {
      const res = await bridge.startCore({
        nodes: state.nodes, mode: state.mode,
        selectedName: selected && selected.name,
        selectedId: selected && selected.id, tun: false,
      });
      if (!res.ok) {
        alert(t("connectFail", { error: cleanError(res.error || "") }));
        return;
      }
      state.connected = true;
    } else {
      const res = await bridge.stopCore();
      if (res && !res.ok) {
        alert(t("disconnectFail", { error: cleanError(res.error || "") }));
        return;
      }
      state.connected = false;
    }
  } catch (e) {
    alert(cleanError(e));
  } finally {
    powerBusy = false;
    render();
  }
});

// ---- settings: language / auto-update / launch at login ----
const langSelect = $("langSelect");
for (const [code, label] of window.MeowI18n.languages) {
  const opt = document.createElement("option");
  opt.value = code;
  opt.textContent = label;
  langSelect.appendChild(opt);
}
langSelect.value = state.lang;
langSelect.addEventListener("change", () => {
  state.lang = langSelect.value;
  localStorage.setItem(LS.lang, state.lang);
  state.statusMsg = "";
  if (bridge && bridge.setLanguage) bridge.setLanguage(state.lang).catch(() => {});
  applyI18n();
});

const autoToggle = $("autoUpdateToggle");
autoToggle.checked = state.autoUpdate;
autoToggle.addEventListener("change", () => {
  state.autoUpdate = autoToggle.checked;
  localStorage.setItem(LS.autoUpdate, state.autoUpdate ? "1" : "0");
  if (state.autoUpdate) autoUpdateSubscription(false);
});

const launchToggle = $("launchToggle");
if (bridge && bridge.getLaunchAtLogin) {
  bridge.getLaunchAtLogin()
    .then((res) => {
      launchToggle.checked = Boolean(res && res.enabled);
      launchToggle.disabled = !(res && res.supported);
      if (res && !res.supported) state.statusMsg = t("launchUnsupported");
      renderSubStatus();
    })
    .catch(() => { launchToggle.disabled = true; });
  launchToggle.addEventListener("change", async () => {
    try {
      const res = await bridge.setLaunchAtLogin(launchToggle.checked);
      launchToggle.checked = Boolean(res && res.enabled);
      if (res && !res.supported) state.statusMsg = t("launchUnsupported");
    } catch (e) {
      launchToggle.checked = !launchToggle.checked;
      state.statusMsg = cleanError(e);
    }
    renderSubStatus();
  });
} else {
  launchToggle.disabled = true;
}

// ---- about ----
$("aboutClose").addEventListener("click", () => { $("aboutModal").hidden = true; });
$("aboutModal").addEventListener("click", (e) => {
  if (e.target === $("aboutModal")) $("aboutModal").hidden = true;
});

// Keep the UI in sync with the main process.
if (bridge && bridge.onCoreStatus) {
  bridge.onCoreStatus((status) => {
    state.connected = Boolean(status && status.running);
    render();
  });
  if (bridge.getCoreStatus) {
    bridge.getCoreStatus()
      .then((status) => {
        state.connected = Boolean(status && status.running);
        render();
      })
      .catch(() => {});
  }
}
if (bridge && bridge.onAutoImport) {
  bridge.onAutoImport((result) => {
    try { applyImport(result, null); } catch { /* main reports failure */ }
  });
}
if (bridge && bridge.setLanguage) bridge.setLanguage(state.lang).catch(() => {});

if (!restoreNodes()) {
  state.nodes = demoNodes();
  state.selectedId = state.nodes[0].id;
}
applyI18n();
// Refresh on launch when the saved subscription is older than 6h.
autoUpdateSubscription(false);

document.querySelectorAll(".nav-item").forEach((item) => {
  item.addEventListener("click", () => {
    document.querySelectorAll(".nav-item").forEach((i) => i.classList.toggle("active", i === item));
    if (item.dataset.page === "subscriptions") {
      $("subUrl").value = state.subUrl || "";
      $("importModal").hidden = false;
    }
    if (item.dataset.page === "about") $("aboutModal").hidden = false;
    if (item.dataset.page === "settings") {
      $("settingsCard").scrollIntoView({ behavior: "smooth", block: "center" });
    }
    if (item.dataset.page === "nodes") {
      $("nodeGrid").scrollIntoView({ behavior: "smooth" });
    }
  });
});

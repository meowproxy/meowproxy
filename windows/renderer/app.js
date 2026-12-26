// MeowProxy renderer logic. Works in Electron (via window.meowProxy)
// and as a plain browser UI prototype (falls back to local parsing).
"use strict";

// pool-filter one-click import entry. Fill in the public pool URL when
// packaging a release; intentionally left configurable, no private
// subscription links are baked into the source.
const POOL_FILTER_URL = "";

const state = {
  nodes: [],
  selectedId: null,
  mode: "rule",
  connected: false,
};

const $ = (id) => document.getElementById(id);
const bridge = window.meowProxy || null;

function demoNodes() {
  // Placeholder cards so the prototype UI is visible before import.
  return [
    { id: "demo-1", name: "东京 · 01", protocol: "vmess", server: "example.com", port: 443, latencyMs: 38 },
    { id: "demo-2", name: "新加坡 · 02", protocol: "vless · reality", server: "example.com", port: 443, latencyMs: 72 },
    { id: "demo-3", name: "洛杉矶 · 03", protocol: "hysteria2", server: "example.com", port: 443, latencyMs: 141 },
  ];
}

function latencyClass(ms) {
  if (ms == null) return "";
  return ms < 150 ? "good" : ms > 400 ? "bad" : "";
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
          node.latencyMs == null ? "未测速" : node.latencyMs + " ms"
        }</span>
      </div>
      <div class="node-name"></div>
      <div class="node-server"></div><div class="node-check">♡ 已选中</div>`;
    card.querySelector(".proto").textContent = node.protocol;
    card.querySelector(".node-name").textContent = node.name;
    card.querySelector(".node-server").textContent = `${node.server}:${node.port}`;
    card.addEventListener("click", () => {
      state.selectedId = node.id;
      render();
    });
    grid.appendChild(card);
  }
  const selected = state.nodes.find((n) => n.id === state.selectedId);
  $("heroTitle").textContent = state.connected
    ? `已连接 · ${selected ? selected.name : ""}` : "未连接";
  $("heroSub").textContent = state.connected
    ? "通知守护开启，推送直连，切换节点不断连"
    : "选择一个节点，点开关开始";
  $("powerBtn").classList.toggle("on", state.connected);
  $("statusDot").classList.toggle("on", state.connected);
  $("statusText").textContent = state.connected ? "已连接" : "未连接";
  $("powerLabel").textContent = state.connected ? "点击断开" : "点击连接";
  $("nodeCount").textContent = state.nodes.length ? state.nodes.length + " 个节点" : "";
}

async function importFromUrl(url) {
  if (bridge) return bridge.fetchSubscription(url);
  return window.ProxySubscription.fetchSubscription(url);
}

async function importFromText(text) {
  if (bridge) return bridge.parseSubscription(text);
  return window.ProxySubscription.parseSubscription(text);
}

function applyImport(result) {
  if (!result.nodes.length) throw new Error("没有解析到可用节点");
  state.nodes = result.nodes;
  state.selectedId = result.nodes[0].id;
  render();
}

$("importBtn").addEventListener("click", () => { $("importModal").hidden = false; });
$("importCancel").addEventListener("click", () => { $("importModal").hidden = true; });

$("importConfirm").addEventListener("click", async () => {
  const msg = $("importMsg");
  msg.textContent = "";
  try {
    const url = $("subUrl").value.trim();
    const text = $("subText").value.trim();
    const result = url ? await importFromUrl(url) : await importFromText(text);
    applyImport(result);
    $("importModal").hidden = true;
  } catch (e) {
    msg.textContent = e.message;
  }
});

$("poolBtn").addEventListener("click", async () => {
  const msg = $("importMsg");
  if (!POOL_FILTER_URL) {
    msg.textContent = "pool-filter 入口待配置发布地址（见 README）";
    return;
  }
  try {
    applyImport(await importFromUrl(POOL_FILTER_URL));
    $("importModal").hidden = true;
  } catch (e) {
    msg.textContent = e.message;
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
    // Browser prototype: simulated latency for UI preview only.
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
    // Browser UI prototype only: no core to start.
    state.connected = !state.connected;
    render();
    return;
  }
  powerBusy = true;
  $("powerLabel").textContent = state.connected ? "断开中…" : "连接中…";
  try {
    if (!state.connected) {
      const res = await bridge.startCore({
        nodes: state.nodes, mode: state.mode,
        selectedName: selected && selected.name,
        selectedId: selected && selected.id, tun: false,
      });
      // Only flip to "connected" once the core is really listening;
      // on failure stay disconnected and surface the error.
      if (!res.ok) { alert(res.error || "连接失败"); return; }
      state.connected = true;
    } else {
      const res = await bridge.stopCore();
      if (res && !res.ok) { alert(res.error || "断开失败"); return; }
      state.connected = false;
    }
  } catch (e) {
    alert(e.message || String(e));
  } finally {
    powerBusy = false;
    render();
  }
});

// Keep the UI in sync with the main process (tray disconnect, core
// crash, CI auto-connect all change state outside this page).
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
    try { applyImport(result); } catch { /* main reports the failure */ }
  });
}

state.nodes = demoNodes();
state.selectedId = state.nodes[0].id;
render();

document.querySelectorAll(".nav-item").forEach((item) => {
  item.addEventListener("click", () => {
    document.querySelectorAll(".nav-item").forEach((i) => i.classList.toggle("active", i === item));
    if (item.dataset.page === "subscriptions") $("importModal").hidden = false;
  });
});

// MeowProxy Windows shell (Electron).
// Responsibilities: window, IPC, sing-box core process lifecycle,
// system-proxy toggling placeholder. UI lives in renderer/.
const { app, BrowserWindow, ipcMain } = require("electron");
const path = require("path");
const fs = require("fs");
const { spawn } = require("child_process");
const subscription = require("../core/subscription.js");
const { buildConfig } = require("../core/singbox-config.js");
const { testNodes } = require("../core/latency.js");

let coreProcess = null;

function coreBinaryPath() {
  const exe = process.platform === "win32" ? "sing-box.exe" : "sing-box";
  const packaged = path.join(process.resourcesPath || "", "sing-box", exe);
  if (fs.existsSync(packaged)) return packaged;
  return path.join(__dirname, "resources", "sing-box", exe);
}

function createWindow() {
  const win = new BrowserWindow({
    width: 1080,
    height: 720,
    minWidth: 880,
    minHeight: 600,
    backgroundColor: "#0e1116",
    title: "MeowProxy",
    webPreferences: {
      preload: path.join(__dirname, "preload.js"),
      contextIsolation: true,
      nodeIntegration: false,
    },
  });
  win.removeMenu();
  win.loadFile(path.join(__dirname, "renderer", "index.html"));
}

ipcMain.handle("subscription:fetch", async (_e, url) => {
  const result = await subscription.fetchSubscription(url);
  return { nodes: result.nodes, errors: result.errors };
});

ipcMain.handle("subscription:parse", async (_e, text) => {
  return subscription.parseSubscription(text);
});

ipcMain.handle("nodes:test", async (_e, nodes) => {
  const results = await testNodes(nodes);
  return Object.fromEntries(results);
});

ipcMain.handle("core:start", async (_e, { nodes, mode, selectedName, tun }) => {
  if (coreProcess) return { ok: true, alreadyRunning: true };
  const config = buildConfig(nodes, { mode, selectedName, tun });
  const configPath = path.join(app.getPath("userData"), "sing-box.json");
  fs.writeFileSync(configPath, JSON.stringify(config, null, 2));
  const bin = coreBinaryPath();
  if (!fs.existsSync(bin)) {
    return { ok: false, error: "sing-box core binary not bundled yet (see README)" };
  }
  coreProcess = spawn(bin, ["run", "-c", configPath], { windowsHide: true });
  coreProcess.on("exit", () => { coreProcess = null; });
  // TODO: set Windows system proxy to 127.0.0.1:2080 when tun is off.
  return { ok: true };
});

ipcMain.handle("core:stop", async () => {
  if (coreProcess) { coreProcess.kill(); coreProcess = null; }
  // TODO: restore Windows system proxy.
  return { ok: true };
});

app.whenReady().then(createWindow);
app.on("window-all-closed", () => {
  if (coreProcess) coreProcess.kill();
  if (process.platform !== "darwin") app.quit();
});

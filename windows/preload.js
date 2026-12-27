const { contextBridge, ipcRenderer } = require("electron");

contextBridge.exposeInMainWorld("meowProxy", {
  fetchSubscription: (url) => ipcRenderer.invoke("subscription:fetch", url),
  parseSubscription: (text) => ipcRenderer.invoke("subscription:parse", text),
  testNodes: (nodes) => ipcRenderer.invoke("nodes:test", nodes),
  startCore: (opts) => ipcRenderer.invoke("core:start", opts),
  stopCore: () => ipcRenderer.invoke("core:stop"),
  getCoreStatus: () => ipcRenderer.invoke("core:status"),
  getCoreLogs: () => ipcRenderer.invoke("core:logs"),
  getLaunchAtLogin: () => ipcRenderer.invoke("settings:get-launch-at-login"),
  setLaunchAtLogin: (enabled) =>
    ipcRenderer.invoke("settings:set-launch-at-login", Boolean(enabled)),
  setLanguage: (lang) => ipcRenderer.invoke("settings:set-language", lang),
  // Push events from the main process. Each returns an unsubscribe fn.
  onCoreStatus: (cb) => {
    const listener = (_e, status) => cb(status);
    ipcRenderer.on("core:status-changed", listener);
    return () => ipcRenderer.removeListener("core:status-changed", listener);
  },
  // CI / automation hook: main fetched a subscription (URL stays in the
  // main process) and hands the parsed nodes to the renderer to display.
  onAutoImport: (cb) => {
    const listener = (_e, result) => cb(result);
    ipcRenderer.on("subscription:auto-import", listener);
    return () => ipcRenderer.removeListener("subscription:auto-import", listener);
  },
});

const { contextBridge, ipcRenderer } = require("electron");

contextBridge.exposeInMainWorld("meowProxy", {
  fetchSubscription: (url) => ipcRenderer.invoke("subscription:fetch", url),
  parseSubscription: (text) => ipcRenderer.invoke("subscription:parse", text),
  testNodes: (nodes) => ipcRenderer.invoke("nodes:test", nodes),
  startCore: (opts) => ipcRenderer.invoke("core:start", opts),
  stopCore: () => ipcRenderer.invoke("core:stop"),
});

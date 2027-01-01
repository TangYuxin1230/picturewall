const { contextBridge, ipcRenderer, webUtils } = require('electron');

contextBridge.exposeInMainWorld('pw', {
  info: () => ipcRenderer.invoke('app:info'),
  discover: () => ipcRenderer.invoke('connect:discover'),
  bridgeState: () => ipcRenderer.invoke('connect:bridgeState'),
  probeGameDir: (gameDir) => ipcRenderer.invoke('connection:probeGameDir', gameDir),
  chooseGameDir: () => ipcRenderer.invoke('dialog:chooseGameDir'),
  request: (options) => ipcRenderer.invoke('api:request', options),
  loadSettings: () => ipcRenderer.invoke('settings:load'),
  saveSettings: (settings) => ipcRenderer.invoke('settings:save', settings),
  setMediaRoot: (gameDir) => ipcRenderer.invoke('media:setRoot', gameDir),
  listMedia: (gameDir) => ipcRenderer.invoke('media:list', gameDir),
  importMedia: (gameDir) => ipcRenderer.invoke('media:importDialog', gameDir),
  importPaths: (gameDir, paths) => ipcRenderer.invoke('media:importPaths', { gameDir, paths }),
  deleteMedia: (gameDir, name) => ipcRenderer.invoke('media:delete', { gameDir, name }),
  revealMedia: (gameDir) => ipcRenderer.invoke('media:reveal', gameDir),
  openExternal: (url) => ipcRenderer.invoke('shell:openExternal', url),
  copyText: (text) => ipcRenderer.invoke('clipboard:write', text),
  getPathForFile: (file) => webUtils.getPathForFile(file),
  onRefreshShortcut: (callback) => {
    const listener = () => callback();
    ipcRenderer.on('app:refresh-shortcut', listener);
    return () => ipcRenderer.removeListener('app:refresh-shortcut', listener);
  }
});

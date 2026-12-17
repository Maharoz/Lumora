const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('api', {
  pickFolder: () => ipcRenderer.invoke('pick-folder'),
  openCourse: root => ipcRenderer.invoke('open-course', root),
  getLibrary: () => ipcRenderer.invoke('get-library'),
  removeCourse: root => ipcRenderer.invoke('remove-course', root),
  saveState: (root, state) => ipcRenderer.invoke('save-state', root, state),
  readSubtitle: file => ipcRenderer.invoke('read-subtitle', file),
  openPath: p => ipcRenderer.invoke('open-path', p),
  getState: root => ipcRenderer.invoke('get-state', root),
  syncInfo: () => ipcRenderer.invoke('sync-info'),
  onSyncUpdated: cb => ipcRenderer.on('sync-updated', (_e, roots) => cb(roots)),
});

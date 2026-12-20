/**
 * @file preload.js (Electron)
 * @description The preload script that bridges the gap between the Electron main process and the renderer process.
 *
 * This script runs in a privileged context before the web page is loaded. it uses the
 * {@code contextBridge} to safely expose specific Electron APIs to the frontend without
 * enabling full {@code nodeIntegration}. This ensures a secure communication channel
 * for native OS features and application-specific data.
 *
 * Key Responsibilities:
 * - **Security Handshake:** Extracts the unique security token passed from the main
 *   process and exposes it to the frontend for API authentication.
 * - **Native Dialogs:** Provides a wrapper for the system folder selection dialog.
 * - **File Paths:** Gives the page the path of a dropped or chosen file.
 * - **Window Controls:** Exposes methods for the custom title bar to minimize,
 *   maximize, and close the application window.
 * - **External Links:** Allows opening URLs in the user's default browser via IPC.
 * - **UI Zoom:** Exposes the renderer's Chromium zoom factor for Ctrl+Scroll
 *   app-scale zooming (webFrame runs directly in the preload context, no IPC needed).
 */
const {contextBridge, ipcRenderer, webFrame, webUtils} = require('electron');

// Retrieve the token from the main process via synchronous IPC so it is never
// exposed in process argv (which is visible to all local users via `ps`).
const handshakeToken = ipcRenderer.sendSync('get-handshake-token-sync');

contextBridge.exposeInMainWorld('electronAPI', {
    selectFolder: () => ipcRenderer.invoke('dialog:openDirectory'),
    openExternal: (url) => ipcRenderer.send('open-external-link', url),
    getHandshakeToken: () => handshakeToken,
    getPathForFile: (file) => webUtils.getPathForFile(file),
    minimizeWindow: () => ipcRenderer.send('window-minimize'),
    maximizeWindow: () => ipcRenderer.send('window-maximize'),
    closeWindow: () => ipcRenderer.send('window-close')
});

contextBridge.exposeInMainWorld('windowAPI', {
    minimize: () => ipcRenderer.send('window-minimize'),
    maximize: () => ipcRenderer.send('window-maximize'),
    close: () => ipcRenderer.send('window-close'),
    getZoomFactor: () => webFrame.getZoomFactor(),
    setZoomFactor: (factor) => webFrame.setZoomFactor(factor)
});


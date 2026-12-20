/**
 * @file main.js
 * @description The main entry point for the Electron application, responsible for lifecycle management and backend orchestration.
 *
 * This script manages the creation of the main browser window and the lifecycle of the Spring Boot
 * backend process. It handles the secure handshake between Electron and the backend, provides
 * IPC handlers for system-level operations (like folder selection), and ensures a clean
 * shutdown of all processes when the application is closed.
 */
const {app, BrowserWindow, ipcMain, dialog, shell} = require('electron');
const path = require('node:path');
const {spawn} = require('node:child_process');
const http = require('node:http');
const fs = require('node:fs');
const {isWebLink, isAppUrl} = require('./links');
const {macDataRoot} = require('./data-dir');
const {removeStaleFile, stopProcess, jvmArgs, pinJarTimestamps} = require('./backend-process');

// AppImages self-mount to a read-only, ephemeral FUSE mountpoint (e.g.
// /tmp/.mount_XXXXXX/) at runtime, so app.getPath('exe') points inside that
// mount rather than at the real file on disk. APPIMAGE is set by the AppImage
// runtime to the actual .AppImage path, so it is checked before falling back to
// app.getPath('exe'), which on Windows (unzipped folder) is the right place.
// On macOS the exe is inside the app bundle; see data-dir.js.
function resolveAppDataDir() {
    if (process.env.APPIMAGE) {
        return path.dirname(process.env.APPIMAGE);
    }
    if (process.platform === 'darwin' && app.isPackaged) {
        return macDataRoot({exePath: app.getPath('exe'), userData: app.getPath('userData')});
    }
    return path.dirname(app.getPath('exe'));
}

process.on('uncaughtException', (error) => {
    const errorLogPath = path.join(resolveAppDataDir(), 'startup_error.log');
    const message = `[Uncaught Exception]: ${error.name}: ${error.message}\n${error.stack}\n`;
    try {
        fs.appendFileSync(errorLogPath, message);
    } catch (e) {
        console.error(message);
    }
    dialog.showErrorBox("Critical Startup Error", `An unexpected error occurred:\n${error.message}\n\nCheck 'startup_error.log' for details.`);
    app.quit();
});

let mainWindow;
let splashWindow;
let backendProcess;
let backendPort = null;
let handshakeToken = null;
let logStream = null;
let stopping = false;
let databaseTooNew = false;

const JAR_NAME = 'backend.jar';
const SHUTDOWN_TIMEOUT_MS = 5000;

function getBackendPaths() {
    let javaExe, jarPath, workingDir, appDataDir;

    if (app.isPackaged) {
        javaExe = path.join(process.resourcesPath, 'runtime', 'bin', process.platform === 'win32' ? 'java.exe' : 'java');
        jarPath = path.join(process.resourcesPath, 'runtime', 'app', JAR_NAME);
        workingDir = path.join(process.resourcesPath, 'runtime', 'app');
        appDataDir = resolveAppDataDir();
    } else {
        javaExe = 'java';
        jarPath = path.join(__dirname, '../backend/target', JAR_NAME);
        workingDir = path.join(__dirname, '../backend');
        appDataDir = workingDir;
    }

    const dataDir = path.join(appDataDir, 'data');
    if (!fs.existsSync(dataDir)) {
        fs.mkdirSync(dataDir, {recursive: true});
    }

    const portFile = path.join(dataDir, 'port.txt');
    const logFile = path.join(dataDir, 'backend.log');
    
    return {javaExe, jarPath, workingDir, portFile, appDataDir, logFile};
}

function createSplashWindow() {
    splashWindow = new BrowserWindow({
        width: 400,
        height: 300,
        transparent: true,
        frame: false,
        alwaysOnTop: true,
        webPreferences: {
            nodeIntegration: false,
            contextIsolation: true
        }
    });

    splashWindow.loadFile(path.join(__dirname, 'splash.html'));
    splashWindow.center();
    splashWindow.webContents.on('did-finish-load', () => {
        splashWindow.webContents.executeJavaScript(
            `document.getElementById('version').textContent = ${JSON.stringify('v' + app.getVersion())};`
        );
    });
}

function createWindow() {
    if (!backendPort) return;

    mainWindow = new BrowserWindow({
        width: 1600,
        height: 900,
        title: "Latent Library",
        icon: path.join(__dirname, '../frontend/src/assets/icon.png'),
        frame: false,
        webPreferences: {
            nodeIntegration: false,
            contextIsolation: true,
            preload: path.join(__dirname, 'preload.js')
        },
        autoHideMenuBar: true,
        show: false
    });

    // Provide the token to the preload via synchronous IPC rather than process
    // argv so it is never visible in OS-level process listings (e.g. `ps aux`).
    ipcMain.on('get-handshake-token-sync', (event) => {
        event.returnValue = handshakeToken;
    });

    mainWindow.webContents.setWindowOpenHandler(({ url }) => {
        openExternalLink(url);
        return { action: 'deny' };
    });

    mainWindow.webContents.on('will-navigate', (event, url) => {
        if (!isAppUrl(url, backendPort)) event.preventDefault();
    });

    mainWindow.maximize();

    mainWindow.once('ready-to-show', () => {
        if (splashWindow) {
            splashWindow.close();
            splashWindow = null;
        }
        mainWindow.show();
    });

    mainWindow.loadURL(`http://127.0.0.1:${backendPort}`);

    mainWindow.on('closed', function () {
        mainWindow = null;
    });
}

function openExternalLink(url) {
    if (isWebLink(url)) shell.openExternal(url);
}

function startBackend() {
    try {
        const {javaExe, jarPath, workingDir, portFile, appDataDir, logFile} = getBackendPaths();

        try {
            logStream = fs.createWriteStream(logFile, {flags: 'w'});
        } catch (e) {
            dialog.showErrorBox("Log Error", `Failed to create log file at ${logFile}:\n${e.message}`);
            return;
        }

        const log = (msg) => {
            console.log(msg);
            if (logStream) logStream.write(msg + '\n');
        };

        // An old port file would send the window to a port that is no longer ours.
        try {
            removeStaleFile(portFile);
        } catch (e) {
            log(`CRITICAL ERROR: Cannot delete ${portFile}: ${e.message}`);
            if (splashWindow) splashWindow.close();
            dialog.showErrorBox("Startup Error", `Cannot delete the old port file:\n${portFile}\n\n${e.message}`);
            app.quit();
            return;
        }

        log(`Starting backend with: ${javaExe} -jar ${jarPath}`);
        log(`App Data Dir: ${appDataDir}`);

        if (app.isPackaged && !fs.existsSync(javaExe)) {
            log(`CRITICAL ERROR: Java executable not found at ${javaExe}`);
            if (splashWindow) splashWindow.close();
            dialog.showErrorBox("Startup Error", `Java runtime not found.\nExpected at: ${javaExe}`);
            return;
        }

        if (app.isPackaged) pinJarTimestamps(jarPath);

        backendProcess = spawn(javaExe, [
            ...jvmArgs(jarPath, workingDir),
            `--app.data.dir=${appDataDir}`
        ], {
            cwd: workingDir,
            detached: process.platform !== 'win32'
        });

        backendProcess.stdout.on('data', (data) => {
            const msg = data.toString();
            process.stdout.write(`[Backend]: ${msg}`);
            // Printed by DatabaseConfig when it refuses the database.
            if (msg.includes('DATABASE_TOO_NEW')) databaseTooNew = true;
            if (logStream) logStream.write(`[Backend]: ${msg}`);
        });

        backendProcess.stderr.on('data', (data) => {
            const msg = data.toString();
            console.error(`[Backend Error]: ${msg}`);
            if (logStream) logStream.write(`[Backend Error]: ${msg}`);
        });

        backendProcess.on('error', (err) => {
            log(`Failed to start backend process: ${err.message}`);
            dialog.showErrorBox("Backend Error", `Failed to start backend process:\n${err.message}`);
        });

        backendProcess.on('close', (code) => {
            log(`Backend process exited with code ${code}`);
            if (code !== 0 && !mainWindow && !stopping) {
                 if (splashWindow) splashWindow.close();
                 if (databaseTooNew) {
                     dialog.showErrorBox("Newer Library", "This library was last opened by a newer version of Latent Library.\n\nUpdate the app to open it. Nothing was changed.");
                     app.quit();
                     return;
                 }
                 dialog.showErrorBox("Startup Error", `Backend exited unexpectedly with code ${code}.\nCheck ${logFile} for details.`);
            }
        });

        const pollInterval = setInterval(() => {
            if (fs.existsSync(portFile)) {
                try {
                    const content = fs.readFileSync(portFile, 'utf8').trim();
                    const parts = content.split(':');
                    if (parts.length === 2) {
                        backendPort = Number.parseInt(parts[0]);
                        handshakeToken = parts[1];
                        log(`Backend detected on port: ${backendPort}`);
                        clearInterval(pollInterval);
                        createWindow();
                    }
                } catch (e) {
                    console.error("Error reading port file:", e);
                }
            }
        }, 200);

        setTimeout(() => {
            if (!backendPort) {
                log("Backend failed to start within 30s");
                clearInterval(pollInterval);
                if (splashWindow) splashWindow.close();
                dialog.showErrorBox("Timeout", "Backend failed to start within 30 seconds.\nCheck logs for details.");
            }
        }, 30000);
    } catch (e) {
        dialog.showErrorBox("Critical Error", `Failed to initialize backend:\n${e.message}`);
        if (splashWindow) splashWindow.close();
    }
}

app.on('ready', () => {
    createSplashWindow();

    // The dialog no longer remembers its folder by itself.
    let lastPickedFolder;
    ipcMain.handle('dialog:openDirectory', async () => {
        const {canceled, filePaths} = await dialog.showOpenDialog(mainWindow, {
            properties: ['openDirectory'],
            defaultPath: lastPickedFolder
        });
        if (canceled) return null;
        lastPickedFolder = filePaths[0];
        return lastPickedFolder;
    });

    ipcMain.on('open-external-link', (event, url) => openExternalLink(url));

    ipcMain.on('window-minimize', () => mainWindow?.minimize());
    ipcMain.on('window-maximize', () => {
        if (mainWindow?.isMaximized()) mainWindow.unmaximize();
        else mainWindow?.maximize();
    });
    ipcMain.on('window-close', () => mainWindow?.close());

    startBackend();
});

app.on('window-all-closed', () => {
    if (process.platform !== 'darwin') app.quit();
});

app.on('will-quit', (event) => {
    if (!backendProcess) {
        if (logStream) logStream.end();
        return;
    }

    // Quit only once the backend is gone, so it never outlives the app.
    event.preventDefault();
    if (stopping) return;
    stopping = true;

    stopProcess(backendProcess, {
        requestShutdown,
        kill: killBackendProcess,
        timeoutMs: SHUTDOWN_TIMEOUT_MS
    }).then(() => {
        backendProcess = null;
        app.quit();
    });
});

function requestShutdown() {
    return new Promise((resolve, reject) => {
        if (!backendPort) {
            reject(new Error('The backend is not listening yet'));
            return;
        }
        const req = http.request({
            hostname: '127.0.0.1', // Use 127.0.0.1 for shutdown request too
            port: backendPort,
            path: '/api/system/shutdown',
            method: 'POST',
            headers: {
                'Authorization': `Bearer ${handshakeToken}`
            }
        }, (res) => {
            res.resume();
            if (res.statusCode === 200) resolve();
            else reject(new Error(`Shutdown refused with status ${res.statusCode}`));
        });
        req.on('error', reject);
        req.end();
    });
}

function killBackendProcess() {
    if (!backendProcess) return;
    if (process.platform === 'win32') {
        try {
            const {execSync} = require('node:child_process');
            execSync(`taskkill /pid ${backendProcess.pid} /f /t`);
        } catch (e) {
            console.error("Failed to kill backend process on Windows:", e);
        }
    } else {
        try {
            process.kill(-backendProcess.pid, 'SIGKILL');
        } catch (e) {
            backendProcess.kill('SIGKILL');
        }
    }
}

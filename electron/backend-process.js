/**
 * @file backend-process.js
 * @description Start-up and shutdown helpers for the backend process.
 */
const fs = require('fs');

/** How long to wait for a killed process to report that it closed. */
const KILL_GRACE_MS = 2000;

/** Removes a file left by an earlier run. Throws if it is there and cannot be removed. */
function removeStaleFile(file) {
    fs.rmSync(file, {force: true});
}

/**
 * Asks a child process to shut down and resolves once it has closed.
 * It is killed if the request fails or it is still running after the timeout.
 */
function stopProcess(child, {requestShutdown, kill, timeoutMs}) {
    if (child.pid === undefined || child.exitCode !== null || child.signalCode !== null) {
        return Promise.resolve();
    }
    return new Promise((resolve) => {
        let graceTimer = null;
        let killed = false;
        const forceStop = () => {
            if (killed) return;
            killed = true;
            clearTimeout(timer);
            graceTimer = setTimeout(resolve, KILL_GRACE_MS);
            kill();
        };
        const timer = setTimeout(forceStop, timeoutMs);
        child.once('close', () => {
            killed = true;
            clearTimeout(timer);
            clearTimeout(graceTimer);
            resolve();
        });
        requestShutdown().catch(forceStop);
    });
}

module.exports = {removeStaleFile, stopProcess};

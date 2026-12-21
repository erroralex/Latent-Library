/**
 * @file backend-process.js
 * @description Start-up and shutdown helpers for the backend process.
 */
const fs = require('node:fs');
const path = require('node:path');

/** How long to wait for a killed process to report that it closed. */
const KILL_GRACE_MS = 2000;

const MAX_HEAP = '-Xmx2g';

/** The class data archive that scripts/build-runtime.js puts beside the jar. */
const ARCHIVE_NAME = 'app.jsa';

/**
 * The modification time of every jar in a packaged app. Java ignores the class data archive
 * if a jar's time differs from the one it had when the archive was made. Even seconds,
 * because a zip file stores no finer time.
 */
const JAR_TIMESTAMP = new Date('2000-01-01T00:00:00Z');

/**
 * The arguments that start the backend jar from workingDir. Without an archive it starts as
 * usual. The paths are relative because the archive records the jar path it was made with,
 * and Java rejects it on any computer where that path is missing.
 */
function jvmArgs(jarPath, workingDir) {
    const archive = path.join(path.dirname(jarPath), ARCHIVE_NAME);
    const relative = (file) => path.relative(workingDir, file);
    const sharing = fs.existsSync(archive) ? [`-XX:SharedArchiveFile=${relative(archive)}`] : [];
    return [MAX_HEAP, ...sharing, '-jar', relative(jarPath)];
}

/**
 * Sets the jar and its libraries to JAR_TIMESTAMP. Unzipping can shift file times by the time
 * zone. A file that cannot be changed only costs start-up time, so it is left as it is.
 */
function pinJarTimestamps(jarPath) {
    const libDir = path.join(path.dirname(jarPath), 'lib');
    const libraries = fs.existsSync(libDir) ? fs.readdirSync(libDir).map((name) => path.join(libDir, name)) : [];
    for (const file of [jarPath, ...libraries]) {
        try {
            if (fs.statSync(file).mtimeMs !== JAR_TIMESTAMP.getTime()) {
                fs.utimesSync(file, JAR_TIMESTAMP, JAR_TIMESTAMP);
            }
        } catch (e) {
            console.warn(`Cannot set the time of ${file}: ${e.message}`);
        }
    }
}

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

module.exports = {removeStaleFile, stopProcess, jvmArgs, pinJarTimestamps, JAR_TIMESTAMP};

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const {EventEmitter} = require('events');
const {removeStaleFile, stopProcess, jvmArgs, pinJarTimestamps, JAR_TIMESTAMP} = require('./backend-process');

function tempDir(t) {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'latent-'));
    t.after(() => fs.rmSync(dir, {recursive: true, force: true}));
    return dir;
}

function fakeChild() {
    return Object.assign(new EventEmitter(), {pid: 1, exitCode: null, signalCode: null});
}

test('a stale file is removed, and a missing one is fine', (t) => {
    const file = path.join(tempDir(t), 'port.txt');
    fs.writeFileSync(file, '1:token');
    removeStaleFile(file);
    assert.ok(!fs.existsSync(file));
    removeStaleFile(file);
});

test('a stale file that cannot be removed throws', (t) => {
    const directory = path.join(tempDir(t), 'port.txt');
    fs.mkdirSync(directory);
    assert.throws(() => removeStaleFile(directory));
});

test('stopping waits for the process to close', async () => {
    const child = fakeChild();
    let killed = false;
    let stopped = false;
    const done = stopProcess(child, {
        requestShutdown: async () => {},
        kill: () => killed = true,
        timeoutMs: 60000
    }).then(() => stopped = true);

    await new Promise(setImmediate);
    assert.strictEqual(stopped, false);
    child.emit('close', 0);
    await done;
    assert.strictEqual(killed, false);
});

test('a process that does not close in time is killed', async () => {
    const child = fakeChild();
    let kills = 0;
    await stopProcess(child, {
        requestShutdown: async () => {},
        kill: () => {
            kills++;
            child.emit('close', 1);
        },
        timeoutMs: 10
    });
    assert.strictEqual(kills, 1);
});

test('a failed shutdown request kills the process at once', async () => {
    const child = fakeChild();
    let killed = false;
    await stopProcess(child, {
        requestShutdown: async () => {
            throw new Error('no connection');
        },
        kill: () => {
            killed = true;
            child.emit('close', 1);
        },
        timeoutMs: 60000
    });
    assert.ok(killed);
});

test('a process that already exited needs no stopping', async () => {
    const child = Object.assign(fakeChild(), {exitCode: 1});
    await stopProcess(child, {
        requestShutdown: async () => assert.fail('nothing to shut down'),
        kill: () => assert.fail('nothing to kill'),
        timeoutMs: 60000
    });
});

function extractedApp(t) {
    const dir = tempDir(t);
    fs.mkdirSync(path.join(dir, 'lib'));
    const jars = [path.join(dir, 'backend.jar'), path.join(dir, 'lib', 'spring.jar')];
    jars.forEach((jar) => fs.writeFileSync(jar, ''));
    return {jar: jars[0], jars};
}

test('the backend starts with a 2 GB heap, without an archive if there is none', (t) => {
    const {jar} = extractedApp(t);
    assert.deepStrictEqual(jvmArgs(jar, path.dirname(jar)), ['-Xmx2g', '-jar', 'backend.jar']);
});

// Java records these names in the archive. Absolute ones would tie it to the build machine.
test('the class data archive beside the jar is used, with paths from the working folder', (t) => {
    const {jar} = extractedApp(t);
    const archive = path.join(path.dirname(jar), 'app.jsa');
    fs.writeFileSync(archive, '');
    assert.deepStrictEqual(jvmArgs(jar, path.dirname(jar)),
        ['-Xmx2g', '-XX:SharedArchiveFile=app.jsa', '-jar', 'backend.jar']);
});

test('jar timestamps changed by unzipping are put back', (t) => {
    const {jar, jars} = extractedApp(t);
    pinJarTimestamps(jar);
    jars.forEach((file) => assert.strictEqual(fs.statSync(file).mtimeMs, JAR_TIMESTAMP.getTime()));
});

test('a jar without a lib folder or a missing jar is left alone', (t) => {
    const dir = tempDir(t);
    assert.doesNotThrow(() => pinJarTimestamps(path.join(dir, 'backend.jar')));
    assert.deepStrictEqual(fs.readdirSync(dir), []);
});

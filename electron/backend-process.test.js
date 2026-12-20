const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const {EventEmitter} = require('events');
const {removeStaleFile, stopProcess} = require('./backend-process');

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
    await stopProcess(child, {
        requestShutdown: async () => {},
        kill: () => child.emit('close', 1),
        timeoutMs: 10
    });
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

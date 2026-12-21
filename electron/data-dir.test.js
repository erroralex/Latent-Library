const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const {macDataRoot} = require('./data-dir');

/** An installed app and a user folder, both empty. */
function mac(t) {
    const root = fs.mkdtempSync(path.join(os.tmpdir(), 'latent-mac-'));
    t.after(() => fs.rmSync(root, {recursive: true, force: true}));
    const apps = path.join(root, 'Applications');
    const bundle = path.join(apps, 'Latent Library.app');
    const userData = path.join(root, 'support');
    fs.mkdirSync(path.join(bundle, 'Contents', 'MacOS'), {recursive: true});
    return {apps, bundle, userData, exePath: path.join(bundle, 'Contents', 'MacOS', 'Latent Library')};
}

function addLibrary(root) {
    fs.mkdirSync(path.join(root, 'data'), {recursive: true});
    fs.writeFileSync(path.join(root, 'data', 'library.db'), '');
}

test('data goes beside the app bundle, so replacing the app keeps it', (t) => {
    const {apps, exePath, userData} = mac(t);
    assert.strictEqual(macDataRoot({exePath, userData}), apps);
});

test('data goes to the user folder if the app folder cannot be written', (t) => {
    const {exePath, userData} = mac(t);
    assert.strictEqual(macDataRoot({exePath, userData, canWrite: () => false}), userData);
});

test('a library in the user folder stays in use once the app folder is writable', (t) => {
    const {exePath, userData} = mac(t);
    addLibrary(userData);
    assert.strictEqual(macDataRoot({exePath, userData}), userData);
});

test('a library beside the app wins over one in the user folder', (t) => {
    const {apps, exePath, userData} = mac(t);
    addLibrary(userData);
    addLibrary(apps);
    assert.strictEqual(macDataRoot({exePath, userData}), apps);
});

test('a library left inside the app is moved out', (t) => {
    const {apps, bundle, exePath, userData} = mac(t);
    const inside = path.join(bundle, 'Contents', 'MacOS');
    addLibrary(inside);
    assert.strictEqual(macDataRoot({exePath, userData}), apps);
    assert.ok(fs.existsSync(path.join(apps, 'data', 'library.db')));
    assert.ok(!fs.existsSync(path.join(inside, 'data')));
});

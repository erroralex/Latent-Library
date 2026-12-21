/**
 * @file data-dir.js
 * @description Where a packaged macOS app keeps its data folder. The executable is inside the
 * app bundle, which an update replaces as a whole, so the data cannot live next to it.
 */
const fs = require('node:fs');
const path = require('node:path');

function hasLibrary(root) {
    return fs.existsSync(path.join(root, 'data', 'library.db'));
}

function isWritable(dir) {
    try {
        fs.accessSync(dir, fs.constants.W_OK);
        return true;
    } catch {
        return false;
    }
}

/**
 * The folder that holds data/: the one with the app bundle in it, or userData if that cannot be
 * written (a standard user in /Applications, or an app macOS runs from a read-only copy). A
 * library already in either place stays in use. One found inside the bundle is moved out.
 */
function macDataRoot({exePath, userData, canWrite = isWritable}) {
    const inside = path.dirname(exePath);
    const beside = path.resolve(inside, '..', '..', '..');

    let root;
    if (hasLibrary(beside)) root = beside;
    else if (hasLibrary(userData)) root = userData;
    else root = canWrite(beside) ? beside : userData;

    if (hasLibrary(inside) && !hasLibrary(root)) {
        try {
            fs.mkdirSync(root, {recursive: true});
            fs.renameSync(path.join(inside, 'data'), path.join(root, 'data'));
        } catch (e) {
            console.warn(`Cannot move the data folder out of the app: ${e.message}`);
            return inside;
        }
    }
    return root;
}

module.exports = {macDataRoot};

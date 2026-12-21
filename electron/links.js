/**
 * @file links.js
 * @description Decides which addresses may leave the app or be shown inside its window.
 */
const EXTERNAL_PROTOCOLS = new Set(['http:', 'https:', 'mailto:']);

function parse(url) {
    try {
        return new URL(url);
    } catch (e) {
        return null;
    }
}

/** Web and mail links only: any other kind could start a program. */
function isWebLink(url) {
    return EXTERNAL_PROTOCOLS.has(parse(url)?.protocol);
}

/** True for pages served by the local backend. */
function isAppUrl(url, backendPort) {
    return parse(url)?.origin === `http://127.0.0.1:${backendPort}`;
}

module.exports = {isWebLink, isAppUrl};

const test = require('node:test');
const assert = require('node:assert');
const {isWebLink, isAppUrl} = require('./links');

test('only web and mail links leave the app', () => {
    for (const [url, expected] of [
        ['https://example.com/a', true],
        ['http://example.com', true],
        ['mailto:a@example.com', true],
        ['file:///C:/Windows/System32/calc.exe', false],
        ['ms-settings:display', false],
        ['javascript:alert(1)', false],
        ['not a url', false],
        [undefined, false]
    ]) {
        assert.strictEqual(isWebLink(url), expected, String(url));
    }
});

test('the window only navigates within the backend', () => {
    for (const [url, expected] of [
        ['http://127.0.0.1:8099/', true],
        ['http://127.0.0.1:8099/?collection=x', true],
        ['http://127.0.0.1:8100/', false],
        ['https://127.0.0.1:8099/', false],
        ['http://127.0.0.1:8099@example.com/', false],
        ['http://127.0.0.1.example.com:8099/', false],
        ['file:///etc/passwd', false],
        ['not a url', false]
    ]) {
        assert.strictEqual(isAppUrl(url, 8099), expected, url);
    }
});

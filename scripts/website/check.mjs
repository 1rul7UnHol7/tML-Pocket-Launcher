import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { runInNewContext } from 'node:vm';

const output = resolve(process.argv[2] ?? 'build/site');
const read = file => readFile(resolve(output, file), 'utf8');
const english = await read('index.html');
assert.equal(await read('en.html'), english);
for (const [file, locale, other] of [['index.html', 'en', 'zh-CN'], ['zh-CN.html', 'zh-CN', 'en']]) {
    const html = await read(file);
    assert.ok(html.includes('<html lang="' + locale + '"'));
    assert.ok(html.includes('class="language-link" href="./' + other + '.html"'));
    assert.doesNotMatch(html, /\{\{\w+}}/);
    assert.ok(Array.isArray(JSON.parse(await read('news-' + locale + '.json'))));
}

const graph = await read('architecture.html');
const data = JSON.parse(graph.match(/id="architecture-data">([\s\S]+?)<\/script>/)[1]);
const { en, zh } = data.UI_STRINGS;
assert.deepEqual(Object.keys(en).sort(), Object.keys(zh).sort());
for (const [, key] of graph.matchAll(/data-i18n(?:-placeholder)?="([^"]+)"/g)) {
    assert.ok(en[key] && zh[key], 'Missing graph translation for ' + key);
}
for (const name of ['architecture.js', 'architecture.css']) assert.ok((await read(name)).length);

// Exercise the page's preference handling with a Chinese browser locale and no network.
const source = (await read('language.js')).split('// Appearance switcher')[0];
function redirect(preference, pathname = '/') {
    let destination;
    const link = { href: 'https://example.test/zh-CN.html', addEventListener() {} };
    const location = { pathname, search: '?build=1', hash: '#news', replace(url) { destination = url.href; } };
    runInNewContext(source, {
        URL, location, document: { querySelector: () => link }, window: { addEventListener() {} },
        navigator: { languages: ['zh-CN'] }, localStorage: { getItem: () => preference },
    });
    return destination;
}
assert.equal(redirect(null), undefined);
assert.equal(redirect('en'), undefined);
assert.equal(redirect('zh-CN'), 'https://example.test/zh-CN.html?build=1#news');
assert.equal(redirect('zh-CN', '/en.html'), undefined);
console.log('Verified both homepage languages, explicit preferences, news and architecture translations.');

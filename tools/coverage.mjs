#!/usr/bin/env node
// Measures what the site's own script executes in a real browser.
//
//     node tools/coverage.mjs
//
// Serves site/ over http (the page fetches its onnx models and its wasm
// runtime, which file:// refuses), loads it in headless Chrome, walks the tabs,
// starts the sensor lab, loads a generated photo and runs the detector on it,
// then prints the ranges V8 executed. Exits non-zero when a check fails, so a
// run that breaks the page is red.
//
// Needs Node 22 or newer (the CDP client is the global WebSocket) and a
// Chrome/Chromium binary (CHROME_PATH overrides the search).

import { mkdtempSync, writeFileSync } from 'node:fs';
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { dirname, extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { deflateSync } from 'node:zlib';

const require = createRequire(import.meta.url);
const { collect } = require('./v8-coverage.cjs');

const SITE = join(dirname(fileURLToPath(import.meta.url)), '..', 'site');
const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.onnx': 'application/octet-stream',
  '.wasm': 'application/wasm',
  '.txt': 'text/plain; charset=utf-8',
};

// A photo the detector can be pointed at, generated here so the harness needs
// no fixture in the repository: a plain grey field, which is the honest "no
// objects in this frame" case.
function writePhoto(path) {
  const width = 96;
  const height = 96;
  const raw = Buffer.alloc((width * 3 + 1) * height);
  for (let y = 0; y < height; y += 1) {
    raw[y * (width * 3 + 1)] = 0;
    for (let x = 0; x < width; x += 1) {
      const at = y * (width * 3 + 1) + 1 + x * 3;
      raw[at] = 118;
      raw[at + 1] = 118;
      raw[at + 2] = 118;
    }
  }
  const table = [];
  for (let n = 0; n < 256; n += 1) {
    let c = n;
    for (let k = 0; k < 8; k += 1) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    table[n] = c >>> 0;
  }
  const crc = (buffer) => {
    let c = 0xffffffff;
    for (const byte of buffer) c = table[(c ^ byte) & 0xff] ^ (c >>> 8);
    return (c ^ 0xffffffff) >>> 0;
  };
  const chunk = (type, data) => {
    const length = Buffer.alloc(4);
    length.writeUInt32BE(data.length);
    const body = Buffer.concat([Buffer.from(type, 'ascii'), data]);
    const sum = Buffer.alloc(4);
    sum.writeUInt32BE(crc(body));
    return Buffer.concat([length, body, sum]);
  };
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header[8] = 8;
  header[9] = 2;
  writeFileSync(
    path,
    Buffer.concat([
      Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
      chunk('IHDR', header),
      chunk('IDAT', deflateSync(raw)),
      chunk('IEND', Buffer.alloc(0)),
    ])
  );
}

const server = createServer(async (request, response) => {
  const path = normalize(decodeURIComponent(new URL(request.url, 'http://x').pathname));
  const file = join(SITE, path === '/' ? 'index.html' : path);
  try {
    const body = await readFile(file);
    response.writeHead(200, { 'content-type': TYPES[extname(file)] || 'application/octet-stream' });
    response.end(body);
  } catch {
    response.writeHead(404);
    response.end('not found');
  }
});
await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
const base = `http://127.0.0.1:${server.address().port}/`;
const photo = join(mkdtempSync(join(tmpdir(), 'onda-')), 'frame.png');
writePhoto(photo);

const checks = [];
function check(name, ok, detail) {
  checks.push({ name, ok, detail });
}

async function evaluate(cdp, sessionId, expression) {
  const result = await cdp.send(
    'Runtime.evaluate',
    { expression, returnByValue: true, awaitPromise: true },
    sessionId
  );
  if (result.exceptionDetails) {
    throw new Error(result.exceptionDetails.exception?.description || result.exceptionDetails.text);
  }
  return result.result.value;
}

async function setFile(cdp, sessionId, selector, path) {
  const { root } = await cdp.send('DOM.getDocument', { depth: -1 }, sessionId);
  const { nodeId } = await cdp.send('DOM.querySelector', { nodeId: root.nodeId, selector }, sessionId);
  if (!nodeId) throw new Error(`no element matched ${selector}`);
  await cdp.send('DOM.setFileInputFiles', { files: [path], nodeId }, sessionId);
}

async function waitFor(cdp, sessionId, sleep, expression, done, tries = 600) {
  let value = '';
  for (let i = 0; i < tries; i += 1) {
    value = await evaluate(cdp, sessionId, expression);
    if (done(value)) return value;
    await sleep(100);
  }
  return value;
}

let result;
try {
  result = await collect({
    url: base,
    settleMs: 300,
    setup: async ({ cdp, sessionId, sleep }) => {
      const tabs = await evaluate(
        cdp,
        sessionId,
        'JSON.stringify([document.querySelectorAll("#nav button").length, document.getElementById("sensors").className])'
      );
      check('five tabs and the sensor lab shown first', tabs === '[5,"card"]', tabs);

      await evaluate(cdp, sessionId, 'document.getElementById("sstart").click()');
      const sensors = await waitFor(
        cdp,
        sessionId,
        sleep,
        'JSON.stringify([document.getElementById("sst").textContent, document.getElementById("stb").rows.length])',
        (v) => JSON.parse(v)[0] === 'Listing what the browser exposes.'
      );
      const [sst, rows] = JSON.parse(sensors);
      check('the sensor lab lists every sensor it knows', sst === 'Listing what the browser exposes.' && rows === 8, sensors);

      await evaluate(cdp, sessionId, 'document.querySelector(\'#nav button[data-t="detect"]\').click()');
      const shown = await evaluate(
        cdp,
        sessionId,
        'JSON.stringify([document.getElementById("detect").className, document.getElementById("vision").className, document.getElementById("vst").textContent])'
      );
      check(
        'the detection tab shows its card and the shared stage',
        shown === '["card","card","Pick a photo or start the camera."]',
        shown
      );

      await setFile(cdp, sessionId, '#pf', photo);
      const loaded = await waitFor(
        cdp,
        sessionId,
        sleep,
        'JSON.stringify([document.getElementById("vst").textContent, document.getElementById("run").disabled])',
        (v) => JSON.parse(v)[1] === false
      );
      check('a picked photo loads and enables Run', loaded === '["Photo loaded. Press Run.",false]', loaded);

      await evaluate(cdp, sessionId, 'document.getElementById("run").click()');
      const ran = await waitFor(
        cdp,
        sessionId,
        sleep,
        'document.getElementById("vst").textContent',
        (v) => v !== 'Photo loaded. Press Run.' && !v.startsWith('Loading model') && !v.startsWith('Running'),
        900
      );
      check('the detector reports a count, not a guess', /^\d+ objects: /.test(ran), ran);
    },
  });
} finally {
  server.close();
}

for (const { name, ok, detail } of checks) {
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok ? '' : ' :: got ' + detail}`);
}

const totals = new Map();
for (const entry of result.scripts) {
  if (!entry.url) continue;
  let covered = 0;
  let total = 0;
  for (const fn of entry.functions) {
    for (const range of fn.ranges) {
      total += 1;
      if (range.count > 0) covered += 1;
    }
  }
  const previous = totals.get(entry.url) || { covered: 0, total: 0 };
  totals.set(entry.url, { covered: previous.covered + covered, total: previous.total + total });
}
const files = [...totals.entries()]
  .map(([url, counts]) => ({ url, ...counts }))
  .sort((a, b) => a.url.localeCompare(b.url));
const covered = files.reduce((n, f) => n + f.covered, 0);
const total = files.reduce((n, f) => n + f.total, 0);
console.log(`browser coverage (onda): ${files.length} scripts, ranges ${covered}/${total}`);
for (const f of files) console.log(`  ${new URL(f.url).pathname} ${f.covered}/${f.total}`);
for (const error of result.consoleErrors) console.error(`page error: ${error}`);

process.exit(checks.every((c) => c.ok) ? 0 : 1);

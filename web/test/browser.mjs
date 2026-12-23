import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import os from 'node:os';
import { gzipSync } from 'node:zlib';
import { build as viteBuild } from 'vite';
import { build } from 'esbuild';
import { chromium } from 'playwright';

const browser = await chromium.launch({ executablePath: process.env.BROWSER_PATH,
  args: ['--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1', '--no-proxy-server'] });
const errors = [];
const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
page.setDefaultTimeout(5000);
page.on('pageerror', error => errors.push(error.message));

try {
  const result = await build({
    entryPoints: ['test/race-fixture.jsx'],
    bundle: true,
    write: false,
    define: { 'process.env.NODE_ENV': '"production"', 'import.meta.env': '{}' },
  });
  await page.setContent('<div id="root"></div>');
  const styles = fs.readdirSync('dist/assets').find(file => file.endsWith('.css'));
  await page.addStyleTag({ path: 'dist/assets/' + styles });
  await page.addScriptTag({ content: result.outputFiles[0].text });
  const nav = page.locator('nav');
  await nav.waitFor();
  await page.evaluate(() => window.deliverPlan(null));
  await page.getByText('Plan no longer available').waitFor();
  await page.evaluate(() => window.openPlan('second'));
  await nav.waitFor();
  assert.deepEqual(errors, []);
  console.log('PASS delayed plan, removal and switching plans');
  await nav.getByText('Crew & Splits').click();
  const note = page.getByPlaceholder(/Quick crew note/);
  await note.fill('Meet at station');
  await page.evaluate(() => window.refreshCrew());
  await page.getByText('Cheer Crew (2)').waitFor();
  assert.equal(await note.inputValue(), 'Meet at station');
  await page.getByText('Discard edits').click();
  assert.equal(await note.inputValue(), '');
  console.log('PASS crew draft refresh and discard');
  assert.equal(await page.evaluate(() => window.fetches), 0);
  await nav.getByText('Course Map').click();
  await page.getByLabel('Zoom in').click();
  const reset = page.getByLabel('Reset map view');
  await reset.waitFor();
  await page.evaluate(() => {
    window.clears = [0, 0, 0];
    const clear = CanvasRenderingContext2D.prototype.clearRect;
    CanvasRenderingContext2D.prototype.clearRect = function (...args) {
      const index = [...document.querySelectorAll('canvas')].indexOf(this.canvas);
      if (index >= 0) window.clears[index]++;
      return clear.apply(this, args);
    };
  });
  await page.waitForFunction(() => window.clears[1] >= 3);
  assert(await reset.isVisible());
  assert.equal(await page.evaluate(() => window.clears[0]), 0);
  await nav.getByText('Itinerary').click();
  await page.waitForTimeout(200);
  const paused = await page.evaluate(() => window.clears);
  await page.waitForTimeout(1100);
  assert.deepEqual(await page.evaluate(() => window.clears), paused);
  await nav.getByText('Course Map').click();
  await reset.waitFor();
  await page.setViewportSize({ width: 1280, height: 800 });
  await reset.waitFor();
  console.log('PASS stable map across three live ticks, idle hidden map, desktop resize');
  await page.evaluate(() => window.openPlan('retry'));
  await page.getByText('Could not load this plan').waitFor();
  await page.getByRole('button', { name: 'Retry' }).click();
  const logSplit = page.getByRole('button', { name: 'Log Split', exact: true }).first();
  await logSplit.click();
  const dialog = page.getByRole('dialog');
  await dialog.waitFor();
  for (const key of ['Tab', 'Shift+Tab']) {
    for (let i = 0; i < 10; i++) {
      await page.keyboard.press(key);
      assert(await dialog.evaluate(el => el.contains(document.activeElement)));
    }
  }
  await page.keyboard.press('Escape');
  await dialog.waitFor({ state: 'detached' });
  assert(await logSplit.evaluate(el => el === document.activeElement));
  for (const [h, m, s, expected] of [[1, 23, 45, 5025], [7, 30, 0, 27000]]) {
    await logSplit.click();
    await dialog.getByLabel('Hours').fill(String(h));
    await dialog.getByLabel('Minutes').fill(String(m));
    await dialog.getByLabel('Seconds').fill(String(s));
    await dialog.getByText('Save Split').click();
    await dialog.waitFor({ state: 'detached' });
    assert.equal(await page.evaluate(() => window.lastSplit.elapsedSeconds), expected);
  }
  console.log('PASS retry, modal keyboard focus and precise split times');
  await verifyOfflineStartup(path.resolve('dist'));
  // Exercise the real App, service worker and storage, with a synthetic account and crew.
  const temporary = fs.mkdtempSync(path.join(os.tmpdir(), 'milepost-session-'));
  try {
    await viteBuild({
      logLevel: 'error',
      build: { outDir: temporary, emptyOutDir: false },
      plugins: [{
        name: 'synthetic-session',
        enforce: 'pre',
        resolveId(source, importer) {
          if (importer?.endsWith('/src/App.tsx') &&
            (source === 'firebase/auth' || source === './firebase/repository')) {
            return path.resolve('test/mock-session.js').replaceAll('\\', '/');
          }
        },
      }],
    });
    await verifyOfflineStartup(temporary, true);
  } finally {
    fs.rmSync(temporary, { recursive: true, force: true });
  }
} finally {
  await browser.close();
  assert.deepEqual(errors, []);
}

async function verifyOfflineStartup(dist, signedIn = false) {
  const server = http.createServer((req, res) => {
    const url = new URL(req.url, 'http://127.0.0.1').pathname;
    if (signedIn && url === '/test-splits' && req.method === 'POST') {
      res.writeHead(204);
      return res.end();
    }
    if (url === '/__/firebase/init.json') {
      res.setHeader('Content-Type', 'application/json');
      return res.end(JSON.stringify({ projectId: 'def-con-34-badge-ops', apiKey: 'demo-only', appId: 'demo' }));
    }
    const file = path.resolve(dist, '.' + (url === '/' ? '/index.html' : url));
    const type = { '.js': 'text/javascript', '.css': 'text/css', '.html': 'text/html',
      '.png': 'image/png', '.webmanifest': 'application/manifest+json' }[path.extname(file)];
    if (!file.startsWith(dist + path.sep) || !type || !fs.existsSync(file)) {
      res.writeHead(404);
      return res.end();
    }
    res.setHeader('Content-Type', type);
    res.end(fs.readFileSync(file));
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const app = await browser.newPage();
  app.setDefaultTimeout(10000);
  app.on('pageerror', error => errors.push(error.message));
  try {
    const url = 'http://127.0.0.1:' + server.address().port;
    if (signedIn) return await checkReconnect(app, url);
    await app.goto(url);
    const signIn = app.getByRole('button', { name: 'Sign in with Google' });
    await signIn.waitFor();
    const initialScripts = await app.evaluate(() => performance.getEntriesByType('resource')
      .map(entry => new URL(entry.name))
      .filter(url => url.origin === location.origin && url.pathname.startsWith('/assets/') && url.pathname.endsWith('.js'))
      .map(url => url.pathname.slice(1)));
    const initialBytes = [...new Set(initialScripts)].reduce((total, file) =>
      total + gzipSync(fs.readFileSync(path.join(dist, file))).length, 0);
    console.log('Initial application JavaScript (gzip bytes)', initialBytes);
    // The single-bundle version at 2f4f7a8 transferred 285,633 compressed bytes.
    assert(initialBytes > 0 && initialBytes < 285633);
    await app.waitForFunction(async () => (await navigator.serviceWorker.getRegistration())?.active?.state === 'activated');
    assert(await app.evaluate(() => !!localStorage.getItem('milepost_hosting_v1_def-con-34-badge-ops')));
    await app.waitForFunction(() => !!navigator.serviceWorker.controller);
    await app.context().setOffline(true);
    const offline = await app.reload();
    assert(offline.fromServiceWorker());
    await signIn.waitFor();
    assert.equal(await app.getByText('Milepost Setup Needed').count(), 0);
    const chunks = fs.readdirSync('dist/assets').filter(name => name.endsWith('.js'));
    assert(chunks.some(name => name.startsWith('RaceDayScreen-')));
    for (const chunk of chunks) {
      assert(await app.evaluate(async name => (await fetch('/assets/' + name)).ok, chunk));
    }
    console.log('PASS offline service worker reload and all deferred chunks');
    await app.evaluate(() => localStorage.setItem('milepost_hosting_v1_def-con-34-badge-ops',
      JSON.stringify({ apiKey: 'demo', projectId: 'another-project' })));
    await app.reload();
    await app.getByText('Milepost Setup Needed').waitFor();
    await app.evaluate(() => localStorage.removeItem('milepost_hosting_v1_def-con-34-badge-ops'));
    await app.reload();
    await app.getByText('Milepost Setup Needed').waitFor();
    await app.context().setOffline(false);
    await app.getByRole('button', { name: 'Retry' }).click();
    await signIn.waitFor();
    console.log('PASS missing offline configuration and online retry');
  } finally {
    await app.close();
    server.close();
  }
}

async function checkReconnect(app, url) {
  const session = await app.context().newCDPSession(app);
  await session.send('Network.enable');
  // Throttle requests without overriding navigator.onLine for the offline test.
  await session.send('Network.emulateNetworkConditionsByRule', {
    matchedNetworkConditions: [{
      urlPattern: '', latency: 75, downloadThroughput: 500000, uploadThroughput: 125000,
    }],
  });
  await app.setViewportSize({ width: 390, height: 844 });
  await app.goto(url);
  await app.getByText('Could not load your plans.').waitFor();
  assert.equal(await app.getByText('Create a cheer plan or join your crew').count(), 0);
  await app.getByText('Retry').click();
  const plan = app.getByText('Boston Marathon', { exact: true }).first();
  await plan.waitFor();
  const start = performance.now();
  await plan.click();
  const log = app.getByRole('button', { name: 'Log Split', exact: true }).first();
  await log.waitFor();
  console.log('First plan open under 75 ms latency and 4 Mbps, milliseconds', Math.round(performance.now() - start));
  await session.send('Network.emulateNetworkConditionsByRule', { matchedNetworkConditions: [] });
  // After a service-worker navigation Chromium can report an online navigator
  // while requests are still disconnected. Apply the device state to each document.
  const setDeviceOffline = offline => session.send('Network.overrideNetworkState', {
    offline, latency: 0, downloadThroughput: -1, uploadThroughput: -1,
  });
  async function reloadOffline() {
    const response = await app.reload();
    assert(response.fromServiceWorker());
    await setDeviceOffline(true);
    assert.equal(await app.evaluate(() => navigator.onLine), false);
    assert.equal(await app.evaluate(async () => {
      try {
        await fetch('/__/firebase/init.json', { cache: 'no-store' });
        return true;
      } catch {
        return false;
      }
    }), false, 'Hosting should be unreachable while offline');
  }
  await app.waitForFunction(() => !!navigator.serviceWorker.controller);
  await app.context().setOffline(true);
  await reloadOffline();
  await plan.click();
  await log.waitFor();
  await app.evaluate(() => {
    const save = Storage.prototype.setItem;
    window.recover = () => { Storage.prototype.setItem = save; };
    Storage.prototype.setItem = function (key, value) {
      if (key === 'milepost_pending_splits_v1') throw new DOMException('Full', 'QuotaExceededError');
      return save.call(this, key, value);
    };
  });
  await log.click();
  await app.getByText('Save Split').click();
  await app.getByText(/Device storage unavailable/).waitFor();
  assert.equal(await app.getByText(/saved on this device/i).count(), 0);
  assert.deepEqual(await app.evaluate(() => window.sent), []);
  await app.evaluate(() => window.recover());
  await app.getByText('Retry storage').click();
  await app.getByText(/1 split saved on this device/).waitFor();
  const id = await app.evaluate(() => JSON.parse(localStorage.milepost_pending_splits_v1)[0].id);
  await reloadOffline();
  await plan.click();
  await app.getByText(/1 split saved on this device/).waitFor();
  assert.deepEqual(await app.evaluate(() => window.sent), []);
  await app.context().setOffline(false);
  await setDeviceOffline(false);
  await app.waitForFunction(() => window.sent.length && localStorage.milepost_pending_splits_v1 === '[]');
  await app.evaluate(() => window.dispatchEvent(new Event('online')));
  assert.deepEqual(await app.evaluate(() => window.sent), [id]);
  await session.detach();
  console.log('PASS hub retry, offline plan, quota failure, recovery, reload and one confirmed split');
}

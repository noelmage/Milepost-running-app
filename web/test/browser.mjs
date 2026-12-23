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
  await page.getByRole('button', { name: 'Dry-Run', exact: true }).click();
  await page.getByRole('slider', { name: 'Rehearsal elapsed time' }).press('ArrowRight');
  assert.equal(await page.getByRole('button', { name: /Log Split|Just Passed|Start Gun|Finish Race|Reopen Race|Check In/ }).count(), 0);
  assert.equal(await page.evaluate(() => window.lastSplit), undefined);
  await page.getByRole('button', { name: 'Exit Dry-Run' }).click();
  console.log('PASS rehearsal is read-only and exits to live controls');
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
  for (const [h, m, s, expected] of [[0, 50, 0, 3000], [1, 23, 45, 5025], [7, 30, 0, 27000]]) {
    await logSplit.click();
    await dialog.getByLabel('Hours').fill(String(h));
    await dialog.getByLabel('Minutes').fill(String(m));
    await dialog.getByLabel('Seconds').fill(String(s));
    await dialog.getByText('Save Split').click();
    await dialog.waitFor({ state: 'detached' });
    assert.equal(await page.evaluate(() => window.lastSplit.elapsedSeconds), expected);
    if (expected === 3000) assert.equal(await page.evaluate(() => window.lastSplit.observedAtEpochMillis - window.start), 3000000);
  }
  console.log('PASS retry, modal keyboard focus and precise split times');
  await logSplit.click();
  await dialog.getByText('Use finish line').click();
  await dialog.getByText('Save Split').click();
  assert.equal(await page.evaluate(() => window.lastSplit.distanceKm), 42.195);
  await page.evaluate(() => window.finish([]));
  await page.getByText('Finish time unknown').first().waitFor();
  assert.equal(await page.getByText(/Est. Finish/).count(), 0);
  await page.evaluate(() => window.finish([{ ...window.lastSplit, id: 'partial', distanceKm: 10, elapsedSeconds: 3000 }]));
  await page.getByText(/Last sighting .*0:50:00/).first().waitFor();
  await page.getByText('Reopen Race', { exact: true }).first().click();
  await logSplit.waitFor();
  await page.evaluate(() => window.finish([{ ...window.lastSplit, id: 'result', elapsedSeconds: 12500 }]));
  await page.getByText(/Finish sighting .*3:28:20/).first().waitFor();
  console.log('PASS unknown finish, partial sighting, reopening and finish-line time');
  const card = page.getByRole('region', { name: 'Next viewing stop' });
  assert.equal(await card.count(), 0);
  await page.setViewportSize({ width: 360, height: 800 });
  await page.evaluate(() => window.cardScenario('LIVE'));
  await card.getByRole('heading', { name: 'Blue Bridge' }).waitFor();
  await card.getByText('Check travel time').waitFor();
  await card.getByText(/Alex checked in .*Bailey assigned .*1 skipping/).waitFor();
  assert.equal(await card.getByText(/Leave by/).count(), 0);
  assert.match(await card.getByRole('link', { name: 'Directions' }).getAttribute('href'), /travelmode=walking/);
  const origin = card.getByLabel('Starting point');
  await origin.selectOption('station');
  await card.getByText(/Likely late/).waitFor();
  await card.getByText(/Direct option .*Station/).waitFor();
  assert(await card.evaluate(el => el.scrollWidth <= el.clientWidth));
  await card.getByRole('button', { name: "I'm here" }).click();
  await card.getByText('Stay here').waitFor();
  await card.getByRole('button', { name: 'Skip for me' }).click();
  await card.getByRole('heading', { name: 'Station' }).waitFor();
  await page.evaluate(() => window.cardScenario('PLANNED'));
  await card.getByRole('heading', { name: 'Blue Bridge' }).waitFor();
  await origin.selectOption('station');
  await card.getByText('Plan your departure').waitFor();
  await page.getByRole('button', { name: 'Dry-Run', exact: true }).click();
  await card.getByText(/Simulated clock/).waitFor();
  assert.equal(await card.locator('button, a').count(), 0);
  await page.getByRole('button', { name: 'Exit Dry-Run' }).click();
  await page.evaluate(() => {
    window.cardScenario('LIVE');
    window.setSplits([{ id: 'seen', distanceKm: 12, elapsedSeconds: 3600, observedAtEpochMillis: Date.now(),
      recordedByUid: 'a', verifiedAuthorName: 'Alex', note: '', createdAtMillis: Date.now() }]);
  });
  await card.getByRole('heading', { name: 'Station' }).waitFor();
  await card.getByText(/Last confirmed .*just now/).waitFor();
  await page.evaluate(() => window.setStops([]));
  await page.getByText('No upcoming viewing stops on your route.').waitFor();
  console.log('PASS next stop, origin, fallback, coverage, personal skip, planned race, rehearsal and sighting');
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
  const receipts = [];
  const server = http.createServer((req, res) => {
    const url = new URL(req.url, 'http://127.0.0.1').pathname;
    if (signedIn && url === '/test-splits' && req.method === 'POST') {
      receipts.push(req.headers['x-split-id']);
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
  const context = await browser.newContext();
  const app = await context.newPage();
  app.setDefaultTimeout(10000);
  app.on('pageerror', error => errors.push(error.message));
  try {
    const url = 'http://127.0.0.1:' + server.address().port;
    if (signedIn) return await checkReconnect(app, url, receipts);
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
    await checkPublicPages(app, url);
  } finally {
    await context.close();
    server.close();
  }
}

async function checkPublicPages(app, url) {
  const demo = app.getByRole('link', { name: 'Try a sample race' });
  await app.setViewportSize({ width: 375, height: 812 });
  await demo.waitFor();
  assert(await app.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
  await demo.click();
  const card = app.getByRole('region', { name: 'Next viewing stop' });
  await card.getByText('Leave in 7 min').waitFor();
  await app.getByRole('checkbox', { name: /four minutes early/ }).check();
  await card.getByText(/Leave now/).waitFor();
  await app.getByRole('slider', { name: 'Sample clock' }).press('End');
  await card.getByText(/Likely late/).waitFor();
  await card.getByText('Skip for me').click();
  await card.getByRole('heading', { name: 'Old Port' }).waitFor();
  await app.getByText('Undo last skip').click();
  await card.getByRole('heading', { name: 'River Park' }).waitFor();
  await card.getByText("I'm here", { exact: true }).click();
  await card.getByText('Stay here').waitFor();
  await app.getByText('Reset demo').click();
  await card.getByText('Leave in 7 min').waitFor();
  assert.equal(await card.getByRole('link').count(), 0);
  assert(await app.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
  await app.context().setOffline(true);
  await app.reload();
  await card.getByText('Leave in 7 min').waitFor();
  await app.context().setOffline(false);
  const token = 'ab'.repeat(24);
  let requests = 0;
  await app.route('**/getPlanPreview', async route => {
    requests++;
    const request = route.request();
    assert.equal(request.method(), 'POST');
    assert.equal(request.headers().authorization, undefined);
    assert.deepEqual(request.postDataJSON(), { data: { token } });
    await route.fulfill({
      status: requests === 1 ? 200 : 404,
      headers: { 'access-control-allow-origin': '*' },
      json: { result: { raceName: 'Harbor Run', start: 1800000000000, created: 1800000000000,
        expires: 1800604800000, useMiles: false, stops: [{ name: 'North Pier', distanceKm: 10, eta: 1800003000000 }] } },
    });
  });
  await app.goto(url + '/#preview=' + token);
  await app.getByText('North Pier').waitFor();
  assert.equal(await app.getByRole('button').count(), 0);
  assert.equal(await app.getByText(/Sign in with Google|Join code|Log Split/).count(), 0);
  await app.reload();
  await app.getByText(/link has expired/).waitFor();
  assert.equal(await app.getByText('North Pier').count(), 0);
  await app.goto(url + '/#preview=ABC123');
  await app.getByText(/link has expired/).waitFor();
  assert.equal(requests, 2);
  await app.goto(url + '/?code=ABC123');
  await app.getByText('ABC123').waitFor();
  await app.getByRole('button', { name: 'Sign in with Google' }).waitFor();
  assert.equal(requests, 2);
  console.log('PASS public landing, local offline demo, guest snapshot, revoked link and private invite');
}

async function checkReconnect(app, url, receipts) {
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
  await app.getByRole('button', { name: 'Share itinerary' }).click();
  const share = app.getByRole('dialog');
  await share.getByText('Create preview link').click();
  const preview = share.getByLabel('Preview link', { exact: true });
  await preview.waitFor();
  assert.equal(await preview.inputValue(), url + '/#preview=' + 'ab'.repeat(24));
  await share.getByText('Revoke preview').click();
  await share.getByText('Preview access turned off.').waitFor();
  assert.equal(await preview.count(), 0);
  await app.keyboard.press('Escape');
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
  const other = await app.context().newPage();
  await other.goto(url);
  await other.getByText('Retry').click();
  await other.getByText('Boston Marathon', { exact: true }).first().click();
  const otherLog = other.getByRole('button', { name: 'Log Split', exact: true }).first();
  await otherLog.waitFor();
  await app.context().setOffline(true);
  await reloadOffline();
  await plan.click();
  await log.waitFor();
  await app.evaluate(() => {
    const save = IDBObjectStore.prototype.put;
    window.recover = () => { IDBObjectStore.prototype.put = save; };
    IDBObjectStore.prototype.put = function (...args) {
      if (this.name === 'splits') throw new DOMException('Full', 'QuotaExceededError');
      return save.apply(this, args);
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
  await otherLog.click();
  await other.getByLabel('Hours', { exact: true }).fill('0');
  await other.getByLabel('Minutes', { exact: true }).fill('30');
  await other.getByText('Save Split').click();
  await app.getByText(/2 splits saved on this device/).waitFor();
  assert.deepEqual(await other.evaluate(() => window.sent), []);
  await other.reload();
  await other.getByText('Boston Marathon', { exact: true }).first().click();
  await other.getByText(/2 splits saved on this device/).waitFor();
  await reloadOffline();
  await plan.click();
  await app.getByText(/2 splits saved on this device/).waitFor();
  assert.deepEqual(await app.evaluate(() => window.sent), []);
  const stored = await app.evaluate(() => {
    window.readQueue = async () => {
      const db = await new Promise(resolve => {
        const req = indexedDB.open('milepost-split-queue');
        req.onsuccess = () => resolve(req.result);
      });
      const req = db.transaction('splits').objectStore('splits').getAll();
      db.close();
      return new Promise(resolve => { req.onsuccess = () => resolve(req.result); });
    };
    return window.readQueue();
  });
  assert.deepEqual(receipts, []);
  assert.deepEqual(stored.map(s => s.state), ['WAITING', 'WAITING']);
  const ids = stored.map(s => s.id);
  assert.equal(new Set(ids).size, 2);
  await app.context().setOffline(false);
  await setDeviceOffline(false);
  await app.waitForFunction(async () => (await window.readQueue()).length === 0);
  await app.evaluate(() => window.dispatchEvent(new Event('online')));
  await app.evaluate(() => navigator.locks.request('milepost-sync-u', () => {}));
  assert.deepEqual(receipts.sort(), ids);
  assert.deepEqual([...(await app.evaluate(() => window.sent)), ...(await other.evaluate(() => window.sent))].sort(), ids);
  await other.close();
  await session.detach();
  console.log('PASS hub retry, offline plan, quota failure, recovery, two offline tabs, reload and two confirmed splits');
}

// Opens the calculator in headless Chrome, visits every tab and runs the built-in self-test.
// Fails the build if any check fails or any page error happens, so a broken version is never released.
import { chromium } from 'playwright';
import { pathToFileURL } from 'node:url';
import path from 'node:path';

const page_url = pathToFileURL(path.resolve('app/src/main/assets/index.html')).href;
const browser = await chromium.launch({ channel: 'chrome' });
const page = await browser.newPage({ viewport: { width: 412, height: 915 } });
const errors = [];
page.on('pageerror', e => errors.push(String(e)));
await page.route(/fonts\.(googleapis|gstatic)\.com/, r => r.abort());
await page.goto(page_url);
await page.waitForTimeout(800);
const tabs = await page.$$eval('#nav a', as => as.map(a => a.dataset.t));
for (const t of tabs) { await page.evaluate(h => { location.hash = h; }, t); await page.waitForTimeout(120); }
await page.evaluate(() => { location.hash = 'precision'; });
await page.click('#strun');
await page.waitForTimeout(2500);
const result = await page.innerText('#sto');
const failed = await page.$$eval('#stl li', ls => ls.filter(l => l.textContent.includes('Fail')).map(l => l.textContent));
await browser.close();
console.log(`Visited ${tabs.length} tabs. ${result.replace(/\s+/g, ' ')}`);
const m = /(\d+) of (\d+) passed/.exec(result);
if (errors.length || failed.length || !m || m[1] !== m[2]) {
  console.error('Self-test failed:', JSON.stringify({ errors, failed }, null, 2));
  process.exit(1);
}

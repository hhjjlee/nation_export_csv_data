const { chromium } = require('playwright');
(async () => {
  const [,, htmlPath, outPath, scale] = process.argv;
  const browser = await chromium.launch({ args: ['--allow-file-access-from-files'] });
  const page = await browser.newPage({ viewport: { width: 1200, height: 900 }, deviceScaleFactor: Number(scale || 2) });
  const errors = [];
  page.on('console', m => { if (m.type() === 'error' || m.type() === 'warning') errors.push(m.text()); });
  page.on('pageerror', e => errors.push(String(e)));
  await page.goto('file://' + htmlPath);
  await page.evaluate(() => document.fonts.ready);
  const faces = await page.evaluate(() => [...document.fonts].map(f => `${f.family} ${f.weight} → ${f.status}`));
  console.log('글꼴 로딩 상태:\n  ' + faces.join('\n  '));
  await page.evaluate(() => window.drawGuides && window.drawGuides());
  await page.screenshot({ path: outPath, fullPage: true });
  console.log('콘솔 오류:', errors.length ? errors : '없음');
  await browser.close();
})();

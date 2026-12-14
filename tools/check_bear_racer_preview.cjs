const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const fs = require('fs');
const path = require('path');

(async () => {
  const browser = await chromium.launch({
    executablePath: process.env.BROWSER_EXECUTABLE || undefined,
    headless: true,
    args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'],
  });
  const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } });
  const errors = [];
  const checks = [];
  page.on('pageerror', error => errors.push(String(error)));
  page.on('console', message => {
    if (message.type() === 'error') errors.push(message.text());
  });
  const out = path.resolve(__dirname, '../.checks/preview');
  try {
    await page.goto(process.env.PREVIEW_URL || 'http://127.0.0.1:8765', { waitUntil: 'networkidle' });
    await page.waitForFunction(() => window.previewState?.ready && document.querySelector('#status').hidden);
    for (let level = 0; level < 4; level++) {
      await page.evaluate(level => window.previewSelect(level), level);
      await page.waitForFunction(level => window.previewState?.level === level &&
        document.querySelector('#status').hidden, level);
      await page.screenshot({ path: path.join(out, `map-${level}.png`) });
      checks.push(await page.evaluate(() => ({ type: 'map', ...window.previewState })));
    }
    await page.evaluate(() => Promise.all([window.previewSelect(0), window.previewSelect(2),
      window.previewSelect(1), window.previewSelect(3)]));
    await page.waitForFunction(() => window.previewState?.level === 3 &&
      document.querySelector('#status').hidden);
    checks.push({ type: 'rapid-map-switch', pass: true });
    const start = await page.evaluate(() => window.previewState.x);
    await page.keyboard.down('ArrowRight');
    await page.waitForFunction(start => window.previewState.x > start + 0.15, start);
    await page.keyboard.up('ArrowRight');
    const end = await page.evaluate(() => window.previewState.x);
    checks.push({ type: 'right-input', start, end, pass: end > start });
    await page.evaluate(async () => { await window.previewSelect(2); window.previewSetDistance(100); });
    await page.waitForFunction(() => window.previewState?.level === 2 && window.previewState.distance === 100);
    await page.screenshot({ path: path.join(out, 'tunnel.png') });
    checks.push(await page.evaluate(() => ({ type: 'tunnel', ...window.previewState })));
    await page.setViewportSize({ width: 3840, height: 2160 });
    for (let level = 0; level < 4; level++) {
      await page.evaluate(level => window.previewSelect(level), level);
      await page.waitForFunction(level => window.previewState?.level === level &&
        window.previewState.width === 3840 && document.querySelector('#status').hidden, level);
      await page.screenshot({ path: path.join(out, `map-${level}-4k.png`) });
      const state = await page.evaluate(() => window.previewState);
      if (state.drawBuffer[0] !== 3840 || state.drawBuffer[1] !== 2160)
        throw Error('Expected native 4K draw buffer: ' + JSON.stringify(state));
      checks.push({ type: 'map-4k', ...state });
    }
    await page.evaluate(() => window.previewSelect(2));
    await page.evaluate(() => window.previewSetDistance(730));
    await page.waitForFunction(() => window.previewState?.width === 3840 && window.previewState.distance === 730);
    await page.screenshot({ path: path.join(out, 'bridge-4k.png') });
    checks.push(await page.evaluate(() => ({ type: 'bridge-4k', ...window.previewState })));
    checks.push({ type: 'mediump-program', pass: await page.evaluate(() => window.previewCompileMediump()) });
    await page.evaluate(() => window.previewShadows(false));
    await page.waitForFunction(() => !window.previewState.shadows);
    await page.screenshot({ path: path.join(out, 'shadows-off.png') });
    checks.push({ type: 'shadow-disabled', pass: true });
    await page.evaluate(() => window.previewShadows(true));
    await page.waitForFunction(() => window.previewState.shadows);
    const highpError = await page.evaluate(() => window.previewError || null);
    if (highpError) throw Error(highpError);
    const mediumpUrl = new URL(process.env.PREVIEW_URL || 'http://127.0.0.1:8765');
    mediumpUrl.searchParams.set('mediump', '1');
    await page.goto(mediumpUrl.href, { waitUntil: 'networkidle' });
    await page.waitForFunction(() => window.previewState?.ready && window.previewState.mediump);
    await page.screenshot({ path: path.join(out, 'mediump-4k.png') });
    const mediumpState = await page.evaluate(() => window.previewState);
    if (mediumpState.drawBuffer[0] !== 3840 || mediumpState.drawBuffer[1] !== 2160 ||
        mediumpState.shadowSize !== 0) throw Error('Unexpected mediump target: ' + JSON.stringify(mediumpState));
    checks.push({ type: 'mediump-render-4k', ...mediumpState });
    const glError = await page.evaluate(() => document.querySelector('canvas').getContext('webgl').getError());
    const previewError = await page.evaluate(() => window.previewError || null);
    if (glError || previewError || errors.length) throw Error(JSON.stringify({ glError, previewError, errors }));
    const result = { pass: true, checks, glError, errors,
      scope: 'Headless same-source WebGL scene check; not Android runtime or device performance.' };
    fs.writeFileSync(path.join(out, 'verification.json'), JSON.stringify(result, null, 2));
    console.log(JSON.stringify(result, null, 2));
  } finally {
    await browser.close();
  }
})().catch(error => { console.error(error); process.exitCode = 1; });

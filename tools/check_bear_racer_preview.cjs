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
  page.setDefaultTimeout(90000);
  const errors = [];
  const checks = [];
  page.on('pageerror', error => errors.push(String(error)));
  page.on('console', message => {
    if (message.type() === 'error') errors.push(message.text());
  });
  const out = path.resolve(__dirname, '../.checks/preview');

  async function assertCleanGl(step) {
    const stateErr = await page.evaluate(() => window.previewError || null);
    const glErr = await page.evaluate(() => window.previewCheckGl());
    if (stateErr || glErr || errors.length) {
      throw Error(`Step "${step}" failed: ${JSON.stringify({ stateErr, glErr, errors })}`);
    }
  }

  try {
    await page.goto(process.env.PREVIEW_URL || 'http://127.0.0.1:8765', { waitUntil: 'networkidle' });
    await page.waitForFunction(() => window.previewState?.ready && document.querySelector('#status').hidden);
    await assertCleanGl('initial-load');

    for (let level = 0; level < 4; level++) {
      await page.evaluate(level => window.previewSelect(level), level);
      await page.waitForFunction(level => window.previewState?.level === level &&
        document.querySelector('#status').hidden, level);
      await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))));
      await page.screenshot({ path: path.join(out, `map-${level}.png`) });
      await assertCleanGl(`map-${level}-1080p`);
      checks.push(await page.evaluate(() => ({ type: 'map', ...window.previewState })));
    }

    await page.evaluate(() => Promise.all([window.previewSelect(0), window.previewSelect(2),
      window.previewSelect(1), window.previewSelect(3)]));
    await page.waitForFunction(() => window.previewState?.level === 3 &&
      document.querySelector('#status').hidden);
    await assertCleanGl('rapid-map-switch');
    checks.push({ type: 'rapid-map-switch', pass: true });

    const start = await page.evaluate(() => window.previewState.x);
    await page.keyboard.down('ArrowRight');
    await page.waitForFunction(start => window.previewState.x > start + 0.15, start);
    await page.keyboard.up('ArrowRight');
    const end = await page.evaluate(() => window.previewState.x);
    await assertCleanGl('right-input');
    checks.push({ type: 'right-input', start, end, pass: end > start });

    await page.evaluate(() => { window.previewBoost(true); window.previewBrake(true); });
    await page.waitForFunction(() => window.previewState?.boost && window.previewState?.brake);
    await assertCleanGl('boost-and-brake');
    checks.push({ type: 'boost-and-brake', pass: true });
    await page.evaluate(() => { window.previewBoost(false); window.previewBrake(false); });

    await page.evaluate(async () => { await window.previewSelect(2); window.previewSetDistance(100); });
    await page.waitForFunction(() => window.previewState?.level === 2 && window.previewState.distance === 100);
    await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))));
    await page.screenshot({ path: path.join(out, 'tunnel.png') });
    await assertCleanGl('tunnel-1080p');
    checks.push(await page.evaluate(() => ({ type: 'tunnel', ...window.previewState })));

    await page.setViewportSize({ width: 3840, height: 2160 });
    for (let level = 0; level < 4; level++) {
      await page.evaluate(level => window.previewSelect(level), level);
      await page.waitForFunction(level => window.previewState?.level === level &&
        window.previewState.width === 3840 && document.querySelector('#status').hidden, level);
      await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))));
      await page.screenshot({ path: path.join(out, `map-${level}-4k.png`) });
      const state = await page.evaluate(() => window.previewState);
      if (state.drawBuffer[0] !== 3840 || state.drawBuffer[1] !== 2160)
        throw Error('Expected native 4K draw buffer: ' + JSON.stringify(state));
      await assertCleanGl(`map-${level}-4k`);
      checks.push({ type: 'map-4k', ...state });
    }

    await page.evaluate(() => window.previewSelect(2));
    await page.evaluate(() => window.previewSetDistance(730));
    await page.waitForFunction(() => window.previewState?.width === 3840 && window.previewState.distance === 730);
    await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))));
    await page.screenshot({ path: path.join(out, 'bridge-4k.png') });
    await assertCleanGl('bridge-4k');
    checks.push(await page.evaluate(() => ({ type: 'bridge-4k', ...window.previewState })));

    const mediumpCompiled = await page.evaluate(() => window.previewCompileMediump());
    await assertCleanGl('mediump-program');
    checks.push({ type: 'mediump-program', pass: mediumpCompiled });

    await page.evaluate(() => window.previewShadows(false));
    await page.waitForFunction(() => !window.previewState.shadows);
    await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))));
    await page.screenshot({ path: path.join(out, 'shadows-off.png') });
    await assertCleanGl('shadow-disabled');
    checks.push({ type: 'shadow-disabled', pass: true });

    await page.evaluate(() => window.previewShadows(true));
    await page.waitForFunction(() => window.previewState.shadows);
    await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))));
    await assertCleanGl('shadow-reenabled');

    await page.evaluate(() => window.previewBloom(false));
    await page.waitForFunction(() => !window.previewState.bloom);
    await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))));
    await assertCleanGl('bloom-disabled');
    checks.push({ type: 'bloom-disabled', pass: true });
    await page.evaluate(() => window.previewBloom(true));
    await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))));
    await assertCleanGl('bloom-reenabled');

    const mediumpUrl = new URL(process.env.PREVIEW_URL || 'http://127.0.0.1:8765');
    mediumpUrl.searchParams.set('mediump', '1');
    await page.goto(mediumpUrl.href, { waitUntil: 'networkidle' });
    await page.waitForFunction(() => window.previewState?.ready && window.previewState.mediump);
    await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))));
    await page.screenshot({ path: path.join(out, 'mediump-4k.png') });
    const mediumpState = await page.evaluate(() => window.previewState);
    if (mediumpState.drawBuffer[0] !== 3840 || mediumpState.drawBuffer[1] !== 2160 ||
        mediumpState.shadowSize !== 0) throw Error('Unexpected mediump target: ' + JSON.stringify(mediumpState));
    await assertCleanGl('mediump-render-4k');
    checks.push({ type: 'mediump-render-4k', ...mediumpState });

    const result = { pass: true, checks, glError: 0, errors,
      scope: 'Headless same-source WebGL scene check; not Android runtime or device performance.' };
    fs.writeFileSync(path.join(out, 'verification.json'), JSON.stringify(result, null, 2));
    console.log(JSON.stringify(result, null, 2));
  } finally {
    await browser.close();
  }
})().catch(error => { console.error(error); process.exitCode = 1; });

// Run from the repository with app dependencies and Playwright Chromium installed.
import { strict as assert } from 'node:assert';
import { createRequire } from 'node:module';
import { mkdir, readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const app = fileURLToPath(new URL('../app/', import.meta.url));
const out = path.resolve(app, '../.tmp/store-art');
const fromApp = createRequire(path.join(app, 'package.json'));
const { chromium } = fromApp('playwright');
const sharp = fromApp('sharp');
const { createElement } = fromApp('react');
const { renderToStaticMarkup } = fromApp('react-dom/server');
const { createServer } = fromApp('vite');

await mkdir(out, { recursive: true });
const mark = await readFile(path.join(app, 'src/assets/icon.svg'), 'utf8');
assert.match(mark, /<rect width="64" height="64" rx="18"/);
// The storefront applies its own mask and shadow to the full-bleed icon.
const icon = await sharp(Buffer.from(mark.replace(' rx="18"', '')), { density: 576 })
  .resize(512, 512).ensureAlpha().withIccProfile('srgb').png().toFile(path.join(out, 'icon-512.png'));
assert.equal(icon.channels, 4);
assert.ok(icon.size <= 1024 * 1024);

const vite = await createServer({
  root: app, configFile: false, appType: 'custom', esbuild: { jsx: 'automatic' },
  server: { middlewareMode: true, hmr: false, watch: null }, optimizeDeps: { noDiscovery: true },
});
let art;
try {
  const { default: Landscape } = await vite.ssrLoadModule('/src/components/Landscape.tsx');
  art = renderToStaticMarkup(createElement(Landscape, { theme: 0 }));
} finally {
  await vite.close();
}

const browser = await chromium.launch();
try {
  const page = await browser.newPage({ viewport: { width: 1024, height: 500 }, deviceScaleFactor: 2 });
  await page.route('**/*', route => route.abort());
  await page.setContent(`<!doctype html><html lang="zh-CN"><meta charset="UTF-8">
    <style>
      * { box-sizing: border-box } body { margin:0; color:#fffdf0; background:#133d38 }
      .landscape { display:block; width:1024px; height:500px }
      .veil { position:absolute; inset:0; background:linear-gradient(90deg,#0e3935ed 3%,#123a34d9 30%,#153c3321 65%,transparent 80%) }
      main { position:absolute; left:106px; top:76px }
      header { display:flex; align-items:center; gap:14px; font:650 32px/1 "Segoe UI",Arial,sans-serif; letter-spacing:-.8px }
      header svg { width:48px; height:48px }
      h1 { margin:51px 0 0; font:650 68px/1.30 "Noto Sans SC","Microsoft YaHei",sans-serif; letter-spacing:1px }
      span { color:#c5efce }
    </style>
    ${art}<div class="veil"></div>
    <main><header>${mark} FlowBreak</header><h1>给注意力，<br>留一点<span>空白。</span></h1></main>
  </html>`);
  await page.evaluate(() => document.fonts.ready);
  // A machine without CJK fonts can silently render tofu in Chromium.
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('DOM.enable');
  await cdp.send('CSS.enable');
  const { root } = await cdp.send('DOM.getDocument');
  const { nodeId } = await cdp.send('DOM.querySelector', { nodeId: root.nodeId, selector: 'h1' });
  const { fonts } = await cdp.send('CSS.getPlatformFontsForNode', { nodeId });
  assert.ok(fonts.some(f => f.glyphCount >= 5 && !/lastresort|arial|tofu/i.test(f.familyName)),
    'Install a Chinese font such as Noto Sans CJK SC');
  const feature = await sharp(await page.screenshot()).resize(1024, 500).removeAlpha().png()
    .toFile(path.join(out, 'feature-1024x500.png'));
  assert.equal(feature.channels, 3);
  console.log('Store drafts', out, icon.size, feature.size, fonts.map(f => f.familyName));
} finally {
  await browser.close();
}

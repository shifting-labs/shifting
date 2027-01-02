/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { build } from 'vite';
import { expect, it } from 'vitest';
import { deadline, runBrowserFixture } from '../fixtures/browserFixture';
import { materialValues } from './material';

it('only accepts a bounded set of named string values', () => {
  expect(materialValues({ '9name': 'bad', ['a'.repeat(41)]: 'bad', object: {}, enabled: true, 'A-b_1': 'a'.repeat(201) }))
    .toEqual({ 'A-b_1': 'a'.repeat(200) });
  expect(Object.keys(materialValues(Object.fromEntries(Array.from({ length: 30 }, (_, i) => ['f' + i, 'ok']))))).toHaveLength(16);
});

async function runMaterial(body: string) {
  const directory = await mkdtemp(join(tmpdir(), 'shifting-lesson-'));
  try {
    await build({ configFile: false, logLevel: 'silent', build: { outDir: directory, emptyOutDir: false,
      lib: { entry: resolve('src/artifactView.ts'), formats: ['cjs'], fileName: () => 'material.cjs' }, rollupOptions: { external: ['electron', /^node:/] } } });
    return await runBrowserFixture<Record<string, unknown>>({
      prefix: 'shifting-material-', entry: 'src/artifacts/fixtures/materialBrowser.tsx', global: 'TestMaterial', styles: true, width: 1000, height: 800,
      beforeReady: `const { LessonMaterials } = require(${JSON.stringify(join(directory, 'material.cjs'))});`,
      setup: 'const materials = new LessonMaterials(() => window, () => {}); materials.register();',
      preload: `const { contextBridge, ipcRenderer } = require('electron');
        contextBridge.exposeInMainWorld('bridge', {
          showLessonMaterial: (...args) => ipcRenderer.invoke('lessons:material', ...args),
          onLessonMaterialChange: listener => {
            const read = (_event, value) => listener(value);
            ipcRenderer.on('lessons:values', read);
            return () => ipcRenderer.removeListener('lessons:values', read);
          }
        });`,
      body: `
        const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
        const host = script => window.webContents.executeJavaScript(script);
        const until = async check => {
          for (let i = 0; i < ${deadline(200)}; i++) { const value = await check(); if (value) return value; await sleep(30); }
          throw new Error('Material did not settle: ' + check + ' ' + await host('document.body.innerText + JSON.stringify(TestMaterial.changes)'));
        };
        window.setOpacity(0); window.setIgnoreMouseEvents(true); window.showInactive();
        const active = () => [...materials.open.values()][0];
        const render = async (id, html, values = {}) => {
          const count = await host('TestMaterial.changes.length');
          await host('TestMaterial.render(...' + JSON.stringify([id, html, values]) + ')');
          await until(async () => await host('TestMaterial.changes.length') > count);
          active().view.webContents.setBackgroundThrottling(false);
        };
        const page = script => active().view.webContents.mainFrame.frames[0].executeJavaScript(script);
        ${body}
        materials.releaseWindow();`,
    });
  }
  finally { await rm(directory, { recursive: true, force: true }); }
}

it('opens inside a lesson dialog, clips on scroll, isolates each revision and restores controls before reporting changes', async () => {
  const html = `<!doctype html><link rel="stylesheet" href="theme.css">
    <input name="show" type="checkbox"><input name="part" type="radio" value="A" checked><input name="part" type="radio" value="B">
    <input name="level" type="range"><input name="rows" type="number"><input name="caption" type="text"><input name="default" value="ok">
    <select name="plan"><option>first</option><option>second</option></select>
    <input name="private" type="password" value="skip"><input name="file" type="file"><input name="hidden" type="hidden" value="skip">
    <input name="bad.key" value="skip"><output></output>
    <script>document.addEventListener('change', () => document.querySelector('output').textContent = document.querySelector('select').value)</script>`;
  const saved = { show: 'true', part: 'B', level: '42', rows: '12', plan: 'second', caption: 'a  </script>  b' };
  const result = await runMaterial(`
    await render('original', ${JSON.stringify(html)}, ${JSON.stringify(saved)});
    const first = active();
    const restored = await page('document.querySelector("output").textContent');
    const isolated = await page('(() => { try { parent.document.body; return false; } catch { return !window.bridge && typeof require === "undefined" && window.origin === "null"; } })()');
    const blocked = await page('fetch("theme.css").then(() => false, () => true)');
    await page('location.href="/"; true');
    const theme = await page('getComputedStyle(document.body).padding');
    await until(() => first.view.getBounds().height === 160);
    const before = first.view.getBounds();
    await host('TestMaterial.scroll(100)');
    await until(() => first.view.getBounds().y === -100);
    const clipped = first.clip.getBounds().height <= before.height - 100;
    await host('TestMaterial.hide()');
    await until(() => !first.clip.getVisible());
    await host('TestMaterial.show()');
    await until(() => first.clip.getVisible());
    await host('TestMaterial.scroll(0)');
    await until(() => first.view.getBounds().y === 0);
    first.view.webContents.sendInputEvent({ type: 'mouseWheel', x: 100, y: 20, deltaX: 0, deltaY: -40, canScroll: true });
    await until(() => first.view.getBounds().y < 0);
    await page('document.querySelector("input").click()');
    await until(async () => await host('TestMaterial.changes.length') === 2);
    await render('revision', '<input name="other" value="second example">');
    const replaced = active() !== first && materials.open.size === 1;
    await host('TestMaterial.close()');
    await until(() => materials.open.size === 0);
    const results = { restored, isolated, blocked, theme, clipped, replaced, changes: await host('TestMaterial.changes') };`);
  const values = { ...saved, default: 'ok' };
  expect(result).toEqual({ restored: 'second', isolated: true, blocked: true, theme: '16px', clipped: true, replaced: true, changes: [
    { initial: true, values }, { initial: false, values: { ...values, show: 'false' } }, { initial: true, values: { other: 'second example' } },
  ] });
}, deadline(50_000));

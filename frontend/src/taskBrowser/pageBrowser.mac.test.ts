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
import { createServer } from 'node:http';
import { build } from 'esbuild';
import { expect, it } from 'vitest';
import { deadline, runBrowserFixture } from '../fixtures/browserFixture';

it('tests a local form in a visible task view and refuses stale references or access to another page', async () => {
  const bundle = await build({ entryPoints: ['src/taskBrowser/page.ts'], platform: 'node', format: 'iife', globalName: 'Task',
    bundle: true, write: false, external: ['electron'] });
  const reached: string[] = [];
  const other = createServer((request, response) => { reached.push(request.url ?? ''); response.end('Keep out'); });
  const server = createServer((request, response) => {
    if (request.url === '/slow') return;
    if (request.url === '/redirect') return response.writeHead(302, { Location: outside }).end();
    response.writeHead(200, { 'Content-Type': 'text/html' });
    response.end(`<!doctype html><title>Tasks</title><body style="height:2500px">
      <form onsubmit="event.preventDefault();document.querySelector('output').innerText='Saved '+this.elements.note.value;">
        <label>Note <input name="note" value="old"></label>
        <button type="submit" onclick="window.clicked=event.isTrusted">Save</button><output></output>
      </form>
      <input type="file" aria-label="Choose a file"><a href="${outside}">Leave</a><a href="/download" download>File</a>
      <button onclick="window.open('${outside}/popup');document.querySelector('input[type=file]').click()">Upload</button>
      <footer style="position:absolute;top:490px">More results</footer>
      <img src="${outside}/image"><iframe src="${outside}/frame"></iframe>
      <script>fetch('${outside}/fetch').catch(() => {}); document.onkeydown=e=>window.lastKey=e.key;</script>`);
  });
  async function listen(listener: typeof server) {
    await new Promise<void>((resolve, reject) => listener.once('error', reject).listen(0, '127.0.0.1', resolve));
    const address = listener.address();
    if (!address || typeof address === 'string') throw new Error('No server address');
    return 'http://127.0.0.1:' + address.port;
  }
  const outside = await listen(other);
  const origin = await listen(server);
  try {
    const results = await runBrowserFixture({
      prefix: 'shifting-task-page-', entry: 'src/fixtures/harness.ts', global: 'Harness', timeoutMs: 25_000,
      body: `
        ${bundle.outputFiles[0].text}
        const assert = require('node:assert/strict');
        const origin = ${JSON.stringify(origin)};
        window.setOpacity(0); window.setIgnoreMouseEvents(true); window.showInactive();
        const page = new Task.TaskPage(origin);
        const contents = page.view.webContents;
        window.contentView.addChildView(page.view);
        page.view.setBounds({ x: 0, y: 0, width: 680, height: 420 });
        const run = async command => JSON.parse(await page.run(command, () => true));
        const read = () => run({ action: 'snapshot' });
        const open = { action: 'open', url: origin + '/?token=secret' };
        const target = (snapshot, name) => snapshot.controls.find(item => item.name === name).target;
        const first = await run(open);
        assert.equal(first.title, 'Tasks');
        assert.equal(JSON.stringify(first).includes('secret'), false);
        assert.deepEqual(first.controls.map(control => control.name), ['Note', 'Save', 'Upload']);
        assert.doesNotMatch(first.text, /More results/);
        assert.equal(await contents.executeJavaScript('typeof require + typeof window.ipcRenderer + typeof window.observation'), 'undefinedundefinedundefined');
        assert.equal(contents.session.isPersistent(), false);
        const saved = target(first, 'Save');
        const typed = await run({ action: 'type', target: target(first, 'Note'), text: 'Buy milk' });
        assert.equal(typed.controls[0].value, 'Buy milk');
        const clicked = await run({ action: 'click', target: target(typed, 'Save') });
        assert.match(clicked.text, /Saved Buy milk/);
        assert.equal(await contents.executeJavaScript('window.clicked'), true);
        await assert.rejects(run({ action: 'click', target: saved }), /snapshot/);
        const cleared = await run({ action: 'type', target: target(await read(), 'Note'), text: '' });
        assert.equal(cleared.controls[0].value, '');
        await run({ action: 'type', target: target(cleared, 'Note'), text: 'Take a walk' });
        await run({ action: 'press', key: 'ArrowLeft' });
        assert.equal(await contents.executeJavaScript('window.lastKey'), 'ArrowLeft');
        assert.match((await run({ action: 'press', key: 'Enter' })).text, /Saved Take a walk/);
        await run({ action: 'click', target: target(await read(), 'Upload') });
        assert.equal(BrowserWindow.getAllWindows().length, 1);
        const stale = target(await read(), 'Save');
        await contents.executeJavaScript("const old = document.querySelector('button'); old.replaceWith(old.cloneNode(true)); window.clicked=false");
        await assert.rejects(run({ action: 'click', target: stale }), /snapshot/);
        const later = target(await read(), 'Save');
        const pending = run({ action: 'click', target: later });
        page.invalidate();
        await assert.rejects(pending, /paused/);
        for (const action of [{ action: 'press', key: 'Enter' }, { action: 'scroll', direction: 'down' }, { action: 'click', target: later }]) {
          await assert.rejects(run(action), /snapshot/);
        }
        assert.equal(await contents.executeJavaScript('window.clicked'), false);
        await read();
        const lower = await run({ action: 'scroll', direction: 'down' });
        assert.equal(lower.scrollY, 210);
        assert.match(lower.text, /More results/);
        const second = new Task.TaskPage(origin);
        assert.notEqual(second.view.webContents.session, contents.session);
        await contents.executeJavaScript('localStorage.setItem("note", "private")');
        await second.run(open, () => true);
        assert.equal(await second.view.webContents.executeJavaScript("localStorage.getItem('note')"), null);
        await assert.rejects(second.run({ action: 'click', target: later }, () => true), /snapshot/);
        second.destroy();
        const started = new Promise(resolve => contents.once('did-start-loading', resolve));
        const late = assert.rejects(run({ action: 'open', url: origin + '/slow' }), /load|paused/);
        await started;
        page.invalidate();
        await late;
        assert.equal(contents.isLoadingMainFrame(), false);
        assert.equal(contents.getURL(), open.url);
        await contents.executeJavaScript("document.body.innerHTML='<input type=password value=secret>'");
        await assert.rejects(read(), /password/);
        await assert.rejects(run({ action: 'open', url: ${JSON.stringify(outside)} }), /approved/);
        await assert.rejects(run({ action: 'open', url: origin + '/redirect' }));
        page.destroy();
        const results = 'complete';
      `,
    });
    expect(results).toBe('complete');
    expect(reached).toEqual([]);
  }
  finally {
    server.close();
    other.close();
  }
}, deadline(35_000));

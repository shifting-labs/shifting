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
import { execFile } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { promisify } from 'node:util';
import electron from 'electron';
import { build } from 'esbuild';
import { expect, it } from 'vitest';
import { deadline } from './fixtures/browserFixture';
import { electronFixtureLifecycle, reapElectronAfterQuit } from './fixtures/electronFixtureLifecycle';

it('protects real page drafts, searches native page content and creates empty pages without loading a website', async () => {
  const directory = await mkdtemp(join(tmpdir(), 'shifting-browser-tabs-'));
  const timeout = deadline(60_000);
  try {
    await build({ entryPoints: [resolve('src/browserTabs.ts')], outfile: join(directory, 'browserTabs.cjs'), bundle: true,
      platform: 'node', format: 'cjs', external: ['electron'], logLevel: 'silent' });
    // The page preload sits beside the browser code, as in the app's build folder.
    await build({ entryPoints: [resolve('src/webPagePreload.ts')], outfile: join(directory, 'webPagePreload.js'), bundle: true,
      platform: 'node', format: 'cjs', external: ['electron'], logLevel: 'silent' });
    const script = join(directory, 'main.cjs');
    const exitMarker = `shifting-tabs-quit-${randomUUID()}:`;
    await writeFile(script, `
      const { app, BrowserWindow, dialog, session, webContents } = require('electron');
      const assert = require('node:assert/strict');
      const { BrowserTabs, refusePageCalls } = require('./browserTabs.cjs');
      refusePageCalls(require('electron').ipcMain);
      ${electronFixtureLifecycle(timeout)}
      app.setPath('userData', ${JSON.stringify(join(directory, 'profile'))});
      app.whenReady().then(async () => {
        const window = new BrowserWindow({ show: false, width: 900, height: 700, webPreferences: { backgroundThrottling: false } });
        const tabs = new BrowserTabs(() => window, () => ${JSON.stringify(join(directory, 'tabs.json'))});
        const until = async (check, description) => {
          for (let attempt = 0; attempt < 400; attempt++) {
            const value = await check();
            if (value) return value;
            await new Promise(resolve => setTimeout(resolve, 25));
          }
          throw new Error('Timed out waiting for ' + description);
        };
        try {
          await window.loadURL('data:text/html,<h1>App content without search matches</h1>');
          // Native views need a shown window to finish painting; this stays transparent and click-through.
          window.setOpacity(0); window.setIgnoreMouseEvents(true); window.showInactive();
          const browserSession = session.fromPartition('persist:inapp-browser');
          const pdf = '%PDF-1.4\\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj 2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj '
            + '3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]>>endobj\\ntrailer<</Root 1 0 R>>\\n%%EOF';
          const links = '<!doctype html><title>Links</title><a href="https://fixture.test/release%20notes" '
            + 'style="position:absolute;left:300px;top:200px;font-size:40px">Release notes</a>';
          // A wiki page as sites build them: the site's own bars around an article with a header, a footer and links of every kind.
          const limits = '<!doctype html><title>Upload limits</title><header><a href="/home">Home</a><nav><a href="/spaces">Spaces</a></nav></header>'
            + '<div role="toolbar"><a href="/edit">Edit</a></div><main><article><header><h1>Upload limits</h1><a href="/ana"> ana </a></header>'
            + '<nav><a href="#sizes">On this page</a><a href="/contents">Contents</a></nav>'
            + '<p>The largest upload is 10 MB. An upload over it fails with a blank error, and nobody is told why.</p><h2 id="sizes">Sizes</h2>'
            + '<p><a href="https://demo.atlassian.net/browse/DEMO-7#top"><img src="data:,"></a><a href="https://demo.atlassian.net/browse/DEMO-7">Uploads\\n fail <b>over</b> 10 MB</a>'
            + '<a href="https://github.com/owner/repo/issues/31?access_token=secret" aria-label="Blank error on a large upload"><img src="data:,"></a>'
            + '<a href="#sizes">Sizes</a><a href="/limits">This page</a><a href="mailto:ana@demo.example">Mail</a><a href="javascript:void 0">Run</a>'
            + '<a href="/hidden" style="display:none">Hidden</a><a href="/invisible" style="visibility:hidden">Invisible</a><a href="/sign-in">Sign in</a>'
            + '<svg><a href="https://fixture.test/drawn"><text y="20">Drawn</text></a></svg><a href="/pictured"><img src="data:," alt="The upload form"></a>'
            + '<a href="/long"><span>' + 'word '.repeat(100) + '</span></a></p>'
            + '<footer><a href="/history">History</a></footer></article></main><aside><a href="/related">Related</a></aside>'
            + '<footer><section><footer><a href="/imprint">Imprint</a></footer></section></footer>';
          const later = Promise.withResolvers(), picture = Promise.withResolvers();
          browserSession.protocol.handle('https', request => request.url.endsWith('.pdf')
            ? new Response(pdf, { headers: { 'content-type': 'application/pdf' } })
            : request.url.endsWith('/file.bin') ? new Response('hello', { headers: { 'content-type': 'application/octet-stream', 'content-disposition': 'attachment; filename="report.bin"' } })
            : request.url.endsWith('/links') ? new Response(links, { headers: { 'content-type': 'text/html' } })
            : request.url.endsWith('/later') ? later.promise : request.url.endsWith('/held.png') ? picture.promise
            : request.url.includes('/ask') ? new Response('<!doctype html><title>Release checklist</title><h1>Release checklist</h1><p>Tag after the nightly build passes.</p>'
              + '<p style="display:none">Hidden words</p>', { headers: { 'content-type': 'text/html' } })
            // A site with its own search under ⌘K, which it keeps from everyone else.
            : request.url.endsWith('/own-search') ? new Response('<!doctype html><title>Own search</title><h1>Own search</h1><script>addEventListener("keydown", event => { if (event.metaKey && event.key.toLowerCase() === "k") {'
              + ' event.preventDefault(); event.stopImmediatePropagation(); document.title = "Searching"; } }, true)</script>', { headers: { 'content-type': 'text/html' } })
            : request.url.endsWith('/account') ? new Response('<!doctype html><title>Account</title><p>Your plan</p><input type="password">',
              { headers: { 'content-type': 'text/html' } })
            : request.url.endsWith('/long') ? new Response('<!doctype html><title>Long</title>' + ['Part 1', 'Part 2', 'Part 3']
              .map(heading => '<h2>' + heading + '</h2>' + '<p>' + 'word '.repeat(2000) + '</p>').join(''), { headers: { 'content-type': 'text/html' } })
            : request.url.includes('/sign-in') ? new Response('<!doctype html><title>Sign in</title><form><input id="user" type="email"><input id="pass" type="password">'
              + '<button type="submit">Sign in</button></form>', { headers: { 'content-type': 'text/html' } })
            : request.url.includes('/limits') ? new Response(limits, { headers: { 'content-type': 'text/html; charset=utf-8' } })
            : request.url.endsWith('/rawlog') ? new Response(Array.from({ length: 6000 }, (_, index) => '2026-12-11T09:14:' + String(index).padStart(5, '0') + ' step output line ' + index).join('\\n'),
              { headers: { 'content-type': 'text/plain; charset=utf-8' } })
            : request.url.includes('/bands') ? new Response('<!doctype html><title>Bands · 3</title><body style="margin:0">'
              + ['#ff0000', '#00ff00', '#0000ff', '#ffff00'].map((color, index) => '<div style="height:' + (index === 3 ? 3000 : 600) + 'px;background:' + color + '"></div>').join(''),
              { headers: { 'content-type': 'text/html; charset=utf-8' } })
            : new Response('<!doctype html><title>Draft page</title><h1>Needle</h1><p>Another Needle</p><textarea id="draft"></textarea>',
              { headers: { 'content-type': 'text/html' } }));
          const downloadsFolder = ${JSON.stringify(join(directory, 'downloads'))};
          require('node:fs').mkdirSync(downloadsFolder);
          tabs.downloads.update({ folder: downloadsFolder, ask: false });
          const contentsCount = webContents.getAllWebContents().length;
          tabs.newPage();
          const first = tabs.getState().activeTabId;
          tabs.newPage();
          const id = tabs.getState().activeTabId;
          assert.notEqual(id, first);
          assert.equal(tabs.getState().tabs.length, 1);
          assert.ok(tabs.getState().tabs.every(tab => tab.url === '' && !tab.loading));
          assert.equal(webContents.getAllWebContents().length, contentsCount);
          await tabs.navigate(id, 'https://fixture.test/draft');
          tabs.mount(id, { x: 0, y: 80, width: 900, height: 600 });
          const contents = webContents.getAllWebContents().find(entry => entry.getURL() === 'https://fixture.test/draft');
          assert.ok(contents);
          // Without Touch ID passkeys, a site that saw this API would wait forever for one.
          assert.equal(await contents.executeJavaScript('typeof PublicKeyCredential'), 'undefined');
          const messages = [];
          window.webContents.send = (channel, ...args) => { messages.push({ channel, args }); };
          const modifier = process.platform === 'darwin' ? 'meta' : 'control';
          contents.focus();
          contents.sendInputEvent({ type: 'keyDown', keyCode: 'F', modifiers: [modifier] });
          contents.sendInputEvent({ type: 'keyUp', keyCode: 'F', modifiers: [modifier] });
          await until(() => messages.some(message => message.channel === 'inapp:find' && message.args[0] === id), 'the native Find shortcut');
          const find = async options => {
            const start = messages.length;
            tabs.find(id, 'Needle', options);
            return until(() => messages.slice(start).find(message => message.channel === 'find:result'
              && message.args[0].tabId === id && message.args[0].matches === 2 && message.args[0].activeMatchOrdinal > 0)?.args[0], 'native search results');
          };
          const firstMatch = await find({ forward: true, findNext: true });
          const nextMatch = await find({ forward: true, findNext: false });
          assert.notEqual(nextMatch.activeMatchOrdinal, firstMatch.activeMatchOrdinal);
          await tabs.navigate(id, 'https://fixture.test/next');
          await find({ forward: true, findNext: false });
          await tabs.navigate(id, 'https://fixture.test/draft');
          tabs.stopFind(id);
          await until(() => tabs.recentPages().length > 0, 'the open page to count as visited');
          assert.deepEqual(tabs.recentPages().map(({ url, title }) => ({ url, title })), [{ url: 'https://fixture.test/draft', title: 'Draft page' }]);

          await contents.executeJavaScript(
            "document.querySelector('#draft').value = 'Keep this unfinished draft'; "
            + "window.addEventListener('beforeunload', event => { event.preventDefault(); event.returnValue = ''; }); true", true);
          let answer = 0;
          let prompts = 0;
          dialog.showMessageBoxSync = (_window, options) => {
            assert.deepEqual(options.buttons, ['Stay', 'Leave']);
            prompts++;
            return answer;
          };
          tabs.close(id);
          await until(() => prompts === 1, 'the unsaved-work warning');
          assert.equal(contents.isDestroyed(), false);
          assert.equal(tabs.getState().activeTabId, id);
          assert.equal(await contents.executeJavaScript("document.querySelector('#draft').value"), 'Keep this unfinished draft');
          await tabs.navigate(id, 'https://fixture.test/other');
          assert.equal(prompts, 2);
          const retained = tabs.getState().tabs.find(tab => tab.id === id);
          assert.equal(retained.url, 'https://fixture.test/draft');
          assert.equal(retained.loading, false);
          assert.equal(retained.error, null);
          assert.equal(await contents.executeJavaScript("document.querySelector('#draft').value"), 'Keep this unfinished draft');
          answer = 1;
          tabs.close(id);
          await until(() => contents.isDestroyed() && !tabs.getState().tabs.some(tab => tab.id === id), 'confirmed page closure');
          assert.equal(prompts, 3);
          assert.equal(tabs.getState().activeTabId, null);
          assert.equal(tabs.getState().tabs.length, 0);
          // Hovering a link shows where it goes in a small view at the bottom of the page.
          tabs.newPage();
          const linkPage = tabs.getState().activeTabId;
          await tabs.navigate(linkPage, 'https://fixture.test/links');
          tabs.mount(linkPage, { x: 0, y: 80, width: 900, height: 600 });
          const linkContents = await until(() => webContents.getAllWebContents().find(entry => entry.getURL() === 'https://fixture.test/links' && !entry.isLoading()), 'the links page');
          // macOS can mark a view in a transparent window hidden and defer pointer input until it closes.
          linkContents.setBackgroundThrottling(false);
          for (let attempt = 0; attempt < 40; attempt++) {
            linkContents.sendInputEvent({ type: 'mouseMove', x: 320 + (attempt % 2), y: 220 });
            const status = webContents.getAllWebContents().find(entry => entry.getURL().startsWith('data:text/html;charset=utf-8,'));
            if (status && !status.isLoading() && await status.executeJavaScript("document.querySelector('span').textContent") === 'https://fixture.test/release notes') break;
            await new Promise(resolve => setTimeout(resolve, 50));
            if (attempt === 39) throw new Error('Timed out waiting for the hovered link address');
          }
          // Ask quotes the selected text, read in an isolated world.
          await linkContents.executeJavaScript("getSelection().selectAllChildren(document.querySelector('a')); true");
          assert.deepEqual(await tabs.selection(linkPage), { text: 'Release notes', url: 'https://fixture.test/links' });
          // Asked on one page while a link is followed, it is answered once the next has loaded, whose words were marked meanwhile.
          await linkContents.executeJavaScript("const next = document.querySelector('a'); next.href = '/later'; next.click(); true", true);
          await until(() => linkContents.isLoadingMainFrame(), 'the link to load');
          const asked = tabs.selection(linkPage);
          later.resolve(new Response('<!doctype html><title>Later</title><p>Only for some</p><img src="/held.png">', { headers: { 'content-type': 'text/html' } }));
          await until(() => linkContents.getURL() === 'https://fixture.test/later', 'the next page, whose picture still loads');
          await linkContents.mainFrame.executeJavaScript("getSelection().selectAllChildren(document.querySelector('p')); true");
          picture.resolve(new Response('', { status: 404 }));
          assert.deepEqual(await asked, { text: 'Only for some', url: 'https://fixture.test/later' });
          tabs.close(linkPage);
          await until(() => !tabs.getState().tabs.some(tab => tab.id === linkPage), 'closing the links page');
          // A click on a github.com pull request link goes to Shifting's page; the web page stays where it was.
          tabs.newPage();
          const prPage = tabs.getState().activeTabId;
          await tabs.navigate(prPage, 'https://fixture.test/links');
          const prContents = await until(() => webContents.getAllWebContents().find(entry => entry.getURL() === 'https://fixture.test/links' && !entry.isLoading()), 'the page with a pull request link');
          // Only a press in the page leads there: a page's own script can't.
          for (const type of ['mouseDown', 'mouseUp']) prContents.sendInputEvent({ type, x: 10, y: 10, button: 'left', clickCount: 1 });
          await new Promise(resolve => setTimeout(resolve, 100));
          await prContents.executeJavaScript("const link = document.querySelector('a'); link.href = 'https://github.com/owner/repo/pull/7'; link.click(); true", true);
          await until(() => messages.some(message => message.channel === 'inapp:github-link' && message.args[0].url === 'https://github.com/owner/repo/pull/7'), 'the pull request link reaching the app');
          await new Promise(resolve => setTimeout(resolve, 200));
          assert.equal(prContents.getURL(), 'https://fixture.test/links');
          tabs.close(prPage);
          await until(() => !tabs.getState().tabs.some(tab => tab.id === prPage), 'closing the pull request link page');
          // A site's sign-in window opens as a small window that keeps its opener and closes itself.
          tabs.newPage();
          const opener = tabs.getState().activeTabId;
          await tabs.navigate(opener, 'https://fixture.test/opener');
          const openerContents = await until(() => webContents.getAllWebContents().find(entry => entry.getURL() === 'https://fixture.test/opener' && !entry.isLoading()), 'the opener page');
          const windows = BrowserWindow.getAllWindows().length;
          // Without a click in the page, a window.open opens nothing.
          await openerContents.executeJavaScript("window.open('https://fixture.test/sign-in?no-click', 'noclick', 'width=480,height=600'); true", true);
          await new Promise(resolve => setTimeout(resolve, 1000));
          assert.equal(BrowserWindow.getAllWindows().length, windows);
          assert.equal(tabs.getState().tabs.find(tab => tab.id === opener).blockedPopup, 'https://fixture.test/sign-in?no-click');
          openerContents.sendInputEvent({ type: 'mouseDown', x: 10, y: 10, button: 'left', clickCount: 1 });
          openerContents.sendInputEvent({ type: 'mouseUp', x: 10, y: 10, button: 'left', clickCount: 1 });
          await openerContents.executeJavaScript("window.signIn = window.open('https://fixture.test/sign-in', 'signin', 'width=480,height=600'); true", true);
          const popup = await until(() => BrowserWindow.getAllWindows().find(entry => entry.webContents.getURL() === 'https://fixture.test/sign-in' && !entry.webContents.isLoading()), 'the sign-in window');
          assert.equal(BrowserWindow.getAllWindows().length, windows + 1);
          assert.equal(popup.getParentWindow(), window);
          assert.equal(await popup.webContents.executeJavaScript('window.opener !== null'), true);
          assert.equal(tabs.getState().tabs.find(tab => tab.id === opener).url, 'https://fixture.test/opener');
          // It has no address bar, so its title bar names the site rather than the page's own title.
          await until(() => popup.getTitle() === 'fixture.test', 'the sign-in window named by its site');
          await popup.webContents.executeJavaScript('window.close()');
          await until(() => popup.isDestroyed(), 'the sign-in window closing itself');
          tabs.close(opener);
          await until(() => !tabs.getState().tabs.some(tab => tab.id === opener), 'closing the opener page');
          // A page that closes itself, as a sign-in's last page does, closes its page rather than showing it as stopped.
          tabs.newPage();
          const selfClosing = tabs.getState().activeTabId;
          await tabs.navigate(selfClosing, 'https://fixture.test/one');
          await tabs.navigate(selfClosing, 'https://fixture.test/signed-in');
          const signedIn = await until(() => webContents.getAllWebContents().find(entry => entry.getURL() === 'https://fixture.test/signed-in' && !entry.isLoading()), 'the signed-in page');
          await signedIn.executeJavaScript('window.close()');
          await until(() => !tabs.getState().tabs.some(tab => tab.id === selfClosing), 'the page closing itself');
          assert.equal(tabs.getState().activeTabId, null);
          // A plain http page tries https first and loads the http page when https fails, with no error. Redirected requests skip
          // protocol.handle, so both go through a local proxy that serves http and refuses every https tunnel.
          const plain = require('node:http').createServer((request, response) => {
            response.setHeader('content-type', 'text/html');
            response.end('<!doctype html><title>Plain ' + request.headers.host + '</title>');
          });
          await new Promise(resolve => plain.listen(0, '127.0.0.1', resolve));
          const proxy = '127.0.0.1:' + plain.address().port;
          await browserSession.setProxy({ proxyRules: 'http=' + proxy + ';https=' + proxy });
          tabs.newPage();
          const plainPage = tabs.getState().activeTabId;
          const plainTab = () => tabs.getState().tabs.find(tab => tab.id === plainPage);
          await tabs.navigate(plainPage, 'https://fixture.test/one');
          const plainContents = await until(() => webContents.getAllWebContents().find(entry => entry.getURL() === 'https://fixture.test/one' && !entry.isLoading()), 'the page before');
          const tried = [];
          plainContents.on('did-redirect-navigation', (_event, url) => tried.push(url));
          await tabs.navigate(plainPage, 'http://upgrade.example.com/page');
          await until(() => plainTab()?.title === 'Plain upgrade.example.com' && !plainTab().loading, 'the http page after https failed');
          await new Promise(resolve => setTimeout(resolve, 300));
          assert.deepEqual([tried, plainTab().url, plainTab().error], [['https://upgrade.example.com/page'], 'http://upgrade.example.com/page', null]);
          await browserSession.setProxy({ mode: 'direct' });
          plain.close();
          tabs.close(plainPage);
          // The page preload reports a sent sign-in form from the top frame, and fills one when told.
          require('electron').ipcMain.on('browser:sign-in', (event, data) => tabs.signedIn(event, data));
          tabs.newPage();
          const signInPage = tabs.getState().activeTabId;
          await tabs.navigate(signInPage, 'https://fixture.test/sign-in');
          const signIn = () => webContents.getAllWebContents().find(entry => entry.getURL().startsWith('https://fixture.test/sign-in') && !entry.isLoading());
          const form = await until(signIn, 'the sign-in page');
          // A click made by the page's own script reports nothing, so a page can't test guesses against saved passwords.
          await form.executeJavaScript("document.querySelector('#user').value = 'dev@example.com'; document.querySelector('#pass').value = 'secret'; document.querySelector('button').click(); true", true);
          await new Promise(resolve => setTimeout(resolve, 400));
          assert.equal(tabs.getState().tabs.find(tab => tab.id === signInPage)?.passwordOffer ?? null, null, 'a script click reported a sign-in');
          // The user's own click on the button does. The script's click sent the form, which loaded the page again.
          const again = await until(() => signIn(), 'the sign-in page after the script sent it');
          // Input reaches only a page shown in the window.
          tabs.mount(signInPage, { x: 0, y: 80, width: 900, height: 600 });
          again.setBackgroundThrottling(false);
          await new Promise(resolve => setTimeout(resolve, 300));
          const [x, y] = await again.executeJavaScript("document.querySelector('#user').value = 'dev@example.com'; document.querySelector('#pass').value = 'secret'; (() => { const box = document.querySelector('button').getBoundingClientRect(); return [Math.round(box.x + box.width / 2), Math.round(box.y + box.height / 2)]; })()");
          again.sendInputEvent({ type: 'mouseDown', x, y, button: 'left', clickCount: 1 });
          again.sendInputEvent({ type: 'mouseUp', x, y, button: 'left', clickCount: 1 });
          await until(() => tabs.getState().tabs.find(tab => tab.id === signInPage)?.passwordOffer?.username === 'dev@example.com', 'the offer to save the password');
          assert.equal(await form.executeJavaScript('typeof require + typeof window.ipcRenderer'), 'undefinedundefined');
          tabs.answerPassword(signInPage, 'dismiss');
          const filled = await until(signIn, 'the sign-in page after sending');
          filled.send('browser:fill', { username: 'filled@example.com', password: 'p4ss' });
          await until(async () => await filled.executeJavaScript("document.querySelector('#user').value + ' ' + document.querySelector('#pass').value") === 'filled@example.com p4ss', 'the filled form');
          tabs.close(signInPage);
          // A page asking to show notifications waits for the bar's answer.
          tabs.newPage();
          const askingPage = tabs.getState().activeTabId;
          await tabs.navigate(askingPage, 'https://fixture.test/notify');
          const askingContents = await until(() => webContents.getAllWebContents().find(entry => entry.getURL() === 'https://fixture.test/notify' && !entry.isLoading()), 'the page asking');
          // Chromium may defer a permission reply or the PDF viewer until the native view is on screen.
          tabs.mount(askingPage, { x: 0, y: 80, width: 900, height: 600 });
          askingContents.setBackgroundThrottling(false);
          const permission = askingContents.executeJavaScript('Notification.requestPermission()', true);
          await until(() => tabs.getState().tabs.find(tab => tab.id === askingPage)?.ask?.permission === 'notifications', 'the notifications question');
          tabs.answerPermission(askingPage, 'once');
          assert.equal(await permission, 'granted');
          assert.equal(await askingContents.executeJavaScript('Notification.permission'), 'granted');
          tabs.close(askingPage);
          // A file downloads into the chosen folder, marked as downloaded from the internet.
          tabs.newPage();
          const downloadPage = tabs.getState().activeTabId;
          await tabs.navigate(downloadPage, 'https://fixture.test/file.bin').catch(() => {});
          const done = await until(() => tabs.downloads.list().find(entry => entry.state === 'completed'), 'the finished download');
          assert.equal(done.path, require('node:path').join(downloadsFolder, 'report.bin'));
          assert.equal(require('node:fs').readFileSync(done.path, 'utf8'), 'hello');
          const quarantine = () => require('node:child_process').spawnSync('/usr/bin/xattr', ['-p', 'com.apple.quarantine', done.path], { encoding: 'utf8' });
          if (process.platform === 'darwin') assert.match(quarantine().stdout, /^0081;[0-9a-f]+;Shifting;/);
          tabs.close(downloadPage);
          // A PDF link shows in the page instead of downloading.
          const downloadsBefore = tabs.downloads.list().length;
          tabs.newPage();
          const pdfPage = tabs.getState().activeTabId;
          await tabs.navigate(pdfPage, 'https://fixture.test/report.pdf');
          tabs.mount(pdfPage, { x: 0, y: 80, width: 900, height: 600 });
          const pdfContents = await until(() => webContents.getAllWebContents().find(entry => entry.getURL() === 'https://fixture.test/report.pdf' && !entry.isLoading()), 'the PDF page');
          await until(() => pdfContents.mainFrame.framesInSubtree.some(frame => frame.url.startsWith('chrome-extension://')), 'the PDF viewer');
          assert.equal(tabs.downloads.list().length, downloadsBefore);
          assert.equal(tabs.getState().tabs.find(tab => tab.id === pdfPage).error, null);
          // Ask sends a PDF's address alone.
          assert.equal((await tabs.readPage(pdfPage, true)).read, 'PDF');
          tabs.close(pdfPage);
          await until(() => !tabs.getState().tabs.some(tab => tab.id === pdfPage), 'closing the PDF page');
          // Ask reads a page's visible text, with no secret in its address; it never reads a page with a password field; a long page goes cut.
          tabs.newPage();
          const askPage = tabs.getState().activeTabId;
          const shown = url => until(() => webContents.getAllWebContents().find(entry => entry.getURL() === url && !entry.isLoading()), url);
          await tabs.navigate(askPage, 'https://fixture.test/ask?code=secret');
          await shown('https://fixture.test/ask?code=secret');
          const askRead = await tabs.readPage(askPage, true);
          assert.deepEqual([askRead.url, askRead.title, askRead.read], ['https://fixture.test/ask', 'Release checklist', 'WHOLE']);
          assert.equal(askRead.text, 'Release checklist\\n\\nTag after the nightly build passes.');
          await tabs.navigate(askPage, 'https://fixture.test/account');
          await shown('https://fixture.test/account');
          const accountRead = await tabs.readPage(askPage, true);
          assert.deepEqual([accountRead.read, accountRead.text], ['SIGN_IN', undefined]);
          await tabs.navigate(askPage, 'https://fixture.test/long');
          await shown('https://fixture.test/long');
          const longRead = await tabs.readPage(askPage, true);
          assert.deepEqual([longRead.read, longRead.stopsAt], ['PART', 'Part 3']);
          assert.ok(longRead.text.length <= 24000 && longRead.text.length > 20000, String(longRead.text.length));
          tabs.close(askPage);
          await until(() => !tabs.getState().tabs.some(tab => tab.id === askPage), 'closing the page asked about');
          // A closed page comes back with its back history, and open pages come back after a restart.
          tabs.newPage();
          const withHistory = tabs.getState().activeTabId;
          await tabs.navigate(withHistory, 'https://fixture.test/one');
          await tabs.navigate(withHistory, 'https://fixture.test/two');
          tabs.close(withHistory);
          await until(() => tabs.getState().tabs.length === 0, 'closing a page with back history');
          tabs.reopenClosed();
          await until(() => tabs.getState().tabs.find(tab => tab.url === 'https://fixture.test/two' && tab.canGoBack && !tab.loading), 'the reopened page and its back history');
          const restarted = new BrowserTabs(() => window, () => ${JSON.stringify(join(directory, 'tabs.json'))});
          assert.deepEqual(restarted.getState().tabs.map(tab => [tab.url, tab.pinned]), [['https://fixture.test/two', false]]);
          // A page not opened since launch loads quietly when Ask reads it.
          const notOpened = await restarted.readPage(restarted.getState().tabs[0].id, true);
          assert.deepEqual([notOpened.read, notOpened.text], ['WHOLE', 'Needle\\n\\nAnother Needle']);
          restarted.close(restarted.getState().tabs[0].id);
          // Each space is its own session: a cookie set in one is never sent in another.
          tabs.addSpace('Personal');
          const personal = tabs.getState().spaces[1].id;
          const personalSession = session.fromPartition('persist:inapp-browser-' + personal);
          personalSession.protocol.handle('https', () => new Response('<!doctype html><title>Cookie</title>', { headers: { 'content-type': 'text/html' } }));
          const pageIn = async (spaceId, partitionSession) => {
            tabs.open('https://fixture.test/cookie', spaceId);
            return until(() => webContents.getAllWebContents().find(entry => entry.session === partitionSession
              && entry.getURL() === 'https://fixture.test/cookie' && !entry.isLoading()), 'the cookie page in ' + spaceId);
          };
          const work = await pageIn('default', browserSession);
          await work.executeJavaScript("document.cookie = 'who=work; path=/'");
          const other = await pageIn(personal, personalSession);
          assert.equal(await other.executeJavaScript('document.cookie'), '');
          assert.equal(await work.executeJavaScript('document.cookie'), 'who=work');
          await tabs.removeSpace(personal);
          assert.equal(other.isDestroyed(), true);
          assert.deepEqual(tabs.getState().spaces.map(space => space.id), ['default']);
          // A page out of view sleeps: its process goes, and picking it brings back its history and scroll position.
          const area = { x: 0, y: 80, width: 900, height: 600 };
          tabs.open('https://fixture.test/one');
          const sleepy = tabs.getState().activeTabId;
          tabs.mount(sleepy, area);
          await shown('https://fixture.test/one');
          await tabs.navigate(sleepy, 'https://fixture.test/long');
          const long = await shown('https://fixture.test/long');
          const stateBefore = long.navigationHistory.getEntryAtIndex(1).pageState;
          await long.executeJavaScript('window.scrollTo(0, 3000)');
          await until(() => long.navigationHistory.getEntryAtIndex(1).pageState !== stateBefore, 'the scroll position in the page state');
          tabs.hide();
          tabs.sleepUnused(Date.now() + 2 * 60 * 60_000);
          await until(() => long.isDestroyed(), 'the page to sleep');
          assert.equal(tabs.getState().tabs.find(tab => tab.id === sleepy).asleep, true);
          tabs.select(sleepy);
          tabs.mount(sleepy, area);
          const woken = await shown('https://fixture.test/long');
          await until(async () => await woken.executeJavaScript('window.scrollY') > 2000, 'the scroll position back');
          assert.deepEqual(woken.navigationHistory.getAllEntries().map(entry => entry.url), ['https://fixture.test/one', 'https://fixture.test/long']);
          assert.equal(woken.navigationHistory.canGoBack(), true);
          // Typing in a page keeps it awake until it loads a new page.
          woken.sendInputEvent({ type: 'char', keyCode: 'a' });
          tabs.hide();
          tabs.sleepUnused(Date.now() + 2 * 60 * 60_000);
          await new Promise(resolve => setTimeout(resolve, 300));
          assert.equal(woken.isDestroyed(), false);
          tabs.sleepUnused(Date.now() + 48 * 60 * 60_000);
          assert.deepEqual(tabs.getState().tabs.map(tab => tab.id), [sleepy], 'only the page with input survives two days away');
          assert.equal(woken.isDestroyed(), false);
          // Private pages share one session in memory: their cookie never reaches a normal page and is gone once the last one closes.
          require('electron').app.on('session-created', created => {
            if (!created.isPersistent()) created.protocol.handle('https', () => new Response('<!doctype html><title>Private</title>', { headers: { 'content-type': 'text/html' } }));
          });
          tabs.newPrivatePage();
          await tabs.navigate(tabs.getState().activeTabId, 'https://fixture.test/private-one');
          const privateOne = await shown('https://fixture.test/private-one');
          const firstSession = privateOne.session;
          assert.equal(firstSession.isPersistent(), false);
          await privateOne.executeJavaScript("document.cookie = 'who=private; path=/'");
          tabs.open('https://fixture.test/normal');
          const normal = await shown('https://fixture.test/normal');
          assert.equal(await normal.executeJavaScript('document.cookie'), 'who=work');
          tabs.newPrivatePage();
          await tabs.navigate(tabs.getState().activeTabId, 'https://fixture.test/private-two');
          assert.equal(await (await shown('https://fixture.test/private-two')).executeJavaScript('document.cookie'), 'who=private');
          tabs.closePrivatePages();
          await until(() => privateOne.isDestroyed(), 'the private pages to close');
          tabs.newPrivatePage();
          await tabs.navigate(tabs.getState().activeTabId, 'https://fixture.test/private-three');
          const privateThree = await shown('https://fixture.test/private-three');
          assert.notEqual(privateThree.session, firstSession);
          assert.equal(await privateThree.executeJavaScript('document.cookie'), '');
          assert.ok(!require('node:fs').readFileSync(${JSON.stringify(join(directory, 'tabs.json'))}, 'utf8').includes('private-'), 'no private page is saved');
          assert.ok(!tabs.recentPages().some(page => page.url.includes('private-')), 'no private page is in History');
          // A page pictured past the screen: the still picture runs 3 screens, and an area below the first crops from it.
          tabs.open('https://fixture.test/bands?code=secret', 'default');
          const bandsId = tabs.getState().activeTabId;
          tabs.mount(bandsId, { x: 0, y: 80, width: 900, height: 600 });
          await shown('https://fixture.test/bands?code=secret');
          const held = await tabs.holdPicture(bandsId);
          assert.deepEqual([held.screen > 500, held.height, held.picture.startsWith('data:image/jpeg;base64,')], [true, held.screen * 3, true]);
          const middle = png => {
            const image = require('electron').nativeImage.createFromBuffer(png);
            const { width, height } = image.getSize();
            const bitmap = image.toBitmap();
            const at = (Math.floor(height / 2) * width + Math.floor(width / 2)) * 4;
            return { rgb: [bitmap[at + 2], bitmap[at + 1], bitmap[at]], width, height };
          };
          tabs.pictureArea(bandsId, { x: 10, y: 1300, width: 50, height: 40 });
          const blue = tabs.takePageAttachment('picture');
          const blueMiddle = middle(blue.png);
          assert.ok(blueMiddle.rgb[2] > 200 && blueMiddle.rgb[0] < 60 && blueMiddle.rgb[1] < 60, 'the area below the first screen: ' + blueMiddle.rgb);
          assert.equal(Math.round(blueMiddle.width / blueMiddle.height * 10), 13);
          assert.deepEqual([blue.name, blue.url, blue.title], ['bands-3.png', 'https://fixture.test/bands', 'Bands · 3']);
          assert.equal(tabs.takePageAttachment('picture'), null);
          // The page menu hides the live page, and its item takes the picture then.
          tabs.unmount(bandsId);
          await tabs.holdPicture(bandsId);
          tabs.pictureArea(bandsId, { x: 10, y: 1300, width: 50, height: 40 });
          const hidden = middle(tabs.takePageAttachment('picture').png);
          assert.ok(hidden.rgb[2] > 200 && hidden.rgb[0] < 60, 'pictured while hidden: ' + hidden.rgb);
          tabs.mount(bandsId, { x: 0, y: 80, width: 900, height: 600 });
          await tabs.holdPicture(bandsId);
          tabs.pictureArea(bandsId, null);
          const screen = middle(tabs.takePageAttachment('picture').png);
          assert.ok(screen.rgb[0] > 200 && screen.rgb[1] < 60, 'the first screen is red: ' + screen.rgb);
          assert.equal(Math.round(screen.width / screen.height * 100), Math.round(held.width / held.screen * 100));
          // A page's whole text goes to a task, past Ask's cut; a sign-in page's never does.
          await tabs.navigate(bandsId, 'https://fixture.test/rawlog');
          await shown('https://fixture.test/rawlog');
          const read = await tabs.pageText(bandsId);
          const text = tabs.takePageAttachment('text');
          assert.ok(read.characters > 200000 && text.text.endsWith('step output line 5999'), 'the whole log: ' + read.characters);
          assert.deepEqual([read.name, text.name, text.url], ['fixture-test-rawlog.txt', 'fixture-test-rawlog.txt', 'https://fixture.test/rawlog']);
          await tabs.navigate(bandsId, 'https://fixture.test/account');
          await shown('https://fixture.test/account');
          await assert.rejects(tabs.pageText(bandsId), /Sign-in pages are never read/);
          assert.equal(tabs.takePageAttachment('text'), null);
          // A task gets the page's main part and the links in it and beside it, but none from the site's menu, bars and footer.
          await tabs.navigate(bandsId, 'https://fixture.test/limits?code=secret');
          const limitsPage = await shown('https://fixture.test/limits?code=secret');
          await tabs.pageText(bandsId);
          const wiki = tabs.takePageAttachment('text');
          assert.deepEqual([wiki.title, wiki.url], ['Upload limits', 'https://fixture.test/limits']);
          assert.ok(wiki.text.startsWith('Upload limits\\nana') && wiki.text.includes('nobody is told why') && wiki.text.endsWith('History'), wiki.text);
          assert.ok(!/Home|Spaces|Edit|Hidden|Invisible|Related|Imprint/.test(wiki.text), wiki.text);
          const wikiLinks = [['https://fixture.test/ana', 'ana'], ['https://demo.atlassian.net/browse/DEMO-7', 'Uploads fail over 10 MB'],
            ['https://github.com/owner/repo/issues/31', 'Blank error on a large upload'], ['https://fixture.test/pictured', 'The upload form'],
            ['https://fixture.test/long', 'word '.repeat(40).trimEnd()], ['https://fixture.test/history', 'History'], ['https://fixture.test/related', 'Related']];
          assert.deepEqual(wiki.links.map(link => [link.url, link.text]), wikiLinks);
          // Only a part that holds at least half of what the page shows stands for it.
          const textOf = async body => {
            await limitsPage.executeJavaScript('document.body.innerHTML = ' + JSON.stringify(body) + '; true');
            await tabs.pageText(bandsId);
            return tabs.takePageAttachment('text').text;
          };
          assert.equal(await textOf('<p>Menu</p><div role="main">The page</div>'), 'The page');
          assert.equal(await textOf('<p>Menu</p><article>The page</article><article hidden>Another page</article>'), 'The page');
          assert.equal(await textOf('<p>Menu</p><article>The page</article><article>Another page</article>'), 'Menu\\n\\nThe page\\nAnother page');
          assert.equal(await textOf('<p>All the words of the page</p><main>Loading</main>'), 'All the words of the page\\n\\nLoading');
          assert.equal(await textOf('<p>The page</p><main hidden>All the words of another page</main>'), 'The page');
          // ⌘K is the site's when it has a use for it, and opens Shifting's search otherwise.
          require('electron').ipcMain.on('browser:search', event => tabs.shortcutFrom(event, 'search'));
          require('electron').ipcMain.on('browser:address', event => tabs.shortcutFrom(event, 'address'));
          const searches = () => messages.filter(message => message.channel === 'inapp:search').length;
          // A page hears no keys until it has painted, so each press is repeated until something answers it.
          const pressSearch = () => {
            page.focus();
            for (const type of ['keyDown', 'keyUp']) page.sendInputEvent({ type, keyCode: 'K', modifiers: ['meta'] });
          };
          await tabs.navigate(bandsId, 'https://fixture.test/own-search');
          const page = await shown('https://fixture.test/own-search');
          // A native view in this transparent window can be treated as hidden and defer keyboard input.
          page.setBackgroundThrottling(false);
          await until(() => { pressSearch(); return page.getTitle() === 'Searching'; }, 'the site to use its shortcut');
          await tabs.navigate(bandsId, 'https://fixture.test/draft');
          await shown('https://fixture.test/draft');
          assert.equal(searches(), 0);
          const addresses = () => messages.filter(message => message.channel === 'inapp:address' && message.args[0] === bandsId).length;
          const pressI = () => {
            page.focus();
            for (const type of ['keyDown', 'char', 'keyUp']) page.sendInputEvent({ type, keyCode: 'i' });
          };
          await page.executeJavaScript('document.querySelector("textarea").focus()');
          await until(async () => { pressI(); return page.executeJavaScript('document.querySelector("textarea").value.includes("i")'); }, 'typing i in a website field');
          await until(() => { pressSearch(); return searches() > 0; }, 'the shortcut a page leaves alone');
          assert.equal(addresses(), 0, 'typing i leaves the address bar alone');
          await page.executeJavaScript('document.activeElement.blur()');
          await until(() => { pressI(); return addresses() > 0; }, 'i outside a website field selects the address');
          page.focus();
          for (const type of ['keyDown', 'keyUp']) page.sendInputEvent({ type, keyCode: 'T', modifiers: ['meta'] });
          await until(() => tabs.getState().activeTabId !== bandsId, '⌘T from the website');
          const blank = tabs.getState().activeTabId;
          assert.equal(tabs.getState().tabs.find(tab => tab.id === blank)?.url, '');
          tabs.select(bandsId);
          assert.ok(!tabs.getState().tabs.some(tab => tab.id === blank), 'returning to the website drops the blank page');
          const results = { drafts: true, find: true, newPages: true, picture: true, private: true, recent: true, reopen: true, search: true, sleep: true, spaces: true, text: true };
          require('node:fs').writeSync(1, JSON.stringify(results) + '\\n');
          tabs.releaseWindow();
          app.once('quit', (_event, code) => require('node:fs').writeSync(2, '\\n${exitMarker}' + code + '\\n'));
          app.exit(0);
        }
        catch (error) { console.error(error); app.exit(1); }
      });
    `);
    const environment = { ...process.env };
    delete environment.ELECTRON_RUN_AS_NODE;
    const executable = electron as unknown as string;
    const command = process.platform === 'linux' && !process.env.DISPLAY ? 'xvfb-run' : executable;
    const args = command === executable ? [script] : ['-a', executable, script];
    const running = promisify(execFile)(command, args, { env: environment, timeout, killSignal: 'SIGKILL' });
    const result = process.platform === 'darwin' ? await reapElectronAfterQuit(running, exitMarker, deadline(1000)) : await running;
    expect(JSON.parse(result.stdout.trim())).toEqual({ drafts: true, find: true, newPages: true, picture: true, private: true, recent: true, reopen: true, search: true, sleep: true, spaces: true, text: true });
  }
  finally { await rm(directory, { recursive: true, force: true }); }
}, deadline(70_000));

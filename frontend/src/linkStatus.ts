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
import { screen, WebContentsView, type BrowserWindow, type Rectangle } from 'electron';

const HEIGHT = 24;
const WIDTH = 560;

// A data page can't load the app's tokens, so its colors repeat the popover and muted tokens of each theme.
const PAGE = `<!doctype html><meta charset="utf-8"><style>
html, body { margin: 0; height: 100%; background: transparent; overflow: hidden; font: 12px -apple-system, system-ui, sans-serif; }
body { display: flex; align-items: flex-end; }
body.right { justify-content: flex-end; }
span { max-width: calc(100% - 18px); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; padding: 3px 8px;
  color: #52525b; background: #fff; border: 1px solid #e4e4e7; border-width: 1px 1px 0 0; border-radius: 0 6px 0 0; }
body.right span { border-width: 1px 0 0 1px; border-radius: 6px 0 0 0; }
@media (prefers-color-scheme: dark) { span { color: #a1a1aa; background: #18181b; border-color: #27272a; } }
</style><body><span></span>`;

/** Where a hovered link goes, at the bottom of the page: a small view above it, since the page draws above Shifting. */
export class LinkStatus {
  private view: WebContentsView | null = null;
  private ready: Promise<void> | null = null;
  private window: BrowserWindow | null = null;

  /** Shows the address at the bottom left of the page, or at the right while the pointer is near the left corner. */
  show(window: BrowserWindow, page: Rectangle, url: string): void {
    const view = this.ensure(window);
    const width = Math.min(WIDTH, Math.round(page.width / 2));
    const cursor = screen.getCursorScreenPoint();
    const content = window.getContentBounds();
    const nearLeft = cursor.x - content.x < page.x + width + 20 && cursor.y - content.y > page.y + page.height - 2 * HEIGHT;
    view.setBounds({ x: nearLeft ? page.x + page.width - width : page.x, y: page.y + page.height - HEIGHT, width, height: HEIGHT });
    // Adding a child again lifts it above the page, which may have been attached after it.
    window.contentView.addChildView(view);
    view.setVisible(true);
    const text = JSON.stringify(readable(url));
    void this.ready?.then(() => view.webContents.executeJavaScript(
      `document.body.className = ${nearLeft ? "'right'" : "''"}; document.querySelector('span').textContent = ${text};`, false)).catch(() => {});
  }

  hide(): void {
    if (this.view && !this.view.webContents.isDestroyed()) this.view.setVisible(false);
  }

  private ensure(window: BrowserWindow): WebContentsView {
    if (this.view && this.window === window && !this.view.webContents.isDestroyed()) return this.view;
    this.view = new WebContentsView({ webPreferences: { sandbox: true, contextIsolation: true, nodeIntegration: false, partition: 'link-status' } });
    this.view.setBackgroundColor('#00000000');
    this.window = window;
    this.ready = this.view.webContents.loadURL(`data:text/html;charset=utf-8,${encodeURIComponent(PAGE)}`).catch(() => {});
    return this.view;
  }
}

/** The address as people read it: spaces and accents shown, not escaped. */
function readable(url: string): string {
  try { return decodeURI(url); }
  catch { return url; }
}

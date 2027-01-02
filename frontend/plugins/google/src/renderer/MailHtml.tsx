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
import { useEffect, useMemo, useRef, useState } from 'react';

const QUOTES = '.gmail_quote, blockquote[type="cite"], .yahoo_quoted, #appendonsend, #divRplyFwdMsg';
const REMOVED = 'script, iframe, frame, object, embed, form, base, link, meta, noscript, input, button, textarea, select';

/** The mail's HTML with nothing that runs, loads a page, or submits; and whether it points at remote images or quotes history. */
export function cleanMail(html: string): { body: string; remoteImages: boolean; quotes: boolean } {
  const doc = new DOMParser().parseFromString(html, 'text/html');
  doc.querySelectorAll(REMOVED).forEach(node => node.remove());
  for (const element of doc.querySelectorAll('*')) {
    for (const attribute of [...element.attributes]) {
      if (/^on/i.test(attribute.name) || /^\s*javascript:/i.test(attribute.value)) element.removeAttribute(attribute.name);
    }
  }
  // Its words may name another address than it opens, and it opens beside the mail, never in its place.
  for (const link of doc.querySelectorAll('a, area')) {
    link.removeAttribute('target');
    const address = link.getAttribute('href') ?? link.getAttribute('xlink:href');
    if (address !== null) link.setAttribute('title', address);
  }
  const remoteImages = [...doc.querySelectorAll('img[src], [background]')]
    .some(node => /^\s*https?:/i.test(node.getAttribute('src') ?? node.getAttribute('background') ?? '')) || /url\(\s*['"]?https?:/i.test(html);
  const styles = [...doc.head.querySelectorAll('style')].map(style => style.outerHTML).join('');
  return { body: styles + doc.body.innerHTML, remoteImages, quotes: doc.querySelector(QUOTES) !== null };
}

const HIDDEN_IMAGE = '<span style="display:inline-flex;align-items:center;justify-content:center;min-width:120px;height:40px;padding:0 12px;'
  + 'border:1px dashed #d0d7de;border-radius:6px;color:#59636e;font-size:12px">Image hidden</span>';

/** The mail with each remote picture swapped for a placeholder, until the user shows images. */
function hideRemoteImages(body: string): string {
  const doc = new DOMParser().parseFromString(`<body>${body}</body>`, 'text/html');
  doc.querySelectorAll('img').forEach(image => {
    if (/^\s*https?:/i.test(image.getAttribute('src') ?? '')) image.outerHTML = HIDDEN_IMAGE;
  });
  return doc.body.innerHTML;
}

/**
 * HTML mail in a frame that runs no script and loads nothing but inline images until the user shows images. The parent reads its
 * height, which the sandbox allows only because no script runs inside. Links open through the app's browser.
 */
export default function MailHtml({ body, images, quoted }: { body: string; images: boolean; quoted: boolean }) {
  const frame = useRef<HTMLIFrameElement>(null);
  const [height, setHeight] = useState(160);
  const shown = useMemo(() => images ? body : hideRemoteImages(body), [body, images]);
  const page = useMemo(() => '<!doctype html><html><head><meta charset="utf-8">'
    + `<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; font-src data:; img-src data:${images ? ' https: http:' : ''}">`
    + '<base target="_blank"><style>html,body{margin:0;background:#fff}body{padding:20px 24px;color:#1f2328;font:14px/1.5 -apple-system,BlinkMacSystemFont,Helvetica,Arial,sans-serif;overflow-wrap:anywhere}'
    + `img{max-width:100%;height:auto}table{max-width:100%}pre{white-space:pre-wrap}${quoted ? '' : `${QUOTES}{display:none!important}`}</style></head>`
    + `<body>${shown}</body></html>`, [shown, images, quoted]);
  useEffect(() => {
    const element = frame.current;
    if (!element) return;
    let observer: ResizeObserver | null = null;
    const measure = () => {
      const inner = element.contentDocument?.documentElement;
      if (inner) setHeight(Math.max(48, Math.ceil(inner.scrollHeight)));
    };
    const loaded = () => {
      measure();
      observer?.disconnect();
      const inner = element.contentDocument?.body;
      if (inner) { observer = new ResizeObserver(measure); observer.observe(inner); }
    };
    element.addEventListener('load', loaded);
    return () => { element.removeEventListener('load', loaded); observer?.disconnect(); };
  }, [page]);
  return <iframe ref={frame} className="gw-html" title="Message" sandbox="allow-same-origin allow-popups allow-popups-to-escape-sandbox" srcDoc={page}
    style={{ height }} />;
}

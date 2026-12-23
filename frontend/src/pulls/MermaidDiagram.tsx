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
import { useEffect, useId, useState } from 'react';
import './MermaidDiagram.css';

// Mermaid's configuration is global; keep theme changes and rendering in the same queue.
let rendering = Promise.resolve();

type Diagram = { source: string; image?: string; width?: number; height?: number };

// Agents write ';' in sequence-diagram messages and notes, where Mermaid reads it as the end of a statement.
const escapeSequenceSemicolons = (source: string) => /^\s*sequenceDiagram\b/m.test(source)
  ? source.replace(/^([^:\n]*:)(.*)$/gm, (_, head: string, text: string) => head + text.replaceAll(';', '#59;'))
  : source;

/**
 * Whether a diagram may be drawn. Mermaid draws in the app's own page, so a picture in the source loads from the address its writer chose
 * and tells them who reads it, and a count that is too long keeps the window busy. Such a diagram stays code.
 */
export function mayBeDrawn(source: string): boolean {
  // Mermaid takes a directive out of the middle of a word, and a style or a setting may write a letter by its number: both hide what is there.
  if (/\S%%\{|\\[xu]?0*[2-7][\da-f]/i.test(source)) return false;
  const text = source.replace(/\\\s*/g, '').toLowerCase();
  const has = (...words: string[]) => words.every(word => text.includes(word));
  return !(/url\(|image-set\(|<[a-z][^\s/<>]*[\s/][^<>]*=/.test(text) || has('@{', 'img') || has('@{', 'icon') || has('sequencediagram', 'properties', 'icon')
    // Each block that stands in another doubles the time.
    || has('gantt', 'excludes') || has('block') && (/space:\d{3}/.test(text) || text.split(/\bblock\b/).length > 16));
}

/** The names of Mermaid's own settings that end up in a style, where a value could do more than its name says. */
const styleSettings = (settings: object): string[] => Object.entries(settings).flatMap(([name, value]) =>
  /fontFamily|(?<!multi)colou?r|fill|stroke$|css|themeVariables|htmlLabels|dompurify/i.test(name) ? name
    : value !== null && typeof value === 'object' ? styleSettings(value as object) : []);

export default function MermaidDiagram({ source }: { source: string }) {
  const id = `mermaid-${useId().replace(/[^a-zA-Z0-9-]/g, '')}`;
  const [diagram, setDiagram] = useState<Diagram>();

  useEffect(() => {
    if (!mayBeDrawn(source)) {
      setDiagram({ source });
      return;
    }
    let cancelled = false;
    let revision = 0;
    let drawnDark: boolean | undefined;
    const media = matchMedia('(prefers-color-scheme: dark)');
    const render = () => {
      const scheme = getComputedStyle(document.documentElement).colorScheme;
      const dark = scheme === 'dark' || (scheme !== 'light' && media.matches);
      // The root's style also carries layout variables, which Home's dock rewrites on every resize.
      if (dark === drawnDark) return;
      drawnDark = dark;
      const current = ++revision;
      rendering = rendering.then(async () => {
        if (cancelled || current !== revision) return;
        // Measure outside collapsed <details>, where SVG text otherwise has zero-sized bounds. Fixed, so the
        // diagram can't make the page scroll: a page scrollbar narrows the window for the length of the draw.
        // Transparent and inert, which no style inside it can undo.
        const host = document.createElement('div');
        host.style.cssText = 'position: fixed; top: 0; left: 0; opacity: 0;';
        host.inert = true;
        document.body.append(host);
        try {
          const { default: mermaid } = await import('mermaid');
          // Mermaid wraps an HTML label only when its measured width equals the limit exactly, which page zoom
          // breaks and clips long labels; SVG text labels wrap by their measured length instead.
          mermaid.initialize({ startOnLoad: false, securityLevel: 'strict', suppressErrorRendering: true, htmlLabels: false,
            theme: dark ? 'dark' : 'neutral', secure: styleSettings(mermaid.mermaidAPI.defaultConfig) });
          const draw = (text: string) => mermaid.render(id, text, host);
          const { svg } = await draw(source).catch((error: unknown) => {
            const escaped = escapeSequenceSemicolons(source);
            if (escaped === source) throw error;
            return draw(escaped);
          });
          const element = new DOMParser().parseFromString(svg, 'image/svg+xml').documentElement;
          const bounds = element.getAttribute('viewBox')?.split(/\s+/).map(Number);
          if (!cancelled && current === revision) setDiagram({ source,
            // An image keeps diagram links and embedded content inert in the app renderer.
            image: `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`,
            width: bounds?.[2], height: bounds?.[3] });
        }
        catch {
          if (!cancelled && current === revision) setDiagram({ source });
        }
        finally { host.remove(); }
      });
    };
    render();
    media.addEventListener('change', render);
    const observer = new MutationObserver(render);
    observer.observe(document.documentElement, { attributes: true, attributeFilter: ['style'] });
    return () => { cancelled = true; observer.disconnect(); media.removeEventListener('change', render); };
  }, [id, source]);

  const result = diagram?.source === source ? diagram : undefined;
  return <div className="md-mermaid">
    {result?.image
      ? <img src={result.image} width={result.width} height={result.height} alt="Mermaid diagram" />
      : <div className="md-code-block">
        <span role="status">{result ? 'Unable to render diagram' : 'Rendering diagram…'}</span>
        <pre><code>{source}</code></pre>
      </div>}
  </div>;
}

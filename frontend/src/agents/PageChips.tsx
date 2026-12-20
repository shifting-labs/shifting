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
import { FileText, Image } from 'lucide-react';
import { useState } from 'react';
import { ContextChip } from '../ContextChip';
import { pageDetail, savedPath, type PageBlock } from './pageBlocks';

/**
 * What web pages attached to a message, one chip each, in place of the lines the agent reads. A picture shows its thumbnail; a page's
 * text opens below the chips.
 */
export default function PageChips({ pages, thumbnail, onRemove, disabled = false }: {
  pages: PageBlock[];
  /** The picture attached under this name, as a URL. */
  thumbnail?: (name: string) => string | undefined;
  onRemove?: (page: PageBlock) => void;
  disabled?: boolean;
}) {
  const [open, setOpen] = useState<number | null>(null);
  if (pages.length === 0) return null;
  const shown = open === null ? undefined : pages[open];
  return (
    <div className="ctx-chips page-chips">
      {pages.map((page, index) => {
        const picture = page.kind === 'picture' ? thumbnail?.(page.name) : undefined;
        return <ContextChip key={`${index}:${page.source.length}`} name={page.title} detail={pageDetail(page)}
          icon={picture !== undefined ? <img className="page-chips__thumb" src={picture} alt="" />
            : page.kind === 'picture' ? <Image size={14} aria-hidden="true" /> : <FileText size={14} aria-hidden="true" />}
          title={savedPath(page) === null ? page.url : `${page.url}\nSaved as ${savedPath(page)}; the agent reads the parts it needs.`.trim()}
          open={page.kind === 'text' ? open === index : undefined}
          onOpen={page.kind === 'text' ? () => setOpen(current => current === index ? null : index) : undefined}
          removeLabel={`Leave out ${page.title}`}
          onRemove={onRemove === undefined || disabled ? undefined : () => { setOpen(null); onRemove(page); }} />;
      })}
      {shown?.kind === 'text' && <div className="page-chips__text" role="region" aria-label={`Text of ${shown.title}`}>
        <span className="page-chips__from">{shown.url}</span>
        <pre>{shown.text}</pre>
      </div>}
    </div>
  );
}

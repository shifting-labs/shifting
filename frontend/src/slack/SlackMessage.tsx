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
import { useEffect, useState, type ReactNode } from 'react';
import { Mention } from '@shifting/ui/slate';
import { FileText } from 'lucide-react';
import { ImageAttachment } from '../agents/ImageAttachment';
import { SlackCode, SlackText } from './slackText';
import { useSlackGroupWorkspaces } from './slackWorkspaces';
import '../css/agents.css';

type Inline = {
  type: string; text?: string; url?: string; name?: string; unicode?: string; user_id?: string; usergroup_id?: string; channel_id?: string; range?: string;
  fallback?: string; style?: { bold?: boolean; italic?: boolean; strike?: boolean; code?: boolean };
};
type Element = { type: string; elements?: (Inline | Element)[]; style?: string; indent?: number; offset?: number };
type SlackFile = { id?: string; name?: string; title?: string; mimetype?: string; filetype?: string; thumb_480?: string; thumb_360?: string; url_private?: string; permalink?: string };
type Attachment = {
  author_name?: string; title?: string; title_link?: string; text?: string; footer?: string; is_share?: boolean; service_name?: string; from_url?: string;
  message_blocks?: { message?: { blocks?: { type: string; elements?: Element[] }[] } }[]; files?: SlackFile[];
};
type Structure = { blocks?: { type: string; elements?: Element[] }[]; files?: SlackFile[]; attachments?: Attachment[]; names?: Record<string, string> };

/** Slack's structure, or nothing when it is missing or not what Slack sends. */
export function slackStructure(blocks: string | null | undefined): Structure | null {
  if (!blocks) return null;
  try {
    const parsed: unknown = JSON.parse(blocks);
    return parsed !== null && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed as Structure : null;
  }
  catch { return null; }
}

/** An emoji's own character from Slack's code points, such as 1f44d or 1f468-200d-1f4bb; a workspace's own emoji stays as its name. */
export function emoji(name: string | undefined, unicode: string | undefined): string {
  if (unicode !== undefined && /^[0-9a-f]{2,6}(-[0-9a-f]{2,6})*$/i.test(unicode)) return String.fromCodePoint(...unicode.split('-').map(point => parseInt(point, 16)));
  return `:${name ?? ''}:`;
}

function inline(element: Inline, index: number, names: Record<string, string>, me: string | null): ReactNode {
  const style = element.style ?? {};
  let node: ReactNode;
  switch (element.type) {
    case 'text': node = element.text ?? ''; break;
    case 'link': node = <a href={element.url} target="_blank" rel="noreferrer">{element.text || element.url}</a>; break;
    case 'emoji': node = emoji(element.name, element.unicode); break;
    case 'user': node = <Mention self={me !== null && element.user_id === me}>{names[element.user_id ?? ''] ?? 'someone'}</Mention>; break;
    case 'usergroup': node = <Mention>{names[element.usergroup_id ?? '']?.replace(/^@/, '') ?? 'group'}</Mention>; break;
    case 'channel': node = <Mention channel>{names[element.channel_id ?? ''] ?? 'channel'}</Mention>; break;
    case 'broadcast': node = <Mention>{element.range ?? 'here'}</Mention>; break;
    case 'date': node = element.fallback ?? ''; break;
    default: node = element.text ?? '';
  }
  if (style.code) node = <code>{node}</code>;
  if (style.bold) node = <strong>{node}</strong>;
  if (style.italic) node = <em>{node}</em>;
  if (style.strike) node = <s>{node}</s>;
  return <span key={index}>{node}</span>;
}

const inlines = (element: Element, names: Record<string, string>, me: string | null) => (element.elements ?? []).map((child, index) => inline(child as Inline, index, names, me));

/**
 * A section's words in paragraphs: Slack draws a blank line as a small gap, not an empty line, and shows no line break at a
 * section's start or end, such as the one that follows a list.
 */
export function sectionParagraphs(elements: Inline[]): Inline[][] {
  const paragraphs: Inline[][] = [[]];
  for (const element of elements) {
    if (element.type !== 'text' || element.text === undefined) {
      paragraphs[paragraphs.length - 1].push(element);
      continue;
    }
    element.text.split(/\n[ \t]*\n\s*/).forEach((text, at) => {
      if (at > 0) paragraphs.push([]);
      if (text !== '') paragraphs[paragraphs.length - 1].push({ ...element, text });
    });
  }
  return paragraphs.map(paragraph => paragraph.map((element, at) => {
    if (element.type !== 'text') return element;
    let text = element.text ?? '';
    if (at === 0) text = text.replace(/^\n+/, '');
    if (at === paragraph.length - 1) text = text.replace(/\n+$/, '');
    return { ...element, text };
  })).filter(paragraph => paragraph.some(element => element.type !== 'text' || element.text !== ''));
}

function richElement(element: Element, index: number, names: Record<string, string>, me: string | null): ReactNode {
  switch (element.type) {
    case 'rich_text_section': return sectionParagraphs((element.elements ?? []) as Inline[])
      .map((paragraph, at) => <p key={`${index}.${at}`}>{paragraph.map((child, place) => inline(child, place, names, me))}</p>);
    case 'rich_text_quote': return <blockquote key={index}>{inlines(element, names, me)}</blockquote>;
    case 'rich_text_preformatted': return <SlackCode key={index} text={(element.elements ?? []).map(child => (child as Inline).text ?? (child as Inline).url ?? '').join('')} />;
    case 'rich_text_list': {
      const items = (element.elements ?? []).map((item, at) => <li key={at}>{inlines(item as Element, names, me)}</li>);
      const indent = { marginLeft: `${(element.indent ?? 0) * 16}px` };
      return element.style === 'ordered'
        ? <ol key={index} start={(element.offset ?? 0) + 1} style={indent}>{items}</ol> : <ul key={index} style={indent}>{items}</ul>;
    }
    default: return null;
  }
}

const hasRich = (blocks: Structure['blocks']) => (blocks ?? []).some(block => block.type === 'rich_text');

/** Whether the words are emoji alone, which Slack draws large. */
function emojiOnly(elements: Element[]): boolean {
  const pieces = elements.flatMap(element => element.type === 'rich_text_section' ? element.elements ?? [] : [element]) as Inline[];
  return pieces.some(piece => piece.type === 'emoji') && pieces.every(piece => piece.type === 'emoji' || (piece.type === 'text' && (piece.text ?? '').trim() === ''));
}

/** Slack's rich text; a bot's message may have none, and shows its words instead. */
function RichText({ blocks, names, me }: { blocks: Structure['blocks']; names: Record<string, string>; me: string | null }) {
  const elements = (blocks ?? []).filter(block => block.type === 'rich_text').flatMap(block => block.elements ?? []);
  return <div className={`slack-text${emojiOnly(elements) ? ' is-jumbo' : ''}`}>{elements.map((element, index) => richElement(element, index, names, me))}</div>;
}

/** The site a link's preview is from, as Slack names it under the title. */
function site(attachment: Attachment): string | undefined {
  if (attachment.service_name !== undefined) return attachment.service_name;
  try { return new URL(attachment.from_url ?? attachment.title_link ?? '').hostname.replace(/^www\./, ''); }
  catch { return undefined; }
}

/** A picture from the message, opened with the Slack group's sign-in; it opens full size on a click. */
function Picture({ file }: { file: SlackFile }) {
  const thumb = file.thumb_480 ?? file.thumb_360 ?? file.url_private;
  const [url, setUrl] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    if (thumb === undefined) return;
    let live = true;
    let owned: string | null = null;
    window.bridge.getSlackGroupPicture(thumb).then(picture => {
      if (!live) return;
      owned = URL.createObjectURL(new Blob([picture.bytes], { type: picture.type }));
      setUrl(owned);
    }, () => { if (live) setFailed(true); });
    return () => {
      live = false;
      if (owned !== null) URL.revokeObjectURL(owned);
    };
  }, [thumb]);
  const name = file.title || file.name || 'Picture';
  if (failed || thumb === undefined) return <FileRow file={file} />;
  if (url === null) return <div className="slack-picture is-loading" aria-label={`Loading ${name}`} />;
  const full = file.url_private;
  return <div className="slack-picture">
    <ImageAttachment name={name} url={url} loadOriginal={full === undefined || full === thumb ? undefined
      : () => window.bridge.getSlackGroupPicture(full).then(picture => new Blob([picture.bytes], { type: picture.type }))} />
  </div>;
}

function FileRow({ file }: { file: SlackFile }) {
  const name = file.title || file.name || 'File';
  return <a className="slack-file" href={file.permalink} target="_blank" rel="noreferrer" title="Opens in Slack">
    <FileText size={16} aria-hidden="true" /><span className="slack-file__name">{name}</span>
    {file.filetype !== undefined && <span className="slack-cap">{file.filetype.toUpperCase()}</span>}
  </a>;
}

function Files({ files }: { files: SlackFile[] | undefined }) {
  if (!files?.length) return null;
  return <div className="slack-files">
    {files.map((file, index) => file.mimetype?.startsWith('image/') ? <Picture key={file.id ?? index} file={file} /> : <FileRow key={file.id ?? index} file={file} />)}
  </div>;
}

/** A forwarded message or a link's preview, under the message that carries it. */
function Attached({ attachment, names, me }: { attachment: Attachment; names: Record<string, string>; me: string | null }) {
  const blocks = attachment.message_blocks?.flatMap(entry => entry.message?.blocks ?? []);
  const head = attachment.author_name ?? attachment.title;
  // A link's preview is a box, as Slack draws it; a forwarded message keeps the rule on its left.
  const link = attachment.is_share !== true && blocks === undefined && attachment.title_link !== undefined;
  const from = link ? site(attachment) : undefined;
  return <div className={`slack-forward${link ? ' is-link' : ''}`}>
    {head !== undefined && <div className="slack-forward__head">
      {attachment.title_link !== undefined && attachment.author_name === undefined
        ? <a href={attachment.title_link} target="_blank" rel="noreferrer">{head}</a> : <span>{head}</span>}
      {attachment.is_share === true && <span className="slack-cap">Forwarded</span>}
    </div>}
    {from !== undefined && from !== head && <span className="slack-cap">{from}</span>}
    {hasRich(blocks) ? <RichText blocks={blocks} names={names} me={me} /> : attachment.text && <SlackText text={attachment.text} names={names} me={me} />}
    <Files files={attachment.files} />
    {attachment.footer !== undefined && <span className="slack-cap">{attachment.footer}</span>}
  </div>;
}

/**
 * A message as Slack laid it out: its rich text, forwards and link previews, pictures and files, from Slack's own structure when a
 * Slack group read it, else its words. A mention of `me`, the reader, is drawn as theirs.
 */
export function SlackMessage({ text, blocks, names: people, me = null }: { text: string; blocks?: string | null; names: Record<string, string>; me?: string | null }) {
  // The user's groups are named by the handles Slack gave the Slack group.
  const groups = useSlackGroupWorkspaces();
  const structure = slackStructure(blocks);
  const names = { ...Object.fromEntries(groups.flatMap(workspace => workspace.mentions.map(mention => [mention.id, mention.handle]))), ...structure?.names, ...people };
  if (structure === null) return <SlackText text={text} names={names} me={me} />;
  return <>
    {hasRich(structure.blocks) ? <RichText blocks={structure.blocks} names={names} me={me} /> : text.trim() !== '' && <SlackText text={text} names={names} me={me} />}
    {(structure.attachments ?? []).map((attachment, index) => <Attached key={index} attachment={attachment} names={names} me={me} />)}
    <Files files={structure.files} />
  </>;
}

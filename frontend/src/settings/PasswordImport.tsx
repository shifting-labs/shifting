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
import { Button } from '@shifting/ui/slate';
import { Compass, FileText, Info, Lock, Minus } from 'lucide-react';
import { useEffect, useState, type ReactNode } from 'react';
import type { BrowserPasswordImport, PasswordSource } from '../types';
import { Dialog } from './primitives';

type FileImport = { added: number; skipped: number; file: string };
type Step =
  | { kind: 'pick'; chosen: string | null }
  | { kind: 'ask'; source: PasswordSource; busy: boolean }
  | { kind: 'done'; result: BrowserPasswordImport }
  | { kind: 'denied'; source: PasswordSource; message: string }
  | { kind: 'safari' }
  | { kind: 'file'; result: FileImport };

const SAFARI = 'safari';
const FILE = 'file';

function message(cause: unknown): string {
  return cause instanceof Error ? cause.message.replace(/^Error invoking remote method '[^']+': (?:Error: )?/, '') : 'Unable to import passwords.';
}

function where(source: PasswordSource): string {
  if (!source.account) return 'Saved on this Mac';
  const account = source.id.startsWith('chrome/') || source.id.startsWith('chromium/') ? 'Google account' : source.id.startsWith('edge/') ? 'Microsoft account' : 'browser account';
  return `Saved on this Mac and in your ${account}`;
}

const browserOf = (source: PasswordSource) => source.name.split(' · ')[0];

function Source({ id, chosen, icon, name, detail, onChoose }: { id: string; chosen: string | null; icon: ReactNode; name: string; detail: string; onChoose: (id: string) => void }) {
  return <button type="button" role="radio" aria-checked={chosen === id} className={`pwimp-source${chosen === id ? ' is-on' : ''}`} onClick={() => onChoose(id)}>
    <span className="pwimp-radio" aria-hidden="true" />
    <span className="pwimp-tile" aria-hidden="true">{icon}</span>
    <span className="pwimp-text"><span>{name}</span><span className="pwimp-detail">{detail}</span></span>
  </button>;
}

function Line({ icon = <Minus size={14} />, children }: { icon?: ReactNode; children: ReactNode }) {
  return <div className="pwimp-line"><span aria-hidden="true">{icon}</span><span>{children}</span></div>;
}

const count = (n: number, one: string, many = `${one}s`) => `${n.toLocaleString('en-US')} ${n === 1 ? one : many}`;

/**
 * Settings → Browser → Passwords → Import from…: a Chrome-family profile on this Mac, read after macOS asks the user; Safari through
 * the Passwords app's export; or any CSV file, which Shifting then offers to move to the Trash.
 */
export default function PasswordImport({ onClose, onImported }: { onClose: () => void; onImported: () => void }) {
  const [sources, setSources] = useState<PasswordSource[] | null>(null);
  const [step, setStep] = useState<Step>({ kind: 'pick', chosen: null });
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let current = true;
    void window.bridge.listPasswordSources().then(found => { if (current) setSources(found); }, () => { if (current) setSources([]); });
    return () => { current = false; };
  }, []);

  const chooseFile = () => {
    setError(null);
    void window.bridge.importPasswords().then(result => {
      if (result === null) return;
      onImported();
      setStep({ kind: 'file', result });
    }, cause => setError(message(cause)));
  };
  const read = (source: PasswordSource) => {
    setError(null);
    setStep({ kind: 'ask', source, busy: true });
    void window.bridge.importBrowserPasswords(source.id).then(result => {
      onImported();
      setStep({ kind: 'done', result });
    }, cause => setStep({ kind: 'denied', source, message: message(cause) }));
  };
  const failure = error !== null && <div className="setw-error" role="alert">{error}</div>;

  if (step.kind === 'pick') {
    const choose = (chosen: string) => setStep({ kind: 'pick', chosen });
    const next = () => {
      const source = sources?.find(each => each.id === step.chosen);
      if (source !== undefined) setStep({ kind: 'ask', source, busy: false });
      else if (step.chosen === SAFARI) setStep({ kind: 'safari' });
      else if (step.chosen === FILE) chooseFile();
    };
    return <Dialog title="Import passwords" confirmLabel="Continue" confirmDisabled={step.chosen === null} onConfirm={next} onCancel={onClose}>
      <p className="pwimp-lede">Pick where your passwords are now. Shifting reads them on this Mac and keeps them encrypted here; nothing is sent anywhere.</p>
      <div className="pwimp-sources" role="radiogroup" aria-label="Import from">
        {sources === null ? <div className="pwimp-group" role="status">Looking for browsers on this Mac…</div>
          : sources.length > 0 && <div className="pwimp-group">Browsers on this Mac</div>}
        {sources?.map(source => <Source key={source.id} id={source.id} chosen={step.chosen} icon={browserOf(source).slice(0, 1)} name={source.name}
          detail={where(source)} onChoose={choose} />)}
        <div className="pwimp-group">Other places</div>
        <Source id={SAFARI} chosen={step.chosen} icon={<Compass size={16} />} name="Safari" detail="Apple Passwords: export a file, then pick it" onChoose={choose} />
        <Source id={FILE} chosen={step.chosen} icon={<FileText size={16} />} name="A CSV file…" detail="From 1Password, Firefox, Bitwarden or another app" onChoose={choose} />
      </div>
      {failure}
    </Dialog>;
  }

  if (step.kind === 'ask') {
    const browser = browserOf(step.source);
    return <Dialog title={`Import from ${step.source.name}`} confirmLabel={step.busy ? 'Waiting for macOS…' : 'Continue'} confirmDisabled={step.busy}
      cancelLabel={step.busy ? null : 'Back'} onConfirm={() => read(step.source)}
      // While macOS's prompt is up the import is under way, so closing waits for its answer.
      onCancel={() => { if (!step.busy) setStep({ kind: 'pick', chosen: step.source.id }); }}>
      <p className="pwimp-lede">{browser} locks its passwords with a key in your Keychain, so macOS asks before Shifting can read it. It looks like this:</p>
      <div className="pwimp-os">
        <span className="pwimp-lock" aria-hidden="true"><Lock size={16} /></span>
        <div className="pwimp-os-body">
          <span className="pwimp-tag">macOS, its own window</span>
          <div><b>Shifting</b> wants to use your confidential information stored in “{browser} Safe Storage” in your keychain.</div>
          <div className="pwimp-os-field">Password</div>
          <div className="pwimp-os-buttons"><span>Always Allow</span><span>Deny</span><span className="is-default">Allow</span></div>
        </div>
      </div>
      <ol className="pwimp-steps">
        <li><span className="pwimp-num">1</span>Type your Mac password.</li>
        <li><span className="pwimp-num">2</span>Click Allow. One import needs it once.</li>
      </ol>
    </Dialog>;
  }

  if (step.kind === 'done') {
    const { result } = step;
    return <Dialog title="Passwords imported" confirmLabel="Done" cancelLabel={null} onConfirm={onClose} onCancel={onClose}>
      <div className="pwimp-big">{result.added.toLocaleString('en-US')} added from {result.name}</div>
      <div className="pwimp-lines">
        {result.already > 0 && <Line>{result.already.toLocaleString('en-US')} already in Shifting: Shifting’s copy kept.</Line>}
        {result.notHttps > 0 && <Line>{result.notHttps.toLocaleString('en-US')} not on https: skipped, as Shifting fills only https sites.</Line>}
        {result.unreadable > 0 && <Line icon={<Info size={14} />}>{count(result.unreadable, 'password')} couldn’t be read: {result.name.split(' · ')[0]} stored them in a way Shifting doesn’t know yet. For these, export a CSV from the browser and import it.</Line>}
      </div>
      <p className="pwimp-lede">They’re in Saved passwords, filled after Touch ID or your Mac password.</p>
    </Dialog>;
  }

  if (step.kind === 'denied') {
    return <Dialog title={`${browserOf(step.source)}’s passwords weren’t read`} confirmLabel="Try again" onConfirm={() => setStep({ kind: 'ask', source: step.source, busy: false })}
      onCancel={onClose} destructive={<Button variant="outline" type="button" className="setw-btn" onClick={chooseFile}>Choose a CSV…</Button>}>
      <p>{step.message}</p>
      <p className="pwimp-lede">Try again and click Allow, or export a CSV from {browserOf(step.source)} and choose it.</p>
      {failure}
    </Dialog>;
  }

  if (step.kind === 'safari') {
    return <Dialog title="Import from Safari" confirmLabel="Choose file…" onConfirm={chooseFile} onCancel={onClose}>
      <p className="pwimp-lede">Safari’s passwords live in the Passwords app, and Apple lets no other app read them. So it takes a file:</p>
      <ol className="pwimp-steps">
        <li><span className="pwimp-num">1</span><span className="pwimp-step">Open the Passwords app.
          <Button variant="outline" type="button" className="setw-btn" onClick={() => { void window.bridge.openApplePasswords().catch(cause => setError(message(cause))); }}>Open Passwords</Button></span></li>
        <li><span className="pwimp-num">2</span>In Passwords, choose File → Export All Passwords…, and save the file.</li>
        <li><span className="pwimp-num">3</span>Choose the file you saved.</li>
      </ol>
      <p className="pwimp-lede">The file holds every password in plain text. After the import, Shifting offers to move it to the Trash.</p>
      {failure}
    </Dialog>;
  }

  const { result } = step;
  return <Dialog title="Passwords imported" confirmLabel="Move to Trash" cancelLabel="Keep the file"
    onConfirm={() => { void window.bridge.trashImportedPasswordFile().then(onClose, cause => setError(message(cause))); }} onCancel={onClose}>
    <div className="pwimp-big">{result.added.toLocaleString('en-US')} added from {result.file}</div>
    {result.skipped > 0 && <div className="pwimp-lines"><Line>{result.skipped.toLocaleString('en-US')} skipped: already in Shifting, or not on https.</Line></div>}
    <div className="pwimp-notice"><span className="pwimp-notice-icon" aria-hidden="true"><Info size={14} /></span>
      <span>{result.file} still holds every password in plain text.</span></div>
    {failure}
  </Dialog>;
}

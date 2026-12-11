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
import { Laptop } from 'lucide-react';
import { useState } from 'react';
import { WindowControls } from './AppSidebar';
import { CloudMark } from './CloudMark';
import { errorMessage } from './errorMessage';
import './css/settings-window.css';
import './onboarding/setup.css';

type Place = 'mac' | 'host';

/** Shifting's first start: where this computer's work runs. Nothing runs until its person chooses, and choosing starts the app again that way. */
export default function WorkChoice() {
  const [choosing, setChoosing] = useState<Place | null>(null);
  const [error, setError] = useState<string | null>(null);
  const choose = (where: Place) => {
    setChoosing(where);
    setError(null);
    window.bridge.chooseWork(where).catch(failure => { setChoosing(null); setError(errorMessage(failure)); });
  };
  return <div className="setup-shell">
    <aside className="setup-sidebar">
      <WindowControls />
      <div className="setup-brand">Shifting<span>Your work, together.</span></div>
      <p>You can change this any time in Settings › General.</p>
    </aside>
    <main className="setup-main">
      <header><span className="setup-eyebrow">WELCOME</span><h1>Where should your work run?</h1>
        <p>Your pull requests, tasks and settings live where the work runs. Shifting looks the same either way.</p></header>
      {error !== null && <div className="setup-error" role="alert">{error}</div>}
      <div className="setup-body work-choice">
        <section className="work-choice__card" aria-label="On this Mac">
          <span className="setw-tile"><Laptop size={16} strokeWidth={1.7} aria-hidden="true" /></span>
          <h2>On this Mac</h2>
          <p>Tasks run here, with your code and agents on this Mac.</p>
          <p className="work-choice__more">Shifting downloads its engine first: Java and the backend, about 140 MB. Codex and the editor come the first time you use them.</p>
          <Button type="button" className="setw-btn-primary" disabled={choosing !== null} onClick={() => choose('mac')}>Use this Mac</Button>
        </section>
        <section className="work-choice__card" aria-label="On your Cloud host">
          <CloudMark size={32} />
          <h2>On your Cloud host</h2>
          <p>Your own server runs tasks, even while this Mac sleeps.</p>
          <p className="work-choice__more">This Mac keeps only its keys, so there’s nothing more to download. You join your account next.</p>
          <Button variant="outline" type="button" className="setw-btn" disabled={choosing !== null} onClick={() => choose('host')}>Use my Cloud host</Button>
        </section>
      </div>
    </main>
  </div>;
}

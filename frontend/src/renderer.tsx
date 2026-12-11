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

// First, so it runs before React loads.
import './reactRenderLog';
// Before React, so nothing is drawn without its theme and later theme listeners see the new one.
import './slateTheme';
import { createRoot } from 'react-dom/client';
import App from './App';
import ClientGate from './ClientGate';
import GettingReady from './GettingReady';
import WorkChoice from './WorkChoice';
import './index.css';
import './scrollbarFade';

const container = document.getElementById('root');
if (!container) {
    throw new Error('Root element not found');
}

// Decorative motion pauses while another app has focus; nobody is watching it, and the compositor still draws every frame.
const focused = () => document.documentElement.classList.toggle('is-app-blurred', !document.hasFocus());
window.addEventListener('focus', focused);
window.addEventListener('blur', focused);
focused();

// Linux's title bar has the window's buttons, so the page leaves out its own.
document.documentElement.classList.toggle('has-title-bar', window.bridge.titleBar);

const root = createRoot(container);

// Text laid out before Geist loads would reflow when it arrives and move what is being read.
// A first start asks where work runs; a client of your account shows the app once it's in, onto its Cloud host.
void Promise.allSettled([...document.fonts].map(font => font.load())).then(() => root.render(window.bridge.firstStart ? <WorkChoice />
  : window.bridge.gettingReady ? <GettingReady /> : window.bridge.clientLink ? <ClientGate><App /></ClientGate> : <App />));

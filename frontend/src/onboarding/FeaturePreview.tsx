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
import { useState } from 'react';
import { Play, Pause } from 'lucide-react';
import development from '../../../website/dist/assets/app-development.jpg';
import assistant from '../../../website/dist/assets/app-assistant.jpg';
import review from '../../../website/dist/assets/app-ask-agent.jpg';
import developmentLight from './assets/development-light.jpg';
import assistantLight from './assets/assistant-light.jpg';
import reviewLight from './assets/review-light.jpg';

export type PreviewFeature = 'development' | 'automation' | 'assistant';
const CAPTIONS: Record<PreviewFeature, string> = {
  development: 'Ask for a change, follow the agent, and inspect the result beside your conversation.',
  automation: 'Choose how far changes go on their own, from a local commit to a merged pull request.',
  assistant: 'Ask about your day and see tasks that need a decision in one place.',
};

export default function FeaturePreview({ feature }: { feature: PreviewFeature }) {
  const [playing, setPlaying] = useState(() => !window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  return <figure className={`setup-preview${playing ? ' is-playing' : ''}`}>
    <div className="setup-preview-bar"><span><i /><i /><i /></span><span>Shifting · example workspace</span></div>
    <picture>
      <source media="(prefers-color-scheme: dark)" srcSet={feature === 'assistant' ? assistant : feature === 'automation' ? review : development} />
      <img src={feature === 'assistant' ? assistantLight : feature === 'automation' ? reviewLight : developmentLight}
        alt={feature === 'assistant' ? 'The Assistant’s bar with an answer and a task it started' : feature === 'automation' ? 'Private agent discussion beside a pull-request review comment' : 'Agent conversation beside the code changes it made'} />
    </picture>
    {feature === 'automation' && <div className="setup-preview-sequence" aria-label="Automation stages">
      <span>Commit</span><span>Draft PR</span><span>CI fix</span><span>Review fix</span><span>Merge</span>
    </div>}
    <figcaption><span>{CAPTIONS[feature]}</span><button type="button" aria-pressed={playing} onClick={() => setPlaying(value => !value)}>
      {playing ? <Pause size={14} /> : <Play size={14} />}{playing ? 'Pause preview' : 'Play preview'}
    </button></figcaption>
  </figure>;
}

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
import { describe, expect, it } from 'vitest';
import { slackBlocks, slackPieces } from './slackText';

describe('slackPieces', () => {
  it('names mentions, channels, groups and links', () => {
    expect(slackPieces('<@U0SAM|sam> and <@U0PRIYA> in <#C0REL|release> ping <!subteam^S0P|@platform-team> or <!here>', { U0PRIYA: 'Priya' })).toEqual([
      { kind: 'mention', text: '@sam' }, { kind: 'text', text: ' and ' }, { kind: 'mention', text: '@Priya' }, { kind: 'text', text: ' in ' },
      { kind: 'mention', text: '#release' }, { kind: 'text', text: ' ping ' }, { kind: 'mention', text: '@platform-team' }, { kind: 'text', text: ' or ' },
      { kind: 'mention', text: '@here' },
    ]);
    expect(slackPieces('see <https://example.com/doc|the doc> or <https://example.com/a?b=1&amp;c=2>')).toEqual([
      { kind: 'text', text: 'see ' }, { kind: 'link', url: 'https://example.com/doc', text: 'the doc' }, { kind: 'text', text: ' or ' },
      { kind: 'link', url: 'https://example.com/a?b=1&c=2', text: 'https://example.com/a?b=1&c=2' },
    ]);
    // The reader's own mention is marked, so it can be drawn as theirs.
    expect(slackPieces('<@U0SAM> and <@U0PRIYA>', { U0SAM: 'sam' }, 'U0SAM')).toEqual([
      { kind: 'mention', text: '@sam', self: true }, { kind: 'text', text: ' and ' }, { kind: 'mention', text: '@U0PRIYA' },
    ]);
  });

  it('keeps one weight and decodes what Slack escaped', () => {
    expect(slackPieces('*urgent* fix for _4.12_ &lt;tag&gt; `a &amp; b`')).toEqual([
      { kind: 'text', text: 'urgent fix for 4.12 <tag> ' }, { kind: 'code', text: 'a & b' },
    ]);
    expect(slackPieces('<mailto:x@example.com|x>')).toEqual([{ kind: 'text', text: '<mailto:x@example.com|x>' }]);
  });
});

describe('slackBlocks', () => {
  it('splits paragraphs, quotes and fenced code', () => {
    expect(slackBlocks('Repro:\n```\nSELECT 1;\n-- hangs\n```\n&gt; from the drill\nCan someone own this?')).toEqual([
      { kind: 'paragraph', pieces: [{ kind: 'text', text: 'Repro:' }] },
      { kind: 'pre', text: 'SELECT 1;\n-- hangs' },
      { kind: 'quote', pieces: [{ kind: 'text', text: 'from the drill' }] },
      { kind: 'paragraph', pieces: [{ kind: 'text', text: 'Can someone own this?' }] },
    ]);
  });
});

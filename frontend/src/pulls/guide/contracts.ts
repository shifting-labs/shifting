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
import type { CaptionTranslation } from '../../dictation/contracts';
import { count, list, object, oneOf, optionalCount, optionalText, text } from '../wireParse';

export type GuideSubject = { workspaceId: string; repo: string; number: number; head: string };

/** Scene and cue identify a particular diagram. A question can further identify an object or line in one of its sources. */
export type GuideMoment = {
  scene: string;
  cue: string;
  progress: number;
  selected?: string;
  source?: string;
  line?: number;
  choice?: string;
};

export type GuideRequest = { requestId: string; version: number } & (
  | { action: 'open' }
  | { action: 'teach'; chapter: string }
  | { action: 'ask'; question: string; thread?: string; moment: GuideMoment }
);
export type GuideNote = { text: string; moment: GuideMoment };
export type GuideRecall = { version: number; recall: string; moment?: GuideMoment; notes?: GuideNote[] };

export type GuideBridge = {
  translateGuideCaptions: (from: string, to: string, captions: string[]) => Promise<CaptionTranslation>;
  downloadGuideTranslation: (from: string, to: string) => Promise<void>;
  getGuide: (subject: GuideSubject) => Promise<GuideView>;
  /** Starts a job, a question with the files added to it. Read again while running holds the request ID. */
  startGuide: (subject: GuideSubject, request: GuideRequest, files?: { id: string; title: string }[]) => Promise<GuideView>;
  stopGuide: (subject: GuideSubject, requestId: string) => Promise<GuideView>;
  saveGuideRecall: (subject: GuideSubject, memory: GuideRecall) => Promise<GuideView>;
};

export type GuideView = {
  version: number;
  lesson: GuideLesson | null;
  running: string | null;
  failure: string | null;
};

export type GuideLesson = {
  head: string;
  base: string | null;
  question: string;
  chapters: { key: string; title: string }[];
  scenes: GuideScene[];
  evidence: { id: string; kind: string; path: string; startLine: number; endLine: number; excerpt: string }[];
  gaps: string[];
  exchanges: GuideExchange[];
  notes: GuideNote[];
  recall: string;
  moment: GuideMoment | null;
  /** What the user kept in the guide of an earlier revision, until they take it up here. */
  earlier: { head: string; recall: string; notes: string[] } | null;
};

export type GuideScene = {
  key: string;
  title: string;
  layout: 'flow' | 'comparison' | 'sequence';
  nodes: { id: string; role: 'input' | 'step' | 'decision' | 'output' | 'check'; label: string }[];
  cues: GuideCue[];
};

export type GuideCue = {
  id: string;
  /** A few words that name the idea; null in a guide written before ideas had one. */
  title: string | null;
  caption: string;
  basis: 'author' | 'code' | 'test-source' | 'example' | 'counterfactual' | 'opinion';
  sources: string[];
  values: { node: string; text: string }[];
  edges: { id: string; from: string; to: string; label?: string }[];
  focus: string[];
  travel: string[];
  predict?: { question: string; choices: { id: string; label: string; feedback: string }[]; expected: string };
};

export type GuideExchange = {
  id: string;
  thread: string;
  moment: GuideMoment;
  question: string;
  answer: string;
  action: 'answer' | 'replay' | 'detour';
  sources: string[];
  focus: string[];
  scene: GuideScene | null;
  takeaway: string;
};

function strings(value: unknown, what: string): string[] {
  return list(value, what, entry => text(entry, what));
}

function parseMoment(value: unknown): GuideMoment {
  const moment = object(value, 'guide moment');
  const progress = count(moment.progress, 'guide progress');
  if (progress < 0 || progress > 1) throw new Error('Malformed guide progress');
  return {
    scene: text(moment.scene, 'guide scene'), cue: text(moment.cue, 'guide cue'), progress,
    selected: optionalText(moment.selected, 'guide selection') ?? undefined, source: optionalText(moment.source, 'guide source') ?? undefined,
    line: optionalCount(moment.line, 'guide line') ?? undefined, choice: optionalText(moment.choice, 'guide choice') ?? undefined,
  };
}

// A composer can hold private notes and unfinished drafts. Serialize only the fields of the chosen operation.
export function guideRequest(request: GuideRequest): GuideRequest {
  const { requestId, version, action } = request;
  switch (action) {
    case 'open': return { requestId, version, action };
    case 'teach': return { requestId, version, action, chapter: request.chapter };
    case 'ask': return { requestId, version, action, question: request.question, thread: request.thread, moment: parseMoment(request.moment) };
    default: throw new Error('Unknown guide action');
  }
}

function parseNote(value: unknown): GuideNote {
  const note = object(value, 'guide note');
  return { text: text(note.text, 'private note'), moment: parseMoment(note.moment) };
}

export function guideRecall({ version, recall, moment, notes }: GuideRecall): GuideRecall {
  return { version, recall, moment: moment == null ? undefined : parseMoment(moment), notes: notes?.map(parseNote) };
}

function parseCue(value: unknown): GuideCue {
  const cue = object(value, 'guide cue');
  const gate = cue.predict == null ? null : object(cue.predict, 'prediction');
  return {
    id: text(cue.id, 'cue id'), title: optionalText(cue.title, 'cue title'), caption: text(cue.caption, 'cue caption'),
    basis: oneOf(cue.basis, ['author', 'code', 'test-source', 'example', 'counterfactual', 'opinion'] as const, 'cue basis'),
    sources: strings(cue.sources, 'cue sources'), focus: strings(cue.focus, 'cue focus'), travel: strings(cue.travel, 'cue motion'),
    values: list(cue.values, 'cue values', entry => {
      const item = object(entry, 'cue value');
      return { node: text(item.node, 'value node'), text: text(item.text, 'value text') };
    }),
    edges: list(cue.edges, 'cue edges', entry => {
      const edge = object(entry, 'cue edge');
      return { id: text(edge.id, 'edge id'), from: text(edge.from, 'edge start'), to: text(edge.to, 'edge end'), label: optionalText(edge.label, 'edge label') ?? undefined };
    }),
    predict: gate === null ? undefined : {
      question: text(gate.question, 'prediction question'), expected: text(gate.expected, 'expected answer'),
      choices: list(gate.choices, 'prediction choices', entry => {
        const item = object(entry, 'prediction choice');
        return { id: text(item.id, 'choice id'), label: text(item.label, 'choice label'), feedback: text(item.feedback, 'choice feedback') };
      }),
    },
  };
}

function parseScene(value: unknown): GuideScene {
  const scene = object(value, 'guide scene');
  const cues = list(scene.cues, 'scene cues', parseCue);
  if (cues.length === 0) throw new Error('Empty guide scene');
  return {
    key: text(scene.key, 'scene key'), title: text(scene.title, 'scene title'), cues,
    layout: oneOf(scene.layout, ['flow', 'comparison', 'sequence'] as const, 'scene layout'),
    nodes: list(scene.nodes, 'scene nodes', entry => {
      const node = object(entry, 'scene node');
      return { id: text(node.id, 'node id'), label: text(node.label, 'node label'), role: oneOf(node.role, ['input', 'step', 'decision', 'output', 'check'] as const, 'node role') };
    }),
  };
}

function parseExchange(value: unknown): GuideExchange {
  const exchange = object(value, 'guide exchange');
  const action = oneOf(exchange.action, ['answer', 'replay', 'detour'] as const, 'guide reply action');
  return {
    id: text(exchange.id, 'guide request'), thread: text(exchange.thread, 'guide thread'), moment: parseMoment(exchange.moment), action,
    question: text(exchange.question, 'guide question'), answer: text(exchange.answer, 'guide answer'), takeaway: text(exchange.takeaway, 'guide takeaway'),
    sources: strings(exchange.sources, 'answer sources'), focus: strings(exchange.focus, 'answer focus'),
    scene: action === 'detour' ? parseScene(exchange.scene) : null,
  };
}

function parseLesson(value: unknown): GuideLesson {
  const lesson = object(value, 'guide lesson');
  const earlier = lesson.earlier == null ? null : object(lesson.earlier, 'earlier guide');
  const scenes = list(lesson.scenes, 'guide scenes', parseScene);
  if (scenes.length === 0) throw new Error('Empty guide lesson');
  return {
    head: text(lesson.head, 'guide head'), base: optionalText(lesson.base, 'guide base'), question: text(lesson.question, 'guide question'),
    chapters: list(lesson.chapters, 'guide chapters', entry => {
      const chapter = object(entry, 'guide chapter');
      return { key: text(chapter.key, 'chapter key'), title: text(chapter.title, 'chapter title') };
    }),
    scenes,
    evidence: list(lesson.evidence, 'guide evidence', entry => {
      const item = object(entry, 'guide source');
      return {
        id: text(item.id, 'source id'), kind: text(item.kind, 'source kind'), path: text(item.path, 'source path'),
        startLine: count(item.startLine, 'source start'), endLine: count(item.endLine, 'source end'), excerpt: text(item.excerpt, 'source excerpt'),
      };
    }),
    gaps: strings(lesson.gaps, 'guide gaps'), exchanges: list(lesson.exchanges, 'guide exchanges', parseExchange),
    notes: list(lesson.notes, 'guide notes', parseNote),
    recall: text(lesson.recall, 'guide recall'), moment: lesson.moment == null ? null : parseMoment(lesson.moment),
    earlier: earlier === null ? null : {
      head: text(earlier.head, 'earlier head'), recall: text(earlier.recall, 'earlier recall'), notes: strings(earlier.notes, 'earlier notes'),
    },
  };
}

export function parseGuideView(value: unknown): GuideView {
  const view = object(value, 'guide');
  return {
    version: count(view.version, 'guide version'), lesson: view.lesson == null ? null : parseLesson(view.lesson),
    running: optionalText(view.running, 'running guide request'), failure: optionalText(view.failure, 'guide failure'),
  };
}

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
import { ArrowRight, Circle, CircleCheck, Columns2, Diamond, Layers, Square } from 'lucide-react';
import { Fragment, useId, useMemo, type CSSProperties } from 'react';
import type { GuideCue, GuideScene } from './contracts';
import { comparedExamples, diagramGroups, diagramPath } from './diagramLayout';
import { guideFrame, type GuidePlayer } from './player';
import './GuideDiagram.css';

type DiagramProps = {
  player: GuidePlayer;
  voice: boolean;
  counts: ReadonlyMap<string, number>;
  /** Without it the figure can be looked at and not asked about. */
  onSelect?: (id: string) => void;
  /** One of a comparison's two examples, when each has a place of its own. */
  part?: number;
};

const icons = { input: Circle, step: Layers, decision: Diamond, check: CircleCheck, output: Columns2 };

// Prefer word boundaries inside long identifiers to clipping or breaking a symbol mid-word.
function breakable(text: string) {
  return text.split(/(?<=[a-z])(?=[A-Z])|(?<=[_.])(?=[a-zA-Z])/).map((part, i) =>
    <Fragment key={i}>{i > 0 && <wbr />}{part}</Fragment>);
}

const between = (edge: GuideCue['edges'][number]) => edge.from + ':' + edge.to;

export default function GuideDiagram({ player, voice, counts, onSelect, part }: DiagramProps) {
  const { scene, replay } = player;
  const { cue, focus, travel, previous, motion } = guideFrame(player, voice);
  const groups = useMemo(() => part === undefined ? diagramGroups(scene) : comparedExamples(scene)?.slice(part, part + 1) ?? null, [scene, part]);
  const drawn = new Set(groups?.flat(2).map(node => node.id));
  const edges = groups ? cue.edges.filter(edge => drawn.has(edge.from)) : cue.edges;
  // By what it connects: an idea may give an arrow of the one before it another id.
  const paths = useMemo(() => [...new Set(scene.cues.flatMap(step => step.edges.map(between)))], [scene]);
  const group = useId();
  const active = (id: string) => focus.includes(id) || travel.includes(id);
  const controls = (id: string, label: string) => ({
    'data-object': id,
    'data-active': active(id) || undefined,
    'data-dim': replay && !active(id) || undefined,
    'aria-label': label + (counts.has(id) ? `, ${counts.get(id)} questions` : ''),
    'aria-pressed': player.anchor.selected === id,
    disabled: !onSelect,
    onClick: () => onSelect?.(id),
  });
  const badge = (id: string) => counts.has(id) && <span className="gd-questions">{counts.get(id)}</span>;
  const nodeButton = (node: GuideScene['nodes'][number]) => {
    const { id, label, role } = node;
    const Icon = role === 'input' && scene.nodes.find(item => item.role === role) !== node ? Square : icons[role];
    const value = cue.values.find(item => item.node === id)?.text;
    const old = previous?.values.find(item => item.node === id)?.text;
    const arriving = !replay && motion < 1 && value !== old && cue.edges.some(edge => edge.to === id && travel.includes(edge.id));
    const dimmed = value === undefined && !active(id) && !cue.edges.some(edge => edge.from === id || edge.to === id);
    const text = arriving && old && motion < 0.75 ? old : value;
    return <button type="button" className="gd-node" key={id} {...controls(id, `${label} (${id})${text ? ' · ' + text : ''}`)}
      data-pending={dimmed || undefined} title={onSelect && `Ask about ${label}`}>
      <span className="gd-id"><Icon size={14} aria-hidden="true" />{id}</span>
      <span className="gd-name">{breakable(label)}</span>
      {text && <span className="gd-value" style={arriving && text === value ? { opacity: 0.5 + 0.5 * motion } : undefined}>{breakable(text)}</span>}
      {badge(id)}
    </button>;
  };

  const arrowName = (edge: GuideCue['edges'][number]) => `Arrow from ${edge.from} to ${edge.to}${edge.label ? ' · ' + edge.label : ''}`;
  const graph = (layers: GuideScene['nodes'][]) => layers.map((layer, index) => {
    const next = layers[index + 1];
    return <Fragment key={layer[0].id}>
      <div className="gd-layer">{layer.map(nodeButton)}</div>
      {next && <div className="gd-paths" data-crossing={layer.length === 2 && next.length === 2 || undefined}>
        {cue.edges.map(edge => {
          if (!layer.some(node => node.id === edge.from)) return null;
          const path = diagramPath(layer, next, edge, motion);
          const moving = travel.includes(edge.id) && motion < 1;
          const style = {
            '--end': path.end + '%', '--handle-x': path.handleX + '%', '--handle-y': path.handleY + '%',
            '--marker-x': motion * 100 + '%', '--marker-y': path.marker + '%',
          } as CSSProperties;
          return <button key={edge.id} type="button" className="gd-path" id={group + edge.id}
            {...controls(edge.id, arrowName(edge))} title={arrowName(edge)} style={style}>
            <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
              <path d={path.d} vectorEffect="non-scaling-stroke" />
              <path className="gd-hit" d={path.d} vectorEffect="non-scaling-stroke" />
            </svg>
            <span className="gd-tip" />
            <span className="gd-handle">{paths.indexOf(between(edge)) + 1}{badge(edge.id)}</span>
            {moving && <span className="gd-marker" />}
          </button>;
        })}
      </div>}
    </Fragment>;
  });

  return <div className="guide-diagram" role="group" aria-label={scene.title} data-hypothesis={cue.basis === 'counterfactual' || undefined}>
    {groups ? <div className={groups.length === 2 ? 'gd-pair' : undefined}>
      {groups.map(layers => <div key={layers[0][0].id} className="gd-graph" data-depth={layers.length}>{graph(layers)}</div>)}
    </div> : <div className="gd-grid">{scene.nodes.map(nodeButton)}</div>}
    {edges.length > 0 && <div className="gd-key">{edges.map(edge => {
      const route = <><span>{edge.from}</span><ArrowRight size={12} aria-hidden="true" /><span>{edge.to}</span></>;
      return groups
        ? <label key={edge.id} htmlFor={group + edge.id} className="gd-label" data-active={active(edge.id) || undefined}>
          <span className="gd-number">{paths.indexOf(between(edge)) + 1}</span>{edge.label ?? route}
        </label>
        : <button type="button" key={edge.id} className="gd-label gd-route" {...controls(edge.id, arrowName(edge))}>
          {route}{edge.label && <span>{edge.label}</span>}{badge(edge.id)}
          {travel.includes(edge.id) && <span className="gd-trace" style={{ width: motion * 100 + '%' }} />}
        </button>;
    })}</div>}
  </div>;
}

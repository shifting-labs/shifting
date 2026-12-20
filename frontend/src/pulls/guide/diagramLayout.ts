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
import type { GuideCue, GuideScene } from './contracts';

type Node = GuideScene['nodes'][number];
type Edge = GuideCue['edges'][number];

/**
 * Rank backwards from the outputs using every cue. A second input that appears halfway
 * through the lesson can join its consumer without moving the first input or its path.
 * If a graph needs a back edge or a long jump, list the exact paths below the nodes.
 */
export function diagramLayers(scene: GuideScene): Node[][] | null {
  const ranks = new Map(scene.nodes.map(node => [node.id, 0]));
  const edges = scene.cues.flatMap(cue => cue.edges);
  if (!edges.length) return null;
  for (let pass = 0; pass < scene.nodes.length; pass++) {
    let moved = false;
    for (const edge of edges) {
      const next = (ranks.get(edge.to) ?? 0) + 1;
      if (next > (ranks.get(edge.from) ?? 0)) {
        // A page is tall enough for five rows.
        if (next > 4) return null;
        ranks.set(edge.from, next);
        moved = true;
      }
    }
    if (!moved) break;
  }
  const depth = Math.max(...ranks.values());
  const layers = Array.from({ length: depth + 1 }, (_, index) => scene.nodes.filter(node => ranks.get(node.id) === depth - index));
  if (layers.some(nodes => nodes.length > 2 || !nodes.length)) return null;
  for (const cue of scene.cues) {
    const pairs = new Set<string>();
    for (const edge of cue.edges) {
      const pair = edge.from + ':' + edge.to;
      if (pairs.has(pair) || ranks.get(edge.from) !== (ranks.get(edge.to) ?? 0) + 1) return null;
      pairs.add(pair);
    }
  }
  return layers;
}

/** Each connector occupies its own band between layers. CSS swaps axes at narrow widths. */
export function diagramPath(from: Node[], to: Node[], edge: Edge, motion: number) {
  const start = 100 * (from.findIndex(node => node.id === edge.from) + 0.5) / from.length;
  const end = 100 * (to.findIndex(node => node.id === edge.to) + 0.5) / to.length;
  // A cubic with controls (1/3, start) and (2/3, end) lets the marker follow the curve exactly.
  const y = (t: number) => start + (end - start) * t * t * (3 - 2 * t);
  // Stagger the two diagonals of a many-to-many comparison so both selectors remain available.
  const handle = from.length === 2 && to.length === 2 ? (start === end ? 0.66 : 0.32) : 0.5;
  return {
    d: `M 0 ${start} C 33.333 ${start} 66.667 ${end} 100 ${end}`,
    end, marker: y(motion), handleX: 100 * handle, handleY: y(handle),
  };
}

/** A comparison's two independent examples, each with every node it reaches. */
export function comparedExamples(scene: GuideScene): Node[][][] | null {
  if (scene.layout !== 'comparison') return null;
  const edges = scene.cues.flatMap(cue => cue.edges);
  const groups = new Map(scene.nodes.map(node => [node.id, node.id]));
  for (const { from, to } of edges) {
    const left = groups.get(from);
    const right = groups.get(to);
    if (left && right && left !== right) {
      for (const [key, value] of groups) if (value === right) groups.set(key, left);
    }
  }
  const ids = [...new Set(groups.values())];
  if (ids.length !== 2) return null;
  const [first, second] = ids.map(id => diagramLayers({
    ...scene, nodes: scene.nodes.filter(node => groups.get(node.id) === id),
    cues: scene.cues.map(cue => ({ ...cue, edges: cue.edges.filter(edge => groups.get(edge.from) === id) })),
  }));
  return first && second ? [first, second] : null;
}

/** Two independent examples can each branch to two outcomes. Keep each example together. */
export function diagramGroups(scene: GuideScene): Node[][][] | null {
  const layers = diagramLayers(scene);
  return layers ? [layers] : comparedExamples(scene);
}

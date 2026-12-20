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
import type { GuideScene } from './contracts';
import { diagramGroups, diagramLayers, diagramPath } from './diagramLayout';

function graph(...steps: [string, string][][]): GuideScene {
  const ids = [...new Set(steps.flat(2))];
  return {
    key: 'comparison', title: 'Compare two paths', layout: 'comparison',
    nodes: ids.map(id => ({ id, label: id, role: 'step' })),
    cues: steps.map((paths, index) => ({
      id: String(index), title: null, caption: 'Compare the paths.', basis: 'example', sources: [], values: [], focus: [], travel: [],
      edges: paths.map(([from, to], i) => ({ id: String(i), from, to })),
    })),
  };
}

describe('Guide diagram layout', () => {
  it('keeps later branches and inputs in position through a fork and a join', () => {
    const scene = graph([['in', 'left'], ['left', 'out']], [['in', 'right'], ['right', 'out'], ['late', 'right']]);
    expect(diagramLayers(scene)?.map(layer => layer.map(node => node.id))).toEqual([['in', 'late'], ['left', 'right'], ['out']]);
  });

  it('groups two independent examples by input, keeping later alternatives beside each comparison', () => {
    const scene = graph([['first', 'a'], ['second', 'b']], [['first', 'c'], ['second', 'd']]);
    expect(diagramGroups(scene)?.map(group => group.map(layer => layer.map(node => node.id))))
      .toEqual([[['first'], ['a', 'c']], [['second'], ['b', 'd']]]);
  });

  it('draws a chain of up to five steps and lists the routes of a longer one', () => {
    const chain = graph([['a', 'b'], ['b', 'c']], [['c', 'd'], ['d', 'e']]);
    expect(diagramLayers(chain)).toHaveLength(5);
    expect(diagramLayers(graph([['a', 'b'], ['b', 'c']], [['c', 'd'], ['d', 'e'], ['e', 'f']]))).toBeNull();
  });

  it('uses explicit routes when a layer would hide a relationship', () => {
    expect(diagramLayers(graph([['a', 'b'], ['b', 'a']]))).toBeNull();
    expect(diagramLayers(graph([['a', 'b'], ['a', 'b']]))).toBeNull();
    expect(diagramLayers(graph([['a', 'b'], ['b', 'c'], ['a', 'c']]))).toBeNull();
    expect(diagramLayers(graph([['a', 'b'], ['a', 'c'], ['a', 'd']]))).toBeNull();
  });

  it('moves the marker along the curve and keeps crossing arrows independently selectable at both orientations', () => {
    const scene = graph([['a', 'c'], ['a', 'd'], ['b', 'c'], ['b', 'd']]);
    const [from, to] = diagramLayers(scene) ?? [];
    const edges = scene.cues[0].edges;
    const marker = (t: number) => diagramPath(from, to, edges[1], t).marker;
    expect([marker(0), marker(0.25), marker(0.5), marker(1)]).toEqual([25, 32.8125, 50, 75]);
    const paths = edges.map(edge => diagramPath(from, to, edge, 0.5));
    for (const [width, height] of [[50, 150], [36, 300]]) {
      paths.forEach((path, i) => {
        for (const other of paths.slice(i + 1)) {
          const x = (path.handleX - other.handleX) * width / 100;
          const y = (path.handleY - other.handleY) * height / 100;
          expect(Math.hypot(x, y)).toBeGreaterThan(20);
        }
      });
    }
  });
});

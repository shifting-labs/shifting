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
import { companionID, object, type CompanionState } from './contracts';

export type SourceRevision = { epoch: string; revision: number };
export type SourceMarker = {
  version: 1; macID: string; accountScope: string; deletionID: string; source: SourceRevision;
  kind: 'task' | 'workspace' | 'conversation'; sourceID: string; workspaceID: string | null;
  deletedAt: number; issuedAt: number; expiresAt: number;
};
export type SourceCheckpoint = {
  version: 1; macID: string; accountScope: string; source: SourceRevision; recent: { deletionID: string; revision: number }[];
};
export type SourceFeed = {
  version: 1; macID: string; accountScope: string; current: SourceRevision; pending: SourceMarker[]; checkpoint: SourceCheckpoint | null;
};
export type SourcePublication = { deletionID: string; revision: number; issuedAt: number; expiresAt: number };

function integer(value: unknown, minimum = 0): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < minimum) throw new Error('Invalid companion source number.');
  return value;
}
function uuid(value: unknown): string { return companionID(value).toLowerCase(); }
function identifier(value: unknown): string {
  if (typeof value !== 'string' || !value.trim() || value !== value.trim() || Buffer.byteLength(value) > 256
    || Buffer.from(value).toString('utf8') !== value || Array.from(value).some(character => character.charCodeAt(0) < 32
      || character.charCodeAt(0) >= 127 && character.charCodeAt(0) <= 159)) throw new Error('Invalid companion source identity.');
  return value;
}
function revision(value: unknown): SourceRevision {
  const row = object(value);
  return { epoch: uuid(row.epoch), revision: integer(row.revision) };
}
function scope(value: unknown, state: CompanionState): { version: 1; macID: string; accountScope: string } {
  const row = object(value);
  const macID = uuid(row.macID);
  if (row.version !== 1 || !state.enabled || state.macID?.toLowerCase() !== macID || row.accountScope !== state.accountScope
    || typeof row.accountScope !== 'string' || !/^[0-9a-f]{64}$/.test(row.accountScope)) throw new Error('Companion source scope changed.');
  return { version: 1, macID, accountScope: row.accountScope };
}
export function sameSource(left: SourceRevision, right: SourceRevision): boolean {
  return left.epoch === right.epoch && left.revision === right.revision;
}

/** Select only deletion identities and leases; source content never crosses this boundary. */
export function sourceFeed(value: unknown, state: CompanionState): SourceFeed {
  const row = object(value);
  const binding = scope(row, state);
  const current = revision(row.current);
  if (!Array.isArray(row.pending) || row.pending.length > 32) throw new Error('Invalid companion source page.');
  const pending = row.pending.map(value => {
    const marker = object(value);
    const source = revision(marker.source);
    if (!['task', 'workspace', 'conversation'].includes(String(marker.kind)) || source.epoch !== current.epoch
      || source.revision < 1 || source.revision > current.revision) throw new Error('Invalid companion deletion source.');
    const kind = marker.kind as SourceMarker['kind'];
    const sourceID = kind === 'workspace' ? identifier(marker.sourceID) : uuid(marker.sourceID);
    const workspaceID = marker.workspaceID === null || marker.workspaceID === undefined ? null : identifier(marker.workspaceID);
    const deletedAt = integer(marker.deletedAt);
    const issuedAt = integer(marker.issuedAt);
    const expiresAt = integer(marker.expiresAt);
    if (kind === 'workspace' && workspaceID !== sourceID || kind === 'conversation' && workspaceID !== null
      || deletedAt > issuedAt || expiresAt - issuedAt !== 30 * 86_400_000) throw new Error('Invalid companion deletion lease.');
    return { ...scope(marker, state), deletionID: uuid(marker.deletionID), source, kind, sourceID, workspaceID, deletedAt, issuedAt, expiresAt };
  });
  if (new Set(pending.map(marker => marker.deletionID)).size !== pending.length
    || new Set(pending.map(marker => marker.source.revision)).size !== pending.length) throw new Error('Duplicate companion deletion.');
  let checkpoint: SourceCheckpoint | null = null;
  if (row.checkpoint !== null) {
    const point = object(row.checkpoint);
    const source = revision(point.source);
    if (!Array.isArray(point.recent) || point.recent.length > 32) throw new Error('Invalid companion source checkpoint.');
    let previous = 0;
    const recent = point.recent.map(value => {
      const reference = object(value);
      const selected = { deletionID: uuid(reference.deletionID), revision: integer(reference.revision, 1) };
      if (selected.revision <= previous || selected.revision > source.revision) throw new Error('Invalid companion deletion order.');
      previous = selected.revision;
      return selected;
    });
    if (new Set(recent.map(value => value.deletionID)).size !== recent.length) throw new Error('Duplicate companion checkpoint reference.');
    checkpoint = { ...scope(point, state), source, recent };
  }
  const feed: SourceFeed = { ...binding, current, pending, checkpoint };
  if (Buffer.byteLength(JSON.stringify(feed)) > 64 * 1024) throw new Error('The companion source page is too large.');
  return feed;
}

export function publishedSources(value: unknown, markers: SourceMarker[]): SourcePublication[] {
  if (!Array.isArray(value) || value.length !== markers.length) throw new Error('Incomplete companion source publication.');
  const publications = value.map(value => {
    const row = object(value);
    const selected = { deletionID: uuid(row.deletionID), revision: integer(row.revision, 1), issuedAt: integer(row.issuedAt), expiresAt: integer(row.expiresAt) };
    const original = markers.find(marker => marker.deletionID === selected.deletionID);
    if (!original || original.source.revision !== selected.revision || original.issuedAt !== selected.issuedAt || original.expiresAt !== selected.expiresAt) {
      throw new Error('Companion source publication does not match the sent deletion.');
    }
    return selected;
  });
  if (new Set(publications.map(value => value.deletionID)).size !== publications.length) throw new Error('Duplicate companion source publication.');
  return publications;
}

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

export type SignedRequest = { payload: string; signature: string };
export type ReceiptResult = {
  kind: 'assistantMessage' | 'task' | 'review' | 'pullRequest' | 'turn' | 'assistantReply' | 'decision'; id: string; workspaceID: string | null;
  outcome: 'merged' | 'mergeQueued' | 'autoMergeEnabled' | 'closed' | 'approved' | null;
};
export type RequestReceipt = {
  version: 1; requestID: string; grantID: string; phoneID: string; macID: string; accountScope: string; wireHash: string;
  requestExpiresAt: number; revision: number; status: 'accepted' | 'completed' | 'rejected' | 'uncertain'; protectedOutcome: boolean;
  message: string; acceptedAt: number; updatedAt: number; expiresAt: number; result: ReceiptResult | null;
};
export type ReceiptAcknowledgement = Pick<RequestReceipt, 'requestID' | 'revision' | 'expiresAt' | 'wireHash'>;

function integer(value: unknown, minimum = 0): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < minimum) throw new Error('Invalid companion request number.');
  return value;
}
function text(value: unknown, maximum: number): string {
  if (typeof value !== 'string' || !value.trim() || Buffer.byteLength(value) > maximum || Buffer.from(value).toString('utf8') !== value) {
    throw new Error('Invalid companion request text.');
  }
  return value;
}
function identifier(value: unknown): string {
  const result = text(value, 256);
  if (/\s/u.test(result) || Array.from(result).some(character => character.charCodeAt(0) < 32
    || character.charCodeAt(0) >= 127 && character.charCodeAt(0) <= 159)) throw new Error('Invalid companion result identifier.');
  return result;
}
function hash(value: unknown): string {
  if (typeof value !== 'string' || !/^[0-9a-f]{64}$/.test(value)) throw new Error('Invalid companion request hash.');
  return value;
}
function base64(value: unknown, maximum: number): string {
  if (typeof value !== 'string' || value.length > Math.ceil(maximum / 3) * 4 || !/^[A-Za-z0-9+/]+={0,2}$/.test(value)) {
    throw new Error('Invalid signed iPhone request.');
  }
  const bytes = Buffer.from(value, 'base64');
  if (!bytes.length || bytes.length > maximum || bytes.toString('base64') !== value) throw new Error('Invalid signed iPhone request.');
  return value;
}

/** The backend verifies this exact signed envelope again before recording or dispatching a command. */
export function signedRequests(value: unknown): SignedRequest[] {
  if (value === undefined || value === null) return [];
  if (!Array.isArray(value) || value.length > 2) throw new Error('Too many iPhone requests.');
  return value.map(item => {
    const row = object(item);
    return { payload: base64(row.payload, 96 * 1024), signature: base64(row.signature, 128) };
  });
}

function result(value: unknown): ReceiptResult | null {
  if (value === null) return null;
  const row = object(value);
  if (typeof row.kind !== 'string' || !['assistantMessage', 'task', 'review', 'pullRequest', 'turn', 'assistantReply', 'decision'].includes(row.kind)) {
    throw new Error('Invalid companion receipt result.');
  }
  const outcome = row.outcome;
  if (outcome !== null && (typeof outcome !== 'string' || !['merged', 'mergeQueued', 'autoMergeEnabled', 'closed', 'approved'].includes(outcome)
    || row.kind !== 'pullRequest' || row.workspaceID === null)) throw new Error('Invalid companion PR outcome.');
  return { kind: row.kind as ReceiptResult['kind'], id: identifier(row.id), workspaceID: row.workspaceID === null ? null : identifier(row.workspaceID),
    outcome: outcome as ReceiptResult['outcome'] };
}

function receipt(value: unknown, state: CompanionState): RequestReceipt {
  const row = object(value);
  if (row.version !== 1 || typeof row.status !== 'string' || !['accepted', 'completed', 'rejected', 'uncertain'].includes(row.status)
    || typeof row.protectedOutcome !== 'boolean') {
    throw new Error('Invalid companion receipt.');
  }
  const selected: RequestReceipt = {
    version: 1, requestID: companionID(row.requestID), grantID: companionID(row.grantID), phoneID: companionID(row.phoneID), macID: companionID(row.macID),
    accountScope: hash(row.accountScope), wireHash: hash(row.wireHash), requestExpiresAt: integer(row.requestExpiresAt), revision: integer(row.revision, 1),
    status: row.status as RequestReceipt['status'], protectedOutcome: row.protectedOutcome, message: text(row.message, 2048),
    acceptedAt: integer(row.acceptedAt), updatedAt: integer(row.updatedAt), expiresAt: integer(row.expiresAt, 1), result: result(row.result),
  };
  if (!state.enabled || selected.macID !== state.macID || selected.accountScope !== state.accountScope
    || !state.grants.some(grant => grant.status === 'active' && grant.grantID === selected.grantID && grant.phoneID === selected.phoneID)
    || selected.updatedAt < selected.acceptedAt || selected.expiresAt <= selected.updatedAt
    || !selected.protectedOutcome && (selected.status === 'accepted' || selected.status === 'uncertain')
    || selected.result?.outcome != null && selected.status !== 'completed'
    || Buffer.byteLength(JSON.stringify(selected)) > 10 * 1024) throw new Error('The receipt does not match the current iPhone access.');
  return selected;
}

/** Pick explicit public fields so a future backend field cannot upload prompts, credentials, or action-ledger internals. */
export function requestReceipts(value: unknown, state: CompanionState): RequestReceipt[] {
  const feed = object(value);
  if (feed.version !== 1 || !Array.isArray(feed.receipts) || feed.receipts.length > 32 || typeof feed.truncated !== 'boolean') throw new Error('Invalid receipt feed.');
  const receipts = feed.receipts.map(value => receipt(value, state));
  if (new Set(receipts.map(value => value.requestID)).size !== receipts.length || Buffer.byteLength(JSON.stringify(receipts)) > 240 * 1024) {
    throw new Error('The receipt feed exceeds its bounds.');
  }
  return receipts;
}

export function publishedReceipts(value: unknown, receipts: RequestReceipt[]): ReceiptAcknowledgement[] {
  if (!Array.isArray(value) || value.length > receipts.length) throw new Error('Invalid receipt publication confirmation.');
  const acknowledgements = value.map(item => {
    const row = object(item);
    const ack = { requestID: companionID(row.requestID), revision: integer(row.revision, 1), expiresAt: integer(row.expiresAt, 1), wireHash: hash(row.wireHash) };
    const original = receipts.find(receipt => receipt.requestID === ack.requestID);
    if (!original || original.revision !== ack.revision || original.expiresAt !== ack.expiresAt || original.wireHash !== ack.wireHash) {
      throw new Error('Receipt publication confirmation does not match the sent receipt.');
    }
    return ack;
  });
  if (new Set(acknowledgements.map(value => value.requestID)).size !== acknowledgements.length) throw new Error('Duplicate receipt publication confirmation.');
  return acknowledgements;
}

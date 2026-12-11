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
export type CompanionIdentity = { macID: string; accountScope: string; macName: string; macPublicKey: string };
export type CompanionInvitation = { invitationID: string; issuedAt: number; expiresAt: number };
export type CompanionClaim = { payload: string; signature: string; authenticationCode: string };
export type CompanionGrant = CompanionIdentity & { version: 1; grantID: string; claimID: string; phoneID: string; phoneName: string;
  phonePublicKey: string; issuedAt: number; expiresAt: number; revision: number; status: 'active' | 'revoked' };
export type CompanionState = { version: 1; enabled: boolean; macID: string | null; accountScope: string | null; macName: string | null;
  macPublicKey: string | null; revision: number; invitation: CompanionInvitation | null; pendingClaim: CompanionClaim | null; grants: CompanionGrant[];
  /** How the account's phones read and write, as the newest phone's choice: the helper tells this Mac's phones in its server note. */
  flow: { server: boolean; chosenAt: number } | null };
export type CompanionView = {
  enabled: boolean;
  availability: 'unavailable' | 'disabled' | 'connecting' | 'ready' | 'error';
  macName: string | null;
  invitation: (CompanionInvitation & { code: string }) | null;
  pendingPhone: { invitationID: string; claimID: string; name: string; fingerprint: string; expiresAt: number } | null;
  /** Active phones: the name this Mac gave each, else its own; when each was paired and last reached this Mac, where known;
   * and whether it is on the Wi-Fi link or this Mac's Remote server now. */
  phones: { grantID: string; name: string; pairedAt: number | null; reachedAt: number | null; linked: boolean; onServer: boolean }[];
  /** macOS seems to keep Local Network off for Shifting, so phones reach this Mac only through iCloud. */
  localNetworkDenied: boolean;
  lastSyncedAt: number | null;
  contentBytes: number | null;
  message: string | null;
};
export interface CompanionBridge {
  readCompanion(): Promise<CompanionView>;
  checkCompanion(): Promise<CompanionView>;
  enableCompanion(macName: string): Promise<CompanionView>;
  /** While access is on; paired phones show the new name after their next refresh. */
  renameCompanion(macName: string): Promise<CompanionView>;
  disableCompanion(): Promise<CompanionView>;
  createCompanionInvitation(): Promise<CompanionView>;
  approveCompanion(invitationID: string, claimID: string): Promise<CompanionView>;
  revokeCompanion(grantID: string): Promise<CompanionView>;
  /** A name kept on this Mac; the phone's own, in its signed grant, is unchanged. */
  renameCompanionPhone(grantID: string, name: string): Promise<CompanionView>;
  /** System Settings' Local Network page, where the Mac's Wi-Fi link is allowed. */
  openLocalNetworkPrivacy(): Promise<void>;
  onCompanionChanged(listener: (value: CompanionView) => void): () => void;
}

export const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export function companionID(value: unknown): string {
  if (typeof value !== 'string' || !UUID.test(value)) throw new Error('Invalid companion identifier.');
  return value.toLowerCase();
}
/** Cf too, such as an emoji's zero-width joiner: the helper and phone check Swift's control set, which holds it. */
export function companionName(value: unknown, what = 'a Mac name'): string {
  if (typeof value !== 'string' || !value.trim() || value !== value.trim() || new TextEncoder().encode(value).length > 120 || /[\p{Cc}\p{Cf}]/u.test(value)) {
    throw new Error(`Choose ${what} between 1 and 120 bytes without control characters.`);
  }
  return value;
}
export function object(value: unknown): Record<string, unknown> {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) throw new Error('Invalid companion data.');
  return value as Record<string, unknown>;
}
/** Checks one value of a display read and returns it, or throws. */
export type Parse = (value: unknown) => unknown;
export const nullable = (parse: Parse): Parse => value => value === null ? null : parse(value);
/** An object read field by field; fields the schema does not name are dropped. */
export const fields = (schema: Record<string, Parse>): Parse => value => {
  const source = object(value);
  return Object.fromEntries(Object.entries(schema).map(([key, parse]) => [key, parse(source[key])]));
};
/** Value checks for one kind of read; `subject` names it in their errors, such as 'task display'. */
export function readChecks(subject: string) {
  const text = (maximum: number) => (value: unknown): string => {
    if (typeof value !== 'string' || Buffer.byteLength(value) > maximum || Buffer.from(value).toString('utf8') !== value) throw new Error(`Invalid ${subject} text.`);
    return value;
  };
  const integer = (minimum = 0, maximum = Number.MAX_SAFE_INTEGER) => (value: unknown): number => {
    if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < minimum || value > maximum) throw new Error(`Invalid ${subject} number.`);
    return value;
  };
  const id = (value: unknown): string => {
    const result = text(256)(value);
    if (!result || /[\s\p{Cc}]/u.test(result)) throw new Error(`Invalid ${subject} identifier.`);
    return result;
  };
  return {
    text, integer, id,
    time: integer(0, 253402300799999),
    uuid(value: unknown): string {
      const result = id(value);
      if (!UUID.test(result)) throw new Error(`Invalid ${subject} identifier.`);
      return result;
    },
    flag(value: unknown): boolean {
      if (typeof value !== 'boolean') throw new Error(`Invalid ${subject} flag.`);
      return value;
    },
    version(value: unknown): 1 {
      if (value !== 1) throw new Error(`Unsupported ${subject} version.`);
      return value;
    },
    oneOf: (...choices: string[]): Parse => value => {
      if (typeof value !== 'string' || !choices.includes(value)) throw new Error(`Invalid ${subject} state.`);
      return value;
    },
    list: (parse: Parse, maximum: number): Parse => value => {
      if (!Array.isArray(value) || value.length > maximum) throw new Error(`Too much ${subject} data.`);
      return value.map(parse);
    },
  };
}
function count(value: unknown): value is number { return Number.isSafeInteger(value) && (value as number) >= 0; }
function encoded(value: unknown, maximum: number): value is string {
  return typeof value === 'string' && value.length > 0 && value.length <= maximum && /^[A-Za-z0-9+/]+={0,2}$/.test(value);
}
export function parseIdentity(value: unknown): CompanionIdentity {
  const data = object(value);
  companionID(data.macID); companionName(data.macName);
  if (typeof data.accountScope !== 'string' || !/^[0-9a-f]{64}$/.test(data.accountScope) || !encoded(data.macPublicKey, 344)) throw new Error('Invalid companion identity.');
  return { macID: companionID(data.macID), accountScope: data.accountScope, macName: companionName(data.macName), macPublicKey: data.macPublicKey };
}
export function parseInvitation(value: unknown): CompanionInvitation {
  const data = object(value);
  companionID(data.invitationID);
  if (!count(data.issuedAt) || !count(data.expiresAt) || data.expiresAt <= data.issuedAt || data.expiresAt - data.issuedAt > 300_000) throw new Error('Invalid pairing invitation.');
  return { invitationID: companionID(data.invitationID), issuedAt: data.issuedAt, expiresAt: data.expiresAt };
}
export function parseClaim(value: unknown): CompanionClaim {
  const data = object(value);
  if (!encoded(data.payload, 10924) || !encoded(data.signature, 172) || !encoded(data.authenticationCode, 44)) throw new Error('Invalid pairing claim.');
  return { payload: data.payload, signature: data.signature, authenticationCode: data.authenticationCode };
}
export function parseState(value: unknown): CompanionState {
  const data = object(value);
  if (data.version !== 1 || typeof data.enabled !== 'boolean' || !count(data.revision) || !Array.isArray(data.grants) || data.grants.length > 32) throw new Error('Invalid companion state.');
  if (data.macID !== null) parseIdentity(data);
  else if (data.enabled || data.accountScope !== null || data.macName !== null || data.macPublicKey !== null) throw new Error('Incomplete companion identity.');
  if (data.invitation !== null) parseInvitation(data.invitation);
  if (data.pendingClaim !== null) parseClaim(data.pendingClaim);
  if (data.flow !== null && (typeof object(data.flow).server !== 'boolean' || !count(object(data.flow).chosenAt) || object(data.flow).chosenAt === 0)) {
    throw new Error('Invalid companion flow.');
  }
  for (const item of data.grants) {
    const grant = object(item);
    parseIdentity(grant); companionID(grant.grantID); companionID(grant.claimID); companionID(grant.phoneID); companionName(grant.phoneName);
    if (grant.version !== 1 || !encoded(grant.phonePublicKey, 344) || !count(grant.issuedAt) || !count(grant.expiresAt) || !count(grant.revision)
      || !['active', 'revoked'].includes(String(grant.status)) || grant.macID !== data.macID || grant.accountScope !== data.accountScope) throw new Error('Invalid companion grant.');
  }
  return data as CompanionState;
}

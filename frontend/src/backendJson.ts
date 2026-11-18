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
import { BackendHttpError } from './backendHttpError';
import { sessionToken } from './backendProcess';
import { parseAgentProviderUnavailable, UNCONFIRMED_REQUEST } from './agents/contracts';

/** Authenticated localhost JSON transport. The session secret stays in the main process. */
export async function backendJson<T = unknown>(input: string | URL, init?: RequestInit): Promise<T> {
  return body<T>(await send(input, init), init);
}

/** A GET that names the copy the caller holds by its ETag; the backend answers 304 instead of rebuilding an unchanged reply. */
export async function backendJsonIfChanged<T>(input: string | URL, etag: string | null): Promise<{ changed: false } | { changed: true; etag: string | null; value: T }> {
  const response = await send(input, etag === null ? undefined : { headers: { 'If-None-Match': etag } });
  if (response.status === 304) return { changed: false };
  return { changed: true, etag: response.headers.get('ETag'), value: await body<T>(response) };
}

/** Writes sent so far; a read asked after one never joins a read started before it (sharedRead). */
let written = 0;

/**
 * An IPC read whose identical calls share one backend request while it is on its way, so a page and its parts asking at once cost one
 * read. A call made after a write through this transport has finished starts its own read, so it sees that write.
 */
export function sharedRead<A extends unknown[], T>(read: (...args: A) => Promise<T>): (event: unknown, ...args: A) => Promise<T> {
  const reading = new Map<string, Promise<T>>();
  return (_event, ...args) => {
    const key = `${written}:${JSON.stringify(args)}`;
    const known = reading.get(key);
    if (known !== undefined) return known;
    const request = read(...args).finally(() => { reading.delete(key); });
    reading.set(key, request);
    return request;
  };
}

async function send(input: string | URL, init?: RequestInit): Promise<Response> {
  const mutation = !['GET', 'HEAD'].includes((init?.method ?? 'GET').toUpperCase());
  try { return await exchange(input, mutation, init); }
  finally { if (mutation) written += 1; }
}

async function exchange(input: string | URL, mutation: boolean, init?: RequestInit): Promise<Response> {
  const headers = new Headers(init?.headers);
  headers.set('X-ByteQuay-Session', sessionToken());
  const response = await fetch(input, { signal: AbortSignal.timeout(60_000), ...init, headers }).catch((failure: unknown) => {
    // A lost connection cannot prove that a write was rejected; its request key must survive retry.
    throw mutation || (failure as { name?: unknown } | null)?.name === 'TimeoutError' ? new Error(UNCONFIRMED_REQUEST) : failure;
  });
  if (!response.ok && response.status !== 304) {
    const text = await response.text().catch(() => '');
    let body: unknown;
    try { body = JSON.parse(text); }
    catch { /* Non-JSON failures retain the server's text. */ }
    const code = body !== null && typeof body === 'object' && 'code' in body && typeof body.code === 'string' && body.code.length <= 128 ? body.code : undefined;
    if (body !== null && typeof body === 'object') {
      if (response.status === 503 && 'code' in body && body.code === 'AGENT_PROVIDER_UNAVAILABLE') {
        let detail;
        try { detail = parseAgentProviderUnavailable(body); }
        catch { /* Malformed typed errors use the ordinary HTTP failure below. */ }
        if (detail) throw new BackendHttpError(`AGENT_PROVIDER_UNAVAILABLE:${JSON.stringify(detail)}`, response.status, code);
      }
      if ('message' in body && typeof body.message === 'string' && body.message) {
        throw new BackendHttpError(code === 'IDE_FILE_CHANGED' ? `IDE_FILE_CHANGED: ${body.message}` : body.message, response.status, code);
      }
      if ('detail' in body && typeof body.detail === 'string' && body.detail.trim()) {
        throw new BackendHttpError(body.detail, response.status, code);
      }
    }
    throw new BackendHttpError(text || `${init?.method ?? 'GET'} ${input.toString()} returned ${response.status}`, response.status, code);
  }
  return response;
}

async function body<T>(response: Response, init?: RequestInit): Promise<T> {
  const mutation = !['GET', 'HEAD'].includes((init?.method ?? 'GET').toUpperCase());
  if (response.status === 204) return null as T;
  try {
    const text = await response.text();
    return text ? JSON.parse(text) as T : null as T;
  }
  catch (failure) {
    // Headers may arrive before a connection fails midway through the accepted response body.
    throw mutation ? new Error(UNCONFIRMED_REQUEST) : failure;
  }
}

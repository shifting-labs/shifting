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
export function normalizeWebAddress(value: unknown): string {
  if (typeof value !== 'string' || !value.trim()) throw new Error('Enter a web address.');
  const address = value.trim();
  const hostWithPort = /^(?:localhost|[^/?#:\s]+\.[^/?#:\s]+):\d+(?:[/?#]|$)/i.test(address);
  const hasScheme = !hostWithPort && /^[a-z][a-z\d+.-]*:/i.test(address);
  let url: URL;
  try {
    url = new URL(hasScheme ? address : `https://${address}`);
  }
  catch {
    throw new Error('Enter a valid HTTP or HTTPS address.');
  }
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) {
    throw new Error('Use an HTTP or HTTPS address without embedded credentials.');
  }
  return url.href;
}

/** Names that can't have a public certificate: the local network and names kept for tests and examples. */
const PRIVATE_NAMES = /\.(?:local|test|internal|lan|home\.arpa|example|invalid)$/i;

/**
 * The https address to try first for a plain http one, or null when that couldn't work: another port, this Mac, an IP address, a
 * one-word name such as http://jenkins/, or a private name.
 */
export function httpsFirst(url: string): string | null {
  const address = URL.parse(url);
  if (address?.protocol !== 'http:' || address.port || onThisMac(url)) return null;
  const { hostname } = address;
  if (!hostname.includes('.') || hostname.startsWith('[') || /^[\d.]+$/.test(hostname) || PRIVATE_NAMES.test(hostname)) return null;
  address.protocol = 'https:';
  return address.href;
}

/** The address sites agree on for their change-password page; one without it shows its own not-found page. */
export function changePasswordAddress(origin: string): string {
  return new URL('/.well-known/change-password', origin).href;
}

/** An address's site, as example.com:8080, without its www. when `bare`; text that is no URL comes back as it is. */
export function host(url: string, bare = false): string {
  try {
    const { host } = new URL(url);
    return bare ? host.replace(/^www\./, '') : host;
  }
  catch { return url; }
}

/** Whether the address is this Mac itself, whose plain http never crosses the network, so it is not "Not secure". */
export function onThisMac(url: string): boolean {
  const hostname = URL.parse(url)?.hostname ?? '';
  return hostname === 'localhost' || hostname.endsWith('.localhost') || hostname === '[::1]' || /^127(?:\.\d{1,3}){3}$/.test(hostname);
}

export function faviconUrl(value: unknown): string | null {
  if (typeof value !== 'string' || !/^https?:/i.test(value)) return null;
  try { return normalizeWebAddress(value); }
  catch { return null; }
}

/** Address-bar text: spaced words or a bare word search Google, like a browser's address bar; anything else must be an address. */
export function typedWebAddress(value: string): string {
  const text = value.trim();
  const words = /\s/.test(text) && !/^https?:\/\//i.test(text);
  const bareWord = !/[.:]/.test(text) && text.toLowerCase() !== 'localhost';
  if (text && (words || bareWord)) return `https://www.google.com/search?q=${encodeURIComponent(text)}`;
  return normalizeWebAddress(text);
}

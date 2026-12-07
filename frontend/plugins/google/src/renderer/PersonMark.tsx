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
import { User } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useGoogleHost } from './host';
import { senderSite } from './mailFormat';

/** A person without a photo: Google's connector returns names and emails only, and a letter is never drawn in a circle. */
export default function PersonMark({ size = 32, label }: { size?: 20 | 24 | 32 | 36; label?: string }) {
  return <span className={`gw-person is-${size}`} role={label ? 'img' : undefined} aria-label={label} aria-hidden={label ? undefined : true}>
    <User aria-hidden="true" />
  </span>;
}

// Each site is asked once while Shifting runs; the backend keeps the image on disk and reads it again once it is a day old.
const logos = new Map<string, string | null>();
const asked = new Map<string, Promise<void>>();

/** A sender's site logo in the person mark's circle; a personal address or a site without a logo keeps the person mark. */
export function SenderMark({ email, size }: { email: string; size: 24 | 32 | 36 }) {
  const { bridge } = useGoogleHost();
  const site = senderSite(email);
  const [, setRead] = useState(0);
  useEffect(() => {
    if (site === null || logos.has(site)) return;
    let active = true;
    let request = asked.get(site);
    if (!request) {
      request = bridge.getGoogleSenderLogo(site).catch(() => null).then(image => { logos.set(site, image); });
      asked.set(site, request);
    }
    void request.then(() => { if (active) setRead(count => count + 1); });
    return () => { active = false; };
  }, [bridge, site]);
  const logo = site === null ? null : logos.get(site) ?? null;
  if (logo === null) return <PersonMark size={size} />;
  return <span className={`gw-person is-${size} is-logo`} aria-hidden="true"><img src={logo} alt="" /></span>;
}

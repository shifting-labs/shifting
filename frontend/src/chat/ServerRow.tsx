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
import { Server } from 'lucide-react';
import type { RemoteServerStatus } from '@shifting/remote/contracts';
import type { ReactNode } from 'react';

/** Only once it's connected does a server say so. */
export const hasNoChat = (status: RemoteServerStatus | null | undefined) => status?.hasChat === false;

/** The server this Mac is on, whether chat runs there, and whether this Mac reaches it. */
export function ServerRow({ status, children }: { status: RemoteServerStatus; children?: ReactNode }) {
  return <div className="chat-server">
    <span className="chat-tile is-square"><Server size={16} aria-hidden="true" /></span>
    <span className="chat-two"><span className="chat-cut">{status.host}</span>
      <span className="chat-muted chat-small">{hasNoChat(status) ? 'Has no chat · ' : status.account?.mostDevices === undefined ? 'Your own server · ' : ''}{status.state === 'connected' ? <span className="chat-good">Connected</span> : status.closeCode === 4423 ? 'Suspended' : 'Not connected'}</span></span>
    {children}
  </div>;
}

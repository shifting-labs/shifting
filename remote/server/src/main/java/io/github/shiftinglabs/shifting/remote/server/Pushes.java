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
package io.github.shiftinglabs.shifting.remote.server;

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityUpdate;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Asks Apple to show an alert envelope or a chat message on a phone, or a Live Activity's new state. Tokens, envelopes and messages never reach a log line. */
public interface Pushes
{
    /** True once Apple took the push; false when it refused, failed or there's no push key. */
    CompletableFuture<Boolean> alert(PushToken to, Envelope envelope);

    /** The same, for a new chat message, shown as it comes: its sender, and its text or "New message". */
    CompletableFuture<Boolean> chat(UUID phoneId, PushToken to, Chats.Alert alert);

    /** The same, for a Live Activity's new state, which ends it when its phase does. */
    CompletableFuture<Boolean> activity(PushToken to, ActivityUpdate update);
}

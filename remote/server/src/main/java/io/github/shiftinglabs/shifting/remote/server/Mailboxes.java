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

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * Envelopes waiting for their recipients, sealed, until each is confirmed, expires or has waited a day. The server keeps them on its
 * disk, so a restart loses none and a device that's away or slow costs no memory. A gateway in a cluster would keep them in Postgres.
 */
public interface Mailboxes
{
    int MOST_ENVELOPES = 2_000;
    long MOST_BYTES = 32L * 1024 * 1024;
    Duration LONGEST_WAIT = Duration.ofDays(1);

    /**
     * Keeps an envelope for its recipient, last, in place of a waiting one from the same sender with the same collapse key; false,
     * changing nothing, when that would put the recipient past {@link #MOST_ENVELOPES} or {@link #MOST_BYTES}. What a task host sends goes no
     * further than half of those: others may run it, and what its person's own devices send always finds room beside it.
     */
    boolean keep(Envelope envelope, boolean isHosts, long now);

    /** The first envelope waiting for a device past this position, the oldest from 0. */
    Optional<Waiting> next(UUID deviceId, long after, long now);

    /** The device confirmed the envelope: who sent it, if it waited here for that device. */
    Optional<UUID> remove(UUID deviceId, UUID envelopeId);

    /** Drops what expired or waited too long. */
    void tidy(long now);

    /** Each envelope kept for a device has a higher position than those before it. */
    record Waiting(long position, Envelope envelope)
    {
        public Waiting
        {
            requireNonNull(envelope, "envelope is null");
        }
    }
}

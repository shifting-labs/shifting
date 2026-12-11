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
package io.github.shiftinglabs.shifting.remote.server.impl;

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.server.Mailboxes;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TestMemoryMailboxes
{
    private static final UUID MAC = UUID.randomUUID();
    private static final UUID PHONE = UUID.randomUUID();
    private static final long NOW = 2_000_000_000_000L;

    @Test
    void aNewerEnvelopeWithTheSameKeyFromTheSameSenderReplacesTheOlder()
    {
        MemoryMailboxes boxes = new MemoryMailboxes();
        Envelope receipt = envelope(MAC, Optional.empty(), 10);
        Envelope status = envelope(MAC, Optional.of("status"), 10);
        Envelope otherMacs = envelope(UUID.randomUUID(), Optional.of("status"), 10);
        Envelope newer = envelope(MAC, Optional.of("status"), 10);
        for (Envelope envelope : new Envelope[] {receipt, status, otherMacs, newer}) {
            assertThat(boxes.keep(envelope, NOW)).isTrue();
        }
        assertThat(boxes.waiting(PHONE, NOW)).containsExactly(receipt, otherMacs, newer);
        assertThat(boxes.remove(PHONE, receipt.id())).contains(MAC);
        assertThat(boxes.remove(PHONE, receipt.id())).isEmpty();
        assertThat(boxes.waiting(PHONE, NOW)).containsExactly(otherMacs, newer);
        assertThat(boxes.waiting(MAC, NOW)).isEmpty();
    }

    @Test
    void aBoxHoldsAtMostItsCountAndItsBytes()
    {
        MemoryMailboxes boxes = new MemoryMailboxes();
        for (int index = 0; index < Mailboxes.MOST_ENVELOPES; index++) {
            assertThat(boxes.keep(envelope(MAC, Optional.empty(), 1), NOW)).isTrue();
        }
        assertThat(boxes.keep(envelope(MAC, Optional.empty(), 1), NOW)).isFalse();
        assertThat(boxes.waiting(PHONE, NOW)).hasSize(Mailboxes.MOST_ENVELOPES);

        MemoryMailboxes big = new MemoryMailboxes();
        int eighth = (int) (Mailboxes.MOST_BYTES / 8);
        for (int index = 0; index < 8; index++) {
            assertThat(big.keep(envelope(MAC, Optional.of("page" + index), eighth), NOW)).isTrue();
        }
        assertThat(big.keep(envelope(MAC, Optional.empty(), 1), NOW)).isFalse();
        // One that replaces another fits in its place.
        assertThat(big.keep(envelope(MAC, Optional.of("page0"), eighth), NOW)).isTrue();
    }

    @Test
    void anEnvelopeWaitsUntilItExpiresOrForADay()
    {
        MemoryMailboxes boxes = new MemoryMailboxes();
        Envelope soon = new Envelope(UUID.randomUUID(), MAC, PHONE, NOW + 60_000, ServerFrame.Wake.NONE, Optional.empty(), new byte[] {1});
        Envelope late = new Envelope(UUID.randomUUID(), MAC, PHONE, NOW + 3 * 86_400_000L, ServerFrame.Wake.NONE, Optional.empty(), new byte[] {1});
        boxes.keep(soon, NOW);
        boxes.keep(late, NOW);
        assertThat(boxes.waiting(PHONE, NOW + 60_000)).containsExactly(late);
        boxes.tidy(NOW + Mailboxes.LONGEST_WAIT.toMillis());
        assertThat(boxes.waiting(PHONE, NOW)).isEmpty();
    }

    private static Envelope envelope(UUID from, Optional<String> collapse, int bytes)
    {
        return new Envelope(UUID.randomUUID(), from, PHONE, NOW + 600_000, ServerFrame.Wake.NONE, collapse, new byte[bytes]);
    }
}

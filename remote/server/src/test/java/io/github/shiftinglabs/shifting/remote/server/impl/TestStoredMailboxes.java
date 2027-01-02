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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.server.Mailboxes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "shifting.server.host=test.example",
        "shifting.server.admin=admin@example.com"})
class TestStoredMailboxes
{
    private static final UUID MAC = UUID.randomUUID();
    private static final long NOW = 2_000_000_000_000L;
    @TempDir
    private static Path data;

    private final UUID phone = UUID.randomUUID();
    @Autowired
    private Mailboxes boxes;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry)
    {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + data.resolve("server.db") + "?journal_mode=WAL&busy_timeout=30000");
    }

    @Test
    void aNewerEnvelopeWithTheSameKeyFromTheSameSenderReplacesTheOlder()
    {
        Envelope receipt = envelope(MAC, Optional.empty(), 10);
        Envelope status = envelope(MAC, Optional.of("status"), 10);
        Envelope otherMacs = envelope(UUID.randomUUID(), Optional.of("status"), 10);
        Envelope newer = envelope(MAC, Optional.of("status"), 10);
        for (Envelope envelope : ImmutableList.of(receipt, status, otherMacs, newer)) {
            assertThat(boxes.keep(envelope, false, NOW)).isTrue();
        }
        assertThat(waiting(NOW)).containsExactly(receipt.id(), otherMacs.id(), newer.id());
        assertThat(boxes.remove(phone, receipt.id())).contains(MAC);
        assertThat(boxes.remove(phone, receipt.id())).isEmpty();
        assertThat(waiting(NOW)).containsExactly(otherMacs.id(), newer.id());
        assertThat(boxes.next(MAC, 0, NOW)).isEmpty();
    }

    @Test
    void aBoxHoldsAtMostItsBytes()
    {
        int eighth = (int) (Mailboxes.MOST_BYTES / 8);
        for (int index = 0; index < 8; index++) {
            assertThat(boxes.keep(envelope(MAC, Optional.of("page" + index), eighth), false, NOW)).isTrue();
        }
        assertThat(boxes.keep(envelope(MAC, Optional.empty(), 1), false, NOW)).isFalse();
        // One that replaces another fits in its place.
        assertThat(boxes.keep(envelope(MAC, Optional.of("page0"), eighth), false, NOW)).isTrue();
    }

    @Test
    void aTaskHostLeavesRoomForItsPersonsOwnDevices()
    {
        int eighth = (int) (Mailboxes.MOST_BYTES / 8);
        UUID host = UUID.randomUUID();
        for (int index = 0; index < 5; index++) {
            assertThat(boxes.keep(envelope(host, Optional.empty(), eighth), true, NOW)).isEqualTo(index < 4);
        }
        assertThat(boxes.keep(envelope(MAC, Optional.empty(), eighth), false, NOW)).isTrue();
    }

    @Test
    void anEnvelopeWaitsUntilItExpiresOrForADay()
    {
        Envelope soon = new Envelope(UUID.randomUUID(), MAC, phone, NOW + 60_000, ServerFrame.Wake.NONE, Optional.empty(), new byte[] {1});
        Envelope late = new Envelope(UUID.randomUUID(), MAC, phone, NOW + 3 * 86_400_000L, ServerFrame.Wake.NONE, Optional.empty(), new byte[] {1});
        boxes.keep(soon, false, NOW);
        boxes.keep(late, false, NOW);
        assertThat(waiting(NOW + 60_000)).containsExactly(late.id());
        assertThat(waiting(NOW + Mailboxes.LONGEST_WAIT.toMillis())).isEmpty();
        boxes.tidy(NOW + Mailboxes.LONGEST_WAIT.toMillis());
        assertThat(waiting(NOW)).isEmpty();
    }

    /** What waits for the phone, as its connection reads it: one after the other. */
    private List<UUID> waiting(long now)
    {
        ImmutableList.Builder<UUID> ids = ImmutableList.builder();
        Optional<Mailboxes.Waiting> next = boxes.next(phone, 0, now);
        while (next.isPresent()) {
            ids.add(next.get().envelope().id());
            next = boxes.next(phone, next.get().position(), now);
        }
        return ids.build();
    }

    private Envelope envelope(UUID from, Optional<String> collapse, int bytes)
    {
        return new Envelope(UUID.randomUUID(), from, phone, NOW + 600_000, ServerFrame.Wake.NONE, collapse, new byte[bytes]);
    }
}

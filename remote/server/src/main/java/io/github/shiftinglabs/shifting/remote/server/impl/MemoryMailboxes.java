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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.server.Mailboxes;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.collect.ImmutableList.toImmutableList;

/** Each device's waiting envelopes in memory, in the order they came: backend calls between two computers, which a restart may lose. */
public class MemoryMailboxes
        implements Mailboxes
{
    private final Map<UUID, Map<UUID, Waiting>> boxes = new HashMap<>();

    private record Waiting(Envelope envelope, long keptAt)
    {
        boolean isOver(long now)
        {
            return envelope.expiresAt() <= now || now - keptAt >= LONGEST_WAIT.toMillis();
        }
    }

    @Override
    public synchronized boolean keep(Envelope envelope, long now)
    {
        Map<UUID, Waiting> box = boxes.computeIfAbsent(envelope.to(), ignored -> new LinkedHashMap<>());
        if (box.containsKey(envelope.id())) {
            return true;
        }
        // ponytail: a scan of up to 2,000 envelopes per collapsing one; an index by sender and key if boxes grow.
        Optional<UUID> replaced = envelope.collapse().flatMap(key -> box.values().stream()
                .filter(waiting -> waiting.envelope().from().equals(envelope.from()) && waiting.envelope().collapse().equals(Optional.of(key)))
                .map(waiting -> waiting.envelope().id())
                .findFirst());
        long bytes = envelope.sealed().length;
        int count = 1;
        for (Waiting waiting : box.values()) {
            if (replaced.map(id -> !id.equals(waiting.envelope().id())).orElse(true)) {
                bytes += waiting.envelope().sealed().length;
                count++;
            }
        }
        if (count > MOST_ENVELOPES || bytes > MOST_BYTES) {
            return false;
        }
        replaced.ifPresent(box::remove);
        box.put(envelope.id(), new Waiting(envelope, now));
        return true;
    }

    @Override
    public synchronized List<Envelope> waiting(UUID deviceId, long now)
    {
        Map<UUID, Waiting> box = boxes.getOrDefault(deviceId, ImmutableMap.of());
        return box.values().stream().filter(waiting -> !waiting.isOver(now)).map(Waiting::envelope).collect(toImmutableList());
    }

    @Override
    public synchronized Optional<UUID> remove(UUID deviceId, UUID envelopeId)
    {
        Map<UUID, Waiting> box = boxes.get(deviceId);
        if (box == null) {
            return Optional.empty();
        }
        Optional<UUID> sender = Optional.ofNullable(box.remove(envelopeId)).map(waiting -> waiting.envelope().from());
        if (box.isEmpty()) {
            boxes.remove(deviceId);
        }
        return sender;
    }

    @Override
    public synchronized void tidy(long now)
    {
        boxes.values().forEach(box -> box.values().removeIf(waiting -> waiting.isOver(now)));
        boxes.values().removeIf(Map::isEmpty);
    }
}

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

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.server.Mailboxes;
import io.github.shiftinglabs.shifting.remote.server.entity.WaitingEnvelopeEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.WaitingEnvelopeRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * Each device's waiting envelopes in the server's database, in the order they came, so a restart loses none. Only their headers and
 * sealed bytes are kept, which the server can't open.
 */
@Component
public class StoredMailboxes
        implements Mailboxes
{
    private final WaitingEnvelopeRepository envelopes;
    /** The last envelope's position, read from the database at the first keep after a start. */
    private long last = -1;

    public StoredMailboxes(WaitingEnvelopeRepository envelopes)
    {
        this.envelopes = requireNonNull(envelopes, "envelopes is null");
    }

    // ponytail: five small queries per envelope; one row of counts per recipient if a team's server feels it.
    @Override
    @Transactional
    public synchronized boolean keep(Envelope envelope, long now)
    {
        if (envelopes.existsById(envelope.id().toString())) {
            return true;
        }
        String recipient = envelope.to().toString();
        Optional<WaitingEnvelopeEntity> replaced = envelope.collapse()
                .flatMap(key -> envelopes.findFirstByRecipientAndSenderAndCollapse(recipient, envelope.from().toString(), key));
        long count = envelopes.countFor(recipient) + 1 - (replaced.isPresent() ? 1 : 0);
        long bytes = envelopes.bytesFor(recipient) + envelope.sealed().length - replaced.map(WaitingEnvelopeEntity::getSize).orElse(0);
        if (count > MOST_ENVELOPES || bytes > MOST_BYTES) {
            return false;
        }
        replaced.ifPresent(envelopes::delete);
        if (last < 0) {
            last = envelopes.lastPosition();
        }
        envelopes.save(new WaitingEnvelopeEntity(envelope, ++last, now));
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public synchronized List<Envelope> waiting(UUID deviceId, long now)
    {
        return envelopes.findByRecipientOrderByPosition(deviceId.toString()).stream()
                .filter(waiting -> waiting.getExpiresAt() > now && now - waiting.getKeptAt() < LONGEST_WAIT.toMillis())
                .map(WaitingEnvelopeEntity::envelope)
                .collect(toImmutableList());
    }

    @Override
    @Transactional
    public synchronized Optional<UUID> remove(UUID deviceId, UUID envelopeId)
    {
        Optional<UUID> sender = envelopes.findById(envelopeId.toString()).filter(waiting -> waiting.getRecipient().equals(deviceId.toString()))
                .map(waiting -> UUID.fromString(waiting.getSender()));
        envelopes.deleteFor(deviceId.toString(), envelopeId.toString());
        return sender;
    }

    @Override
    @Transactional
    public synchronized void tidy(long now)
    {
        envelopes.deleteOver(now, now - LONGEST_WAIT.toMillis());
    }
}

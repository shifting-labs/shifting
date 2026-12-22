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
package io.github.shiftinglabs.shifting.remote.server.entity;

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Wake;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.Optional;
import java.util.UUID;

/** An envelope waiting for its recipient: its header and sealed bytes, which the server can't open. */
@Entity
@Table(name = "waiting_envelope", indexes = {
        // With the size, so adding up what waits never reads the envelopes themselves.
        @Index(name = "waiting_envelope_order", columnList = "recipient, position, size"),
        @Index(name = "waiting_envelope_collapse", columnList = "recipient, sender, collapse")})
@Getter
public class WaitingEnvelopeEntity
{
    @Id
    private String id;
    @Column(nullable = false)
    private String recipient;
    @Column(nullable = false)
    private String sender;
    /** The order it came in, for its recipient. */
    @Column(nullable = false)
    private long position;
    @Column(name = "expires_at", nullable = false)
    private long expiresAt;
    @Column(name = "kept_at", nullable = false)
    private long keptAt;
    private String collapse;
    @Column(nullable = false)
    private int size;
    @Column(nullable = false)
    private byte[] sealed;

    protected WaitingEnvelopeEntity() {}

    public WaitingEnvelopeEntity(Envelope envelope, long position, long keptAt)
    {
        this.id = envelope.id().toString();
        this.recipient = envelope.to().toString();
        this.sender = envelope.from().toString();
        this.position = position;
        this.expiresAt = envelope.expiresAt();
        this.keptAt = keptAt;
        this.collapse = envelope.collapse().orElse(null);
        this.size = envelope.sealed().length;
        this.sealed = envelope.sealed().clone();
    }

    /** Alerts aren't kept, so what waits never wakes its recipient. */
    public Envelope envelope()
    {
        return new Envelope(UUID.fromString(id), UUID.fromString(sender), UUID.fromString(recipient), expiresAt, Wake.NONE, Optional.ofNullable(collapse),
                sealed.clone());
    }
}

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

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;

import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

/**
 * A Mac's latest request to join, by the pairing key it asked with: waiting with its code until the admin answers or it
 * expires, declined, or removed by the admin later. Approved requests become Macs. Each stays a week past its expiry, so a Mac
 * that was away still hears how it was answered.
 */
@Entity
@Table(name = "join_request", indexes = {
        @Index(name = "ix_join_request_state", columnList = "state, expires_at"),
        @Index(name = "ix_join_request_address", columnList = "address, asked_at")})
@Getter
public class JoinRequestEntity
{
    @Id
    @Column(name = "mac_id")
    private String macId;

    @Column(name = "public_key", nullable = false)
    private byte[] publicKey;

    @Column(nullable = false)
    private String email;

    @Column(nullable = false)
    private String name;

    @Getter(AccessLevel.NONE)
    private String code;

    @Column(name = "asked_at", nullable = false)
    private long askedAt;

    @Column(name = "expires_at", nullable = false)
    private long expiresAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Request.State state;

    @Getter(AccessLevel.NONE)
    private String address;

    protected JoinRequestEntity() {}

    private JoinRequestEntity(
            UUID macId, byte[] publicKey, String email, String name, Optional<String> code, long askedAt, long expiresAt, Request.State state, Optional<String> address)
    {
        this.macId = macId.toString();
        this.publicKey = requireNonNull(publicKey, "publicKey is null").clone();
        this.email = requireNonNull(email, "email is null");
        this.name = requireNonNull(name, "name is null");
        this.code = code.orElse(null);
        this.askedAt = askedAt;
        this.expiresAt = expiresAt;
        this.state = requireNonNull(state, "state is null");
        this.address = address.orElse(null);
    }

    public static JoinRequestEntity waiting(UUID macId, byte[] publicKey, String email, String name, String code, long askedAt, long expiresAt, Optional<String> address)
    {
        return new JoinRequestEntity(macId, publicKey, email, name, Optional.of(code), askedAt, expiresAt, Request.State.WAITING, address);
    }

    /** What a Mac the admin removed hears when it comes back. */
    public static JoinRequestEntity removed(MacEntity mac, long now)
    {
        UUID macId = UUID.fromString(mac.getId());
        return new JoinRequestEntity(macId, mac.getPublicKey(), mac.getEmail(), mac.getName(), Optional.empty(), now, now, Request.State.REMOVED, Optional.empty());
    }

    public Optional<String> getCode()
    {
        return Optional.ofNullable(code);
    }

    /** Where it asked from, when the server sits behind its proxy. */
    public Optional<String> getAddress()
    {
        return Optional.ofNullable(address);
    }

    public void decline()
    {
        checkState(state == Request.State.WAITING, "Only a waiting request is declined");
        state = Request.State.DECLINED;
    }
}

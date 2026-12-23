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

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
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
 * A device's latest request to join a person's account, by the pairing key it asked with: waiting until one of that account's
 * devices answers or it expires, declined, or removed later. An approved request becomes a device of the account. Each stays a
 * week past its expiry, so a device that was away still hears how it was answered.
 */
@Entity
@Table(name = "join_request", indexes = {
        @Index(name = "ix_join_request_state", columnList = "state, expires_at"),
        @Index(name = "ix_join_request_email", columnList = "email, state"),
        @Index(name = "ix_join_request_address", columnList = "address, asked_at")})
@Getter
public class JoinRequestEntity
{
    @Id
    @Column(name = "device_id")
    private String deviceId;

    @Column(name = "public_key", nullable = false)
    private byte[] publicKey;

    /** The account it asks to join. */
    @Column(nullable = false)
    private String email;

    @Column(nullable = false)
    private String name;

    /** A Mac, a task host or a client; a phone never asks. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Account.Device.Kind kind;

    @Column(name = "asked_at", nullable = false)
    private long askedAt;

    @Column(name = "expires_at", nullable = false)
    private long expiresAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Request.State state;

    @Getter(AccessLevel.NONE)
    private String address;

    /** The account at Google or GitHub its person signed in with to ask, so the account is theirs; null where people don't sign in. */
    @Getter(AccessLevel.NONE)
    @Column(name = "provider_account")
    private String providerAccount;

    /** The device that turned it down. */
    @Getter(AccessLevel.NONE)
    @Column(name = "declined_by")
    private String declinedBy;

    protected JoinRequestEntity() {}

    private JoinRequestEntity(UUID deviceId, byte[] publicKey, String email, String name, Account.Device.Kind kind, long askedAt, long expiresAt, Request.State state,
            Optional<String> address, Optional<String> providerAccount)
    {
        this.deviceId = deviceId.toString();
        this.publicKey = requireNonNull(publicKey, "publicKey is null").clone();
        this.email = AccountEntity.normalized(email);
        this.name = requireNonNull(name, "name is null");
        this.kind = requireNonNull(kind, "kind is null");
        this.askedAt = askedAt;
        this.expiresAt = expiresAt;
        this.state = requireNonNull(state, "state is null");
        this.address = address.orElse(null);
        this.providerAccount = providerAccount.orElse(null);
    }

    public static JoinRequestEntity waiting(UUID deviceId, byte[] publicKey, String email, String name, Account.Device.Kind kind, long askedAt, long expiresAt,
            Optional<String> address, Optional<String> providerAccount)
    {
        return new JoinRequestEntity(deviceId, publicKey, email, name, kind, askedAt, expiresAt, Request.State.WAITING, address, providerAccount);
    }

    /** What a removed Mac or host hears when it comes back. */
    public static JoinRequestEntity removed(MacEntity mac, String email, long now)
    {
        return removed(UUID.fromString(mac.getId()), mac.getPublicKey(), email, mac.getName(), mac.getKind(), now);
    }

    /** A device removed from the account with this email: a Mac or host hears so when it comes back, and a phone's Macs stop noting it. */
    public static JoinRequestEntity removed(UUID deviceId, byte[] publicKey, String email, String name, Account.Device.Kind kind, long now)
    {
        return new JoinRequestEntity(deviceId, publicKey, email, name, kind, now, now, Request.State.REMOVED, Optional.empty(), Optional.empty());
    }

    /** Where it asked from, when the server sits behind its proxy. */
    public Optional<String> getAddress()
    {
        return Optional.ofNullable(address);
    }

    public Optional<String> getProviderAccount()
    {
        return Optional.ofNullable(providerAccount);
    }

    public Optional<String> getDeclinedBy()
    {
        return Optional.ofNullable(declinedBy);
    }

    public void decline(Optional<String> by)
    {
        checkState(state == Request.State.WAITING, "Only a waiting request is declined");
        state = Request.State.DECLINED;
        declinedBy = by.orElse(null);
    }
}

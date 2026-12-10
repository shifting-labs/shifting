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

import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

/** A Mac's note that lets one phone, by this name and pairing key, use the server until it expires, kept as the Mac signed it. */
@Entity
@Table(name = "member", indexes = @Index(name = "ix_member_phone", columnList = "phone_id"))
@Getter
public class MemberEntity
{
    @Id
    private String id;

    @Column(name = "mac_id", nullable = false)
    private String macId;

    @Column(name = "phone_id", nullable = false)
    private String phoneId;

    @Column(name = "phone_name", nullable = false)
    private String phoneName;

    @Column(name = "phone_public_key", nullable = false)
    private byte[] phonePublicKey;

    @Column(name = "issued_at", nullable = false)
    private long issuedAt;

    @Column(name = "expires_at", nullable = false)
    private long expiresAt;

    @Column(nullable = false)
    private byte[] payload;

    @Column(nullable = false)
    private byte[] signature;

    protected MemberEntity() {}

    public MemberEntity(ServerMember note, SignedPayload signed)
    {
        this.id = id(note.macId(), note.phoneId());
        this.macId = note.macId().toString();
        this.phoneId = note.phoneId().toString();
        this.phoneName = note.phoneName();
        this.phonePublicKey = note.phonePublicKey().clone();
        this.issuedAt = note.issuedAt();
        this.expiresAt = note.expiresAt();
        this.payload = signed.payload().clone();
        this.signature = signed.signature().clone();
    }

    public static String id(UUID macId, UUID phoneId)
    {
        return macId + "/" + phoneId;
    }

    public SignedPayload signed()
    {
        return new SignedPayload(payload, signature);
    }
}

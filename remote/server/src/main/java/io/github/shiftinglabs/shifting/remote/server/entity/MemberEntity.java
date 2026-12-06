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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

import static java.util.Objects.requireNonNull;

/** A Mac's note that lets one phone, with this pairing key, use the server until it expires. */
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
    @Column(name = "phone_public_key", nullable = false)
    private byte[] phonePublicKey;
    @Column(name = "expires_at", nullable = false)
    private long expiresAt;

    protected MemberEntity() {}

    public MemberEntity(UUID macId, UUID phoneId, byte[] phonePublicKey, long expiresAt)
    {
        this.id = id(macId, phoneId);
        this.macId = macId.toString();
        this.phoneId = phoneId.toString();
        this.phonePublicKey = requireNonNull(phonePublicKey, "phonePublicKey is null").clone();
        this.expiresAt = expiresAt;
    }

    public static String id(UUID macId, UUID phoneId)
    {
        return macId + "/" + phoneId;
    }
}

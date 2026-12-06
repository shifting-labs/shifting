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
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

import static java.util.Objects.requireNonNull;

/** A device's newest signed sealing-key note, handed to its peers as it is. */
@Entity
@Table(name = "sealing_key")
@Getter
public class SealingKeyEntity
{
    @Id
    @Column(name = "device_id")
    private String deviceId;
    @Column(nullable = false)
    private byte[] payload;
    @Column(nullable = false)
    private byte[] signature;
    @Column(name = "expires_at", nullable = false)
    private long expiresAt;

    protected SealingKeyEntity() {}

    public SealingKeyEntity(UUID deviceId, byte[] payload, byte[] signature, long expiresAt)
    {
        this.deviceId = deviceId.toString();
        this.payload = requireNonNull(payload, "payload is null").clone();
        this.signature = requireNonNull(signature, "signature is null").clone();
        this.expiresAt = expiresAt;
    }
}

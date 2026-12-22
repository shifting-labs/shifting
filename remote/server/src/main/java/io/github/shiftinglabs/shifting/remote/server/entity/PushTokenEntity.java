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

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.ColumnDefault;

import java.util.UUID;

import static java.util.Objects.requireNonNull;

/** How Apple reaches a phone's app, as the phone last said. Never logged. */
@Entity
@Table(name = "push_token")
@Getter
public class PushTokenEntity
{
    @Id
    @Column(name = "phone_id")
    private String phoneId;
    @Column(nullable = false)
    private byte[] token;
    @Column(nullable = false)
    private String topic;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PushToken.Environment environment;
    @Column(name = "expires_at", nullable = false)
    private long expiresAt;
    /** Chat is on on the phone, so a chat message may push it. */
    @ColumnDefault("false")
    @Column(nullable = false)
    private boolean chat;

    protected PushTokenEntity() {}

    public PushTokenEntity(UUID phoneId, PushToken token, long expiresAt, boolean chat)
    {
        this.phoneId = phoneId.toString();
        this.token = requireNonNull(token, "token is null").token().clone();
        this.topic = token.topic();
        this.environment = token.environment();
        this.expiresAt = expiresAt;
        this.chat = chat;
    }

    public PushToken pushToken()
    {
        return new PushToken(token.clone(), topic, environment);
    }
}

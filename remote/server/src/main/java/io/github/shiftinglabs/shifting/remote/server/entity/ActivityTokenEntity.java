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

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

import static java.util.Objects.requireNonNull;

/** How Apple reaches one Live Activity on a phone, as the phone last said. Never logged. */
@Entity
@Table(name = "activity_token")
@Getter
public class ActivityTokenEntity
{
    @Id
    @Column(name = "activity_id")
    private String activityId;
    @Column(name = "phone_id", nullable = false)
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

    protected ActivityTokenEntity() {}

    public ActivityTokenEntity(UUID phoneId, ActivityToken token, long expiresAt)
    {
        this.activityId = requireNonNull(token, "token is null").activityId().toString();
        this.phoneId = phoneId.toString();
        this.token = token.token().clone();
        this.topic = token.topic();
        this.environment = token.environment();
        this.expiresAt = expiresAt;
    }

    public PushToken pushToken()
    {
        return new PushToken(token.clone(), topic, environment);
    }
}

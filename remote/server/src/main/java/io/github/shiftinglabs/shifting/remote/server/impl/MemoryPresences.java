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

import com.google.common.collect.Maps;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Presence;
import io.github.shiftinglabs.shifting.remote.server.Presences;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Component
public class MemoryPresences
        implements Presences
{
    private final Map<UUID, Presence> presences = Maps.newConcurrentMap();

    @Override
    public Optional<Presence> find(UUID deviceId)
    {
        return Optional.ofNullable(presences.get(deviceId));
    }

    @Override
    public void save(Presence presence)
    {
        presences.put(presence.deviceId(), presence);
    }

    @Override
    public void keep(Set<UUID> known)
    {
        presences.values().removeIf(presence -> presence.state() != Presence.State.CONNECTED && !known.contains(presence.deviceId()));
    }
}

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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import io.github.shiftinglabs.shifting.core.domain.SlackMessage;
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.SlackMessageEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.SlackMessageJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteSlackMessageStore
        implements SlackMessageStore
{
    private final SlackMessageJpaRepository messages;

    public SqliteSlackMessageStore(SlackMessageJpaRepository messages)
    {
        this.messages = requireNonNull(messages, "messages is null");
    }

    @Override
    @Transactional
    public void saveNew(List<SlackMessage> found)
    {
        // The first search to find a message names its kind; later ones, and a re-read, leave it as kept.
        Map<String, SlackMessageEntity> fresh = found.stream()
                .map(SlackMessageEntity::of)
                .collect(toImmutableMap(SlackMessageEntity::id, Function.identity(), (first, _) -> first));
        Set<String> kept = messages.findAllById(fresh.keySet()).stream().map(SlackMessageEntity::id).collect(toImmutableSet());
        messages.saveAll(fresh.values().stream().filter(entity -> !kept.contains(entity.id())).collect(toImmutableList()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<SlackMessage> since(Instant since)
    {
        return messages.findByFirstSeenGreaterThanEqualOrderByFirstSeenAscTsAsc(since).stream().map(SlackMessageEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void deleteBefore(Instant firstSeen)
    {
        messages.deleteByFirstSeenBefore(firstSeen);
    }

    @Override
    @Transactional
    public void deleteServer(String serverId)
    {
        messages.deleteByServerId(serverId);
    }

    @Override
    @Transactional
    public void edit(String channelId, String ts, String text, Optional<String> blocks)
    {
        messages.findById(channelId + ":" + ts).ifPresent(entity -> entity.edit(text, blocks));
    }

    @Override
    @Transactional
    public void delete(String channelId, String ts)
    {
        messages.deleteById(channelId + ":" + ts);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> serverId(String channelId)
    {
        return messages.findFirstByChannelIdOrderByFirstSeenAscTsAsc(channelId).map(entity -> entity.toDomain().serverId());
    }
}

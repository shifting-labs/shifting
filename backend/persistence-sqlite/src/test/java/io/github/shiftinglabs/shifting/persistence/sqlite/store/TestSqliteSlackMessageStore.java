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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.SlackMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteSlackMessageStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant MONDAY = Instant.parse("2026-11-16T09:00:00Z");

    @Autowired
    private SqliteSlackMessageStore store;

    @Test
    void keepsEachMessageOnceWithTheKindThatFoundItFirst()
    {
        SlackMessage mention = message("C0RELEASE", "1796724964.417239", Optional.empty(), SlackMessage.Kind.MENTION, Optional.empty(), MONDAY);
        SlackMessage reply = message("C0RELEASE", "1796725000.000100", Optional.of("1796724964.417239"), SlackMessage.Kind.GROUP, Optional.of("@platform-team"),
                MONDAY.plusSeconds(60));

        store.saveNew(ImmutableList.of(mention, reply));
        store.saveNew(ImmutableList.of(message("C0RELEASE", "1796724964.417239", Optional.empty(), SlackMessage.Kind.GROUP, Optional.of("@platform-team"),
                MONDAY.plusSeconds(300))));

        assertThat(store.since(MONDAY)).containsExactly(mention, reply);
        assertThat(store.since(MONDAY.plusSeconds(30))).containsExactly(reply);
        store.deleteBefore(MONDAY.plusSeconds(30));
        assertThat(store.since(Instant.EPOCH)).containsExactly(reply);
    }

    private static SlackMessage message(String channel, String ts, Optional<String> threadTs, SlackMessage.Kind kind, Optional<String> group, Instant seen)
    {
        return new SlackMessage("slack-1", channel, "#release", ts, threadTs, "U0PRIYA", "Priya Shah", "can you check the release notes before Friday?",
                "https://example.slack.com/archives/" + channel + "/p" + ts.replace(".", ""), kind, group, seen);
    }
}

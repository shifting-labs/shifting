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

    @Test
    void keepsSlacksStructureAndTakesItsEditsAndDeletions()
    {
        SlackMessage read = new SlackMessage("T0ACME", "C0RELEASE", "#release", "1796725300.000100", Optional.empty(), "U0PRIYA", "Priya Shah", "*first*",
                "https://acme.slack.com/archives/C0RELEASE/p1796725300000100", SlackMessage.Kind.CHANNEL, Optional.empty(), MONDAY, Optional.of("{\"blocks\":[1]}"));
        store.saveNew(ImmutableList.of(read));
        assertThat(store.since(Instant.EPOCH)).containsExactly(read);

        store.edit("C0RELEASE", "1796725300.000100", "*second*", Optional.of("{\"blocks\":[2]}"));
        store.edit("C0RELEASE", "1796725399.000100", "never kept", Optional.empty());
        assertThat(store.since(Instant.EPOCH)).singleElement().satisfies(message -> {
            assertThat(message.text()).isEqualTo("*second*");
            assertThat(message.blocks()).contains("{\"blocks\":[2]}");
            assertThat(message.kind()).isEqualTo(SlackMessage.Kind.CHANNEL);
        });

        store.delete("C0RELEASE", "1796725300.000100");
        store.delete("C0RELEASE", "1796725399.000100");
        assertThat(store.since(Instant.EPOCH)).isEmpty();
    }

    @Test
    void namesTheWorkspaceThatFirstFoundAChannel()
    {
        SlackMessage partner = new SlackMessage("slack-2", "C0SHARED", "#shared", "1796725100.000100", Optional.empty(), "U0LEE", "Lee Park", "join the call?",
                "https://partner.slack.com/archives/C0SHARED/p1796725100000100", SlackMessage.Kind.MENTION, Optional.empty(), MONDAY, Optional.empty());
        store.saveNew(ImmutableList.of(partner, message("C0SHARED", "1796725200.000100", Optional.empty(), SlackMessage.Kind.MENTION, Optional.empty(),
                MONDAY.plusSeconds(60))));

        assertThat(store.serverId("C0SHARED")).contains("slack-2");
        assertThat(store.serverId("C0ELSEWHERE")).isEmpty();

        store.deleteServer("slack-2");
        assertThat(store.since(Instant.EPOCH)).extracting(SlackMessage::serverId).containsExactly("slack-1");
        assertThat(store.serverId("C0SHARED")).contains("slack-1");
    }

    private static SlackMessage message(String channel, String ts, Optional<String> threadTs, SlackMessage.Kind kind, Optional<String> group, Instant seen)
    {
        return new SlackMessage("slack-1", channel, "#release", ts, threadTs, "U0PRIYA", "Priya Shah", "can you check the release notes before Friday?",
                "https://example.slack.com/archives/" + channel + "/p" + ts.replace(".", ""), kind, group, seen, Optional.empty());
    }
}

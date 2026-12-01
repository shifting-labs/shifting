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
import io.github.shiftinglabs.shifting.core.discussion.DiscussionMessage;
import io.github.shiftinglabs.shifting.core.discussion.TalkAgent;
import io.github.shiftinglabs.shifting.core.discussion.TalkExchange;
import io.github.shiftinglabs.shifting.core.discussion.TalkShare;
import io.github.shiftinglabs.shifting.core.domain.AssistantConversation;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteTalkShareStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00.123456Z");

    @Autowired
    private SqliteTalkShareStore store;

    @Autowired
    private SqliteAssistantStore assistant;

    @Test
    void keepsACopyAsItWasFirstSaved()
    {
        TalkShare first = share("q1", "talk", "task-1", "Because.", NOW.plusSeconds(1));
        assertThat(store.insertOrGet(first)).isEqualTo(first);
        assertThat(store.insertOrGet(share("q1", "talk", "task-1", "Something else.", NOW.plusSeconds(9)))).isEqualTo(first);
        assertThat(store.find("q1")).contains(first);
        assertThat(store.find("q2")).isEmpty();

        TalkShare earlier = store.insertOrGet(share("q2", "talk", "task-1", "Earlier.", NOW));
        store.insertOrGet(share("q3", "talk", "task-2", "Another task's.", NOW));
        assertThat(store.listByTask("task-1")).containsExactly(earlier, first);
        assertThat(store.listByTask("task-3")).isEmpty();
    }

    @Test
    void goesWithItsConversation()
    {
        String conversation = "5b0c7d2e-6f1a-4c3b-9e8d-0a1b2c3d4e5f";
        assistant.save(AssistantConversation.start(conversation, "Why lock here?", NOW));
        store.insertOrGet(share("q1", conversation, "task-1", "Because.", NOW));
        TalkShare comment = store.insertOrGet(share("q2", "talk", "task-1", "A comment's.", NOW));

        assistant.deleteBefore(NOW, LocalDate.EPOCH);
        assertThat(store.listByTask("task-1")).hasSize(2);
        assistant.deleteBefore(NOW.plusSeconds(1), LocalDate.EPOCH);
        assertThat(store.listByTask("task-1")).containsExactly(comment);
    }

    private static TalkShare share(String id, String talk, String taskId, String answer, Instant at)
    {
        return new TalkShare(id, talk, taskId, TalkAgent.REVIEWER, ImmutableList.of(new TalkExchange(
                new DiscussionMessage("m1", DiscussionMessage.Author.USER, "Why?", NOW, Optional.empty()),
                new DiscussionMessage("m2", DiscussionMessage.Author.AGENT, answer, NOW, Optional.empty()))), at);
    }
}

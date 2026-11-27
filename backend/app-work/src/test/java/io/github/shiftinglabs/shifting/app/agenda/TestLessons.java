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
package io.github.shiftinglabs.shifting.app.agenda;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.memory.InMemoryMemoryStore;
import io.github.shiftinglabs.shifting.app.memory.MemoryService;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.LessonDraft;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.store.LessonDraftStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestLessons
{
    private static final Instant NOW = Instant.parse("2026-11-18T10:00:00Z");
    private static final LocalDate TODAY = LocalDate.ofInstant(NOW, ZoneId.systemDefault());
    private static final String STORAGE = "owner/repository:plugin/storage";
    private static final Workspace WORKSPACE = new Workspace("ws1", "Repository", 1, RepoRef.of("owner", "repository"), Optional.empty(), Optional.empty(), 1,
            RepoRef.of("owner", "repository"), Workspace.Topology.DIRECT, "master", "https://github.com/owner/repository.git", Optional.empty(), Optional.empty(),
            "/managed/repository", Optional.empty(), Optional.empty(), 0, NOW, NOW, HostingServer.GITHUB_COM);

    private final InMemoryMemoryStore memories = new InMemoryMemoryStore();
    private final Drafts drafts = new Drafts();
    private final Lessons lessons;

    TestLessons()
    {
        Clock clock = Clock.fixed(NOW, ZoneId.systemDefault());
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        when(workspaces.findAll()).thenReturn(ImmutableList.of(WORKSPACE));
        lessons = new Lessons(drafts, memories, new MemoryService(memories, new InMemoryAppSettingsStore(), new ObjectMapper(), clock), workspaces, clock);
    }

    @Test
    void keepsTheDraftInTheUsersWordsAsAMemoryOfItsArea()
    {
        drafts.save(draft(Optional.of(STORAGE)));
        assertThat(lessons.today()).contains(new Lessons.Draft("owner/repository#12", "Read snapshot ids from committed metadata, not the staged copy.", "drafted"));

        Lessons.Draft kept = lessons.keep("  Read snapshot ids from\n committed metadata. ");

        assertThat(kept).isEqualTo(new Lessons.Draft("owner/repository#12", "Read snapshot ids from committed metadata.", "kept"));
        assertThat(lessons.today()).contains(kept);
        Memory memory = memories.list("ws1").getFirst();
        assertThat(memory.text()).isEqualTo("Read snapshot ids from committed metadata.");
        assertThat(memory.scope()).containsExactly("plugin/storage/");
        assertThat(memory.origin().user()).isTrue();
        assertThat(memory.sources().getFirst().user().orElseThrow()).isEqualTo(new MemorySource.UserPart(MemorySource.Where.LESSON, "owner/repository#12",
                "Cache snapshot reads"));
        assertThat(drafts.find(TODAY).orElseThrow().memoryId()).contains(memory.id());
        assertThatThrownBy(() -> lessons.keep("Again.")).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void keepsALessonWithoutAnAreaForTheWholeRepositoryAndRefusesAnEmptyOrLongOne()
    {
        drafts.save(draft(Optional.empty()));

        assertThatThrownBy(() -> lessons.keep(" ")).hasMessage("Write the lesson to keep it");
        assertThatThrownBy(() -> lessons.keep("x".repeat(LessonDraft.MAX_TEXT + 1))).hasMessage("Keep the lesson within 140 characters");
        lessons.keep("Run the storage tests before pushing.");

        assertThat(memories.list("ws1").getFirst().scope()).isEmpty();
    }

    @Test
    void discardingLeavesNothingBehind()
    {
        drafts.save(draft(Optional.of(STORAGE)));

        assertThat(lessons.discard().state()).isEqualTo("discarded");

        assertThat(lessons.today()).isEmpty();
        assertThat(memories.list("ws1")).isEmpty();
        assertThatThrownBy(lessons::discard).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void showsTheNewestLessonTheUserKeptInEachPicksArea()
    {
        MemorySource lesson = MemorySource.user("Read snapshot ids.", NOW, new MemorySource.UserPart(MemorySource.Where.LESSON, "owner/repository#12", "Cache reads"));
        MemorySource review = MemorySource.pullRequest("https://github.com/owner/repository/pull/31#discussion_r1", "Close the reader.", NOW,
                new MemorySource.PullRequestPart(31, MemorySource.Part.REVIEW_COMMENT, "r1", "riley", true, true, false, false));
        memories.save(memory("m1", true, ImmutableList.of("plugin/storage/"), review, "Close every reader you open.", NOW.minusSeconds(300)));
        memories.save(memory("m2", true, ImmutableList.of("plugin/storage/Reader.java"), lesson, "Read snapshot ids.", NOW.minusSeconds(200)));
        // An agent's memory and a repository-wide one are newer, but neither is a lesson the user kept in this area.
        memories.save(memory("m3", false, ImmutableList.of("plugin/storage/"), review, "Agents found this.", NOW.minusSeconds(100)));
        memories.save(memory("m4", true, ImmutableList.of(), review, "Squash before merging.", NOW));

        Map<String, Lessons.Kept> kept = lessons.kept(ImmutableList.of(pick(1, Optional.of(STORAGE)), pick(2, Optional.of("owner/repository")),
                pick(3, Optional.of("owner/repository:docs"))));

        assertThat(kept).containsExactly(
                Map.entry(STORAGE, new Lessons.Kept("Read snapshot ids.", Optional.of("#12"), NOW.minusSeconds(200))),
                Map.entry("owner/repository", new Lessons.Kept("Squash before merging.", Optional.of("#31"), NOW)));
    }

    private static LessonDraft draft(Optional<String> area)
    {
        return new LessonDraft(TODAY, NOW, "owner/repository#12", "Cache snapshot reads", "owner/repository", area,
                "Read snapshot ids from committed metadata, not the staged copy.", LessonDraft.State.DRAFTED, Optional.empty());
    }

    private static Memory memory(String id, boolean user, List<String> scope, MemorySource source, String text, Instant at)
    {
        return new Memory(id, "ws1", Memory.Kind.RULE, "Storage readers", text, scope, ImmutableList.of(source),
                new Memory.Origin(user, user ? "Saved by you" : "Saved by an agent", user ? Optional.empty() : Optional.of("task1")), 1, Optional.empty(), 0, 0,
                ImmutableList.of(), at, at);
    }

    private static AgendaView.Item pick(int number, Optional<String> area)
    {
        return new AgendaView.Item("pr:owner/repository#" + number, "asked", "review", "Change " + number, "", Optional.empty(), Optional.of("ws1"),
                AgendaTarget.pull(number, "owner/repository", number, Optional.of("ws1")), Optional.empty(), area, Optional.of("M"), Optional.empty(), "open",
                false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static final class Drafts
            implements LessonDraftStore
    {
        private final Map<LocalDate, LessonDraft> days = new HashMap<>();

        @Override
        public void save(LessonDraft draft)
        {
            days.put(draft.day(), draft);
        }

        @Override
        public Optional<LessonDraft> find(LocalDate day)
        {
            return Optional.ofNullable(days.get(day));
        }
    }
}

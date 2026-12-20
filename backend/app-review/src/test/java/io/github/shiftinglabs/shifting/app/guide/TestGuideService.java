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
package io.github.shiftinglabs.shifting.app.guide;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Turn;
import io.github.shiftinglabs.shifting.app.guide.GuideLesson.Chapter;
import io.github.shiftinglabs.shifting.app.guide.GuideLesson.Earlier;
import io.github.shiftinglabs.shifting.app.guide.GuideLesson.Note;
import io.github.shiftinglabs.shifting.app.guide.GuideScene.Cue;
import io.github.shiftinglabs.shifting.app.guide.GuideScene.Node;
import io.github.shiftinglabs.shifting.app.guide.GuideService.Subject;
import io.github.shiftinglabs.shifting.app.guide.GuideSources.Snapshot;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.guide.GuideStore;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

import static io.github.shiftinglabs.shifting.app.guide.GuideFixtures.observed;
import static io.github.shiftinglabs.shifting.app.guide.GuideFixtures.stored;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestGuideService
{
    private static final String HEAD = "a".repeat(40);
    private static final String BASE = "b".repeat(40);
    private static final String OTHER = "c".repeat(40);
    private static final Subject SUBJECT = new Subject("project", "owner/repo", 7, HEAD);
    private static final GuideRequest OPEN = new GuideRequest(UUID.randomUUID(), 0, "open", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    private static final Snapshot SNAPSHOT = snapshot(HEAD);
    private static final GuideMoment MOMENT = new GuideMoment("limits", "read", 0.72, Optional.of("limit"), Optional.of("e1"), Optional.of(5), Optional.empty());
    private final PullRequestService pulls = mock(PullRequestService.class);
    private final PullRequestRead route = GuideFixtures.route(9);
    private final GuideSources sources = mock(GuideSources.class);
    private final GuideTeacher teacher = mock(GuideTeacher.class);
    private final ExecutorService executor = mock(ExecutorService.class);
    private final Queue<Runnable> pending = new ArrayDeque<>();
    private final GuideStore store = new MemoryStore();
    private final GuideService service = new GuideService(pulls, sources, teacher, store, executor);

    @BeforeEach
    void setup()
    {
        when(pulls.prepareRead("project", "owner/repo", 7)).thenReturn(route);
        when(pulls.findStoredDetail(route)).thenReturn(Optional.of(stored(observed(HEAD, BASE))));
        when(sources.read(route, HEAD)).thenReturn(SNAPSHOT);
        when(teacher.generate(eq("project"), any(), any())).thenReturn(lesson());
        doAnswer(invocation -> {
            pending.add(invocation.getArgument(0));
            return null;
        }).when(executor).execute(any());
    }

    @Test
    void preservesRevisionAndPrivateRecallAcrossRestartWithoutLeakingToOtherAccounts()
    {
        assertThat(service.start(SUBJECT, OPEN, ImmutableList.of()).running()).contains(OPEN.requestId());
        assertThat(service.start(SUBJECT, OPEN, ImmutableList.of()).running()).contains(OPEN.requestId());
        assertThat(pending).hasSize(1);
        pending.remove().run();
        assertThat(service.view(SUBJECT).lesson()).contains(lesson());
        GuideView saved = service.remember(SUBJECT, 1, "Check the override", Optional.of(MOMENT), Optional.of(ImmutableList.of(new Note(MOMENT, "Private thought"))));
        GuideLesson annotated = saved.lesson().orElseThrow();
        assertThat(annotated.notes()).containsExactly(new Note(MOMENT, "Private thought"));
        GuideRequest ask = new GuideRequest(UUID.randomUUID(), 2, "ask", Optional.empty(), Optional.of("How?"), Optional.empty(), Optional.of(MOMENT));
        assertThat(new GuideTurn(ask, SNAPSHOT, Optional.of(annotated), ImmutableList.of()).prompt()).contains("Check the override").doesNotContain("Private thought");
        assertThat(saved.version()).isEqualTo(2);
        assertThat(new GuideService(pulls, sources, teacher, store, executor).view(SUBJECT)).isEqualTo(saved);
        assertThatThrownBy(() -> service.remember(SUBJECT, 1, "Old", Optional.empty(), Optional.empty())).isInstanceOf(ReviewConflictException.class);
        when(pulls.findStoredDetail(route)).thenReturn(Optional.of(stored(observed(HEAD, OTHER))));
        GuideView stale = service.view(SUBJECT);
        assertThat(stale.version()).isZero();
        assertThat(stale.lesson()).isEqualTo(saved.lesson());
        assertThatThrownBy(() -> service.remember(SUBJECT, 0, "Replace", Optional.empty(), Optional.empty())).isInstanceOf(ReviewConflictException.class);
        assertThat(service.view(new Subject("project", "owner/repo", 7, OTHER)).version()).isZero();
        when(pulls.prepareRead("project", "owner/repo", 7)).thenReturn(GuideFixtures.route(10));
        assertThat(service.view(SUBJECT).lesson()).isEmpty();
    }

    @Test
    void offersWhatTheUserKeptInTheGuideOfTheRevisionBefore()
    {
        service.start(SUBJECT, OPEN, ImmutableList.of());
        pending.remove().run();
        service.remember(SUBJECT, 1, "Check the override", Optional.empty(), Optional.of(ImmutableList.of(new Note(MOMENT, "Private thought"))));
        Earlier kept = new Earlier(HEAD, "Check the override", ImmutableList.of("Private thought"));

        GuideLesson second = writeNewGuide(OTHER);
        assertThat(second.earlier()).contains(kept);
        assertThat(second.recall()).isEmpty();
        assertThat(second.notes()).isEmpty();
        GuideRequest ask = new GuideRequest(UUID.randomUUID(), 1, "ask", Optional.empty(), Optional.of("How?"), Optional.empty(), Optional.of(MOMENT));
        assertThat(new GuideTurn(ask, snapshot(OTHER), Optional.of(second), ImmutableList.of()).prompt()).doesNotContain("Check the override", "Private thought");

        // Nothing was kept in the second guide, so the third still offers what the first had.
        assertThat(writeNewGuide("d".repeat(40)).earlier()).contains(kept);
    }

    private GuideLesson writeNewGuide(String head)
    {
        Subject subject = new Subject("project", "owner/repo", 7, head);
        when(pulls.findStoredDetail(route)).thenReturn(Optional.of(stored(observed(head, BASE))));
        when(sources.read(route, head)).thenReturn(snapshot(head));
        when(teacher.generate(eq("project"), any(), any())).thenReturn(lesson(head));
        service.start(subject, new GuideRequest(UUID.randomUUID(), 0, "open", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()), ImmutableList.of());
        pending.remove().run();
        return service.view(subject).lesson().orElseThrow();
    }

    @Test
    void stopInterruptsOnlyItsOwnTurnAndDiscardsLateResults()
    {
        Turn turn = mock(Turn.class);
        when(teacher.generate(any(), any(), any())).thenAnswer(invocation -> {
            Consumer<Turn> started = invocation.getArgument(2);
            started.accept(turn);
            assertThat(service.stop(SUBJECT, UUID.randomUUID()).running()).contains(OPEN.requestId());
            assertThat(service.stop(SUBJECT, OPEN.requestId()).running()).isEmpty();
            return lesson();
        });
        service.start(SUBJECT, OPEN, ImmutableList.of());
        pending.remove().run();
        verify(turn).interrupt();
        assertThat(service.view(SUBJECT).lesson()).isEmpty();
    }

    @Test
    void movingHeadRejectsGeneratedStepWithoutErasingLastAcceptedRevision()
    {
        service.start(SUBJECT, OPEN, ImmutableList.of());
        pending.remove().run();
        doThrow(new ReviewConflictException("Head moved")).when(sources).checkHead(route, HEAD, Optional.of(BASE));
        GuideRequest ask = new GuideRequest(UUID.randomUUID(), 1, "ask", Optional.empty(), Optional.of("Why?"), Optional.empty(), Optional.of(MOMENT));
        service.start(SUBJECT, ask, ImmutableList.of());
        assertThatThrownBy(() -> service.remember(SUBJECT, 1, "Old", Optional.empty(), Optional.empty())).isInstanceOf(ReviewConflictException.class);
        pending.remove().run();
        assertThat(service.view(SUBJECT).failure()).contains("Head moved");
        assertThat(service.view(SUBJECT).lesson()).contains(lesson());
    }

    private static Snapshot snapshot(String head)
    {
        return new Snapshot("New default", head, Optional.of(BASE), ImmutableList.of(new GuideEvidence("e1", "code", "app.config", 5, 5, "limit = 20")), ImmutableList.of());
    }

    private static GuideLesson lesson()
    {
        return lesson(HEAD);
    }

    private static GuideLesson lesson(String head)
    {
        Cue cue = new Cue("read", Optional.of("The limit"), "Read limit", "code", ImmutableList.of("e1"), ImmutableList.of(), ImmutableList.of(),
                ImmutableList.of("limit"), ImmutableList.of(), Optional.empty());
        GuideScene scene = new GuideScene("limits", "Read limit", "flow", ImmutableList.of(new Node("limit", "input", "Limit")), ImmutableList.of(cue));
        return new GuideLesson(head, Optional.of(BASE), "Who sees it?", ImmutableList.of(new Chapter("limits", "Read limit")),
                ImmutableList.of(scene), SNAPSHOT.evidence(), ImmutableList.of(), ImmutableList.of(), "", Optional.empty(), ImmutableList.of(), Optional.empty());
    }

    private static final class MemoryStore
            implements GuideStore
    {
        private final Map<String, Entry> entries = new HashMap<>();

        @Override
        public Optional<Entry> read(String workspaceId, String key)
        {
            return Optional.ofNullable(entries.get(key));
        }

        @Override
        public Entry save(String workspaceId, String key, long expectedVersion, String document)
        {
            assertThat(read(workspaceId, key).map(Entry::version).orElse(0L)).isEqualTo(expectedVersion);
            Entry entry = new Entry(expectedVersion + 1, document);
            entries.put(key, entry);
            return entry;
        }
    }
}

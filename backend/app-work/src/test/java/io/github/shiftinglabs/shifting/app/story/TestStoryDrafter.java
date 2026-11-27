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
package io.github.shiftinglabs.shifting.app.story;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactService;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactView;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Story;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestStoryDrafter
{
    private static final Instant NOW = Instant.parse("2026-11-19T09:00:00Z");
    private static final StoryFacts FACTS = new StoryFacts(Story.Kind.CHANGE, "Push down LIKE predicates", "owner/repo",
            ImmutableList.of(new StoryFacts.Item("owner/repo#41", "Push down LIKE predicates", NOW, 9, Optional.empty(), Optional.empty())), ImmutableList.of());

    private final GainStore gains = mock(GainStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkItemStore workItems = mock(WorkItemStore.class);
    private final ArtifactService artifacts = mock(ArtifactService.class);
    private final StoryFactsReader facts = mock(StoryFactsReader.class);
    private final StoryWriter writer = mock(StoryWriter.class);
    private final StoryDrafter drafter = new StoryDrafter(gains, workspaces, workItems, artifacts, facts, writer, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void draftsTheNewestBigChangeThatMergedLatelyAndHasNoStoryOncePerPass()
    {
        watch();
        when(gains.all()).thenReturn(ImmutableList.of(
                shipped("owner/repo#40", 9, NOW.minus(Duration.ofDays(4))),
                shipped("owner/repo#41", 9, NOW.minus(Duration.ofDays(1))),
                shipped("owner/repo#42", 8, NOW.minus(Duration.ofHours(2))),
                shipped("other/repo#7", 12, NOW.minus(Duration.ofHours(1))),
                shipped("Owner/Repo#43", 11, NOW.minus(Duration.ofHours(3)))));
        // #43 already has its story, #42 is too small, #40 is from before, other/repo is not watched: #41 is the one.
        when(artifacts.story("ws1", "change:owner/repo#43")).thenReturn(Optional.of(mock(Artifact.class, withSettings().mockMaker(MockMakers.INLINE))));
        when(facts.read(Story.Kind.CHANGE, Optional.empty(), ImmutableList.of("owner/repo#41"))).thenReturn(Optional.of(read()));

        drafter.draftChange();
        drafter.draftChange();

        verify(writer).write(eq("ws1"), eq("c0ffee"), eq(new Story("change:owner/repo#41", Story.Kind.CHANGE, ImmutableList.of(new Story.Item("owner/repo#41",
                "Push down LIKE predicates")), Story.State.DRAFT)), eq(FACTS));
    }

    @Test
    void aFirstMergeInItsAreaCountsTheBonusAsItsStoryMedalDoes()
    {
        watch();
        when(gains.all()).thenReturn(ImmutableList.of(
                shipped("owner/repo#44", 7, NOW.minus(Duration.ofHours(3))),
                shipped("owner/repo#45", 7, NOW.minus(Duration.ofHours(2)))));
        when(facts.read(any(), any(), any())).thenReturn(Optional.of(read()));

        drafter.draftChange();
        drafter.draftChange();

        // #44 is the area's first merge, 7 + 2 = 9, so it earned the story medal and gets its story; #45 stays at 7.
        verify(facts).read(Story.Kind.CHANGE, Optional.empty(), ImmutableList.of("owner/repo#44"));
        verify(facts).read(any(), any(), any());
    }

    @Test
    void anEpicsStoryTellsItsWorkAndIsDraftedOnce()
    {
        WorkItem done = item("w1", Optional.of("LOCAL:e1"), WorkItem.State.DONE, "Cache snapshot reads");
        WorkItem dropped = item("w2", Optional.of("LOCAL:e1"), WorkItem.State.DROPPED, "Retry forever");
        WorkItem elsewhere = item("w3", Optional.empty(), WorkItem.State.DONE, "Unrelated");
        WorkItem epic = item("e1", Optional.empty(), WorkItem.State.DONE, "Snapshot metadata");
        when(workItems.list("ws1")).thenReturn(ImmutableList.of(done, dropped, elsewhere));
        when(workItems.find("e1")).thenReturn(Optional.of(epic));
        when(facts.read(any(), any(), any())).thenReturn(Optional.of(read()));

        drafter.draftEpic("ws1", "LOCAL:e1");

        verify(facts).read(Story.Kind.EPIC, Optional.of("Snapshot metadata"), ImmutableList.of("work:w1"));
        verify(writer).write(eq("ws1"), eq("c0ffee"), any(), eq(FACTS));

        when(artifacts.story("ws1", "epic:LOCAL:e1")).thenReturn(Optional.of(mock(Artifact.class, withSettings().mockMaker(MockMakers.INLINE))));
        drafter.draftEpic("ws1", "LOCAL:e1");
        verify(facts).read(any(), any(), any());
    }

    @Test
    void pickedWorkIsWrittenNowAndPickedAgainOpensItsStory()
    {
        when(facts.read(Story.Kind.PICKED, Optional.empty(), ImmutableList.of("owner/repo#41", "task:t1"))).thenReturn(Optional.of(read()));
        ArtifactView written = mock(ArtifactView.class, withSettings().mockMaker(MockMakers.INLINE));
        when(writer.write(eq("ws1"), eq("c0ffee"), any(), eq(FACTS))).thenReturn(written);

        assertThat(drafter.pick(ImmutableList.of("owner/repo#41", "task:t1"))).contains(written);

        Artifact made = mock(Artifact.class, withSettings().mockMaker(MockMakers.INLINE));
        when(made.id()).thenReturn("a1");
        when(artifacts.story(eq("ws1"), anyString())).thenReturn(Optional.of(made));
        ArtifactView opened = mock(ArtifactView.class, withSettings().mockMaker(MockMakers.INLINE));
        when(artifacts.view("ws1", "a1")).thenReturn(opened);
        assertThat(drafter.pick(ImmutableList.of("owner/repo#41", "task:t1"))).contains(opened);
        // Each pick looks for the story the same items made that day.
        verify(artifacts, times(2)).story("ws1", "picked:owner/repo#41@" + LocalDate.ofInstant(NOW, ZoneId.systemDefault()));

        when(facts.read(Story.Kind.PICKED, Optional.empty(), ImmutableList.of("other/repo#7"))).thenReturn(Optional.empty());
        assertThat(drafter.pick(ImmutableList.of("other/repo#7"))).isEmpty();
        assertThatThrownBy(() -> drafter.pick(ImmutableList.of())).isInstanceOf(IllegalArgumentException.class);
    }

    private void watch()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.id()).thenReturn("ws1");
        when(workspace.monitoredRepository()).thenReturn(RepoRef.of("owner", "repo"));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
    }

    private static StoryFactsReader.Read read()
    {
        return new StoryFactsReader.Read("ws1", "c0ffee", ImmutableList.of(new Story.Item("owner/repo#41", "Push down LIKE predicates")), FACTS);
    }

    private static GainRecord shipped(String subject, int effort, Instant at)
    {
        String repository = subject.substring(0, subject.indexOf('#'));
        return new GainRecord(repository, new Gain(Gain.Kind.SHIPPED, at, subject, "Change " + subject, Optional.of(repository), effort, Optional.empty(), Optional.empty()));
    }

    private static WorkItem item(String id, Optional<String> epicId, WorkItem.State state, String title)
    {
        WorkItem item = mock(WorkItem.class, withSettings().mockMaker(MockMakers.INLINE));
        when(item.id()).thenReturn(id);
        when(item.epicId()).thenReturn(epicId);
        when(item.state()).thenReturn(state);
        when(item.title()).thenReturn(title);
        return item;
    }
}

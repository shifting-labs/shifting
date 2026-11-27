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
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.Story;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Instant;
import java.util.Arrays;
import java.util.Map;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestStoryLinks
{
    private static final Instant NOW = Instant.parse("2026-11-19T09:00:00Z");

    @Test
    void findsTheNewestStoryOfEachItemWhateverItsCaseAndReadsAgainOnlyAfterAWrite()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.id()).thenReturn("ws1");
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        ArtifactService artifacts = mock(ArtifactService.class);
        when(artifacts.stories("ws1")).thenReturn(ImmutableList.of(
                story("a2", "picked:owner/repo#41@2026-11-19", "Owner/Repo#41", "task:t1"),
                story("a1", "change:owner/repo#41", "owner/repo#41")));
        WriteVersion writes = new WriteVersion();
        StoryLinks links = new StoryLinks(workspaces, artifacts, writes);

        // #41 is told in both; the newer story opens.
        assertThat(links.of(ImmutableList.of("OWNER/repo#41", "task:t1", "owner/repo#7"))).containsExactly(
                Map.entry("owner/repo#41", new StoryLink("ws1", "a2")), Map.entry("task:t1", new StoryLink("ws1", "a2")));
        assertThat(links.epic("LOCAL:e1")).isEmpty();

        when(artifacts.stories("ws1")).thenReturn(ImmutableList.of(story("a3", "epic:LOCAL:e1", "work:w1")));
        assertThat(links.epic("LOCAL:e1")).isEmpty();
        writes.written("artifact_conversation");
        assertThat(links.epic("LOCAL:e1")).contains(new StoryLink("ws1", "a3"));
        verify(artifacts, times(2)).stories("ws1");
    }

    private static Artifact story(String id, String key, String... subjects)
    {
        Story story = new Story(key, Story.Kind.PICKED, Arrays.stream(subjects).map(subject -> new Story.Item(subject, "Title")).collect(toImmutableList()),
                Story.State.DRAFT);
        return Artifact.story(id, "ws1", "Story", story, NOW);
    }
}

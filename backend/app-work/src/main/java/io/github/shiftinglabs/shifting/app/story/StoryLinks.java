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
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactService;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.Story;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Which story each finished item is told in, so the places that show finished work can open it: the done card, the recaps, the medals and
 * a concluded Epic. Worked out from the workspaces' stories, drafted or kept, and read again only after a conversation changes.
 */
@Service
public class StoryLinks
{
    private static final List<String> SOURCES = ImmutableList.of("artifact_conversation", "watched_repo_workspaces");

    private final WorkspaceStore workspaces;
    private final ArtifactService artifacts;
    private final WriteVersion writes;
    private volatile Optional<Cached> cached = Optional.empty();

    public StoryLinks(WorkspaceStore workspaces, ArtifactService artifacts, WriteVersion writes)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.artifacts = requireNonNull(artifacts, "artifacts is null");
        this.writes = requireNonNull(writes, "writes is null");
    }

    private record Cached(String version, Map<String, StoryLink> bySubject, Map<String, StoryLink> byKey) {}

    /** The stories these finished items are told in, by each item's subject in lower case; an item without one is left out. */
    public Map<String, StoryLink> of(Collection<String> subjects)
    {
        Map<String, StoryLink> all = current().bySubject();
        Map<String, StoryLink> found = new LinkedHashMap<>();
        subjects.stream().map(StoryLinks::lower).distinct().forEach(subject -> Optional.ofNullable(all.get(subject)).ifPresent(link -> found.put(subject, link)));
        return ImmutableMap.copyOf(found);
    }

    /** The story an Epic is told in, once it is drafted. */
    public Optional<StoryLink> epic(String epicId)
    {
        return Optional.ofNullable(current().byKey().get("epic:" + epicId));
    }

    private Cached current()
    {
        String version = writes.current(SOURCES);
        Optional<Cached> known = cached.filter(value -> value.version().equals(version));
        if (known.isPresent()) {
            return known.get();
        }
        Map<String, StoryLink> bySubject = new LinkedHashMap<>();
        Map<String, StoryLink> byKey = new LinkedHashMap<>();
        // A workspace lists its newest change first, so an item told in two stories opens the newer.
        for (Workspace workspace : workspaces.findAll()) {
            for (Artifact artifact : artifacts.stories(workspace.id())) {
                Story story = artifact.story().orElseThrow();
                StoryLink link = new StoryLink(workspace.id(), artifact.id());
                byKey.putIfAbsent(story.key(), link);
                story.items().forEach(item -> bySubject.putIfAbsent(lower(item.subject()), link));
            }
        }
        Cached next = new Cached(version, ImmutableMap.copyOf(bySubject), ImmutableMap.copyOf(byKey));
        cached = Optional.of(next);
        return next;
    }

    private static String lower(String subject)
    {
        return subject.toLowerCase(Locale.ROOT);
    }
}

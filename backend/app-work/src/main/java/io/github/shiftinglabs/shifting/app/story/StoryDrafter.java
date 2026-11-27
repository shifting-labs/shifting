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
import io.github.shiftinglabs.shifting.app.activity.AreaGrowth;
import io.github.shiftinglabs.shifting.app.activity.Growth;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactService;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactView;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.Story;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * Drafts stories, each once by its key: a change large enough to keep its story, after it merges; an Epic, once the user concludes it;
 * and finished work the user picks. The model call runs off the caller's thread, except for a story the user asked for and waits on.
 */
@Component
public class StoryDrafter
{
    private static final Logger log = LoggerFactory.getLogger(StoryDrafter.class);
    /** A change merged longer ago than this was there before stories were; drafting its story now would surprise. */
    private static final Duration RECENT = Duration.ofDays(3);
    static final int MAXIMUM_PICKED = 30;

    private final GainStore gains;
    private final WorkspaceStore workspaces;
    private final WorkItemStore workItems;
    private final ArtifactService artifacts;
    private final StoryFactsReader facts;
    private final StoryWriter writer;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("story-drafter-", 0).factory());
    private final AtomicBoolean drafting = new AtomicBoolean();
    // A change whose story failed to draft is not tried again until a restart, so a model that keeps failing costs one call per change.
    private final Set<String> tried = ConcurrentHashMap.newKeySet();

    public StoryDrafter(GainStore gains, WorkspaceStore workspaces, WorkItemStore workItems, ArtifactService artifacts, StoryFactsReader facts, StoryWriter writer,
            Clock clock)
    {
        this.gains = requireNonNull(gains, "gains is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.artifacts = requireNonNull(artifacts, "artifacts is null");
        this.facts = requireNonNull(facts, "facts is null");
        this.writer = requireNonNull(writer, "writer is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Scheduled(initialDelayString = "PT6M", fixedDelayString = "PT5M", scheduler = "workflowScheduler")
    public void check()
    {
        if (!drafting.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                draftChange();
            }
            catch (RuntimeException failure) {
                log.info("A change's story could not be drafted: {}", failure.getMessage());
            }
            finally {
                drafting.set(false);
            }
        });
    }

    @PreDestroy
    public void close()
    {
        executor.shutdownNow();
    }

    /** The newest change of story size that merged lately in a watched repository and has no story yet, drafted; one a pass. */
    void draftChange()
    {
        Map<String, String> watched = workspaces.findAll().stream()
                .collect(toImmutableMap(workspace -> lower(workspace.monitoredRepository().fullName()), Workspace::id, (kept, ignored) -> kept));
        Instant since = clock.instant().minus(RECENT);
        List<GainRecord> records = gains.all();
        // Story size is the story medal's rule, first-merge bonus included, so every story medal can open its story.
        Set<String> storySized = Growth.grow(records, clock.instant()).stream()
                .flatMap(area -> area.milestones().stream())
                .filter(milestone -> milestone.kind().equals("story"))
                .map(AreaGrowth.Milestone::subject)
                .collect(toImmutableSet());
        records.stream()
                .map(GainRecord::gain)
                .filter(gain -> gain.kind() == Gain.Kind.SHIPPED && storySized.contains(gain.subject()) && gain.at().isAfter(since))
                .filter(gain -> gain.repository().map(StoryDrafter::lower).filter(watched::containsKey).isPresent())
                .sorted(Comparator.comparing(Gain::at).reversed())
                .filter(gain -> !tried.contains(changeKey(gain.subject())))
                .filter(gain -> artifacts.story(watched.get(lower(gain.repository().orElseThrow())), changeKey(gain.subject())).isEmpty())
                .findFirst()
                .ifPresent(gain -> {
                    tried.add(changeKey(gain.subject()));
                    draft(Story.Kind.CHANGE, changeKey(gain.subject()), Optional.empty(), ImmutableList.of(gain.subject()));
                });
    }

    /** Drafts an Epic's story from its work once the user concluded it, off the caller's thread; an Epic with a story keeps it. */
    public void epicConcluded(String workspaceId, String epicId)
    {
        executor.execute(() -> {
            try {
                draftEpic(workspaceId, epicId);
            }
            catch (RuntimeException failure) {
                log.info("The story of Epic {} could not be drafted: {}", epicId, failure.getMessage());
            }
        });
    }

    void draftEpic(String workspaceId, String epicId)
    {
        String key = "epic:" + epicId;
        if (artifacts.story(workspaceId, key).isPresent()) {
            return;
        }
        List<String> work = workItems.list(workspaceId).stream()
                .filter(item -> item.epicId().filter(epicId::equals).isPresent() && item.state() != WorkItem.State.DROPPED)
                .map(item -> "work:" + item.id())
                .collect(toImmutableList());
        if (!work.isEmpty()) {
            draft(Story.Kind.EPIC, key, EpicSources.localId(epicId).flatMap(workItems::find).map(WorkItem::title), work);
        }
    }

    /**
     * Drafts the story of finished items the user picked, now; the same items picked again the same day open the story they made.
     *
     * @param subjects the items, the leading one first, such as "owner/repo#12", "task:{id}" or "work:{id}"
     * @return empty when none of the items belongs to a watched repository, where a story is kept
     */
    public Optional<ArtifactView> pick(List<String> subjects)
    {
        checkArgument(!subjects.isEmpty(), "Pick at least one finished item");
        checkArgument(subjects.size() <= MAXIMUM_PICKED, "Pick at most %s finished items", MAXIMUM_PICKED);
        String key = "picked:" + lower(subjects.getFirst()) + "@" + LocalDate.ofInstant(clock.instant(), ZoneId.systemDefault());
        return facts.read(Story.Kind.PICKED, Optional.empty(), subjects).map(read -> {
            Optional<Artifact> made = artifacts.story(read.workspaceId(), key);
            return made.isPresent() ? artifacts.view(read.workspaceId(), made.get().id())
                    : writer.write(read.workspaceId(), read.commit(), new Story(key, Story.Kind.PICKED, read.items(), Story.State.DRAFT), read.facts());
        });
    }

    private void draft(Story.Kind kind, String key, Optional<String> title, List<String> subjects)
    {
        facts.read(kind, title, subjects).ifPresent(read -> writer.write(read.workspaceId(), read.commit(), new Story(key, kind, read.items(), Story.State.DRAFT), read.facts()));
    }

    private static String changeKey(String subject)
    {
        return "change:" + lower(subject);
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }
}

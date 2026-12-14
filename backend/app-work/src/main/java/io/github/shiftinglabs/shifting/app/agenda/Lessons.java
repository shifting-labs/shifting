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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.memory.MemoryService;
import io.github.shiftinglabs.shifting.app.utils.ContextText;
import io.github.shiftinglabs.shifting.core.domain.LessonDraft;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.memory.MemoryStore;
import io.github.shiftinglabs.shifting.core.store.LessonDraftStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * The lessons Today and the day's recap show: the day's drafted lesson until the user discards it, and for each pick's area the newest
 * lesson the user kept there. A kept draft becomes a memory the user owns, scoped to the change's area, so agents receive it.
 */
@Service
public class Lessons
{
    private final LessonDraftStore drafts;
    private final MemoryStore memories;
    private final MemoryService memoryService;
    private final WorkspaceStore workspaces;
    private final Clock clock;

    public Lessons(LessonDraftStore drafts, MemoryStore memories, MemoryService memoryService, WorkspaceStore workspaces, Clock clock)
    {
        this.drafts = requireNonNull(drafts, "drafts is null");
        this.memories = requireNonNull(memories, "memories is null");
        this.memoryService = requireNonNull(memoryService, "memoryService is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * @param subject the finished change it is for, such as owner/repo#12
     * @param state drafted, kept or discarded
     */
    public record Draft(String subject, String text, String state) {}

    /**
     * @param from the change it was kept from, such as #12, when a source names one
     */
    public record Kept(String text, Optional<String> from, Instant at) {}

    /** Today's draft, drafted or kept. */
    public Optional<Draft> today()
    {
        return drafts.find(day()).filter(draft -> draft.state() != LessonDraft.State.DISCARDED).map(Lessons::view);
    }

    /** The newest lesson the user kept in each item's area, by area key; a repository-wide lesson counts only for a repository-wide area. */
    public Map<String, Kept> kept(Collection<AgendaView.Item> items)
    {
        Map<String, List<Memory>> owned = new HashMap<>();
        Map<String, Kept> kept = new LinkedHashMap<>();
        for (AgendaView.Item item : items) {
            if (item.workspaceId().isEmpty() || item.area().isEmpty() || kept.containsKey(item.area().get())) {
                continue;
            }
            String area = item.area().get();
            Optional<String> folder = folder(area);
            owned.computeIfAbsent(item.workspaceId().get(), workspaceId -> memories.list(workspaceId).stream().filter(memory -> memory.origin().user()).toList())
                    .stream()
                    .filter(memory -> folder.map(path -> memory.match(path).isPresent()).orElse(memory.repositoryWide()))
                    .max(Comparator.comparing(Memory::updatedAt))
                    .ifPresent(memory -> kept.put(area, new Kept(memory.text(), from(memory), memory.updatedAt())));
        }
        return ImmutableMap.copyOf(kept);
    }

    /** Keeps today's draft in the user's words as a memory of the change's workspace, scoped to its area. */
    public synchronized Draft keep(String text)
    {
        LessonDraft draft = drafted();
        String words = Optional.ofNullable(text).orElse("").strip().replaceAll("\\s+", " ");
        checkArgument(!words.isEmpty(), "Write the lesson to keep it");
        checkArgument(words.length() <= LessonDraft.MAX_TEXT, "Keep the lesson within %s characters", LessonDraft.MAX_TEXT);
        String workspaceId = workspaces.findAll().stream()
                .filter(workspace -> workspace.monitoredRepository().fullName().equals(draft.repository()))
                .map(Workspace::id)
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "The lesson's repository has no workspace to keep it in"));
        String item = ContextText.ellipsize(draft.title(), 200);
        MemorySource source = MemorySource.user(ContextText.excerpt(words, MemorySource.MAX_QUOTE_BYTES), clock.instant(),
                new MemorySource.UserPart(MemorySource.Where.LESSON, draft.subject(), item));
        Memory memory = memoryService.create(workspaceId, Memory.Kind.RULE, Memory.titleFrom(draft.title()), words,
                draft.area().flatMap(Lessons::folder).map(path -> ImmutableList.of(path + "/")).orElse(ImmutableList.of()), ImmutableList.of(source),
                new Memory.Origin(true, "You, keeping a lesson", Optional.empty())).memory();
        LessonDraft kept = draft.kept(words, memory.id());
        drafts.save(kept);
        return view(kept);
    }

    /** Drops today's draft; nothing of it stays. */
    public synchronized Draft discard()
    {
        LessonDraft discarded = drafted().discarded();
        drafts.save(discarded);
        return view(discarded);
    }

    private LessonDraft drafted()
    {
        return drafts.find(day()).filter(draft -> draft.state() == LessonDraft.State.DRAFTED)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "No drafted lesson waits today"));
    }

    private LocalDate day()
    {
        return LocalDate.ofInstant(clock.instant(), ZoneId.systemDefault());
    }

    private static Draft view(LessonDraft draft)
    {
        return new Draft(draft.subject(), draft.text(), draft.state().name().toLowerCase(Locale.ROOT));
    }

    private static Optional<String> folder(String area)
    {
        int colon = area.indexOf(':');
        return colon < 0 || colon == area.length() - 1 ? Optional.empty() : Optional.of(area.substring(colon + 1));
    }

    private static Optional<String> from(Memory memory)
    {
        return memory.sources().stream()
                .flatMap(source -> source.user().filter(part -> part.where() == MemorySource.Where.LESSON).stream())
                .map(part -> part.id().substring(part.id().lastIndexOf('#')))
                .findFirst()
                .or(() -> memory.sources().stream().flatMap(source -> source.pullRequest().stream()).map(part -> "#" + part.number()).findFirst());
    }
}

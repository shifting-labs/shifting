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
package io.github.shiftinglabs.shifting.app.memory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.utils.ContextText;
import io.github.shiftinglabs.shifting.core.context.ContextLimits;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemoryReport;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.memory.MemoryStore;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.abbreviate;
import static java.util.Objects.requireNonNull;

/** A workspace's repository memory. Nothing here reaches the provider or starts work. */
@Service
public class MemoryService
{
    static final int PAGE_SIZE = 20;
    static final int MAX_WORKSPACE_MEMORIES = 300;
    static final int MAX_FOLD = 12;
    private static final int ASKED_OFTEN_PULL_REQUESTS = 3;
    // Turns that received a rule without any finding citing it before a fold retires it.
    static final int UNUSED_DELIVERIES = 20;
    static final String LAST_NUMBER = "memory.lastNumber";
    static final String SWITCHES = "workspace.memory.";
    private static final Duration UNDO_WINDOW = Duration.ofMinutes(10);
    private static final Comparator<Memory> LEAST_RECENTLY_ASKED = Comparator.comparing((Memory memory) -> lastAsked(memory.sources())).thenComparing(Memory::createdAt);
    private static final Logger log = LoggerFactory.getLogger(MemoryService.class);

    private final MemoryStore store;
    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final Clock clock;
    // ponytail: one lock for every memory write; per-workspace locks if writes ever contend.
    private final Object lock = new Object();
    // Deleted memories, kept for the Undo toast; a restart forgets them.
    private final Map<String, Memory> deleted = new HashMap<>();

    public MemoryService(MemoryStore store, AppSettingsStore settings, ObjectMapper mapper, Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public List<Memory> list(String workspaceId)
    {
        return store.list(workspaceId);
    }

    public Memory get(String workspaceId, String memoryId)
    {
        return store.find(memoryId).filter(memory -> memory.workspaceId().equals(workspaceId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memory " + memoryId + " is not in this workspace"));
    }

    /**
     * Literal matches among the memories the agent may see: the title or text contains the query, ignoring case, and the scope covers the
     * path. A path also finds the repository-wide memories, after the ones scoped to it, longest scope first.
     */
    public Page search(String workspaceId, Optional<String> query, Optional<String> path, int page, Optional<AgentReview.Replay> replay)
    {
        checkArgument(page >= 1, "page must be positive");
        Optional<String> needle = query.map(String::strip).filter(text -> !text.isEmpty()).map(text -> text.toLowerCase(Locale.ROOT));
        Optional<String> target = path.map(String::strip).filter(text -> !text.isEmpty());
        List<Memory> matches = visible(workspaceId, replay).stream()
                .filter(memory -> needle.isEmpty() || (memory.title() + "\n" + memory.text()).toLowerCase(Locale.ROOT).contains(needle.orElseThrow()))
                .filter(memory -> target.isEmpty() || memory.repositoryWide() || memory.match(target.orElseThrow()).isPresent())
                .sorted(Comparator.comparingInt((Memory memory) -> target.map(memory::match).orElse(OptionalInt.empty()).orElse(0)).reversed())
                .collect(toImmutableList());
        int pages = Math.max(1, (matches.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        List<Memory> slice = matches.stream().skip((long) (page - 1) * PAGE_SIZE).limit(PAGE_SIZE).collect(toImmutableList());
        return new Page(slice, page, pages, matches.size());
    }

    /**
     * Saves a new memory under the next number; numbers are never reused, so a cited {@code [m12]} always means one memory. A full workspace
     * first retires a rule to make room, and only once the new memory is known to be valid.
     */
    public Created create(String workspaceId, Memory.Kind kind, String title, String text, List<String> scope, List<MemorySource> sources, Memory.Origin origin)
    {
        synchronized (lock) {
            long number = settings.get(LAST_NUMBER).map(Long::parseLong).orElse(0L) + 1;
            Instant now = clock.instant();
            Memory memory = new Memory("m" + number, workspaceId, kind, title, text, scope, sources, origin, 1, Optional.empty(), 0, 0, ImmutableList.of(), now, now);
            Optional<Memory> retired = makeRoom(memory);
            settings.put(LAST_NUMBER, Long.toString(number));
            store.save(memory);
            return new Created(memory, retired);
        }
    }

    /**
     * Folds rules Learn saved that ask the same thing into one general rule, under the next number, with every source of the rules it
     * replaces, oldest first. The general rule is Learn's too, so a later harvest can add to it; the folded rules are deleted.
     */
    public Folded fold(String workspaceId, List<String> ids, String title, String text, List<String> scope, Memory.Origin origin)
    {
        synchronized (lock) {
            List<String> distinct = ImmutableList.copyOf(new LinkedHashSet<>(ids));
            checkArgument(distinct.size() >= 2 && distinct.size() <= MAX_FOLD, "ids: fold 2 to %s rules", MAX_FOLD);
            List<Memory> members = distinct.stream().map(id -> get(workspaceId, id)).collect(toImmutableList());
            members.forEach(member -> checkArgument(learned(member), "ids: %s is not a rule Learn saved; only those fold", member.id()));
            Map<String, MemorySource> sources = new LinkedHashMap<>();
            members.stream().flatMap(member -> member.sources().stream()).sorted(Comparator.comparing(MemorySource::at))
                    .forEach(source -> sources.putIfAbsent(source.key(), source));
            checkArgument(sources.size() <= Memory.MAX_SOURCES, "ids: these rules have %s sources together, and a rule keeps at most %s", sources.size(), Memory.MAX_SOURCES);
            long number = settings.get(LAST_NUMBER).map(Long::parseLong).orElse(0L) + 1;
            Instant now = clock.instant();
            Memory folded = new Memory("m" + number, workspaceId, Memory.Kind.RULE, title, text, scope, ImmutableList.copyOf(sources.values()), origin, 1, Optional.empty(),
                    0, 0, ImmutableList.of(), now, now);
            settings.put(LAST_NUMBER, Long.toString(number));
            store.save(folded);
            members.forEach(member -> store.delete(member.id()));
            return new Folded(folded, members);
        }
    }

    /** Retires the rules Learn saved that reviews never used: delivered to {@value #UNUSED_DELIVERIES} turns or more, cited by none, never reported. */
    public List<Memory> retireUnused(String workspaceId)
    {
        synchronized (lock) {
            List<Memory> unused = store.list(workspaceId).stream()
                    .filter(memory -> learned(memory) && memory.delivered() >= UNUSED_DELIVERIES && memory.cited() == 0 && memory.reports().isEmpty())
                    .collect(toImmutableList());
            unused.forEach(memory -> store.delete(memory.id()));
            return unused;
        }
    }

    /**
     * Undo on a fold or retirement: the removed rules come back as they were and the general rule a fold made goes. Refused when the user
     * has made the general rule theirs, or when memory has no room for the rules.
     */
    public void unfold(String workspaceId, Optional<String> generalId, List<Memory> removed)
    {
        synchronized (lock) {
            Optional<Memory> general = generalId.flatMap(store::find).filter(memory -> memory.workspaceId().equals(workspaceId));
            if (general.filter(memory -> memory.origin().user()).isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Memory " + generalId.orElseThrow() + " is yours now; change it in Memory");
            }
            if (store.list(workspaceId).size() - (general.isPresent() ? 1 : 0) + removed.size() > MAX_WORKSPACE_MEMORIES) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A workspace keeps at most " + MAX_WORKSPACE_MEMORIES + " memories; delete some to bring these back");
            }
            removed.forEach(memory -> checkArgument(memory.workspaceId().equals(workspaceId), "Memory %s is not in this workspace", memory.id()));
            general.ifPresent(memory -> store.delete(memory.id()));
            removed.forEach(store::save);
        }
    }

    /**
     * Makes room for the memory when its workspace is full: deletes, and returns, the rule Learn saved from one pull request that no finding
     * cited and no one reported and that maintainers asked for longest ago, if before the memory's newest source. A full workspace without
     * one refuses.
     */
    private Optional<Memory> makeRoom(Memory added)
    {
        List<Memory> all = store.list(added.workspaceId());
        if (all.size() < MAX_WORKSPACE_MEMORIES) {
            return Optional.empty();
        }
        Memory retired = all.stream().filter(MemoryService::retirable).min(LEAST_RECENTLY_ASKED).filter(memory -> lastAsked(memory.sources()).isBefore(lastAsked(added.sources())))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "A workspace keeps at most " + MAX_WORKSPACE_MEMORIES
                        + " memories and none can retire to make room; delete some first"));
        store.delete(retired.id());
        log.info("Memory {} of workspace {} retired to make room", retired.id(), added.workspaceId());
        return Optional.of(retired);
    }

    /** A rule Learn saved from one pull request that no finding cited and no one reported: what a full workspace retires. */
    private static boolean retirable(Memory memory)
    {
        return learned(memory) && pullRequests(memory.sources()) == 1 && memory.cited() == 0 && memory.reports().isEmpty();
    }

    /** When the newest of the sources was written. */
    static Instant lastAsked(List<MemorySource> sources)
    {
        return sources.stream().map(MemorySource::at).max(Comparator.naturalOrder()).orElseThrow();
    }

    /** Flags the memory; it stays as it is, and agents keep receiving it with the report. */
    public Memory report(String workspaceId, String memoryId, String reason, String quote, String taskId)
    {
        return saved(() -> get(workspaceId, memoryId).reported(new MemoryReport(reason, quote, taskId, clock.instant())));
    }

    /** A harvest saw the rule again; a memory the user owns stays as it is. */
    public Memory addSources(String workspaceId, String memoryId, List<MemorySource> sources)
    {
        return saved(() -> agentOwned(workspaceId, memoryId).withSources(sources, clock.instant()));
    }

    /** A harvest found a newer pull request that overrides the rule; the replaced title, text and scope stay as the previous version. */
    public Memory replace(String workspaceId, String memoryId, String title, String text, List<String> scope, List<MemorySource> sources)
    {
        return saved(() -> agentOwned(workspaceId, memoryId).replaced(title, text, scope, sources, clock.instant()));
    }

    private Memory agentOwned(String workspaceId, String memoryId)
    {
        Memory memory = get(workspaceId, memoryId);
        if (memory.origin().user()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Memory " + memoryId + " is the user's; agents never change it");
        }
        return memory;
    }

    /** A rule Learn saved: an agent's, resting on pull request discussion alone. Learn changes no other memory. */
    static boolean learned(Memory memory)
    {
        return !memory.origin().user() && memory.kind() == Memory.Kind.RULE && memory.sources().stream().allMatch(source -> source.kind() == MemorySource.Kind.PULL_REQUEST);
    }

    /** How many pull requests the sources come from. */
    static long pullRequests(List<MemorySource> sources)
    {
        return sources.stream().flatMap(source -> source.pullRequest().stream()).mapToInt(MemorySource.PullRequestPart::number).distinct().count();
    }

    /** The user's words replace the title and text; line breaks become spaces, since a memory is one paragraph. */
    public Memory edit(String workspaceId, String memoryId, long expectedVersion, String title, String text)
    {
        return saved(() -> current(workspaceId, memoryId, expectedVersion).edited(title.strip(), text.strip().replaceAll("\\s*\\R\\s*", " "), clock.instant()));
    }

    public Memory restore(String workspaceId, String memoryId, long expectedVersion)
    {
        return saved(() -> {
            Memory memory = current(workspaceId, memoryId, expectedVersion);
            checkArgument(memory.previous().isPresent(), "Memory %s has no previous version", memoryId);
            return memory.restored(clock.instant());
        });
    }

    /** The user read the reports and keeps the memory as it is. */
    public Memory keep(String workspaceId, String memoryId)
    {
        return saved(() -> get(workspaceId, memoryId).kept());
    }

    private Memory saved(Supplier<Memory> change)
    {
        synchronized (lock) {
            Memory changed = change.get();
            store.save(changed);
            return changed;
        }
    }

    public void delete(String workspaceId, String memoryId)
    {
        synchronized (lock) {
            Memory memory = get(workspaceId, memoryId);
            store.delete(memoryId);
            Instant now = clock.instant();
            deleted.values().removeIf(earlier -> earlier.updatedAt().plus(UNDO_WINDOW).isBefore(now));
            deleted.put(memoryId, new Memory(memory.id(), memory.workspaceId(), memory.kind(), memory.title(), memory.text(), memory.scope(), memory.sources(),
                    memory.origin(), memory.version(), memory.previous(), memory.delivered(), memory.cited(), memory.reports(), memory.createdAt(), now));
        }
    }

    /**
     * A rule in the user's own words, saved as written with no model: the reason they gave when resolving a review finding, or the rule
     * they wrote when dismissing a spec finding, titled by the finding and scoped to its file. The user owns it, so agents never change it.
     */
    public Memory rememberReason(String workspaceId, String findingTitle, String reason, String path, MemorySource.UserPart where)
    {
        String text = checkReason(reason);
        MemorySource source = MemorySource.user(ContextText.excerpt(text, MemorySource.MAX_QUOTE_BYTES), clock.instant(), where);
        String description = where.where() == MemorySource.Where.RESOLVE ? "You, resolving a finding" : "You, dismissing a spec finding";
        return create(workspaceId, Memory.Kind.RULE, Memory.titleFrom(findingTitle), text, ImmutableList.of(path), ImmutableList.of(source),
                new Memory.Origin(true, description, Optional.empty())).memory();
    }

    /** A reason as a memory's text, one paragraph within {@value Memory#MAX_TEXT_BYTES} bytes; checked before the finding changes. */
    public static String checkReason(String reason)
    {
        String text = Optional.ofNullable(reason).orElse("").strip().replaceAll("\\s*\\R\\s*", " ");
        checkArgument(!text.isEmpty(), "Write the reason to remember it");
        checkArgument(ContextLimits.bytes(text) <= Memory.MAX_TEXT_BYTES, "Keep the reason within %s bytes to remember it", Memory.MAX_TEXT_BYTES);
        return text;
    }

    /**
     * Undo on a transcript's Remembered row: a memory the agent saved goes, with the usual window to bring it back, and one it replaced
     * gets its previous title, text and scope back. A memory the user has made theirs since is left for them to change in Memory.
     */
    public void undoRemember(String workspaceId, String memoryId)
    {
        synchronized (lock) {
            Memory memory = get(workspaceId, memoryId);
            if (memory.origin().user()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Memory " + memoryId + " is yours now; change it in Memory");
            }
            if (memory.previous().isEmpty()) {
                delete(workspaceId, memoryId);
                return;
            }
            store.save(memory.restored(clock.instant()));
        }
    }

    public Memory undoDelete(String workspaceId, String memoryId)
    {
        synchronized (lock) {
            Memory memory = Optional.ofNullable(deleted.get(memoryId))
                    .filter(found -> found.workspaceId().equals(workspaceId) && !found.updatedAt().plus(UNDO_WINDOW).isBefore(clock.instant()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Deleting memory " + memoryId + " can no longer be undone"));
            deleted.remove(memoryId);
            store.save(memory);
            return memory;
        }
    }

    public MemorySwitches switches(String workspaceId)
    {
        return settings.get(SWITCHES + workspaceId).map(json -> {
            try {
                return mapper.readValue(json, MemorySwitches.class);
            }
            catch (JsonProcessingException failure) {
                log.warn("Memory switches of workspace {} could not be read; memory stays on", workspaceId, failure);
                return MemorySwitches.ON;
            }
        }).orElse(MemorySwitches.ON);
    }

    public MemorySwitches saveSwitches(String workspaceId, MemorySwitches switches)
    {
        try {
            settings.put(SWITCHES + workspaceId, mapper.writeValueAsString(switches));
            return switches;
        }
        catch (JsonProcessingException failure) {
            throw new IllegalStateException("Memory switches could not be saved", failure);
        }
    }

    /**
     * Each specification a spec check used becomes a SPEC memory scoped to the checked directory, or widens the one it already has.
     * A memory the user owns stays as it is. It never fails the check: a full workspace keeps what it has.
     */
    public void rememberSpecs(String workspaceId, String directory, List<String> urls, String taskId)
    {
        for (String url : new LinkedHashSet<>(urls)) {
            try {
                synchronized (lock) {
                    Optional<Memory> existing = store.list(workspaceId).stream()
                            .filter(memory -> memory.kind() == Memory.Kind.SPEC && memory.sources().stream().anyMatch(source -> source.url().equals(Optional.of(url))))
                            .findFirst();
                    if (existing.isPresent()) {
                        Memory memory = existing.orElseThrow();
                        if (!memory.origin().user() && !memory.repositoryWide() && memory.match(directory).isEmpty() && memory.scope().size() < Memory.MAX_SCOPE) {
                            store.save(memory.rescoped(ImmutableList.<String>builder().addAll(memory.scope()).add(directory).build(), clock.instant()));
                        }
                        continue;
                    }
                }
                String text = "Implements the specification at " + url + ".";
                create(workspaceId, Memory.Kind.SPEC, Memory.titleFrom("Specification at " + url.replaceFirst("^https://", "")),
                        ContextLimits.bytes(text) <= Memory.MAX_TEXT_BYTES ? text : "Implements the specification linked in its source.",
                        ImmutableList.of(directory), ImmutableList.of(MemorySource.page(url, "", clock.instant(), Optional.empty())),
                        new Memory.Origin(false, "Spec check of " + directory, Optional.of(taskId)));
            }
            catch (RuntimeException failure) {
                log.warn("The spec memory for {} could not be saved", url, failure);
            }
        }
    }

    private Memory current(String workspaceId, String memoryId, long expectedVersion)
    {
        Memory memory = get(workspaceId, memoryId);
        if (memory.version() != expectedVersion) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Memory " + memoryId + " changed since you opened it; reload it and try again");
        }
        return memory;
    }

    /**
     * Whether maintainers asked for the rule on enough pull requests that breaking it is worth a comment by itself, also about wording or style.
     * Sources are not enough, since one long thread leaves many. A rule reported wrong waits for the user.
     */
    static boolean askedOften(Memory memory)
    {
        return memory.kind() != Memory.Kind.RECIPE && memory.reports().isEmpty() && pullRequests(memory.sources()) >= ASKED_OFTEN_PULL_REQUESTS;
    }

    /** "PR #31201 @alice · 3 PRs, asked often": the first source, how many pull requests the memory rests on, and {@link #askedOften}. */
    public static String sourceLabel(Memory memory)
    {
        MemorySource first = memory.sources().getFirst();
        String head = switch (first.kind()) {
            case PULL_REQUEST -> first.pullRequest().map(part -> "PR #" + part.number() + " @" + part.author() + (part.merged() ? "" : ", closed")).orElseThrow();
            case PAGE -> "Page " + first.url().orElseThrow().replaceFirst("^https://", "");
            case USER -> "the user's words";
            case COMMAND -> "passed at " + abbreviate(first.command().orElseThrow().commit());
        };
        long pullRequests = pullRequests(memory.sources());
        return pullRequests > 1 ? head + " · " + pullRequests + " PRs" + (askedOften(memory) ? ", asked often" : "") : head;
    }

    /** The workspace's memories as an agent may see them: every one, or for a replay those it could have known, as it could have known them. */
    public List<Memory> visible(String workspaceId, Optional<AgentReview.Replay> replay)
    {
        return store.list(workspaceId).stream().flatMap(memory -> seenBy(replay, memory).stream()).collect(toImmutableList());
    }

    /**
     * The memory as an agent sees it: as it is, or for a replay only when the replay could have known it, with the reports written before its
     * cutoff. A later report could name the replayed pull request's own answer.
     */
    public static Optional<Memory> seenBy(Optional<AgentReview.Replay> replay, Memory memory)
    {
        if (replay.isEmpty()) {
            return Optional.of(memory);
        }
        Instant cutoff = replay.orElseThrow().cutoff();
        return knownBefore(memory, replay.orElseThrow()) ? Optional.of(memory.reportedBefore(cutoff)) : Optional.empty();
    }

    /**
     * Whether a replay could have known the memory when the maintainers first reviewed: every source, of any kind, was written
     * before the cutoff, none comes from the replayed pull request, and the user has not edited it since. Reports leave a memory's
     * update time, so for a memory the user owns it is the time of their last edit.
     */
    public static boolean knownBefore(Memory memory, AgentReview.Replay replay)
    {
        if (memory.origin().user() && !memory.updatedAt().isBefore(replay.cutoff())) {
            return false;
        }
        return memory.sources().stream().allMatch(source -> source.at().isBefore(replay.cutoff())
                && source.pullRequest().filter(part -> part.number() == replay.number()).isEmpty());
    }

    /** What an agent learns about a report with the memory. */
    public static Optional<String> flag(Memory memory)
    {
        return memory.reports().stream().reduce((first, second) -> second).map(report -> "reported wrong: " + report.reason());
    }

    /** The general rule a fold made, and the rules it replaced as they were. */
    public record Folded(Memory rule, List<Memory> folded)
    {
        public Folded
        {
            requireNonNull(rule, "rule is null");
            folded = ImmutableList.copyOf(folded);
        }
    }

    /** A new memory, and the rule a full workspace retired to make room for it. */
    public record Created(Memory memory, Optional<Memory> retired)
    {
        public Created
        {
            requireNonNull(memory, "memory is null");
            requireNonNull(retired, "retired is null");
        }
    }

    public record Page(List<Memory> memories, int page, int pages, int total)
    {
        public Page
        {
            memories = ImmutableList.copyOf(memories);
        }
    }
}

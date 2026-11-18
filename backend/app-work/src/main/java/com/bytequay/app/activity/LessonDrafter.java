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
package com.bytequay.app.activity;

import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.app.agent.runtime.LaneAgents;
import com.bytequay.app.agent.runtime.WorkflowAgentTasks;
import com.bytequay.app.repository.github.GitHubHarvestClient;
import com.bytequay.app.repository.github.GitHubHarvestClient.Note;
import com.bytequay.app.repository.github.GitHubHarvestClient.PullDiscussion;
import com.bytequay.app.service.ai.TextOnlyHelper;
import com.bytequay.app.service.credentials.CredentialService;
import com.bytequay.app.service.settings.AgentModelSetting;
import com.bytequay.app.service.settings.AgentModelType;
import com.bytequay.app.service.settings.ModelSettingsService;
import com.bytequay.core.domain.Gain;
import com.bytequay.core.domain.GainRecord;
import com.bytequay.core.domain.LessonDraft;
import com.bytequay.core.domain.RepoRef;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.memory.MemorySource;
import com.bytequay.core.memory.MemoryStore;
import com.bytequay.core.store.GainStore;
import com.bytequay.core.store.LessonDraftStore;
import com.bytequay.core.store.WorkspaceStore;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static com.bytequay.app.utils.ContextText.unfence;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * Once a day, after the day's hardest finish, asks the development model for one sentence the user could keep for their agents: a lesson
 * from the finished change's review discussion. Only a change of done-card size in a repository with a workspace, and without a lesson
 * yet, gets one. The draft waits for the user, who keeps, edits or discards it; nothing becomes a memory here.
 */
@Component
public class LessonDrafter
{
    // A draft shows on the finish's done card, which starts at this effort.
    static final int DRAFT_EFFORT = 4;
    static final int NOTES = 12;
    static final int NOTE_CHARACTERS = 400;
    static final String NONE = "NONE";

    private static final Logger log = LoggerFactory.getLogger(LessonDrafter.class);
    private static final Duration RETRY = Duration.ofHours(1);
    private static final Duration MAXIMUM_RUNTIME = Duration.ofMinutes(2);
    private static final String INSTRUCTIONS = """
            You draft one lesson a developer may keep for their coding agents, from a code change that just finished and its review \
            discussion. Reply with one sentence of at most 140 characters and nothing else: a concrete rule for this repository, saying what \
            to do or avoid and where, such as "Read snapshot ids from committed metadata, not the staged copy." Prefer what a reviewer asked \
            to change or what had to be fixed. Use only the facts given: no names, no pull request numbers, no praise. When the discussion \
            holds nothing worth keeping, reply NONE.""";

    private final GainStore gains;
    private final LessonDraftStore drafts;
    private final WorkspaceStore workspaces;
    private final MemoryStore memories;
    private final CredentialService credentials;
    private final GitHubHarvestClient github;
    private final ModelSettingsService models;
    private final LaneAgents agents;
    private final TextOnlyHelper textOnly;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("lesson-drafter-", 0).factory());
    private final AtomicBoolean drafting = new AtomicBoolean();
    private volatile Instant tried = Instant.MIN;
    private volatile LocalDate answered = LocalDate.MIN;

    public LessonDrafter(GainStore gains, LessonDraftStore drafts, WorkspaceStore workspaces, MemoryStore memories, CredentialService credentials,
            GitHubHarvestClient github, ModelSettingsService models, LaneAgents agents, TextOnlyHelper textOnly, Clock clock)
    {
        this.gains = requireNonNull(gains, "gains is null");
        this.drafts = requireNonNull(drafts, "drafts is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.memories = requireNonNull(memories, "memories is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.github = requireNonNull(github, "github is null");
        this.models = requireNonNull(models, "models is null");
        this.agents = requireNonNull(agents, "agents is null");
        this.textOnly = requireNonNull(textOnly, "textOnly is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Scheduled(initialDelayString = "PT4M", fixedDelayString = "PT1M", scheduler = "workflowScheduler")
    public void check()
    {
        if (!drafting.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                draftIfDue();
            }
            catch (RuntimeException failure) {
                log.info("The day's lesson could not be drafted: {}", failure.getMessage());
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

    void draftIfDue()
    {
        Instant now = clock.instant();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.ofInstant(now, zone);
        // One answer a day, even NONE; a failure before the answer tries again an hour later.
        if (answered.equals(today) || now.isBefore(tried.plus(RETRY)) || drafts.find(today).isPresent()) {
            return;
        }
        Map<String, String> repositories = workspaces.findAll().stream()
                .collect(toImmutableMap(workspace -> workspace.monitoredRepository().fullName(), Workspace::id, (kept, ignored) -> kept));
        Optional<GainRecord> hardest = hardest(gains.all(), today.atStartOfDay(zone).toInstant(), repositories);
        if (hardest.isEmpty()) {
            return;
        }
        tried = now;
        Gain gain = hardest.get().gain();
        String repository = repository(gain.subject());
        AgentModelSetting model = models.agentModel(AgentModelType.DEVELOPMENT, Optional.empty());
        AgentLaneId lane = new AgentLaneId(model.configId());
        agents.checkWorkspaceAccess(lane, Optional.empty());
        WorkflowAgentTasks.requireReady(agents, lane, Optional.of(model.model()));
        String[] name = repository.split("/", 2);
        Optional<PullDiscussion> discussion = github.discussion(credentials.resolveGitHubCredential().token(), RepoRef.of(name[0], name[1]), number(gain.subject()));
        String answer = textOnly.answer(model, facts(hardest.get(), discussion), INSTRUCTIONS, "The day's lesson could not be drafted", MAXIMUM_RUNTIME, "lesson-draft");
        answered = today;
        String area = hardest.get().area();
        lesson(answer).ifPresent(text -> drafts.save(new LessonDraft(today, now, gain.subject(), gain.title(), repository,
                Optional.of(area).filter(key -> key.contains(":")), text, LessonDraft.State.DRAFTED, Optional.empty())));
    }

    /** Today's finished change with the most effort, of done-card size, in a repository with a workspace and without a lesson from it yet. */
    Optional<GainRecord> hardest(List<GainRecord> records, Instant start, Map<String, String> repositories)
    {
        return records.stream()
                .filter(record -> !record.gain().at().isBefore(start) && record.gain().effort() >= DRAFT_EFFORT)
                .filter(record -> record.gain().kind() == Gain.Kind.SHIPPED || record.gain().kind() == Gain.Kind.UNBLOCKED)
                .filter(record -> record.gain().subject().matches(".+/.+#[1-9][0-9]*") && repositories.containsKey(repository(record.gain().subject())))
                .sorted(Comparator.comparingInt((GainRecord record) -> record.gain().effort()).reversed().thenComparing(record -> record.gain().at()))
                .filter(record -> !learned(repositories.get(repository(record.gain().subject())), record.gain().subject()))
                .findFirst();
    }

    /** Whether a memory already rests on the change: a lesson kept from it, or a source in it. */
    private boolean learned(String workspaceId, String subject)
    {
        int number = number(subject);
        return memories.list(workspaceId).stream().flatMap(memory -> memory.sources().stream())
                .anyMatch(source -> source.user().filter(part -> part.where() == MemorySource.Where.LESSON && part.id().equals(subject)).isPresent()
                        || source.pullRequest().filter(part -> part.number() == number).isPresent());
    }

    /** The change, its effort's facts, then the review discussion people wrote: code threads first, a few notes each within a size. */
    static String facts(GainRecord record, Optional<PullDiscussion> discussion)
    {
        Gain gain = record.gain();
        String change = "Change: \"%s\" in %s, which the user %s.".formatted(gain.title(), record.area().replace(":", ", area "),
                gain.kind() == Gain.Kind.SHIPPED ? "wrote and merged" : "reviewed before it merged");
        String effort = gain.facts().map(facts -> "\nEffort: %d changed lines, %d days open, %d review rounds after the first, %d failed checks fixed."
                .formatted(facts.changedLines(), facts.daysOpen(), facts.rounds(), facts.repairs())).orElse("");
        List<String> notes = discussion.stream()
                .flatMap(pull -> Stream.concat(
                        pull.threads().stream().flatMap(thread -> thread.comments().stream().map(note -> note(thread.path().map(path -> path + ": ").orElse(""), note))),
                        Stream.concat(pull.reviews().stream(), pull.comments().stream()).map(note -> note("", note))))
                .flatMap(Optional::stream)
                .limit(NOTES)
                .toList();
        return change + effort + (notes.isEmpty() ? "\nNo review discussion." : "\nReview discussion:\n" + String.join("\n", notes));
    }

    private static Optional<String> note(String where, Note note)
    {
        String body = note.body().strip().replaceAll("\\s+", " ");
        if (note.bot() || body.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of("- " + where + (body.length() > NOTE_CHARACTERS ? body.substring(0, NOTE_CHARACTERS) + "…" : body));
    }

    /** One sentence within the limit, on one line, without quotes around it; NONE or anything else gives no draft. */
    static Optional<String> lesson(String answer)
    {
        String text = unfence(answer).strip().replaceAll("\\s+", " ").replaceAll("^[\"“]|[\"”]$", "").strip();
        return Optional.of(text)
                .filter(value -> !value.isEmpty() && !value.replaceAll("[.!]$", "").toUpperCase(Locale.ROOT).equals(NONE))
                .filter(value -> value.length() <= LessonDraft.MAX_TEXT && value.split(" ").length >= 3);
    }

    private static String repository(String subject)
    {
        return subject.substring(0, subject.lastIndexOf('#'));
    }

    private static int number(String subject)
    {
        return Integer.parseInt(subject.substring(subject.lastIndexOf('#') + 1));
    }
}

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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentAttention;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventJson;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentAttentionStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.QuestionToolInput;
import io.github.shiftinglabs.shifting.app.activity.Growth;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.core.discussion.DiscussionMessage;
import io.github.shiftinglabs.shifting.core.discussion.TaskDiscussion;
import io.github.shiftinglabs.shifting.core.discussion.TaskDiscussionStore;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.AssistantConversation;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.Story;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.memory.MemoryStore;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.ArtifactStore;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/**
 * Gathers a story's facts from what Shifting stores, with no provider or network call: each finished item, the tasks behind its changes,
 * what the user told those agents and answered them, the questions they asked about the work in the Assistant and Artifacts, the lessons
 * and memories kept, the reviews and fixes, and the merges. Every read is bounded and every text clipped.
 */
@Service
public class StoryFactsReader
{
    static final int TEXT = 280;
    static final int DETAIL = 600;
    static final int MOMENTS = 80;
    private static final int CONVERSATIONS = 50;
    private static final int ARTIFACT_EVENTS = 2000;
    private static final Duration KEPT = Duration.ofDays(90);
    private static final Duration AROUND = Duration.ofDays(1);
    private static final String MAKE_THE_PAGE = "Make the page.";
    // Turns Shifting sends on its own, whose words are not the user's.
    private static final List<String> MACHINE_TURNS = ImmutableList.of("review-fix:", "assistant-continuation:", "related-work:", "ci-restart:", "ci-autofix:");
    private static final Set<Activity.Verb> REVIEWS = ImmutableSet.of(Activity.Verb.APPROVED, Activity.Verb.CHANGES_REQUESTED, Activity.Verb.REVIEWED);

    private final PullRequestStore pullRequests;
    private final PrDetailStore details;
    private final GainStore gains;
    private final ActivityStore activities;
    private final WorkspaceStore workspaces;
    private final WorkItemStore workItems;
    private final PullRequestTaskService pullRequestTasks;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final TaskLogStore logs;
    private final AgentAttentionStore attention;
    private final AgentApprovalStore approvals;
    private final TaskDiscussionStore discussions;
    private final AgentReviewStore reviews;
    private final MemoryStore memories;
    private final AssistantStore assistant;
    private final ArtifactStore artifacts;
    private final CredentialService credentials;
    private final Clock clock;

    public StoryFactsReader(PullRequestStore pullRequests, PrDetailStore details, GainStore gains, ActivityStore activities, WorkspaceStore workspaces,
            WorkItemStore workItems, PullRequestTaskService pullRequestTasks, AgentTaskStore tasks, AgentTurnStore turns, TaskLogStore logs,
            AgentAttentionStore attention, AgentApprovalStore approvals, TaskDiscussionStore discussions, AgentReviewStore reviews, MemoryStore memories,
            AssistantStore assistant, ArtifactStore artifacts, CredentialService credentials, Clock clock)
    {
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.gains = requireNonNull(gains, "gains is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.logs = requireNonNull(logs, "logs is null");
        this.attention = requireNonNull(attention, "attention is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.discussions = requireNonNull(discussions, "discussions is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.memories = requireNonNull(memories, "memories is null");
        this.assistant = requireNonNull(assistant, "assistant is null");
        this.artifacts = requireNonNull(artifacts, "artifacts is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * A story's facts and where it is kept.
     *
     * @param workspaceId the workspace of the repository with most of the items
     * @param commit the commit the work ended at, which the reader shows under the page
     */
    public record Read(String workspaceId, String commit, List<Story.Item> items, StoryFacts facts) {}

    /** One finished item and what lies behind it. */
    private record Entry(String subject, String title, Optional<String> repository, Optional<PullRequest> pullRequest, List<AgentTask> tasks, Instant finished,
            int effort, Optional<Gain.Facts> facts, Optional<String> unblocked) {}

    /**
     * The facts of a story over these items; empty when none of them belongs to a watched repository, where a story could be kept.
     *
     * @param subjects the items, the leading one first: "owner/repo#12", "task:{id}" or "work:{id}"; a work item stands for its changes and tasks
     */
    public Optional<Read> read(Story.Kind kind, Optional<String> title, List<String> subjects)
    {
        Map<String, Workspace> watched = workspaces.findAll().stream()
                .collect(toImmutableMap(workspace -> lower(workspace.monitoredRepository().fullName()), Function.identity(), (kept, ignored) -> kept));
        Map<String, List<GainRecord>> gained = new HashMap<>();
        Growth.withFirstMerges(gains.all()).forEach(record -> gained.computeIfAbsent(lower(record.gain().subject()), ignored -> new ArrayList<>()).add(record));
        List<Entry> entries = expand(subjects).stream().flatMap(subject -> entry(subject, watched, gained).stream()).collect(toImmutableList());
        Map<String, Long> byRepository = new LinkedHashMap<>();
        entries.forEach(entry -> entry.repository().filter(repo -> watched.containsKey(lower(repo))).ifPresent(repo -> byRepository.merge(lower(repo), 1L, Long::sum)));
        Optional<Workspace> home = byRepository.entrySet().stream().max(Map.Entry.comparingByValue()).map(entry -> watched.get(entry.getKey()));
        if (home.isEmpty()) {
            return Optional.empty();
        }
        Optional<String> viewer = credentials.cachedLogin();
        List<Activity> ledger = activities.since(clock.instant().minus(KEPT));
        List<StoryFacts.Moment> moments = new ArrayList<>();
        Set<String> refs = new LinkedHashSet<>();
        Set<TaskId> told = new LinkedHashSet<>();
        for (Entry entry : entries) {
            entry.pullRequest().ifPresent(pr -> {
                moments.addAll(pullRequest(pr, entry, viewer, ledger));
                refs.add("pr:" + lower(pr.repo()) + "#" + pr.number());
                Optional.ofNullable(watched.get(lower(pr.repo()))).ifPresent(workspace -> moments.addAll(agentReviews(workspace.id(), pr)));
            });
            entry.tasks().stream().filter(task -> told.add(task.id())).forEach(task -> {
                moments.addAll(task(task, home.get().id()));
                refs.add("task:" + task.id());
            });
        }
        Instant start = Stream.concat(moments.stream().map(StoryFacts.Moment::at), entries.stream().map(Entry::finished)).min(Comparator.naturalOrder()).orElseThrow();
        Instant end = entries.stream().map(Entry::finished).max(Comparator.naturalOrder()).orElseThrow();
        moments.addAll(lessons(home.get().id(), entries, told));
        moments.addAll(assistantQuestions(refs, start.minus(AROUND), end.plus(AROUND)));
        moments.addAll(artifactQuestions(home.get().id(), start.minus(AROUND), end.plus(AROUND)));
        List<StoryFacts.Moment> kept = moments.stream().sorted(Comparator.comparing(StoryFacts.Moment::at)).skip(Math.max(0, moments.size() - MOMENTS))
                .collect(toImmutableList());
        Entry leading = entries.getFirst();
        StoryFacts facts = new StoryFacts(kind, title.orElse(leading.title()), home.get().monitoredRepository().fullName(),
                entries.stream().map(entry -> new StoryFacts.Item(entry.subject(), entry.title(), entry.finished(), entry.effort(), entry.facts(), entry.unblocked()))
                        .collect(toImmutableList()),
                kept);
        String commit = entries.stream().filter(entry -> entry.pullRequest().isPresent()).max(Comparator.comparing(Entry::finished))
                .flatMap(entry -> details.find(entry.pullRequest().get().id())).map(detail -> detail.raw().headSha()).filter(sha -> !sha.isBlank())
                .orElse("unknown");
        return Optional.of(new Read(home.get().id(), commit, entries.stream().map(entry -> new Story.Item(entry.subject(), entry.title())).collect(toImmutableList()), facts));
    }

    /** A work item stands for the changes and tasks linked to it; one with neither stays an item of its own. */
    private List<String> expand(List<String> subjects)
    {
        Set<String> expanded = new LinkedHashSet<>();
        for (String subject : subjects) {
            if (!subject.startsWith("work:")) {
                expanded.add(subject);
                continue;
            }
            List<String> linked = workItems.find(subject.substring("work:".length())).stream()
                    .flatMap(item -> item.links().stream())
                    .flatMap(link -> switch (link.reference().kind()) {
                        case PULL_REQUEST -> Stream.of(link.reference().key());
                        case TASK -> Stream.of("task:" + link.reference().key());
                        case ISSUE, JIRA -> Stream.<String>empty();
                    })
                    .collect(toImmutableList());
            if (linked.isEmpty()) {
                expanded.add(subject);
            }
            expanded.addAll(linked);
        }
        return ImmutableList.copyOf(expanded);
    }

    private Optional<Entry> entry(String subject, Map<String, Workspace> watched, Map<String, List<GainRecord>> gained)
    {
        List<Gain> found = gained.getOrDefault(lower(subject), ImmutableList.of()).stream().map(GainRecord::gain).collect(toImmutableList());
        Optional<Gain> best = found.stream().filter(gain -> gain.kind() == Gain.Kind.SHIPPED || gain.kind() == Gain.Kind.UNBLOCKED).max(Comparator.comparingInt(Gain::effort))
                .or(() -> found.stream().max(Comparator.comparingInt(Gain::effort)));
        Optional<PullRequestRef> numbered = PullRequestRef.parse(subject);
        if (numbered.isPresent()) {
            String repo = numbered.get().repoFullName();
            int number = numbered.get().number();
            Optional<PullRequest> pr = pullRequests.findIdByRepoAndNumber(repo, number).flatMap(pullRequests::findById);
            List<AgentTask> behind = Optional.ofNullable(watched.get(lower(repo))).flatMap(workspace -> pullRequestTasks.find(workspace.id(), repo, number)).stream()
                    .collect(toImmutableList());
            String title = pr.map(PullRequest::title).or(() -> best.map(Gain::title)).orElse(subject);
            Instant finished = pr.flatMap(value -> Optional.ofNullable(value.mergedAt())).or(() -> best.map(Gain::at)).orElse(clock.instant());
            return Optional.of(new Entry(pr.map(value -> value.repo() + "#" + value.number()).orElse(subject), title, Optional.of(pr.map(PullRequest::repo).orElse(repo)), pr,
                    behind, finished, best.map(Gain::effort).orElse(1), best.flatMap(Gain::facts), best.filter(gain -> gain.kind() == Gain.Kind.UNBLOCKED).flatMap(Gain::from)));
        }
        if (subject.startsWith("task:")) {
            return taskId(subject.substring("task:".length())).flatMap(tasks::find).map(task -> new Entry(subject, task.title(),
                    Optional.of(task.repository().owner() + "/" + task.repository().name()), Optional.empty(), ImmutableList.of(task),
                    task.terminalAt().orElse(task.updatedAt()), best.map(Gain::effort).orElse(1), Optional.empty(), Optional.empty()));
        }
        if (subject.startsWith("work:")) {
            return workItems.find(subject.substring("work:".length())).map(item -> new Entry(subject, item.title(),
                    workspaces.findById(item.workspaceId()).map(workspace -> workspace.monitoredRepository().fullName()), Optional.empty(), ImmutableList.of(),
                    item.updatedAt(), best.map(Gain::effort).orElse(1), Optional.empty(), Optional.empty()));
        }
        return Optional.empty();
    }

    /** A change's own moments: opened, the user's reviews, failed checks fixed, merged. */
    private List<StoryFacts.Moment> pullRequest(PullRequest pr, Entry entry, Optional<String> viewer, List<Activity> ledger)
    {
        String key = "#" + pr.number();
        List<StoryFacts.Moment> moments = new ArrayList<>();
        if (pr.createdAt() != null) {
            String opened = pr.mine(viewer) ? "You opened " + key : key + " by " + pr.author() + " opened";
            moments.add(moment(pr.createdAt(), StoryFacts.Kind.STARTED, opened + ", " + pr.title()));
        }
        ledger.stream().filter(activity -> REVIEWS.contains(activity.verb()) && activity.subject().equalsIgnoreCase(entry.subject()))
                .forEach(activity -> moments.add(moment(activity.at(), StoryFacts.Kind.REVIEWED, switch (activity.verb()) {
                    case APPROVED -> "You approved " + key;
                    case CHANGES_REQUESTED -> "You asked for changes on " + key;
                    default -> "You reviewed " + key;
                })));
        Optional<Instant> merged = Optional.ofNullable(pr.mergedAt());
        pullRequests.findCheckRepairs(pr.id()).stream().filter(at -> merged.filter(at::isAfter).isEmpty())
                .forEach(at -> moments.add(moment(at, StoryFacts.Kind.FIXED, "A failed check on " + key + " was fixed")));
        merged.ifPresent(at -> moments.add(moment(at, StoryFacts.Kind.MERGED, key + " merged" + entry.unblocked().map(login -> ", unblocking " + login).orElse(""))));
        return moments;
    }

    /** Agents' reviews of the change: what they found and fixed, and what the user asked them. */
    private List<StoryFacts.Moment> agentReviews(String workspaceId, PullRequest pr)
    {
        String key = "#" + pr.number();
        List<StoryFacts.Moment> moments = new ArrayList<>();
        for (AgentReview review : reviews.listReviews(workspaceId)) {
            if (!review.repo().equalsIgnoreCase(pr.repo()) || review.number().isEmpty() || review.number().getAsInt() != pr.number()) {
                continue;
            }
            List<ReviewFinding> findings = reviews.listFindings(review.id());
            String raised = findings.isEmpty() ? "" : " and raised " + count(findings.size(), "finding");
            moments.add(moment(review.createdAt(), StoryFacts.Kind.REVIEWED, "An agent reviewed " + key + raised));
            List<ReviewFinding> fixed = findings.stream().filter(finding -> finding.state() == ReviewFinding.State.RESOLVED && finding.resolvedByTaskId().isPresent())
                    .collect(toImmutableList());
            String titles = fixed.stream().map(ReviewFinding::title).limit(3).reduce((left, right) -> left + "; " + right).orElse("");
            fixed.stream().map(ReviewFinding::updatedAt).max(Comparator.naturalOrder())
                    .ifPresent(at -> moments.add(moment(at, StoryFacts.Kind.FIXED, count(fixed.size(), "review finding") + " on " + key + " fixed: " + titles)));
            moments.addAll(asked(reviews.listMessages(review.id()), message -> message.author() == ReviewMessage.Author.USER, ReviewMessage::body, ReviewMessage::createdAt,
                    "You asked the review of " + key + ": "));
        }
        return moments;
    }

    /** A task's moments: started, what the user told it, what it asked them and what they answered, and their questions about its answers. */
    private List<StoryFacts.Moment> task(AgentTask task, String homeWorkspace)
    {
        List<StoryFacts.Moment> moments = new ArrayList<>();
        moments.add(moment(task.createdAt(), StoryFacts.Kind.STARTED, "You started the agent task \"" + task.title() + "\""));
        Set<String> theirs = turns.list(task.id()).stream()
                .filter(turn -> turn.developmentOrigin().isEmpty() && MACHINE_TURNS.stream().noneMatch(turn.idempotencyKey()::startsWith))
                .map(turn -> turn.id().toString())
                .collect(ImmutableSet.toImmutableSet());
        Map<String, String> answers = new HashMap<>();
        List<AgentEventEnvelope> said = new ArrayList<>();
        // The log's index gives every turn's words and final answer, however long the task ran.
        for (AgentEventEnvelope event : logs.readMarked(task.id(), EnumSet.of(LogMark.USER, LogMark.ANSWER))) {
            Optional<String> turn = event.turnId().map(Object::toString);
            if (turn.isEmpty() || !theirs.contains(turn.get())) {
                continue;
            }
            if (event.payload() instanceof AgentEventPayload.UserMessage) {
                said.add(event);
            }
            event.rootAnswer().ifPresent(answer -> answers.put(turn.get(), answer));
        }
        for (AgentEventEnvelope event : said) {
            String words = ((AgentEventPayload.UserMessage) event.payload()).text().strip();
            if (words.isEmpty()) {
                continue;
            }
            Optional<String> answer = event.turnId().map(Object::toString).map(answers::get).map(text -> clip(text, DETAIL));
            moments.add(words.endsWith("?")
                    ? new StoryFacts.Moment(event.occurredAt(), StoryFacts.Kind.ASKED, clip("You asked the agent: " + words, TEXT), answer)
                    : new StoryFacts.Moment(event.occurredAt(), StoryFacts.Kind.GUIDED, clip("You told the agent: " + words, TEXT), answer));
        }
        moments.addAll(decisions(task, homeWorkspace));
        for (TaskDiscussion discussion : discussions.listByTask(task.id().toString())) {
            moments.addAll(asked(discussion.messages(), message -> message.author() == DiscussionMessage.Author.USER, DiscussionMessage::body, DiscussionMessage::createdAt,
                    "You asked about the agent's answer: "));
        }
        return moments;
    }

    /** The questions the task's agent asked the user, with what they answered when that was kept. */
    private List<StoryFacts.Moment> decisions(AgentTask task, String homeWorkspace)
    {
        List<StoryFacts.Moment> moments = new ArrayList<>();
        Set<String> workspaceIds = ImmutableSet.of(task.workspaceId().orElse(homeWorkspace));
        for (AgentAttention answered : attention.answered(workspaceIds, task.createdAt())) {
            if (!answered.taskId().equals(task.id())) {
                continue;
            }
            Optional<AgentApproval> approval = approvals.find(ApprovalId.valueOf(answered.id()));
            ProviderApprovalRequest request = approval.map(value -> value.request().providerRequest()).orElse(null);
            if (request == null || !request.requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL)) {
                continue;
            }
            Map<String, String> chosen = approval.flatMap(AgentApproval::decision).map(ApprovalDecision::answers).orElse(ImmutableMap.of());
            for (String question : questions(request.detail())) {
                Optional<String> answer = Optional.ofNullable(chosen.get(question)).map(text -> clip("You answered: " + text, DETAIL));
                Instant at = answered.resolvedAt().orElse(answered.occurredAt());
                moments.add(new StoryFacts.Moment(at, StoryFacts.Kind.DECIDED, clip("The agent asked: " + question, TEXT), answer));
            }
        }
        return moments;
    }

    /** Lessons and memories kept from the changes or the tasks. */
    private List<StoryFacts.Moment> lessons(String workspaceId, List<Entry> entries, Set<TaskId> tasks)
    {
        Set<String> subjects = entries.stream().map(entry -> lower(entry.subject())).collect(ImmutableSet.toImmutableSet());
        Set<String> taskIds = tasks.stream().map(Object::toString).collect(ImmutableSet.toImmutableSet());
        List<StoryFacts.Moment> moments = new ArrayList<>();
        for (Memory memory : memories.list(workspaceId)) {
            boolean lesson = memory.sources().stream().flatMap(source -> source.user().stream())
                    .anyMatch(part -> part.where() == MemorySource.Where.LESSON && subjects.contains(lower(part.id())));
            boolean related = lesson
                    || memory.origin().taskId().filter(taskIds::contains).isPresent()
                    || memory.sources().stream().anyMatch(source -> source.user()
                            .filter(part -> part.where() == MemorySource.Where.TASK_MESSAGE && taskIds.contains(part.id())).isPresent()
                            || source.pullRequest().filter(part -> entries.stream().anyMatch(entry -> numbered(entry.subject(), part.number(), source.url()))).isPresent());
            if (related) {
                moments.add(moment(memory.createdAt(), StoryFacts.Kind.LEARNED, lesson ? "You kept a lesson: " + memory.text() : "A memory was kept: " + memory.title()));
            }
        }
        return moments;
    }

    /** The user's questions in Assistant conversations that showed the changes or tasks, with the replies, within the work's dates. */
    private List<StoryFacts.Moment> assistantQuestions(Set<String> refs, Instant from, Instant to)
    {
        List<StoryFacts.Moment> moments = new ArrayList<>();
        for (AssistantConversation conversation : assistant.conversations(CONVERSATIONS)) {
            if (conversation.served().keySet().stream().noneMatch(refs::contains)) {
                continue;
            }
            moments.addAll(asked(assistant.items(conversation.id()).stream().filter(item -> item.kind() == AssistantItem.Kind.USER || item.kind() == AssistantItem.Kind.REPLY)
                            .filter(item -> !item.at().isBefore(from) && !item.at().isAfter(to)).collect(toImmutableList()),
                    item -> item.kind() == AssistantItem.Kind.USER, AssistantItem::text, AssistantItem::at, "You asked the Assistant: "));
        }
        return moments;
    }

    /** The user's questions in the workspace's Artifacts conversations during the work, with the answers; the writer keeps those about it. */
    private List<StoryFacts.Moment> artifactQuestions(String workspaceId, Instant from, Instant to)
    {
        List<StoryFacts.Moment> moments = new ArrayList<>();
        for (Artifact conversation : artifacts.list(workspaceId)) {
            if (conversation.story().isPresent() || conversation.updatedAt().isBefore(from) || conversation.createdAt().isAfter(to)) {
                continue;
            }
            Map<String, String> answers = new HashMap<>();
            List<AgentEventEnvelope> asked = new ArrayList<>();
            for (String json : artifacts.events(workspaceId, conversation.id(), 0, ARTIFACT_EVENTS)) {
                AgentEventEnvelope event = event(json);
                if (event.source().parentProviderThreadId().isPresent() || event.turnId().isEmpty()) {
                    continue;
                }
                if (event.payload() instanceof AgentEventPayload.UserMessage message && !message.text().strip().equals(MAKE_THE_PAGE)
                        && !event.occurredAt().isBefore(from) && !event.occurredAt().isAfter(to)) {
                    asked.add(event);
                }
                event.rootAnswer().ifPresent(answer -> answers.put(event.turnId().get().toString(), answer));
            }
            asked.forEach(event -> moments.add(new StoryFacts.Moment(event.occurredAt(), StoryFacts.Kind.ASKED,
                    clip("You asked in Artifacts: " + ((AgentEventPayload.UserMessage) event.payload()).text().strip(), TEXT),
                    Optional.ofNullable(answers.get(event.turnId().get().toString())).map(text -> clip(text, DETAIL)))));
        }
        return moments;
    }

    /** Each question the user asked in a thread, with the next answer to it; an answer pairs with the oldest question still open. */
    static <T> List<StoryFacts.Moment> asked(List<T> thread, Predicate<T> mine, Function<T, String> text, Function<T, Instant> at, String lead)
    {
        List<StoryFacts.Moment> moments = new ArrayList<>();
        List<T> open = new ArrayList<>();
        for (T message : thread) {
            if (mine.test(message)) {
                open.add(message);
                continue;
            }
            if (!open.isEmpty()) {
                T question = open.removeFirst();
                moments.add(new StoryFacts.Moment(at.apply(question), StoryFacts.Kind.ASKED, clip(lead + text.apply(question).strip(), TEXT),
                        Optional.of(clip(text.apply(message).strip(), DETAIL))));
            }
        }
        open.forEach(question -> moments.add(new StoryFacts.Moment(at.apply(question), StoryFacts.Kind.ASKED, clip(lead + text.apply(question).strip(), TEXT), Optional.empty())));
        return moments;
    }

    /** The questions of an AskUserQuestion request, from its documented detail. */
    static List<String> questions(String detail)
    {
        return QuestionToolInput.parse(detail).questions().stream().map(QuestionToolInput.Question::question).filter(text -> !text.isBlank()).collect(toImmutableList());
    }

    private static boolean numbered(String subject, int number, Optional<String> url)
    {
        return PullRequestRef.parse(subject)
                .filter(ref -> ref.number() == number && url.map(link -> lower(link).contains("/" + lower(ref.repoFullName()) + "/")).orElse(true))
                .isPresent();
    }

    private static Optional<TaskId> taskId(String value)
    {
        try {
            return Optional.of(TaskId.valueOf(value));
        }
        catch (IllegalArgumentException notOne) {
            return Optional.empty();
        }
    }

    private static AgentEventEnvelope event(String json)
    {
        try {
            return AgentEventJson.read(json.getBytes(UTF_8));
        }
        catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static StoryFacts.Moment moment(Instant at, StoryFacts.Kind kind, String text)
    {
        return new StoryFacts.Moment(at, kind, clip(text, TEXT), Optional.empty());
    }

    private static String count(int count, String noun)
    {
        return count == 1 ? "1 " + noun : count + " " + noun + "s";
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }
}

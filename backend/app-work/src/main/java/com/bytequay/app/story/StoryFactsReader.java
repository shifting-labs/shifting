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
package com.bytequay.app.story;

import com.bytequay.agent.core.AgentApproval;
import com.bytequay.agent.core.AgentAttention;
import com.bytequay.agent.core.AgentEventEnvelope;
import com.bytequay.agent.core.AgentEventJson;
import com.bytequay.agent.core.AgentEventPayload;
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.ApprovalDecision;
import com.bytequay.agent.core.ApprovalId;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentAttentionStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.core.store.TaskLogStore;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.app.agent.PullRequestTaskService;
import com.bytequay.app.service.credentials.CredentialService;
import com.bytequay.core.discussion.DiscussionMessage;
import com.bytequay.core.discussion.TaskDiscussion;
import com.bytequay.core.discussion.TaskDiscussionStore;
import com.bytequay.core.domain.Activity;
import com.bytequay.core.domain.Artifact;
import com.bytequay.core.domain.AssistantConversation;
import com.bytequay.core.domain.AssistantItem;
import com.bytequay.core.domain.Gain;
import com.bytequay.core.domain.GainRecord;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.Story;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.memory.Memory;
import com.bytequay.core.memory.MemorySource;
import com.bytequay.core.memory.MemoryStore;
import com.bytequay.core.review.AgentReview;
import com.bytequay.core.review.AgentReviewStore;
import com.bytequay.core.review.ReviewFinding;
import com.bytequay.core.review.ReviewMessage;
import com.bytequay.core.store.ActivityStore;
import com.bytequay.core.store.ArtifactStore;
import com.bytequay.core.store.AssistantStore;
import com.bytequay.core.store.GainStore;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PullRequestStore;
import com.bytequay.core.store.WorkItemStore;
import com.bytequay.core.store.WorkspaceStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/**
 * Gathers a story's facts from what ByteQuay stores, with no provider or network call: each finished item, the tasks behind its changes,
 * what the user told those agents and answered them, the questions they asked about the work in the Assistant and Artifacts, the lessons
 * and memories kept, the reviews and fixes, and the merges. Every read is bounded and every text clipped.
 */
@Service
public class StoryFactsReader
{
    static final int TEXT = 280;
    static final int DETAIL = 600;
    static final int MOMENTS = 80;
    private static final int LOG_PAGE = 1000;
    // ponytail: a task's log is read 20 pages deep at most; a longer one tells its story from its start.
    private static final int LOG_PAGES = 20;
    private static final int CONVERSATIONS = 50;
    private static final int ARTIFACT_EVENTS = 2000;
    private static final Duration KEPT = Duration.ofDays(90);
    private static final Duration AROUND = Duration.ofDays(1);
    private static final String MAKE_THE_PAGE = "Make the page.";
    private static final Pattern NUMBERED = Pattern.compile("(.+/.+)#(\\d+)");
    // Turns ByteQuay sends on its own, whose words are not the user's.
    private static final List<String> MACHINE_TURNS = ImmutableList.of("review-fix:", "assistant-continuation:", "related-work:", "ci-restart:", "ci-autofix:");
    private static final Set<Activity.Verb> REVIEWS = ImmutableSet.of(Activity.Verb.APPROVED, Activity.Verb.CHANGES_REQUESTED, Activity.Verb.REVIEWED);
    private static final ObjectMapper JSON = new ObjectMapper();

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
        gains.all().forEach(record -> gained.computeIfAbsent(lower(record.gain().subject()), ignored -> new ArrayList<>()).add(record));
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
        Matcher numbered = NUMBERED.matcher(subject);
        if (numbered.matches()) {
            String repo = numbered.group(1);
            int number = Integer.parseInt(numbered.group(2));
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
        long after = 0;
        for (int page = 0; page < LOG_PAGES; page++) {
            List<AgentEventEnvelope> events = logs.readAfter(task.id(), after, LOG_PAGE);
            for (AgentEventEnvelope event : events) {
                Optional<String> turn = event.turnId().map(Object::toString);
                if (turn.isEmpty() || !theirs.contains(turn.get())) {
                    continue;
                }
                if (event.payload() instanceof AgentEventPayload.UserMessage && event.source().parentProviderThreadId().isEmpty()) {
                    said.add(event);
                }
                event.rootAnswer().ifPresent(answer -> answers.put(turn.get(), answer));
            }
            if (events.size() < LOG_PAGE) {
                break;
            }
            after = events.getLast().sequence();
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
        try {
            JsonNode root = JSON.readTree(detail);
            List<String> found = new ArrayList<>();
            root.path("questions").forEach(question -> Optional.ofNullable(question.path("question").textValue()).filter(text -> !text.isBlank()).ifPresent(found::add));
            return ImmutableList.copyOf(found);
        }
        catch (IOException notJson) {
            return ImmutableList.of();
        }
    }

    private static boolean numbered(String subject, int number, Optional<String> url)
    {
        Matcher matcher = NUMBERED.matcher(subject);
        return matcher.matches() && Integer.parseInt(matcher.group(2)) == number
                && url.map(link -> lower(link).contains("/" + lower(matcher.group(1)) + "/")).orElse(true);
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

    static String clip(String text, int length)
    {
        String flat = text.replaceAll("\\s+", " ").strip();
        return flat.length() <= length ? flat : flat.substring(0, length - 1).strip() + "…";
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }
}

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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.QuestionToolInput;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Act;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Anchor;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Card;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Card.CardBuilder;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Confirm;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Decide;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Fact;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Finding;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Findings;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Held;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Hide;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Message;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Option;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Pull;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.RequestReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Restart;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ResumeReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Row;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.StopTurn;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Stuck;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Subject;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Words;
import io.github.shiftinglabs.shifting.app.discussion.HeldReply;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.notices.ResultDigest;
import io.github.shiftinglabs.shifting.app.notices.ResultDigestService;
import io.github.shiftinglabs.shifting.app.notices.TaskWatchdog;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.utils.HiddenMarks;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.store.DelegatedPickStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionHomeSubjects.isLogin;
import static io.github.shiftinglabs.shifting.app.companion.CompanionHomeSubjects.taskId;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.complete;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.path;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static io.github.shiftinglabs.shifting.app.companion.CompanionTaskReader.firstSentence;
import static io.github.shiftinglabs.shifting.core.domain.StableIds.stableId;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.joining;

/**
 * The cards the agents' tasks raise on the phone's Home: what waits on the user's word, what failed or got stuck, and what was delivered; and
 * the rows of the tasks at work.
 */
@Component
class CompanionHomeTaskCards
{
    private static final int FINDINGS = 10;
    private static final int LABEL = 200;
    private static final int MESSAGES = 6;
    // A question the reviewer has not answered in this long is no longer shown as being answered.
    private static final Duration REPLY_WAIT = Duration.ofMinutes(10);
    private static final Pattern FENCED = Pattern.compile("```[^\\n]*\\n(.*?)\\n?```", Pattern.DOTALL);
    // Claude's request is its tool's input, after this sentence when it would leave the sandbox.
    private static final String OUTSIDE = "Runs outside Claude's filesystem sandbox with host file access.\n";
    private static final Pattern DELETES = Pattern.compile("(?:^|[\\s;&|(])(?:rm|rmdir|unlink|shred)\\s|\\bgit\\s+clean\\b|\\s-delete\\b");
    private static final Pattern QUIET = Pattern.compile("^Quiet (\\d+ min)(?: · last: (.+))?$");
    private static final Pattern LONG_RUN = Pattern.compile(" has run (\\d+ min)");
    private static final int USUAL_REVIEWS = 20;
    private static final Set<String> REVIEWED = ImmutableSet.of("APPROVED", "CHANGES_REQUESTED", "COMMENTED", "DISMISSED");

    private final CompanionHomeSubjects subjects;
    private final ResultDigestService digests;
    private final ReviewFixService reviewFixes;
    private final AgentApprovalStore approvals;
    private final DelegatedPickStore delegated;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final AgentReviewStore reviewStore;
    private final TaskWatchdog watchdog;
    private final CompanionTaskReader taskReader;
    private final PullRequestService pullService;
    private final PullRequestStore pullRequests;
    private final CredentialService credentials;
    private final ObjectMapper mapper;
    private final Clock clock;

    CompanionHomeTaskCards(CompanionHomeSubjects subjects, ResultDigestService digests, ReviewFixService reviewFixes, AgentApprovalStore approvals, DelegatedPickStore delegated,
            AgentTaskStore tasks, AgentTurnStore turns, AgentReviewStore reviewStore, TaskWatchdog watchdog, CompanionTaskReader taskReader, PullRequestService pullService,
            PullRequestStore pullRequests, CredentialService credentials, ObjectMapper mapper, Clock clock)
    {
        this.subjects = requireNonNull(subjects, "subjects is null");
        this.digests = requireNonNull(digests, "digests is null");
        this.reviewFixes = requireNonNull(reviewFixes, "reviewFixes is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.delegated = requireNonNull(delegated, "delegated is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.reviewStore = requireNonNull(reviewStore, "reviewStore is null");
        this.watchdog = requireNonNull(watchdog, "watchdog is null");
        this.taskReader = requireNonNull(taskReader, "taskReader is null");
        this.pullService = requireNonNull(pullService, "pullService is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * The card of a notice, when it shows one.
     *
     * @param also what the notice's pull request needs that its task was not asked yet, which goes with a Retry
     */
    Optional<Card> of(AppNotice notice, Optional<String> also)
    {
        if (taskId(notice.taskId()).isEmpty()) {
            return Optional.of(untasked(notice));
        }
        if (notice.id().startsWith("approval:")) {
            return decision(notice.id().substring("approval:".length()), Optional.of(notice));
        }
        if (notice.id().startsWith("replies:")) {
            return held(notice);
        }
        return switch (notice.kind()) {
            case QUESTION -> notice.id().startsWith("question:") ? Optional.of(asked(notice)) : Optional.empty();
            case STUCK -> notice.turnId().map(turn -> stuck(notice, turn));
            case FAILURE, RECOVERY, CI_ATTENTION -> Optional.of(failed(notice, also));
            case QUEUE_PAUSED -> Optional.of(card(notice, "failed", "waiting", "Queued messages are paused.").context(ImmutableList.of(notice.message())).build());
            case TURN_FINISHED -> AppNoticeService.reaches(notice) || notice.reviewId().isPresent() ? result(notice) : Optional.empty();
            case APPROVAL, NEXT_WORK -> Optional.empty();
        };
    }

    /** The card of a decision a task's agent waits on, while it waits. */
    Optional<Card> decision(String approvalId)
    {
        return decision(approvalId, Optional.empty());
    }

    /** The sentence a pending decision's card shows, for the phone's unlocked notification. */
    Optional<String> decisionVerdict(String approvalId)
    {
        return decision(approvalId).map(Card::verdict);
    }

    /** The sentence a result's card shows, for the phone's unlocked notification, whether or not it has a next step. */
    String resultVerdict(AppNotice notice)
    {
        return resultVerdict(notice, digest(notice));
    }

    /** Tasks at work, the longest running first, each with what it does now. */
    List<Row> rows(List<RunningTask> working, Set<String> stuckShown)
    {
        List<Row> rows = new ArrayList<>();
        for (RunningTask task : working) {
            Optional<TaskId> id = task.status() == RunningTask.Status.RUNNING ? taskId(task.id()) : Optional.empty();
            if (id.isEmpty()) {
                continue;
            }
            Optional<AgentTurn> turn = turns.findActive(id.orElseThrow()).filter(found -> found.state().active());
            // A turn that looks stuck with no card saying so keeps its one action on the row, beside the title: Restart, or Stop for a review's turn.
            Optional<Stuck> stuck = turn.filter(_ -> !stuckShown.contains(task.id())).flatMap(found -> watchdog.stuck(found.id()).map(why -> {
                String turnId = found.id().toString();
                return new Stuck(why.since().toEpochMilli(), Optional.of(task.kind() == RunningTask.Kind.REVIEW ? stop(task.id(), turnId)
                        : restart("Restart", task.id(), turnId, why.reason())));
            }));
            Optional<String> pullRequest = task.pullRequestNumber().stream().mapToObj(number -> task.repository() + "#" + number).findFirst();
            rows.add(new Row("row:" + task.id(), task.id(), task.workspaceId(), text(task.title(), 2000), turn.flatMap(taskReader::step), task.startedAt().toEpochMilli(),
                    stuck, subjects.links(Optional.of(task.id()), pullRequest, Optional.empty(), Optional.of(task.workspaceId()), CompanionHomeSubjects.running(task))));
        }
        rows.sort(Comparator.comparingLong(Row::startedAt));
        return rows;
    }

    /** A task's card: what it is about, its words, the moment it counts from, and Dismiss. */
    private static CardBuilder card(String id, String kind, Subject subject, String taskId, Instant since, String verdict)
    {
        return Card.saying(id, kind, subject, verdict).taskId(taskId(taskId).map(TaskId::toString)).since(Optional.of(since.toEpochMilli()))
                .dismiss(Optional.of(Option.dismiss(id)));
    }

    private CardBuilder card(AppNotice notice, String kind, String state, String verdict)
    {
        return card("notice:" + notice.id(), kind, subjects.notice(notice, state), notice.taskId(), notice.occurredAt(), verdict);
    }

    /** The card with its Asked by row: the agent, and the user's own task it asks from. */
    private static Card asking(Card card, AgentTask task)
    {
        return card.toBuilder().asked(Optional.of(text(RunningTask.agent(task.laneId()) + " · " + task.title(), 200))).build();
    }

    /** The task gets these words, as its composer sends them. */
    private static Words say(AppNotice notice, String words)
    {
        return new Words(notice.workspaceId(), notice.taskId(), Optional.of(words));
    }

    private static Option choice(int index, String label, Act act)
    {
        return Option.of("choice." + index, text(label, LABEL), text("Answered: " + label, 200), act);
    }

    /**
     * A notice that names no task: a question about a rule, an offer to decide more for the user, a question an artifact missed, or what a
     * rule did. Its words show, with Dismiss, as the Mac's own card answers it. Its id is a name derived from the notice's, whose shape the
     * phone may not take.
     */
    private static Card untasked(AppNotice notice)
    {
        String id = "notice:" + stableId(notice.id());
        return Card.saying(id, "fyi", CompanionHomeSubjects.task("waiting", notice.title(), Optional.empty(), Optional.empty()), notice.message())
                .since(Optional.of(notice.occurredAt().toEpochMilli())).dismiss(Optional.of(Option.dismiss(id)))
                .context(notice.kind() == AppNotice.Kind.QUESTION ? ImmutableList.of("Answer it in Shifting on the Mac.") : ImmutableList.of()).build();
    }

    /** A card the task's agent waits on, while it waits; its notice, when listed, names the pull request it is about. */
    private Optional<Card> decision(String approvalId, Optional<AppNotice> notice)
    {
        Optional<AgentApproval> found;
        try {
            found = approvals.find(ApprovalId.valueOf(approvalId));
        }
        catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        Optional<AgentApproval> waiting = found.filter(approval -> approval.pending() && approval.request().expiresAt().isAfter(now)
                && turns.find(approval.request().turnId()).filter(turn -> turn.state().active()).isPresent());
        if (waiting.isEmpty()) {
            return Optional.empty();
        }
        AgentApproval approval = waiting.orElseThrow();
        // A CI repair's card belongs to its development task's page, which the notice names.
        String taskId = notice.map(AppNotice::taskId).orElse(approval.request().taskId().toString());
        Optional<AgentTask> task = tasks.find(TaskId.valueOf(taskId)).filter(owner -> owner.workspaceId().isPresent());
        if (task.isEmpty()) {
            return Optional.empty();
        }
        String agent = RunningTask.agent(task.orElseThrow().laneId());
        ProviderApprovalRequest card = approval.request().providerRequest();
        String id = "decision:" + approval.request().id().toString().toLowerCase(Locale.ROOT);
        Subject subject = notice.flatMap(AppNotice::pullRequest).flatMap(PullRequestRef::parse)
                .map(ref -> subjects.pull(ref.repoFullName(), ref.number(), task.orElseThrow().workspaceId()))
                .orElseGet(() -> CompanionHomeSubjects.task(task.orElseThrow(), "waiting"));
        Optional<DelegatedPick> pick = delegated.find(approval.request().id().toString());
        try {
            return Optional.of(asking(card.requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL)
                    ? question(id, approval, card, agent, subject, taskId, pick)
                    : approval(id, approval, card, agent, subject, taskId, pick), task.orElseThrow()));
        }
        catch (IllegalArgumentException unreadable) {
            return Optional.empty();
        }
    }

    /**
     * An approval as the Mac's card reads it: what runs, what it needs, the risky facts first; then Allow once, for the task, or Deny. Nobody may
     * allow what they weren't shown, so Allow is there only while the card holds the whole request.
     */
    private Card approval(String id, AgentApproval approval, ProviderApprovalRequest card, String agent, Subject subject, String taskId, Optional<DelegatedPick> pick)
    {
        String detail = card.detail();
        boolean wrapped = detail.startsWith(OUTSIDE);
        Optional<JsonNode> input = json(wrapped ? detail.substring(OUTSIDE.length()) : detail);
        // Shifting's own tools: the words are what gets sent, so the card shows them. No line in them, or in a command, is read as a fact.
        boolean sends = card.kind() == ProviderApprovalRequest.Kind.TOOL && input.isEmpty();
        List<String> lines = sends || card.command().isPresent() ? ImmutableList.of() : detail.lines().toList();
        Optional<String> command = card.command().or(() -> input.flatMap(fields -> said(fields, "command").or(() -> said(fields, "url"))))
                .or(() -> Optional.of(detail).filter(line -> card.kind() == ProviderApprovalRequest.Kind.COMMAND && input.isEmpty() && !line.isBlank()))
                .map(HiddenMarks::drawn);
        Optional<String> why = input.flatMap(fields -> said(fields, "description")).or(() -> tagged(lines, "Reason:"));
        boolean writes = card.kind() == ProviderApprovalRequest.Kind.FILE_CHANGE;
        Optional<String> path = input.flatMap(fields -> said(fields, "file_path").or(() -> said(fields, "notebook_path"))).or(() -> tagged(lines, "Requested write root:"))
                // A lone file is the whole detail.
                .or(() -> Optional.of(detail).filter(_ -> writes && input.isEmpty() && lines.size() == 1)).map(HiddenMarks::drawn).filter(value -> complete(value, 300));
        boolean outside = wrapped || !card.sandboxed() && card.kind() == ProviderApprovalRequest.Kind.COMMAND;
        boolean deletes = command.filter(line -> DELETES.matcher(line).find()).isPresent();
        List<String> hosts = card.scope().map(scope -> scope.hosts()).orElse(ImmutableList.of());

        List<Fact> facts = new ArrayList<>();
        if (outside) {
            facts.add(new Fact("shield-off", "outside the sandbox", "risk", false));
        }
        tagged(lines, "Additional permissions:").filter(_ -> !outside).ifPresent(permissions -> facts.add(new Fact("shield-off", text(permissions, 300), "risk", false)));
        if (deletes) {
            facts.add(new Fact("trash-2", "deletes files", "risk", false));
        }
        if (!hosts.isEmpty() || tagged(lines, "Network approval:").isPresent()) {
            facts.add(new Fact("globe", text(hosts.isEmpty() ? "network access" : "network: " + String.join(", ", hosts), 300), "warn", false));
        }
        path.ifPresent(value -> facts.add(new Fact("folder", value, "neutral", true)));

        String verdict;
        if (card.kind() == ProviderApprovalRequest.Kind.COMMAND) {
            verdict = why.map(value -> agent + " wants to " + lowerFirst(stripped(HiddenMarks.drawn(value))) + ".")
                    .orElse(agent + " wants to run a command" + (outside ? " outside the sandbox." : "."));
        }
        else if (writes || path.isPresent()) {
            verdict = agent + " wants to write outside the project folder.";
        }
        else {
            verdict = card.title().endsWith(".") ? card.title() : card.title() + ".";
        }
        String words = HiddenMarks.drawn(sends ? detail : unshown(card, input, Stream.of(command, path).flatMap(Optional::stream).toList()));
        List<String> context = sentWords(words);
        boolean whole = fits(context) && command.stream().allMatch(line -> complete(line, Card.COMMAND));
        if (writes && detail.isBlank()) {
            whole = false;
            facts.addFirst(new Fact("circle-alert", "doesn't say which files", "warn", false));
        }
        else if (!whole) {
            facts.addFirst(new Fact("circle-alert", "too long to show here; allow it on your computer", "warn", false));
        }
        else if (!words.isEmpty()) {
            // The phone folds them over the answer.
            facts.add(new Fact("file-text", plural(words.lines().count(), "line") + " in Context", "neutral", false));
        }
        Optional<Confirm> confirm = command.filter(_ -> deletes)
                .map(line -> new Confirm(text("This command deletes files" + (outside ? " outside the sandbox" : "") + ": " + line, 600), "Allow the delete"));
        String approvalId = approval.request().id().toString();
        // A notification, and a phone that has no Home yet, know a request only from the Mac's status and answer allowOnce whatever that left out.
        // What only this card shows has another name to allow it by, so such an answer is refused.
        String allow = CompanionAttentionReader.shows(card) ? "allowOnce" : "allowShown";
        List<Option> options = new ArrayList<>();
        if (!whole) {
            options.add(Option.onPhone("open", "Open", "Opened"));
        }
        for (ProviderApprovalRequest.Decision offered : card.availableDecisions()) {
            if (!whole && offered != ProviderApprovalRequest.Decision.DENY) {
                continue;
            }
            options.add(switch (offered) {
                case ALLOW_ONCE -> Option.of(allow, "Allow once", "Allowed once", new Decide(approvalId, true, false, ImmutableMap.of())).withConfirm(confirm);
                case ALLOW_FOR_TASK -> Option.of("allowForTask", "Allow for this task", "Allowed for this task", new Decide(approvalId, true, true, ImmutableMap.of()))
                        .withConfirm(confirm);
                case DENY -> Option.of("deny", "Deny", "Denied", new Decide(approvalId, false, false, ImmutableMap.of()))
                        .withConfirm(Optional.of(new Confirm(agent + " stops before this step and asks how to go on.", "Deny")));
            });
        }
        // The Assistant's own pick for this card goes first.
        pick.filter(found -> found.pick() == DelegatedPick.Pick.ALLOW).ifPresent(_ -> recommend(options, allow));
        if (context.isEmpty()) {
            context = Stream.of(why.filter(value -> !verdict.contains(lowerFirst(stripped(value)))), Optional.of(card.title()).filter(title -> !title.equals(verdict)))
                    .flatMap(Optional::stream).toList();
        }
        return card(id, "approval", subject, taskId, approval.request().requestedAt(), verdict).deadline(Optional.of(approval.request().expiresAt().toEpochMilli()))
                .command(command).facts(facts).options(options).context(context).build();
    }

    /** What a request asks for that its card has no place of its own for: a tool's other arguments, several files, or words that name no tool. */
    private static String unshown(ProviderApprovalRequest card, Optional<JsonNode> input, List<String> shown)
    {
        if (card.kind() == ProviderApprovalRequest.Kind.COMMAND) {
            return "";
        }
        return input.map(fields -> fields.properties().stream().filter(field -> !shown.contains(HiddenMarks.drawn(field.getValue().asText())))
                        .map(field -> field.getKey() + ": " + (field.getValue().isTextual() ? field.getValue().asText() : field.getValue())).collect(joining("\n")))
                .orElseGet(() -> shown.contains(HiddenMarks.drawn(card.detail())) ? "" : card.detail());
    }

    /** What a card would send, in as many context lines as it takes. Words that do not fit are never dropped silently: the last line says so. */
    static List<String> sentWords(String detail)
    {
        ImmutableList.Builder<String> lines = ImmutableList.builder();
        String rest = detail.strip();
        for (int line = 1; line < Card.CONTEXT && !rest.isEmpty(); line++) {
            String piece = text(rest, 1000);
            int paragraph = piece.lastIndexOf('\n');
            if (piece.length() < rest.length() && paragraph > 0) {
                piece = piece.substring(0, paragraph);
            }
            lines.add(piece);
            rest = rest.substring(piece.length()).strip();
        }
        return rest.isEmpty() ? lines.build() : lines.add("There is more. Read all of it on your computer.").build();
    }

    /** Whether {@link #sentWords} fit, as its last line is kept for saying that they did not. */
    static boolean fits(List<String> sentWords)
    {
        return sentWords.size() < Card.CONTEXT;
    }

    /** A question a task asks mid-turn: one question's offered answers, one tap each, or the user's own words. */
    private Card question(String id, AgentApproval approval, ProviderApprovalRequest card, String agent, Subject subject, String taskId, Optional<DelegatedPick> pick)
    {
        List<QuestionToolInput.Question> questions = QuestionToolInput.parse(card.detail()).questions();
        if (questions.isEmpty()) {
            throw new IllegalArgumentException("A question card without questions");
        }
        String approvalId = approval.request().id().toString();
        Optional<Long> deadline = Optional.of(approval.request().expiresAt().toEpochMilli());
        if (questions.size() > 1) {
            return card(id, "question", subject, taskId, approval.request().requestedAt(), agent + " has " + questions.size() + " questions before it goes on.")
                    .deadline(deadline).context(questions.stream().map(QuestionToolInput.Question::question).toList()).build();
        }
        QuestionToolInput.Question only = questions.getFirst();
        // A question or an answer longer than its place on the card is in the Context whole. What doesn't fit there either is answered on the computer.
        List<String> cut = Stream.concat(Stream.of(only.question()).filter(asked -> !complete(asked, Card.VERDICT)),
                only.options().stream().map(QuestionToolInput.Option::label).filter(label -> !complete(label, LABEL))).toList();
        List<String> context = sentWords(String.join("\n\n", cut));
        if (!fits(context)) {
            return card(id, "question", subject, taskId, approval.request().requestedAt(), only.question()).deadline(deadline)
                    .options(ImmutableList.of(Option.onPhone("open", "Open", "Opened"))).context(context).build();
        }
        List<Option> options = new ArrayList<>();
        if (!only.multiSelect()) {
            List<QuestionToolInput.Option> offered = only.options();
            for (int index = 0; index < offered.size(); index++) {
                String label = offered.get(index).label();
                options.add(choice(index, label, new Decide(approvalId, true, false, ImmutableMap.of(only.question(), label))));
            }
            pick.filter(found -> found.pick() == DelegatedPick.Pick.ANSWER).ifPresent(found -> Optional.ofNullable(found.answers().get(only.question()))
                    .flatMap(answer -> IntStream.range(0, offered.size()).filter(index -> offered.get(index).label().equals(answer)).boxed().findFirst())
                    .ifPresent(index -> recommend(options, "choice." + index)));
        }
        if (options.size() > Card.OPTIONS) {
            context = Stream.concat(context.stream(), Stream.of((options.size() - Card.OPTIONS) + " more answers on the Mac")).toList();
        }
        Option words = Option.of("answer", "Answer", "Answered", new Decide(approvalId, true, false, ImmutableMap.of(only.question(), "")));
        return card(id, "question", subject, taskId, approval.request().requestedAt(), only.question()).deadline(deadline).options(options).context(context)
                .answer(Optional.of(words)).build();
    }

    /** A question a turn ended with: its offered answers go to the task as the next message, as the Mac's card sends them. */
    private Card asked(AppNotice notice)
    {
        List<String> source = digest(notice).map(ResultDigest::options).filter(options -> !options.isEmpty())
                .or(() -> notice.report().map(AssistantReport::options)).orElse(ImmutableList.of());
        List<Option> options = new ArrayList<>();
        for (int index = 0; index < source.size(); index++) {
            options.add(choice(index, source.get(index), say(notice, source.get(index))));
        }
        delegated.find(notice.id()).filter(found -> found.pick() == DelegatedPick.Pick.ANSWER).ifPresent(found -> IntStream.range(0, source.size())
                .filter(index -> found.answers().containsValue(source.get(index))).boxed().findFirst()
                .ifPresent(index -> recommend(options, "choice." + index)));
        Card card = card(notice, "question", "waiting", notice.message()).options(options)
                .context(notice.report().flatMap(AssistantReport::assessment).filter(read -> !read.equals(notice.message())).stream().toList())
                .answer(Optional.of(Option.of("answer", "Answer", "Answered", new Words(notice.workspaceId(), notice.taskId(), Optional.empty())))).build();
        return tasks.find(TaskId.valueOf(notice.taskId())).map(task -> asking(card, task)).orElse(card);
    }

    /** A turn the watchdog finds stuck, in its own words, with Restart first and Stop; a review's turn takes Stop only, as its follow-ups go through the review. */
    private Card stuck(AppNotice notice, String turnId)
    {
        Matcher quiet = QUIET.matcher(notice.message());
        String verdict;
        Fact fact;
        if (quiet.matches()) {
            verdict = "No output for " + quiet.group(1) + Optional.ofNullable(quiet.group(2)).map(last -> "; the last step was " + stripped(last)).orElse("") + ".";
            fact = new Fact("clock", "no output " + quiet.group(1), "warn", false);
        }
        else {
            verdict = stripped(notice.message()) + ".";
            Matcher run = LONG_RUN.matcher(notice.message());
            fact = new Fact("clock", run.find() ? "running " + run.group(1) : "looks stuck", "warn", false);
        }
        List<Option> options = notice.reviewId().isPresent() ? ImmutableList.of(stop(notice.taskId(), turnId))
                : ImmutableList.of(restart("Restart from the last step", notice.taskId(), turnId, notice.message()), stop(notice.taskId(), turnId));
        return card(notice, "stuck", "running", verdict).facts(ImmutableList.of(fact)).options(options).build();
    }

    /** Stops the stuck turn and, once it has stopped, sends the task Shifting's own short follow-up saying why. */
    private static Option restart(String label, String taskId, String turnId, String why)
    {
        Matcher quiet = QUIET.matcher(why);
        String words = "Continue where you left off; " + (quiet.matches() ? "the last step had no output for " + quiet.group(1) : "it looked stuck: " + stripped(why)) + ".";
        return Option.of("restart", label, "Restarting", new Restart(taskId, turnId, text(words, 1000)));
    }

    private static Option stop(String taskId, String turnId)
    {
        return Option.of("stop", "Stop this turn", "Stopped", new StopTurn(taskId, turnId))
                .withConfirm(Optional.of(new Confirm("Stops the task after the current command. Changes so far stay on the branch.", "Stop")));
    }

    /** Failed work, and the way forward the Mac's own card offers: retry a turn, re-review, or fix or rerun failing checks. */
    private Card failed(AppNotice notice, Optional<String> also)
    {
        Optional<ResultDigest.Pull> pull = digest(notice).flatMap(ResultDigest::pull);
        List<Option> options = new ArrayList<>();
        List<String> context = new ArrayList<>();
        String verdict;
        if (notice.kind() == AppNotice.Kind.CI_ATTENTION) {
            verdict = "CI Autofix needs you: " + notice.message();
            pull.ifPresent(found -> options.addAll(checkOptions(notice, found)));
        }
        else if (notice.kind() == AppNotice.Kind.RECOVERY) {
            verdict = notice.message();
        }
        else if (notice.reviewId().isPresent()) {
            verdict = "The review of " + notice.pullRequest().orElse(notice.title()) + " didn’t finish.";
            context.add(notice.message());
            options.add(Option.of("rereview", "Re-review", "Re-review started", new ResumeReview(notice.reviewId().orElseThrow())));
        }
        else if (taskEnded(notice)) {
            verdict = "The task failed and has ended.";
            context.add(notice.message());
        }
        else {
            verdict = "The last turn failed: " + notice.message();
            options.add(Option.of("retry", "Retry", "Retried", say(notice, "Try again." + also.map(words -> "\n\n" + words).orElse(""))));
        }
        return card(notice, "failed", "failed", verdict).facts(pull.map(CompanionHomeTaskCards::pullFacts).orElse(ImmutableList.of())).options(options).context(context).build();
    }

    /** Fix the failing checks through the task, in the words the Mac's Let Shifting fix CI sends, or run them again. The checks' names are not the user's. */
    private List<Option> checkOptions(AppNotice notice, ResultDigest.Pull pull)
    {
        List<ResultDigest.Check> failing = failing(pull);
        Optional<PullRequestRef> ref = notice.pullRequest().flatMap(PullRequestRef::parse);
        if (failing.isEmpty() || ref.isEmpty()) {
            return ImmutableList.of();
        }
        String words = "Checks are failing on PR #" + pull.number() + ". Read their logs and fix them.";
        String agent = tasks.find(TaskId.valueOf(notice.taskId())).map(task -> RunningTask.agent(task.laneId())).orElse("the agent");
        return ImmutableList.of(
                Option.of("fixChecks", "Ask " + agent + " to fix it", "Fix requested", say(notice, words)),
                Option.of("rerunChecks", "Rerun failed checks", "Rerunning " + plural(failing.size(), "check"),
                        new Pull("rerun", notice.workspaceId(), ref.orElseThrow().repoFullName(), pull.number(), Optional.empty())));
    }

    /** Replies Auto-Review fix holds before they post on their own: post them now, or keep them back. */
    private Optional<Card> held(AppNotice notice)
    {
        List<HeldReply> replies = tasks.find(TaskId.valueOf(notice.taskId())).map(reviewFixes::held).orElse(ImmutableList.of());
        if (replies.isEmpty()) {
            return Optional.empty();
        }
        Instant postAt = replies.stream().map(HeldReply::postAt).min(Comparator.naturalOrder()).orElseThrow();
        List<String> context = replies.stream().map(reply -> reply.author().map(author -> author + ": ").orElse("") + reply.comment().map(comment -> comment + " → ").orElse("")
                + reply.reply()).toList();
        List<Option> options = ImmutableList.of(
                Option.of("post", "Post now", "Replies posted", new Held(notice.workspaceId(), notice.taskId(), true)),
                Option.of("keep", "Don’t post", "Kept back", new Held(notice.workspaceId(), notice.taskId(), false)));
        return Optional.of(card(notice, "reply", "waiting", notice.message()).deadline(Optional.of(postAt.toEpochMilli())).options(options).context(context).build());
    }

    /** Delivered work with a next step one tap away: failing checks make it a failed card; a ready draft or findings a delivered one. */
    private Optional<Card> result(AppNotice notice)
    {
        String id = resultId(notice);
        Optional<ResultDigest> digest = digest(notice);
        Optional<ResultDigest.Pull> pull = digest.flatMap(ResultDigest::pull).filter(found -> found.state().equals("open"));
        Optional<ResultDigest.Review> review = digest.flatMap(ResultDigest::review);
        Optional<Instant> submitted = submittedReview(digest);
        Subject subject = subjects.notice(notice, "done");
        String verdict = firstSentence(reported(notice, digest));
        List<Option> options = new ArrayList<>();
        List<Fact> facts = pull.map(CompanionHomeTaskCards::pullFacts).orElse(ImmutableList.of());
        String kind = pull.filter(ResultDigest.Pull::draft).isPresent() ? "draft" : "delivered";
        List<Finding> listed = ImmutableList.of();
        boolean findingsWait = false;
        if (notice.reviewId().isPresent() && submitted.isEmpty()) {
            String reviewId = notice.reviewId().orElseThrow();
            List<ResultDigest.Finding> open = review.map(read -> read.findings().stream().filter(finding -> !finding.outdated()).toList()).orElse(ImmutableList.of());
            kind = "review";
            listed = findings(reviewId);
            if (review.flatMap(ResultDigest.Review::currentHead).filter(head -> !head.equals(review.orElseThrow().reviewedHead())).isPresent()) {
                // On someone else's pull request, whether to review it again is the agenda's ask, which knows when its author answered, as on the Mac.
                if (review.flatMap(ResultDigest.Review::fixTask).isEmpty() && digest.flatMap(ResultDigest::pull).filter(ResultDigest.Pull::mine).isEmpty()) {
                    return Optional.empty();
                }
                kind = "outdated";
                options.add(Option.of("rereview", "Re-review the new commits", "Re-review started", new ResumeReview(reviewId)));
            }
            else if (!open.isEmpty()) {
                findingsWait = true;
                List<String> labels = open.stream().map(ResultDigest.Finding::label).collect(toImmutableList());
                if (pull.filter(read -> !read.mine()).isPresent()) {
                    options.add(Option.of("postFindings", "Post as review comments", "Posted", new Findings(reviewId, labels, false)));
                }
                if (review.flatMap(ResultDigest.Review::fixTask).isPresent() || pull.filter(ResultDigest.Pull::mine).isPresent()) {
                    options.add(Option.of("fixFindings", open.size() == 1 ? "Fix the finding" : "Fix the " + open.size() + " findings", "Fix requested",
                            new Findings(reviewId, labels, true)));
                }
            }
        }
        // A quiet turn, such as an answered question, needs nothing from the user, but its review's open findings still do, as Decide on the Mac shows.
        if (!AppNoticeService.reaches(notice) && !findingsWait) {
            return Optional.empty();
        }
        if (notice.reviewId().isEmpty() && !taskEnded(notice)) {
            if (pull.filter(found -> !failing(found).isEmpty()).isPresent()) {
                return Optional.of(card(id, "failed", subject, notice.taskId(), notice.occurredAt(), resultVerdict(notice, digest)).facts(facts)
                        .options(checkOptions(notice, pull.orElseThrow())).context(ImmutableList.of(verdict)).build());
            }
            options.addAll(nextSteps(notice, pull));
        }
        CardBuilder card = card(id, kind, subject, notice.taskId(), submitted.orElse(notice.occurredAt()), verdict).facts(facts).options(options)
                .context(submitted.isPresent() || notice.message().equals(verdict) ? ImmutableList.of() : ImmutableList.of(notice.message()));
        if (!listed.isEmpty()) {
            card.review(notice.reviewId()).findings(listed);
        }
        else if (options.isEmpty()) {
            // Work with nothing to decide is news, which Mark read clears.
            card.kind("fyi").dismiss(Optional.of(Option.of("dismiss", "Mark read", "Mark read", new Hide(id, true))));
        }
        return Optional.of(card.build());
    }

    /** What a task's own result offers: what its report asks to do, a ready draft to mark, someone to ask for a review, then what it suggests. */
    private List<Option> nextSteps(AppNotice notice, Optional<ResultDigest.Pull> pull)
    {
        List<Option> options = new ArrayList<>();
        notice.report().flatMap(AssistantReport::offer).ifPresent(offer -> options.add(offer == AssistantReport.Offer.PUSH
                ? Option.of("push", "Push the branch", "Asked to push", say(notice, "Push this task's committed branch with push_task_branch."))
                : Option.of("close", "Close the pull request", "Asked to close", say(notice, "Close this task's pull request with close_task_pull_request."))
                        .withConfirm(Optional.of(new Confirm("This closes the task's pull request.", "Close it")))));
        Optional<PullRequestRef> ref = notice.pullRequest().flatMap(PullRequestRef::parse);
        pull.filter(found -> found.draft() && found.checks().stream().noneMatch(check -> check.state().equals("pending"))).flatMap(_ -> ref)
                .ifPresent(draft -> options.add(Option.of("markReady", "Mark ready for review", "Marked ready",
                        new Pull("markReady", notice.workspaceId(), draft.repoFullName(), draft.number(), Optional.empty()))));
        pull.filter(found -> !found.draft() && found.approvers().isEmpty()).flatMap(_ -> ref)
                .flatMap(ready -> reviewer(ready).map(reviewer -> Option.of("requestReview:" + reviewer, text("Ask " + reviewer + " to review", 200),
                        text("Asked " + reviewer, 200), new RequestReview(notice.workspaceId(), ready.repoFullName(), ready.number(), reviewer, true))))
                .ifPresent(options::add);
        List<String> next = notice.report().map(AssistantReport::options).orElse(ImmutableList.of());
        for (int index = 0; index < next.size(); index++) {
            options.add(Option.of("next." + index, text(next.get(index), 200), "Sent", say(notice, next.get(index))));
        }
        return options;
    }

    /** Failing checks by name, as a card that asks to fix them; else the first sentence of the Assistant's read or the agent's report. */
    private static String resultVerdict(AppNotice notice, Optional<ResultDigest> digest)
    {
        Optional<ResultDigest.Pull> failing = notice.reviewId().isPresent() || taskEnded(notice) ? Optional.empty()
                : digest.flatMap(ResultDigest::pull).filter(found -> found.state().equals("open") && !failing(found).isEmpty());
        return text(failing.map(found -> "Checks failed on #" + found.number() + ": " + failing(found).stream().map(ResultDigest.Check::name).limit(3)
                .collect(joining(", ")) + ".").orElseGet(() -> firstSentence(reported(notice, digest))), 400);
    }

    private static String reported(AppNotice notice, Optional<ResultDigest> digest)
    {
        if (submittedReview(digest).isPresent()) {
            return "Review submitted";
        }
        return notice.report().flatMap(AssistantReport::assessment).or(() -> digest.flatMap(ResultDigest::report)).orElse(notice.message());
    }

    private static Optional<Instant> submittedReview(Optional<ResultDigest> digest)
    {
        return digest.flatMap(ResultDigest::review).filter(review -> review.currentHead().filter(head -> !head.equals(review.reviewedHead())).isEmpty())
                .flatMap(ResultDigest.Review::submittedAt);
    }

    /**
     * Whom to ask to review the user's own pull request, from stored data only: someone who reviewed it before, else whoever reviewed most
     * of the user's recently merged changes in its repository. Nobody while someone is already asked.
     */
    // ponytail: reads up to USUAL_REVIEWS stored details per card that asks; keep a per-repository tally if Home reads slowly.
    private Optional<String> reviewer(PullRequestRef ref)
    {
        Optional<PullRequest> row = subjects.stored(ref.repoFullName(), ref.number()).filter(found -> found.requestedReviewers().isEmpty());
        if (row.isEmpty()) {
            return Optional.empty();
        }
        Optional<String> viewer = credentials.cachedLogin();
        String author = row.orElseThrow().author();
        Predicate<PullRequestDetail.Reviewer> reviewed = reviewer -> reviewer.login() != null && isLogin(reviewer.login())
                && REVIEWED.contains(String.valueOf(reviewer.state()).toUpperCase(Locale.ROOT)) && !reviewer.login().equalsIgnoreCase(author)
                && viewer.filter(reviewer.login()::equalsIgnoreCase).isEmpty();
        Optional<String> before = pullService.findPullRequestDetail(ref.repoFullName(), ref.number()).stream().flatMap(detail -> detail.reviewers().stream())
                .filter(reviewed).map(PullRequestDetail.Reviewer::login).findFirst();
        if (before.isPresent()) {
            return before;
        }
        Map<String, Long> usual = pullRequests.findHostingIdentity(row.orElseThrow().id()).stream()
                .flatMap(identity -> pullRequests.findMergedRepositoryPullRequests(identity.repositoryId(), "", USUAL_REVIEWS).stream())
                .filter(merged -> merged.mine(viewer))
                .flatMap(merged -> pullService.findPullRequestDetail(merged.repo(), merged.number()).stream())
                .flatMap(detail -> detail.reviewers().stream().filter(reviewed).map(PullRequestDetail.Reviewer::login).distinct())
                .collect(groupingBy(login -> login, counting()));
        return usual.entrySet().stream().max(Map.Entry.<String, Long>comparingByValue().thenComparing(Map.Entry.comparingByKey())).map(Map.Entry::getKey);
    }

    /** As the phone's snapshot names a result: by the task's latest development result, a review's turn, or the task when it has none. */
    private String resultId(AppNotice notice)
    {
        Optional<String> developed = notice.reviewId().isPresent() ? Optional.empty() : taskId(notice.taskId())
                .flatMap(task -> Optional.ofNullable(turns.findLatestDevelopmentResults(ImmutableSet.of(task)).get(task))).map(turn -> turn.id().toString());
        return "result:" + developed.or(notice::turnId).orElse(notice.taskId()).toLowerCase(Locale.ROOT);
    }

    private static boolean taskEnded(AppNotice notice)
    {
        return notice.id().equals("failed:" + notice.taskId()) || notice.report().filter(report -> report.state() == AssistantReport.State.COMPLETED).isPresent();
    }

    private static List<ResultDigest.Check> failing(ResultDigest.Pull pull)
    {
        return pull.checks().stream().filter(check -> failing(check.state())).collect(toImmutableList());
    }

    private static boolean failing(String state)
    {
        return state.equals("failing") || state.equals("cancelled");
    }

    /** The checks and the size of the change, as the Mac's result chips show them. */
    private static List<Fact> pullFacts(ResultDigest.Pull pull)
    {
        List<Fact> facts = new ArrayList<>();
        checks(pull.checks().stream().map(ResultDigest.Check::state).toList(), true).ifPresent(facts::add);
        if (pull.additions() + pull.deletions() > 0) {
            facts.add(new Fact("file-diff", size(pull.additions(), pull.deletions(), pull.files()), "neutral", false));
        }
        return facts;
    }

    /** The checks as one chip: how many fail, else how many still run when that is to show, else that all passed. */
    private static Optional<Fact> checks(List<String> states, boolean running)
    {
        long failed = states.stream().filter(CompanionHomeTaskCards::failing).count();
        long pending = states.stream().filter("pending"::equals).count();
        if (failed > 0) {
            return Optional.of(new Fact("circle-x", plural(failed, "check") + " failing", "risk", false));
        }
        if (pending > 0) {
            return running ? Optional.of(new Fact("loader-circle", pending + " of " + states.size() + " checks running", "neutral", false)) : Optional.empty();
        }
        return states.isEmpty() ? Optional.empty() : Optional.of(new Fact("circle-check", states.size() + "/" + states.size(), "ok", false));
    }

    /** A change's size, such as "+4,210 −3,980 · 41 files"; the file count only when it is stored. */
    private static String size(int additions, int deletions, int files)
    {
        return String.format(Locale.ROOT, "+%,d −%,d", additions, deletions) + (files > 0 ? String.format(Locale.ROOT, " · %,d file%s", files, files == 1 ? "" : "s") : "");
    }

    /**
     * A review's findings as its card lists them, the most severe first, each with the user's questions about it and the reviewer's
     * answers. A finding the agent withdrew, or one the change moved past, is left out.
     */
    private List<Finding> findings(String reviewId)
    {
        Map<String, List<ReviewMessage>> messages = reviewStore.listMessages(reviewId).stream().filter(message -> message.findingId().isPresent())
                .collect(groupingBy(message -> message.findingId().orElseThrow()));
        Instant answered = clock.instant().minus(REPLY_WAIT);
        return reviewStore.listFindings(reviewId).stream()
                .filter(finding -> finding.state() != ReviewFinding.State.WITHDRAWN && !finding.outdated())
                .sorted(Comparator.comparingInt((ReviewFinding finding) -> rank(finding.severity())).thenComparingInt(ReviewFinding::ordinal))
                .limit(FINDINGS)
                .map(finding -> {
                    List<ReviewMessage> thread = messages.getOrDefault(finding.id(), ImmutableList.of()).stream().sorted(Comparator.comparing(ReviewMessage::createdAt))
                            .toList();
                    Matcher code = FENCED.matcher(finding.body());
                    Optional<String> suggestion = code.find() ? Optional.of(text(code.group(1), 4000)) : Optional.empty();
                    String body = suggestion.isPresent() ? code.replaceFirst("").strip() : finding.body().strip();
                    boolean replying = !thread.isEmpty() && thread.getLast().author() == ReviewMessage.Author.USER && thread.getLast().createdAt().isAfter(answered);
                    return new Finding(finding.id(), finding.label(), finding.severity().map(value -> value.toLowerCase(Locale.ROOT)), text(finding.title(), 600),
                            text(body, 4000), finding.anchor().map(anchor -> text(anchor.path().substring(anchor.path().lastIndexOf('/') + 1) + ":" + anchor.startLine(), 300)),
                            anchor(finding), suggestion, finding.revision(), finding.version(), finding.state() == ReviewFinding.State.RESOLVED,
                            finding.state() == ReviewFinding.State.OPEN && finding.anchor().isPresent(),
                            thread.stream().skip(Math.max(0, thread.size() - MESSAGES))
                                    .map(message -> new Message(message.author() == ReviewMessage.Author.USER, text(message.body(), 4000), message.createdAt().toEpochMilli()))
                                    .collect(toImmutableList()),
                            replying);
                })
                .collect(toImmutableList());
    }

    private static Optional<Anchor> anchor(ReviewFinding finding)
    {
        return finding.anchor().filter(anchor -> path(anchor.path()) && finding.validatedHeadSha().matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"))
                .map(anchor -> new Anchor(anchor.path(), anchor.side(), anchor.startLine(), finding.validatedHeadSha()));
    }

    private static int rank(Optional<String> severity)
    {
        int at = severity.map(value -> ReviewFinding.SEVERITIES.indexOf(value.toLowerCase(Locale.ROOT))).orElse(-1);
        return at < 0 ? ReviewFinding.SEVERITIES.size() : at;
    }

    private Optional<ResultDigest> digest(AppNotice notice)
    {
        try {
            return Optional.of(digests.digest(new ResultDigestService.Request(notice.id(), notice.workspaceId(), notice.reviewId(), notice.pullRequest(), notice.turnId())));
        }
        catch (RuntimeException unreadable) {
            // The digest is evidence; a stored row that cannot be read leaves it out rather than the card.
            return Optional.empty();
        }
    }

    /** Puts the Assistant's pick first. */
    private static void recommend(List<Option> options, String id)
    {
        IntStream.range(0, options.size()).filter(index -> options.get(index).id().equals(id)).findFirst().ifPresent(at -> options.addFirst(options.remove(at)));
    }

    private Optional<JsonNode> json(String value)
    {
        try {
            JsonNode node = mapper.readTree(value);
            return node != null && node.isObject() ? Optional.of(node) : Optional.empty();
        }
        catch (IOException | RuntimeException notJson) {
            return Optional.empty();
        }
    }

    private static Optional<String> said(JsonNode fields, String name)
    {
        JsonNode value = fields.get(name);
        return value != null && value.isTextual() && !value.asText().isBlank() ? Optional.of(value.asText()) : Optional.empty();
    }

    private static Optional<String> tagged(List<String> lines, String tag)
    {
        return lines.stream().filter(line -> line.startsWith(tag)).findFirst().map(line -> line.substring(tag.length()).strip()).filter(value -> !value.isEmpty());
    }

    private static String stripped(String value)
    {
        String flat = value.strip();
        return flat.endsWith(".") ? flat.substring(0, flat.length() - 1) : flat;
    }

    private static String lowerFirst(String value)
    {
        return value.isEmpty() ? value : value.substring(0, 1).toLowerCase(Locale.ROOT) + value.substring(1);
    }

    static String plural(long count, String noun)
    {
        return count + " " + noun + (count == 1 ? "" : "s");
    }
}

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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.DeliveryKind;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.app.agent.TurnSnapshots;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskSteps.Found;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.FileChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.Line;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.Request;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.Step;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.StepDetail;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.Turn;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.TurnFile;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.Turns;
import io.github.shiftinglabs.shifting.app.git.command.GitText;
import io.github.shiftinglabs.shifting.app.process.SecretRedactor;
import io.github.shiftinglabs.shifting.core.domain.TurnSnapshot;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/**
 * Reads a task's turns as the phone's conversation shows them, and one step's details when tapped, from the task's log: the turn
 * index finds each turn, its request and its final message; a turn's own span gives its steps. Never calls a provider.
 */
@Service
public class CompanionTaskTurnReader
{
    static final int PAGE_TURNS = 5;
    static final int TURN_STEPS = 10;
    // How far back a running turn's step still running is looked for.
    private static final int LIVE_STEPS = 20;
    static final int SUBAGENT_STEPS = 20;
    static final int TURN_FILES = 20;
    static final int OUTPUT_LINES = 40;
    static final int DIFF_LINES = 24;
    static final int READ_LINES = 16;
    static final int MATCH_LINES = 8;
    static final int FETCH_LINES = 6;
    static final int LINE_CHARACTERS = 200;
    static final int FILE_LINES = 400;
    // A turn's steps come from at most this many of its events; a details read looks further.
    private static final int TURN_EVENTS = 5_000;
    private static final int DETAIL_EVENTS = 20_000;
    private static final Set<String> FILE_KINDS = ImmutableSet.of("edit", "create", "delete", "rename");
    // ponytail: output carries no stream, so a line reads as an error by its words; good enough to tint a build's failures.
    private static final Pattern ERROR = Pattern.compile("\\[ERROR]|^\\s*(?i:error|fatal)\\b|Exception\\b|^\\s+at \\S+\\(|^\\s*(?i:could not)\\b|status code [45]\\d\\d");
    private static final Pattern NUMBERED = Pattern.compile("^\\s*(\\d{1,7})[\\t→](.*)$");
    private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@.*");

    private final CompanionTaskReader tasks;
    private final CompanionResultEvidence evidence;
    private final AgentTurnStore turns;
    private final TaskLogStore logs;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final TurnSnapshots snapshots;

    public CompanionTaskTurnReader(CompanionTaskReader tasks, CompanionResultEvidence evidence, AgentTurnStore turns, TaskLogStore logs, ObjectMapper mapper, Clock clock,
            TurnSnapshots snapshots)
    {
        this.snapshots = requireNonNull(snapshots, "snapshots is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.evidence = requireNonNull(evidence, "evidence is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.logs = requireNonNull(logs, "logs is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The newest turns, or those just before {@code before}, oldest first, with as many as fit. */
    public Turns turns(String workspaceId, String taskId, Optional<String> before)
    {
        AgentTask task = tasks.task(workspaceId, taskId);
        List<AgentTurn> all = turns.list(task.id()).stream().filter(turn -> turn.taskId().equals(task.id()) && !turn.knownUnsent())
                .sorted(Comparator.comparing(AgentTurn::createdAt)).toList();
        int end = before.map(id -> IntStream.range(0, all.size()).filter(index -> all.get(index).id().toString().equals(id)).findFirst()
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Turn was not found in this task"))).orElse(all.size());
        Map<TurnId, Marks> marks = marks(task.id());
        List<Turn> shown = new ArrayList<>(all.subList(Math.max(0, end - PAGE_TURNS), end).stream()
                .map(turn -> turn(task, turn, marks.getOrDefault(turn.id(), Marks.NONE))).toList());
        boolean earlier = end > shown.size();
        boolean truncated = shown.stream().anyMatch(Turn::truncated);
        long now = clock.millis();
        while (true) {
            Turns page = new Turns(1, now, workspaceId, taskId, shown, earlier, truncated);
            if (fits(mapper, page)) {
                return page;
            }
            truncated = true;
            if (shown.size() > 1) {
                // The phone pages back to it from "Earlier turns".
                shown.removeFirst();
                earlier = true;
                continue;
            }
            shown.set(0, shortened(shown.getFirst()));
        }
    }

    /** The turn with something left out: half its answer, else its oldest step, its last file or half its request. Its counts stay whole. */
    private static Turn shortened(Turn turn)
    {
        Optional<String> answer = turn.answer().filter(words -> !words.isEmpty());
        if (answer.isPresent()) {
            return withAnswer(turn, text(answer.orElseThrow(), answer.orElseThrow().length() / 2));
        }
        Optional<Request> request = turn.request();
        List<Step> steps = turn.steps();
        List<FileChange> files = turn.files();
        if (!steps.isEmpty()) {
            steps = steps.subList(1, steps.size());
        }
        else if (!files.isEmpty()) {
            files = files.subList(0, files.size() - 1);
        }
        else {
            checkArgument(request.filter(asked -> !asked.text().isEmpty()).isPresent(), "Task turn does not fit the companion display budget");
            request = request.map(asked -> new Request(text(asked.text(), asked.text().length() / 2), asked.label()));
        }
        return new Turn(turn.turnId(), turn.state(), turn.startedAt(), turn.endedAt(), request, steps, turn.stepCount(), turn.answer(), files, turn.fileCount(), true,
                turn.stoppedByYou());
    }

    /** One step's details, for iPhone builds whose steps open: a command's output tail, an edit's first diff lines, the lines read, or the first matches. */
    public StepDetail step(String workspaceId, String taskId, String turnId, long step)
    {
        AgentTask task = tasks.task(workspaceId, taskId);
        TurnId id = TurnId.valueOf(CompanionRequestContract.uuid(turnId));
        AgentTurn owner = turns.find(id).filter(turn -> turn.taskId().equals(task.id()))
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Turn was not found in this task"));
        checkArgument(step > 0, "Invalid step");
        Marks marks = marks(task.id()).getOrDefault(id, Marks.NONE);
        List<AgentEventEnvelope> events = span(task.id(), step - 1, marks.end(), DETAIL_EVENTS);
        Found found = CompanionTaskSteps.of(events, id).stream().filter(candidate -> candidate.step().id() == step)
                .findFirst().orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Step was not found in this turn"));
        SecretRedactor redactor = SecretRedactor.fromEnvironment(System.getenv());
        Step row = owner.state().terminal() && (found.step().state().equals("running") || found.step().state().equals("waiting"))
                ? withState(found.step(), "done") : found.step();
        // Claude reports no diff of its own: its edits read the file's diff over the turn from the turn's snapshots.
        boolean reported = found.events().stream().anyMatch(event -> event.payload() instanceof AgentEventPayload.FileActivity file && file.diff().isPresent());
        Optional<String> changed = FILE_KINDS.contains(row.kind()) && !reported ? path(task, found) : Optional.empty();
        Optional<String> turnDiff = changed.flatMap(path -> snapshots.find(owner).flatMap(frozen -> snapshots.diff(task, frozen, path)));
        Cut cut = switch (found.events().getFirst().payload()) {
            case AgentEventPayload.CommandActivity command -> output(found, row.kind(), redactor);
            case AgentEventPayload.FileActivity file -> file.diff().map(diff -> diff(diff, redactor)).orElse(Cut.EMPTY);
            case AgentEventPayload.ToolActivity ignored -> summary(found, row.kind(), redactor);
            default -> Cut.EMPTY;
        };
        cut = turnDiff.map(diff -> diff(diff, redactor)).orElse(cut);
        String head = switch (found.events().getFirst().payload()) {
            case AgentEventPayload.CommandActivity command when row.kind().equals("run") -> CompanionTaskSteps.commandLine(command);
            case AgentEventPayload.FileActivity file -> file.relativePath();
            case AgentEventPayload.Lifecycle ignored -> "";
            default -> changed.orElse(row.target());
        };
        Optional<Counts> counts = turnDiff.map(CompanionTaskTurnReader::counts);
        List<Step> rows = ImmutableList.of();
        int rowCount = 0;
        if (row.kind().equals("subagent")) {
            // Its own steps, without the progress reports it files about itself.
            List<Step> all = CompanionTaskSteps.childThread(found, events).map(thread -> CompanionTaskSteps.of(events, id, Optional.of(thread))).orElse(ImmutableList.of())
                    .stream().map(Found::step).filter(child -> !child.kind().equals("subagent"))
                    .map(child -> owner.state().terminal() && child.state().equals("running") ? withState(child, "done") : child).toList();
            rows = newest(all, SUBAGENT_STEPS);
            rowCount = all.size();
        }
        Optional<CompanionTaskSteps.Retry> retry = row.kind().equals("retry") ? found.events().reversed().stream()
                .filter(event -> event.payload() instanceof AgentEventPayload.Lifecycle).findFirst().map(CompanionTaskSteps::retry) : Optional.empty();
        Optional<Long> nextAt = retry.flatMap(CompanionTaskSteps.Retry::delayMs)
                .map(delay -> found.events().reversed().stream().filter(event -> event.payload() instanceof AgentEventPayload.Lifecycle).findFirst().orElseThrow()
                        .occurredAt().toEpochMilli() + delay)
                .filter(at -> !owner.state().terminal());
        Optional<Integer> exitCode = found.events().stream().map(AgentEventEnvelope::payload).filter(AgentEventPayload.CommandActivity.class::isInstance)
                .map(AgentEventPayload.CommandActivity.class::cast).map(AgentEventPayload.CommandActivity::exitCode).flatMap(Optional::stream).reduce((first, last) -> last);
        return new StepDetail(1, clock.millis(), workspaceId, taskId, turnId, step, row.kind(), row.state(), text(redactor.redact(head), 4096),
                cut.lines(), cut.numbered(), cut.earlier(), cut.later(), exitCode, row.durationMs(), row.added().or(() -> counts.map(Counts::added)),
                row.removed().or(() -> counts.map(Counts::removed)), found.deniedAt(), rows, rowCount, retry.flatMap(CompanionTaskSteps.Retry::attempt),
                retry.flatMap(CompanionTaskSteps.Retry::attempts), nextAt);
    }

    /** One file the turn changed, as View changes shows it: its diff over the turn, cut to fit. */
    public TurnFile file(String workspaceId, String taskId, String turnId, String path)
    {
        AgentTask task = tasks.task(workspaceId, taskId);
        TurnId id = TurnId.valueOf(CompanionRequestContract.uuid(turnId));
        AgentTurn owner = turns.find(id).filter(turn -> turn.taskId().equals(task.id()))
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Turn was not found in this task"));
        checkArgument(!path.isBlank() && !path.startsWith("/") && !ImmutableList.copyOf(path.split("/")).contains(".."), "Invalid file path");
        // A finished turn names its files; while one runs, any file of its checkout compares with the turn's start.
        TurnSnapshot frozen = snapshots.find(owner)
                .filter(snapshot -> snapshot.endTree().isEmpty() || snapshot.files().stream().anyMatch(file -> file.path().equals(path)))
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "The turn changed no such file"));
        String diff = snapshots.diff(task, frozen, path)
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "The turn's snapshot of its files is gone"));
        Counts changed = frozen.files().stream().filter(file -> file.path().equals(path)).findFirst().map(file -> new Counts(file.added(), file.removed()))
                .orElseGet(() -> counts(diff));
        SecretRedactor redactor = SecretRedactor.fromEnvironment(System.getenv());
        int shown = FILE_LINES;
        while (true) {
            Cut cut = diff(diff, redactor, shown);
            TurnFile file = new TurnFile(1, clock.millis(), workspaceId, taskId, turnId, text(path, 1024), changed.added(), changed.removed(), cut.lines(), cut.later());
            if (fits(mapper, file) || shown <= 1) {
                return file;
            }
            shown /= 2;
        }
    }

    private record Counts(int added, int removed) {}

    private static Counts counts(String diff)
    {
        List<String> body = GitText.lines(diff).stream().dropWhile(line -> !line.startsWith("@@")).toList();
        return new Counts((int) body.stream().filter(line -> line.startsWith("+")).count(), (int) body.stream().filter(line -> line.startsWith("-")).count());
    }

    /** The repository path a file step changed: Codex names it, Claude's receipt names it absolutely. */
    private static Optional<String> path(AgentTask task, Found found)
    {
        Optional<Path> root = Optional.of(task.worktree());
        for (AgentEventEnvelope event : found.events()) {
            if (event.payload() instanceof AgentEventPayload.FileActivity file) {
                return Optional.of(file.relativePath());
            }
            Optional<String> absolute = event.payload() instanceof AgentEventPayload.ToolActivity tool ? CompanionTaskSteps.receiptPath(tool) : Optional.empty();
            if (absolute.isPresent() && root.isPresent()) {
                try {
                    Path file = Path.of(absolute.orElseThrow()).normalize();
                    if (file.isAbsolute() && file.startsWith(root.orElseThrow()) && !file.equals(root.orElseThrow())) {
                        return Optional.of(root.orElseThrow().relativize(file).toString());
                    }
                }
                catch (InvalidPathException ignored) {
                    // Not a path this Mac can name.
                }
            }
        }
        return Optional.empty();
    }

    private Turn turn(AgentTask task, AgentTurn turn, Marks marks)
    {
        TaskId taskId = task.id();
        List<Found> steps = marks.start().isPresent() ? CompanionTaskSteps.of(events(taskId, marks), turn.id()) : ImmutableList.of();
        if (turn.state().terminal()) {
            // A finished turn runs nothing: a step whose last report the log never got ended with it.
            steps = steps.stream().map(found -> found.step().state().equals("running") || found.step().state().equals("waiting")
                    ? new Found(withState(found.step(), "done"), found.events(), found.deniedAt()) : found).collect(toImmutableList());
        }
        Optional<TurnSnapshot> snapshot = snapshots.find(turn).filter(frozen -> frozen.endTree().isPresent());
        if (snapshot.isPresent()) {
            steps = counted(task, steps, snapshot.orElseThrow());
        }
        Map<String, FileChange> files = new LinkedHashMap<>();
        for (Found found : snapshot.isPresent() ? ImmutableList.<Found>of() : steps) {
            Step step = found.step();
            if (found.events().getFirst().payload() instanceof AgentEventPayload.FileActivity file && step.added().isPresent()) {
                files.merge(file.relativePath(), new FileChange(text(file.relativePath(), 1024), step.added().orElseThrow(), step.removed().orElse(0)),
                        (first, later) -> new FileChange(first.path(), first.added() + later.added(), first.removed() + later.removed()));
            }
        }
        Optional<String> request = marks.request().map(AgentEventPayload.UserMessage::shown);
        Optional<String> shownRequest = request.map(words -> text(words, 8 * 1024));
        Optional<String> answer = marks.answer();
        Optional<String> shownAnswer = answer.map(words -> text(words, 16 * 1024));
        boolean truncated = !shownRequest.equals(request) || !shownAnswer.equals(answer);
        List<Step> rows = steps.stream().map(Found::step).toList();
        return new Turn(turn.id().toString(), state(turn), turn.startedAt().orElse(turn.createdAt()).toEpochMilli(), turn.endedAt().map(Instant::toEpochMilli),
                shownRequest.map(words -> new Request(words, turn.developmentOrigin().map(CompanionResultEvidence::label)
                        .or(() -> evidence.label(taskId, turn.id().toString(), request.orElseThrow())))),
                shown(turn, rows), rows.size(), shownAnswer,
                snapshot.map(frozen -> frozen.files().stream().limit(TURN_FILES).map(file -> new FileChange(text(file.path(), 1024), file.added(), file.removed()))
                        .collect(toImmutableList())).orElseGet(() -> files.values().stream().limit(TURN_FILES).collect(toImmutableList())),
                snapshot.map(TurnSnapshot::fileCount).orElse(files.size()), truncated, turn.state() == TurnState.CANCELLED);
    }

    /** A running or failed turn's newest steps, which its rows show; a finished or stopped one's line needs only their count. */
    private static List<Step> shown(AgentTurn turn, List<Step> steps)
    {
        return switch (turn.state()) {
            case COMPLETED, CANCELLED, INTERRUPTED -> ImmutableList.of();
            case ACCEPTED, RUNNING, FAILED -> {
                List<Step> newest = newest(steps, TURN_STEPS);
                // The phone times the newest step still running, so one that newer steps passed keeps a place.
                yield newest.stream().anyMatch(CompanionTaskTurnReader::running) ? newest
                        : newest(steps, LIVE_STEPS).stream().filter(CompanionTaskTurnReader::running).reduce((first, last) -> last)
                                .<List<Step>>map(live -> ImmutableList.<Step>builder().add(live).addAll(newest.subList(1, newest.size())).build())
                                .orElse(newest);
            }
        };
    }

    private static List<Step> newest(List<Step> steps, int limit)
    {
        return steps.subList(Math.max(0, steps.size() - limit), steps.size());
    }

    private static boolean running(Step step)
    {
        return step.state().equals("running");
    }

    /** Edits without a diff of their own take their file's counts over the turn, on the file's last edit. */
    private static List<Found> counted(AgentTask task, List<Found> steps, TurnSnapshot frozen)
    {
        Map<String, TurnSnapshot.File> files = new HashMap<>();
        frozen.files().forEach(file -> files.putIfAbsent(file.path(), file));
        Map<String, Integer> last = new HashMap<>();
        for (int index = 0; index < steps.size(); index++) {
            Found found = steps.get(index);
            if (FILE_KINDS.contains(found.step().kind()) && found.step().added().isEmpty()) {
                Optional<String> path = path(task, found).filter(files::containsKey);
                if (path.isPresent()) {
                    last.put(path.orElseThrow(), index);
                }
            }
        }
        List<Found> counted = new ArrayList<>(steps);
        last.forEach((path, index) -> {
            Step step = counted.get(index).step();
            TurnSnapshot.File file = files.get(path);
            counted.set(index, new Found(new Step(step.id(), step.kind(), step.tool(), step.target(), step.state(), step.at(), step.durationMs(), Optional.of(file.added()),
                    Optional.of(file.removed())), counted.get(index).events(), counted.get(index).deniedAt()));
        });
        return ImmutableList.copyOf(counted);
    }

    /**
     * A turn's events: its first 5,000, and when it has more, its last ones too, so its newest steps show.
     * ponytail: a very long turn's middle is skipped, so its step count leaves those steps out; an index of steps would count them.
     */
    private List<AgentEventEnvelope> events(TaskId taskId, Marks marks)
    {
        List<AgentEventEnvelope> head = span(taskId, marks.start().getAsLong() - 1, marks.end(), TURN_EVENTS);
        if (head.size() < TURN_EVENTS) {
            return head;
        }
        List<AgentEventEnvelope> tail;
        if (marks.end().isPresent()) {
            tail = span(taskId, Math.max(head.getLast().sequence(), marks.end().getAsLong() - TURN_EVENTS), marks.end(), TURN_EVENTS);
        }
        else {
            try {
                // While it runs, its end is the log's newest page.
                tail = logs.readHistory(taskId, OptionalLong.empty(), OptionalLong.empty()).events().stream()
                        .filter(event -> event.sequence() > head.getLast().sequence()).toList();
            }
            catch (AgentStorageException | InvalidAgentRequestException damaged) {
                tail = ImmutableList.of();
            }
        }
        return ImmutableList.<AgentEventEnvelope>builder().addAll(head).addAll(tail).build();
    }

    private static Step withState(Step step, String state)
    {
        return new Step(step.id(), step.kind(), step.tool(), step.target(), state, step.at(), step.durationMs(), step.added(), step.removed());
    }

    private static Turn withAnswer(Turn turn, String answer)
    {
        return new Turn(turn.turnId(), turn.state(), turn.startedAt(), turn.endedAt(), turn.request(), turn.steps(), turn.stepCount(), Optional.of(answer), turn.files(),
                turn.fileCount(), true, turn.stoppedByYou());
    }

    private static String state(AgentTurn turn)
    {
        return switch (turn.state()) {
            case ACCEPTED, RUNNING -> "running";
            case COMPLETED -> "completed";
            case FAILED -> "failed";
            case CANCELLED, INTERRUPTED -> "stopped";
        };
    }

    /**
     * Where each turn sits in the log, its request and its final message, from the turn index.
     *
     * @param end the sequence of its end mark; absent while it runs
     */
    private record Marks(OptionalLong start, OptionalLong end, Optional<AgentEventPayload.UserMessage> request, Optional<String> answer)
    {
        static final Marks NONE = new Marks(OptionalLong.empty(), OptionalLong.empty(), Optional.empty(), Optional.empty());
    }

    private Map<TurnId, Marks> marks(TaskId taskId)
    {
        List<AgentEventEnvelope> marked;
        try {
            marked = logs.readMarked(taskId, EnumSet.allOf(LogMark.class));
        }
        catch (AgentStorageException damaged) {
            // A damaged log leaves the turns without their words and steps rather than failing the read.
            return ImmutableMap.of();
        }
        Map<TurnId, Marks> byTurn = new LinkedHashMap<>();
        for (AgentEventEnvelope event : marked) {
            if (event.turnId().isEmpty()) {
                continue;
            }
            Marks known = byTurn.getOrDefault(event.turnId().orElseThrow(), Marks.NONE);
            Marks next = switch (LogMark.of(event).orElseThrow()) {
                case TURN_STARTED -> new Marks(OptionalLong.of(event.sequence()), known.end(), known.request(), known.answer());
                case TURN_ENDED -> new Marks(known.start(), OptionalLong.of(event.sequence()), known.request(), known.answer());
                case USER -> known.request().isPresent() || !(event.payload() instanceof AgentEventPayload.UserMessage message) || message.deliveryKind() == DeliveryKind.STEER
                        ? known : new Marks(known.start(), known.end(), Optional.of(message), known.answer());
                case ANSWER -> new Marks(known.start(), known.end(), known.request(), event.rootAnswer());
            };
            byTurn.put(event.turnId().orElseThrow(), next);
        }
        return byTurn;
    }

    /** The log after {@code after} through {@code end}, or to its end while the turn runs, at most {@code limit} events. */
    private List<AgentEventEnvelope> span(TaskId taskId, long after, OptionalLong end, int limit)
    {
        List<AgentEventEnvelope> events = new ArrayList<>();
        long cursor = after;
        try {
            while (events.size() < limit) {
                List<AgentEventEnvelope> page = logs.readAfter(taskId, cursor, Math.min(1000, limit - events.size()));
                for (AgentEventEnvelope event : page) {
                    if (end.isPresent() && event.sequence() > end.getAsLong()) {
                        return events;
                    }
                    events.add(event);
                }
                if (page.size() < 1000) {
                    return events;
                }
                cursor = page.getLast().sequence();
            }
        }
        catch (AgentStorageException | InvalidAgentRequestException damaged) {
            // What was read stands; a damaged tail leaves later steps out.
        }
        return events;
    }

    /** Lines shown of a longer text, and how many were left out before and after them. */
    private record Cut(List<Line> lines, boolean numbered, int earlier, int later)
    {
        static final Cut EMPTY = new Cut(ImmutableList.of(), false, 0, 0);
    }

    /** A command's output: a run shows its tail; a read, a listing or a search shows its first lines. */
    private static Cut output(Found found, String kind, SecretRedactor redactor)
    {
        List<AgentEventPayload.CommandActivity> reports = found.events().stream().map(AgentEventEnvelope::payload).filter(AgentEventPayload.CommandActivity.class::isInstance)
                .map(AgentEventPayload.CommandActivity.class::cast).toList();
        // A finished command's last report carries its whole output; while it runs, each report carries what it printed since the one before.
        String output = reports.getLast().state() != AgentEventPayload.ActivityState.STARTED && reports.getLast().state() != AgentEventPayload.ActivityState.PROGRESS
                ? reports.getLast().output().orElse("")
                : reports.stream().map(report -> report.output().orElse("")).reduce("", String::concat);
        return switch (kind) {
            case "read", "list" -> first(output, READ_LINES, redactor);
            case "search" -> first(output, MATCH_LINES, redactor);
            default -> {
                List<String> all = output.lines().toList();
                int from = Math.max(0, all.size() - OUTPUT_LINES);
                yield new Cut(all.subList(from, all.size()).stream().map(line -> outputLine(redactor.redact(line))).collect(toImmutableList()), false, from, 0);
            }
        };
    }

    /** A tool's result: the numbered lines a read returned, the first matches, the first lines fetched, or the start of anything else. */
    private static Cut summary(Found found, String kind, SecretRedactor redactor)
    {
        String result = found.events().stream().map(AgentEventEnvelope::payload).filter(AgentEventPayload.ToolActivity.class::isInstance)
                .map(AgentEventPayload.ToolActivity.class::cast).filter(tool -> tool.state() != AgentEventPayload.ActivityState.STARTED)
                .map(AgentEventPayload.ToolActivity::summary).reduce((first, last) -> last).orElse("");
        return switch (kind) {
            case "read" -> numbered(result, redactor);
            case "search", "list" -> first(result, MATCH_LINES, redactor);
            case "fetch" -> first(result, FETCH_LINES, redactor);
            // An edit's result is only its receipt; its diff, when there is one, is a file step of its own.
            case "edit", "create" -> Cut.EMPTY;
            default -> first(result, READ_LINES, redactor);
        };
    }

    private static Cut first(String text, int count, SecretRedactor redactor)
    {
        List<String> all = text.strip().isEmpty() ? ImmutableList.of() : text.strip().lines().toList();
        return new Cut(all.stream().limit(count).map(line -> outputLine(redactor.redact(line))).collect(toImmutableList()), false, 0, Math.max(0, all.size() - count));
    }

    private static Cut numbered(String text, SecretRedactor redactor)
    {
        List<String> all = text.strip().isEmpty() ? ImmutableList.of() : text.lines().toList();
        if (all.isEmpty() || !NUMBERED.matcher(all.getFirst()).matches()) {
            return first(text, READ_LINES, redactor);
        }
        List<Line> lines = new ArrayList<>();
        for (String line : all.subList(0, Math.min(READ_LINES, all.size()))) {
            Matcher matcher = NUMBERED.matcher(line);
            if (!matcher.matches()) {
                break;
            }
            lines.add(new Line("ctx", Optional.of(Integer.parseInt(matcher.group(1))), cut(redactor.redact(matcher.group(2)))));
        }
        return new Cut(lines, true, 0, all.size() - lines.size());
    }

    /** A file's diff from its first hunk: up to 24 lines, each numbered in the file it belongs to. */
    private static Cut diff(String diff, SecretRedactor redactor)
    {
        return diff(diff, redactor, DIFF_LINES);
    }

    private static Cut diff(String diff, SecretRedactor redactor, int count)
    {
        List<String> body = GitText.lines(diff).stream().dropWhile(line -> !line.startsWith("@@")).toList();
        List<Line> lines = new ArrayList<>();
        int oldLine = 0;
        int newLine = 0;
        for (String line : body.subList(0, Math.min(count, body.size()))) {
            Matcher hunk = HUNK.matcher(line);
            if (hunk.matches()) {
                oldLine = Integer.parseInt(hunk.group(1));
                newLine = Integer.parseInt(hunk.group(2));
                lines.add(new Line("hunk", Optional.empty(), cut(line)));
            }
            else if (line.startsWith("+")) {
                lines.add(new Line("add", Optional.of(newLine++), cut(redactor.redact(line.substring(1)))));
            }
            else if (line.startsWith("-")) {
                lines.add(new Line("del", Optional.of(oldLine++), cut(redactor.redact(line.substring(1)))));
            }
            else if (!line.startsWith("\\")) {
                lines.add(new Line("ctx", Optional.of(newLine), cut(redactor.redact(line.isEmpty() ? "" : line.substring(1)))));
                oldLine++;
                newLine++;
            }
        }
        return new Cut(lines, true, 0, Math.max(0, body.size() - count));
    }

    private static Line outputLine(String line)
    {
        return new Line(ERROR.matcher(line).find() ? "err" : "out", Optional.empty(), cut(line));
    }

    /** At most 200 characters, ending in an ellipsis when cut, and never splitting a character. */
    static String cut(String line)
    {
        String flat = line.replace("\t", "  ").replace("\r", "");
        if (flat.codePointCount(0, flat.length()) <= LINE_CHARACTERS) {
            return flat;
        }
        return flat.substring(0, flat.offsetByCodePoints(0, LINE_CHARACTERS - 1)) + "…";
    }
}

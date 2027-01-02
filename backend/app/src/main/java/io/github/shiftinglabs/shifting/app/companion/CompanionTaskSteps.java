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

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ActivityState;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ApprovalOutcome;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.LifecyclePhase;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.Step;
import io.github.shiftinglabs.shifting.app.git.command.GitText;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;

/**
 * A turn's steps from its log, as the phone's rows name them: one per provider item, named by the item's first event and given its
 * latest state. Approvals mark the step they held: waiting while pending, rejected when refused.
 */
final class CompanionTaskSteps
{
    // Bookkeeping the plan and the Mac already show elsewhere.
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> QUIET_TOOLS = ImmutableSet.of("TodoWrite", "TaskCreate", "TaskUpdate", "TaskList", "TaskGet", "ToolSearch", "SubagentHandback");
    // Claude names an edit's file only in its receipt, by its absolute path; the row keeps just the file's name.
    private static final Pattern RECEIPT_FILE = Pattern.compile("^(?:The file|File created successfully at:) (\\S+?)[.,]?(?:\\s|$)");
    // The Mac's own retry, "Retrying in 20 s (2 of 5)", and a provider's, "Claude API retry 3".
    private static final Pattern MAC_RETRY = Pattern.compile("Retrying in (\\d{1,6}) s \\((\\d{1,4}) of (\\d{1,4})\\)");
    private static final Pattern PROVIDER_RETRY = Pattern.compile("\\bretry (\\d{1,4})$");

    private CompanionTaskSteps() {}

    /**
     * A step and the events that made it, in log order.
     *
     * @param deniedAt when the user refused its approval
     */
    record Found(Step step, List<AgentEventEnvelope> events, Optional<Long> deniedAt)
    {
        Found
        {
            events = ImmutableList.copyOf(events);
        }
    }

    /** The steps of {@code turn} in {@code events}, oldest first; events of other turns and of subagents' own threads are skipped. */
    static List<Found> of(List<AgentEventEnvelope> events, TurnId turn)
    {
        return of(events, turn, Optional.empty());
    }

    /** The steps a subagent took in its own thread, as the rows of its step. */
    static List<Found> of(List<AgentEventEnvelope> events, TurnId turn, Optional<String> thread)
    {
        Map<String, Building> steps = new LinkedHashMap<>();
        Map<String, String> approvals = new HashMap<>();
        for (AgentEventEnvelope event : events) {
            boolean shown = thread.isEmpty() ? event.source().parentProviderThreadId().isEmpty()
                    : event.source().parentProviderThreadId().isPresent() && event.source().providerThreadId().equals(thread);
            if (event.turnId().filter(turn::equals).isEmpty() || !shown) {
                continue;
            }
            switch (event.payload()) {
                case AgentEventPayload.ApprovalRequested requested -> {
                    // The action it holds is the newest step still running, else one named by the request itself.
                    String key = steps.entrySet().stream().filter(entry -> entry.getValue().state.equals("running")).reduce((first, last) -> last)
                            .map(Map.Entry::getKey).orElseGet(() -> {
                                String own = "approval\n" + requested.approvalId();
                                steps.put(own, new Building(event, switch (requested.approvalKind()) {
                                    case COMMAND -> "run";
                                    case FILE_CHANGE -> "edit";
                                    case TOOL, OTHER -> "tool";
                                }, Optional.empty(), target(requested.title()), "running", Optional.empty(), Optional.empty(), Optional.empty(), true));
                                return own;
                            });
                    approvals.put(requested.approvalId(), key);
                    steps.get(key).state = "waiting";
                    steps.get(key).events.add(event);
                }
                case AgentEventPayload.ApprovalResolved resolved -> {
                    Building held = Optional.ofNullable(approvals.get(resolved.approvalId())).map(steps::get).orElse(null);
                    if (held == null) {
                        continue;
                    }
                    held.events.add(event);
                    if (resolved.outcome() == ApprovalOutcome.DENIED) {
                        held.state = "rejected";
                        held.deniedAt = Optional.of(event.occurredAt().toEpochMilli());
                    }
                    else if (held.fromApproval) {
                        // Allowed, its own step follows; expired or cancelled, nothing ran.
                        steps.values().remove(held);
                    }
                    else if (held.state.equals("waiting")) {
                        held.state = "running";
                    }
                }
                default -> step(event).ifPresent(found -> {
                    // A turn's retries are one row, showing the latest attempt.
                    String key = found.kind.equals("retry") ? "retry"
                            : event.source().providerThreadId().orElse("") + "\n" + event.source().providerItemId().orElse(event.eventId().toString());
                    Building known = steps.get(key);
                    if (known == null && event.payload() instanceof AgentEventPayload.ToolActivity tool && tool.name().equals("Task")) {
                        // Claude reports a long command, monitor or subagent again as a task in the same words: that is the step it tracks.
                        known = steps.values().stream().filter(step -> step.target.equals(found.target)).reduce((first, last) -> last).orElse(null);
                    }
                    if (known == null) {
                        steps.put(key, found);
                    }
                    else {
                        known.update(found, event);
                    }
                });
            }
        }
        return steps.values().stream().map(Building::found).collect(toImmutableList());
    }

    /** What one event says about its step: its kind, name and target, and its state once this event happened. */
    private static Optional<Building> step(AgentEventEnvelope event)
    {
        return switch (event.payload()) {
            case AgentEventPayload.CommandActivity command -> Optional.of(command(event, command));
            case AgentEventPayload.FileActivity file -> {
                Diff diff = file.diff().map(CompanionTaskSteps::counts).orElse(Diff.NONE);
                yield Optional.of(new Building(event, switch (file.change()) {
                    case ADDED -> "create";
                    case MODIFIED -> "edit";
                    case DELETED -> "delete";
                    case RENAMED -> "rename";
                }, Optional.empty(), target(file.relativePath()), state(file.state()), Optional.empty(), diff.added(), diff.removed(), false));
            }
            case AgentEventPayload.ToolActivity tool when !tool.name().startsWith("hook/") && !AgentEventPayload.CONTEXT_COMPACTION.equals(tool.name())
                    && !QUIET_TOOLS.contains(tool.name()) -> {
                String kind = switch (tool.name()) {
                    case "Read" -> "read";
                    case "Grep", "WebSearch" -> "search";
                    case "Glob", "LS" -> "list";
                    case "WebFetch" -> "fetch";
                    case "Edit", "MultiEdit", "NotebookEdit" -> "edit";
                    case "Write" -> "create";
                    case "Agent", "Task" -> "subagent";
                    case "Bash" -> "run";
                    default -> "tool";
                };
                String name = tool.name().replaceFirst("^mcp__[^_]+(?:_[^_]+)*?__", "");
                // A Shifting tool says what it did in its result's activity line, which the Mac's task view shows too.
                Optional<String> line = tool.description().filter(value -> !value.isBlank()).or(() -> activityLine(tool.summary()));
                // A JSON result is the tool's output, not a name for the row.
                String named = line.orElse(tool.summary().isBlank() || tool.summary().startsWith("{") ? name : tool.summary());
                // A tool known only by its own name shows that name once, as the row's verb.
                String shown = kind.equals("tool") && (named.equals(tool.name()) || named.equals(name)) ? "" : target(named);
                Building found = new Building(event, kind, kind.equals("tool") ? Optional.of(text(name, 64)) : Optional.empty(), shown, state(tool.state()),
                        tool.durationMs(), Optional.empty(), Optional.empty(), false);
                found.described = line.isPresent();
                yield Optional.of(receiptFile(tool).map(found::named).orElse(found));
            }
            // A rate limit the provider only warns about held nothing up.
            case AgentEventPayload.Lifecycle lifecycle when lifecycle.phase() == LifecyclePhase.RETRYING
                    || (lifecycle.phase() == LifecyclePhase.RATE_LIMITED && !lifecycle.message().contains("allowed")) ->
                    Optional.of(new Building(event, "retry", Optional.empty(), retry(event).target(), "done", Optional.empty(), Optional.empty(), Optional.empty(), false));
            default -> Optional.empty();
        };
    }

    /** The file name in an edit's receipt, such as "The file /path/Cache.java has been updated successfully." */
    private static Optional<String> receiptFile(AgentEventPayload.ToolActivity tool)
    {
        return receiptPath(tool).map(path -> path.substring(path.lastIndexOf('/') + 1)).filter(name -> !name.isEmpty());
    }

    /** The absolute path an edit's receipt names. */
    static Optional<String> receiptPath(AgentEventPayload.ToolActivity tool)
    {
        if (!ImmutableSet.of("Edit", "MultiEdit", "Write").contains(tool.name())) {
            return Optional.empty();
        }
        Matcher matcher = RECEIPT_FILE.matcher(tool.summary().strip());
        return matcher.find() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    /** The thread a subagent step's own steps ran in: Claude names it after the tool call that started it. */
    static Optional<String> childThread(Found found, List<AgentEventEnvelope> events)
    {
        Optional<String> item = found.events().getFirst().source().providerItemId();
        return item.flatMap(id -> events.stream().filter(event -> event.source().parentProviderThreadId().isPresent())
                .flatMap(event -> event.source().providerThreadId().stream()).filter(thread -> thread.equals(id) || thread.endsWith(":" + id)).findFirst());
    }

    /**
     * What a retry says: its attempt, of how many, how long until the next, and whether a rate limit held it.
     *
     * @param delayMs until the next attempt, from when it was reported
     */
    record Retry(Optional<Integer> attempt, Optional<Integer> attempts, Optional<Long> delayMs, boolean limited, String message)
    {
        String target()
        {
            String count = attempt.map(value -> attempts.map(total -> value + "/" + total).orElse("attempt " + value)).orElse("");
            String shown = limited ? (count.isEmpty() ? "rate limited" : count + " · rate limited") : count;
            return shown.isEmpty() ? CompanionTaskSteps.target(message.replaceFirst("^(?i:retrying)\\s*", "")) : shown;
        }
    }

    static Retry retry(AgentEventEnvelope event)
    {
        AgentEventPayload.Lifecycle lifecycle = (AgentEventPayload.Lifecycle) event.payload();
        String message = lifecycle.message().strip();
        boolean limited = lifecycle.phase() == LifecyclePhase.RATE_LIMITED;
        Matcher mac = MAC_RETRY.matcher(message);
        if (mac.find()) {
            return new Retry(Optional.of(Integer.parseInt(mac.group(2))), Optional.of(Integer.parseInt(mac.group(3))), Optional.of(Long.parseLong(mac.group(1)) * 1000),
                    limited, message);
        }
        Matcher provider = PROVIDER_RETRY.matcher(message);
        return new Retry(provider.find() ? Optional.of(Integer.parseInt(provider.group(1))) : Optional.empty(), Optional.empty(), Optional.empty(), limited, message);
    }

    /** A command named as the desktop names it: what it parsed as reading, listing or searching, else its own label or command line. */
    private static Building command(AgentEventEnvelope event, AgentEventPayload.CommandActivity command)
    {
        String state = state(command.state());
        Optional<AgentEventPayload.CommandAction> parsed = command.description().isPresent() ? Optional.empty()
                : command.actions().stream().filter(action -> action.kind() != AgentEventPayload.CommandActionKind.OTHER).findFirst();
        if (parsed.isPresent()) {
            AgentEventPayload.CommandAction action = parsed.orElseThrow();
            return switch (action.kind()) {
                case READ -> new Building(event, "read", Optional.empty(), target(action.name().or(action::path).orElse("file")), state, command.durationMs(),
                        Optional.empty(), Optional.empty(), false);
                case LIST_FILES -> new Building(event, "list", Optional.empty(), target(action.name().or(action::path).orElse("files")), state, command.durationMs(),
                        Optional.empty(), Optional.empty(), false);
                case SEARCH -> new Building(event, "search", Optional.empty(), target(action.query().or(action::name).orElse("files") + action.path().map(path -> " in " + path)
                        .orElse("")), state, command.durationMs(), Optional.empty(), Optional.empty(), false);
                case OTHER -> throw new IllegalStateException("A parsed action is never OTHER");
            };
        }
        return new Building(event, "run", Optional.empty(), target(command.description().orElse(commandLine(command))), state, command.durationMs(), Optional.empty(),
                Optional.empty(), false);
    }

    /** The command a login shell runs, else the whole argument list. */
    static String commandLine(AgentEventPayload.CommandActivity command)
    {
        List<String> argv = command.argv();
        String line = argv.size() == 3 && argv.get(0).matches("\\S*/(ba|z)?sh") && argv.get(1).matches("-l?c") ? argv.get(2) : String.join(" ", argv);
        return line.isBlank() ? "command" : line;
    }

    private static String target(String value)
    {
        String line = value.strip().lines().findFirst().orElse("");
        return text(line.isEmpty() ? "…" : line, 300);
    }

    private static String state(ActivityState state)
    {
        return switch (state) {
            case STARTED, PROGRESS -> "running";
            case COMPLETED -> "done";
            case FAILED -> "failed";
        };
    }

    private record Diff(Optional<Integer> added, Optional<Integer> removed)
    {
        static final Diff NONE = new Diff(Optional.empty(), Optional.empty());
    }

    private static Diff counts(String diff)
    {
        int added = 0;
        int removed = 0;
        for (String line : GitText.lines(diff)) {
            if (line.startsWith("+") && !line.startsWith("+++")) {
                added++;
            }
            else if (line.startsWith("-") && !line.startsWith("---")) {
                removed++;
            }
        }
        return new Diff(Optional.of(added), Optional.of(removed));
    }

    /** The line a Shifting tool's JSON result gives for what it did, such as "Read Foo.java · lines 1–40". */
    private static Optional<String> activityLine(String summary)
    {
        if (!summary.startsWith("{")) {
            return Optional.empty();
        }
        try {
            JsonNode line = JSON.readTree(summary).path("activityLine");
            return line.isTextual() && !line.asText().isBlank() ? Optional.of(line.asText()) : Optional.empty();
        }
        catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private static final class Building
    {
        private final long id;
        private final String kind;
        private final Optional<String> tool;
        private String target;
        private final long at;
        private final boolean fromApproval;
        private final List<AgentEventEnvelope> events = new ArrayList<>();
        private String state;
        private Optional<Long> durationMs;
        private Optional<Integer> added;
        private Optional<Integer> removed;
        private Optional<Long> deniedAt = Optional.empty();
        private long lastAt;
        /** Named by what the tool said it did, not by its call. */
        private boolean described;

        Building(AgentEventEnvelope event, String kind, Optional<String> tool, String target, String state, Optional<Long> durationMs, Optional<Integer> added,
                Optional<Integer> removed, boolean fromApproval)
        {
            this.id = event.sequence();
            this.kind = kind;
            this.tool = tool;
            this.target = target;
            this.at = event.occurredAt().toEpochMilli();
            this.lastAt = at;
            this.state = state;
            this.durationMs = durationMs;
            this.added = added;
            this.removed = removed;
            this.fromApproval = fromApproval;
            events.add(event);
        }

        /** This step, named by a file only a later report gave. */
        Building named(String file)
        {
            target = text(file, 300);
            return this;
        }

        void update(Building later, AgentEventEnvelope event)
        {
            events.add(event);
            if (event.payload() instanceof AgentEventPayload.ToolActivity tool) {
                receiptFile(tool).ifPresent(this::named);
            }
            // A retry names its latest attempt; a tool, what its result said it did.
            if (kind.equals("retry") || kind.equals("tool") && later.described) {
                target = later.target;
            }
            lastAt = later.at;
            // A refusal stands; anything else takes the newest report.
            if (!state.equals("rejected")) {
                state = later.state;
            }
            durationMs = later.durationMs.or(() -> durationMs);
            added = later.added.or(() -> added);
            removed = later.removed.or(() -> removed);
        }

        Found found()
        {
            Optional<Long> took = durationMs.or(() -> state.equals("running") || state.equals("waiting") || lastAt <= at ? Optional.empty() : Optional.of(lastAt - at));
            return new Found(new Step(id, kind, tool, target, state, at, took, added, removed), events, deniedAt);
        }
    }
}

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
package io.github.shiftinglabs.shifting.app.notices;

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.core.domain.AssistantAssessment;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.lineExcerpt;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * The tasks whose finishes tell the user though nothing is left for them, since they asked to be told the next time. What finished before
 * they asked stays quiet.
 */
@Component
public class ToldTasks
{
    /** Why such a finish tells the user. The app reads the same words to know the card. */
    public static final String ASKED = "You asked to be told.";
    /** Why a finish like one of those tells them, in another task of the repository. */
    public static final String ALIKE = "You asked to be told about work like this.";
    private static final String KEY = "assistant.tell-me:";
    /** Kept for a task they stopped hearing about, so work like one they asked about does not bring it back. */
    private static final String OFF = "off";
    private static final Duration LEARNED = Duration.ofDays(30);
    private static final int EXAMPLES = 3;
    private static final int EXAMPLE_CHARACTERS = 160;

    private final AppSettingsStore settings;
    private final AgentTaskStore tasks;
    private final AssistantFollowStore follows;
    private final Clock clock;

    public ToldTasks(AppSettingsStore settings, AgentTaskStore tasks, AssistantFollowStore follows, Clock clock)
    {
        this.settings = requireNonNull(settings, "settings is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.follows = requireNonNull(follows, "follows is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Tells the user each time this task finishes from now on, or stops. */
    public void change(TaskId task, boolean told)
    {
        checkArgument(tasks.find(task).isPresent(), "That task is gone");
        marked().stream().filter(other -> tasks.find(TaskId.valueOf(other)).isEmpty()).forEach(other -> settings.delete(KEY + other));
        settings.put(KEY + task, told ? Long.toString(clock.millis()) : OFF);
    }

    /** Whether the user wants to be told each time this task finishes. */
    public boolean wanted(String task)
    {
        return since(task).isPresent();
    }

    /** Whether a turn of this task that ended then tells the user. */
    public boolean tells(String task, Instant ended)
    {
        return since(task).filter(ended::isAfter).isPresent();
    }

    /**
     * The finishes in this task's repository that stayed quiet until the user asked to be told, newest first, a line each, so the next one
     * like them reaches them too. Empty for a task they stopped hearing about.
     */
    public String alike(AgentTask task)
    {
        String id = task.id().toString();
        if (settings.get(KEY + id).filter(OFF::equals).isPresent()) {
            return "";
        }
        Instant learned = clock.instant().minus(LEARNED);
        return marked().stream()
                .filter(other -> !other.equals(id))
                .flatMap(other -> since(other).filter(learned::isBefore).map(asked -> Map.entry(other, asked)).stream())
                .sorted(Map.Entry.<String, Instant>comparingByValue().reversed())
                .flatMap(asked -> example(task, asked.getKey(), asked.getValue()).stream())
                .limit(EXAMPLES)
                .collect(joining());
    }

    /** What the user saw when they asked: the other task's newest quiet finish then. */
    private Optional<String> example(AgentTask task, String other, Instant asked)
    {
        return tasks.find(TaskId.valueOf(other)).filter(found -> found.repository().equals(task.repository()))
                .flatMap(found -> quietFinish(follows.assessments(other), asked)
                        .map(read -> "- “" + lineExcerpt(found.title(), 80) + "”: " + lineExcerpt(read.report().assessment().orElse(read.sourceLine()), EXAMPLE_CHARACTERS)
                                + " It stayed quiet because: " + lineExcerpt(read.report().deliveryReason(), EXAMPLE_CHARACTERS) + "\n"));
    }

    /** The newest finish of a task that was read by then, as its newest answered read tells it, when no read of it reached the user. */
    public static Optional<AssistantAssessment> quietFinish(Collection<AssistantAssessment> reads, Instant by)
    {
        List<AssistantAssessment> known = reads.stream().filter(read -> read.finishedTurn().isPresent() && !read.at().isAfter(by))
                .sorted(comparing(AssistantAssessment::at).reversed()).collect(toImmutableList());
        return known.stream().findFirst()
                .filter(newest -> reads.stream().filter(read -> read.finishedTurn().equals(newest.finishedTurn()))
                        .allMatch(read -> read.state() == AssistantAssessment.State.QUIET))
                // A later read that failed says nothing of its own, so the one before it still tells.
                .flatMap(newest -> known.stream().filter(read -> read.finishedTurn().equals(newest.finishedTurn()) && read.report().assessment().isPresent()).findFirst());
    }

    private List<String> marked()
    {
        return settings.keys(KEY).stream().map(key -> key.substring(KEY.length())).collect(toImmutableList());
    }

    /** From when the user wants to hear of a task. */
    private Optional<Instant> since(String task)
    {
        return settings.get(KEY + task).filter(value -> !value.equals(OFF)).map(Long::parseLong).map(Instant::ofEpochMilli);
    }
}

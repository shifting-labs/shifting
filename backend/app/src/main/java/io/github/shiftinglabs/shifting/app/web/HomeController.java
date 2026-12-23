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
package io.github.shiftinglabs.shifting.app.web;

import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.app.assistant.AssistantFinished;
import io.github.shiftinglabs.shifting.app.home.CardThreads;
import io.github.shiftinglabs.shifting.app.home.DecisionHistory;
import io.github.shiftinglabs.shifting.app.home.DecisionTimelines;
import io.github.shiftinglabs.shifting.app.home.HomeDecisions;
import io.github.shiftinglabs.shifting.app.home.PullDecisions;
import io.github.shiftinglabs.shifting.app.notices.ToldTasks;
import io.github.shiftinglabs.shifting.core.domain.DecisionEvent;
import io.github.shiftinglabs.shifting.core.domain.HomeDecision;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** Home's shared memory: the last day's decisions, which both Finished tabs list, and each card's Assistant conversation. */
@RestController
@RequestMapping("/api/home")
public class HomeController
{
    private final HomeDecisions decisions;
    private final DecisionTimelines timelines;
    private final PullDecisions pulls;
    private final CardThreads threads;
    private final AssistantFinished finished;
    private final ToldTasks toldTasks;
    private final Clock clock;

    public HomeController(HomeDecisions decisions, DecisionTimelines timelines, PullDecisions pulls, CardThreads threads, AssistantFinished finished,
            ToldTasks toldTasks, Clock clock)
    {
        this.decisions = requireNonNull(decisions, "decisions is null");
        this.timelines = requireNonNull(timelines, "timelines is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.threads = requireNonNull(threads, "threads is null");
        this.finished = requireNonNull(finished, "finished is null");
        this.toldTasks = requireNonNull(toldTasks, "toldTasks is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** What the Assistant did without being asked in the last week, and what it read that needed nothing from the user. */
    @GetMapping("/assistant-finished")
    public AssistantFinished.Week assistantFinished()
    {
        return finished.lastWeek();
    }

    /** The user's Tell me next time on a task, or their Stop telling me. */
    @PostMapping("/told-tasks")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void tell(@RequestBody ToldRequest request)
    {
        toldTasks.change(TaskId.valueOf(checkText(request.task(), "task")), request.told());
    }

    public record ToldRequest(String task, boolean told) {}

    @GetMapping("/decisions")
    public List<HomeDecision> decisions()
    {
        return decisions.recent();
    }

    /** Which request of each pull request reaches the user, which it stands for, and which wait behind it. */
    @GetMapping("/pull-decisions")
    public List<PullDecisions.PullDecision> pullDecisions()
    {
        return pulls.current();
    }

    @PostMapping("/timeline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void observe(@RequestBody List<DecisionEvent> events)
    {
        timelines.record(events);
    }

    @GetMapping("/timeline")
    public List<DecisionHistory.Entry> timeline(@RequestParam String work)
    {
        return timelines.timeline(checkText(work, "work", 1024));
    }

    @GetMapping("/timelines")
    public List<DecisionEvent> timelines()
    {
        return timelines.open();
    }

    /** A decision this Mac's Home made, once it ran. */
    @PostMapping("/decisions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decided(@RequestBody DecisionRequest request)
    {
        checkText(request.card(), "card", 512);
        checkText(request.outcome(), "outcome", 400);
        checkText(request.tone(), "tone", 40);
        checkArgument(request.verdict() != null && request.key() != null && request.options() != null, "verdict, key and options are required");
        decisions.record(new HomeDecision(UUID.randomUUID().toString(), request.card(), request.outcome(), Optional.empty(), request.tone(), request.verdict(), request.key(),
                request.options(), request.chosen(), HomeDecision.Source.MAC, request.failed(), request.detail(), clock.instant()));
    }

    /**
     * @param detail what the Mac's Finished row draws when it opens, as the Mac wrote it
     */
    public record DecisionRequest(String card, String outcome, String tone, String verdict, String key, List<String> options, Optional<Integer> chosen,
            Optional<String> failed, Optional<String> detail) {}

    /** The card's Assistant conversation, while it has one. */
    @GetMapping("/card-threads")
    public CardThreadResponse thread(@RequestParam String card)
    {
        checkText(card, "card", 512);
        return new CardThreadResponse(threads.find(card));
    }

    /** The card's Assistant conversation, begun now when it has none. */
    @PostMapping("/card-threads")
    public CardThreadResponse open(@RequestBody CardThreadRequest request)
    {
        checkText(request.card(), "card", 512);
        return new CardThreadResponse(Optional.of(threads.open(request.card())));
    }

    public record CardThreadRequest(String card) {}

    public record CardThreadResponse(Optional<String> conversationId) {}
}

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

import io.github.shiftinglabs.shifting.app.agenda.AgendaRecaps;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSchedule;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSettings;
import io.github.shiftinglabs.shifting.app.agenda.AgendaView;
import io.github.shiftinglabs.shifting.app.agenda.Aim;
import io.github.shiftinglabs.shifting.app.agenda.AimParts;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agenda.Lessons;
import io.github.shiftinglabs.shifting.app.agenda.Plans;
import io.github.shiftinglabs.shifting.app.agenda.QueueFixes;
import io.github.shiftinglabs.shifting.app.home.PullDecisions;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api")
public class AgendaController
{
    /** As much as an answer to an agent's question takes. */
    private static final int MAX_WORDS = 4000;

    private final AgendaService agenda;
    private final AgendaRecaps recaps;
    private final AgendaSettings settings;
    private final Lessons lessons;
    private final QueueFixes fixes;
    private final PullDecisions pulls;
    private final Plans plans;
    private final AimParts aimParts;

    public AgendaController(AgendaService agenda, AgendaRecaps recaps, AgendaSettings settings, Lessons lessons, QueueFixes fixes, PullDecisions pulls, Plans plans,
            AimParts aimParts)
    {
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.recaps = requireNonNull(recaps, "recaps is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.lessons = requireNonNull(lessons, "lessons is null");
        this.fixes = requireNonNull(fixes, "fixes is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.plans = requireNonNull(plans, "plans is null");
        this.aimParts = requireNonNull(aimParts, "aimParts is null");
    }

    @GetMapping("/agenda/today")
    public AgendaView today(@RequestParam Optional<String> workspaceId)
    {
        return agenda.today(workspaceId.filter(value -> !value.isBlank()));
    }

    /** The longer work today's picks belong to, beside them on Home. */
    @GetMapping("/agenda/plan")
    public Plans.Plan plan()
    {
        return plans.plan();
    }

    @PutMapping("/agenda/today/marks")
    public AgendaView mark(@RequestBody MarkRequest request)
    {
        checkText(request.ref(), "ref");
        return agenda.mark(request.ref(), request.mark());
    }

    /** An empty mark clears the user's own, so stored facts decide again. */
    public record MarkRequest(String ref, Optional<AgendaDay.Mark> mark) {}

    @PostMapping("/agenda/today/start")
    public AgendaView start(@RequestBody StartRequest request)
    {
        return agenda.start(checkText(request.ref(), "ref"), Optional.of(request.choice().toDomain()), request.update(), request.words());
    }

    /** {@code words} are the user's own, added to the task's brief. */
    public record StartRequest(String ref, Choice choice, boolean update, Optional<String> words)
    {
        public StartRequest
        {
            requireNonNull(choice, "Choose a workspace and agent first");
            checkOptionalText(words, "words", MAX_WORDS);
        }
    }

    public record Choice(String workspaceId, String laneId, String model, Optional<String> effort, DevelopmentAutomationDto automation, ItemTaskStarter.ItemSettings itemSettings)
    {
        ItemTaskStarter.Choice toDomain()
        {
            return new ItemTaskStarter.Choice(workspaceId, laneId, model, effort, automation.toDomain().chosen(), itemSettings);
        }
    }

    public record PickRequest(String ref) {}

    @PostMapping("/agenda/today/opened")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void opened(@RequestBody PickRequest request)
    {
        checkText(request.ref(), "ref");
        agenda.opened(request.ref());
    }

    /** Clears a pick with Got it, and what it stood for on its pull request, until something newer happens on it. */
    @PostMapping("/agenda/today/got-it")
    public AgendaView gotIt(@RequestBody PickRequest request)
    {
        checkText(request.ref(), "ref");
        pulls.dismissRest(PullDecisions.WAIT + request.ref(), PullDecisions.WAIT + request.ref());
        return agenda.gotIt(request.ref());
    }

    /** Sends the fix of the user's own pull request in the queue to its development task, on the user's click. */
    @PostMapping("/agenda/today/fix")
    public AgendaView fix(@RequestBody FixRequest request)
    {
        checkText(request.ref(), "ref");
        return fixes.fix(request.ref(), request.words(), pulls.questionNote(request.ref(), request.answer()));
    }

    /** {@code words} are the user's own, added to what the task is asked to fix; {@code answer} answers the question its task had open. */
    public record FixRequest(String ref, Optional<String> words, Optional<String> answer)
    {
        public FixRequest
        {
            checkOptionalText(words, "words", MAX_WORDS);
            checkOptionalText(answer, "answer", MAX_WORDS);
        }
    }

    /** Holds an item of the queue until tomorrow, a time, the next push to its pull request, or its checks passing. */
    @PostMapping("/agenda/today/hold")
    public AgendaView hold(@RequestBody HoldRequest request)
    {
        checkText(request.ref(), "ref");
        checkText(request.until(), "until");
        return agenda.hold(request.ref(), request.until(), request.time(), request.pullRef());
    }

    /**
     * @param until tomorrow, time, push or checks
     * @param time when a hold until a time ends
     * @param pullRef the pull request a notice waits for when held until its next push
     */
    public record HoldRequest(String ref, String until, Optional<Instant> time, Optional<String> pullRef) {}

    @GetMapping("/agenda/recap")
    public AgendaRecaps.Recap recap()
    {
        return recaps.recap();
    }

    @PutMapping("/agenda/today/worth")
    public AgendaRecaps.Recap rate(@RequestBody WorthRequest request)
    {
        agenda.rate(request.worth());
        return recaps.recap();
    }

    /** An empty answer takes the rating back. */
    public record WorthRequest(Optional<Boolean> worth) {}

    @PutMapping("/agenda/today/lesson")
    public Lessons.Draft lesson(@RequestBody LessonRequest request)
    {
        return request.keep() ? lessons.keep(request.text().orElse("")) : lessons.discard();
    }

    /** Keeps today's drafted lesson in the words given, or discards it. */
    public record LessonRequest(boolean keep, Optional<String> text) {}

    @GetMapping("/agenda/picks")
    public AgendaService.PicksView picks()
    {
        return agenda.picksView();
    }

    @PutMapping("/agenda/picks")
    public AgendaService.PicksView savePicks(@RequestBody PicksRequest request)
    {
        return agenda.savePicks(request.aims(), request.muted(), request.personalized());
    }

    /** The parts there are to know in an area the user aims at, for them to change and save. */
    @PostMapping("/agenda/aims/parts")
    public List<Aim.Part> suggestParts(@RequestBody PartsRequest request)
    {
        return aimParts.suggest(checkText(request.area(), "area"), checkText(request.sentence(), "sentence"));
    }

    public record PartsRequest(String area, String sentence) {}

    public record PicksRequest(List<Aim> aims, List<String> muted, boolean personalized)
    {
        public PicksRequest
        {
            checkArgument(aims != null && muted != null, "aims and muted are required");
        }
    }

    @DeleteMapping("/agenda/picks/less")
    public AgendaService.PicksView undoLess(@RequestParam String ref)
    {
        checkText(ref, "ref");
        return agenda.undoLess(ref);
    }

    @PostMapping("/agenda/picks/reset")
    public AgendaService.PicksView resetPicks()
    {
        return agenda.resetPicks();
    }

    @GetMapping("/settings/agenda")
    public AgendaSchedule schedule()
    {
        return settings.schedule();
    }

    @PutMapping("/settings/agenda")
    public AgendaSchedule saveSchedule(@RequestBody AgendaSchedule schedule)
    {
        return settings.save(schedule);
    }
}

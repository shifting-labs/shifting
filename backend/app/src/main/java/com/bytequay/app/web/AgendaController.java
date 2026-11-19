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
package com.bytequay.app.web;

import com.bytequay.app.agenda.AgendaRecaps;
import com.bytequay.app.agenda.AgendaSchedule;
import com.bytequay.app.agenda.AgendaService;
import com.bytequay.app.agenda.AgendaSettings;
import com.bytequay.app.agenda.AgendaView;
import com.bytequay.app.agenda.Lessons;
import com.bytequay.core.domain.AgendaDay;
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

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api")
public class AgendaController
{
    private final AgendaService agenda;
    private final AgendaRecaps recaps;
    private final AgendaSettings settings;
    private final Lessons lessons;

    public AgendaController(AgendaService agenda, AgendaRecaps recaps, AgendaSettings settings, Lessons lessons)
    {
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.recaps = requireNonNull(recaps, "recaps is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.lessons = requireNonNull(lessons, "lessons is null");
    }

    @GetMapping("/agenda/today")
    public AgendaView today(@RequestParam(required = false) String workspaceId)
    {
        return agenda.today(Optional.ofNullable(workspaceId).filter(value -> !value.isBlank()));
    }

    @PutMapping("/agenda/today/marks")
    public AgendaView mark(@RequestBody MarkRequest request)
    {
        checkArgument(request.ref() != null && !request.ref().isBlank(), "ref is required");
        return agenda.mark(request.ref(), request.mark());
    }

    /** An empty mark clears the user's own, so stored facts decide again. */
    public record MarkRequest(String ref, Optional<AgendaDay.Mark> mark) {}

    @PostMapping("/agenda/today/start")
    public AgendaView start(@RequestBody PickRequest request)
    {
        checkArgument(request.ref() != null && !request.ref().isBlank(), "ref is required");
        return agenda.start(request.ref());
    }

    public record PickRequest(String ref) {}

    @PostMapping("/agenda/today/opened")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void opened(@RequestBody PickRequest request)
    {
        checkArgument(request.ref() != null && !request.ref().isBlank(), "ref is required");
        agenda.opened(request.ref());
    }

    /** Clears a pick with Got it, until something newer happens on it. */
    @PostMapping("/agenda/today/got-it")
    public AgendaView gotIt(@RequestBody PickRequest request)
    {
        checkArgument(request.ref() != null && !request.ref().isBlank(), "ref is required");
        return agenda.gotIt(request.ref());
    }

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
        checkArgument(request.pinned() != null && request.muted() != null, "pinned and muted are required");
        return agenda.savePicks(request.pinned(), request.muted(), request.personalized());
    }

    public record PicksRequest(List<String> pinned, List<String> muted, boolean personalized) {}

    @DeleteMapping("/agenda/picks/less")
    public AgendaService.PicksView undoLess(@RequestParam String ref)
    {
        checkArgument(!ref.isBlank(), "ref is required");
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
        checkArgument(schedule != null, "schedule is required");
        return settings.save(schedule);
    }
}

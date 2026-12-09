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

import io.github.shiftinglabs.shifting.app.calendar.CalendarMeetings;
import io.github.shiftinglabs.shifting.app.calendar.CalendarService;
import io.github.shiftinglabs.shifting.app.calendar.ReminderService;
import io.github.shiftinglabs.shifting.app.calendar.WeeklyReports;
import io.github.shiftinglabs.shifting.core.domain.Reminder;
import io.github.shiftinglabs.shifting.core.domain.WeeklyReport;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.web.RequestDays.checkSpan;
import static io.github.shiftinglabs.shifting.app.web.RequestDays.day;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/calendar")
public class CalendarController
{
    private final CalendarService calendar;
    private final CalendarMeetings meetings;
    private final WeeklyReports reports;
    private final ReminderService reminders;

    public CalendarController(CalendarService calendar, CalendarMeetings meetings, WeeklyReports reports, ReminderService reminders)
    {
        this.calendar = requireNonNull(calendar, "calendar is null");
        this.meetings = requireNonNull(meetings, "meetings is null");
        this.reports = requireNonNull(reports, "reports is null");
        this.reminders = requireNonNull(reminders, "reminders is null");
    }

    public record ReportText(String text) {}

    public record Shown(String key, boolean shown) {}

    public record Snooze(Optional<Instant> until) {}

    @GetMapping
    public CalendarService.Range days(@RequestParam String from, @RequestParam String to)
    {
        LocalDate first = day(from);
        LocalDate last = day(to);
        checkSpan(first, last, CalendarService.MAXIMUM_DAYS);
        return calendar.days(first, last);
    }

    /** Every Google account's calendars, and which of them and of Shifting's own sources show. */
    @GetMapping("/sources")
    public CalendarMeetings.Sources sources()
    {
        return meetings.sources();
    }

    @PutMapping("/sources")
    public CalendarMeetings.Sources show(@RequestBody Shown request)
    {
        if (request == null || request.key() == null || request.key().isBlank()) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(400), "Name a calendar to show or hide");
        }
        meetings.show(request.key(), request.shown());
        return meetings.sources();
    }

    /** The shown calendars' meetings, read from Google on request; {@code fresh} reads again rather than reuse a read of the last two minutes. */
    @GetMapping("/meetings")
    public CalendarMeetings.Meetings meetings(@RequestParam String from, @RequestParam String to, @RequestParam(defaultValue = "false") boolean fresh)
    {
        LocalDate first = day(from);
        LocalDate last = day(to);
        checkSpan(first, last, CalendarService.MAXIMUM_DAYS);
        return meetings.meetings(first, last, fresh);
    }

    /** The weeks starting from {@code from} to {@code to} that have a report. */
    @GetMapping("/reports")
    public List<WeeklyReports.Mark> reports(@RequestParam String from, @RequestParam String to)
    {
        return reports.marks(day(from), day(to));
    }

    /** The report on the day, week or month that starts at {@code start}, or nothing when it has none. */
    @GetMapping("/reports/{span}/{start}")
    public WeeklyReports.Report report(@PathVariable String span, @PathVariable String start)
    {
        return reports.find(span(span), day(start)).orElse(null);
    }

    /** Drafts the span's report afresh, on the user's click. */
    @PostMapping("/reports/{span}/{start}")
    public WeeklyReports.Report write(@PathVariable String span, @PathVariable String start)
    {
        return reports.write(span(span), day(start));
    }

    @PutMapping("/reports/{span}/{start}")
    public WeeklyReports.Report save(@PathVariable String span, @PathVariable String start, @RequestBody ReportText request)
    {
        if (request == null || request.text() == null) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(400), "The report's text is missing");
        }
        return reports.save(span(span), day(start), request.text());
    }

    /** The reminders on the days from {@code from} to {@code to}; a repeating one at each time it comes. */
    @GetMapping("/reminders")
    public List<Reminder> reminders(@RequestParam String from, @RequestParam String to)
    {
        LocalDate first = day(from);
        LocalDate last = day(to);
        checkSpan(first, last, CalendarService.MAXIMUM_DAYS);
        return reminders.between(first, last);
    }

    /** The reminders whose alarm goes off on this Mac now; the app reads them every few seconds. */
    @GetMapping("/reminders/ringing")
    public List<Reminder> ringing()
    {
        return reminders.ringing();
    }

    @PostMapping("/reminders")
    public Reminder create(@RequestBody ReminderService.Draft draft)
    {
        return reminders.create(draft);
    }

    @PutMapping("/reminders/{id}")
    public Reminder update(@PathVariable String id, @RequestBody ReminderService.Draft draft)
    {
        return reminders.update(id, draft).orElseThrow(CalendarController::noReminder);
    }

    @DeleteMapping("/reminders/{id}")
    public void delete(@PathVariable String id)
    {
        if (!reminders.delete(id)) {
            throw noReminder();
        }
    }

    @PostMapping("/reminders/{id}/done")
    public Reminder done(@PathVariable String id)
    {
        return reminders.done(id).orElseThrow(CalendarController::noReminder);
    }

    @PostMapping("/reminders/{id}/snooze")
    public Reminder snooze(@PathVariable String id, @RequestBody(required = false) Snooze request)
    {
        return reminders.snooze(id, request == null || request.until() == null ? Optional.empty() : request.until()).orElseThrow(CalendarController::noReminder);
    }

    private static WeeklyReport.Span span(String span)
    {
        return Arrays.stream(WeeklyReport.Span.values()).filter(each -> each.name().equalsIgnoreCase(span)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatusCode.valueOf(400), "A report is on a day, a week or a month"));
    }

    private static ResponseStatusException noReminder()
    {
        return new ResponseStatusException(HttpStatusCode.valueOf(404), "This reminder no longer exists");
    }
}

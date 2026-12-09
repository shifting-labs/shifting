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
import io.github.shiftinglabs.shifting.app.calendar.WeeklyReports;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;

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

    public CalendarController(CalendarService calendar, CalendarMeetings meetings, WeeklyReports reports)
    {
        this.calendar = requireNonNull(calendar, "calendar is null");
        this.meetings = requireNonNull(meetings, "meetings is null");
        this.reports = requireNonNull(reports, "reports is null");
    }

    public record ReportText(String text) {}

    public record Shown(String key, boolean shown) {}

    @GetMapping
    public CalendarService.Range days(@RequestParam String from, @RequestParam String to)
    {
        LocalDate first = day(from);
        LocalDate last = day(to);
        checkSpan(first, last, CalendarService.MAXIMUM_DAYS);
        return calendar.days(first, last);
    }

    @GetMapping("/busy")
    public CalendarService.Busy busy(@RequestParam String from, @RequestParam String to)
    {
        LocalDate first = day(from);
        LocalDate last = day(to);
        checkSpan(first, last, CalendarService.MAXIMUM_DAYS);
        return calendar.busy(first, last);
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

    /** The week's report, or nothing when the week has none. */
    @GetMapping("/reports/{week}")
    public WeeklyReports.Report report(@PathVariable String week)
    {
        return reports.find(day(week)).orElse(null);
    }

    /** Drafts the week's report afresh, on the user's click. */
    @PostMapping("/reports/{week}")
    public WeeklyReports.Report write(@PathVariable String week)
    {
        return reports.write(day(week));
    }

    @PutMapping("/reports/{week}")
    public WeeklyReports.Report save(@PathVariable String week, @RequestBody ReportText request)
    {
        if (request == null || request.text() == null) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(400), "The report's text is missing");
        }
        return reports.save(day(week), request.text());
    }
}

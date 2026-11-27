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
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.JiraComment;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.JiraTicket;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Person;
import io.github.shiftinglabs.shifting.integration.jira.JiraClient;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/** A Jira ticket for the phone's item sheet, from the copy the Mac last saved: it calls no Jira and needs no sign-in. */
@Service
public class CompanionJiraReader
{
    private static final int COMMENTS = 10;

    private final JiraClient jira;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionJiraReader(JiraClient jira, ObjectMapper mapper, Clock clock)
    {
        this.jira = requireNonNull(jira, "jira is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public JiraTicket ticket(String cloudId, String issueId)
    {
        JiraIssue issue = jira.cachedIssue(cloudId, issueId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This ticket is not saved on the Mac"));
        // The saved detail adds who reported it; without one, the ticket alone still shows.
        Optional<JiraDtos.Person> reporter;
        try {
            reporter = jira.detail(issue.connectionId(), cloudId, issueId, false).reporter();
        }
        catch (RuntimeException unsaved) {
            reporter = Optional.empty();
        }
        List<JiraDtos.Comment> saved = issue.comments();
        List<JiraComment> comments = saved.stream().skip(Math.max(0, saved.size() - COMMENTS))
                .map(comment -> new JiraComment(text(comment.author().displayName(), 200), text(comment.body(), 2000), millis(comment.created())))
                .collect(toImmutableList());
        String description = issue.body().strip();
        for (int length = 4000; ; length /= 2) {
            JiraTicket ticket = new JiraTicket(1, clock.millis(), cloudId, issueId, text(issue.key(), 64), text(issue.url(), 2000), text(issue.title(), 2000),
                    text(issue.status().name(), 100), issue.status().category().toLowerCase(Locale.ROOT), reporter.map(person -> new Person(text(person.displayName(), 200))),
                    issue.assignee().map(person -> new Person(text(person.displayName(), 200))), issue.priority().map(choice -> text(choice.name(), 100)),
                    text(description, length), length > 500 ? comments : comments.stream().skip(Math.max(0, comments.size() - 2)).collect(toImmutableList()),
                    issue.updatedAt().toEpochMilli());
            if (fits(mapper, ticket) || length < 100) {
                return ticket;
            }
        }
    }

    private static long millis(String value)
    {
        try {
            return OffsetDateTime.parse(value).toInstant().toEpochMilli();
        }
        catch (DateTimeParseException unreadable) {
            return Instant.EPOCH.toEpochMilli();
        }
    }
}

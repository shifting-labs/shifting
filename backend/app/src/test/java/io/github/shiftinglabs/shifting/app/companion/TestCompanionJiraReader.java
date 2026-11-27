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
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.JiraTicket;
import io.github.shiftinglabs.shifting.integration.jira.JiraClient;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestCompanionJiraReader
{
    private static final Instant NOW = Instant.parse("2026-11-16T09:00:00Z");

    private final JiraClient jira = mock(JiraClient.class);
    private final CompanionJiraReader reader = new CompanionJiraReader(jira, new ObjectMapper().findAndRegisterModules(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void readsOnlyTheSavedTicketWithItsReporterAndNewestComments()
    {
        JiraDtos.Person riley = new JiraDtos.Person("account-1", "riley", Optional.empty());
        ImmutableList.Builder<JiraDtos.Comment> comments = ImmutableList.builder();
        for (int index = 0; index < 12; index++) {
            comments.add(new JiraDtos.Comment("comment-" + index, Optional.empty(), riley, "Seen on table " + index + ".", "2026-11-1" + (index % 6) + "T08:00:00.000+0000",
                    "2026-11-10T08:00:00.000+0000", false, Optional.empty()));
        }
        JiraIssue issue = new JiraIssue("connection", "cloud", "10088", "STOR-88", "https://example.atlassian.net/browse/STOR-88", "Manifest stats are missing",
                "Old tables have no column stats.", "Bug", new JiraDtos.Status("3", "In progress", "indeterminate"), Optional.of(riley), ImmutableList.of(),
                Optional.of(new JiraDtos.Choice("2", "High")), Optional.empty(), false, false, NOW.minusSeconds(3600), Optional.empty(), Optional.empty(),
                comments.build(), false, Optional.empty(), Optional.empty());
        when(jira.cachedIssue("cloud", "10088")).thenReturn(Optional.of(issue));
        when(jira.detail("connection", "cloud", "10088", false)).thenThrow(new IllegalStateException("Ticket detail is not cached"));

        JiraTicket ticket = reader.ticket("cloud", "10088");
        assertThat(ticket.key()).isEqualTo("STOR-88");
        assertThat(ticket.category()).isEqualTo("indeterminate");
        assertThat(ticket.assignee()).contains(new CompanionReadContract.Person("riley"));
        assertThat(ticket.reporter()).isEmpty();
        assertThat(ticket.priority()).contains("High");
        assertThat(ticket.comments()).hasSize(10);
        assertThat(ticket.comments().getLast().body()).isEqualTo("Seen on table 11.");

        assertThatThrownBy(() -> reader.ticket("cloud", "10089")).isInstanceOf(ResponseStatusException.class);
    }
}

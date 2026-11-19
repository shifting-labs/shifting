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
package com.bytequay.app.companion;

import com.bytequay.app.activity.AreaProfile;
import com.bytequay.app.activity.AreaProfiles;
import com.bytequay.app.agenda.AgendaService;
import com.bytequay.app.agenda.AgendaView;
import com.bytequay.app.notices.AppNotice;
import com.bytequay.app.notices.AppNoticeService;
import com.bytequay.core.domain.AgendaTarget;
import com.bytequay.core.domain.AssistantReport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class TestCompanionAssistantReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final AgendaTarget TARGET = AgendaTarget.of(AgendaTarget.Kind.WORK, "workspace", "work");
    private final AgendaService agenda = mock(AgendaService.class);
    private final AreaProfiles areas = mock(AreaProfiles.class);
    private final AppNoticeService notices = mock(AppNoticeService.class);
    private final CompanionAssistantReferences references = mock(CompanionAssistantReferences.class);
    private final CompanionAssistantReader reader = new CompanionAssistantReader(agenda, areas, notices, references, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void readsTodaysPicksWithTheAreaSummaryAndCurrentNoticeStatesWithoutTakingActions()
    {
        when(areas.current()).thenReturn(new AreaProfile(Optional.of("Reviewing storage plugins"), ImmutableList.of(), ImmutableMap.of()));
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(item(1, "Actual reason", "done"), item(2, "Later", "tomorrow"), item(3, "Less", "less"))));
        // A delivered result reaches the phone; a quiet one, which asked nothing and needs nothing, does not.
        when(notices.taskAlerts()).thenReturn(ImmutableList.of(
                notice("result", AppNotice.Kind.TURN_FINISHED, Optional.empty()).delivered(AssistantReport.Delivery.ANNOUNCE, "The turn delivered its work."),
                notice("quiet", AppNotice.Kind.TURN_FINISHED, Optional.empty()), notice("expired", AppNotice.Kind.APPROVAL, Optional.of(NOW)),
                notice("approval", AppNotice.Kind.APPROVAL, Optional.of(NOW.plusSeconds(30)))));
        var result = reader.today();
        assertThat(result.state()).isEqualTo("READY");
        assertThat(result.summary()).contains("Reviewing storage plugins");
        assertThat(result.items().getFirst()).satisfies(item -> {
            assertThat(item.reason()).isEqualTo("Actual reason");
            assertThat(item.status()).isEqualTo("done");
            assertThat(item.doneText()).contains("Completed on the Mac");
        });
        // The phone knows set aside, not tomorrow or "less like this".
        assertThat(result.items()).extracting(CompanionAssistantContract.TodayItem::status).containsExactly("done", "dismissed", "dismissed");
        assertThat(result.attention()).extracting(CompanionAssistantContract.Attention::state).containsExactly("APPROVAL_REQUIRED", "RESULT_READY");
        assertThat(result.attention().getFirst().expiresAt()).contains(NOW.plusSeconds(30).toEpochMilli());
        verify(references, times(2)).resolve(AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", "11111111-1111-4111-8111-111111111111"));
        verify(agenda).today(Optional.empty());
        verify(notices).taskAlerts();
        verifyNoMoreInteractions(agenda, notices);
        assertThat(result.failure()).isEmpty();
    }

    @Test
    void disclosesShortenedReferenceTitles()
    {
        when(areas.current()).thenReturn(new AreaProfile(Optional.empty(), ImmutableList.of(), ImmutableMap.of()));
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(item(1, "Reason", "open"))));
        var reference = new CompanionAssistantContract.Reference("workItem", "workspace", Optional.empty(), Optional.empty(), Optional.empty(), Optional.of("work"),
                Optional.empty(), "Shortened title", Optional.of("PLANNED"));
        when(references.resolve(TARGET)).thenReturn(Optional.of(new CompanionAssistantReferences.Resolved(reference, true)));
        var result = reader.today();
        assertThat(result.truncated()).isTrue();
        assertThat(result.items()).singleElement().satisfies(item -> assertThat(item.truncated()).isTrue());
    }

    @Test
    void boundsCardsAndEscapedPayloadWithoutClaimingTheSelectionIsComplete()
            throws Exception
    {
        when(areas.current()).thenReturn(new AreaProfile(Optional.of("\u0001".repeat(20000)), ImmutableList.of(), ImmutableMap.of()));
        when(agenda.today(Optional.empty())).thenReturn(day(IntStream.range(0, 25).mapToObj(index -> item(index, "\u0001".repeat(10000), "open")).collect(toImmutableList())));
        when(notices.taskAlerts()).thenReturn(IntStream.range(0, 25)
                .mapToObj(index -> notice("notice-" + index, AppNotice.Kind.QUESTION, Optional.empty())).collect(toImmutableList()));
        var result = reader.today();
        assertThat(result.items().size()).isLessThanOrEqualTo(20);
        assertThat(result.attention()).hasSize(20);
        assertThat(result.truncated()).isTrue();
        assertThat(MAPPER.writeValueAsBytes(result).length).isLessThanOrEqualTo(128 * 1024);
    }

    @Test
    void requiresPairingBeforeReadingAssistantData()
    {
        CompanionPairingService pairing = mock(CompanionPairingService.class);
        CompanionAssistantReader source = mock(CompanionAssistantReader.class);
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(pairing).requirePaired();
        assertThatThrownBy(new CompanionAssistantController(pairing, source)::today).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(source);
    }

    private static AgendaView day(List<AgendaView.Item> items)
    {
        return new AgendaView("2026-11-10", NOW.minusSeconds(60), items,
                Optional.empty(), Optional.empty(), Optional.empty(), ImmutableMap.of(), ImmutableMap.of(), ImmutableMap.of());
    }

    private static AgendaView.Item item(int index, String why, String status)
    {
        return new AgendaView.Item("work:" + index, "unfinished", "start", "Work title", why, Optional.of(NOW), Optional.of("workspace"), TARGET, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), status, false, Optional.of("Completed on the Mac"), Optional.of(NOW),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static AppNotice notice(String id, AppNotice.Kind kind, Optional<Instant> expiry)
    {
        return new AppNotice(id, kind, "11111111-1111-4111-8111-111111111111", "workspace", Optional.empty(), Optional.empty(), "Task title",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "Stored message", "example/project", "agent", Optional.of("work"), NOW, expiry);
    }
}

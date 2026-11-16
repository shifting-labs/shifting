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

import com.bytequay.app.agenda.AgendaService;
import com.bytequay.app.agenda.AgendaView;
import com.bytequay.app.notices.AppNotice;
import com.bytequay.app.notices.AppNoticeService;
import com.bytequay.core.domain.AgendaTarget;
import com.bytequay.core.domain.AssistantReport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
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
    private final AppNoticeService notices = mock(AppNoticeService.class);
    private final CompanionAssistantReferences references = mock(CompanionAssistantReferences.class);
    private final CompanionAssistantReader reader = new CompanionAssistantReader(agenda, notices, references, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void readsAuthoritativeAgendaAndCurrentNoticeStatesWithoutTakingActions()
    {
        when(agenda.today(Optional.empty())).thenReturn(day("READY", Optional.of("Stored agenda"), Optional.empty(), ImmutableList.of(item(1, "Actual reason"))));
        // A delivered result reaches the phone; a quiet one, which asked nothing and needs nothing, does not.
        when(notices.taskAlerts()).thenReturn(ImmutableList.of(
                notice("result", AppNotice.Kind.TURN_FINISHED, Optional.empty()).delivered(AssistantReport.Delivery.ANNOUNCE, "The turn delivered its work."),
                notice("quiet", AppNotice.Kind.TURN_FINISHED, Optional.empty()), notice("expired", AppNotice.Kind.APPROVAL, Optional.of(NOW)),
                notice("approval", AppNotice.Kind.APPROVAL, Optional.of(NOW.plusSeconds(30)))));
        var result = reader.today();
        assertThat(result.state()).isEqualTo("READY");
        assertThat(result.summary()).contains("Stored agenda");
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.reason()).isEqualTo("Actual reason");
            assertThat(item.status()).isEqualTo("done");
            assertThat(item.doneText()).contains("Completed on the Mac");
        });
        assertThat(result.attention()).extracting(CompanionAssistantContract.Attention::state).containsExactly("APPROVAL_REQUIRED", "RESULT_READY");
        assertThat(result.attention().getFirst().expiresAt()).contains(NOW.plusSeconds(30).toEpochMilli());
        verify(references, times(2)).resolve(AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", "11111111-1111-4111-8111-111111111111"));
        verify(agenda).today(Optional.empty());
        verify(notices).taskAlerts();
        verifyNoMoreInteractions(agenda, notices);
    }

    @Test
    void disclosesShortenedReferenceTitles()
    {
        when(agenda.today(Optional.empty())).thenReturn(day("READY", Optional.empty(), Optional.empty(), ImmutableList.of(item(1, "Reason"))));
        var reference = new CompanionAssistantContract.Reference("workItem", "workspace", Optional.empty(), Optional.empty(), Optional.empty(), Optional.of("work"),
                Optional.empty(), "Shortened title", Optional.of("PLANNED"));
        when(references.resolve(TARGET)).thenReturn(Optional.of(new CompanionAssistantReferences.Resolved(reference, true)));
        var result = reader.today();
        assertThat(result.truncated()).isTrue();
        assertThat(result.items()).singleElement().satisfies(item -> assertThat(item.truncated()).isTrue());
    }

    @Test
    void preservesEmptyRunningAndFailureStates()
    {
        for (String state : ImmutableList.of("NONE", "RUNNING", "FAILED")) {
            when(agenda.today(Optional.empty())).thenReturn(day(state, Optional.empty(), Optional.of("Stored failure"), ImmutableList.of()));
            var result = reader.today();
            assertThat(result.state()).isEqualTo(state);
            assertThat(result.summary()).isEmpty();
            assertThat(result.failure()).contains("Stored failure");
            assertThat(result.items()).isEmpty();
        }
    }

    @Test
    void boundsCardsAndEscapedPayloadWithoutClaimingTheSelectionIsComplete()
            throws Exception
    {
        when(agenda.today(Optional.empty())).thenReturn(day("READY", Optional.of("\u0001".repeat(20000)), Optional.empty(),
                IntStream.range(0, 25).mapToObj(index -> item(index, "\u0001".repeat(10000))).collect(toImmutableList())));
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
        when(pairing.state()).thenReturn(CompanionHttpContract.State.empty());
        assertThatThrownBy(new CompanionAssistantController(pairing, source)::today).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(source);
    }

    private static AgendaView day(String state, Optional<String> summary, Optional<String> failure, List<AgendaView.Item> items)
    {
        return new AgendaView("2026-11-10", state, true, 540, Optional.of(NOW.minusSeconds(60)), Optional.empty(), summary, items, Optional.empty(), Optional.empty(), failure);
    }

    private static AgendaView.Item item(int index, String why)
    {
        return new AgendaView.Item("work:" + index, "Review", "Work title", "Work", why, Optional.of(NOW), Optional.of("workspace"), TARGET, Optional.empty(),
                "done", false, Optional.of("Completed on the Mac"), Optional.of(NOW));
    }

    private static AppNotice notice(String id, AppNotice.Kind kind, Optional<Instant> expiry)
    {
        return new AppNotice(id, kind, "11111111-1111-4111-8111-111111111111", "workspace", Optional.empty(), Optional.empty(), "Task title",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "Stored message", "example/project", "agent", Optional.of("work"), NOW, expiry);
    }
}

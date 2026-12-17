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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.assistant.AssistantRow;
import io.github.shiftinglabs.shifting.app.assistant.AssistantService;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantDraft;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantList;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionAssistantPresentation
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final AgendaTarget TARGET = AgendaTarget.of(AgendaTarget.Kind.WORK, "workspace", "work");
    private final AssistantService assistant = mock(AssistantService.class);
    private final CompanionAssistantReferences references = mock(CompanionAssistantReferences.class);
    private final CompanionAssistantPresentation presentation = new CompanionAssistantPresentation(assistant, references);

    @Test
    void showsStoredProposalWithoutCopyingExecutableRuleFiles()
    {
        var draft = presentation.read(AssistantItem.draft("chat", NOW, "Proposed issue", new AssistantDraft("workspace", "example/project", "x".repeat(9000), "work")));
        assertThat(draft.proposal()).isPresent().get().satisfies(proposal -> {
            assertThat(proposal.kind()).isEqualTo("DRAFT");
            assertThat(proposal.body()).hasSize(8192);
            assertThat(proposal.workItemId()).contains("work");
            assertThat(proposal.truncated()).isTrue();
        });
        var rule = presentation.read(AssistantItem.rule("chat", NOW, "Suggested rule", "private executable rule configuration"));
        assertThat(rule.proposal().orElseThrow().body()).isEmpty();
        assertThat(rule.proposal().orElseThrow().kind()).isEqualTo("RULE");
        verifyNoInteractions(assistant);
        verify(references).resolve(TARGET);
    }

    @Test
    void retainsSourceResultAndReportOutcomesButNeverTurnsOpenIntoAnUnboundLink()
    {
        AssistantReceipt receipt = new AssistantReceipt(AssistantReceipt.Operation.START_TASK, AssistantReceipt.Outcome.REFUSED, Optional.of("Existing reason"),
                Optional.of(TARGET), Optional.empty(), Optional.empty(), Optional.of(AssistantReceipt.Fix.OPEN), Optional.of("private action words"));
        var result = presentation.read(AssistantItem.receipt("chat", NOW, "Refused", receipt));
        assertThat(result.result()).isPresent().get().satisfies(value -> {
            assertThat(value.operation()).isEqualTo("START_TASK");
            assertThat(value.outcome()).isEqualTo("REFUSED");
            assertThat(value.detail()).contains("Existing reason");
        });
        verify(references).resolve(TARGET);
        var open = presentation.read(AssistantItem.receipt("chat", NOW, "Opened", AssistantReceipt.done(AssistantReceipt.Operation.OPEN, Optional.of(TARGET))));
        assertThat(open.references()).isEmpty();
        AssistantReport source = new AssistantReport(AssistantReport.State.PROPOSAL, "notice", TARGET, Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(),
                Optional.empty()).assessed("Stored assessment").offering(AssistantReport.Offer.PUSH);
        var report = presentation.read(new AssistantItem(UUID.randomUUID().toString(), "chat", NOW, AssistantItem.Kind.REPORT, "Optional next step", ImmutableList.of(),
                Optional.empty(), Optional.empty(), ImmutableMap.of(), false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(source), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
        assertThat(report.report()).isPresent().get().satisfies(value -> {
            assertThat(value.state()).isEqualTo("PROPOSAL");
            assertThat(value.assessment()).contains("Stored assessment");
            assertThat(value.offer()).contains("PUSH");
        });
    }

    @Test
    void doesNotGuessAnAccountFromUnscopedPullRequestListReferences()
    {
        var result = presentation.read(AssistantItem.list("chat", NOW, "Pull requests",
                new AssistantList(AssistantList.Style.CARDS, ImmutableList.of("pr:example/project#4"))));
        assertThat(result.references()).isEmpty();
        assertThat(result.truncated()).isTrue();
        verify(assistant).displayRows(ImmutableList.of());
        verifyNoInteractions(references);
    }

    @Test
    void disclosesShortenedLinkedReferenceTitles()
    {
        var reference = new CompanionAssistantContract.Reference("workItem", "workspace", Optional.empty(), Optional.empty(), Optional.empty(), Optional.of("work"),
                Optional.empty(), "Shortened title", Optional.of("PLANNED"));
        when(references.resolve(TARGET)).thenReturn(Optional.of(new CompanionAssistantReferences.Resolved(reference, true)));
        var result = presentation.read(AssistantItem.reply("chat", NOW, "Linked work", ImmutableMap.of("work:work", TARGET)));
        assertThat(result.references()).containsExactly(reference);
        assertThat(result.truncated()).isTrue();
    }

    @Test
    void resolvesOnlyBoundedStoredListReferences()
    {
        var refs = IntStream.range(0, 11).mapToObj(index -> "work:" + index).collect(toImmutableList());
        AssistantRow row = new AssistantRow("work:0", AssistantRow.Kind.WORK, "Canonical title", Optional.empty(), Optional.of("PLANNED"), Optional.empty(),
                Optional.empty(), Optional.empty(), false, false, false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), TARGET);
        when(assistant.displayRows(refs.subList(0, 10))).thenReturn(ImmutableMap.of("work:0", row));
        var reference = new CompanionAssistantContract.Reference("workItem", "workspace", Optional.of(1L), Optional.of(2L), Optional.empty(), Optional.of("work"),
                Optional.empty(), "Canonical title", Optional.of("PLANNED"));
        when(references.resolve(TARGET)).thenReturn(Optional.of(new CompanionAssistantReferences.Resolved(reference, false)));
        var result = presentation.read(AssistantItem.list("chat", NOW, "Work", new AssistantList(AssistantList.Style.CARDS, refs)));
        assertThat(result.references()).containsExactly(reference);
        assertThat(result.truncated()).isTrue();
        verify(assistant).displayRows(refs.subList(0, 10));
    }
}

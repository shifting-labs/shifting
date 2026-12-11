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
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ContinueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Request;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SignedRequest;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ACCOUNT;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ID;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.MAC;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.NOW;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.PHONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionRequestService
{
    @Test
    void workStartRequiresExplicitObservedRevisionAndStrictSourceVersion()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        String operation = """
                {"kind":"startWorkItem","workspaceID":"workspace","workItemID":"work","expectedRevision":0,
                 "source":{"kind":"issue","issueID":70,"number":7,"updatedAt":2000000000001}}
                """;
        var decoded = test.ledger.decode(operation.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class);
        assertThat(decoded).isEqualTo(new CompanionRequestContract.StartWorkItem("workspace", "work", 0,
                new CompanionWorkItemContract.Issue(70, 7, 2_000_000_000_001L), Optional.empty()));
        String edited = operation.replace("\"expectedRevision\":0,", "\"expectedRevision\":0,\"prompt\":\"Only the cart page\",");
        assertThat(test.ledger.decode(edited.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                .isEqualTo(new CompanionRequestContract.StartWorkItem("workspace", "work", 0, new CompanionWorkItemContract.Issue(70, 7, 2_000_000_000_001L),
                        Optional.of("Only the cart page")));
        for (String invalid : ImmutableList.of(operation.replace("\"expectedRevision\":0,", ""), operation.replace(",\"updatedAt\":2000000000001", ""),
                operation.replace("2000000000001", "1.5"), operation.replace("\"kind\":\"issue\"", "\"kind\":\"issue\",\"extra\":true"),
                edited.replace("Only the cart page", "x".repeat(32 * 1024 + 1)))) {
            assertThatThrownBy(() -> test.ledger.decode(invalid.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 300_001, (CompanionRequestContract.Operation) decoded))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void workItemChangesDecodeAsThePhoneWritesThem()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        String link = """
                {"expectedRevision":3,"key":"other/templates#18","kind":"linkWorkItem","link":"PULL_REQUEST","linked":true,"workItemID":"work","workspaceID":"workspace"}
                """;
        assertThat(test.ledger.decode(link.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                .isEqualTo(new CompanionRequestContract.LinkWorkItem("workspace", "work", 3, "PULL_REQUEST", "other/templates#18", true));
        String off = """
                {"comment":false,"expectedRevision":4,"kind":"setWorkItemCloseRule","workItemID":"work","workspaceID":"workspace"}
                """;
        assertThat(test.ledger.decode(off.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                .isEqualTo(new CompanionRequestContract.SetWorkItemCloseRule("workspace", "work", 4, Optional.empty(), Optional.empty(), false));
        String close = """
                {"close":true,"kind":"answerWorkItemClose","workItemID":"work","workspaceID":"workspace"}
                """;
        assertThat(test.ledger.decode(close.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                .isEqualTo(new CompanionRequestContract.AnswerWorkItemClose("workspace", "work", true));
        String draft = """
                {"conversationID":"6b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7","destination":"JIRA","kind":"draftWork","text":"Spanish copy"}
                """;
        assertThat(test.ledger.decode(draft.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                .isEqualTo(new CompanionRequestContract.DraftWork("6b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7", "JIRA", "Spanish copy"));
        String local = """
                {"conversationID":"6b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7","kind":"createWork","workspaceID":"workspace"}
                """;
        assertThat(test.ledger.decode(local.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                .isEqualTo(new CompanionRequestContract.CreateWork("6b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7", "workspace", Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.empty()));
        for (String invalid : ImmutableList.of(draft.replace("JIRA", "EPIC"), local.replace("\"kind\"", "\"project\":\"SHOP\",\"kind\""),
                link.replace("PULL_REQUEST", "ISSUE"), link.replace("\"linked\":true,", ""), off.replace("\"comment\":false,", ""),
                off.replace("\"comment\"", "\"mode\":\"OFF\",\"comment\""))) {
            assertThatThrownBy(() -> test.ledger.decode(invalid.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void hostingChangesDecodeAsThePhoneWritesThem()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        String head = "a".repeat(40);
        String merge = """
                {"change":{"kind":"merge"},"kind":"changePullRequest","target":{"expectedHead":"%s","hostingAccountID":"1","number":41,"workspaceID":"workspace"}}
                """.formatted(head);
        CompanionRequestContract.PullRequestTarget target = new CompanionRequestContract.PullRequestTarget("workspace", "1", 41, head);
        assertThat(test.ledger.decode(merge.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                .isEqualTo(new CompanionRequestContract.ChangePullRequest(target, new CompanionRequestContract.MergeChange()));
        String react = merge.replace("{\"kind\":\"merge\"}", "{\"add\":true,\"content\":\"HEART\",\"kind\":\"react\",\"subject\":\"IC_kwDOA2\"}");
        assertThat(test.ledger.decode(react.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                .isEqualTo(new CompanionRequestContract.ChangePullRequest(target, new CompanionRequestContract.ReactChange("IC_kwDOA2", "HEART", true)));
        String reopen = """
                {"change":{"kind":"state"},"kind":"changeIssue","number":160,"workspaceID":"workspace"}
                """;
        assertThat(test.ledger.decode(reopen.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                .isEqualTo(new CompanionRequestContract.ChangeIssue("workspace", 160, new CompanionRequestContract.IssueState(Optional.empty())));
        for (String invalid : ImmutableList.of(merge.replace("merge", "squash"), react.replace("HEART", "PARTY"), reopen.replace("{\"kind\":\"state\"}",
                "{\"close\":\"duplicate\",\"kind\":\"state\"}"), reopen.replace("160", "0"))) {
            assertThatThrownBy(() -> test.ledger.decode(invalid.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Operation.class))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void acceptsSwiftSignatureAndReturnsTheSameDurableAdmissionForRepeatedDelivery()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        SignedRequest golden = CompanionRequestsFixture.golden();
        CompanionRequestContract.Receipt receipt = test.service.accept(golden);
        assertThat(receipt.status()).isEqualTo("accepted");
        assertThat(receipt.wireHash()).isEqualTo(CompanionRequestLedger.hash(Base64.getDecoder().decode(golden.payload())));
        assertThat(test.service.accept(golden)).isEqualTo(receipt);
        assertThat(test.rows).hasSize(1);
        verify(test.store, times(1)).insert(any());
        verifyNoInteractions(test.commands);
    }

    @Test
    void rejectsTamperingWrongScopeExpiryAndChangedInputUnderAnExistingIdentifier()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        SignedRequest golden = CompanionRequestsFixture.golden();
        String payload = new String(Base64.getDecoder().decode(golden.payload()), StandardCharsets.UTF_8).replace("AAAAAAAA", "BBBBBBBB");
        assertThatThrownBy(() -> test.service.accept(new SignedRequest(Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8)), golden.signature())))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> test.service.accept(CompanionRequestsFixture.signed(request("b".repeat(64), NOW, NOW + 1000, "first"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> test.service.accept(CompanionRequestsFixture.signed(request(ACCOUNT, NOW - 2000, NOW - 1000, "first"))))
                .isInstanceOf(IllegalArgumentException.class);
        test.service.accept(CompanionRequestsFixture.signed(request(ACCOUNT, NOW, NOW + 1000, "first")));
        assertThatThrownBy(() -> test.service.accept(CompanionRequestsFixture.signed(request(ACCOUNT, NOW, NOW + 1000, "changed"))))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(test.commands);
    }

    @Test
    void neverDispatchesWithoutDurableAdmissionAndDoesNotRepeatUnknownExecution()
            throws Exception
    {
        CompanionRequestsFixture failed = new CompanionRequestsFixture();
        doThrow(new IllegalStateException("database unavailable")).when(failed.store).insert(any());
        assertThatThrownBy(() -> failed.service.accept(CompanionRequestsFixture.golden())).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(failed.commands);
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        test.service.accept(CompanionRequestsFixture.golden());
        when(test.commands.execute(any(), any())).thenThrow(new IllegalStateException("private arbitrary provider error"));
        test.service.recover();
        test.service.dispatch();
        assertThat(test.service.accept(CompanionRequestsFixture.golden()).status()).isEqualTo("uncertain");
        assertThat(test.service.receipts().receipts().getFirst().message()).doesNotContain("private arbitrary");
        test.service.dispatch();
        verify(test.commands, times(1)).execute(any(), any());
    }

    @Test
    void knownPreflightRefusalClearsReplyProtectionWithoutClaimingAnOutcome()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        test.service.accept(CompanionRequestsFixture.golden());
        when(test.commands.execute(any(), any())).thenThrow(new CompanionCommandExecutor.Refused("Enable Assistant on the Mac before sending a message"));
        test.service.recover();
        test.service.dispatch();
        CompanionRequestContract.Receipt receipt = test.service.receipts().receipts().getFirst();
        assertThat(receipt.status()).isEqualTo("rejected");
        assertThat(receipt.protectedOutcome()).isFalse();
        assertThat(receipt.result()).isEmpty();
    }

    @Test
    void returnsDispatchedTargetAndKeepsThreeDayReceiptWithinCloudLease()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        test.service.accept(CompanionRequestsFixture.golden());
        when(test.commands.execute(any(), any())).thenReturn(new CompanionCommandExecutor.Outcome("Message accepted by Assistant",
                new CompanionRequest.Result("assistantMessage", "message", Optional.empty()), false));
        test.service.recover();
        test.service.dispatch();
        assertThat(test.service.receipts().receipts().getFirst().protectedOutcome()).isTrue();
        new CompanionAssistantGuard(test.ledger, test.pairing, test.clock).finished("companion:" + ID);
        CompanionRequestContract.Receipt receipt = test.service.receipts().receipts().getFirst();
        assertThat(receipt.protectedOutcome()).isFalse();
        assertThat(receipt.status()).isEqualTo("completed");
        assertThat(receipt.result().orElseThrow().id()).isEqualTo("message");
        assertThat(receipt.expiresAt()).isEqualTo(NOW + CompanionRequestContract.CLOUD_RECEIPT_LIFETIME);

        // A sign-in hand-over is useful only to the phone still holding its one-time key, so iCloud keeps it an hour.
        CompanionRequest settled = test.rows.get(ID);
        CompanionRequest handOver = settled.outcome(CompanionRequest.State.COMPLETED, "Signed in",
                Optional.of(new CompanionRequest.Result("signIns", "github.com", Optional.empty(), Optional.of("c2VhbGVk"))), settled.updatedAt());
        assertThat(test.service.receipt(handOver).expiresAt()).isEqualTo(Math.max(settled.updatedAt() + CompanionRequestContract.SIGN_IN_RECEIPT_LIFETIME,
                settled.requestExpiresAt() + 1));
        // Even an outcome that stays unknown leaves once it has been untouched for the hard lifetime; the sweep removes it.
        test.service.sweep();
        verify(test.store, atLeastOnce()).deleteChangedBefore(test.clock.millis() - CompanionRequestContract.HARD_LIFETIME);
    }

    @Test
    void uncertainOutcomesNeverBlockNewRequestsAndABusyMacAnswersWithARejection()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        for (int index = 0; index < 128; index++) {
            test.service.accept(CompanionRequestsFixture.signed(startTask(index)));
        }
        CompanionRequestContract.Receipt busy = test.service.accept(CompanionRequestsFixture.signed(startTask(128)));
        assertThat(busy.status()).isEqualTo("rejected");
        assertThat(busy.protectedOutcome()).isFalse();
        assertThat(test.service.accept(CompanionRequestsFixture.signed(startTask(128)))).isEqualTo(busy);
        for (String id : test.rows.keySet().stream().filter(id -> test.rows.get(id).state() == CompanionRequest.State.ACCEPTED).toList()) {
            test.ledger.settle(id, CompanionRequest.State.UNCERTAIN, "unknown", Optional.empty());
        }
        assertThat(test.service.accept(CompanionRequestsFixture.signed(startTask(129))).status()).isEqualTo("accepted");
        verifyNoInteractions(test.commands);
    }

    @Test
    void staleDispatchListNeverRunsASettledRequestAgain()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        test.service.accept(CompanionRequestsFixture.golden());
        CompanionRequest accepted = test.rows.get(ID);
        when(test.commands.execute(any(), any())).thenReturn(new CompanionCommandExecutor.Outcome("Task accepted by the Mac",
                new CompanionRequest.Result("task", "task", Optional.of("workspace")), false));
        test.service.recover();
        test.service.dispatch();
        when(test.store.pending(anyInt())).thenReturn(ImmutableList.of(accepted));
        test.service.dispatch();
        verify(test.commands, times(1)).execute(any(), any());
        assertThat(test.rows.get(ID).state()).isEqualTo(CompanionRequest.State.COMPLETED);
    }

    @Test
    void recoversReservedExecutionAsUncertainWithoutCallingTheProvider()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        test.service.accept(CompanionRequestsFixture.golden());
        test.ledger.settle(ID, CompanionRequest.State.EXECUTING, "dispatching", Optional.empty());
        // A request the Mac started tells the phone so, apart from one it only took.
        assertThat(test.service.receipt(test.rows.get(ID)).status()).isEqualTo("working");
        test.service.recover();
        test.service.dispatch();
        assertThat(test.rows.get(ID).state()).isEqualTo(CompanionRequest.State.UNCERTAIN);
        verifyNoInteractions(test.commands);
    }

    @Test
    void acknowledgesOnlyPublishedRevisionAndFeedsEveryUnpublishedReceiptInBoundedBatches()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        for (int index = 0; index < 40; index++) {
            String id = String.format("aaaaaaaa-0000-0000-0000-%012d", index);
            Request request = new Request(1, id, PHONE, MAC, ACCOUNT, NOW, NOW + 1000, new CompanionRequestContract.StartTask("workspace", "Start fixture"));
            test.service.accept(CompanionRequestsFixture.signed(request));
        }
        CompanionRequestContract.Receipts first = test.service.receipts();
        assertThat(first.receipts()).hasSize(32);
        assertThat(first.truncated()).isTrue();
        CompanionRequestContract.Receipt stale = first.receipts().getFirst();
        test.ledger.settle(stale.requestId(), CompanionRequest.State.COMPLETED, "Dispatched", Optional.empty());
        assertThat(test.service.acknowledge(new CompanionRequestContract.Acknowledgements(first.receipts().stream()
                .map(value -> new CompanionRequestContract.Acknowledgement(value.requestId(), value.revision(), value.expiresAt(), value.wireHash())).toList())).acknowledged())
                .isEqualTo(31);
        CompanionRequestContract.Receipts rest = test.service.receipts();
        assertThat(rest.receipts()).hasSize(9);
        assertThat(rest.receipts()).extracting(CompanionRequestContract.Receipt::requestId).contains(stale.requestId());
        CompanionRequestContract.Receipt changed = rest.receipts().stream().filter(value -> value.requestId().equals(stale.requestId())).findFirst().orElseThrow();
        assertThatThrownBy(() -> test.service.acknowledge(new CompanionRequestContract.Acknowledgements(ImmutableList.of(
                new CompanionRequestContract.Acknowledgement(changed.requestId(), changed.revision(), changed.expiresAt(), "f".repeat(64))))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnknownDuplicateAndNonIntegralAuthenticatedFields()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        for (String value : new String[] {"{\"version\":1,\"grantID\":\"" + CompanionRequestsFixture.INVITE + "\",\"request\":\"e30=\",\"extra\":true}",
                "{\"version\":1,\"version\":1,\"grantID\":\"" + CompanionRequestsFixture.INVITE + "\",\"request\":\"e30=\"}",
                "{\"version\":1.5,\"grantID\":\"" + CompanionRequestsFixture.INVITE + "\",\"request\":\"e30=\"}"}) {
            assertThatThrownBy(() -> test.ledger.decode(value.getBytes(StandardCharsets.UTF_8), CompanionRequestContract.Authorization.class))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void followUpsRequireAnExactIntegralVersionAndFiveMinuteLifetime()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        ContinueTask operation = new ContinueTask("workspace", MAC, 7, "Follow up");
        Request request = new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 300_000, operation);
        SignedRequest signed = CompanionRequestsFixture.signed(request);
        assertThat(test.service.accept(signed).status()).isEqualTo("accepted");
        assertThat(test.service.accept(signed).status()).isEqualTo("accepted");
        assertThat(test.rows).hasSize(1);
        assertThatThrownBy(() -> new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 300_001, operation)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ContinueTask("workspace", MAC, -1, "Follow up")).isInstanceOf(IllegalArgumentException.class);
        byte[] fractional = CompanionRequestsFixture.MAPPER.writeValueAsString(request).replace("\"expectedTaskVersion\":7", "\"expectedTaskVersion\":7.5")
                .getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> test.ledger.decode(fractional, Request.class)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(test.commands);
    }

    @Test
    void homeAnswersToOneCardRunInOrder()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        List<Runnable> started = new ArrayList<>();
        doAnswer(call -> started.add(call.getArgument(0))).when(test.executor).execute(any());
        when(test.commands.execute(any(), any())).thenReturn(new CompanionCommandExecutor.Outcome("Kept for tomorrow",
                new CompanionRequest.Result("homeAction", "pick:pr:owner/repo#41", Optional.empty()), false));
        test.service.recover();
        // Admission starts an answer at once, with no wait for the sweep.
        test.service.accept(CompanionRequestsFixture.signed(home(1, "pick:pr:owner/repo#41", "tomorrow")));
        assertThat(started).hasSize(1);

        // While the answer runs, the next answer to its card waits; an answer to another card does not.
        test.service.accept(CompanionRequestsFixture.signed(home(2, "pick:pr:owner/repo#41", "less")));
        test.service.accept(CompanionRequestsFixture.signed(home(3, "pick:pr:owner/repo#42", "tomorrow")));
        assertThat(started).hasSize(2);
        assertThat(test.rows.get(id(2)).state()).isEqualTo(CompanionRequest.State.ACCEPTED);

        // The first answer settling starts the next one to its card.
        started.get(0).run();
        assertThat(test.rows.get(id(1)).state()).isEqualTo(CompanionRequest.State.COMPLETED);
        assertThat(started).hasSize(3);
        started.get(2).run();
        assertThat(test.rows.get(id(2)).state()).isEqualTo(CompanionRequest.State.COMPLETED);
        verify(test.commands, times(2)).execute(any(), any());
    }

    private static Request home(int index, String card, String option)
    {
        return new Request(1, id(index), PHONE, MAC, ACCOUNT, NOW + index, NOW + 60_000,
                new CompanionRequestContract.HomeAction(card, option, Optional.empty(), ImmutableList.of()));
    }

    private static String id(int index)
    {
        return String.format("bbbbbbbb-0000-0000-0000-%012d", index);
    }

    private static Request startTask(int index)
    {
        return new Request(1, String.format("aaaaaaaa-0000-0000-0000-%012d", index), PHONE, MAC, ACCOUNT, NOW, NOW + 1000,
                new CompanionRequestContract.StartTask("workspace", "Start fixture"));
    }

    private static Request request(String account, long created, long expires, String prompt)
    {
        return new Request(1, ID, PHONE, MAC, account, created, expires, new CompanionRequestContract.StartTask("workspace", prompt));
    }
}

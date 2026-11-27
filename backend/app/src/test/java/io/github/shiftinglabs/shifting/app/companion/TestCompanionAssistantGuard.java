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
import io.github.shiftinglabs.shifting.app.assistant.AssistantActionGuard;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AssistantContext;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AssistantMessage;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.HomeAction;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.PullRequestTarget;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Request;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Operation;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.MESSAGE_PREFIX;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ACCOUNT;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ID;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.MAC;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.NOW;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.PHONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

class TestCompanionAssistantGuard
{
    private static final String HEAD = "a".repeat(40);

    @Test
    void bindsImmediateWriteToOriginalPhoneHeadAndAccount()
            throws Exception
    {
        CompanionRequestsFixture test = fixture();
        CompanionAssistantGuard guard = new CompanionAssistantGuard(test.ledger, test.pairing, test.clock);
        guard.before(MESSAGE_PREFIX + ID, "action", Operation.MERGE, "pr:example/project#4");
        guard.pullRequest(MESSAGE_PREFIX + ID, Operation.MERGE, "workspace", 7, 4, HEAD);
        assertThatThrownBy(() -> guard.pullRequest(MESSAGE_PREFIX + ID, Operation.MERGE, "workspace", 8, 4, HEAD)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> guard.pullRequest(MESSAGE_PREFIX + ID, Operation.MERGE, "workspace", 7, 4, "b".repeat(40))).isInstanceOf(IllegalStateException.class);
        guard.after(MESSAGE_PREFIX + ID, "action", true);
        assertThatThrownBy(() -> guard.before(MESSAGE_PREFIX + ID, "action", Operation.MERGE, "pr:example/project#4")).isInstanceOf(IllegalStateException.class);
        assertThat(test.rows.get(ID).protectedOutcome()).isTrue();
        guard.finished(MESSAGE_PREFIX + ID);
        assertThat(test.rows.get(ID).actions().values()).containsOnly("completed");
    }

    @Test
    void failsClosedForMissingRevokedExpiredAndUnsupportedPhoneAuthority()
            throws Exception
    {
        CompanionRequestsFixture test = fixture();
        CompanionAssistantGuard guard = new CompanionAssistantGuard(test.ledger, test.pairing, test.clock);
        assertThatThrownBy(() -> guard.before(MESSAGE_PREFIX + "aaaaaaaa-0000-0000-0000-000000000099", "action", Operation.START_TASK, "ws:workspace"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> guard.before(MESSAGE_PREFIX + ID, "action", Operation.POST_FINDINGS, "review:review")).isInstanceOf(IllegalStateException.class);
        CompanionAssistantGuard late = new CompanionAssistantGuard(test.ledger, test.pairing, Clock.offset(test.clock, Duration.ofMinutes(6)));
        assertThatThrownBy(() -> late.before(MESSAGE_PREFIX + ID, "action", Operation.CLOSE_PULL_REQUEST, "pr:example/project#4")).isInstanceOf(IllegalStateException.class);
        doThrow(new IllegalStateException("revoked")).when(test.pairing).authorized(anyString(), any());
        assertThatThrownBy(() -> guard.before(MESSAGE_PREFIX + ID, "action", Operation.START_TASK, "ws:workspace")).isInstanceOf(IllegalStateException.class);
        guard.before("desktop-key", "action", Operation.MERGE, "pr:example/project#4");
    }

    @Test
    void finalAuthorityRefusalReleasesOnlyItsReservationWithoutInventingSuccess()
            throws Exception
    {
        CompanionRequestsFixture test = fixture();
        CompanionAssistantGuard guard = new CompanionAssistantGuard(test.ledger, test.pairing, test.clock);
        guard.before(MESSAGE_PREFIX + ID, "action", Operation.MERGE, "pr:example/project#4");
        assertThatThrownBy(() -> guard.pullRequest(MESSAGE_PREFIX + ID, Operation.MERGE, "workspace", 7, 4, "b".repeat(40)))
                .isInstanceOf(AssistantActionGuard.Refused.class);
        guard.refused(MESSAGE_PREFIX + ID, "action");
        guard.finished(MESSAGE_PREFIX + ID);
        test.ledger.settle(ID, CompanionRequest.State.COMPLETED, "Message accepted", Optional.empty());
        assertThat(test.rows.get(ID).protectedOutcome()).isFalse();
        assertThat(test.rows.get(ID).actions()).containsEntry(CompanionRequestLedger.actionHash("action"), "refused");
    }

    @Test
    void cardAskAuthorizesAssistantActionsButNoPhoneWrite()
            throws Exception
    {
        CompanionRequestsFixture test = fixture(new HomeAction("pick:pr:owner/repo#41", CompanionHomeReader.ASK, Optional.of("Fix it"), ImmutableList.of()));
        CompanionAssistantGuard guard = new CompanionAssistantGuard(test.ledger, test.pairing, test.clock);
        guard.before(MESSAGE_PREFIX + ID, "start", Operation.START_TASK, "pr:owner/repo#41");
        guard.before(MESSAGE_PREFIX + ID, "merge", Operation.MERGE, "pr:owner/repo#41");
        // A card carries no head the phone saw, so the phone's own writes stay with its pull request page.
        assertThatThrownBy(() -> guard.pullRequest(MESSAGE_PREFIX + ID, Operation.MERGE, "workspace", 7, 41, HEAD)).isInstanceOf(AssistantActionGuard.Refused.class);

        CompanionRequestsFixture tomorrow = fixture(new HomeAction("pick:pr:owner/repo#41", "tomorrow", Optional.empty(), ImmutableList.of()));
        CompanionAssistantGuard other = new CompanionAssistantGuard(tomorrow.ledger, tomorrow.pairing, tomorrow.clock);
        assertThatThrownBy(() -> other.before(MESSAGE_PREFIX + ID, "start", Operation.START_TASK, "pr:owner/repo#41"))
                .isInstanceOf(IllegalStateException.class).hasMessage("This request does not authorize an Assistant action");
    }

    @Test
    void mobileRetryRequiresANewIntentEvenWhenOriginWasRemoved()
            throws Exception
    {
        CompanionRequestsFixture test = fixture();
        CompanionAssistantGuard guard = new CompanionAssistantGuard(test.ledger, test.pairing, test.clock);
        assertThatThrownBy(() -> guard.retry(MESSAGE_PREFIX + ID)).isInstanceOf(IllegalStateException.class);
        test.rows.clear();
        assertThatThrownBy(() -> guard.retry(MESSAGE_PREFIX + ID)).isInstanceOf(IllegalStateException.class);
        guard.retry("desktop-key");
    }

    private static CompanionRequestsFixture fixture()
            throws Exception
    {
        return fixture(new AssistantMessage("sample-conversation", "merge #4", new AssistantContext(ImmutableList.of("pr:example/project#4"), Optional.empty(),
                ImmutableList.of(new PullRequestTarget("workspace", "7", 4, HEAD)))));
    }

    private static CompanionRequestsFixture fixture(CompanionRequestContract.Operation operation)
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        test.service.accept(CompanionRequestsFixture.signed(new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 86_400_000, operation)));
        return test;
    }
}

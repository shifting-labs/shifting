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

import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.assistant.AssistantActionGuard;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AssistantMessage;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.HomeAction;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Request;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Operation;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkState;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.SHORT_LIFETIME;
import static java.util.Objects.requireNonNull;

/** Original mobile authority survives queues, restart and display retention; a provider cannot manufacture a newer preview. */
@Component
public class CompanionAssistantGuard
        implements AssistantActionGuard
{
    private static final Set<Operation> PHONE_WRITES = ImmutableSet.of(Operation.MERGE, Operation.APPROVE, Operation.CLOSE_PULL_REQUEST);
    private static final Set<Operation> OTHER_HOST_WRITES = ImmutableSet.of(Operation.REOPEN_PULL_REQUEST, Operation.MARK_READY, Operation.MARK_DRAFT,
            Operation.RERUN_CHECKS, Operation.REQUEST_REVIEW, Operation.SET_LABELS, Operation.COMMENT, Operation.EDIT_PULL_REQUEST,
            Operation.UPDATE_BRANCH, Operation.RENAME_BRANCH, Operation.POST_FINDINGS);
    private final CompanionRequestLedger ledger;
    private final CompanionPairingService pairing;
    private final Clock clock;

    public CompanionAssistantGuard(CompanionRequestLedger ledger, CompanionPairingService pairing, Clock clock)
    {
        this.ledger = requireNonNull(ledger, "ledger is null");
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Override
    public void before(String messageKey, String actionKey, Operation operation, String target)
    {
        Optional<CompanionRequest> origin = ledger.origin(messageKey);
        if (origin.isEmpty()) {
            return;
        }
        CompanionRequest source = origin.orElseThrow();
        Request request = current(source);
        // A question asked inside a Home card goes to the Assistant as the user's message, as one sent from its chat does.
        checkState(request.operation() instanceof AssistantMessage || request.operation() instanceof HomeAction home && home.option().equals(CompanionHomeReader.ASK),
                "This request does not authorize an Assistant action");
        checkState(!OTHER_HOST_WRITES.contains(operation), "Open this action on the Mac; this phone action is not available yet");
        if (PHONE_WRITES.contains(operation) || operation == Operation.ANSWER_APPROVAL || operation == Operation.ANSWER_QUESTION) {
            requirePhone(clock.millis() < Math.min(request.expiresAt(), request.createdAt() + SHORT_LIFETIME), "The phone action expired; send a new message");
        }
        ledger.change(source.id(), old -> {
            String key = CompanionRequestLedger.actionHash(actionKey);
            checkState(!old.actions().containsKey(key), "This action already has an outcome or needs checking; it will not be repeated");
            checkState(old.actions().size() < 64, "This phone message already has too many actions");
            Map<String, String> actions = new LinkedHashMap<>(old.actions());
            actions.put(key, "executing");
            return old.actions(actions, clock.millis());
        });
    }

    @Override
    public void after(String messageKey, String actionKey, boolean completed)
    {
        ledger.origin(messageKey).ifPresent(source -> ledger.change(source.id(), old -> {
            Map<String, String> actions = new LinkedHashMap<>(old.actions());
            actions.put(CompanionRequestLedger.actionHash(actionKey), completed ? "completed" : "uncertain");
            return old.actions(actions, clock.millis());
        }));
    }

    @Override
    public void refused(String messageKey, String actionKey)
    {
        ledger.origin(messageKey).ifPresent(source -> ledger.change(source.id(), old -> {
            Map<String, String> actions = new LinkedHashMap<>(old.actions());
            actions.put(CompanionRequestLedger.actionHash(actionKey), "refused");
            return old.actions(actions, clock.millis());
        }));
    }

    @Override
    public void retry(String messageKey)
    {
        checkState(!messageKey.startsWith(CompanionRequestContract.MESSAGE_PREFIX),
                "Send a new message from your phone; a previous phone request cannot be retried");
    }

    @Override
    public void finished(String messageKey)
    {
        ledger.origin(messageKey).ifPresent(source -> ledger.change(source.id(), old -> {
            Map<String, String> actions = new LinkedHashMap<>(old.actions());
            actions.put("assistant-reply", "completed");
            return old.actions(actions, clock.millis());
        }));
    }

    @Override
    public void pullRequest(String messageKey, Operation operation, String workspaceId, long accountId, int number, String head)
    {
        ledger.origin(messageKey).ifPresent(source -> {
            Request request = current(source);
            requirePhone(PHONE_WRITES.contains(operation) && request.operation() instanceof AssistantMessage, "This action has no phone authorization");
            requirePhone(clock.millis() < Math.min(request.expiresAt(), request.createdAt() + SHORT_LIFETIME), "The phone action expired; send a new message");
            AssistantMessage message = (AssistantMessage) request.operation();
            requirePhone(message.context().observedPullRequests().stream().anyMatch(target -> target.workspaceId().equals(workspaceId)
                    && target.hostingAccountId().equals(Long.toString(accountId)) && target.number() == number && target.expectedHead().equalsIgnoreCase(head)),
                    "Open the current pull request on your phone before asking for this action");
        });
    }

    private Request current(CompanionRequest source)
    {
        try {
            pairing.authorized(source.grantId(), grant -> {
                requirePhone(grant.phoneId().equals(source.phoneId()) && grant.accountScope().equals(source.accountScope()), "The phone pairing changed");
                return grant;
            });
        }
        catch (ResponseStatusException revoked) {
            throw new Refused("This phone is no longer paired");
        }
        return ledger.request(source);
    }

    private static void requirePhone(boolean allowed, String reason)
    {
        if (!allowed) {
            throw new Refused(reason);
        }
    }
}

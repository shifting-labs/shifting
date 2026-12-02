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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * App-owned card facts with an optional read-only interpretation. Interpretation never changes the card's state or authority.
 *
 * @param offer a step the result handed back to the user that Shifting can do for them, which only the user's click sends to the task
 * @param options messages the Assistant suggests the user send the task next, its recommendation first; only the user's click sends one
 */
public record AssistantReport(State state, String noticeId, AgendaTarget target, Optional<String> sourceTurnId, Optional<String> assessment,
        List<String> evidence, List<AssistantRuleAction> ruleActions, Optional<String> outcome, Delivery delivery, String deliveryReason, Optional<Offer> offer,
        List<String> options, List<String> checked, List<String> notChecked)
{
    public static final int MAXIMUM_OPTIONS = 3;
    /** The most lines each of checked and notChecked holds. */
    public static final int MAXIMUM_CHECKS = 4;

    /** {@code ANNOUNCE} tells the user once, for work that was delivered; {@code INTERRUPT} waits on them until they act. */
    public enum Delivery { PASSIVE, ANNOUNCE, INTERRUPT }

    /** Pushing the task's branch, or closing its pull request, through the task's own Shifting tools. */
    public enum Offer { PUSH, CLOSE }

    public enum State
    {
        APPROVAL_REQUIRED, ANSWER_REQUIRED, PROPOSAL, RESULT_READY, COMPLETED, ATTENTION, PROGRESS
    }

    public AssistantReport
    {
        requireNonNull(state, "state is null");
        checkText(noticeId, "noticeId");
        requireNonNull(target, "target is null");
        checkOptionalText(sourceTurnId, "sourceTurnId");
        checkOptionalText(assessment, "assessment", 4000);
        checkOptionalText(outcome, "outcome");
        requireNonNull(delivery, "delivery is null");
        checkText(deliveryReason, "deliveryReason", 500);
        requireNonNull(offer, "offer is null");
        evidence = ImmutableList.copyOf(evidence);
        ruleActions = ImmutableList.copyOf(ruleActions);
        options = ImmutableList.copyOf(options);
        checkArgument(options.size() <= MAXIMUM_OPTIONS, "options has more than %s entries", MAXIMUM_OPTIONS);
        checked = ImmutableList.copyOf(checked);
        notChecked = ImmutableList.copyOf(notChecked);
        checkArgument(checked.size() <= MAXIMUM_CHECKS && notChecked.size() <= MAXIMUM_CHECKS, "checked and notChecked hold at most %s lines each", MAXIMUM_CHECKS);
    }

    public AssistantReport(State state, String noticeId, AgendaTarget target, Optional<String> sourceTurnId, Optional<String> assessment,
            List<String> evidence, List<AssistantRuleAction> ruleActions, Optional<String> outcome)
    {
        this(state, noticeId, target, sourceTurnId, assessment, evidence, ruleActions, outcome, deliveryFor(state), reasonFor(state), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), ImmutableList.of());
    }

    public AssistantReport assessed(String text)
    {
        return new AssistantReport(state, noticeId, target, sourceTurnId, Optional.of(text), evidence, ruleActions, outcome, delivery, deliveryReason, offer, options, checked,
                notChecked);
    }

    public AssistantReport delivered(Delivery value, String reason)
    {
        return new AssistantReport(state, noticeId, target, sourceTurnId, assessment, evidence, ruleActions, outcome, value, reason, offer, options, checked, notChecked);
    }

    public AssistantReport offering(Offer value)
    {
        return new AssistantReport(state, noticeId, target, sourceTurnId, assessment, evidence, ruleActions, outcome, delivery, deliveryReason, Optional.of(value), options,
                checked, notChecked);
    }

    public AssistantReport suggesting(List<String> value)
    {
        return new AssistantReport(state, noticeId, target, sourceTurnId, assessment, evidence, ruleActions, outcome, delivery, deliveryReason, offer, value, checked, notChecked);
    }

    /** What the result's own evidence shows was checked, and what it leaves unchecked, as the Assistant read them. */
    public AssistantReport checking(List<String> done, List<String> notDone)
    {
        return new AssistantReport(state, noticeId, target, sourceTurnId, assessment, evidence, ruleActions, outcome, delivery, deliveryReason, offer, options, done, notDone);
    }

    public static Delivery deliveryFor(State state)
    {
        return switch (state) {
            case APPROVAL_REQUIRED, ANSWER_REQUIRED, ATTENTION -> Delivery.INTERRUPT;
            case PROPOSAL, RESULT_READY, COMPLETED, PROGRESS -> Delivery.PASSIVE;
        };
    }

    public static String reasonFor(State state)
    {
        return switch (state) {
            case APPROVAL_REQUIRED -> "Your permission is needed to continue.";
            case ANSWER_REQUIRED -> "Your answer is needed to continue.";
            case ATTENTION -> "Work needs attention before it can continue safely.";
            case PROPOSAL -> "An optional next step is available.";
            case RESULT_READY, COMPLETED -> "The result is available; no decision is required.";
            case PROGRESS -> "Work is continuing within the existing request.";
        };
    }
}

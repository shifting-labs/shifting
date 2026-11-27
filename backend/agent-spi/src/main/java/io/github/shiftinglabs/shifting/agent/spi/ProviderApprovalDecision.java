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
package io.github.shiftinglabs.shifting.agent.spi;

import com.google.common.collect.ImmutableMap;

import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static java.util.Objects.requireNonNull;

public record ProviderApprovalDecision(
        Decision decision,
        /** What the user answered a question tool with, keyed by question; empty for every other approval. */
        Map<String, String> answers,
        boolean timedOut,
        /** Why Shifting refused without asking anyone, told to the agent; empty for a user's decision. */
        Optional<String> reason)
{
    public ProviderApprovalDecision
    {
        requireNonNull(decision, "decision is null");
        answers = ImmutableMap.copyOf(answers);
        checkArgument(decision != Decision.DENY || answers.isEmpty(), "a denied decision cannot answer a question");
        checkArgument(!timedOut || decision == Decision.DENY, "an expired decision cannot grant permission");
        checkOptionalText(reason, "reason");
        checkArgument(reason.isEmpty() || decision == Decision.DENY && !timedOut, "only a refusal gives a reason");
    }

    public ProviderApprovalDecision(Decision decision, boolean timedOut)
    {
        this(decision, ImmutableMap.of(), timedOut, Optional.empty());
    }

    public static ProviderApprovalDecision allow()
    {
        return allow(ImmutableMap.of());
    }

    public static ProviderApprovalDecision allow(Map<String, String> answers)
    {
        return new ProviderApprovalDecision(Decision.ALLOW, answers, false, Optional.empty());
    }

    public static ProviderApprovalDecision deny()
    {
        return new ProviderApprovalDecision(Decision.DENY, false);
    }

    /** A refusal Shifting decides by its own rules, before any card, with the reason the agent is told. */
    public static ProviderApprovalDecision deny(String reason)
    {
        return new ProviderApprovalDecision(Decision.DENY, ImmutableMap.of(), false, Optional.of(reason));
    }

    public static ProviderApprovalDecision expired()
    {
        return new ProviderApprovalDecision(Decision.DENY, true);
    }

    public enum Decision
    {
        ALLOW,
        DENY
    }
}

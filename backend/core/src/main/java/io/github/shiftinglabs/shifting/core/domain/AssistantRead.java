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

import java.time.Instant;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * The model's read of a finished turn as it answered, before its answer becomes how the result is delivered. A failed read and an
 * answer that leaves nothing to the user both deliver quietly, so only this record tells them apart.
 *
 * @param at when the read ended
 * @param model the model the task's settings name for the read, when they name one
 * @param instructions the SHA-256 of the instructions the read ran with, so a study can tell which version of them made each call
 * @param attention whether the user is needed, for an answered read
 * @param handBack the step the result leaves for the user to do by hand, for an answered read
 */
public record AssistantRead(Instant at, Outcome outcome, Optional<String> model, String instructions, Optional<Attention> attention, Optional<HandBack> handBack)
{
    /** {@code UNREADABLE}: the model answered, but not with the JSON it was asked for. {@code FAILED}: it gave no answer. */
    public enum Outcome { ANSWERED, UNREADABLE, FAILED }

    public enum Attention { NONE, DECISION, RISK, REQUESTED_NOTIFICATION }

    public enum HandBack { NONE, PUSH, CLOSE, OTHER }

    public AssistantRead
    {
        requireNonNull(at, "at is null");
        requireNonNull(outcome, "outcome is null");
        checkOptionalText(model, "model");
        checkText(instructions, "instructions");
        requireNonNull(attention, "attention is null");
        requireNonNull(handBack, "handBack is null");
        checkArgument(attention.isPresent() == (outcome == Outcome.ANSWERED) && handBack.isPresent() == attention.isPresent(),
                "only an answered read has an attention and a hand-back");
    }

    public static AssistantRead answered(Instant at, Optional<String> model, String instructions, Attention attention, HandBack handBack)
    {
        return new AssistantRead(at, Outcome.ANSWERED, model, instructions, Optional.of(attention), Optional.of(handBack));
    }

    public static AssistantRead unanswered(Instant at, Optional<String> model, String instructions, Outcome outcome)
    {
        return new AssistantRead(at, outcome, model, instructions, Optional.empty(), Optional.empty());
    }
}

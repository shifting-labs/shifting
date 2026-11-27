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

import com.google.common.collect.ImmutableMap;

import java.time.Instant;
import java.util.Map;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * What the Assistant picked for one card a task's agent raised, or one question a turn ended with, read from the user's own requests in
 * that task, and whether it answered itself. The user's own answer to a card, when they gave one, is the card's outcome.
 *
 * @param approvalId the card, or {@code question:} and the asking turn's id for a question a turn ended with
 * @param kind what the card asks for
 * @param answers the option picked for each question, keyed by the question's text, when the pick answers a question card
 * @param because one sentence tying the pick to what the user asked for
 * @param confident whether the read was sure of its pick
 * @param acted whether the Assistant answered the card itself
 * @param wrong whether the user said the Assistant's answer was wrong
 */
public record DelegatedPick(String approvalId, String taskId, Kind kind, Pick pick, Map<String, String> answers, String because, boolean confident,
        boolean acted, boolean wrong, Instant at)
{
    public static final int BECAUSE_CHARACTERS = 300;

    public DelegatedPick
    {
        checkText(approvalId, "approvalId");
        checkText(taskId, "taskId");
        requireNonNull(kind, "kind is null");
        requireNonNull(pick, "pick is null");
        answers = ImmutableMap.copyOf(answers);
        checkText(because, "because", BECAUSE_CHARACTERS);
        requireNonNull(at, "at is null");
        checkArgument(answers.isEmpty() == (pick != Pick.ANSWER), "an answer, and only an answer, picks options");
        checkArgument(!acted || pick != Pick.LEAVE && confident, "the Assistant acts only on a confident allow or answer");
        checkArgument(!wrong || acted, "only an answer the Assistant gave can be wrong");
    }

    public enum Kind
    {
        PUSH,
        PR_DESCRIPTION,
        REVIEW_REPLIES,
        CLOSE,
        REPLACE,
        QUESTION,
        /** A question a turn ended with that only asks whether to go on with the user's own request. */
        GO_ON,
        /** Any other question a turn ended with, such as a choice between ways to build something. */
        CHOICE,
        COMMAND,
        FILE_CHANGE,
        OTHER
    }

    public enum Pick
    {
        ALLOW,
        ANSWER,
        LEAVE
    }
}

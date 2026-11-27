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

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/** The input of a {@link ProviderApprovalRequest#QUESTION_TOOL} card, which its {@code detail} holds. */
public record QuestionToolInput(List<Question> questions)
{
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            // Every reader of a card takes a missing text as empty and missing options as none.
            .defaultSetterInfo(JsonSetter.Value.forValueNulls(Nulls.AS_EMPTY))
            .build();

    public QuestionToolInput
    {
        questions = ImmutableList.copyOf(questions);
    }

    /** The card's questions; none when its detail is not this tool's input, such as one cut short. */
    public static QuestionToolInput parse(String detail)
    {
        try {
            return Optional.ofNullable(MAPPER.readValue(detail, QuestionToolInput.class)).orElseGet(() -> new QuestionToolInput(ImmutableList.of()));
        }
        catch (JsonProcessingException unreadable) {
            return new QuestionToolInput(ImmutableList.of());
        }
    }

    public record Question(String question, String header, boolean multiSelect, List<Option> options)
    {
        public Question
        {
            requireNonNull(question, "question is null");
            requireNonNull(header, "header is null");
            options = ImmutableList.copyOf(options);
        }

        /** The id an answer from the phone names this question by; the same text always has the same id. */
        public String id()
        {
            return UUID.nameUUIDFromBytes(question.getBytes(UTF_8)).toString();
        }
    }

    public record Option(String label, String description)
    {
        public Option
        {
            requireNonNull(label, "label is null");
            requireNonNull(description, "description is null");
        }
    }
}

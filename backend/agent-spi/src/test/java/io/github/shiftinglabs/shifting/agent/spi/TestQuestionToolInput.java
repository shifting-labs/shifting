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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.spi.QuestionToolInput.Option;
import io.github.shiftinglabs.shifting.agent.spi.QuestionToolInput.Question;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class TestQuestionToolInput
{
    @Test
    void readsTheDocumentedInputAndIgnoresOtherFields()
    {
        QuestionToolInput input = QuestionToolInput.parse("""
                {"questions":[{"question":"Which?","header":"Pick","multiSelect":true,"extra":1,
                "options":[{"label":"One","description":"First"},{"label":"Two"}]}]}""");

        assertThat(input.questions()).containsExactly(new Question("Which?", "Pick", true, ImmutableList.of(new Option("One", "First"), new Option("Two", ""))));
    }

    @Test
    void readsMissingTextAsEmptyAndMissingOptionsAsNone()
    {
        assertThat(QuestionToolInput.parse("{\"questions\":[{},{\"question\":null,\"options\":[{}]}]}").questions()).containsExactly(
                new Question("", "", false, ImmutableList.of()),
                new Question("", "", false, ImmutableList.of(new Option("", ""))));
    }

    @Test
    void readsAnyOtherDetailAsNoQuestions()
    {
        for (String detail : ImmutableList.of("", "null", "not json", "[]", "{\"questions\":{}}", "{\"questions\":[null]}", "{\"questions\":[{\"question\":{}}]}",
                "{\"questions\":[{\"question\":\"Cut sho")) {
            assertThat(QuestionToolInput.parse(detail).questions()).as(detail).isEmpty();
        }
    }

    @Test
    void namesEachQuestionByItsText()
    {
        Question question = new Question("Which?", "", false, ImmutableList.of());

        assertThat(question.id()).isEqualTo(UUID.nameUUIDFromBytes("Which?".getBytes(UTF_8)).toString())
                .isEqualTo(new Question("Which?", "Other", true, ImmutableList.of(new Option("One", ""))).id())
                .isNotEqualTo(new Question("Which one?", "", false, ImmutableList.of()).id());
    }
}

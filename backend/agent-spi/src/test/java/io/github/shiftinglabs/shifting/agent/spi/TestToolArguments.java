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
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TestToolArguments
{
    @Test
    void readsAnObject()
    {
        assertThat(ToolArguments.object("{\"kind\":\"PAGE\",\"page\":2}")).hasValueSatisfying(arguments -> {
            assertThat(arguments.path("kind").textValue()).isEqualTo("PAGE");
            assertThat(arguments.path("page").intValue()).isEqualTo(2);
        });
        assertThat(ToolArguments.object("{}")).hasValueSatisfying(arguments -> assertThat(arguments.isEmpty()).isTrue());
    }

    @Test
    void refusesEverythingElse()
    {
        for (String arguments : ImmutableList.of("", "  ", "null", "[]", "[{}]", "\"text\"", "1", "true", "not json", "{\"kind\":")) {
            assertThat(ToolArguments.object(arguments)).as(arguments).isEmpty();
        }
    }
}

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
package io.github.shiftinglabs.shifting.core.context;

import org.junit.jupiter.api.Test;

import static io.github.shiftinglabs.shifting.core.context.ContextLimits.utf8Prefix;
import static org.assertj.core.api.Assertions.assertThat;

class TestContextLimits
{
    @Test
    void prefixKeepsWholeCodePointsWithinTheByteBudget()
    {
        assertThat(utf8Prefix("abc", 3)).isEqualTo("abc");
        assertThat(utf8Prefix("abc", 2)).isEqualTo("ab");
        assertThat(utf8Prefix("a\u00E9", 2)).isEqualTo("a");
        assertThat(utf8Prefix("a\uD83D\uDE00", 4)).isEqualTo("a");
        assertThat(utf8Prefix("a\uD83D\uDE00", 5)).isEqualTo("a\uD83D\uDE00");
    }

    @Test
    void prefixEndsBeforeAnUnpairedSurrogate()
    {
        assertThat(utf8Prefix("ab\uD83Dcd", 10)).isEqualTo("ab");
        assertThat(utf8Prefix("ab\uDE00cd", 10)).isEqualTo("ab");
    }
}

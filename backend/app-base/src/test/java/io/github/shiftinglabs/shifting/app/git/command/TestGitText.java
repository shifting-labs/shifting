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
package io.github.shiftinglabs.shifting.app.git.command;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestGitText
{
    @Test
    void readsCommitsWhateverTheirWordsHold()
    {
        assertThat(GitText.format("%H", "%s")).isEqualTo("--format=%x00%H%x00%s");
        assertThat(GitText.commits("", 2)).isEmpty();
        assertThat(GitText.commits("warning: slow\n\0a1\0One\u001e\u001f\rtwo\n\0b2\0\n", 2))
                .containsExactly(ImmutableList.of("a1", "One\u001e\u001f\rtwo\n"), ImmutableList.of("b2", "\n"));
        assertThatThrownBy(() -> GitText.commits("\0a1\0One\n\0b2", 2)).hasMessageContaining("incomplete");
        assertThatThrownBy(() -> GitText.commits("no list", 2)).hasMessageContaining("incomplete");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-1", "253402300800", "99999999999999999999", "soon"})
    void aTimeNobodyCanReadIsTheFirstOne(String seconds)
    {
        assertThat(GitText.time(seconds)).isEqualTo(Instant.EPOCH);
        assertThat(GitText.time("1767000000\n")).isEqualTo(Instant.ofEpochSecond(1_767_000_000));
    }

    @Test
    void onlyALineFeedEndsALine()
    {
        assertThat(GitText.lines("")).isEmpty();
        assertThat(GitText.lines("+a\r-b\r\n\n c")).containsExactly("+a\r-b", "", " c");
        assertThat(GitText.lines("a\n\n")).containsExactly("a", "");
    }
}

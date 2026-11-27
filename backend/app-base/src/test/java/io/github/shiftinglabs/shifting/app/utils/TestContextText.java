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
package io.github.shiftinglabs.shifting.app.utils;

import org.junit.jupiter.api.Test;

import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.cut;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.ellipsize;
import static org.assertj.core.api.Assertions.assertThat;

class TestContextText
{
    private static final String FACE = "\uD83D\uDE00";

    @Test
    void cutsWithinTheLengthWithoutSplittingASurrogatePair()
    {
        assertThat(cut("abc", 3)).isEqualTo("abc");
        assertThat(cut("abcd", 3)).isEqualTo("abc");
        assertThat(cut("ab" + FACE, 3)).isEqualTo("ab");
        assertThat(cut("a" + FACE + "b", 3)).isEqualTo("a" + FACE);
    }

    @Test
    void ellipsisCountsTowardTheLength()
    {
        assertThat(ellipsize("abcdef", 6)).isEqualTo("abcdef");
        assertThat(ellipsize("abcdefg", 6)).isEqualTo("abcde…");
        assertThat(ellipsize("abcd efg", 6)).isEqualTo("abcd…");
        assertThat(ellipsize("abcd" + FACE + "g", 6)).isEqualTo("abcd…");
    }

    @Test
    void clipsOneLine()
    {
        assertThat(clip("  one\n two\tthree  ", 20)).isEqualTo("one two three");
        assertThat(clip("one\n\ntwo three", 8)).isEqualTo("one two…");
    }
}

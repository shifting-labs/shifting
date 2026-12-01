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
package io.github.shiftinglabs.shifting.app.service.ai;

import org.junit.jupiter.api.Test;

import static io.github.shiftinglabs.shifting.app.service.ai.RewordedComment.keeps;
import static org.assertj.core.api.Assertions.assertThat;

class TestRewordedComment
{
    private static final String SUGGESTION = """
            ```suggestion
            return groups.isEmpty() ? ALL : groups;
            ```""";

    @Test
    void takesOtherWordsForTheSameThings()
    {
        assertThat(keeps("This skips every row group without statistics. Could we keep the group instead?", "can we keep the group when there are no statistics?")).isTrue();
        assertThat(keeps("Please call `commit()` before `close()`.", "commit() first, then `close()`?")).isTrue();
        assertThat(keeps("@sam does this still match #12 and https://example.com/a/b?", "still the same as #12, @sam? see https://example.com/a/b.")).isTrue();
        assertThat(keeps("Return all of them.\n\n" + SUGGESTION, "why not all of them?\n" + SUGGESTION)).isTrue();
        assertThat(keeps("rowGroup_count is never reset", "reset rowGroup_count?")).isTrue();
    }

    @Test
    void refusesLosingWhatTheCommentNames()
    {
        assertThat(keeps("Please call `commit()` before `close()`.", "commit first, then close?")).isFalse();
        assertThat(keeps("same as #12", "same as before")).isFalse();
        assertThat(keeps("see https://example.com/a", "see the docs")).isFalse();
        assertThat(keeps("@sam does this hold?", "does this hold?")).isFalse();
        assertThat(keeps("Return all of them.\n\n" + SUGGESTION, "why not return all of them?")).isFalse();
        assertThat(keeps("Return all of them.\n\n" + SUGGESTION, "why not?\n" + SUGGESTION.replace("ALL", "NONE"))).isFalse();
    }

    @Test
    void refusesAddingWhatTheCommentDoesNotName()
    {
        assertThat(keeps("this lookup can go", "this lookup can go, `cachedGroups` has it")).isFalse();
        assertThat(keeps("this lookup can go", "this lookup can go, cachedGroups has it")).isFalse();
        assertThat(keeps("this lookup can go", "this lookup can go, use getGroups()")).isFalse();
        assertThat(keeps("this lookup can go", "this lookup can go, as in #12")).isFalse();
        assertThat(keeps("this lookup can go", "@sam this lookup can go")).isFalse();
        assertThat(keeps("this lookup can go", "this lookup can go, see https://example.com/a")).isFalse();
        assertThat(keeps("this lookup can go", "this lookup can go\n" + SUGGESTION)).isFalse();
    }
}

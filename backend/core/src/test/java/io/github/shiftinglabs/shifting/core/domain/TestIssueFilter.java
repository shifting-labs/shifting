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

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestIssueFilter
{
    private static final RepositoryIssue ISSUE = new RepositoryIssue(70, 1842, "Login redirect loops", "", "Mira-K", "", "https://github.com/acme/web/issues/1842",
            ImmutableList.of("Bug", "auth"), ImmutableList.of("devon"), 3, Instant.EPOCH, Instant.EPOCH, Optional.empty());

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''|true",
            "redirect|true",
            "LOGIN redirect|true",
            "#184|true",
            "1842|true",
            "#999|false",
            "@mira|true",
            "@devon|false",
            "loops @mira-k|true",
            "loops @devon|false",
            "logout|false"})
    void readsTheSearchBoxAsThePullRequestListDoes(String search, boolean matches)
    {
        assertThat(IssueFilter.of(search, Optional.empty(), Optional.empty()).matches(ISSUE)).isEqualTo(matches);
    }

    @Test
    void labelAndAssigneeMatchWholeNamesInAnyCase()
    {
        assertThat(IssueFilter.of("", Optional.of("bug"), Optional.empty()).matches(ISSUE)).isTrue();
        assertThat(IssueFilter.of("", Optional.of("bu"), Optional.empty()).matches(ISSUE)).isFalse();
        assertThat(IssueFilter.of("", Optional.empty(), Optional.of("DEVON")).matches(ISSUE)).isTrue();
        assertThat(IssueFilter.of("", Optional.of("auth"), Optional.of("mira-k")).matches(ISSUE)).isFalse();
    }

    @Test
    void blankValuesFilterNothing()
    {
        assertThat(IssueFilter.of("  ", Optional.of(""), Optional.of(" "))).isEqualTo(IssueFilter.NONE);
        assertThat(IssueFilter.NONE.isEmpty()).isTrue();
    }
}

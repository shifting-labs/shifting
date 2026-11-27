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
package io.github.shiftinglabs.shifting.app.agent;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.agent.TaskCommand.FOCUSES;
import static io.github.shiftinglabs.shifting.app.agent.TaskCommand.contribute;
import static io.github.shiftinglabs.shifting.app.agent.TaskCommand.expand;
import static org.assertj.core.api.Assertions.assertThat;

class TestTaskCommand
{
    @Test
    void replacesLeadingCommandWithBriefAndKeepsTheUsersWords()
    {
        String any = contribute(Optional.empty());
        assertThat(expand("/contribute")).isEqualTo(any.strip());
        assertThat(expand("  /Contribute  look at the Warehouse connector")).isEqualTo(any + "\nlook at the Warehouse connector");
        assertThat(any).contains("read the source and tests yourself").contains(FOCUSES.values());
    }

    @Test
    void leadingFocusWordNarrowsTheContributionToOneKind()
    {
        assertThat(expand("/contribute Performance in the CSV reader"))
                .isEqualTo(contribute(Optional.of(FOCUSES.get("performance"))) + "\nin the CSV reader")
                .contains("Look only for this kind of change:\n- A performance improvement")
                .doesNotContain(FOCUSES.get("cleanup"));
        assertThat(expand("/contribute cleanup")).isEqualTo(contribute(Optional.of(FOCUSES.get("cleanup"))).strip());
        assertThat(expand("/contribute performances")).isEqualTo(contribute(Optional.empty()) + "\nperformances");
    }

    @Test
    void leavesOtherMessagesAlone()
    {
        assertThat(expand("Fix the flaky test")).isEqualTo("Fix the flaky test");
        assertThat(expand("Please /contribute here")).isEqualTo("Please /contribute here");
        assertThat(expand("/contributed nothing")).isEqualTo("/contributed nothing");
        assertThat(expand("@contribute the old way")).isEqualTo("@contribute the old way");
        assertThat(expand("@fix https://github.com/owner/repo/issues/12")).isEqualTo("@fix https://github.com/owner/repo/issues/12");
    }
}

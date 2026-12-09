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
package io.github.shiftinglabs.shifting.app.slack;

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TestSlackProfile
{
    // The shape slack_read_user_profile returns, with made-up values.
    private static final String PROFILE = """
            User ID: U0DEMO7
            Username: sam
            Display Name:\s
            Real Name: Sam Rivera
            Email: sam@example.com
            Organization Name: Platform Co
            Status: \s
            """;

    @Test
    void readsTheUserFromSlacksJsonResult()
            throws Exception
    {
        String result = JsonContracts.mapper().writeValueAsString(ImmutableMap.of("result", PROFILE));

        assertThat(SlackProfile.parse(result)).contains(new SlackProfile("U0DEMO7", "Sam Rivera", "Platform Co"));
    }

    @Test
    void prefersTheDisplayNameAndFallsBackToTheId()
    {
        assertThat(SlackProfile.parse(PROFILE.replace("Display Name: ", "Display Name: sam.r"))).map(SlackProfile::name).contains("sam.r");
        assertThat(SlackProfile.parse("User ID: U0DEMO7\n")).contains(new SlackProfile("U0DEMO7", "U0DEMO7", ""));
    }

    @Test
    void namesNoOneWithoutAUserId()
    {
        assertThat(SlackProfile.parse("Error: not_authed")).isEmpty();
        assertThat(SlackProfile.parse("User ID: not-an-id")).isEmpty();
    }
}

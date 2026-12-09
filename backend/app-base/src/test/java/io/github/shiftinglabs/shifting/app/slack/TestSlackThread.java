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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TestSlackThread
{
    // The shape slack_read_thread returns, with made-up people and ids.
    private static final String THREAD = """
            === THREAD PARENT MESSAGE ===
            From: Priya Shah <priya@example.com> (U0PRIYA)
            Time: 2026-12-08 18:16:04 +08
            Message TS: 1796724964.417239
            > <!subteam^S0PLATFORM> please review the connector change
            > before Friday

            === THREAD REPLIES (2 total) ===

            --- Reply 1 of 2 ---
            From: Jordan Lee <jordan@example.com> (U0JORDAN)
            Time: 2026-12-08 18:16:08 +08
            Message TS: 1796724968.838749
            > Looking now

            --- Reply 2 of 2 ---
            From: Deploy bot (B0DEPLOY) [BOT]
            Time: 2026-12-08 18:17:00 +08
            Message TS: 1796725020.000100
            > Build 412 passed
            """;

    @Test
    void readsTheFirstMessageAndEachReplyInOrder()
            throws Exception
    {
        String result = JsonContracts.mapper().writeValueAsString(ImmutableMap.of("messages", THREAD, "pagination_info", "There are no more messages in this thread."));

        assertThat(SlackThread.parse("C0RELEASE", result)).contains(new SlackThread("C0RELEASE", ImmutableList.of(
                new SlackThread.Post("1796724964.417239", "U0PRIYA", "Priya Shah", "<!subteam^S0PLATFORM> please review the connector change\nbefore Friday"),
                new SlackThread.Post("1796724968.838749", "U0JORDAN", "Jordan Lee", "Looking now"),
                new SlackThread.Post("1796725020.000100", "B0DEPLOY", "Deploy bot", "Build 412 passed"))));
    }

    @Test
    void readsAThreadWithNoRepliesAndNothingFromAnError()
    {
        String lone = THREAD.substring(0, THREAD.indexOf("=== THREAD REPLIES")) + "No thread messsages\n";

        assertThat(SlackThread.parse("C0RELEASE", lone).orElseThrow().posts()).hasSize(1);
        assertThat(SlackThread.parse("C0RELEASE", "{\"error\":\"thread_not_found\"}")).isEmpty();
    }
}

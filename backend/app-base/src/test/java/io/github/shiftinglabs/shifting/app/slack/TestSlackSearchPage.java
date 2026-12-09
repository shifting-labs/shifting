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

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSlackSearchPage
{
    // The shape slack_search_public_and_private returns, with made-up people, channels and ids.
    static final String PAGE = """
            # Search Results for: <@U0SAM>

            ## Messages (3 results)
            ### Result 1 of 3
            Channel: #release (ID: C0RELEASE)
            From: Priya Shah <priya@example.com> (ID: U0PRIYA)\s
            Time: 2026-12-08 18:16:04 +08
            Message_ts: 1796724964.417239
            Permalink: [link](https://platform-co.slack.com/archives/C0RELEASE/p1796724964417239)
            Text:\s
            > <@U0SAM|sam> can you check the release notes before Friday?
            > The draft is in the doc.

            ---

            ### Result 2 of 3
            Channel: #release (ID: C0RELEASE)
            From: Jordan Lee <jordan@example.com> (ID: U0JORDAN)\s
            Time: 2026-12-08 18:20:00 +08
            Message_ts: 1796725200.000200
            Permalink: [link](https://platform-co.slack.com/archives/C0RELEASE/p1796725200000200?thread_ts=1796724964.417239&cid=C0RELEASE)
            Text:\s
            > <@U0SAM> +1, the changelog too

            ---

            ### Result 3 of 3
            Channel: DM (ID: D0BOT)
            Participants: Sam Rivera (ID: U0SAM), Slack (ID: USLACK)
            From: Slack (ID: USLACK)  [BOT]
            Time: 2026-12-08 18:04:44 +08
            Message_ts: 1796724284.226689
            Permalink: [link](https://platform-co.slack.com/archives/D0BOT/p1796724284226689)
            Text:\s
            > Your trial ends soon.

            ---

            """;

    @Test
    void readsEachMessageInItsSendersWordsWithoutEmails()
            throws Exception
    {
        String result = JsonContracts.mapper().writeValueAsString(ImmutableMap.of("results", PAGE, "pagination_info", "End of results"));

        SlackSearchPage page = SlackSearchPage.parse(result).orElseThrow();

        assertThat(page.query()).isEqualTo("<@U0SAM>");
        assertThat(page.hits()).containsExactly(
                new SlackSearchPage.Hit("C0RELEASE", "#release", "1796724964.417239", Optional.empty(), "U0PRIYA", "Priya Shah", false,
                        "<@U0SAM|sam> can you check the release notes before Friday?\nThe draft is in the doc.",
                        "https://platform-co.slack.com/archives/C0RELEASE/p1796724964417239"),
                new SlackSearchPage.Hit("C0RELEASE", "#release", "1796725200.000200", Optional.of("1796724964.417239"), "U0JORDAN", "Jordan Lee", false,
                        "<@U0SAM> +1, the changelog too",
                        "https://platform-co.slack.com/archives/C0RELEASE/p1796725200000200?thread_ts=1796724964.417239&cid=C0RELEASE"),
                new SlackSearchPage.Hit("D0BOT", "DM", "1796724284.226689", Optional.empty(), "USLACK", "Slack", true, "Your trial ends soon.",
                        "https://platform-co.slack.com/archives/D0BOT/p1796724284226689"));
        assertThat(page.hits()).noneMatch(hit -> hit.authorName().contains("@"));
    }

    @Test
    void readsAnEmptyPageAndSkipsWhatIsNotAPage()
    {
        assertThat(SlackSearchPage.parse("# Search Results for: to:me\n\nNo results found.\n")).contains(new SlackSearchPage("to:me", ImmutableList.of()));
        assertThat(SlackSearchPage.parse("{\"error\":\"not_authed\"}")).isEmpty();
        assertThat(SlackSearchPage.parse(PAGE.replace("Message_ts: 1796724964.417239", "Message_ts: soon")).orElseThrow().hits()).hasSize(2);
    }
}

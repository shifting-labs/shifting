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
package io.github.shiftinglabs.shifting.app.web;

import io.github.shiftinglabs.shifting.app.slack.SlackAccount;
import io.github.shiftinglabs.shifting.app.slack.SlackCards;
import io.github.shiftinglabs.shifting.app.slack.SlackThread;
import io.github.shiftinglabs.shifting.app.slack.SlackThreads;
import io.github.shiftinglabs.shifting.app.slack.SlackView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static java.util.Objects.requireNonNull;

/** Settings → Slack and Home's Slack cards. Signing in and checking the sign-in go through the Slack MCP server's own routes. */
@RestController
@RequestMapping("/api/slack")
public class SlackController
{
    private final SlackAccount account;
    private final SlackCards cards;
    private final SlackThreads threads;

    public SlackController(SlackAccount account, SlackCards cards, SlackThreads threads)
    {
        this.account = requireNonNull(account, "account is null");
        this.cards = requireNonNull(cards, "cards is null");
        this.threads = requireNonNull(threads, "threads is null");
    }

    @GetMapping("/cards")
    public List<SlackCards.Card> cards()
    {
        return cards.cards();
    }

    /** Reads a card's thread through the agent's Slack sign-in; Home asks when the card comes up. */
    @GetMapping("/thread")
    public SlackThread thread(@RequestParam String channel, @RequestParam String ts)
    {
        return threads.read(channel, ts);
    }

    @GetMapping
    public SlackView view()
    {
        return account.view();
    }

    @PostMapping("/profile")
    public SlackView readProfile()
    {
        return account.readProfile();
    }

    @PostMapping("/sign-out")
    public SlackView signOut()
    {
        return account.signOut();
    }

    @PutMapping("/groups")
    public SlackView saveGroups(@RequestBody GroupsRequest request)
    {
        return account.saveGroups(request.groups());
    }

    public record GroupsRequest(List<String> groups)
    {
        public GroupsRequest
        {
            requireNonNull(groups, "groups is null");
        }
    }
}

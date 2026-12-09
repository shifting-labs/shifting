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
import io.github.shiftinglabs.shifting.app.slack.SlackReplies;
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
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** Settings → Slack and Home's Slack cards. Signing in and checking the sign-in go through the Slack MCP server's own routes. */
@RestController
@RequestMapping("/api/slack")
public class SlackController
{
    private final SlackAccount account;
    private final SlackCards cards;
    private final SlackThreads threads;
    private final SlackReplies replies;

    public SlackController(SlackAccount account, SlackCards cards, SlackThreads threads, SlackReplies replies)
    {
        this.account = requireNonNull(account, "account is null");
        this.cards = requireNonNull(cards, "cards is null");
        this.threads = requireNonNull(threads, "threads is null");
        this.replies = requireNonNull(replies, "replies is null");
    }

    /** Better words for the user's draft; nothing is posted. */
    @PostMapping("/polish")
    public Polished polish(@RequestBody ReplyRequest request)
    {
        return new Polished(replies.polish(request.place(), request.conversationTs(), request.text()));
    }

    /** A reply drafted from the agent's answer to the card's handed-off question; nothing is posted. */
    @PostMapping("/answer-reply")
    public Polished answerReply(@RequestBody CardRequest request)
    {
        return new Polished(replies.fromAnswer(request.card()));
    }

    /** Posts the user's approved words to Slack as them, on their click. */
    @PostMapping("/send")
    public SlackReplies.Sent send(@RequestBody ReplyRequest request)
    {
        return replies.send(request.place(), request.text());
    }

    @PostMapping("/draft")
    public void saveDraft(@RequestBody ReplyRequest request)
    {
        replies.saveDraft(request.place(), request.text());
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

    /**
     * A reply to a card's conversation.
     *
     * @param threadTs the thread to reply in; none for a DM outside any thread
     * @param conversationTs the card's first message, whose thread Polish reads
     */
    public record ReplyRequest(String channelId, Optional<String> threadTs, String conversationTs, String text)
    {
        public ReplyRequest
        {
            requireNonNull(channelId, "channelId is null");
            requireNonNull(threadTs, "threadTs is null");
            requireNonNull(conversationTs, "conversationTs is null");
            requireNonNull(text, "text is null");
        }

        SlackReplies.Place place()
        {
            return new SlackReplies.Place(channelId, threadTs);
        }
    }

    public record Polished(String text) {}

    public record CardRequest(String card)
    {
        public CardRequest
        {
            checkArgument(card != null && card.matches("slack:[A-Z0-9]{1,32}:\\d{1,16}\\.\\d{1,8}"), "card is a Slack card's key");
        }
    }

    public record GroupsRequest(List<String> groups)
    {
        public GroupsRequest
        {
            requireNonNull(groups, "groups is null");
        }
    }
}

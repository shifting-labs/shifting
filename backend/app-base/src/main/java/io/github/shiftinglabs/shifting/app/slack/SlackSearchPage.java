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

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * One page of {@code slack_search_public_and_private} results: the query Slack echoes in its heading, and each message found.
 *
 * @param query the search as Slack echoes it, which names the search a page answers
 */
record SlackSearchPage(String query, List<Hit> hits)
{
    private static final Pattern HEADING = Pattern.compile("(?m)^# Search Results for: (.*)$");
    private static final Pattern RESULT = Pattern.compile("(?m)^### Result \\d+ of \\d+\\s*$");
    private static final Pattern NAMED_ID = Pattern.compile("^(.*?)(?: <[^>]*>)? \\(ID: ([A-Z0-9]+)\\)\\s*(\\[BOT])?\\s*$");
    private static final Pattern TS = Pattern.compile("\\d+\\.\\d+");
    private static final Pattern LINK = Pattern.compile("\\((https://[^)\\s]+)\\)");
    private static final Pattern THREAD = Pattern.compile("[?&]thread_ts=(\\d+\\.\\d+)");

    /**
     * One message as the search shows it. The author's email, which Slack puts beside the name, is left out.
     *
     * @param channelName the channel as Slack names it, such as {@code #release} or {@code DM}
     * @param threadTs the thread's first message, when the permalink names one
     */
    record Hit(String channelId, String channelName, String ts, Optional<String> threadTs, String authorId, String authorName, boolean bot, String text,
            String permalink) {}

    SlackSearchPage
    {
        requireNonNull(query, "query is null");
        hits = ImmutableList.copyOf(hits);
    }

    /** Reads one tool result; empty when it is not a search page, such as an error. */
    static Optional<SlackSearchPage> parse(String result)
    {
        String body = SlackResults.body(result, "results");
        Matcher heading = HEADING.matcher(body);
        if (!heading.find()) {
            return Optional.empty();
        }
        List<Hit> hits = Arrays.stream(RESULT.split(body))
                .skip(1)
                .map(SlackSearchPage::hit)
                .flatMap(Optional::stream)
                .collect(toImmutableList());
        return Optional.of(new SlackSearchPage(heading.group(1).strip(), hits));
    }

    private static Optional<Hit> hit(String block)
    {
        int textAt = block.indexOf("\nText:");
        Map<String, String> fields = SlackResults.fields(textAt < 0 ? block : block.substring(0, textAt));
        Matcher channel = NAMED_ID.matcher(fields.getOrDefault("Channel", ""));
        Matcher author = NAMED_ID.matcher(fields.getOrDefault("From", ""));
        String ts = fields.getOrDefault("Message_ts", "");
        if (textAt < 0 || !channel.matches() || !author.matches() || !TS.matcher(ts).matches()) {
            return Optional.empty();
        }
        String link = fields.getOrDefault("Permalink", "");
        Matcher url = LINK.matcher(link);
        String permalink = url.find() ? url.group(1) : link;
        Matcher thread = THREAD.matcher(permalink);
        Optional<String> threadTs = thread.find() ? Optional.of(thread.group(1)).filter(root -> !root.equals(ts)) : Optional.empty();
        return Optional.of(new Hit(channel.group(2), channel.group(1).strip(), ts, threadTs, author.group(2), author.group(1).strip(), author.group(3) != null,
                text(block.substring(textAt + "\nText:".length())), permalink));
    }

    /** The quoted lines after {@code Text:}, up to the result's closing rule, without their quote marks. */
    private static String text(String rest)
    {
        // ponytail: Slack quotes every message line, so only its own unquoted closing rule reads as "---" here.
        StringBuilder text = new StringBuilder();
        for (String line : rest.split("\n", -1)) {
            if (line.strip().equals("---")) {
                break;
            }
            String quoted = line.startsWith("> ") ? line.substring(2) : line.startsWith(">") ? line.substring(1) : line;
            text.append(quoted).append('\n');
        }
        return text.toString().strip();
    }
}

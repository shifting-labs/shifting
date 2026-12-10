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

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.util.Objects.requireNonNull;

/**
 * Messages in one Slack channel as {@code slack_read_channel} returns them, oldest first.
 *
 * @param channelName as Slack names it, with its {@code #}
 * @param earlier the cursor for the messages before these, if there are more
 * @param readAt when Shifting read it
 */
public record SlackChannelRead(String channelId, String channelName, List<Message> messages, Optional<String> earlier, Instant readAt)
{
    private static final Pattern CHANNEL = Pattern.compile("(?m)^Channel: (\\S+) \\(([A-Z0-9]+)\\)");
    private static final Pattern HEAD = Pattern.compile("(?m)^=== Message from (.*?) \\(([A-Z0-9]+)\\) at (.*?) ===\\s*$");
    private static final Pattern TS = Pattern.compile("(?m)^Message TS: (\\d+\\.\\d+)\\s*$");
    private static final Pattern THREAD = Pattern.compile("^Thread: (\\d+) repl(?:y|ies)(?: \\(latest: (.*)\\))?$");

    /**
     * One message in its sender's words; the email Slack shows beside the name is left out.
     *
     * @param replies how many replies its thread has
     */
    public record Message(String ts, String authorId, String authorName, String text, int replies) {}

    public SlackChannelRead
    {
        requireNonNull(channelId, "channelId is null");
        requireNonNull(channelName, "channelName is null");
        messages = ImmutableList.copyOf(messages);
        requireNonNull(earlier, "earlier is null");
        requireNonNull(readAt, "readAt is null");
    }

    static Optional<SlackChannelRead> parse(String channelId, String result, Instant readAt)
    {
        String body = SlackResults.body(result, "messages");
        Matcher channel = CHANNEL.matcher(body);
        String name = channel.find() ? channel.group(1) : "";
        Matcher heads = HEAD.matcher(body);
        List<int[]> starts = heads.results().map(match -> new int[] {match.start(), match.end()}).toList();
        if (starts.isEmpty() && !body.startsWith("Channel:")) {
            return Optional.empty();
        }
        ImmutableList.Builder<Message> messages = ImmutableList.builder();
        for (int index = starts.size() - 1; index >= 0; index--) {
            String head = body.substring(starts.get(index)[0], starts.get(index)[1]);
            String block = body.substring(starts.get(index)[1], index + 1 < starts.size() ? starts.get(index + 1)[0] : body.length());
            message(head, block).ifPresent(messages::add);
        }
        return Optional.of(new SlackChannelRead(channelId, name, messages.build(), SlackChannels.cursor(result), readAt));
    }

    private static Optional<Message> message(String head, String block)
    {
        Matcher from = HEAD.matcher(head);
        Matcher ts = TS.matcher(block);
        if (!from.find() || !ts.find()) {
            return Optional.empty();
        }
        int replies = 0;
        StringBuilder text = new StringBuilder();
        for (String line : block.split("\n")) {
            if (!line.startsWith(">")) {
                continue;
            }
            String words = line.startsWith("> ") ? line.substring(2) : line.substring(1);
            Matcher thread = THREAD.matcher(words.strip());
            if (thread.matches()) {
                replies = Integer.parseInt(thread.group(1));
            }
            // Slack marks a message an app sent; the words are the sender's without it.
            else if (!words.strip().startsWith("*Sent using*")) {
                text.append(words).append('\n');
            }
        }
        String author = from.group(1).replaceAll(" <[^>]*>$", "").strip();
        return Optional.of(new Message(ts.group(1), from.group(2), author, text.toString().strip(), replies));
    }
}

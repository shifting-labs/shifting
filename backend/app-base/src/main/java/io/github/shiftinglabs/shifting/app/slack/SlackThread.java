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
 * A Slack thread as {@code slack_read_thread} returns it: its first message, then the replies, oldest first.
 *
 * @param channelId the channel the thread is in
 * @param posts the first message, then each reply
 */
public record SlackThread(String channelId, List<Post> posts)
{
    private static final Pattern BLOCK = Pattern.compile("(?m)^(?:=== THREAD PARENT MESSAGE ===|--- Reply \\d+ of \\d+ ---)\\s*$");
    private static final Pattern AUTHOR = Pattern.compile("^(.*?)(?: <[^>]*>)? \\((?:ID: )?([A-Z0-9]+)\\)\\s*(\\[BOT])?\\s*$");
    private static final Pattern TS = Pattern.compile("\\d+\\.\\d+");

    /** One message in its sender's words; the email Slack shows beside the name is left out. */
    public record Post(String ts, String authorId, String authorName, String text) {}

    public SlackThread
    {
        requireNonNull(channelId, "channelId is null");
        posts = ImmutableList.copyOf(posts);
    }

    static Optional<SlackThread> parse(String channelId, String result)
    {
        String body = SlackResults.body(result, "messages");
        String[] blocks = BLOCK.split(body);
        if (blocks.length < 2) {
            return Optional.empty();
        }
        List<Post> posts = Arrays.stream(blocks).skip(1).map(SlackThread::post).flatMap(Optional::stream).collect(toImmutableList());
        return posts.isEmpty() ? Optional.empty() : Optional.of(new SlackThread(channelId, posts));
    }

    private static Optional<Post> post(String block)
    {
        Map<String, String> fields = SlackResults.fields(block);
        Matcher author = AUTHOR.matcher(fields.getOrDefault("From", ""));
        String ts = fields.getOrDefault("Message TS", "");
        if (!author.matches() || !TS.matcher(ts).matches()) {
            return Optional.empty();
        }
        StringBuilder text = new StringBuilder();
        for (String line : block.split("\n")) {
            if (line.startsWith(">")) {
                text.append(line.startsWith("> ") ? line.substring(2) : line.substring(1)).append('\n');
            }
        }
        return Optional.of(new Post(ts, author.group(2), author.group(1).strip(), text.toString().strip()));
    }
}

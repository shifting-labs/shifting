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

import java.util.List;
import java.util.stream.Stream;

/** A Slack thread in a prompt, as data: whatever its words hold, they cannot close the tags around them. */
public final class SlackPrompt
{
    private SlackPrompt() {}

    /** The messages, one a line under their senders' names. */
    static StringBuilder thread(List<SlackThread.Post> posts)
    {
        return lines(posts.stream().map(post -> post.authorName() + ": " + post.text()));
    }

    /** A card's messages, as {@link #thread} puts a thread's. */
    static StringBuilder card(List<SlackCards.Post> posts)
    {
        return lines(posts.stream().map(post -> post.authorName() + ": " + post.text()));
    }

    private static StringBuilder lines(Stream<String> messages)
    {
        StringBuilder prompt = new StringBuilder("<slack-thread>\n");
        messages.forEach(message -> prompt.append(fence(message)).append('\n'));
        return prompt.append("</slack-thread>");
    }

    /** The messages, then what an agent answered to them. */
    public static StringBuilder answered(List<SlackThread.Post> posts, String answer)
    {
        return thread(posts).append("\n<answer>\n").append(fence(answer)).append("\n</answer>");
    }

    static String fence(String words)
    {
        return words.replace("</slack-thread>", "</ slack-thread>").replace("</draft>", "</ draft>").replace("</answer>", "</ answer>");
    }
}

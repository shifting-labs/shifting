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

import java.util.List;

import static java.util.Objects.requireNonNull;

/**
 * A Slack thread as the Slack group's page read it: its first message, then the replies, oldest first.
 *
 * @param channelId the channel the thread is in
 * @param posts the first message, then each reply
 */
public record SlackThread(String channelId, List<Post> posts)
{
    /** One message in its sender's words. */
    public record Post(String ts, String authorId, String authorName, String text) {}

    public SlackThread
    {
        requireNonNull(channelId, "channelId is null");
        posts = ImmutableList.copyOf(posts);
    }
}

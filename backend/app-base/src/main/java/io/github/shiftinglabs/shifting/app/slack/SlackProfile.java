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

import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static java.util.Objects.requireNonNull;

/**
 * Who the user is in Slack, as their own profile says: the ID mentions of them carry, the name to show, and the workspace.
 */
public record SlackProfile(String userId, String name, String workspace)
{
    public SlackProfile
    {
        requireNonNull(userId, "userId is null");
        requireNonNull(name, "name is null");
        requireNonNull(workspace, "workspace is null");
    }

    /** Reads {@code slack_read_user_profile}'s result; empty when it names no user. */
    static Optional<SlackProfile> parse(String result)
    {
        Map<String, String> fields = SlackResults.fields(SlackResults.body(result, "result"));
        Optional<String> userId = Optional.ofNullable(fields.get("User ID")).filter(id -> id.matches("[UW][A-Z0-9]+"));
        String name = Stream.of("Display Name", "Real Name", "Username")
                .map(fields::get)
                .filter(value -> value != null && !value.isBlank())
                .findFirst()
                .orElse("");
        return userId.map(id -> new SlackProfile(id, name.isEmpty() ? id : name, fields.getOrDefault("Organization Name", "")));
    }
}

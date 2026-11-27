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
package io.github.shiftinglabs.shifting.core.hosting;

import com.google.common.collect.ImmutableMap;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;

/**
 * The viewer and the people they follow, by the provider's user ids, so observations can name who interacted with whom.
 *
 * @param members logins by user id
 */
public record TeamIdentity(long viewerId, String viewerLogin, Map<Long, String> members)
{
    public TeamIdentity
    {
        members = ImmutableMap.copyOf(members);
    }

    /**
     * The members, other than the viewer, whom one event connects directly with the viewer: the member mentions the viewer or
     * reviews the viewer's pull request, or the viewer mentions the member or reviews the member's pull request.
     *
     * @param reviewedAuthorId for a review, the author of the reviewed pull request; empty for any other event
     */
    public List<Long> directInteractions(long actorId, String body, Optional<Long> reviewedAuthorId)
    {
        return members.entrySet().stream()
                .filter(member -> member.getKey() != viewerId
                        && (actorId == member.getKey() && (mentions(body, viewerLogin) || reviewedAuthorId.filter(id -> id == viewerId).isPresent())
                        || actorId == viewerId && (mentions(body, member.getValue()) || reviewedAuthorId.filter(member.getKey()::equals).isPresent())))
                .map(Map.Entry::getKey)
                .collect(toImmutableList());
    }

    /** Whether {@code body} mentions {@code login} as {@code @login}. */
    public static boolean mentions(String body, String login)
    {
        return Pattern.compile("(?i)(?<![A-Za-z0-9_@])@" + Pattern.quote(login) + "(?![A-Za-z0-9_-])").matcher(body).find();
    }
}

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
package io.github.shiftinglabs.shifting.core.domain;

import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * One pick on a day's Today list.
 *
 * @param action the step the pick's button names; Start starts work, the others open the item there
 * @param why one short line from the fact that earned the pick most of its points
 * @param at since when someone has waited on the item, which the pick shows as its age
 * @param workspaceId the workspace the item belongs to; a workspace Home shows only its own
 * @param where what the pick names beside its reason when its target alone cannot, such as an Epic and its progress
 * @param area the area key the item falls in, when known; caps, Up next and "less like this" go by it
 * @param author who opened the item, for the cap of one focus pick per author
 * @param upNextOf the finished pick this one was suggested under; it is shown in place, below that pick
 * @param explore what links an explore pick to the user's work
 */
public record AgendaItem(
        String ref,
        Reason reason,
        Action action,
        String title,
        String why,
        Optional<Instant> at,
        Optional<String> workspaceId,
        AgendaTarget target,
        Optional<String> where,
        Optional<String> area,
        Optional<Size> size,
        Optional<String> author,
        Optional<String> upNextOf,
        Optional<Explore> explore)
{
    public enum Reason
    {
        ASKED, UNFINISHED, FOCUS, EXPLORE
    }

    /** What links an explore pick to the user's work. */
    public enum Explore
    {
        /** An area the day's naming proposed, with its reason. */
        PROPOSED,
        /** Under the same container as one of the user's areas. */
        SIBLING,
        /** By someone whose changes the user often reviews. */
        AUTHOR,
        /** An area the user worked in before, not lately. */
        FADED,
        /** A part of one of the user's aims they have not touched yet, or an aim they have not worked on lately. */
        AIM
    }

    public enum Action
    {
        START, REVIEW, RE_REVIEW, REPLY, MERGE, RERUN, MARK_READY, OPEN
    }

    /** A change's size by its changed lines, as finished work's effort counts it. */
    public enum Size
    {
        S, M, L, XL;

        public static Size of(int changedLines)
        {
            if (changedLines < 50) {
                return S;
            }
            if (changedLines < 300) {
                return M;
            }
            return changedLines < 1000 ? L : XL;
        }
    }

    public AgendaItem
    {
        checkText(ref, "ref");
        requireNonNull(reason, "reason is null");
        requireNonNull(action, "action is null");
        checkText(title, "title");
        requireNonNull(why, "why is null");
        requireNonNull(at, "at is null");
        requireNonNull(workspaceId, "workspaceId is null");
        requireNonNull(target, "target is null");
        requireNonNull(where, "where is null");
        requireNonNull(area, "area is null");
        requireNonNull(size, "size is null");
        requireNonNull(author, "author is null");
        requireNonNull(upNextOf, "upNextOf is null");
        requireNonNull(explore, "explore is null");
    }

    public AgendaItem upNextOf(String ref)
    {
        return new AgendaItem(this.ref, reason, action, title, why, at, workspaceId, target, where, area, size, author, Optional.of(ref), explore);
    }
}

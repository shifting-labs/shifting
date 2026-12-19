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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.activity.Finishes;
import io.github.shiftinglabs.shifting.app.story.StoryLink;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.EventRead;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Today's picks as the Assistant and Home draw them, in the order they were first shown.
 *
 * @param calendar how much of the day the user's calendar held when the list was made
 * @param stepUp one change a size above the user's usual in an area they are strong in, which the week's look-back offers
 * @param lesson the day's drafted lesson, until the user discards it
 * @param lessons the newest lesson the user kept in each open pick's area, by area key
 * @param stories the story each pick's change is told in, by its subject in lower case, such as "owner/repo#12"
 * @param reads what the newest activity on each open ask says, by its ref, once read and when it needs the user
 * @param waiting what waits on the user besides the agents, outside the picks: people's asks and the user's own pull requests whose next step
 *        is theirs, the longest waiting first in each group
 * @param heldNotices the agent notice IDs held out of the global queue
 * @param nextHoldAt the earliest upcoming timed hold ending in the global queue
 * @param waitingOnHoldEvent whether an item is held out of the global queue until a push or passing checks
 */
public record AgendaView(String day, Instant generatedAt, List<Item> items, Optional<AgendaCalendar> calendar, Optional<Item> stepUp,
        Optional<Lessons.Draft> lesson, Map<String, Lessons.Kept> lessons, Map<String, StoryLink> stories, Map<String, EventRead> reads, List<Waiting> waiting,
        List<String> heldNotices, Optional<Instant> nextHoldAt, boolean waitingOnHoldEvent)
{
    public AgendaView
    {
        requireNonNull(day, "day is null");
        requireNonNull(generatedAt, "generatedAt is null");
        items = ImmutableList.copyOf(items);
        requireNonNull(calendar, "calendar is null");
        requireNonNull(stepUp, "stepUp is null");
        requireNonNull(lesson, "lesson is null");
        lessons = ImmutableMap.copyOf(lessons);
        stories = ImmutableMap.copyOf(stories);
        reads = ImmutableMap.copyOf(reads);
        waiting = ImmutableList.copyOf(waiting);
        heldNotices = ImmutableList.copyOf(heldNotices);
        requireNonNull(nextHoldAt, "nextHoldAt is null");
    }

    /**
     * One item of the queue: a person's ask, or the user's own pull request.
     *
     * @param group "people" or "work"
     * @param checks what the pull request's checks show: passing, failing or pending
     * @param fixable the user's own pull request has a fix its task can make: the changes asked for, failing checks or a conflict
     * @param chore the user's own pull request waits on a step that brings them no gain: failing checks, a conflict, marking a draft ready or
     *     merging
     * @param also what else the user's own pull request needs, which the same fix takes care of: rerun for failing checks, open for a conflict
     */
    public record Waiting(String group, Item item, Optional<String> checks, boolean fixable, boolean chore, List<String> also)
    {
        public Waiting
        {
            requireNonNull(group, "group is null");
            requireNonNull(item, "item is null");
            requireNonNull(checks, "checks is null");
            also = ImmutableList.copyOf(also);
        }
    }

    /** The change a pick is about as the gain log names it, such as "owner/repo#12". */
    static String subject(Item item)
    {
        return item.target().repo().orElse("") + "#" + item.target().number().orElse(0);
    }

    /**
     * @param reason asked, unfinished, focus or explore
     * @param action the step the button names, such as re_review or merge
     * @param area the area key, such as "owner/repo:plugin/storage"
     * @param size S, M, L or XL
     * @param upNextOf the finished pick this one was suggested under
     * @param status open, done, tomorrow or less
     * @param byYou whether the user marked it, rather than a stored fact closing it
     * @param doneText what closed it, such as "Merged"
     * @param finish what a merged change the user shipped or reviewed gave
     * @param explore what links an explore pick to the user's work: sibling, author or faded
     * @param running what runs on an open pick right now, such as its checks
     * @param note what holds an open pick, such as a paused CI Autofix
     * @param author who opened the change the pick is about
     */
    public record Item(
            String ref,
            String reason,
            String action,
            String title,
            String why,
            Optional<Instant> at,
            Optional<String> workspaceId,
            AgendaTarget target,
            Optional<String> where,
            Optional<String> area,
            Optional<String> size,
            Optional<String> upNextOf,
            String status,
            boolean byYou,
            Optional<String> doneText,
            Optional<Instant> doneAt,
            Optional<Finishes.Finish> finish,
            Optional<String> explore,
            Optional<String> running,
            Optional<String> note,
            Optional<String> author) {}
}

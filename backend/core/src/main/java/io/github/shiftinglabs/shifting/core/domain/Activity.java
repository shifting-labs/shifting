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

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * One thing the user did, kept so the Assistant knows what they worked on, when and where.
 *
 * @param key the source's own name for the action, so collecting it again replaces it instead of adding a copy
 * @param repository where it happened, such as "acme/warehouse", when the item belongs to a repository
 * @param subject the item acted on, such as "acme/warehouse#12", or the source's key for an item without a number
 */
public record Activity(String key, Instant at, Verb verb, Optional<String> repository, String subject, String title)
{
    public Activity
    {
        checkText(key, "key", 300);
        requireNonNull(at, "at is null");
        requireNonNull(verb, "verb is null");
        checkOptionalText(repository, "repository", 300);
        checkText(subject, "subject", 300);
        requireNonNull(title, "title is null");
    }

    public enum Verb
    {
        READ,
        /** Opened a pull request of the user's own. */
        OPENED,
        EDITED,
        PROMPTED,
        PUSHED,
        COMMENTED,
        CHANGES_REQUESTED,
        APPROVED,
        /** Merged a pull request, the user's or someone else's. */
        MERGED,
        /** Reviewed without approving or asking for changes. */
        REVIEWED,
        /** The user's own pull request was merged, by anyone. */
        SHIPPED,
        CLOSED,
        TASK_DONE,
        WORK_DONE,
        /** Saved or edited a lesson for agents. */
        LESSON_KEPT,
        /** Someone else asked the user to review their pull request. */
        ASKED,
        /** Allowed or answered what one of the user's agents asked, so it could go on. */
        ANSWERED,
        /** One of the day's picks finished, by the user's mark or by what happened to it. */
        PICK_FINISHED,
        /** Opened one of the day's picks: a weak signal of interest. */
        PICK_OPENED
    }
}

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

import com.google.common.collect.ImmutableList;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * What the newest activity on one of the user's items says, read once: what is happening, whether it needs the user, and the actions
 * most likely to finish it, the recommended one first. A newer event replaces the read.
 *
 * @param subject the pick ref, such as "pr:owner/repo#12"
 * @param newest when the newest event read happened
 * @param needsYou false for activity that only informs the user, such as thanks or a mention that refers to their earlier work
 * @param happening what is happening, in one sentence
 * @param why why it needs the user, or why it doesn't, in one sentence
 * @param rules the version of the reader's rules that made it, so a read made under older rules can be read again
 * @param intent on a pull request, what the change does and why, in at most two sentences from its title and description
 */
public record EventRead(String subject, Instant newest, Instant at, boolean needsYou, String happening, String why, List<Action> actions, int rules,
        Optional<String> intent)
{
    public static final int TEXT_CHARACTERS = 300;
    public static final int REPLY_CHARACTERS = 1000;
    public static final int INTENT_CHARACTERS = 240;

    public EventRead
    {
        checkText(subject, "subject", 300);
        requireNonNull(newest, "newest is null");
        requireNonNull(at, "at is null");
        checkText(happening, "happening", TEXT_CHARACTERS);
        checkText(why, "why", TEXT_CHARACTERS);
        actions = ImmutableList.copyOf(actions);
        checkArgument(rules >= 0, "rules is negative");
        // A read stored before intents has none.
        intent = intent == null ? Optional.empty() : intent;
        checkOptionalText(intent, "intent", INTENT_CHARACTERS);
    }

    /**
     * @param text the drafted reply, which only a reply carries
     * @param thread for a reply to words in a review thread, that thread's first comment, where the reply posts; none posts it on the item
     */
    public record Action(Kind kind, Optional<String> text, Optional<Long> thread)
    {
        public enum Kind
        {
            /** Post the drafted reply on the item, after the user reads and maybe edits it. */
            REPLY,
            /** Open the change to review it. */
            REVIEW,
            /** Start a local agent task for the fix the activity asks for. */
            START_TASK,
            OPEN
        }

        public Action
        {
            requireNonNull(kind, "kind is null");
            checkOptionalText(text, "text", REPLY_CHARACTERS);
            checkArgument(text.isPresent() == (kind == Kind.REPLY), "only a reply carries text");
            thread = thread == null ? Optional.empty() : thread;
            checkArgument(thread.isEmpty() || kind == Kind.REPLY, "only a reply answers in a thread");
        }

        public Action(Kind kind, Optional<String> text)
        {
            this(kind, text, Optional.empty());
        }

        /** The same action; a reply answers in the given review thread. */
        public Action inThread(Optional<Long> where)
        {
            return kind == Kind.REPLY ? new Action(kind, text, where) : this;
        }
    }
}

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

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * What the model wrote about one of today's pull request picks, once for each state of its code.
 *
 * @param subject the pick's ref, such as "pr:owner/repo#12"
 * @param head the commit it was read at
 * @param why why it is a step of the user's longer plan
 * @param what what the change does
 * @param notes what some of its files' changes do, the one to start from first
 */
public record PickRead(String subject, String head, Instant at, String why, Optional<String> what, List<Note> notes)
{
    public static final int WHY_CHARACTERS = 340;
    public static final int WHAT_CHARACTERS = 280;
    public static final int NOTE_CHARACTERS = 80;

    public PickRead
    {
        checkText(subject, "subject", 300);
        requireNonNull(head, "head is null");
        requireNonNull(at, "at is null");
        checkText(why, "why", WHY_CHARACTERS);
        requireNonNull(what, "what is null");
        checkOptionalText(what, "what", WHAT_CHARACTERS);
        notes = ImmutableList.copyOf(notes);
    }

    public record Note(String path, String text)
    {
        public Note
        {
            checkText(path, "path");
            checkText(text, "text", NOTE_CHARACTERS);
        }
    }
}

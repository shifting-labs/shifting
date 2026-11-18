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
package com.bytequay.core.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static com.bytequay.core.domain.Checks.checkText;
import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * The day's one drafted lesson: a sentence the Assistant wrote for the day's hardest finished change without one, which the user keeps,
 * edits or discards. Nothing becomes a memory without the user.
 *
 * @param subject the finished change, such as owner/repo#12
 * @param area the change's area key, such as owner/repo:plugin/storage, which scopes the kept memory
 * @param memoryId the memory a kept lesson became
 */
public record LessonDraft(LocalDate day, Instant at, String subject, String title, String repository, Optional<String> area, String text, State state,
        Optional<String> memoryId)
{
    public static final int MAX_TEXT = 140;

    public enum State
    {
        DRAFTED,
        KEPT,
        DISCARDED,
    }

    public LessonDraft
    {
        requireNonNull(day, "day is null");
        requireNonNull(at, "at is null");
        checkArgument(subject != null && subject.matches(".+/.+#[1-9][0-9]*"), "subject %s is not owner/repo#number", subject);
        checkText(title, "title");
        checkText(repository, "repository");
        requireNonNull(area, "area is null");
        checkText(text, "text", MAX_TEXT);
        requireNonNull(state, "state is null");
        requireNonNull(memoryId, "memoryId is null");
        checkArgument(memoryId.isPresent() == (state == State.KEPT), "only a kept lesson has a memory");
    }

    public int number()
    {
        return Integer.parseInt(subject.substring(subject.lastIndexOf('#') + 1));
    }

    public LessonDraft kept(String keptText, String memory)
    {
        return new LessonDraft(day, at, subject, title, repository, area, keptText, State.KEPT, Optional.of(memory));
    }

    public LessonDraft discarded()
    {
        return new LessonDraft(day, at, subject, title, repository, area, text, State.DISCARDED, Optional.empty());
    }
}

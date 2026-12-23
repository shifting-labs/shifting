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

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** One thing the user gets out of a pick, counted from stored facts and never written by a model. */
public record PickGain(Kind kind, String text)
{
    public enum Kind
    {
        /** How far an aim or an Epic is after it. */
        PLAN,
        /** Work that waits for it. */
        UNBLOCKS,
        /** Files the user knows. */
        FILES,
        /** Someone it helps. */
        PERSON
    }

    public PickGain
    {
        requireNonNull(kind, "kind is null");
        checkText(text, "text");
    }
}

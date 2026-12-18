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
package io.github.shiftinglabs.shifting.core.review;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * The reviewer's own judgment of whether the change is ready to merge once nothing else blocks it, in one sentence. It is
 * the one part of the merge verdict that is not computed from stored facts.
 */
public record ReviewReadiness(Judgment judgment, String reason)
{
    public ReviewReadiness
    {
        requireNonNull(judgment, "judgment is null");
        checkText(reason, "reason");
    }

    public enum Judgment
    {
        READY,
        /** The change works as far as the review saw, but a person should look before it merges. */
        RISKY
    }
}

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

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * A point validation found real but too small to post, kept for the user: the comment it would be, the lines it is on, and why it was set aside.
 * The user can make it a comment or drop it.
 */
public record ReviewAside(Kind kind, ReviewAnchor anchor, String comment, String why)
{
    public ReviewAside
    {
        requireNonNull(kind, "kind is null");
        requireNonNull(anchor, "anchor is null");
        requireNonNull(comment, "comment is null");
        requireNonNull(why, "why is null");
        checkArgument(!comment.isBlank(), "comment is blank");
    }

    public enum Kind
    {
        SMALL_COST,
        STYLE,
        TESTED
    }
}

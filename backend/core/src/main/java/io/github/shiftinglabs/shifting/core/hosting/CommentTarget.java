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

import java.util.Optional;
import java.util.stream.Stream;

/** The written text an edit or reaction applies to: the request itself, a conversation comment, a line comment or a review body. */
public enum CommentTarget
{
    PULL_REQUEST,
    ISSUE_COMMENT,
    REVIEW_COMMENT,
    REVIEW;

    public static Optional<CommentTarget> parse(String value)
    {
        return Stream.of(values()).filter(target -> target.name().equalsIgnoreCase(value.trim())).findFirst();
    }
}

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
package io.github.shiftinglabs.shifting.app.review;

import static java.util.Objects.requireNonNull;

/**
 * Output after a requested offset.
 *
 * @param nextOffset the offset to request next
 * @param skippedBytes characters between the requested offset and {@code text} that are no longer held
 * @param complete the run's record is final and nothing follows {@code nextOffset}
 */
public record LocalRunOutputChunk(String text, long nextOffset, long skippedBytes, boolean complete)
{
    public LocalRunOutputChunk
    {
        requireNonNull(text, "text is null");
    }
}

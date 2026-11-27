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

import com.google.common.collect.ImmutableList;

import java.util.List;

import static io.github.shiftinglabs.shifting.app.review.WorkingCopyFiles.fingerprint;
import static java.util.Objects.requireNonNull;

/**
 * The source a run starts against.
 *
 * @param localPaths uncommitted or working-copy-only paths, sorted
 */
public record WorkingCopySource(String head, List<String> localPaths, String fingerprint)
{
    public WorkingCopySource
    {
        requireNonNull(head, "head is null");
        localPaths = ImmutableList.copyOf(localPaths);
        requireNonNull(fingerprint, "fingerprint is null");
    }
}

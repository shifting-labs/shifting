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
package io.github.shiftinglabs.shifting.app.memory;

import java.util.List;

import static java.util.Objects.requireNonNull;

/** The areas of a repository where the user is growing now; growth and the focus profile are counted above this package. */
public interface GrowingAreas
{
    /** Each area of the repository the user is growing in, the largest share of their recent work first. */
    List<Growing> of(String repository);

    /**
     * An area the user is growing in.
     *
     * @param folder the area's folder, such as plugin/storage
     * @param how its level and trend in words, such as "Contributor, rising"
     */
    record Growing(String folder, String how)
    {
        public Growing
        {
            requireNonNull(folder, "folder is null");
            requireNonNull(how, "how is null");
        }
    }
}

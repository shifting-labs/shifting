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

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkSha;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * A turn's working files frozen as Git trees when it started and when it ended, and the files that changed between them. No commit or
 * ref names the trees, so Git may prune them after a few weeks; the files and their counts stay.
 */
public record TurnSnapshot(String turnId, String taskId, String startTree, Optional<String> endTree, List<File> files, int fileCount)
{
    public static final int FILES = 200;

    public TurnSnapshot
    {
        checkText(turnId, "turnId");
        checkText(taskId, "taskId");
        checkSha(startTree, "startTree");
        requireNonNull(endTree, "endTree is null");
        endTree.ifPresent(tree -> checkSha(tree, "endTree"));
        files = ImmutableList.copyOf(files);
        checkArgument(files.size() <= FILES && fileCount >= files.size(), "files exceed their bounds");
    }

    public static TurnSnapshot started(String turnId, String taskId, String tree)
    {
        return new TurnSnapshot(turnId, taskId, tree, Optional.empty(), ImmutableList.of(), 0);
    }

    public TurnSnapshot ended(String tree, List<File> changed)
    {
        return new TurnSnapshot(turnId, taskId, startTree, Optional.of(tree), changed.subList(0, Math.min(changed.size(), FILES)), changed.size());
    }

    /** A changed file's repository path and its added and removed lines; a binary file counts neither. */
    public record File(String path, int added, int removed)
    {
        public File
        {
            checkText(path, "path");
            checkArgument(added >= 0 && removed >= 0, "line counts are negative");
        }
    }
}

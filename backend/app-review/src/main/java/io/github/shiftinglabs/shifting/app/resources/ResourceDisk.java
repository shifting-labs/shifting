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
package io.github.shiftinglabs.shifting.app.resources;

import com.google.common.collect.ImmutableList;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Disk Shifting's backend holds, in bytes, as measured so far.
 *
 * @param measuring whether a measuring pass is still running; its numbers fill in as it goes
 * @param measuredAt when the last complete pass ended
 * @param tasks each task with something on disk
 * @param repositoryBytes the watched repositories' clones
 * @param databaseBytes the database and its journal
 * @param appDataBytes the rest of the backend's data: agent state, assistant and artifact files
 * @param oldFolders workspace folders an older database left
 * @param oldFolderBytes their size
 * @param freeBytes free space on the workspaces' volume
 * @param volumeBytes that volume's size
 */
public record ResourceDisk(boolean measuring, Optional<Instant> measuredAt, List<TaskDisk> tasks, long repositoryBytes, long databaseBytes, long appDataBytes,
        int oldFolders, long oldFolderBytes, long freeBytes, long volumeBytes)
{
    public ResourceDisk
    {
        requireNonNull(measuredAt, "measuredAt is null");
        tasks = ImmutableList.copyOf(tasks);
    }
}

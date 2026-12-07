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

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * Disk one task holds, in bytes.
 *
 * @param taskId the task
 * @param worktreeBytes its own worktree, build output included; a borrowed worktree counts on its owner
 * @param buildBytes the part of the worktree Git ignores: build output, installed packages and caches
 * @param editorBytes its editor profile for the editor build in use
 * @param staleEditorBytes its editor profiles left by earlier editor builds
 * @param clearableEditorBytes what clearing editor data would free: stale profiles, logs, caches and Java indexes; 0 while its editor runs
 * @param runtimeBytes its transcript, attachments and other files the agent keeps
 */
public record TaskDisk(String taskId, long worktreeBytes, long buildBytes, long editorBytes, long staleEditorBytes, long clearableEditorBytes, long runtimeBytes)
{
    public TaskDisk
    {
        requireNonNull(taskId, "taskId is null");
        checkArgument(worktreeBytes >= 0 && buildBytes >= 0 && editorBytes >= 0 && staleEditorBytes >= 0 && clearableEditorBytes >= 0 && runtimeBytes >= 0,
                "sizes must not be negative");
    }
}

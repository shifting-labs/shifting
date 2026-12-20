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
package io.github.shiftinglabs.shifting.app.agent;

import java.util.Locale;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;

/** Where an attached file went in a task's worktree, relative to it, and its size. */
public record SavedTaskFile(String path, long bytes)
{
    public SavedTaskFile
    {
        checkText(path, "path");
        checkArgument(bytes >= 0, "bytes is negative");
    }

    /**
     * The line that tells the agent where a file the user picked went. A twin of uploadLine in pageBlocks.ts, which shows it as a chip;
     * change them together.
     */
    public String line(String title)
    {
        String size = bytes >= 1024 * 1024 ? String.format(Locale.ENGLISH, "%.1f MB", bytes / 1024.0 / 1024) : Math.max(1, Math.round(bytes / 1024.0)) + " KB";
        return "File “" + title.replaceAll("[“”\\s]+", " ").strip() + "”, saved as " + path + " (" + size + "). Read the parts you need.";
    }
}

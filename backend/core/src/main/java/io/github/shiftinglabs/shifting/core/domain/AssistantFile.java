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

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * A file the user added to a message, kept in its conversation's folder for as long as the conversation.
 *
 * @param path where it is in that folder, and in the folder of a new task it goes to
 * @param title its own name on the user's Mac
 * @param picture a picture's media type, which the model sees; empty for any other file
 */
public record AssistantFile(String path, String title, Optional<String> picture, long bytes)
{
    public AssistantFile
    {
        checkText(path, "path");
        checkText(title, "title", 255);
        requireNonNull(picture, "picture is null");
        checkArgument(bytes >= 0, "bytes is negative");
    }
}

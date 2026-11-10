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
package com.bytequay.app.process;

import com.bytequay.agent.core.LaunchOwnerKind;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * The owner of one supervised process: its role, saved with the launch, and an identifier the owner maps back to a task.
 *
 * @param kind runtime role that owns the process
 * @param id owner identifier that carries no prompt text or credential
 */
public record ProcessOwner(LaunchOwnerKind kind, String id)
{
    public ProcessOwner
    {
        requireNonNull(kind, "kind is null");
        requireNonNull(id, "id is null");
        checkArgument(!id.isBlank(), "id is blank");
        checkArgument(id.length() <= 200, "id is too long");
    }
}

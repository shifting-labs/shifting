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
package io.github.shiftinglabs.shifting.app.guide;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static java.util.Objects.requireNonNull;

public record GuideMoment(String scene, String cue, double progress, Optional<String> selected, Optional<String> source, Optional<Integer> line, Optional<String> choice)
{
    public GuideMoment
    {
        GuideScene.identifier(scene);
        GuideScene.identifier(cue);
        checkArgument(progress >= 0 && progress <= 1, "Expected progress from 0 to 1");
        checkOptionalText(selected, "selected", 48);
        checkOptionalText(source, "source", 48);
        requireNonNull(line, "line is null");
        checkArgument(line.isEmpty() || source.isPresent(), "Select a source for this line");
        checkOptionalText(choice, "choice", 48);
    }
}

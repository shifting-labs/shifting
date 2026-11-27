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
package io.github.shiftinglabs.shifting.app.web;

import io.github.shiftinglabs.shifting.app.artifact.ArtifactView;
import io.github.shiftinglabs.shifting.app.story.StoryDrafter;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api")
public class StoryController
{
    private final StoryDrafter stories;

    public StoryController(StoryDrafter stories)
    {
        this.stories = requireNonNull(stories, "stories is null");
    }

    /** Drafts one story page from finished items the user picked, and says where it is kept; the page is written before this answers. */
    @PostMapping("/stories")
    public Made make(@RequestBody MakeRequest request)
    {
        ArtifactView view = stories.pick(request.subjects())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "None of these items belongs to a watched repository, where a story is kept"));
        return new Made(view.artifact().workspaceId(), view.artifact().id());
    }

    /**
     * @param subjects the finished items, the leading one first, such as "owner/repo#12", "task:{id}" or "work:{id}"
     */
    public record MakeRequest(List<String> subjects)
    {
        public MakeRequest
        {
            checkArgument(subjects != null, "subjects are required");
        }
    }

    public record Made(String workspaceId, String artifactId) {}
}

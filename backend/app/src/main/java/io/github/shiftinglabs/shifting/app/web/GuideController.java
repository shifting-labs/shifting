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

import io.github.shiftinglabs.shifting.app.guide.GuideLesson.Note;
import io.github.shiftinglabs.shifting.app.guide.GuideMoment;
import io.github.shiftinglabs.shifting.app.guide.GuideRequest;
import io.github.shiftinglabs.shifting.app.guide.GuideService;
import io.github.shiftinglabs.shifting.app.guide.GuideService.Subject;
import io.github.shiftinglabs.shifting.app.guide.GuideView;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/guides")
public class GuideController
{
    private final GuideService guides;

    public GuideController(GuideService guides)
    {
        this.guides = requireNonNull(guides, "guides is null");
    }

    @ModelAttribute
    Subject subject(@PathVariable String workspaceId, @RequestParam String repo, @RequestParam int number, @RequestParam String head)
    {
        return new Subject(workspaceId, repo, number, head);
    }

    @GetMapping
    public GuideView view(@ModelAttribute(binding = false) Subject subject)
    {
        return guides.view(subject);
    }

    @PostMapping
    public GuideView start(@ModelAttribute(binding = false) Subject subject, @RequestBody GuideRequest request)
    {
        return guides.start(subject, request);
    }

    @DeleteMapping
    public GuideView stop(@ModelAttribute(binding = false) Subject subject, @RequestParam UUID requestId)
    {
        return guides.stop(subject, requestId);
    }

    @PutMapping
    public GuideView save(@ModelAttribute(binding = false) Subject subject, @RequestBody Recall request)
    {
        return guides.remember(subject, request.version(), request.recall(), request.moment(), request.notes());
    }

    public record Recall(long version, String recall, Optional<GuideMoment> moment, Optional<List<Note>> notes) {}
}

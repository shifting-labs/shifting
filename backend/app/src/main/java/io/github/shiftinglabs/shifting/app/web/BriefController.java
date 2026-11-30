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

import io.github.shiftinglabs.shifting.app.brief.BriefRules;
import io.github.shiftinglabs.shifting.app.brief.BriefService;
import io.github.shiftinglabs.shifting.app.brief.BriefView;
import io.github.shiftinglabs.shifting.core.domain.ArtifactBrief;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;
import java.util.OptionalInt;

import static java.util.Objects.requireNonNull;

/** The brief of a pull request or of a development task's work, kept with its repository's Artifacts, and the user's rules it is judged by. */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}/artifacts/briefs")
public class BriefController
{
    private final BriefService briefs;
    private final BriefRules rules;

    public BriefController(BriefService briefs, BriefRules rules)
    {
        this.briefs = requireNonNull(briefs, "briefs is null");
        this.rules = requireNonNull(rules, "rules is null");
    }

    @GetMapping
    public BriefView view(@PathVariable String workspaceId, @RequestParam Optional<String> task, @RequestParam Optional<String> repo, @RequestParam Optional<Integer> number)
    {
        return briefs.view(workspaceId, new Subject(task, repo, number).work());
    }

    /** Starts writing the brief and answers at once; the page arrives on a later read. */
    @PostMapping
    public BriefView write(@PathVariable String workspaceId, @RequestBody Subject request)
    {
        return briefs.write(workspaceId, request.work());
    }

    /**
     * What to brief: a development task, a pull request, or both once the task has opened one.
     *
     * @param task the development task's id
     * @param repo the pull request's repository, such as "owner/repo", given with {@code number}
     */
    public record Subject(Optional<String> task, Optional<String> repo, Optional<Integer> number)
    {
        public Subject
        {
            requireNonNull(task, "task is null");
            requireNonNull(repo, "repo is null");
            requireNonNull(number, "number is null");
        }

        ArtifactBrief work()
        {
            return new ArtifactBrief(task, repo, number.map(OptionalInt::of).orElse(OptionalInt.empty()), Optional.empty());
        }
    }

    @GetMapping("/rules")
    public BriefRules.Rules rules(@PathVariable String workspaceId)
    {
        return rules.read(workspaceId);
    }

    @PutMapping("/rules")
    public BriefRules.Rules saveRules(@PathVariable String workspaceId, @RequestBody BriefRules.Rules request)
    {
        return rules.save(workspaceId, request);
    }
}

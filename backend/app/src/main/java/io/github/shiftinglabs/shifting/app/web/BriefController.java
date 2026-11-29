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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** A pull request's brief, kept with its repository's Artifacts, and the user's rules it is judged by. */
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
    public BriefView view(@PathVariable String workspaceId, @RequestParam String repo, @RequestParam int number)
    {
        return briefs.view(workspaceId, repo, number);
    }

    /** Starts writing the brief and answers at once; the page arrives on a later read. */
    @PostMapping
    public BriefView write(@PathVariable String workspaceId, @RequestBody Subject request)
    {
        return briefs.write(workspaceId, request.repo(), request.number());
    }

    public record Subject(String repo, int number)
    {
        public Subject
        {
            checkArgument(repo != null && !repo.isBlank(), "repo is required");
            checkArgument(number > 0, "number is not positive");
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

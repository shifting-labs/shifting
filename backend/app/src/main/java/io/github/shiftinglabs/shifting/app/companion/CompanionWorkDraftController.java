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
package io.github.shiftinglabs.shifting.app.companion;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static java.util.Objects.requireNonNull;

/** What a phone reads while it drafts new work: the draft, and for a Jira ticket the sites and a project's work types. */
@RestController
@RequestMapping("/agent/companion")
public class CompanionWorkDraftController
{
    private final CompanionPairingService pairing;
    private final CompanionWorkDrafts drafts;

    public CompanionWorkDraftController(CompanionPairingService pairing, CompanionWorkDrafts drafts)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.drafts = requireNonNull(drafts, "drafts is null");
    }

    @GetMapping("/work-drafts/{conversationID}")
    public CompanionReadContract.WorkDraft draft(@PathVariable("conversationID") String conversationId)
    {
        pairing.requirePaired();
        return drafts.read(CompanionRequestContract.uuid(conversationId));
    }

    @GetMapping("/jira-sites")
    public CompanionReadContract.JiraSites sites()
    {
        pairing.requirePaired();
        return drafts.sites();
    }

    @GetMapping("/jira-types")
    public CompanionReadContract.JiraTypes types(@RequestParam("connectionID") String connectionId, @RequestParam("cloudID") String cloudId,
            @RequestParam String project)
    {
        pairing.requirePaired();
        return drafts.types(connectionId, cloudId, project);
    }
}

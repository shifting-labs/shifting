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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactRow;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactService;
import io.github.shiftinglabs.shifting.app.artifact.ArtifactView;
import io.github.shiftinglabs.shifting.app.web.agent.AgentHttpModels;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.ArtifactOffer;
import io.github.shiftinglabs.shifting.core.domain.ArtifactPage;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/artifacts")
public class ArtifactController
{
    private final ArtifactService artifacts;

    public ArtifactController(ArtifactService artifacts)
    {
        this.artifacts = requireNonNull(artifacts, "artifacts is null");
    }

    @GetMapping
    public List<ArtifactRow> list(@PathVariable String workspaceId)
    {
        return artifacts.list(workspaceId);
    }

    @PostMapping
    public View start(@PathVariable String workspaceId, @RequestBody Message request)
    {
        return response(artifacts.start(workspaceId, request.text()));
    }

    @GetMapping("/{artifactId}")
    public View view(@PathVariable String workspaceId, @PathVariable String artifactId)
    {
        return response(artifacts.view(workspaceId, artifactId));
    }

    private static View response(ArtifactView view)
    {
        return new View(view.artifact(), view.offers(), view.pages(), view.questions().stream().map(question -> question.id().toString()).collect(toImmutableList()),
                view.questions().stream().map(AgentHttpModels::pendingApproval).collect(toImmutableList()));
    }

    public record View(Artifact artifact, List<ArtifactOffer> offers, List<ArtifactPage> pages, List<String> questions,
            List<AgentHttpModels.PendingApprovalResponse> pendingApprovals) {}

    /** A bounded conversation window; without a cursor, the latest events. */
    @GetMapping("/{artifactId}/events")
    public AgentHttpModels.HistoryResponse events(@PathVariable String workspaceId, @PathVariable String artifactId,
            @RequestParam Optional<Long> before, @RequestParam Optional<Long> after)
    {
        return AgentHttpModels.history(artifacts.events(workspaceId, artifactId,
                before.map(OptionalLong::of).orElse(OptionalLong.empty()), after.map(OptionalLong::of).orElse(OptionalLong.empty())));
    }

    @PostMapping("/{artifactId}/messages")
    public View send(@PathVariable String workspaceId, @PathVariable String artifactId, @RequestBody Message request)
    {
        return response(artifacts.send(workspaceId, artifactId, request.text()));
    }

    public record Message(String text) {}

    @PostMapping("/{artifactId}/offers/{offerId}")
    public View answerOffer(@PathVariable String workspaceId, @PathVariable String artifactId, @PathVariable String offerId, @RequestBody OfferAnswer request)
    {
        return response(artifacts.answerOffer(workspaceId, artifactId, offerId, request.accept()));
    }

    public record OfferAnswer(boolean accept) {}

    /** Keeps a drafted story, or discards it, which takes it off the conversations. */
    @PutMapping("/{artifactId}/story")
    public View decideStory(@PathVariable String workspaceId, @PathVariable String artifactId, @RequestBody StoryDecision request)
    {
        return response(artifacts.decideStory(workspaceId, artifactId, request.keep()));
    }

    public record StoryDecision(boolean keep) {}

    /** Answers a question the agent asked with choices, as a task's question card does. */
    @PostMapping("/{artifactId}/questions/{approvalId}")
    public View answerQuestion(@PathVariable String workspaceId, @PathVariable String artifactId, @PathVariable String approvalId,
            @RequestBody QuestionAnswer request)
    {
        artifacts.answerQuestion(workspaceId, artifactId, approvalId, request.allow(), request.answers().orElse(ImmutableMap.of()));
        return response(artifacts.view(workspaceId, artifactId));
    }

    /**
     * The user's answer to a question.
     *
     * @param answers the chosen option for each question, keyed by the question's text
     */
    public record QuestionAnswer(boolean allow, Optional<Map<String, String>> answers) {}

    @PostMapping("/{artifactId}/stop")
    public void stop(@PathVariable String workspaceId, @PathVariable String artifactId)
    {
        artifacts.stop(workspaceId, artifactId);
    }

    @GetMapping("/{artifactId}/pages/{pageId}")
    public Page page(@PathVariable String workspaceId, @PathVariable String artifactId, @PathVariable String pageId)
    {
        return artifacts.pageHtml(workspaceId, artifactId, pageId).map(Page::new)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This page no longer exists"));
    }

    public record Page(String html) {}
}

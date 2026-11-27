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
package io.github.shiftinglabs.shifting.app.web.cherrypick;

import io.github.shiftinglabs.shifting.app.cherrypick.CherryPickPreviewService;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Read-only preview endpoints.
 *
 * <p>Protected by the desktop session filter, like every other local agent
 * surface.
 */
@RestController
public class CherryPickPreviewController
{
    private final CherryPickPreviewService previewService;

    public CherryPickPreviewController(CherryPickPreviewService previewService)
    {
        this.previewService = requireNonNull(previewService, "previewService is null");
    }

    @PostMapping("/api/workspaces/{workspaceId}/cherry-pick/preview")
    @ResponseStatus(HttpStatus.CREATED)
    public CherryPickPreviewResponse create(@PathVariable String workspaceId, @RequestBody CherryPickPreviewRequest request)
    {
        return CherryPickPreviewResponse.of(previewService.preview(
                workspaceId, Optional.ofNullable(request.sourceRemote()), request.sourceBaseRef(), request.sourceTipRef(), request.targetBranch()));
    }

    @PostMapping("/api/workspaces/{workspaceId}/cherry-pick/preview-pull-request")
    @ResponseStatus(HttpStatus.CREATED)
    public CherryPickPreviewResponse createFromPullRequest(@PathVariable String workspaceId, @RequestBody CherryPickPullRequestPreviewRequest request)
    {
        if (request.owner() == null || request.owner().isBlank() || request.repo() == null || request.repo().isBlank() || request.number() <= 0
                || request.targetBranch() == null || request.targetBranch().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a pull request and a target branch");
        }
        return CherryPickPreviewResponse.of(previewService.previewPullRequest(
                workspaceId, Optional.ofNullable(request.sourceRemote()), PullRequestRef.of(request.owner(), request.repo(), request.number()), request.targetBranch()));
    }
}

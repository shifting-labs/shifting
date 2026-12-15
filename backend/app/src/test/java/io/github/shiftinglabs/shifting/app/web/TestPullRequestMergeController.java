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

import io.github.shiftinglabs.shifting.app.service.pr.ManualMergeQueue;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRoute;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestPullRequestMergeController
{
    private final ManualMergeQueue merges = mock(ManualMergeQueue.class);
    private final MockMvc mvc = standaloneSetup(new PullRequestMergeController(merges)).setCustomArgumentResolvers(new PullRequestRouteResolver()).build();

    @Test
    void distinguishesLocalAndHostSchedulingAndKeepsTheSelectedRoute()
            throws Exception
    {
        when(merges.merge(PullRequestRoute.account(3), "owner/repo", 7, 12, "when-ready", "head")).thenReturn(Optional.of(MergeResult.autoMergeEnabled("Accepted")));
        mvc.perform(post("/prs/merge").queryParam("repo", "owner/repo").queryParam("number", "7").queryParam("id", "12")
                        .queryParam("strategy", "when-ready").queryParam("headSha", "head").queryParam("accountId", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autoMergeEnabled").value(true))
                .andExpect(jsonPath("$.localQueued").value(false));

        mvc.perform(post("/prs/merge").queryParam("repo", "owner/repo").queryParam("number", "7").queryParam("id", "12")
                        .queryParam("strategy", "when-ready").queryParam("headSha", "head").queryParam("workspaceId", "workspace"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merged").value(false))
                .andExpect(jsonPath("$.queued").value(false))
                .andExpect(jsonPath("$.autoMergeEnabled").value(false))
                .andExpect(jsonPath("$.localQueued").value(true));
        verify(merges).merge(PullRequestRoute.of("workspace", null), "owner/repo", 7, 12, "when-ready", "head");
    }

    @Test
    void removesFromMergeQueueOnlyThroughTheWriteEndpoint()
            throws Exception
    {
        mvc.perform(get("/prs/merge-queue").queryParam("repo", "owner/repo").queryParam("number", "7"))
                .andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(merges);
        mvc.perform(delete("/prs/merge-queue").queryParam("repo", "owner/repo").queryParam("number", "7"))
                .andExpect(status().isNoContent());

        verify(merges).removeFromMergeQueue(PullRequestRoute.of(null, null), "owner/repo", 7, false);
        mvc.perform(delete("/prs/merge-queue").queryParam("repo", "owner/repo").queryParam("number", "7").queryParam("autoMerge", "true"))
                .andExpect(status().isNoContent());

        verify(merges).removeFromMergeQueue(PullRequestRoute.of(null, null), "owner/repo", 7, true);
    }

    @Test
    void readsAndCancelsOnlyTheLocalRequest()
            throws Exception
    {
        when(merges.status(12)).thenReturn(Optional.of(new ManualMergeQueue.Status("head", ManualMergeQueue.State.WAITING, "Waiting"))).thenReturn(Optional.empty());

        mvc.perform(get("/prs/local-merge").queryParam("id", "12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headSha").value("head"))
                .andExpect(jsonPath("$.state").value("WAITING"))
                .andExpect(jsonPath("$.message").value("Waiting"));
        mvc.perform(delete("/prs/local-merge").queryParam("id", "12").queryParam("headSha", "head")).andExpect(status().isNoContent());
        verify(merges).cancel(12, "head");
        mvc.perform(get("/prs/local-merge").queryParam("id", "12")).andExpect(status().isNoContent());
    }
}

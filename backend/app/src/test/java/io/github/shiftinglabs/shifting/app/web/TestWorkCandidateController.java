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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.workitem.GoalActivity;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemState;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.GoalReferenceReader;
import io.github.shiftinglabs.shifting.app.workitem.WorkDrafts;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCatalog;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCloser;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestWorkCandidateController
{
    @Test
    void searchesStoredItemsForTheAddBox()
            throws Exception
    {
        GoalReferenceReader references = mock(GoalReferenceReader.class);
        Instant now = Instant.parse("2026-09-28T10:00:00Z");
        List<GoalItemView> found = ImmutableList.of(new GoalItemView(GoalItemKind.PULL_REQUEST, "owner/repository#30702", "#30702",
                "Retry Warehouse commits", GoalItemState.MERGED, "Merged", false, Optional.of("https://github.com/owner/repository/pull/30702"),
                Optional.of(new GoalActivity("#30702 merged", now)), Optional.empty(), Optional.empty()));
        when(references.candidates("workspace", "retry")).thenReturn(found);
        when(references.linkCandidates("retry")).thenReturn(found);
        MockMvc mvc = standaloneSetup(new WorkCandidateController(references, mock(WorkItemCloser.class), mock(WorkItemCatalog.class), mock(WorkDrafts.class))).build();
        mvc.perform(get("/api/workspaces/workspace/goals/candidates").param("q", "retry"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].key").value("owner/repository#30702"))
                .andExpect(jsonPath("$[0].addedAt").value(nullValue()));
        mvc.perform(get("/api/work-items/link-candidates").param("q", "retry"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].key").value("owner/repository#30702"));
    }
}

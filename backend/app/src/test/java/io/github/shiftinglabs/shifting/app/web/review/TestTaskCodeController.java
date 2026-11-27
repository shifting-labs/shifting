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
package io.github.shiftinglabs.shifting.app.web.review;

import com.fasterxml.jackson.databind.SerializationFeature;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.review.LocalRunOutputChunk;
import io.github.shiftinglabs.shifting.app.review.LocalRunService;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService.ChangeScope;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService.Changes;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService.CodeFileEntry;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService.CodeFiles;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService.CodeSource;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService.TerminalLaunch;
import io.github.shiftinglabs.shifting.app.review.TaskCodeHost;
import io.github.shiftinglabs.shifting.app.web.GlobalExceptionHandler;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.review.LocalRun;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.review.ReviewNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestTaskCodeController
{
    private static final String HEAD = "0123456789abcdef0123456789abcdef01234567";
    private static final String BASE = "/agent/tasks/task-1/code";
    private static final TaskCodeHost HOST = new TaskCodeHost("workspace-1", "task-1");

    private final ReviewCodeService code = mock(ReviewCodeService.class);
    private final LocalRunService localRuns = mock(LocalRunService.class);
    private final MockMvc mvc = standaloneSetup(new TaskCodeController(code, localRuns))
            .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json()
                    .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                    .build()))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void readsTheTaskWorkingCopyWithTheReviewRouteShapes()
            throws Exception
    {
        when(code.files(HOST)).thenReturn(new CodeFiles(CodeSource.WORKING_COPY, HEAD, Optional.of("fingerprint"), Optional.empty(), false, false, ImmutableList.of(
                new CodeFileEntry("src/main/java/Code.java", true, false, false, true))));
        when(code.terminal(HOST)).thenReturn(new TerminalLaunch(Path.of("/managed/worktrees/task-1"), Optional.of(Path.of("/profiles/work"))));

        mvc.perform(withWorkspace(get(BASE + "/files")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"source": "WORKING_COPY", "revision": "%s", "sourceFingerprint": "fingerprint", "targetRevision": null, "savedExperiment": false, "truncated": false,
                         "files": [{"path": "src/main/java/Code.java", "changedInPr": true, "addedInPr": false, "onlyInWorkingCopy": false, "uncommitted": true}]}
                        """.formatted(HEAD), JsonCompareMode.STRICT));
        mvc.perform(withWorkspace(post(BASE + "/terminal")))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"workingDirectory\": \"/managed/worktrees/task-1\", \"claudeConfigDirectory\": \"/profiles/work\"}", JsonCompareMode.STRICT));
    }

    @Test
    void readsLocalChangesWithoutPullRequestParameters()
            throws Exception
    {
        when(code.changes(HOST, ChangeScope.UNCOMMITTED, Optional.empty(), Optional.empty(), Optional.empty()))
                .thenReturn(new Changes("task-branch", HEAD, HEAD, "Task starting commit", ChangeScope.UNCOMMITTED, Optional.empty(), Optional.of("fingerprint"),
                        ImmutableList.of(), ImmutableList.of(new DiffFile("new.txt", "added", 1, 0, "@@ -0,0 +1 @@\n+new")),
                        ImmutableList.of(), ImmutableList.of(), ImmutableList.of("new.txt"), false));
        mvc.perform(withWorkspace(get(BASE + "/changes")).param("scope", "UNCOMMITTED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headSha").value(HEAD))
                .andExpect(jsonPath("$.untracked[0]").value("new.txt"))
                .andExpect(jsonPath("$.files[0].filename").value("new.txt"))
                .andExpect(jsonPath("$.selectedCommit").isEmpty());
        mvc.perform(withWorkspace(get(BASE + "/changes")).param("scope", "UNKNOWN")).andExpect(status().isBadRequest());
    }

    @Test
    void listsAndStopsTaskRunsAndReadsOutput()
            throws Exception
    {
        LocalRun run = new LocalRun("run-1", "task-1", "workspace-1", 1, LocalRun.Initiator.USER, LocalRun.Scope.CLASS, Optional.of("src/test/java/TestCode.java"),
                Optional.of("TestCode"), Optional.empty(), Optional.empty(), "./mvnw -B -Dtest=TestCode -Dsurefire.failIfNoSpecifiedTests=false test", Optional.of(HEAD),
                ImmutableList.of(), Optional.of("fingerprint"), LocalRun.Status.RUNNING, Instant.parse("2026-09-15T10:00:00.123Z"), Optional.empty(), OptionalInt.empty(),
                Optional.empty(), false, OptionalLong.empty(), ImmutableList.of(), Optional.empty(), Optional.of("launch-1"), false, 0);
        when(localRuns.list(HOST)).thenReturn(ImmutableList.of(run));
        when(localRuns.stop(HOST, "run-1")).thenReturn(run);
        when(localRuns.output(HOST, "run-1", 5)).thenReturn(new LocalRunOutputChunk("tail", 9, 0, false));

        mvc.perform(withWorkspace(get(BASE + "/runs")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runs[0].id").value("run-1"))
                .andExpect(jsonPath("$.runs[0].ordinal").value(1));
        mvc.perform(withWorkspace(post(BASE + "/runs/run-1/stop"))).andExpect(status().isOk());
        mvc.perform(withWorkspace(get(BASE + "/runs/run-1/output")).param("after", "5"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"text\": \"tail\", \"nextOffset\": 9, \"skippedBytes\": 0, \"complete\": false}", JsonCompareMode.STRICT));
    }

    @Test
    void refusesAFileReadFromAnEarlierListingRevision()
            throws Exception
    {
        when(code.file(HOST, "TestCode.java", Optional.of(HEAD)))
                .thenThrow(new ReviewConflictException("The working copy revision changed; refresh the file list before reading this file"));

        mvc.perform(withWorkspace(get(BASE + "/file")).param("path", "TestCode.java").param("expectedRevision", HEAD))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The working copy revision changed; refresh the file list before reading this file"));
    }

    @Test
    void mapsAWorkspaceTheTaskDoesNotOwnAndARemovedWorktree()
            throws Exception
    {
        TaskCodeHost other = new TaskCodeHost("other", "task-1");
        when(code.files(other)).thenThrow(new ReviewNotFoundException("Task does not belong to this workspace"));
        when(localRuns.list(other)).thenThrow(new ReviewNotFoundException("Task does not belong to this workspace"));
        when(code.file(any(TaskCodeHost.class), any(), any())).thenThrow(new ReviewConflictException("The task's worktree was removed"));

        mvc.perform(get(BASE + "/files").param("workspaceId", "other")).andExpect(status().isNotFound());
        mvc.perform(get(BASE + "/runs").param("workspaceId", "other")).andExpect(status().isNotFound());
        mvc.perform(withWorkspace(get(BASE + "/file")).param("path", "README.md"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The task's worktree was removed"));
        mvc.perform(get(BASE + "/files")).andExpect(status().isBadRequest());
    }

    private static MockHttpServletRequestBuilder withWorkspace(MockHttpServletRequestBuilder request)
    {
        return request.param("workspaceId", HOST.workspaceId());
    }
}

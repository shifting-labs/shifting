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
package io.github.shiftinglabs.shifting.app.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.codej.AgentException;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskNames;
import io.github.shiftinglabs.shifting.agent.core.TaskResources;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.service.settings.AgentSkillService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestTaskNamingService
{
    private static final String RESULT = """
            {"title":"Fix duplicate table samples","branch":"fix-duplicate-table-samples"}
            """;
    private static final AgentTaskDefaults DEFAULTS = new AgentTaskDefaults(Optional.of("model-a"), Optional.of("high"), AgentPermissionPolicy.AUTO);

    @TempDir
    private Path temporaryDirectory;

    private AgentResourceService resources;
    private FakeTextAgent agent;
    private TaskNamingService service;

    @BeforeEach
    void setUp()
    {
        resources = mock(AgentResourceService.class);
        agent = new FakeTextAgent(resources);
        when(resources.allocate(any())).thenReturn(new TaskResources(temporaryDirectory, temporaryDirectory.resolve("events.jsonl"),
                temporaryDirectory.resolve("blobs"), temporaryDirectory.resolve("provider")));
        AgentSkillService skills = mock(AgentSkillService.class);
        when(skills.instructions()).thenReturn("Common instructions");
        service = new TaskNamingService(new TextOnlyHelper(agent.agents), skills);
    }

    @Test
    void namesTheWholeRequestInAnIsolatedTextOnlySession()
            throws Exception
    {
        agent.answering(RESULT);
        String request = "Develop the following GitHub issue\n" + "Boilerplate ".repeat(200)
                + "\nIssue #4012: Sampling emits duplicate rows. Please fix duplicate table samples.\n\t\"quoted\"";
        assertThat(service.generate(AgentLaneId.CODEX_CLI, DEFAULTS, request))
                .contains(new TaskNames("Fix duplicate table samples", "fix-duplicate-table-samples"));

        verify(agent.agents).require(AgentLaneId.CODEX_CLI);
        assertThat(agent.options().access()).isEqualTo(Access.TOOLS_ONLY);
        assertThat(agent.options().tools()).isEmpty();
        assertThat(agent.options().workingDirectory()).isEqualTo(temporaryDirectory.resolve("text-only-worktree"));
        assertThat(agent.options().model()).contains("model-a");
        assertThat(agent.options().effort()).contains("high");
        assertThat(agent.options().instructions()).contains("Common instructions");
        assertThat(agent.turnOptions().timeLimit()).contains(Duration.ofSeconds(45));
        String prompt = agent.input().text();
        assertThat(prompt).contains("Infer the intended change", "Read the issue body for intent", "No username");
        assertThat(prompt).contains("direct action", "fix-iceberg-compaction", "fix-connector-icks-todo", "close-connector-icks-issue",
                "find-iceberg-issue", "Do not invent a specific defect", "Omit search filters", "Omit issue/ticket numbers");
        String encoded = prompt.substring(prompt.indexOf("Request and context as a JSON string:\n") + "Request and context as a JSON string:\n".length());
        assertThat(new ObjectMapper().readValue(encoded, String.class)).isEqualTo(request);
        verify(agent.session).close();
        ArgumentCaptor<TaskId> scratch = ArgumentCaptor.forClass(TaskId.class);
        verify(resources).allocate(scratch.capture());
        verify(resources).delete(scratch.getValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"title\":\"Fix samples\",\"branch\":\"refs/heads/main\"}",
            "{\"title\":\"Fix samples\",\"branch\":\"fix--samples\"}",
            "{\"title\":\"Fix samples\",\"branch\":\"fix-samples-that-keep-duplicating-across-all-the-table-sample-retries\"}",
            "{\"title\":\"Fix samples\"}",
            "{\"title\":\"Fix samples\",\"branch\":42}",
            "{\"title\":\"Fix samples\",\"branch\":\"\"}",
            "{\"title\":\"\",\"branch\":\"fix-samples\"}",
            "```json\n{\"title\":\"Fix samples\",\"branch\":\"fix-samples\"}\n```",
            "null",
            ""
    })
    void rejectsMalformedNamesInsteadOfSilentlyTruncatingOrUsingUnsafeBranches(String response)
    {
        agent.answering(response);
        assertThat(service.generate(AgentLaneId.CODEX_CLI, DEFAULTS, "Fix samples")).isEmpty();
        verify(agent.session).close();
        verify(resources).delete(any());
    }

    @Test
    void failedNamingLeavesTheCallerToChooseAFallback()
    {
        agent.failing("unavailable");
        assertThat(service.generate(AgentLaneId.CODEX_CLI, DEFAULTS, "Fix samples")).isEmpty();
        verify(agent.session).close();
        verify(resources).delete(any());
    }

    @Test
    void retainsScratchAndRejectsResultWhenShutdownCannotBeVerified()
    {
        agent.answering(RESULT);
        doThrow(new AgentException("still running")).when(agent.session).close();
        assertThat(service.generate(AgentLaneId.CODEX_CLI, DEFAULTS, "Fix samples")).isEmpty();
        verify(resources, never()).delete(any());
    }
}

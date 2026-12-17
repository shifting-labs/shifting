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
package io.github.shiftinglabs.shifting.app.jira;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.shifting.agent.core.impl.FakeAgent;
import io.github.shiftinglabs.shifting.agent.core.impl.FileAgentResourceService;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneFixtures;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class TestJiraAttachmentReader
{
    private final ModelSettingsService models = mock(ModelSettingsService.class);

    @Test
    void logsUseTheirContentAndBinaryIsNotReportedAsText()
    {
        LaneAgents lanes = mock(LaneAgents.class);
        var reader = new JiraAttachmentReader(lanes, models);
        var log = file("build.log", "application/octet-stream", "start\nfailed Δ".getBytes(UTF_8));
        assertThat(reader.read(log, AgentLaneId.CODEX_CLI, Optional.empty(), Optional.empty())).isEqualTo("start\nfailed Δ");
        var binary = file("bytes", "application/octet-stream", new byte[] {0, 1});
        assertThatThrownBy(() -> reader.read(binary, AgentLaneId.CODEX_CLI, Optional.empty(), Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(lanes, models);
    }

    @Test
    void aToolFreeTurnOnTheChosenModelGetsTheVerifiedImageAndReleasesIt(@TempDir Path folder)
    {
        var screenshot = file("screen.png", "image/png", Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="));
        var properties = new AgentProperties(folder, Duration.ZERO, "", "codex", folder.resolve("codex-home"), "claude", folder.resolve("claude-home"));
        var agent = new FakeAgent("claude");
        var path = new AtomicReference<Path>();
        agent.onStart(turn -> {
            path.set(turn.input().attachments().getFirst().file());
            assertThat(path.get()).hasBinaryContent(screenshot.bytes());
            assertThat(turn.session().options().tools()).isEmpty();
            assertThat(turn.session().options().access()).isEqualTo(Access.TOOLS_ONLY);
            assertThat(turn.session().options().model()).contains("vision");
            turn.complete("An error dialog");
        });
        AgentLaneId lane = AgentLaneId.CLAUDE_CLI;
        try (LaneAgents lanes = LaneFixtures.lanes(properties, new FileAgentResourceService(folder), LaneFixtures.lane(lane, agent))) {
            var reader = new JiraAttachmentReader(lanes, models);
            assertThat(reader.read(screenshot, lane, Optional.of("vision"), Optional.empty())).contains("An error dialog");
            verify(models).requireImageInput(lane, Optional.of("vision"), ImmutableList.of("image/png"));
            assertThat(path.get()).doesNotExist();
        }
    }

    private static JiraDtos.AttachmentContent file(String filename, String type, byte[] bytes)
    {
        return new JiraDtos.AttachmentContent(new JiraDtos.Attachment("7", filename, type, bytes.length), bytes);
    }
}

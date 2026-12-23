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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.codej.AgentException;
import io.github.shiftinglabs.codej.Input;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.StoredAgentAttachment;
import io.github.shiftinglabs.shifting.agent.core.TaskResources;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents.Picture;
import io.github.shiftinglabs.shifting.app.agent.runtime.StoppableTurn;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestTextOnlyHelper
{
    private static final AgentModelSetting MODEL = new AgentModelSetting(AgentModelType.DEVELOPMENT, true, "codex", "Codex", "gpt", "GPT", Optional.empty());

    @TempDir
    private Path temporaryDirectory;

    private final AgentResourceService resources = mock(AgentResourceService.class);
    private final FakeTextAgent agent = new FakeTextAgent(resources);
    private final TextOnlyHelper helper = new TextOnlyHelper(agent.agents);

    @BeforeEach
    void setUp()
            throws Exception
    {
        Path runtime = temporaryDirectory.resolve("runtime");
        Files.createDirectories(runtime.resolve("provider"));
        when(resources.allocate(any())).thenReturn(new TaskResources(runtime, runtime.resolve("events.jsonl"), runtime.resolve("blobs")));
    }

    @Test
    void aShortReadTakesExtraInPlaceOfClaudesMaxAndLeavesEveryOtherEffort()
    {
        assertThat(TextOnlyHelper.readEffort(Optional.of("Max"))).contains("Extra");
        assertThat(ImmutableList.of("Low", "High", "Extra", "max", "ultra")).allSatisfy(effort -> assertThat(TextOnlyHelper.readEffort(Optional.of(effort))).contains(effort));
        assertThat(TextOnlyHelper.readEffort(Optional.empty())).isEmpty();
    }

    @Test
    void aSecondAnswerUnderARunningKeyIsRefused()
            throws Exception
    {
        CompletableFuture<String> answer = CompletableFuture.supplyAsync(() -> helper.answer(MODEL, "Answer slowly", "", "No answer", Duration.ofMinutes(10), "exchange-1"));
        verify(agent.session, timeout(5_000)).start(any(), any(), any());
        assertThatThrownBy(() -> helper.answer(MODEL, "Again", "", "No answer", Duration.ofMinutes(10), "exchange-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("An answer is already running for exchange-1");
        agent.answering("Done");
        assertThat(answer.get(5, TimeUnit.SECONDS)).isEqualTo("Done");
    }

    @Test
    void anAnswerSeesItsPicturesAndCanBeStopped()
            throws Exception
    {
        when(resources.storeAttachment(any())).thenReturn(new StoredAgentAttachment("id", "screen.png", "image/png", 3, 1, 1, Path.of("/scratch/screen.png")));
        StoppableTurn turn = new StoppableTurn();
        CompletableFuture<String> answer = CompletableFuture.supplyAsync(() -> helper.answer(MODEL, "What is wrong?",
                ImmutableList.of(new Picture("screen.png", "image/png", new byte[] {1, 2, 3})), "No answer", Duration.ofMinutes(10), turn));
        verify(agent.session, timeout(5_000)).start(any(), any(), any());
        assertThat(agent.input()).isEqualTo(Input.text("What is wrong?").withAttachment(Path.of("/scratch/screen.png"), "image/png"));

        turn.stop();
        assertThatThrownBy(() -> answer.get(5, TimeUnit.SECONDS)).hasMessageContaining("No answer: cancelled");
        verify(resources).delete(any());
    }

    @Test
    void aTimedOutAnswerStopsTheTurnAndReleasesScratch()
    {
        assertThatThrownBy(() -> helper.answer(MODEL, "Answer slowly", "", "No answer", Duration.ofMillis(10), "timeout"))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("No answer")
                .hasMessageContaining("did not answer in time");
        verify(agent.turn).interrupt();
        verify(agent.session).close();
        verify(resources).delete(any());
    }

    @Test
    void aSessionWhoseProcessMayStillRunKeepsItsScratch()
    {
        agent.answering("SAFE");
        doThrow(new AgentException("The session's process could not be shown to have exited")).when(agent.session).close();
        assertThatThrownBy(() -> helper.answer(MODEL, "Review", "", "No answer", Duration.ofMinutes(1), "unconfirmed"))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("could not be shown to have exited");
        verify(resources, never()).delete(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void taskSelectedAnswersUseTheirRequestedRuntime(boolean extended)
    {
        agent.answering("SAFE");
        AgentLaneId lane = new AgentLaneId("codex");
        Optional<String> model = Optional.of("selected-model");
        Optional<String> effort = Optional.of("high");
        String answer = extended
                ? helper.answer(lane, model, effort, "Review", "Review instructions", "No answer", Duration.ofMinutes(10))
                : helper.answer(lane, model, effort, "Review", "Review instructions", "No answer");
        assertThat(answer).isEqualTo("SAFE");
        verify(agent.agents).require(lane);
        assertThat(agent.options().model()).isEqualTo(model);
        assertThat(agent.options().effort()).isEqualTo(effort);
        assertThat(agent.options().access()).isEqualTo(Access.TOOLS_ONLY);
        assertThat(agent.options().tools()).isEmpty();
        assertThat(agent.options().instructions()).contains("Review instructions");
        assertThat(agent.turnOptions().timeLimit()).contains(extended ? Duration.ofMinutes(10) : Duration.ofSeconds(45));
        verify(agent.session).close();
        verify(resources).delete(any());
    }
}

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
package com.bytequay.app.service.ai;

import com.bytequay.agent.core.AgentResourceService;
import com.bytequay.agent.core.TaskResources;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentUnavailableException;
import com.bytequay.app.service.settings.AgentModelSetting;
import com.bytequay.app.service.settings.AgentModelType;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.codej.AgentException;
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
import java.util.concurrent.CountDownLatch;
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
        when(resources.allocate(any())).thenReturn(new TaskResources(runtime, runtime.resolve("events.jsonl"), runtime.resolve("blobs"), runtime.resolve("provider")));
    }

    @Test
    void cancellingAnAnswerStopsItsTurn()
            throws Exception
    {
        CompletableFuture<String> answer = CompletableFuture.supplyAsync(() -> helper.answer(MODEL, "Answer slowly", "", "No answer", Duration.ofMinutes(10), "exchange-1"));
        verify(agent.session, timeout(5_000)).start(any(), any(), any());
        helper.cancel("someone-else");
        verify(agent.turn, never()).interrupt();
        helper.cancel("exchange-1");
        verify(agent.turn, timeout(5_000)).interrupt();
        assertThatThrownBy(() -> answer.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(AgentUnavailableException.class).hasMessageContaining("No answer");
    }

    @Test
    void anAnswerCancelledBeforeItsTurnStartsIsCancelledAsItStarts()
            throws Exception
    {
        CountDownLatch opening = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        when(agent.agent.startSession(any())).thenAnswer(call -> {
            opening.countDown();
            assertThat(cancelled.await(5, TimeUnit.SECONDS)).isTrue();
            return agent.session;
        });
        CompletableFuture<String> answer = CompletableFuture.supplyAsync(() -> helper.answer(MODEL, "Answer slowly", "", "No answer", Duration.ofMinutes(10), "exchange-1"));
        assertThat(opening.await(5, TimeUnit.SECONDS)).isTrue();
        helper.cancel("exchange-1");
        cancelled.countDown();
        assertThatThrownBy(() -> answer.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(AgentUnavailableException.class);
        verify(agent.turn).interrupt();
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

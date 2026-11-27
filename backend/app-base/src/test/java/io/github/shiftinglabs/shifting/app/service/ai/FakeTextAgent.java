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

import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.Input;
import io.github.shiftinglabs.codej.Session;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.Turn;
import io.github.shiftinglabs.codej.TurnOptions;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneFixtures;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Lane agents whose one session answers its turn as a test says; an interrupt ends the turn interrupted. */
final class FakeTextAgent
{
    /** The real one-turn runners over a stubbed lane. */
    final LaneAgents agents;
    final Agent agent = mock(Agent.class);
    final Session session = mock(Session.class);
    final Turn turn = mock(Turn.class);
    final CompletableFuture<TurnResult> result = new CompletableFuture<>();

    FakeTextAgent(AgentResourceService resources)
    {
        agents = spy(LaneFixtures.lanes(new AgentProperties(Path.of("/unused"), Duration.ZERO, "token", "codex", Path.of("/unused"), "claude", Path.of("/unused")), resources));
        doReturn(agent).when(agents).require(any());
        when(agent.startSession(any())).thenReturn(session);
        when(session.start(any(), any(), any())).thenReturn(turn);
        when(turn.result()).thenReturn(result);
        when(turn.interrupt()).thenAnswer(_ -> {
            result.complete(new TurnResult.Interrupted(Duration.ZERO));
            return result;
        });
    }

    FakeTextAgent answering(String text)
    {
        result.complete(new TurnResult.Completed(text, Usage.NONE, Duration.ofMillis(20)));
        return this;
    }

    FakeTextAgent failing(String message)
    {
        result.complete(new TurnResult.Failed(TurnResult.Failure.PROVIDER_ERROR, message, false, Duration.ZERO));
        return this;
    }

    SessionOptions options()
    {
        ArgumentCaptor<SessionOptions> options = ArgumentCaptor.forClass(SessionOptions.class);
        verify(agent).startSession(options.capture());
        return options.getValue();
    }

    Input input()
    {
        ArgumentCaptor<Input> input = ArgumentCaptor.forClass(Input.class);
        verify(session).start(input.capture(), any(), any());
        return input.getValue();
    }

    TurnOptions turnOptions()
    {
        ArgumentCaptor<TurnOptions> options = ArgumentCaptor.forClass(TurnOptions.class);
        verify(session).start(any(), options.capture(), any());
        return options.getValue();
    }
}

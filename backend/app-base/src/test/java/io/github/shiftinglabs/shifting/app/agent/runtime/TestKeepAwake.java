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
package io.github.shiftinglabs.shifting.app.agent.runtime;

import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentRuntimeRegistry;
import io.github.shiftinglabs.shifting.agent.core.impl.RunningTurn;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;

final class TestKeepAwake
{
    @Test
    void holdsTheMacAwakeOnlyWhileATurnRuns()
    {
        assumeTrue(Files.isExecutable(Path.of("/usr/bin/caffeinate")));
        AgentRuntimeRegistry runtimes = new AgentRuntimeRegistry(mock(AgentTaskStore.class), ignored -> {}, ignored -> false, true);
        KeepAwake keepAwake = new KeepAwake(runtimes);
        TurnId turn = TurnId.random();
        RunningTurn running = mock(RunningTurn.class);
        try {
            keepAwake.follow();
            assertThat(keepAwake.holding()).isFalse();

            runtimes.registerRunning(TaskId.random(), turn, running);
            keepAwake.follow();
            assertThat(keepAwake.holding()).isTrue();

            runtimes.removeRunning(turn, running);
            keepAwake.follow();
            assertThat(keepAwake.holding()).isFalse();
        }
        finally {
            keepAwake.release();
        }
    }
}

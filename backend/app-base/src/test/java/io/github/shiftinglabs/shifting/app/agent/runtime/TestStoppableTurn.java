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

import io.github.shiftinglabs.codej.Turn;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class TestStoppableTurn
{
    @Test
    void stoppingARunningTurnInterruptsItOnce()
    {
        StoppableTurn stoppable = new StoppableTurn();
        Turn turn = mock(Turn.class);

        stoppable.started(turn);
        verify(turn, never()).interrupt();
        stoppable.stop();

        verify(turn, times(1)).interrupt();
        assertThat(stoppable.began()).isTrue();
        assertThat(stoppable.stopped()).isTrue();
    }

    @Test
    void stopRunsItsStepAfterStoppedTurnsTrueAndBeforeTheInterrupt()
    {
        StoppableTurn stoppable = new StoppableTurn();
        Turn turn = mock(Turn.class);
        Runnable beforeInterrupt = mock(Runnable.class);
        stoppable.started(turn);

        stoppable.stop(() -> {
            assertThat(stoppable.stopped()).isTrue();
            beforeInterrupt.run();
        });

        var order = inOrder(beforeInterrupt, turn);
        order.verify(beforeInterrupt).run();
        order.verify(turn).interrupt();
    }

    @Test
    void aTurnStartingAfterStopIsInterruptedOnce()
    {
        StoppableTurn stoppable = new StoppableTurn();
        Turn turn = mock(Turn.class);

        stoppable.stop();
        assertThat(stoppable.began()).isFalse();
        stoppable.started(turn);

        verify(turn, times(1)).interrupt();
    }
}

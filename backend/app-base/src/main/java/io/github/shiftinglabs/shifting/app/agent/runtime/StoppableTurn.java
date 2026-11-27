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

import java.util.Optional;

/** One turn another thread may stop: {@link #stop} interrupts it, or it is interrupted as soon as it starts. */
public final class StoppableTurn
{
    private volatile Optional<Turn> turn = Optional.empty();
    private volatile boolean stopped;

    /** Receives the turn once it starts, as {@link LaneAgents#answer}'s {@code started}. */
    public void started(Turn started)
    {
        boolean stop;
        // One of this and stop() interrupts the turn, never both.
        synchronized (this) {
            turn = Optional.of(started);
            stop = stopped;
        }
        if (stop) {
            started.interrupt();
        }
    }

    public void stop()
    {
        stop(() -> {});
    }

    /** Runs {@code beforeInterrupt} after {@link #stopped} turns true and before the turn is interrupted. */
    public void stop(Runnable beforeInterrupt)
    {
        Optional<Turn> started;
        synchronized (this) {
            stopped = true;
            started = turn;
        }
        beforeInterrupt.run();
        started.ifPresent(Turn::interrupt);
    }

    public Optional<Turn> turn()
    {
        return turn;
    }

    public boolean began()
    {
        return turn.isPresent();
    }

    public boolean stopped()
    {
        return stopped;
    }
}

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
package io.github.shiftinglabs.shifting.agent.core.impl;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry.pendingLifecycle;
import static io.github.shiftinglabs.shifting.core.domain.Failures.failureMessage;
import static java.util.Objects.requireNonNull;

/**
 * Runs a turn's provider work, and starts it again after a failure that passes on its own, such as a busy model.
 *
 * <p>The turn stays running across its attempts, so whatever watches it, such as a review or development automation,
 * sees only how the last attempt ended. Between attempts no provider process runs: a stop ends the turn at once, and
 * new input is refused.
 */
final class RetryingTurn
        implements RunningTurn
{
    // Logs as the turn service did before this class was split out, because the Lab groups log lines by logger name.
    private static final Logger log = LoggerFactory.getLogger(DefaultAgentTurnService.class);

    /** How long a turn waits before each retry after a provider failure that passes on its own; one wait per retry. */
    private static final List<Duration> RETRY_DELAYS = ImmutableList.of(Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(90));

    private final Callbacks callbacks;
    private final AgentEventCommitter eventCommitter;
    private final AgentRuntimeRegistry runtimeRegistry;
    private final Clock clock;
    private final TaskId taskId;
    private final TurnId turnId;
    private final CompletableFuture<AgentTurnResult> completion = new CompletableFuture<>();
    private volatile RunningTurn attempt;
    // Guarded by this.
    private int retries;
    private boolean waiting;
    private boolean restarting;
    private boolean cancelled;

    RetryingTurn(Callbacks callbacks, AgentEventCommitter eventCommitter, AgentRuntimeRegistry runtimeRegistry, Clock clock, AgentTurn turn, RunningTurn first)
    {
        // Set before the first attempt's completion is observed, which may run settle at once.
        this.callbacks = callbacks;
        this.eventCommitter = eventCommitter;
        this.runtimeRegistry = runtimeRegistry;
        this.clock = clock;
        this.taskId = turn.taskId();
        this.turnId = turn.id();
        this.attempt = requireNonNull(first, "first is null");
        first.completion().whenComplete(this::settle);
    }

    @Override
    public ProviderTurnRef reference()
    {
        return attempt.reference();
    }

    @Override
    public CompletionStage<AgentTurnResult> completion()
    {
        return completion;
    }

    @Override
    public void steer(AgentTurnInput input)
    {
        RunningTurn current;
        synchronized (this) {
            if (waiting) {
                throw new AgentUnavailableException("The turn is waiting to retry after a provider error");
            }
            current = attempt;
        }
        current.steer(input);
    }

    @Override
    public void cancel()
    {
        if (!stopWaiting()) {
            attempt.cancel();
        }
    }

    /**
     * Ends the turn while it waits between attempts, when no provider process runs that a stop could reach.
     *
     * @return whether the turn was between attempts
     */
    boolean stopWaiting()
    {
        boolean idle;
        synchronized (this) {
            cancelled = true;
            if (!waiting) {
                return false;
            }
            idle = !restarting;
        }
        // A restart under way sees the cancellation and stops the attempt it started.
        if (idle) {
            completion.complete(stoppedWhileWaiting(true));
        }
        return true;
    }

    private void settle(AgentTurnResult result, Throwable failure)
    {
        if (failure != null) {
            completion.completeExceptionally(failure);
            return;
        }
        // Nothing else completes this turn, so a retry that cannot be set up ends it with the provider's failure.
        try {
            Optional<Duration> delay;
            int retry;
            synchronized (this) {
                delay = result.transientFailure() && result.providerQuiescent() && !cancelled && retries < RETRY_DELAYS.size()
                        ? Optional.of(RETRY_DELAYS.get(retries)).filter(wait -> callbacks.retryAllowed(taskId, turnId, wait))
                        : Optional.empty();
                if (delay.isPresent()) {
                    retries++;
                    waiting = true;
                }
                retry = retries;
            }
            if (delay.isEmpty()) {
                completion.complete(result.transientFailure() && retry == RETRY_DELAYS.size() ? stillFailing(result) : result);
                return;
            }
            eventCommitter.publish(pendingLifecycle(EventId.random(), taskId, Optional.of(turnId), AgentEventPayload.LifecyclePhase.RETRYING,
                    "Retrying in %d s (%d of %d)".formatted(delay.orElseThrow().toSeconds(), retry, RETRY_DELAYS.size()), Instant.now(clock)));
            callbacks.waitToRetry(delay.orElseThrow(), () -> restart(result));
        }
        catch (RuntimeException retryFailure) {
            log.warn("Turn {} could not be retried", turnId, retryFailure);
            completion.complete(result);
        }
    }

    private void restart(AgentTurnResult failed)
    {
        synchronized (this) {
            if (cancelled) {
                // The stop already ended the turn.
                return;
            }
            restarting = true;
        }
        RunningTurn next;
        try {
            next = callbacks.restartTurn(taskId, turnId);
        }
        catch (RuntimeException failure) {
            boolean quiescent = runtimeRegistry.unverifiedClose(taskId).isEmpty();
            boolean stopped;
            synchronized (this) {
                stopped = cancelled;
            }
            completion.complete(stopped ? stoppedWhileWaiting(quiescent) : new AgentTurnResult(AgentTurnResult.State.FAILED,
                    Optional.of(failed.terminalReason().orElseThrow() + "; the retry could not start: " + failureMessage(failure)), quiescent));
            return;
        }
        boolean stop;
        synchronized (this) {
            attempt = next;
            waiting = false;
            restarting = false;
            stop = cancelled;
        }
        next.completion().whenComplete(this::settle);
        if (stop) {
            next.cancel();
        }
    }

    private static AgentTurnResult stoppedWhileWaiting(boolean providerQuiescent)
    {
        return new AgentTurnResult(AgentTurnResult.State.CANCELLED, Optional.of("Stopped while waiting to retry"), providerQuiescent);
    }

    /** The last attempt's failure, saying that retrying did not help and what the user can do. */
    private static AgentTurnResult stillFailing(AgentTurnResult result)
    {
        String reason = result.terminalReason().orElseThrow();
        return new AgentTurnResult(result.state(),
                Optional.of(reason + (reason.endsWith(".") ? " " : ". ") + "Still failing after " + RETRY_DELAYS.size() + " retries. "
                        + "Send a message to try again, or pick another model."),
                result.providerQuiescent());
    }

    /** What a retrying turn needs from the turn service that owns it. */
    interface Callbacks
    {
        boolean retryAllowed(TaskId taskId, TurnId turnId, Duration wait);

        RunningTurn restartTurn(TaskId taskId, TurnId turnId);

        /** Runs {@code retry} once {@code delay} is over. */
        void waitToRetry(Duration delay, Runnable retry);
    }
}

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
package io.github.shiftinglabs.shifting.app.process.impl;

import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.process.ManagedProcess;
import io.github.shiftinglabs.shifting.app.process.ProcessExit;
import io.github.shiftinglabs.shifting.app.process.ProcessIdentity;
import io.github.shiftinglabs.shifting.app.process.ProcessOutputSink;
import io.github.shiftinglabs.shifting.app.process.ProcessSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongFunction;

import static io.github.shiftinglabs.shifting.app.process.impl.DefaultProcessSupervisor.TREE_VERIFICATION_TIMEOUT;
import static io.github.shiftinglabs.shifting.app.process.impl.DefaultProcessSupervisor.await;
import static io.github.shiftinglabs.shifting.app.process.impl.DefaultProcessSupervisor.sleep;
import static io.github.shiftinglabs.shifting.app.process.impl.DefaultProcessSupervisor.terminateIdentities;
import static io.github.shiftinglabs.shifting.app.process.impl.DefaultProcessSupervisor.terminateSession;
import static java.util.Objects.requireNonNull;

/** A payload started through {@link DefaultProcessSupervisor}'s gated launcher, owned until its session is verified stopped. */
final class DefaultManagedProcess
        implements ManagedProcess
{
    // Logs as the supervisor did before this class was split out, because the Lab groups log lines by logger name.
    private static final Logger log = LoggerFactory.getLogger(DefaultProcessSupervisor.class);

    private static final long MIN_DESCENDANT_PAUSE_MILLIS = 10;
    private static final long MAX_DESCENDANT_PAUSE_MILLIS = 100;

    private final LaunchMarkerStore store;
    private final LongFunction<Optional<List<Long>>> sessionMembers;
    private volatile LaunchMarker marker;
    private final Process launcher;
    private final long payloadPid;
    private final long processSession;
    private final ProcessSpec spec;
    private final ProcessOutputPump outputPump;
    // Monotonic: a wall-clock step back would make the duration negative, and the exit could never be recorded.
    private final long startedNanos = System.nanoTime();
    private final Object inputLock = new Object();
    private final Object terminationLock = new Object();
    private final Object markerLock = new Object();
    private final ExecutorService inputExecutor;
    private final CompletableFuture<ProcessExit> exit = new CompletableFuture<>();
    private final AtomicBoolean inputClosed = new AtomicBoolean();
    private final AtomicBoolean terminating = new AtomicBoolean();
    private final AtomicBoolean verifiedStopped = new AtomicBoolean();
    private final AtomicBoolean observingDescendants = new AtomicBoolean(true);
    private final AtomicReference<ProcessExit.Reason> reason = new AtomicReference<>(ProcessExit.Reason.EXITED);
    private final Thread descendantObserver;

    DefaultManagedProcess(
            LaunchMarkerStore store,
            LongFunction<Optional<List<Long>>> sessionMembers,
            LaunchMarker marker,
            Process launcher,
            long payloadPid,
            long processSession,
            ProcessSpec spec,
            ProcessOutputSink output)
    {
        this.store = store;
        this.sessionMembers = sessionMembers;
        this.marker = marker;
        this.launcher = launcher;
        this.payloadPid = payloadPid;
        this.processSession = processSession;
        this.spec = spec;
        this.inputExecutor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("bytequay-process-stdin-" + payloadPid).factory());
        this.outputPump = new ProcessOutputPump(marker.launchId(), launcher, payloadPid, spec, output, this::cancel);
        this.descendantObserver = Thread.ofVirtual()
                .name("bytequay-process-descendants-" + payloadPid)
                .start(this::observeDescendants);
        outputPump.start();
        launcher.onExit().whenComplete((ignored, failure) -> finish());
        if (!spec.maximumRuntime().isZero()) {
            CompletableFuture.delayedExecutor(spec.maximumRuntime().toMillis(), TimeUnit.MILLISECONDS)
                    .execute(() -> {
                        // The launcher can exit while a payload descendant keeps running, so the
                        // runtime bound follows the owned process session rather than the root.
                        if (!sessionEmpty()
                                && reason.compareAndSet(ProcessExit.Reason.EXITED, ProcessExit.Reason.TIMED_OUT)) {
                            terminate();
                        }
                    });
        }
    }

    @Override
    public String launchId()
    {
        return marker.launchId();
    }

    @Override
    public long pid()
    {
        return payloadPid;
    }

    @Override
    public Optional<List<ProcessIdentity>> observedDescendants()
    {
        if (terminating.get() || marker.identity().map(ProcessIdentity::liveness).orElse(ProcessIdentity.Liveness.UNKNOWN) != ProcessIdentity.Liveness.MATCHES) {
            return Optional.empty();
        }
        sampleDescendants();
        sampleSession();
        synchronized (markerLock) {
            return marker.descendantTrackingIncomplete() ? Optional.empty() : marker.descendants();
        }
    }

    @Override
    public CompletionStage<Void> write(ByteBuffer bytes)
    {
        requireNonNull(bytes, "bytes is null");
        byte[] copy = new byte[bytes.remaining()];
        bytes.duplicate().get(copy);
        return CompletableFuture.runAsync(() -> {
            synchronized (inputLock) {
                if (inputClosed.get() || terminating.get() || marker.workFinished() || !launcher.isAlive()) {
                    throw new AgentUnavailableException("Process input is closed");
                }
                try {
                    OutputStream input = launcher.getOutputStream();
                    input.write(copy);
                    input.flush();
                }
                catch (IOException e) {
                    throw new CompletionException(new AgentUnavailableException("Unable to write process input", e));
                }
            }
        }, inputExecutor);
    }

    @Override
    public void closeInput()
    {
        if (!inputClosed.compareAndSet(false, true)) {
            return;
        }
        synchronized (inputLock) {
            try {
                launcher.getOutputStream().close();
            }
            catch (IOException ignored) {
                // Closing an already-exited process is complete for the caller.
            }
        }
    }

    @Override
    public CompletionStage<ProcessExit> exit()
    {
        return exit;
    }

    @Override
    public void cancel()
    {
        // Root exit is not quiescence: a caller may still need to stop session members that
        // outlived the launcher, so cancellation stays available after the root is reaped.
        if (verifiedStopped.get()) {
            return;
        }
        reason.compareAndSet(ProcessExit.Reason.EXITED, ProcessExit.Reason.CANCELLED);
        terminate();
    }

    @Override
    public CompletionStage<ProcessExit.TreeTermination> stopAndVerify()
    {
        if (verifiedStopped.get()) {
            return CompletableFuture.completedFuture(ProcessExit.TreeTermination.VERIFIED_STOPPED);
        }
        reason.compareAndSet(ProcessExit.Reason.EXITED, ProcessExit.Reason.CANCELLED);
        terminating.set(true);
        CompletableFuture<ProcessExit.TreeTermination> verification = new CompletableFuture<>();
        Thread.ofVirtual().name("bytequay-process-verify-" + payloadPid).start(() -> {
            try {
                verification.complete(stopTreeAndVerify());
            }
            catch (RuntimeException failure) {
                verification.completeExceptionally(failure);
            }
        });
        return verification;
    }

    @Override
    public CompletionStage<ProcessExit.TreeTermination> stopAfterWorkFinished()
    {
        // Serializing with input prevents a queued provider request from following the proof.
        // Publish it in memory only after fsync; a failed receipt must leave the strict path.
        synchronized (inputLock) {
            synchronized (markerLock) {
                if (!marker.workFinished()) {
                    LaunchMarker finished = marker.toBuilder().workFinished(true).build();
                    store.write(finished);
                    marker = finished;
                }
            }
        }
        return stopAndVerify();
    }

    @Override
    public void close()
    {
        cancel();
        closeInput();
    }

    private void observeDescendants()
    {
        long nextSessionScan = 0;
        long pause = MIN_DESCENDANT_PAUSE_MILLIS;
        while (observingDescendants.get()) {
            boolean found = sampleDescendants();
            if (System.nanoTime() >= nextSessionScan) {
                found |= sampleSession();
                nextSessionScan = System.nanoTime() + Duration.ofMillis(250).toNanos();
            }
            // Each scan walks every process on the machine. A tree that stopped changing is scanned less often, up to
            // MAX_DESCENDANT_PAUSE_MILLIS; the session scan still finds a child that leaves the group, so the longer
            // pause only widens the window for one that also leaves the session.
            pause = found ? MIN_DESCENDANT_PAUSE_MILLIS : Math.min(pause * 2, MAX_DESCENDANT_PAUSE_MILLIS);
            if (!sleep(pause)) {
                return;
            }
        }
    }

    /** Returns whether a descendant not seen before was recorded. */
    private boolean sampleDescendants()
    {
        try {
            boolean found = false;
            for (ProcessHandle descendant : launcher.descendants().toList()) {
                found |= rememberDescendant(descendant);
            }
            return found;
        }
        catch (RuntimeException failure) {
            markDescendantTrackingIncomplete("Unable to enumerate descendants: " + failure.getClass().getSimpleName());
            return false;
        }
    }

    private boolean sampleSession()
    {
        try {
            Optional<List<Long>> members = sessionMembers.apply(processSession);
            if (members.isEmpty()) {
                markDescendantTrackingIncomplete("Unable to enumerate the process session");
                return false;
            }
            boolean found = false;
            for (ProcessHandle member : members.orElseThrow().stream().map(ProcessHandle::of).flatMap(Optional::stream).toList()) {
                found |= rememberDescendant(member);
            }
            return found;
        }
        catch (RuntimeException failure) {
            markDescendantTrackingIncomplete("Unable to enumerate the process session: " + failure.getClass().getSimpleName());
            return false;
        }
    }

    /** Returns whether the descendant was new to the launch marker. */
    private boolean rememberDescendant(ProcessHandle descendant)
    {
        if (descendant.pid() == payloadPid) {
            return false;
        }
        Optional<Instant> startToken = descendant.info().startInstant();
        if (startToken.isEmpty()) {
            // A child can exit between enumeration and the identity read. Its confirmed death
            // needs no later signal; an unreadable live identity still leaves an ownership gap.
            if (descendant.isAlive()) {
                markDescendantTrackingIncomplete("Unable to read the start token for descendant " + descendant.pid());
            }
            return false;
        }
        ProcessIdentity identity = new ProcessIdentity(descendant.pid(), startToken.orElseThrow());
        synchronized (markerLock) {
            if (identity.startToken().toString().equals(marker.descendantStartTokens().get(identity.pid()))) {
                return false;
            }
            marker = marker.withDescendant(identity);
            store.write(marker);
            return true;
        }
    }

    private void markDescendantTrackingIncomplete(String detail)
    {
        synchronized (markerLock) {
            if (marker.descendantTrackingIncomplete()) {
                return;
            }
            log.warn("Process launch {} for {}/{} has incomplete descendant tracking: {}", marker.launchId(), spec.owner().kind(), spec.owner().id(), detail);
            marker = marker.toBuilder().descendantTrackingIncomplete(true).build();
            store.write(marker);
        }
    }

    private void stopObservingDescendants()
    {
        observingDescendants.set(false);
        try {
            descendantObserver.join();
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            markDescendantTrackingIncomplete("Interrupted while waiting for the descendant observer");
        }
    }

    private void finish()
    {
        stopObservingDescendants();
        sampleSession();
        outputPump.drained().whenComplete((ignored, failure) -> {
            outputPump.awaitDispatch();
            closeInput();
            // Queued writes must run their closed-input guard so their completion stages settle.
            inputExecutor.shutdown();
            exit.complete(record(new ProcessExit(
                    launcher.exitValue(),
                    reason.get(),
                    verifyTreeStopped(),
                    Duration.ofNanos(System.nanoTime() - startedNanos),
                    outputPump.stdoutTruncated(),
                    outputPump.stderrTruncated())));
        });
    }

    /**
     * Fsyncs the terminal receipt so an owner that crashes before acknowledging replays it.
     *
     * <p>A receipt that cannot be written must not hide the observed result from the caller.
     */
    private ProcessExit record(ProcessExit result)
    {
        synchronized (markerLock) {
            try {
                marker = marker.terminal(result);
                store.write(marker);
            }
            catch (RuntimeException ignored) {
                // The in-process result still stands; recovery treats a missing marker as
                // unverifiable, which is the conservative outcome.
            }
        }
        return result;
    }

    private ProcessExit.TreeTermination verifyTreeStopped()
    {
        if (verifiedStopped.get()) {
            return ProcessExit.TreeTermination.VERIFIED_STOPPED;
        }
        if (!await(() -> sessionMembers.apply(processSession).filter(List::isEmpty).isPresent(), TREE_VERIFICATION_TIMEOUT, 50)) {
            return ProcessExit.TreeTermination.UNVERIFIABLE;
        }
        Optional<List<ProcessIdentity>> descendants = marker.descendants();
        if ((!marker.workFinished() && marker.descendantTrackingIncomplete())
                || descendants.isEmpty()
                || !await(() -> descendants.orElseThrow().stream().allMatch(identity -> identity.liveness() == ProcessIdentity.Liveness.GONE), TREE_VERIFICATION_TIMEOUT, 50)) {
            return ProcessExit.TreeTermination.UNVERIFIABLE;
        }
        verifiedStopped.set(true);
        return ProcessExit.TreeTermination.VERIFIED_STOPPED;
    }

    private boolean sessionEmpty()
    {
        return sessionMembers.apply(processSession).filter(List::isEmpty).isPresent();
    }

    /** Requests idempotent tree termination without blocking the caller for the grace period. */
    private void terminate()
    {
        if (!terminating.compareAndSet(false, true)) {
            return;
        }
        Thread.ofVirtual().name("bytequay-process-stop-" + payloadPid).start(this::stopTreeAndVerify);
    }

    private ProcessExit.TreeTermination stopTreeAndVerify()
    {
        synchronized (terminationLock) {
            if (verifiedStopped.get()) {
                return ProcessExit.TreeTermination.VERIFIED_STOPPED;
            }
            // A blocked stdin write owns inputLock; stop the readers before closing their pipe.
            sampleSession();
            terminateSession(sessionMembers, processSession, spec.cancellationGrace());
            launcher.descendants().forEach(ProcessHandle::destroyForcibly);
            stopObservingDescendants();
            marker.descendants().ifPresent(identities -> terminateIdentities(identities, spec.cancellationGrace()));
            launcher.destroyForcibly();
            closeInput();
            outputPump.closeStreams();
            ProcessExit.TreeTermination termination = verifyTreeStopped();
            ProcessExit terminal = exit.getNow(null);
            if (termination == ProcessExit.TreeTermination.VERIFIED_STOPPED
                    && terminal != null
                    && terminal.treeTermination() != ProcessExit.TreeTermination.VERIFIED_STOPPED) {
                record(new ProcessExit(terminal.exitCode(), terminal.reason(), termination, terminal.duration(), terminal.stdoutTruncated(), terminal.stderrTruncated()));
            }
            return termination;
        }
    }
}

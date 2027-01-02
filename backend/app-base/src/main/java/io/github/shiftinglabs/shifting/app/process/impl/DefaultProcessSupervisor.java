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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.hash.Hashing;
import com.google.common.io.Resources;
import com.google.common.primitives.Longs;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.process.Executables;
import io.github.shiftinglabs.shifting.app.process.HostTools;
import io.github.shiftinglabs.shifting.app.process.LaunchIntentRecorder;
import io.github.shiftinglabs.shifting.app.process.LaunchPhase;
import io.github.shiftinglabs.shifting.app.process.ManagedProcess;
import io.github.shiftinglabs.shifting.app.process.OwnedProcessRecovery;
import io.github.shiftinglabs.shifting.app.process.PreparedProcess;
import io.github.shiftinglabs.shifting.app.process.ProcessExit;
import io.github.shiftinglabs.shifting.app.process.ProcessIdentity;
import io.github.shiftinglabs.shifting.app.process.ProcessOutputSink;
import io.github.shiftinglabs.shifting.app.process.ProcessSpec;
import io.github.shiftinglabs.shifting.app.process.ProcessSupervisor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.LongFunction;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * Default JDK process implementation used by the Codex and Claude CLI lanes.
 *
 * <p>Every payload is spawned behind a gated launcher so a crash between the durable launch intent
 * and the operating-system process can never leave an unrecorded writer running. The launcher makes
 * the payload its own session leader for bounded cleanup across job-control process groups.
 * Observations retain known identities, including children seen leaving that session. This is
 * lifecycle ownership, not containment of code deliberately creating an unobserved new session.
 */
public final class DefaultProcessSupervisor
        implements ProcessSupervisor
{
    private static final Logger log = LoggerFactory.getLogger(DefaultProcessSupervisor.class);

    /** Gated launcher script; see {@code launcher.sh} for what it does and why. */
    private static final String LAUNCHER_SCRIPT = readLauncherScript();
    /** Bash supplies the gated read timeout without launching polling helpers. */
    private static final String LAUNCHER_SHELL = "/bin/bash";
    /** Exit status the launcher script uses when the gate closed and the payload never ran. */
    private static final int GATE_CLOSED_EXIT_CODE = 70;
    private static final Duration IDENTITY_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration LAUNCHER_EXIT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration TREE_VERIFICATION_TIMEOUT = Duration.ofSeconds(2);
    private static final Optional<String> BOOT_SESSION_ID = HostTools.CURRENT.bootSessionId();

    private final LaunchMarkerStore store;
    private final LaunchIntentRecorder intents;
    private final Optional<String> bootSessionId;
    private final LongFunction<Optional<List<Long>>> sessionMembers;
    private final String backendId = UUID.randomUUID().toString();

    public DefaultProcessSupervisor(Path launchDirectory, LaunchIntentRecorder intents)
    {
        this(launchDirectory, intents, BOOT_SESSION_ID);
    }

    DefaultProcessSupervisor(Path launchDirectory, LaunchIntentRecorder intents, Optional<String> bootSessionId)
    {
        this(launchDirectory, intents, bootSessionId, ProcessSessions::members);
    }

    DefaultProcessSupervisor(Path launchDirectory, LaunchIntentRecorder intents, Optional<String> bootSessionId, LongFunction<Optional<List<Long>>> sessionMembers)
    {
        this.store = new LaunchMarkerStore(launchDirectory);
        this.intents = requireNonNull(intents, "intents is null");
        this.bootSessionId = requireNonNull(bootSessionId, "bootSessionId is null").flatMap(DefaultProcessSupervisor::validBootSessionId);
        this.sessionMembers = requireNonNull(sessionMembers, "sessionMembers is null");
    }

    @Override
    public PreparedProcess prepare(ProcessSpec spec)
    {
        requireNonNull(spec, "spec is null");
        String executable = resolveExecutable(spec);
        LaunchMarker marker = LaunchMarker.prepared(UUID.randomUUID().toString(), backendId, spec.owner(), executable, argvDigest(spec.argv()));
        if (bootSessionId.isPresent()) {
            marker = marker.withRecoveryBootSessionId(bootSessionId.orElseThrow());
        }
        store.write(marker);
        intents.prepared(marker.launchId(), spec.owner(), executable, marker.argvDigest());
        return new GatedLaunch(spec, executable, marker);
    }

    @Override
    public List<OwnedProcessRecovery> recoverOwnedProcesses()
    {
        Map<String, Boolean> committed = intents.committedLaunches();
        Set<String> launches = ImmutableSet.<String>builder()
                .addAll(store.list())
                .addAll(committed.keySet())
                .build();
        return launches.stream()
                .sorted()
                .map(launchId -> recover(launchId, Optional.ofNullable(committed.get(launchId)), false))
                .filter(Optional::isPresent)
                .map(Optional::orElseThrow)
                .collect(toImmutableList());
    }

    @Override
    public OwnedProcessRecovery recoverOwnedProcess(String launchId)
    {
        requireNonNull(launchId, "launchId is null");
        Optional<Boolean> attempted = Optional.ofNullable(intents.committedLaunches().get(launchId));
        return recover(launchId, attempted, true)
                .orElseGet(() -> new OwnedProcessRecovery(
                        launchId,
                        Optional.empty(),
                        Optional.empty(),
                        OwnedProcessRecovery.Outcome.UNVERIFIABLE,
                        "Launch belongs to the current backend instance"));
    }

    @Override
    public boolean launchedHere(String launchId)
    {
        requireNonNull(launchId, "launchId is null");
        return store.read(launchId).filter(marker -> marker.backendId().equals(backendId)).isPresent();
    }

    @Override
    public void acknowledge(String launchId)
    {
        requireNonNull(launchId, "launchId is null");
        intents.forget(launchId);
        store.delete(launchId);
    }

    private Optional<OwnedProcessRecovery> recover(String launchId, Optional<Boolean> attempted, boolean retryUnverifiable)
    {
        Optional<LaunchMarker> found = store.read(launchId);
        if (found.isEmpty()) {
            // A committed launch that never reached the spawn is provably unlaunched. Any attempted
            // launch without its marker is an unexplained loss and must block rather than be
            // assumed harmless.
            boolean unlaunched = attempted.filter(value -> !value).isPresent();
            return Optional.of(new OwnedProcessRecovery(
                    launchId,
                    Optional.empty(),
                    Optional.empty(),
                    unlaunched
                            ? OwnedProcessRecovery.Outcome.KNOWN_UNLAUNCHED
                            : OwnedProcessRecovery.Outcome.UNVERIFIABLE,
                    unlaunched
                            ? "Committed launch was never attempted and has no marker"
                            : "Launch marker is missing or undecodable"));
        }
        LaunchMarker marker = found.orElseThrow();
        if (!marker.launchId().equals(launchId)) {
            return Optional.of(new OwnedProcessRecovery(
                    launchId, Optional.empty(), Optional.empty(), OwnedProcessRecovery.Outcome.UNVERIFIABLE, "Launch marker identity does not match its filename"));
        }
        if (marker.backendId().equals(backendId)) {
            return Optional.empty();
        }
        return Optional.of(reconcile(marker, attempted, retryUnverifiable));
    }

    /**
     * Rejects a marker whose recorded process facts cannot have followed its committed intent.
     *
     * <p>The owner always commits {@code ATTEMPTING} before a launcher can exist, so a marker that
     * observed a launcher under a merely prepared or absent intent is an impossible ordering.
     */
    private static boolean impossibleOrdering(LaunchMarker marker, Optional<Boolean> attempted)
    {
        if (marker.phase() == LaunchPhase.PREPARED) {
            return false;
        }
        return !attempted.orElse(false);
    }

    private OwnedProcessRecovery reconcile(LaunchMarker marker, Optional<Boolean> attempted, boolean retryUnverifiable)
    {
        String launchId = marker.launchId();
        boolean released = store.gateReleased(launchId);
        LaunchPhase phase = marker.phase();
        if (phase == LaunchPhase.TERMINAL && verifiedTerminalReceipt(marker)) {
            return result(marker, OwnedProcessRecovery.Outcome.VERIFIED_STOPPED, "Replayed a durable terminal receipt");
        }
        if (impossibleOrdering(marker, attempted)) {
            return result(marker, OwnedProcessRecovery.Outcome.UNVERIFIABLE, "Recorded process facts do not follow the committed launch intent");
        }
        if (attempted.orElse(false) && bootSessionId.isPresent()) {
            if (marker.recoveryBootSessionId().isPresent()) {
                if (!marker.recoveryBootSessionId().equals(bootSessionId)) {
                    return result(marker, OwnedProcessRecovery.Outcome.VERIFIED_STOPPED, "Recorded launch belongs to an earlier operating-system boot session");
                }
            }
            else {
                try {
                    marker = marker.withRecoveryBootSessionId(bootSessionId.orElseThrow());
                    store.write(marker);
                }
                catch (AgentUnavailableException failure) {
                    return result(marker, OwnedProcessRecovery.Outcome.UNVERIFIABLE, "Unable to record the recovery boot session");
                }
            }
        }
        if (phase == LaunchPhase.TERMINAL) {
            if (retryUnverifiable || marker.workFinished()) {
                return stopRecordedTree(marker);
            }
            return unresolved(marker, "Replayed a durable terminal receipt");
        }
        if (phase == LaunchPhase.PREPARED && !released) {
            // Release requires a durable GO gate, and it was never written. STOP also prevents
            // release of an unrecorded launcher, whose read ends on the old backend's pipe EOF
            // or the gate timeout.
            store.writeGate(launchId, LaunchMarkerStore.CANCEL);
            return result(marker, OwnedProcessRecovery.Outcome.KNOWN_UNLAUNCHED, "Gate was never released");
        }
        if (phase == LaunchPhase.GATED && !released) {
            return closeGate(marker);
        }
        return stopRecordedTree(marker);
    }

    private static boolean verifiedTerminalReceipt(LaunchMarker marker)
    {
        return marker.format() == LaunchMarker.CURRENT_FORMAT
                && marker.descendants().isPresent()
                && (!marker.descendantTrackingIncomplete() || marker.workFinished())
                && marker.treeTermination().orElse(ProcessExit.TreeTermination.UNVERIFIABLE) == ProcessExit.TreeTermination.VERIFIED_STOPPED;
    }

    private OwnedProcessRecovery unresolved(LaunchMarker marker, String detail)
    {
        if (marker.descendantTrackingIncomplete() && !marker.workFinished()
                && bootSessionId.isPresent() && marker.recoveryBootSessionId().equals(bootSessionId)) {
            detail += ". Recovery is recorded for this boot. Restart your Mac, then reopen Shifting to finish recovery. Your task and worktree are kept";
        }
        return result(marker, OwnedProcessRecovery.Outcome.UNVERIFIABLE, detail);
    }

    private static Optional<String> validBootSessionId(String value)
    {
        try {
            String canonical = UUID.fromString(value).toString();
            return canonical.equalsIgnoreCase(value) ? Optional.of(canonical) : Optional.empty();
        }
        catch (IllegalArgumentException failure) {
            return Optional.empty();
        }
    }

    private OwnedProcessRecovery closeGate(LaunchMarker marker)
    {
        Optional<ProcessIdentity> identity = marker.identity();
        if (identity.isEmpty()) {
            return result(marker, OwnedProcessRecovery.Outcome.UNVERIFIABLE, "Gated marker has no usable identity");
        }
        store.writeGate(marker.launchId(), LaunchMarkerStore.CANCEL);
        ProcessIdentity gated = identity.orElseThrow();
        switch (gated.liveness()) {
            case GONE -> {
                return result(marker, OwnedProcessRecovery.Outcome.KNOWN_UNLAUNCHED, "Gated launcher already exited");
            }
            case UNKNOWN -> {
                return result(marker, OwnedProcessRecovery.Outcome.UNVERIFIABLE, "Gated launcher exists but its start token cannot be read");
            }
            case MATCHES -> ProcessHandle.of(gated.pid()).ifPresent(ProcessHandle::destroy);
        }
        if (await(() -> gated.liveness() == ProcessIdentity.Liveness.GONE, LAUNCHER_EXIT_TIMEOUT, 20)) {
            return result(marker, OwnedProcessRecovery.Outcome.KNOWN_UNLAUNCHED, "Gated launcher was stopped");
        }
        return result(marker, OwnedProcessRecovery.Outcome.UNVERIFIABLE, "Gated launcher did not stop");
    }

    private OwnedProcessRecovery stopRecordedTree(LaunchMarker marker)
    {
        Optional<ProcessIdentity> identity = marker.identity();
        Optional<Long> group = marker.processSession();
        Optional<List<ProcessIdentity>> descendants = marker.descendants();
        if (identity.isEmpty() || group.isEmpty()) {
            return unresolved(marker, "Released marker has no process receipt");
        }
        ProcessIdentity leader = identity.orElseThrow();
        ProcessIdentity.Liveness leaderLiveness = leader.liveness();
        if (leaderLiveness == ProcessIdentity.Liveness.UNKNOWN) {
            return unresolved(marker, "Recorded PID exists but its start token cannot be read");
        }
        boolean liveLeader = leaderLiveness == ProcessIdentity.Liveness.MATCHES;
        if (liveLeader) {
            ProcessHandle handle = ProcessHandle.of(leader.pid()).orElseThrow();
            if (!matchesRecordedExecutable(marker, handle.info())) {
                return result(marker, OwnedProcessRecovery.Outcome.UNVERIFIABLE, "Recorded PID runs an unrecognized executable");
            }
            if (group.orElseThrow() != leader.pid() || ProcessSessions.sessionOf(leader.pid()).orElse(-1) != leader.pid()) {
                return unresolved(marker, "Recorded PID no longer leads its owned process session");
            }
        }
        ProcessExit.TreeTermination descendantTermination = descendants
                .map(identities -> terminateIdentities(identities, Duration.ofSeconds(1)))
                .orElse(ProcessExit.TreeTermination.UNVERIFIABLE);
        ProcessExit.TreeTermination groupTermination = liveLeader
                ? terminateSession(sessionMembers, group.orElseThrow(), Duration.ofSeconds(1))
                : verifySessionEmpty(group.orElseThrow());
        boolean verified = groupTermination == ProcessExit.TreeTermination.VERIFIED_STOPPED
                        && descendantTermination == ProcessExit.TreeTermination.VERIFIED_STOPPED
                        && (!marker.descendantTrackingIncomplete() || marker.workFinished());
        String detail = "Reconciled the recorded process session and descendants";
        return verified ? result(marker, OwnedProcessRecovery.Outcome.VERIFIED_STOPPED, detail) : unresolved(marker, detail);
    }

    private static boolean matchesRecordedExecutable(LaunchMarker marker, ProcessHandle.Info info)
    {
        if (info.command().filter(marker.executable()::equals).isPresent()) {
            return true;
        }
        // An interpreted provider CLI reports its interpreter as the command, so the resolved
        // executable path is only visible in the full command line.
        if (info.commandLine().filter(line -> line.contains(marker.executable())).isPresent()) {
            return true;
        }
        // Until the gate is released the recorded PID is still the gated launcher shell.
        return info.command()
                .filter(observed -> marker.launcherCommand().filter(observed::equals).isPresent())
                .isPresent();
    }

    private static OwnedProcessRecovery result(LaunchMarker marker, OwnedProcessRecovery.Outcome outcome, String detail)
    {
        return new OwnedProcessRecovery(marker.launchId(), Optional.of(marker.owner()), Optional.of(marker.phase()), outcome, detail);
    }

    /**
     * Terminates every live member of the owned session, including reparented process groups.
     *
     * <p>A session identifier is not reused while it still has members. A failed scan is
     * unverifiable. Descendants observed in another session are terminated by their start tokens.
     */
    static ProcessExit.TreeTermination terminateSession(LongFunction<Optional<List<Long>>> sessionMembers, long processSession, Duration grace)
    {
        Optional<List<Long>> initial = sessionMembers.apply(processSession);
        if (initial.isEmpty()) {
            return ProcessExit.TreeTermination.UNVERIFIABLE;
        }
        initial.orElseThrow().forEach(pid -> ProcessHandle.of(pid).ifPresent(ProcessHandle::destroy));
        if (!await(() -> sessionMembers.apply(processSession).filter(List::isEmpty).isPresent(), grace, 50)) {
            // A member spawned during the grace period is still owned work, so the forced pass
            // uses current membership rather than the first snapshot.
            sessionMembers.apply(processSession)
                    .ifPresent(current -> current.forEach(pid -> ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly)));
        }
        return await(
                () -> sessionMembers.apply(processSession).filter(List::isEmpty).isPresent(),
                TREE_VERIFICATION_TIMEOUT,
                50) ? ProcessExit.TreeTermination.VERIFIED_STOPPED : ProcessExit.TreeTermination.UNVERIFIABLE;
    }

    private ProcessExit.TreeTermination verifySessionEmpty(long processSession)
    {
        return sessionMembers.apply(processSession).filter(List::isEmpty).isPresent() ? ProcessExit.TreeTermination.VERIFIED_STOPPED : ProcessExit.TreeTermination.UNVERIFIABLE;
    }

    static ProcessExit.TreeTermination terminateIdentities(List<ProcessIdentity> identities, Duration grace)
    {
        identities.stream()
                .filter(identity -> identity.liveness() == ProcessIdentity.Liveness.MATCHES)
                .map(ProcessIdentity::pid)
                .map(ProcessHandle::of)
                .flatMap(Optional::stream)
                .forEach(ProcessHandle::destroy);
        if (!await(() -> identities.stream().allMatch(identity -> identity.liveness() == ProcessIdentity.Liveness.GONE), grace, 50)) {
            identities.stream()
                    .filter(identity -> identity.liveness() == ProcessIdentity.Liveness.MATCHES)
                    .map(ProcessIdentity::pid)
                    .map(ProcessHandle::of)
                    .flatMap(Optional::stream)
                    .forEach(ProcessHandle::destroyForcibly);
        }
        return await(
                () -> identities.stream().allMatch(identity -> identity.liveness() == ProcessIdentity.Liveness.GONE),
                TREE_VERIFICATION_TIMEOUT,
                50) ? ProcessExit.TreeTermination.VERIFIED_STOPPED : ProcessExit.TreeTermination.UNVERIFIABLE;
    }

    static boolean await(BooleanSupplier condition, Duration timeout, long pollMillis)
    {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline || !sleep(pollMillis)) {
                return false;
            }
        }
        return true;
    }

    static boolean sleep(long millis)
    {
        try {
            Thread.sleep(millis);
            return true;
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String readLauncherScript()
    {
        try {
            return Resources.toString(Resources.getResource(DefaultProcessSupervisor.class, "launcher.sh"), StandardCharsets.UTF_8);
        }
        catch (IOException e) {
            throw new IllegalStateException("Unable to read the process launcher script", e);
        }
    }

    private static String resolveExecutable(ProcessSpec spec)
    {
        String command = spec.argv().getFirst();
        Optional<Path> resolved = command.contains("/") ? Optional.of(Path.of(command)) : Executables.onPath(command, spec.environment().getOrDefault("PATH", ""));
        return resolved
                .map(path -> path.toAbsolutePath().normalize())
                .filter(Files::isExecutable)
                .filter(Files::isRegularFile)
                .map(Path::toString)
                .orElseThrow(() -> new AgentUnavailableException("Unable to start process: " + command, new NoSuchFileException(command)));
    }

    private static String argvDigest(List<String> argv)
    {
        return Hashing.sha256().hashString(String.join("\n", argv), StandardCharsets.UTF_8).toString();
    }

    private static Optional<Long> readIdentity(Path identity)
    {
        try {
            return Optional.ofNullable(Longs.tryParse(Files.readString(identity, StandardCharsets.UTF_8).trim()));
        }
        catch (IOException e) {
            return Optional.empty();
        }
    }

    private final class GatedLaunch
            implements PreparedProcess
    {
        private final ProcessSpec spec;
        private final String executable;
        private final LaunchMarker prepared;
        private final AtomicBoolean used = new AtomicBoolean();

        private GatedLaunch(ProcessSpec spec, String executable, LaunchMarker prepared)
        {
            this.spec = spec;
            this.executable = executable;
            this.prepared = prepared;
        }

        @Override
        public String launchId()
        {
            return prepared.launchId();
        }

        @Override
        public ManagedProcess start(String input, ProcessOutputSink output)
        {
            requireNonNull(input, "input is null");
            requireNonNull(output, "output is null");
            checkState(used.compareAndSet(false, true), "Prepared launch was already used");
            intents.attempting(launchId());
            Process launcher = spawnLauncher();
            LaunchMarker recorded = prepared;
            boolean released = false;
            try {
                ProcessIdentity identity = awaitIdentity(launcher);
                ProcessHandle.Info info = ProcessHandle.of(identity.pid())
                        .orElseThrow(() -> new AgentUnavailableException("Gated launcher exited before it could be recorded"))
                        .info();
                long group = ProcessSessions.sessionOf(identity.pid())
                        .orElseThrow(() -> new AgentUnavailableException("Unable to read the launcher process session"));
                checkState(group == identity.pid(), "Gated launcher is not its own session leader");
                recorded = prepared.gated(identity, info.command().orElse(LAUNCHER_SHELL), group);
                store.write(recorded);
                recorded = recorded.toBuilder().phase(LaunchPhase.RELEASE_PENDING).build();
                store.write(recorded);
                released = true;
                store.writeGate(launchId(), LaunchMarkerStore.RELEASE);
                // The launcher takes its own line alone, so the payload finds the rest.
                launcher.getOutputStream().write((LaunchMarkerStore.RELEASE + "\n" + input).getBytes(StandardCharsets.UTF_8));
                launcher.getOutputStream().flush();
                if (!input.isEmpty()) {
                    launcher.getOutputStream().close();
                }
                recorded = recorded.toBuilder().phase(LaunchPhase.RUNNING).build();
                store.write(recorded);
                return new DefaultManagedProcess(store, sessionMembers, recorded, launcher, identity.pid(), group, spec, output);
            }
            catch (IOException | RuntimeException failure) {
                abort(launcher, recorded, released);
                throw failure instanceof AgentUnavailableException unavailable ? unavailable : new AgentUnavailableException("Unable to start process: " + executable, failure);
            }
        }

        private void abort(Process launcher, LaunchMarker recorded, boolean released)
        {
            if (released) {
                // The gate may already have executed the payload, so the launch keeps a durable
                // terminal receipt instead of being deleted as known unsent.
                ProcessExit.TreeTermination termination = recorded.processSession()
                        .map(group -> terminateSession(sessionMembers, group, spec.cancellationGrace()))
                        .orElse(ProcessExit.TreeTermination.UNVERIFIABLE);
                launcher.destroyForcibly();
                store.write(recorded.terminal(new ProcessExit(-1, ProcessExit.Reason.CANCELLED, termination, Duration.ZERO, false, false)));
                return;
            }
            store.writeGate(launchId(), LaunchMarkerStore.CANCEL);
            try {
                launcher.getOutputStream().close();
                if (!launcher.waitFor(LAUNCHER_EXIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                    launcher.destroyForcibly();
                }
                else if (launcher.exitValue() != GATE_CLOSED_EXIT_CODE) {
                    log.warn("Cancelled launcher {} exited with {} instead of the gate-closed status", launchId(), launcher.exitValue());
                }
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                launcher.destroyForcibly();
            }
            catch (IOException e) {
                launcher.destroyForcibly();
            }
            intents.forget(launchId());
            store.delete(launchId());
        }

        private Process spawnLauncher()
        {
            try {
                ImmutableList.Builder<String> argv = ImmutableList.<String>builder()
                        .add(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "--enable-native-access=ALL-UNNAMED",
                                "-cp",
                                store.sessionLauncher(launchId()).toString(),
                                ProcessSessionLauncher.class.getName(),
                                LAUNCHER_SHELL,
                                "-p",
                                "-c",
                                LAUNCHER_SCRIPT,
                                "shifting-launch",
                                store.gateFile(launchId()).toString(),
                                store.identityFile(launchId()).toString(),
                                executable);
                spec.argv().stream().skip(1).forEach(argv::add);
                ProcessBuilder builder = new ProcessBuilder(argv.build())
                        .directory(spec.workingDirectory().toFile())
                        .redirectErrorStream(false);
                builder.environment().clear();
                builder.environment().putAll(spec.environment());
                // Bootstrap JVM options must not load code before the durable gate exists.
                ImmutableList.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")
                        .forEach(builder.environment()::remove);
                return builder.start();
            }
            catch (IOException | RuntimeException e) {
                // ProcessBuilder failed before a launcher existed, so the ATTEMPTING intent is
                // known unlaunched and must not survive as an unexplained recovery claim.
                intents.forget(launchId());
                store.delete(launchId());
                throw new AgentUnavailableException("Unable to start process: " + executable, e);
            }
        }

        private ProcessIdentity awaitIdentity(Process launcher)
        {
            Path identity = store.identityFile(launchId());
            long deadline = System.nanoTime() + IDENTITY_TIMEOUT.toNanos();
            while (true) {
                Optional<Long> reported = readIdentity(identity);
                if (reported.isPresent()) {
                    long pid = reported.orElseThrow();
                    Instant startToken = ProcessHandle.of(pid)
                            .flatMap(handle -> handle.info().startInstant())
                            .orElseThrow(() -> new AgentUnavailableException("Gated launcher exited before its start token could be read"));
                    return new ProcessIdentity(pid, startToken);
                }
                if (!launcher.isAlive()) {
                    throw new AgentUnavailableException("Gated launcher exited with code " + launcher.exitValue() + " before reporting its identity");
                }
                if (System.nanoTime() >= deadline || !sleep(5)) {
                    throw new AgentUnavailableException("Gated launcher did not report its identity");
                }
            }
        }
    }
}

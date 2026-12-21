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
package io.github.shiftinglabs.shifting.app.agent;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ActivityState;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.CommandActivity;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.app.review.LoginShellEnvironment;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/**
 * Runs a repository's own sign-in command before a turn reaches its agent, when the last good sign-in is older than the
 * repository allows, such as a daily browser login to a company package server. Shifting runs it rather than the agent: a
 * sandboxed agent can neither open the browser nor wait for the login, and the token lands in the user's home, where the
 * task's builds already read it.
 *
 * <p>The command runs from the repository's own checkout, never a task's worktree: the agent may edit files there, and
 * this runs outside its sandbox. One sign-in runs per repository at a time; turns that wait for it reuse its result.
 */
@Service
public class RepositorySignIn
{
    public static final int DEFAULT_HOURS = 12;
    private static final int MAXIMUM_HOURS = 24 * 30;
    private static final String KEY = "workspace.signIn.";
    private static final String HOURS = ".hours";
    private static final String SIGNED_IN_AT = ".at";
    /** What a failure quotes, so a script's own error reaches the user. */
    private static final int KEPT_LINES = 20;
    /** What the transcript shows live, such as a code to type in the browser; a chatty script stops showing after this. */
    private static final int SHOWN_LINES = 200;

    private final AppSettingsStore settings;
    private final WorkspaceStore workspaces;
    private final AgentTaskStartupProgress startupProgress;
    private final Supplier<Map<String, String>> environment;
    private final Clock clock;
    private final Duration timeLimit;
    private final ConcurrentMap<String, Object> locks = new ConcurrentHashMap<>();

    @Autowired
    public RepositorySignIn(AppSettingsStore settings, WorkspaceStore workspaces, AgentTaskStartupProgress startupProgress, LoginShellEnvironment loginShell)
    {
        this(settings, workspaces, startupProgress, loginShell::get, Clock.systemUTC(), Duration.ofMinutes(10));
    }

    RepositorySignIn(AppSettingsStore settings, WorkspaceStore workspaces, AgentTaskStartupProgress startupProgress, Supplier<Map<String, String>> environment,
            Clock clock, Duration timeLimit)
    {
        this.settings = requireNonNull(settings, "settings is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.startupProgress = requireNonNull(startupProgress, "startupProgress is null");
        this.environment = requireNonNull(environment, "environment is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.timeLimit = requireNonNull(timeLimit, "timeLimit is null");
    }

    /**
     * A repository's sign-in command and how long its sign-in lasts.
     *
     * @param signedInAt when the command last exited 0; empty until it has
     */
    public record Setting(String command, int hours, Optional<Instant> signedInAt)
    {
        public Setting
        {
            requireNonNull(command, "command is null");
            requireNonNull(signedInAt, "signedInAt is null");
        }
    }

    public Optional<Setting> setting(String workspaceId)
    {
        return settings.get(KEY + workspaceId).map(command -> new Setting(
                command,
                settings.get(KEY + workspaceId + HOURS).map(Integer::parseInt).orElse(DEFAULT_HOURS),
                settings.get(KEY + workspaceId + SIGNED_IN_AT).map(Instant::parse)));
    }

    /** Saves the command and how long its sign-in lasts; a blank command turns the sign-in off. */
    public void save(String workspaceId, String command, int hours)
    {
        requireNonNull(command, "command is null");
        checkArgument(hours >= 1 && hours <= MAXIMUM_HOURS, "Sign in again after 1 to %s hours", MAXIMUM_HOURS);
        checkout(workspaceId);
        synchronized (lock(workspaceId)) {
            if (command.isBlank()) {
                settings.delete(KEY + workspaceId);
                settings.delete(KEY + workspaceId + HOURS);
                settings.delete(KEY + workspaceId + SIGNED_IN_AT);
                return;
            }
            // A different command has not signed in yet.
            if (!settings.get(KEY + workspaceId).equals(Optional.of(command.strip()))) {
                settings.delete(KEY + workspaceId + SIGNED_IN_AT);
            }
            settings.put(KEY + workspaceId, command.strip());
            settings.put(KEY + workspaceId + HOURS, Integer.toString(hours));
        }
    }

    /**
     * Before a turn reaches its agent: signs in when the task's repository has a sign-in command and its last good
     * sign-in is too old. Throws when the sign-in fails, so the turn does not start.
     *
     * @param stopped whether the user stopped the turn while it waits
     * @param step shows the run in the turn's transcript
     */
    public void beforeTurn(AgentTask task, BooleanSupplier stopped, Consumer<CommandActivity> step)
    {
        Optional<String> workspaceId = task.workspaceId().filter(id -> settings.get(KEY + id).isPresent());
        if (workspaceId.isEmpty()) {
            return;
        }
        synchronized (lock(workspaceId.get())) {
            Optional<Setting> setting = setting(workspaceId.get()).filter(value -> !fresh(value));
            if (setting.isEmpty()) {
                return;
            }
            // Only a first message has a screen showing its startup steps.
            boolean starting = startupProgress.current(task.id()).isPresent();
            if (starting) {
                startupProgress.record(task.id(), AgentTaskStartupProgress.Phase.SIGN_IN);
            }
            try {
                run(workspaceId.get(), setting.get().command(), stopped, step);
            }
            finally {
                if (starting) {
                    startupProgress.record(task.id(), AgentTaskStartupProgress.Phase.SESSION);
                }
            }
        }
    }

    /** Signs in now, however recent the last sign-in, for Settings' Run now. */
    public Setting runNow(String workspaceId)
    {
        synchronized (lock(workspaceId)) {
            Setting setting = setting(workspaceId).orElseThrow(() -> new IllegalArgumentException("This repository has no sign-in command"));
            run(workspaceId, setting.command(), () -> false, ignored -> {});
            return setting(workspaceId).orElseThrow();
        }
    }

    private boolean fresh(Setting setting)
    {
        return setting.signedInAt().filter(at -> at.plus(Duration.ofHours(setting.hours())).isAfter(clock.instant())).isPresent();
    }

    private Object lock(String workspaceId)
    {
        return locks.computeIfAbsent(workspaceId, ignored -> new Object());
    }

    private Path checkout(String workspaceId)
    {
        return workspaces.findById(workspaceId)
                .map(Workspace::localRepositoryPath)
                .map(Path::of)
                .filter(Files::isDirectory)
                .orElseThrow(() -> new AgentConflictException("The repository's checkout is missing, so its sign-in cannot run"));
    }

    private void run(String workspaceId, String command, BooleanSupplier stopped, Consumer<CommandActivity> step)
    {
        Path checkout = checkout(workspaceId);
        long started = System.nanoTime();
        step.accept(activity(ActivityState.STARTED, Optional.empty(), OptionalInt.empty(), command, checkout, Optional.empty(),
                Optional.of("Waiting for your sign-in in the browser")));
        Exit exit;
        try {
            exit = execute(checkout, command, stopped, line -> step.accept(activity(ActivityState.PROGRESS, Optional.of(line + "\n"), OptionalInt.empty(), command, checkout,
                    Optional.empty(), Optional.empty())));
        }
        catch (RuntimeException failure) {
            step.accept(activity(ActivityState.FAILED, Optional.empty(), OptionalInt.empty(), command, checkout, took(started), Optional.of("Sign-in didn't finish")));
            throw failure;
        }
        if (!exit.succeeded()) {
            step.accept(activity(ActivityState.FAILED, Optional.empty(), exit.status(), command, checkout, took(started), Optional.of("Sign-in didn't finish")));
            throw new AgentConflictException(exit.failure(command, timeLimit));
        }
        settings.put(KEY + workspaceId + SIGNED_IN_AT, clock.instant().toString());
        step.accept(activity(ActivityState.COMPLETED, Optional.empty(), exit.status(), command, checkout, took(started), Optional.of("Signed in for this repository")));
    }

    private Exit execute(Path directory, String command, BooleanSupplier stopped, Consumer<String> shown)
    {
        Map<String, String> variables = environment.get();
        String shell = Optional.ofNullable(variables.get("SHELL")).filter(value -> !value.isBlank()).orElse("/bin/zsh");
        ProcessBuilder builder = new ProcessBuilder(shell, "-c", command)
                .directory(directory.toFile())
                .redirectErrorStream(true)
                // No terminal: a script that asks a question reads end of input rather than waiting forever.
                .redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
        builder.environment().clear();
        builder.environment().putAll(variables);
        Process process;
        try {
            process = builder.start();
        }
        catch (IOException failure) {
            throw new AgentConflictException("The sign-in command could not start: " + failure.getMessage());
        }
        Deque<String> lastLines = new ArrayDeque<>();
        Thread reader = Thread.ofVirtual().name("repository-sign-in").start(() -> {
            int count = 0;
            try (BufferedReader lines = process.inputReader(UTF_8)) {
                for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                    if (line.isBlank()) {
                        continue;
                    }
                    synchronized (lastLines) {
                        lastLines.addLast(line);
                        if (lastLines.size() > KEPT_LINES) {
                            lastLines.removeFirst();
                        }
                    }
                    if (count++ < SHOWN_LINES) {
                        shown.accept(line);
                    }
                }
            }
            catch (IOException | RuntimeException ignored) {
                // The process was stopped, or a line could not be shown; its exit status still decides.
            }
        });
        try {
            long deadline = System.nanoTime() + timeLimit.toNanos();
            boolean stop = false;
            boolean ended = true;
            while (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
                stop = stopped.getAsBoolean();
                if (stop || System.nanoTime() - deadline > 0) {
                    ended = false;
                    stopTree(process);
                    break;
                }
            }
            // A background job the script leaves behind may hold the output open after the script exits.
            reader.join(Duration.ofSeconds(2));
            synchronized (lastLines) {
                return new Exit(ended ? OptionalInt.of(process.exitValue()) : OptionalInt.empty(), stop, ImmutableList.copyOf(lastLines));
            }
        }
        catch (InterruptedException failure) {
            stopTree(process);
            Thread.currentThread().interrupt();
            throw new AgentConflictException("The sign-in was interrupted");
        }
    }

    private static void stopTree(Process process)
    {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            process.waitFor(5, TimeUnit.SECONDS);
        }
        catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        }
    }

    private static CommandActivity activity(ActivityState state, Optional<String> output, OptionalInt exitCode, String command, Path checkout, Optional<Long> durationMs,
            Optional<String> description)
    {
        return new CommandActivity(state, ImmutableList.of(command), output, exitCode.isPresent() ? Optional.of(exitCode.getAsInt()) : Optional.empty(), false,
                Optional.of(checkout.toString()), durationMs, ImmutableList.of(), false, description);
    }

    private static Optional<Long> took(long started)
    {
        return Optional.of(Duration.ofNanos(System.nanoTime() - started).toMillis());
    }

    /**
     * How a run ended.
     *
     * @param status empty when the run was stopped or ran out of time
     */
    private record Exit(OptionalInt status, boolean stopped, List<String> lastLines)
    {
        boolean succeeded()
        {
            return status.equals(OptionalInt.of(0));
        }

        String failure(String command, Duration limit)
        {
            String why = stopped ? "The sign-in was stopped"
                    : status.isEmpty() ? "The sign-in did not finish within " + limit.toMinutes() + " minutes"
                    : "The sign-in ended with status " + status.getAsInt();
            return why + ": " + command + (lastLines.isEmpty() ? "" : "\n" + String.join("\n", lastLines));
        }
    }
}

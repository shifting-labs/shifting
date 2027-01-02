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
package io.github.shiftinglabs.shifting.app.git.command;

import com.google.common.base.Suppliers;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.git.command.SequenceState.ConflictedPath;
import io.github.shiftinglabs.shifting.app.git.command.SequenceState.ConflictedPath.IndexStage;
import io.github.shiftinglabs.shifting.app.process.Executables;
import io.github.shiftinglabs.shifting.app.process.HostTools;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Scanner;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.isSha;
import static io.github.shiftinglabs.shifting.core.domain.Failures.message;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.toCollection;

@Component
public class GitCommandRunner
{
    public static final int MAXIMUM_OUTPUT_BYTES = 5 * 1024 * 1024;
    /** Git directory entries that exist while a merge, cherry-pick, revert, or rebase is open. */
    public static final List<String> OPERATION_MARKERS = ImmutableList.of("CHERRY_PICK_HEAD", "MERGE_HEAD", "REVERT_HEAD", "rebase-merge", "rebase-apply");
    private static final int MAXIMUM_ERROR_BYTES = 64 * 1024;
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration DRAIN_TIMEOUT = Duration.ofSeconds(2);
    // Local object reads never fetch from a promisor remote or follow replacement objects.
    private static final Map<String, String> LOCAL_ONLY = ImmutableMap.of("GIT_NO_LAZY_FETCH", "1", "GIT_NO_REPLACE_OBJECTS", "1");
    // macOS's /usr/bin/git looks up the developer tools on every call, which costs more than most Git commands themselves.
    private static final Supplier<String> DEFAULT_EXECUTABLE = Suppliers.memoize(() -> defaultExecutable(System.getenv().getOrDefault("PATH", "")));
    // Bash job control gives the command its own group, including helpers reparented after Git exits.
    private static final String COMMAND_LAUNCHER = """
            sh_pid=
            stop_group() {
                trap '' HUP INT TERM
                sh_pid=${sh_pid:-$!}
                [ -n "$sh_pid" ] || return
                if kill -0 -- "-$sh_pid" 2>/dev/null; then
                    kill -TERM -- "-$sh_pid" 2>/dev/null || :
                    sh_deadline=$((SECONDS + 2))
                    while kill -0 -- "-$sh_pid" 2>/dev/null && [ "$SECONDS" -lt "$sh_deadline" ]; do
                        /bin/sleep 0.05
                    done
                    kill -KILL -- "-$sh_pid" 2>/dev/null || :
                fi
                wait "$sh_pid" 2>/dev/null || :
                while kill -0 -- "-$sh_pid" 2>/dev/null; do
                    kill -KILL -- "-$sh_pid" 2>/dev/null || :
                    /bin/sleep 0.05
                done
            }
            trap stop_group EXIT
            trap 'exit 143' HUP INT TERM
            set -m
            # Silence the shell first: a command that ends before the next line would otherwise
            # add bash's "[1]+ Done" notice to an output merged with stderr.
            exec 3>&2 2>/dev/null
            exec -- "$@" <&0 2>&3 3>&- &
            sh_pid=$!
            exec 3>&-
            wait "$sh_pid"
            exit "$?"
            """;

    private static final List<String> NO_HOOKS = ImmutableList.of("-c", "core.hooksPath=/dev/null");

    private final String executable;
    // Asked again now and then, as the user may set another place for hooks.
    private final Cache<Path, List<String>> hooks = CacheBuilder.newBuilder().expireAfterWrite(Duration.ofMinutes(1)).maximumSize(1_000).build();

    public GitCommandRunner()
    {
        this(DEFAULT_EXECUTABLE.get());
    }

    public GitCommandRunner(String executable)
    {
        this.executable = requireNonNull(executable, "executable is null");
    }

    /** The Git that {@code path} finds first, or the developer tools' own Git when that is the macOS launcher. */
    static String defaultExecutable(String path)
    {
        Optional<Path> first = Executables.onPath("git", path);
        if (!first.equals(Optional.of(Path.of("/usr/bin/git")))) {
            return "git";
        }
        try {
            Result developerDirectory = execute(new ProcessBuilder("/usr/bin/xcode-select", "--print-path"), Duration.ofSeconds(10), 4096, "xcode-select", true, 0);
            if (developerDirectory.successful()) {
                Path git = Path.of(developerDirectory.output().strip(), "usr", "bin", "git");
                if (Files.isExecutable(git)) {
                    return git.toString();
                }
            }
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return "git";
    }

    public Result run(Path worktree, String... arguments)
    {
        return run(worktree, ImmutableList.copyOf(arguments));
    }

    public Result run(Path worktree, List<String> arguments)
    {
        return run(worktree, COMMAND_TIMEOUT, arguments);
    }

    /**
     * Runs one Git command with an explicit timeout.
     *
     * <p>The default suits local commands. A fetch talks to a remote and needs
     * longer on a large repository.
     *
     * @param worktree directory to run in
     * @param timeout positive timeout for this command
     * @param arguments argv after {@code git -C <worktree>}
     * @return exit code and bounded combined output
     */
    public Result run(Path worktree, Duration timeout, List<String> arguments)
    {
        return run(worktree, timeout, ImmutableMap.of(), arguments);
    }

    /**
     * Runs one Git command with extra environment variables, for commands whose
     * behavior only the environment controls (such as authorship of
     * {@code commit-tree}).
     */
    public Result run(Path worktree, Duration timeout, Map<String, String> environment, List<String> arguments)
    {
        return run(worktree, timeout, MAXIMUM_OUTPUT_BYTES, environment, arguments, false, 0, false);
    }

    /**
     * Runs one Git command whose standard output is parsed, such as a NUL-separated listing, so a warning
     * Git prints on standard error with a successful exit cannot corrupt it.
     *
     * @return on success the bounded standard output; on failure the bounded standard error
     */
    public Result runStdout(Path worktree, String... arguments)
    {
        return runStdout(worktree, 0, arguments);
    }

    /** Preserves stdout for an additional data-producing exit code, such as merge-tree reporting conflicts with exit 1. */
    public Result runStdout(Path worktree, int stdoutExitCode, String... arguments)
    {
        return run(worktree, COMMAND_TIMEOUT, MAXIMUM_OUTPUT_BYTES, ImmutableMap.of(), ImmutableList.copyOf(arguments), true, stdoutExitCode, false);
    }

    private Result run(Path worktree, Duration timeout, int maximumOutputBytes, Map<String, String> environment, List<String> arguments, boolean separateErrors, int stdoutExitCode,
            boolean lowPriority)
    {
        checkArgument(maximumOutputBytes > 0, "maximumOutputBytes is not positive");
        return run(worktree, timeout, input -> capture(input, maximumOutputBytes), DRAIN_TIMEOUT, environment, arguments, separateErrors, stdoutExitCode, lowPriority);
    }

    private Result run(Path worktree, Duration timeout, Function<InputStream, CapturedOutput> reader, Duration drain, Map<String, String> environment, List<String> arguments,
            boolean separateErrors, int stdoutExitCode, boolean lowPriority)
    {
        requireNonNull(worktree, "worktree is null");
        requireNonNull(timeout, "timeout is null");
        checkArgument(!timeout.isZero() && !timeout.isNegative(), "timeout is not positive");
        requireNonNull(environment, "environment is null");
        requireNonNull(arguments, "arguments is null");
        Optional<Path> ownFiles = WorktreeGitFiles.directory(worktree);
        Optional<String> unsafe = ownFiles.flatMap(WorktreeGitFiles::withoutLinks);
        if (unsafe.isPresent()) {
            return Result.failed(unsafe.orElseThrow());
        }
        Map<String, String> clone = ownFiles.flatMap(WorktreeGitFiles::common).map(common -> ImmutableMap.of("GIT_COMMON_DIR", common.toString())).orElse(ImmutableMap.of());
        ImmutableList.Builder<String> command = ImmutableList.builderWithExpectedSize(arguments.size() + 8);
        if (lowPriority) {
            command.addAll(HostTools.CURRENT.lowPriority());
        }
        command.add(executable, "-C", worktree.toString())
                .addAll(ownFiles.isPresent() ? outsideHooks(worktree, clone) : ImmutableList.of())
                .addAll(outsideSubmodules(arguments));
        ProcessBuilder builder = new ProcessBuilder(command.build());
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        builder.environment().put("LC_ALL", "C");
        builder.environment().putAll(clone);
        builder.environment().putAll(environment);
        try {
            return execute(builder, timeout, reader, drain, "Git", separateErrors, stdoutExitCode);
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.failed("Git was interrupted");
        }
    }

    /**
     * Keeps Git from running hooks that lie in the worktree itself, as tools that keep a repository's hooks beside its code have them: an agent, or
     * whoever wrote the code under review, wrote those. Hooks anywhere else are the user's own, and run.
     */
    private List<String> outsideHooks(Path worktree, Map<String, String> clone)
    {
        List<String> known = hooks.getIfPresent(worktree);
        if (known != null) {
            return known;
        }
        try {
            ProcessBuilder builder = new ProcessBuilder(executable, "-C", worktree.toString(), "rev-parse", "--git-path", "hooks");
            builder.environment().putAll(clone);
            Result place = execute(builder, COMMAND_TIMEOUT, 4096, "Git", true, 0);
            if (!place.successful()) {
                return NO_HOOKS;
            }
            Path named = Path.of(place.output().strip());
            Path folder = Files.exists(worktree.resolve(named)) ? worktree.resolve(named).toRealPath() : worktree.resolve(named).normalize();
            List<String> options = !named.isAbsolute() || folder.startsWith(worktree.toRealPath()) ? NO_HOOKS : ImmutableList.of();
            hooks.put(worktree, options);
            return options;
        }
        catch (IOException | RuntimeException unknown) {
            return NO_HOOKS;
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return NO_HOOKS;
        }
    }

    /**
     * Keeps Git out of a worktree's submodules. Each has settings and hooks of its own, written by whoever writes the worktree: an agent, or code
     * that it tried. To say what changed inside, Git starts another one there, which runs the programs those name, outside every sandbox. No setting
     * stops that for each submodule, so each command that would look is told not to. Three take no such word: {@code add} and {@code stash push} get
     * {@link #outsideSubmodules(Path) the paths} instead, and a cherry-pick may not start once one is {@link #checkedOutSubmodule checked out}.
     */
    private static List<String> outsideSubmodules(List<String> arguments)
    {
        int command = 0;
        while (command < arguments.size() && arguments.get(command).startsWith("-")) {
            command += arguments.get(command).equalsIgnoreCase("-c") ? 2 : 1;
        }
        if (command >= arguments.size()) {
            return arguments;
        }
        return switch (arguments.get(command)) {
            case "status", "diff", "diff-index", "diff-files" -> with(arguments, command + 1, "--ignore-submodules=dirty");
            case "checkout" -> with(arguments, command + 1, "--quiet");
            case "stash" -> arguments.subList(command, arguments.size()).contains("apply") ? with(arguments, command + 2, "--quiet") : asNamed(arguments, command);
            case "add" -> asNamed(arguments, command);
            case "rebase" -> with(arguments, command, "-c", "commit.status=false");
            default -> arguments;
        };
    }

    /** Git on a Mac composes the letters of a path it's given, and then doesn't know a submodule by it whose name its index has otherwise. */
    private static List<String> asNamed(List<String> arguments, int command)
    {
        return arguments.stream().allMatch(argument -> Normalizer.isNormalized(argument, Normalizer.Form.NFC)) ? arguments
                : with(arguments, command, "-c", "core.precomposeUnicode=false");
    }

    private static List<String> with(List<String> arguments, int index, String... more)
    {
        return ImmutableList.<String>builder().addAll(arguments.subList(0, index)).add(more).addAll(arguments.subList(index, arguments.size())).build();
    }

    /** All of a worktree but its submodules, as the last arguments of a command that would look inside them. */
    public List<String> outsideSubmodules(Path worktree)
    {
        return Stream.concat(Stream.of("--", "."), submodules(worktree).stream().map(path -> ":(top,exclude,literal)" + path)).collect(toImmutableList());
    }

    /** A submodule that's checked out in a worktree, so that Git would look inside it. */
    public Optional<String> checkedOutSubmodule(Path worktree)
    {
        return submodules(worktree).stream().filter(path -> Files.exists(worktree.resolve(path).resolve(".git"), LinkOption.NOFOLLOW_LINKS)).findFirst();
    }

    private List<String> submodules(Path worktree)
    {
        ImmutableSet.Builder<String> paths = ImmutableSet.builder();
        // Read as it comes: a large repository lists more files than are kept of any output.
        Result listed = streamLocalStdout(worktree, COMMAND_TIMEOUT, ImmutableList.of("ls-files", "--stage", "-z"), input -> new Scanner(input, StandardCharsets.UTF_8)
                .useDelimiter("\0").tokens().filter(entry -> entry.startsWith("160000 ")).forEach(entry -> paths.add(entry.substring(entry.indexOf('\t') + 1))));
        checkState(listed.successful(), "Cannot list the submodules: %s", listed.output().strip());
        return paths.build().asList();
    }

    /** Runs a bounded local object read without replacement objects or on-demand fetching from a promisor remote. */
    public Result runLocalBounded(Path worktree, Duration timeout, int maximumOutputBytes, List<String> arguments)
    {
        return run(worktree, timeout, maximumOutputBytes, LOCAL_ONLY, arguments, false, 0, false);
    }

    /** Local object reads with separate errors, so successful Git warnings cannot corrupt structured stdout. */
    public Result runLocalBoundedStdout(Path worktree, Duration timeout, int maximumOutputBytes, List<String> arguments)
    {
        return run(worktree, timeout, maximumOutputBytes, LOCAL_ONLY, arguments, true, 0, false);
    }

    /** Reads local objects without retaining stdout. The reader must inspect the whole stream and may reject it before Git exits. */
    public Result streamLocalStdout(Path worktree, Duration timeout, List<String> arguments, OutputReader reader)
    {
        // What the reader does takes time of its own, which a slow Mac needs after Git is done.
        return run(worktree, timeout, input -> {
            try (input) {
                reader.read(input);
                return new CapturedOutput("", input.read() != -1);
            }
            catch (IOException failure) {
                throw new IllegalStateException("Cannot read command output", failure);
            }
        }, timeout, LOCAL_ONLY, arguments, true, 0, false);
    }

    @FunctionalInterface
    public interface OutputReader
    {
        void read(InputStream input)
                throws IOException;
    }

    /** A local read at low priority, below work the user waits on, such as measuring disk use. */
    public Result runLocalAtLowPriority(Path worktree, Duration timeout, int maximumOutputBytes, List<String> arguments)
    {
        return run(worktree, timeout, maximumOutputBytes, LOCAL_ONLY, arguments, true, 0, true);
    }

    /**
     * Resolves several {@code --git-path} locations with one {@code rev-parse}.
     *
     * <p>Callers test a handful of operation markers together. Asking for them
     * one at a time costs a process each, and process startup dominates a
     * command this cheap.
     *
     * @param worktree directory to run in
     * @param markers non-empty {@code --git-path} arguments
     * @return one normalized path per marker, in order, or an empty list when
     *         Git did not report exactly one path per marker
     */
    public List<Path> gitPaths(Path worktree, List<String> markers)
    {
        requireNonNull(worktree, "worktree is null");
        requireNonNull(markers, "markers is null");
        checkArgument(!markers.isEmpty(), "markers is empty");
        ImmutableList.Builder<String> arguments = ImmutableList.builderWithExpectedSize(1 + (2 * markers.size()));
        arguments.add("rev-parse");
        for (String marker : markers) {
            arguments.add("--git-path", marker);
        }
        Result result = run(worktree, arguments.build());
        if (!result.successful()) {
            return ImmutableList.of();
        }
        List<String> reported = result.output().strip().lines().toList();
        // A path holding a line break would misalign the answers, so only a
        // one-to-one reply can be trusted.
        if (reported.size() != markers.size()) {
            return ImmutableList.of();
        }
        return reported.stream()
                .map(line -> worktree.resolve(line).normalize())
                .collect(toImmutableList());
    }

    /** The SHA a successful {@code ls-remote} names for {@code ref}, when its whole reply is that one ref with a full SHA. */
    public static Optional<String> remoteSha(Result result, String ref)
    {
        String[] fields = result.output().strip().split("\\s+", -1);
        boolean clear = result.successful() && !result.truncated() && fields.length == 2 && fields[1].equals(ref) && isSha(fields[0]);
        return clear ? Optional.of(fields[0]) : Optional.empty();
    }

    /**
     * Returns the requested {@code --git-path} markers that currently exist, in request order,
     * or empty when Git cannot say where they live. Callers must treat empty as unsafe.
     */
    public Optional<Set<String>> openMarkers(Path worktree, List<String> markers)
    {
        List<Path> paths = gitPaths(worktree, markers);
        if (paths.isEmpty()) {
            return Optional.empty();
        }
        Set<String> open = new LinkedHashSet<>();
        for (int marker = 0; marker < paths.size(); marker++) {
            // Git checks a marker's own entry, so a symlink marker counts even when its target is gone.
            if (Files.exists(paths.get(marker), LinkOption.NOFOLLOW_LINKS)) {
                open.add(markers.get(marker));
            }
        }
        return Optional.of(open);
    }

    /**
     * Reports whether {@code fromSha..toSha} adds no conflict marker.
     *
     * <p>Only leftover conflict markers may fail this check. Whitespace the source author wrote is
     * copied faithfully, and a repository's own {@code core.whitespace} must not change what Shifting accepts.
     */
    public boolean withoutConflictMarkers(Path worktree, String fromSha, String toSha)
    {
        return run(worktree, "-c", "core.whitespace=-trailing-space,-space-before-tab,-indent-with-non-tab,-tab-in-indent", "diff", "--check", fromSha + ".." + toSha)
                .successful();
    }

    /** The object {@code revision} names, or empty when it names none or Git fails. */
    public Optional<String> resolve(Path worktree, String revision)
    {
        Result result = run(worktree, "rev-parse", "--verify", "--quiet", revision);
        return result.successful() && !result.output().isBlank() ? Optional.of(result.output().strip()) : Optional.empty();
    }

    /** False both when {@code ancestor} is not an ancestor and when Git cannot tell. */
    public boolean isAncestor(Path worktree, String ancestor, String descendant)
    {
        return run(worktree, "merge-base", "--is-ancestor", ancestor, descendant).successful();
    }

    public List<ConflictedPath> conflicts(Path worktree)
    {
        Result unmerged = runStdout(worktree, "ls-files", "-u", "-z");
        if (!unmerged.successful() || unmerged.output().isBlank()) {
            return ImmutableList.of();
        }
        Map<String, List<IndexStage>> stages = new LinkedHashMap<>();
        for (String line : unmerged.output().split("\0")) {
            int tab = line.indexOf('\t');
            if (tab < 0) {
                continue;
            }
            String[] fields = line.substring(0, tab).strip().split("\\s+");
            if (fields.length < 3) {
                continue;
            }
            stages.computeIfAbsent(line.substring(tab + 1), ignored -> new ArrayList<>())
                    .add(new IndexStage(Integer.parseInt(fields[2]), fields[0], fields[1]));
        }
        ImmutableList.Builder<ConflictedPath> result = ImmutableList.builder();
        stages.forEach((path, present) -> {
            present.sort(Comparator.comparingInt(IndexStage::stage));
            Set<Integer> numbers = present.stream()
                    .map(IndexStage::stage)
                    .collect(toCollection(LinkedHashSet::new));
            result.add(new ConflictedPath(path, classify(numbers, present.getFirst().mode()), present));
        });
        return result.build();
    }

    private static ConflictedPath.Type classify(Set<Integer> stages, String mode)
    {
        if ("160000".equals(mode)) {
            return ConflictedPath.Type.SUBMODULE;
        }
        if (!stages.contains(1)) {
            return ConflictedPath.Type.ADD_ADD;
        }
        return stages.contains(2) && stages.contains(3) ? ConflictedPath.Type.CONTENT : ConflictedPath.Type.MODIFY_DELETE;
    }

    /** Git normalizes patch positions, but whitespace stays significant for literals and indentation-sensitive code. */
    public Result patchId(Path repository, String patch)
    {
        try {
            Path input = Files.createTempFile("shifting-patch-id-", ".diff");
            try {
                Files.writeString(input, patch, StandardCharsets.UTF_8);
                return execute(new ProcessBuilder(executable, "-C", repository.toString(), "patch-id", "--verbatim")
                        .redirectInput(input.toFile()), COMMAND_TIMEOUT, 1024, "Git patch-id", true, 0);
            }
            finally {
                Files.deleteIfExists(input);
            }
        }
        catch (IOException failure) {
            return Result.failed("Git patch-id input could not be read: " + message(failure));
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Result.failed("Git patch-id was interrupted");
        }
    }

    /**
     * How one text became the other, written as in GitHub's list of changed files, which joins two changes when a single unchanged line
     * would be left out between them. The user's own diff settings do not change it. Exit code 1 means that the texts differ.
     */
    public Result compare(byte[] before, byte[] after)
    {
        try {
            Path folder = Files.createTempDirectory("shifting-compare-");
            Path oldText = folder.resolve("before");
            Path newText = folder.resolve("after");
            try {
                Files.write(oldText, before);
                Files.write(newText, after);
                return run(folder, COMMAND_TIMEOUT, MAXIMUM_OUTPUT_BYTES, LOCAL_ONLY, ImmutableList.of("-c", "core.autocrlf=false",
                        "diff", "--no-color", "--no-ext-diff", "--no-textconv", "--unified=3", "--inter-hunk-context=1", "--diff-algorithm=myers",
                        "--no-index", "--", "before", "after"), true, 1, false);
            }
            finally {
                Files.deleteIfExists(oldText);
                Files.deleteIfExists(newText);
                Files.deleteIfExists(folder);
            }
        }
        catch (IOException failure) {
            return Result.failed("Git could not read the texts to compare: " + message(failure));
        }
    }

    /** Runs an arbitrary argv-based command in one working directory. */
    public Result runCommand(Path workingDirectory, List<String> command, Duration timeout, int maximumOutputBytes)
            throws InterruptedException
    {
        return runCommand(workingDirectory, ImmutableMap.of(), command, timeout, maximumOutputBytes);
    }

    /** Runs an arbitrary argv-based command with extra environment variables on top of the inherited ones. */
    public Result runCommand(Path workingDirectory, Map<String, String> environment, List<String> command, Duration timeout, int maximumOutputBytes)
            throws InterruptedException
    {
        requireNonNull(workingDirectory, "workingDirectory is null");
        requireNonNull(environment, "environment is null");
        requireNonNull(command, "command is null");
        checkArgument(!command.isEmpty(), "command is empty");
        requireNonNull(timeout, "timeout is null");
        checkArgument(!timeout.isZero() && !timeout.isNegative(), "timeout is not positive");
        checkArgument(maximumOutputBytes > 0, "maximumOutputBytes is not positive");
        ProcessBuilder builder = new ProcessBuilder(command).directory(workingDirectory.toFile());
        builder.environment().putAll(environment);
        return execute(builder, timeout, maximumOutputBytes, "Command", false, 0);
    }

    private static Result execute(ProcessBuilder builder, Duration timeout, int maximumOutputBytes, String name, boolean separateErrors, int stdoutExitCode)
            throws InterruptedException
    {
        return execute(builder, timeout, input -> capture(input, maximumOutputBytes), DRAIN_TIMEOUT, name, separateErrors, stdoutExitCode);
    }

    private static Result execute(ProcessBuilder builder, Duration timeout, Function<InputStream, CapturedOutput> reader, Duration drain, String name, boolean separateErrors,
            int stdoutExitCode)
            throws InterruptedException
    {
        Process process;
        try {
            // Privileged mode skips BASH_ENV and imported shell functions; argv and stdin stay literal.
            builder.command(ImmutableList.<String>builder()
                    .add("/bin/bash", "--noprofile", "--norc", "-p", "-c", COMMAND_LAUNCHER, "shifting-command")
                    .addAll(builder.command()).build());
            builder.redirectErrorStream(!separateErrors);
            process = builder.start();
        }
        catch (IOException | RuntimeException failure) {
            return Result.failed(name + " could not start: " + message(failure));
        }
        try {
            process.getOutputStream().close();
        }
        catch (IOException failure) {
            terminate(process);
            return Result.failed(name + " input could not be closed: " + message(failure));
        }

        CompletableFuture<CapturedOutput> output = drain(process.getInputStream(), reader);
        // A merged error stream reads as empty at once.
        CompletableFuture<CapturedOutput> errors = drain(process.getErrorStream(), input -> capture(input, MAXIMUM_ERROR_BYTES));
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                terminate(process);
                return Result.failed(name + " timed out");
            }
            CapturedOutput captured = output.get(drain.toMillis(), TimeUnit.MILLISECONDS);
            CapturedOutput error = errors.get(DRAIN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (separateErrors && process.exitValue() != 0 && process.exitValue() != stdoutExitCode) {
                return new Result(process.exitValue(), error.text(), error.truncated());
            }
            return new Result(process.exitValue(), captured.text(), captured.truncated());
        }
        catch (InterruptedException e) {
            terminate(process);
            throw e;
        }
        catch (ExecutionException | TimeoutException e) {
            terminate(process);
            if (e.getCause() instanceof IllegalArgumentException refusal) {
                throw refusal;
            }
            return Result.failed(name + " output could not be read: " + message(e));
        }
    }

    private static CompletableFuture<CapturedOutput> drain(InputStream input, Function<InputStream, CapturedOutput> reader)
    {
        CompletableFuture<CapturedOutput> captured = new CompletableFuture<>();
        Thread.ofVirtual().name("shifting-command-output").start(() -> {
            try {
                captured.complete(reader.apply(input));
            }
            catch (RuntimeException failure) {
                captured.completeExceptionally(failure);
            }
        });
        return captured;
    }

    private static void terminate(Process process)
    {
        List<ProcessHandle> descendants = process.descendants().collect(toImmutableList());
        CompletableFuture<?>[] children = descendants.stream().map(ProcessHandle::onExit).toArray(CompletableFuture<?>[]::new);
        process.destroy();
        // The launcher exits only after its group is gone; interruption must not release the worktree lock early.
        process.onExit().join();
        // A hook may have moved a child into a different process group.
        descendants.forEach(ProcessHandle::destroyForcibly);
        CompletableFuture.allOf(children).join();
    }

    private static CapturedOutput capture(InputStream input, int maximumOutputBytes)
    {
        try (input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            boolean truncated = false;
            int read;
            while ((read = input.read(buffer)) >= 0) {
                int remaining = maximumOutputBytes - output.size();
                if (remaining > 0) {
                    output.write(buffer, 0, Math.min(read, remaining));
                }
                truncated |= read > remaining;
            }
            return new CapturedOutput(output.toString(StandardCharsets.UTF_8), truncated);
        }
        catch (IOException e) {
            throw new IllegalStateException("Cannot read command output", e);
        }
    }

    public record Result(int exitCode, String output, boolean truncated)
    {
        public Result
        {
            requireNonNull(output, "output is null");
        }

        public static Result failed(String reason)
        {
            return new Result(-1, reason, false);
        }

        public String requireOutput(Function<String, ? extends RuntimeException> failure)
        {
            if (!successful()) {
                throw failure.apply(output.isBlank() ? "Git exited with status " + exitCode : output.strip());
            }
            if (truncated) {
                throw failure.apply("Git output was truncated");
            }
            return output;
        }

        public boolean successful()
        {
            return exitCode == 0;
        }
    }

    private record CapturedOutput(String text, boolean truncated) {}
}

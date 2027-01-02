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
package io.github.shiftinglabs.shifting.app.memory;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.git.command.GitText;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.PullDiscussion;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.ReviewThread;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.ThreadAnchor;
import io.github.shiftinglabs.shifting.app.utils.ContextText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * What a pull request's author changed after a maintainer's review thread began, read from the workspace's clone: the pull request's
 * files that changed from the commit the thread's first comment was written on to the pull request's last head, and the changed lines
 * at or next to the commented ones. A commit the clone lacks is fetched through Git, never GitHub's API.
 */
@Component
public class LaterChanges
{
    static final int MAX_BYTES = 800;
    static final int MAX_FILES = 8;
    // A change this close to the commented lines still answers the comment, such as a guard added just above them.
    private static final int NEAR = 3;
    private static final Pattern HUNK = Pattern.compile("@@ -(\\d+)(?:,(\\d+))? \\+\\d+(?:,\\d+)? @@.*");
    private static final Logger log = LoggerFactory.getLogger(LaterChanges.class);

    private final GitCommandRunner git;

    public LaterChanges(GitCommandRunner git)
    {
        this.git = requireNonNull(git, "git is null");
    }

    /** What changed after each named review thread of the merged pull requests, by thread id; a thread whose commits cannot be read has none. */
    public Map<String, String> read(Path repository, String remote, List<PullDiscussion> discussions, Set<String> threadIds)
    {
        Map<String, String> changes = new HashMap<>();
        for (PullDiscussion discussion : discussions) {
            List<ReviewThread> threads = discussion.threads().stream()
                    .filter(thread -> threadIds.contains(thread.id()) && thread.anchor().isPresent() && thread.path().isPresent())
                    .collect(toImmutableList());
            if (!discussion.merged() || discussion.lastHead().isEmpty() || threads.isEmpty()) {
                continue;
            }
            String head = discussion.lastHead().orElseThrow();
            if (!present(repository, head) && !(fetch(repository, remote, "refs/pull/" + discussion.number() + "/head") && present(repository, head))) {
                continue;
            }
            // A review's comments usually share a commit, so each pair of commits is compared once.
            Map<String, List<String>> changedFiles = new HashMap<>();
            for (ReviewThread thread : threads) {
                ThreadAnchor anchor = thread.anchor().orElseThrow();
                if (present(repository, anchor.commit()) || (fetch(repository, remote, anchor.commit()) && present(repository, anchor.commit()))) {
                    List<String> changed = changedFiles.computeIfAbsent(anchor.commit(), commit -> changed(repository, commit, head, discussion.files()));
                    changes.put(thread.id(), describe(repository, head, thread.path().orElseThrow(), anchor, changed));
                }
            }
        }
        return ImmutableMap.copyOf(changes);
    }

    private String describe(Path repository, String head, String path, ThreadAnchor anchor, List<String> changed)
    {
        if (anchor.commit().equals(head)) {
            return "No commits after this comment.";
        }
        if (changed.isEmpty()) {
            return "None of the pull request's files changed after this comment.";
        }
        StringBuilder text = new StringBuilder("Changed after this comment: ")
                .append(String.join(", ", changed.subList(0, Math.min(MAX_FILES, changed.size()))))
                .append(changed.size() > MAX_FILES ? ", and " + (changed.size() - MAX_FILES) + " more" : "").append(".\n");
        if (changed.stream().noneMatch(file -> file.startsWith(path + " "))) {
            text.append("The commented file did not change.");
        }
        else {
            List<String> hunks = near(repository, anchor, head, path);
            text.append(hunks.isEmpty() ? "The commented lines did not change." : "At the commented lines:\n" + String.join("\n", hunks));
        }
        return ContextText.excerpt(text.toString(), MAX_BYTES);
    }

    /** The pull request's files that changed between the two commits, most changed lines first, as "path +added -removed". */
    private List<String> changed(Path repository, String from, String to, List<String> files)
    {
        // Only the pull request's own files: a merge or rebase onto a newer base changes others too.
        List<String> arguments = Stream.concat(Stream.of("diff", "--numstat", "--no-renames", "--no-ext-diff", from, to, "--"), files.stream()).collect(toImmutableList());
        GitCommandRunner.Result result = git.runStdout(repository, arguments.toArray(String[]::new));
        if (!result.successful()) {
            log.info("Learn could not compare {} with {}: {}", from, to, result.output().strip());
            return ImmutableList.of();
        }
        record Count(String path, int lines, String label) {}
        List<Count> counts = new ArrayList<>();
        for (String line : GitText.lines(result.output())) {
            String[] fields = line.split("\t", 3);
            if (fields.length == 3) {
                boolean binary = fields[0].equals("-");
                counts.add(binary ? new Count(fields[2], 0, fields[2] + " (binary)")
                        : new Count(fields[2], Integer.parseInt(fields[0]) + Integer.parseInt(fields[1]), fields[2] + " +" + fields[0] + " -" + fields[1]));
            }
        }
        return counts.stream().sorted(Comparator.comparingInt(Count::lines).reversed()).map(Count::label).collect(toImmutableList());
    }

    /** The hunks of the file's change that touch the commented lines or lie next to them; every hunk when the lines are unknown. */
    private List<String> near(Path repository, ThreadAnchor anchor, String head, String path)
    {
        GitCommandRunner.Result result = git.runStdout(repository, "diff", "--unified=0", "--no-color", "--no-renames", "--no-ext-diff", anchor.commit(), head, "--", path);
        if (!result.successful()) {
            return ImmutableList.of();
        }
        // A comment on removed lines counts lines of the base, which this comparison does not have.
        boolean placed = anchor.side().equals("RIGHT") && anchor.line().isPresent();
        int last = anchor.line().orElse(0);
        int first = anchor.startLine().orElse(last);
        List<List<String>> kept = new ArrayList<>();
        List<String> hunk = new ArrayList<>();
        // The file header's ---/+++ lines come before the first hunk, while nothing is kept yet.
        boolean keep = false;
        for (String line : GitText.lines(result.output())) {
            Matcher header = HUNK.matcher(line);
            if (header.matches()) {
                int start = Integer.parseInt(header.group(1));
                int count = header.group(2) == null ? 1 : Integer.parseInt(header.group(2));
                keep = !placed || (start <= last + NEAR && start + Math.max(count, 1) - 1 >= first - NEAR);
                hunk = new ArrayList<>(ImmutableList.of(line));
                if (keep) {
                    kept.add(hunk);
                }
            }
            else if (keep && (line.startsWith("+") || line.startsWith("-"))) {
                hunk.add(line);
            }
        }
        return kept.stream().map(lines -> String.join("\n", lines)).collect(toImmutableList());
    }

    private boolean present(Path repository, String commit)
    {
        return git.run(repository, "cat-file", "-e", commit + "^{commit}").successful();
    }

    private boolean fetch(Path repository, String remote, String what)
    {
        // No ref is written: the objects serve this comparison only.
        GitCommandRunner.Result fetched = git.run(repository, "fetch", "--no-tags", "--no-recurse-submodules", "--no-write-fetch-head", remote, what);
        if (!fetched.successful()) {
            log.info("Learn could not fetch {} from {}: {}", what, remote, fetched.output().strip());
        }
        return fetched.successful();
    }
}

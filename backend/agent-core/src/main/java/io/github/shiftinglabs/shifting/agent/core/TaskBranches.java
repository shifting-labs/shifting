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
package io.github.shiftinglabs.shifting.agent.core;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * Git-safe task branch names, each in a folder named by the task's short ID: on Linux an agent's sandbox can grant a branch only
 * its whole folder, so the folder holds this one task's branch.
 */
public final class TaskBranches
{
    private static final int MAX_SLUG_WORDS = 4;
    private static final int MAX_SLUG_LENGTH = 32;
    private static final String LOGIN = "[a-z0-9](?:[a-z0-9_.-]{0,37}[a-z0-9_-])?";
    // Branches made before the folder still name their tasks.
    private static final Pattern BRANCH = Pattern.compile(LOGIN + "/shifting/(?:[0-9a-f]{8}/)?[a-z0-9]+(?:-[a-z0-9]+)*");
    // The provisional slug is local; semantic naming runs after the conversation starts.
    private static final Pattern REQUEST_PREFIX = Pattern.compile("^(?:(?:let['’]s|let us|please|(?:can|could|would|will) you|"
            + "(?:i|we) (?:want|need|would like) to|(?:i|we)['’]d like to|help (?:me|us)(?: to)?)\\b[\\s,:;!]*)++");

    private TaskBranches() {}

    public static String generate(TaskId taskId, String hostingLogin, String description)
    {
        requireNonNull(taskId, "taskId is null");
        checkText(description, "description");
        String descriptionLine = TaskTitles.firstLine(description).toLowerCase(Locale.ROOT);
        String slug = Normalizer.normalize(REQUEST_PREFIX.matcher(descriptionLine).replaceFirst(""), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");
        String[] words = slug.split("-");
        String shortSlug = String.join("-", Arrays.copyOf(words, Math.min(words.length, MAX_SLUG_WORDS)));
        if (shortSlug.length() > MAX_SLUG_LENGTH) {
            int boundary = shortSlug.lastIndexOf('-', MAX_SLUG_LENGTH);
            shortSlug = shortSlug.substring(0, boundary > 0 ? boundary : MAX_SLUG_LENGTH);
        }
        if (!shortSlug.equals(slug)) {
            shortSlug = shortSlug.replaceFirst("(?:-(?:a|an|the|and|or|in|on|at|to|for|of|with|from))+$", "");
        }
        return named(taskId, hostingLogin, (shortSlug.isEmpty() ? "task" : shortSlug) + "-" + shortId(taskId));
    }

    /** The branch {@code name} in the task's own folder. */
    public static String named(TaskId taskId, String hostingLogin, String name)
    {
        return prefix(hostingLogin) + shortId(taskId) + "/" + name;
    }

    public static String prefix(String hostingLogin)
    {
        checkText(hostingLogin, "hostingLogin");
        String login = hostingLogin.toLowerCase(Locale.ROOT);
        checkArgument(login.matches(LOGIN) && !login.contains("..") && !login.endsWith(".lock"),
                "hostingLogin is not a safe Git branch component");
        return login + "/shifting/";
    }

    /** Whether the branch still has the name {@link #generate} gave it, which ends with the task's short ID. */
    public static boolean isInitial(TaskId taskId, String branch)
    {
        return branch.endsWith("-" + shortId(taskId));
    }

    private static String shortId(TaskId taskId)
    {
        return taskId.toString().substring(0, 8);
    }

    static boolean isCleanName(String branch)
    {
        return branch.matches("[a-z][a-z0-9]*(?:-[a-z0-9]+)+");
    }

    static boolean matches(String branch)
    {
        return branch.length() <= 128 && !branch.contains("..") && !branch.contains(".lock/") && BRANCH.matcher(branch).matches();
    }
}

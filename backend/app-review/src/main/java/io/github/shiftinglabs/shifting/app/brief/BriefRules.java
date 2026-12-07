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
package io.github.shiftinglabs.shifting.app.brief;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceDataOwner;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * The rules for what makes a pull request not good: those Shifting ships, each on until the user switches it off, then the user's own,
 * one list for every repository and one for each repository alone.
 */
@Service
public class BriefRules
        implements WorkspaceDataOwner
{
    public static final int MAXIMUM = 4000;
    private static final String EVERYWHERE = "brief.rules";
    private static final String REPOSITORY = "workspace.briefRules.";
    private static final String OFF = "brief.rules.off";
    // Each is something a brief can settle from the checks, review threads and changed lines it is given; the words are Shifting's.
    private static final Map<String, String> SHIPPED = ImmutableMap.of(
            "builtin-checks-pass", "All CI checks pass",
            "builtin-tests-come-with-changes", "New behavior and bug fixes come with tests",
            "builtin-no-test-removed", "No test is deleted or skipped, unless the code it tested is gone too",
            "builtin-threads-resolved", "No review thread is left open",
            "builtin-no-secrets", "No keys, tokens or passwords in the changed lines",
            "builtin-one-change", "It does one thing, with nothing unrelated mixed in");

    private final AppSettingsStore store;

    public BriefRules(AppSettingsStore store)
    {
        this.store = requireNonNull(store, "store is null");
    }

    /**
     * The rules as the user wrote them, one a line, and Shifting's own.
     *
     * @param everywhere rules for every repository
     * @param repository rules for this repository alone
     * @param builtIn the rules Shifting ships for every repository, with whether each is on
     */
    public record Rules(String everywhere, String repository, List<BuiltIn> builtIn)
    {
        public Rules
        {
            checkArgument(everywhere != null && repository != null, "Both rule lists are required");
            checkArgument(everywhere.length() <= MAXIMUM && repository.length() <= MAXIMUM, "Keep each rule list under %s characters", MAXIMUM);
            builtIn = ImmutableList.copyOf(builtIn);
        }
    }

    /** A rule Shifting ships: its words are fixed, and the user can only switch it off. */
    public record BuiltIn(String id, String text, boolean on)
    {
        public BuiltIn
        {
            requireNonNull(id, "id is null");
            requireNonNull(text, "text is null");
        }
    }

    public Rules read(String workspaceId)
    {
        return new Rules(store.get(EVERYWHERE).orElse(""), store.get(REPOSITORY + workspaceId).orElse(""), builtIn());
    }

    /** Keeps both lists as given, and the switch of each built-in rule the request names; its words in the request are not read. */
    public synchronized Rules save(String workspaceId, Rules rules)
    {
        rules.builtIn().forEach(rule -> checkArgument(SHIPPED.containsKey(rule.id()), "Unknown built-in rule: %s", rule.id()));
        Set<String> named = rules.builtIn().stream().map(BuiltIn::id).collect(toImmutableSet());
        String off = Stream.concat(off().stream().filter(id -> !named.contains(id)), rules.builtIn().stream().filter(rule -> !rule.on()).map(BuiltIn::id))
                .distinct().collect(joining("\n"));
        keep(EVERYWHERE, rules.everywhere());
        keep(REPOSITORY + workspaceId, rules.repository());
        keep(OFF, off);
        return read(workspaceId);
    }

    /**
     * Adds rules after those the list for every repository, or one repository's, already holds; one it holds already, or a built-in rule
     * that is on, is left out.
     *
     * @return the rules that were new to the list
     * @throws IllegalArgumentException when the list would grow past {@link #MAXIMUM} characters
     */
    public synchronized List<String> add(Optional<String> workspaceId, List<String> rules)
    {
        String key = workspaceId.map(id -> REPOSITORY + id).orElse(EVERYWHERE);
        String kept = store.get(key).orElse("").strip();
        Set<String> held = Stream.concat(kept.lines(), builtIn().stream().filter(BuiltIn::on).map(BuiltIn::text)).map(String::strip).collect(toImmutableSet());
        List<String> added = rules.stream().map(String::strip).filter(line -> !line.isEmpty() && !held.contains(line)).distinct().collect(toImmutableList());
        String text = Stream.concat(Stream.of(kept).filter(line -> !line.isEmpty()), added.stream()).collect(joining("\n"));
        checkArgument(text.length() <= MAXIMUM, "Keep each rule list under %s characters", MAXIMUM);
        keep(key, text);
        return added;
    }

    /** Each rule a brief checks: the built-in ones that are on, then the user's for every repository, then this repository's. */
    public List<String> lines(String workspaceId)
    {
        Rules rules = read(workspaceId);
        return Stream.concat(rules.builtIn().stream().filter(BuiltIn::on).map(BuiltIn::text), Stream.of(rules.everywhere(), rules.repository()).flatMap(String::lines))
                .map(String::strip).filter(line -> !line.isEmpty()).distinct().collect(toImmutableList());
    }

    @Override
    public void deleteWorkspaceData(String workspaceId)
    {
        store.delete(REPOSITORY + workspaceId);
    }

    private List<BuiltIn> builtIn()
    {
        Set<String> off = off();
        return SHIPPED.entrySet().stream().map(rule -> new BuiltIn(rule.getKey(), rule.getValue(), !off.contains(rule.getKey()))).collect(toImmutableList());
    }

    private Set<String> off()
    {
        return store.get(OFF).map(text -> text.lines().collect(toImmutableSet())).orElse(ImmutableSet.of());
    }

    private void keep(String key, String text)
    {
        if (text.isBlank()) {
            store.delete(key);
        }
        else {
            store.put(key, text.strip());
        }
    }
}

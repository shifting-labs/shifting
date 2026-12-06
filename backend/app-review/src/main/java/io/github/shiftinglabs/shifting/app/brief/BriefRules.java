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

import io.github.shiftinglabs.shifting.app.workspace.WorkspaceDataOwner;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/** The user's own rules for what makes a pull request not good: one list for every repository, and one for each repository alone. */
@Service
public class BriefRules
        implements WorkspaceDataOwner
{
    public static final int MAXIMUM = 4000;
    private static final String EVERYWHERE = "brief.rules";
    private static final String REPOSITORY = "workspace.briefRules.";

    private final AppSettingsStore store;

    public BriefRules(AppSettingsStore store)
    {
        this.store = requireNonNull(store, "store is null");
    }

    /**
     * The rules as the user wrote them, one a line.
     *
     * @param everywhere rules for every repository
     * @param repository rules for this repository alone
     */
    public record Rules(String everywhere, String repository)
    {
        public Rules
        {
            checkArgument(everywhere != null && repository != null, "Both rule lists are required");
            checkArgument(everywhere.length() <= MAXIMUM && repository.length() <= MAXIMUM, "Keep each rule list under %s characters", MAXIMUM);
        }
    }

    public Rules read(String workspaceId)
    {
        return new Rules(store.get(EVERYWHERE).orElse(""), store.get(REPOSITORY + workspaceId).orElse(""));
    }

    public synchronized Rules save(String workspaceId, Rules rules)
    {
        keep(EVERYWHERE, rules.everywhere());
        keep(REPOSITORY + workspaceId, rules.repository());
        return read(workspaceId);
    }

    /**
     * Adds rules after those the list for every repository, or one repository's, already holds; one it holds already is left out.
     *
     * @return the rules that were new to the list
     * @throws IllegalArgumentException when the list would grow past {@link #MAXIMUM} characters
     */
    public synchronized List<String> add(Optional<String> workspaceId, List<String> rules)
    {
        String key = workspaceId.map(id -> REPOSITORY + id).orElse(EVERYWHERE);
        String kept = store.get(key).orElse("").strip();
        Set<String> held = kept.lines().map(String::strip).collect(toImmutableSet());
        List<String> added = rules.stream().map(String::strip).filter(line -> !line.isEmpty() && !held.contains(line)).distinct().collect(toImmutableList());
        String text = Stream.concat(Stream.of(kept).filter(line -> !line.isEmpty()), added.stream()).collect(joining("\n"));
        checkArgument(text.length() <= MAXIMUM, "Keep each rule list under %s characters", MAXIMUM);
        keep(key, text);
        return added;
    }

    /** Each rule in the user's words, those for every repository first. */
    public List<String> lines(String workspaceId)
    {
        Rules rules = read(workspaceId);
        return Stream.of(rules.everywhere(), rules.repository()).flatMap(String::lines).map(String::strip).filter(line -> !line.isEmpty())
                .distinct().collect(toImmutableList());
    }

    @Override
    public void deleteWorkspaceData(String workspaceId)
    {
        store.delete(REPOSITORY + workspaceId);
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

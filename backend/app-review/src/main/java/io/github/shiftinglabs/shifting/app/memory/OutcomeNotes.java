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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * What every outcome note shares, whether reviews or development tasks get it: whether it says keep doing or change, and the notes the user
 * said are wrong, which agents no longer get and the Memory page shows with Show again. Only the hidden notes are stored.
 */
@Component
public class OutcomeNotes
{
    private static final String HIDDEN = "workspace.outcomes.hidden.";
    private static final String UNRATED = "findings:unrated:";
    private static final int MAXIMUM_KEY = 512;
    private static final int MAXIMUM_HIDDEN = 500;
    private static final TypeReference<List<String>> KEYS = new TypeReference<>() {};
    private static final Logger log = LoggerFactory.getLogger(OutcomeNotes.class);

    private final AppSettingsStore settings;
    private final ObjectMapper mapper;

    public OutcomeNotes(AppSettingsStore settings, ObjectMapper mapper)
    {
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
    }

    /** Whether what the user did mostly went well, so keep doing it, or mostly did not, so change. */
    public enum Kind
    {
        KEEP,
        CHANGE
    }

    /** The keys of the notes the user hid in a workspace; an unreadable list hides nothing. */
    public Set<String> hidden(String workspaceId)
    {
        return settings.get(HIDDEN + workspaceId).map(json -> {
            try {
                return mapper.readValue(json, KEYS).stream().flatMap(OutcomeNotes::current).collect(toImmutableSet());
            }
            catch (JsonProcessingException failure) {
                log.warn("The hidden outcome notes of workspace {} could not be read; every note shows", workspaceId, failure);
                return ImmutableSet.<String>of();
            }
        }).orElse(ImmutableSet.of());
    }

    /** 0.5.8 counted every finding without a severity as unrated; a note hidden there stays hidden in each group that took its place. */
    private static Stream<String> current(String key)
    {
        if (!key.startsWith(UNRATED)) {
            return Stream.of(key);
        }
        String kind = key.substring(UNRATED.length());
        return Stream.of(FindingOutcomes.SUGGESTION, FindingOutcomes.NIT, FindingOutcomes.QUESTION).map(group -> "findings:" + group + ":" + kind);
    }

    /** Hides a note the user says is wrong, or shows it again. */
    public synchronized void hide(String workspaceId, String key, boolean hide)
    {
        checkArgument(!key.isBlank() && key.length() <= MAXIMUM_KEY, "Unknown outcome note");
        Set<String> keys = new TreeSet<>(hidden(workspaceId));
        if (hide ? keys.add(key) : keys.remove(key)) {
            checkArgument(keys.size() <= MAXIMUM_HIDDEN, "At most %s notes can be hidden", MAXIMUM_HIDDEN);
            try {
                settings.put(HIDDEN + workspaceId, mapper.writeValueAsString(keys));
            }
            catch (JsonProcessingException failure) {
                throw new IllegalStateException("The hidden outcome notes could not be saved", failure);
            }
        }
    }
}

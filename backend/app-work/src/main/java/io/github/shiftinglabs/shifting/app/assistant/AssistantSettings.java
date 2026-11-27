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
package io.github.shiftinglabs.shifting.app.assistant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.assistant.AssistantDecisions.Level;
import io.github.shiftinglabs.shifting.app.assistant.AssistantDecisions.Move;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick.Kind;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/** The assistant's switches in Settings → Agents → Features and Rules. */
@Component
public class AssistantSettings
{
    private static final Logger log = LoggerFactory.getLogger(AssistantSettings.class);
    private static final String KEY = "assistant.permissions";
    private static final String MOVES = "assistant.decide-for-me.moves";
    private static final TypeReference<Map<Kind, Move>> MOVES_TYPE = new TypeReference<>() {};
    private static final AssistantPermissions OFF = new AssistantPermissions(false, false, false, false, false, false, false, false, false);

    private final AppSettingsStore settings;
    private final ObjectMapper mapper;

    public AssistantSettings(AppSettingsStore settings, ObjectMapper mapper)
    {
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
    }

    public AssistantPermissions permissions()
    {
        return settings.get(KEY).map(value -> {
            try {
                JsonNode saved = mapper.readTree(value);
                if (!(saved instanceof ObjectNode switches)) {
                    log.warn("Ignoring assistant permissions that are not an object");
                    return OFF;
                }
                // A switch added after the user last saved reads as its default, not as off.
                ObjectNode current = mapper.valueToTree(AssistantPermissions.DEFAULT);
                current.setAll(switches);
                return mapper.treeToValue(current, AssistantPermissions.class);
            }
            catch (JsonProcessingException unreadable) {
                // Unreadable switches read as off, which is the safe way for them to fail.
                log.warn("Ignoring unreadable assistant permissions: {}", unreadable.getMessage());
                return OFF;
            }
        }).orElse(AssistantPermissions.DEFAULT);
    }

    public AssistantPermissions save(AssistantPermissions permissions)
    {
        requireNonNull(permissions, "permissions is null");
        try {
            settings.put(KEY, mapper.writeValueAsString(permissions));
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Could not save the assistant permissions", impossible);
        }
        return permissions;
    }

    /** Where the user last moved each kind of decision; a kind they never moved is missing and stays at its start. */
    public Map<Kind, Move> moves()
    {
        return settings.get(MOVES).map(value -> {
            try {
                return ImmutableMap.copyOf(mapper.readValue(value, MOVES_TYPE));
            }
            catch (JsonProcessingException unreadable) {
                // Unreadable moves put every kind back to watching, which is the safe way for them to fail.
                log.warn("Ignoring unreadable Decide for me moves: {}", unreadable.getMessage());
                return Arrays.stream(Kind.values()).collect(toImmutableMap(kind -> kind, kind -> new Move(Level.WATCH, Instant.EPOCH)));
            }
        }).orElse(ImmutableMap.of());
    }

    public void saveMove(Kind kind, Move move)
    {
        requireNonNull(kind, "kind is null");
        requireNonNull(move, "move is null");
        Map<Kind, Move> moves = new EnumMap<>(Kind.class);
        moves.putAll(moves());
        moves.put(kind, move);
        try {
            settings.put(MOVES, mapper.writeValueAsString(moves));
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Could not save the Decide for me moves", impossible);
        }
    }
}

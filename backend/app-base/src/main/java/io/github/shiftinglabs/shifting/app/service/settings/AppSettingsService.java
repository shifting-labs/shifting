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
package io.github.shiftinglabs.shifting.app.service.settings;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** Typed facade over the durable key-value settings for app-wide preferences. */
@Service
public class AppSettingsService
{
    private static final String QUIET_HOURS_KEY = "github.quietHours";
    private static final String PREFERENCES_KEY = "app.preferences";
    private static final String DEVELOPMENT_AUTOMATION_KEY = "agent.developmentAutomation";

    private final AppSettingsStore store;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final LaneAgents lanes;

    public AppSettingsService(AppSettingsStore store, ObjectMapper mapper, Clock clock, LaneAgents lanes)
    {
        this.store = requireNonNull(store, "store is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.lanes = requireNonNull(lanes, "lanes is null");
    }

    public DevelopmentAutomation developmentAutomation()
    {
        return store.get(DEVELOPMENT_AUTOMATION_KEY).map(value -> {
            try {
                JsonNode saved = mapper.readTree(value);
                if (saved instanceof ObjectNode object) {
                    DevelopmentAutomation.upgradeSaved(object);
                }
                return requireNonNull(mapper.readerFor(DevelopmentAutomation.class)
                        .with(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                        .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                        .treeToValue(saved, DevelopmentAutomation.class), "Saved development automation is null");
            }
            catch (JsonProcessingException failure) {
                throw new IllegalStateException("Saved development automation could not be read", failure);
            }
        }).orElse(DevelopmentAutomation.DEFAULT).forDevelopment();
    }

    /** Capture the previous fallback once so existing installations retain their accepted choices. */
    public void initializeAutomation(boolean existingInstall)
    {
        if (store.get(DEVELOPMENT_AUTOMATION_KEY).isEmpty()) {
            saveDevelopmentAutomation(existingInstall
                    ? new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.empty())
                    : DevelopmentAutomation.DEFAULT);
        }
    }

    public DevelopmentAutomation saveDevelopmentAutomation(DevelopmentAutomation automation)
    {
        automation = automation.forDevelopment();
        validateDevelopmentAutomation(automation);
        return save(DEVELOPMENT_AUTOMATION_KEY, automation, "Development automation could not be encoded");
    }

    /** An absent CI lane inherits the development task's lane. Readiness is checked when CI launches. */
    public void validateDevelopmentAutomation(DevelopmentAutomation automation)
    {
        requireNonNull(automation, "automation is null");
        // An unknown or removed lane fails here, before it is saved.
        automation.ciLaneId().ifPresent(lanes::require);
    }

    public QuietHours quietHours()
    {
        return store.get(QUIET_HOURS_KEY)
                .map(this::readQuietHours)
                .orElse(QuietHours.DEFAULT);
    }

    public QuietHours saveQuietHours(QuietHours quietHours)
    {
        requireNonNull(quietHours, "quietHours is null");
        return save(QUIET_HOURS_KEY, quietHours, "quiet hours could not be encoded");
    }

    /** True while background hosting and Jira refresh should stay idle, in local time. */
    public boolean inQuietHours()
    {
        return quietHours().quietAt(clock.instant().atZone(ZoneId.systemDefault()).toLocalTime());
    }

    public AppPreferences preferences()
    {
        return store.get(PREFERENCES_KEY)
                .map(this::readPreferences)
                .orElse(AppPreferences.DEFAULT);
    }

    public AppPreferences savePreferences(AppPreferences preferences)
    {
        requireNonNull(preferences, "preferences is null");
        return save(PREFERENCES_KEY, preferences, "preferences could not be encoded");
    }

    /** How long a finished task's detailed runtime survives before cleanup deletes it. */
    public Duration taskRuntimeRetention()
    {
        return Duration.ofDays(preferences().taskRetentionDays());
    }

    /** How far back the local Recent record reaches. */
    public int recentRetentionDays()
    {
        return preferences().recentRetentionDays();
    }

    private <T> T save(String key, T value, String failureMessage)
    {
        try {
            store.put(key, mapper.writeValueAsString(value));
            return value;
        }
        catch (JsonProcessingException failure) {
            throw new IllegalStateException(failureMessage, failure);
        }
    }

    private AppPreferences readPreferences(String value)
    {
        try {
            JsonNode saved = mapper.readTree(value);
            if (saved instanceof ObjectNode object) {
                object.remove("refreshIntervalMinutes");
                object.putIfAbsent("prWarmCount", mapper.getNodeFactory().numberNode(30));
                object.putIfAbsent("autoMergeDelayMinutes", mapper.getNodeFactory().numberNode(60));
                object.putIfAbsent("focusWindowDays", mapper.getNodeFactory().numberNode(2));
            }
            return mapper.treeToValue(saved, AppPreferences.class);
        }
        catch (JsonProcessingException | IllegalArgumentException corrupt) {
            return AppPreferences.DEFAULT;
        }
    }

    private QuietHours readQuietHours(String value)
    {
        try {
            return mapper.readValue(value, QuietHours.class);
        }
        catch (JsonProcessingException corrupt) {
            return QuietHours.DEFAULT;
        }
    }
}

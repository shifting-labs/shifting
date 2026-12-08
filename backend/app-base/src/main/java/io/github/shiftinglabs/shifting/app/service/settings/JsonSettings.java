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
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A setting kept as JSON in {@link AppSettingsStore}. */
public final class JsonSettings
{
    private static final Logger log = LoggerFactory.getLogger(JsonSettings.class);

    private JsonSettings() {}

    /** The saved value, or {@code fallback} when nothing is saved or what is saved no longer reads. */
    public static <T> T read(AppSettingsStore settings, ObjectMapper mapper, String key, Class<T> type, T fallback)
    {
        return settings.get(key).map(value -> {
            try {
                return mapper.readValue(value, type);
            }
            catch (JsonProcessingException | IllegalArgumentException unreadable) {
                log.warn("Ignoring unreadable setting {}: {}", key, unreadable.getMessage());
                return fallback;
            }
        }).orElse(fallback);
    }

    public static void write(AppSettingsStore settings, ObjectMapper mapper, String key, Object value)
    {
        try {
            settings.put(key, mapper.writeValueAsString(value));
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Could not save setting " + key, impossible);
        }
    }
}

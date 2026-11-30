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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.core.context.ContextLimits;

import java.nio.charset.StandardCharsets;

/** Limits apply to encoded JSON, including escaping, before any CloudKit envelope is created. */
final class CompanionReadBounds
{
    static final int MAX_BYTES = 128 * 1024;

    private CompanionReadBounds() {}

    static boolean fits(ObjectMapper mapper, Object value)
    {
        try {
            return mapper.writeValueAsBytes(value).length <= MAX_BYTES;
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Could not encode companion display data", impossible);
        }
    }

    static boolean identity(String value)
    {
        return value != null && !value.isBlank() && StandardCharsets.UTF_8.newEncoder().canEncode(value)
                && value.getBytes(StandardCharsets.UTF_8).length <= 256 && value.codePoints().noneMatch(Character::isISOControl);
    }

    static boolean path(String path)
    {
        return path != null && !path.isBlank() && complete(path, 2048) && path.codePoints().noneMatch(Character::isISOControl);
    }

    static boolean complete(String value, int maximumBytes)
    {
        return value.equals(text(value, maximumBytes));
    }

    static String text(String value, int maximumBytes)
    {
        return ContextLimits.utf8Prefix(value, maximumBytes);
    }
}

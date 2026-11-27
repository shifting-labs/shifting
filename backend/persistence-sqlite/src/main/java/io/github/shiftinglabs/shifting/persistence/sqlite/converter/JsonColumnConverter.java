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
package io.github.shiftinglabs.shifting.persistence.sqlite.converter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.AttributeConverter;

/**
 * Base for the JPA attribute converters that persist a value as a JSON text column: it holds the null and empty guards and
 * the {@link ObjectMapper} error handling, so a subclass declares only the value type and the label its errors use.
 *
 * @param <T> the attribute type
 */
public abstract class JsonColumnConverter<T>
        implements AttributeConverter<T, String>
{
    private final TypeReference<T> type;
    private final String label;
    private final ObjectMapper mapper;

    JsonColumnConverter(TypeReference<T> type, String label, ObjectMapper mapper)
    {
        this.type = type;
        this.label = label;
        this.mapper = mapper;
    }

    @Override
    public String convertToDatabaseColumn(T value)
    {
        if (value == null) {
            return null;
        }
        try {
            return mapper.writeValueAsString(value);
        }
        catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize " + label, e);
        }
    }

    @Override
    public T convertToEntityAttribute(String json)
    {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return read(json);
        }
        catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to deserialize " + label, e);
        }
    }

    T read(String json)
            throws JsonProcessingException
    {
        return mapper.readValue(json, type);
    }
}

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
package io.github.shiftinglabs.shifting.integration.google.impl;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.shiftinglabs.shifting.integration.google.GoogleBusyTime;

import static com.google.common.base.Preconditions.checkState;

/** Reads fields from the connector's JSON, refusing values of the wrong type or of unreasonable size. */
final class GoogleData
{
    private static final int FIELD_LIMIT = 1024 * 1024;

    private GoogleData() {}

    static String required(JsonNode node, String field)
    {
        return required(node, field, FIELD_LIMIT);
    }

    static String required(JsonNode node, String field, int limit)
    {
        String value = text(node, field, limit);
        checkState(!value.isBlank(), "Google returned incomplete data (%s).", field);
        return value;
    }

    static String text(JsonNode node, String field)
    {
        return text(node, field, FIELD_LIMIT);
    }

    private static String text(JsonNode node, String field, int limit)
    {
        JsonNode value = node.path(field);
        checkState(value.isMissingNode() || value.isNull() || value.isTextual(), "Google returned an invalid %s value.", field);
        String text = value.asText("");
        checkState(text.length() <= limit, "Google returned too much %s data.", field);
        return text;
    }

    /** An event's start and end: RFC 3339 times, or ISO dates for an all-day event. */
    static GoogleBusyTime time(JsonNode event)
    {
        String field = event.path("start").has("date") ? "date" : "dateTime";
        return new GoogleBusyTime(required(event.path("start"), field), required(event.path("end"), field), field.equals("date"));
    }
}

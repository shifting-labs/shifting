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
package io.github.shiftinglabs.shifting.app.web;

import org.springframework.http.HttpStatusCode;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/** The yyyy-MM-dd days the Home pages ask for; a day that does not parse, or a span past its limit, is a 400. */
final class RequestDays
{
    private RequestDays() {}

    static LocalDate day(String value)
    {
        try {
            return LocalDate.parse(value);
        }
        catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(400), "Days are yyyy-MM-dd");
        }
    }

    static void checkSpan(LocalDate first, LocalDate last, int maximumDays)
    {
        if (last.isBefore(first) || !first.plusDays(maximumDays).isAfter(last)) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(400), "Choose up to " + maximumDays + " days, from before to");
        }
    }
}

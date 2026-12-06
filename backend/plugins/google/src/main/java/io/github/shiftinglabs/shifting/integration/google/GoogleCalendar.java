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
package io.github.shiftinglabs.shifting.integration.google;

import static java.util.Objects.requireNonNull;

/**
 * A calendar of one account.
 *
 * @param primary the account's own calendar, whose id is the account's email
 */
public record GoogleCalendar(String id, String name, boolean primary)
{
    public GoogleCalendar
    {
        requireNonNull(id, "id is null");
        requireNonNull(name, "name is null");
    }
}

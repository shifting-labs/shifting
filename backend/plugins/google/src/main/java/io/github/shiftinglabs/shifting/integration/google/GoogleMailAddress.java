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

/** A mailbox as a header names it; {@code name} is empty when the header gives none. */
public record GoogleMailAddress(String name, String email)
{
    public GoogleMailAddress
    {
        requireNonNull(name, "name is null");
        requireNonNull(email, "email is null");
    }
}

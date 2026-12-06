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

import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * A Google account signed in on this Mac.
 *
 * @param profile Shifting's id for the account's sign-in on this Mac
 * @param accountId Google's id for the person, {@code people/…}
 * @param problem Google's words when the account is expired or blocked
 */
public record GoogleAccount(String profile, String accountId, String email, String name, State state, Optional<String> problem)
{
    public enum State
    {
        READY,
        /** Google ended the sign-in; Reconnect signs in again. */
        EXPIRED,
        /** Google refused the account's data by policy, such as an administrator's block. */
        BLOCKED,
    }

    public GoogleAccount
    {
        requireNonNull(profile, "profile is null");
        requireNonNull(accountId, "accountId is null");
        requireNonNull(email, "email is null");
        requireNonNull(name, "name is null");
        requireNonNull(state, "state is null");
        requireNonNull(problem, "problem is null");
    }
}

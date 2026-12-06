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

import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** The connector, the signed-in accounts, and a sign-in in progress or how the last one ended. */
public record GoogleStatus(Connector connector, List<GoogleAccount> accounts, Optional<SignIn> signIn)
{
    public GoogleStatus
    {
        requireNonNull(connector, "connector is null");
        accounts = ImmutableList.copyOf(accounts);
        requireNonNull(signIn, "signIn is null");
    }

    public enum ConnectorState
    {
        MISSING,
        INSTALLING,
        READY,
        FAILED,
    }

    /**
     * @param step the install step running, 1 to {@link #STEPS}, or 0
     * @param failure why the last install or repair failed, with the tool's own output
     */
    public record Connector(ConnectorState state, int step, Optional<String> failure)
    {
        public static final int STEPS = 3;

        public Connector
        {
            requireNonNull(state, "state is null");
            checkArgument(step >= 0 && step <= STEPS, "step is out of range");
            requireNonNull(failure, "failure is null");
        }
    }

    public enum SignInState
    {
        /** Shifting is starting the sign-in or checking the account it returned. */
        CHECKING,
        /** Google's page is open in the browser. */
        WAITING,
        /** Google refused the sign-in; its words are the message. */
        REFUSED,
        FAILED,
    }

    /**
     * @param profile the account signing in again, or empty for a new one
     * @param message Google's or Shifting's words when the sign-in ended without an account
     */
    public record SignIn(Optional<String> profile, SignInState state, Optional<String> message)
    {
        public SignIn
        {
            requireNonNull(profile, "profile is null");
            requireNonNull(state, "state is null");
            requireNonNull(message, "message is null");
        }
    }
}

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

import java.time.Instant;
import java.util.List;

/** The Google connector and the accounts signed in through it. Mail and calendar data are never stored. */
public interface GoogleWorkspace
{
    GoogleStatus status();

    /** Installs the connector, or repairs an installed one in place; accounts stay signed in. */
    GoogleStatus install();

    /** Opens Google's sign-in in the browser for a new account. */
    GoogleStatus addAccount();

    /** Clears one account's sign-in on this Mac and signs it in again in the browser. */
    GoogleStatus reconnect(String profile);

    /** Stops a sign-in that is waiting on the browser. */
    GoogleStatus cancel();

    /** Forgets how the last sign-in ended. */
    GoogleStatus dismiss();

    /** Removes an account and clears its sign-in on this Mac. */
    GoogleStatus remove(String profile);

    /** When the account's primary calendar holds its time, and nothing else about the events. */
    List<GoogleBusyTime> busyTimes(String accountId, Instant from, Instant to);
}

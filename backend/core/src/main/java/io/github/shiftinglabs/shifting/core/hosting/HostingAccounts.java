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
package io.github.shiftinglabs.shifting.core.hosting;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

public interface HostingAccounts
{
    /** Verify the credential's current remote subject, not merely whether a token was supplied. */
    RemoteHostingAccount verify(HostingAccess access);

    default Optional<HostingPermissions> checkPermissions(HostingAccess access)
    {
        return Optional.empty();
    }

    /** The server's release, which picks the implementations ByteQuay uses for it; empty when the provider has one for every release. */
    default Optional<HostingVersion> serverVersion(HostingAccess access)
    {
        return Optional.empty();
    }

    /** The account's own contributions per day in {@code zone} from {@code since} on; empty where the provider has no such read. */
    default Optional<HostingContributions> contributions(HostingAccess access, LocalDate since, ZoneId zone)
    {
        return Optional.empty();
    }
}

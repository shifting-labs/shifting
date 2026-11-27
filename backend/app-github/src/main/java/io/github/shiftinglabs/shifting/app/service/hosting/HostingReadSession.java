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
package io.github.shiftinglabs.shifting.app.service.hosting;

import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** Account and credential source selected for a hosting read. */
public record HostingReadSession(long accountId, String credentialScope, HostingAccess access)
{
    public HostingReadSession
    {
        checkArgument(accountId > 0, "accountId must be positive");
        checkText(credentialScope, "credentialScope");
        requireNonNull(access, "access is null");
    }

    public String cacheScope()
    {
        return accountId + ":" + credentialScope;
    }
}

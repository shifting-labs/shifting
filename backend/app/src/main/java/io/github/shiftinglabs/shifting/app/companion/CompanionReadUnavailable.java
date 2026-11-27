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
package io.github.shiftinglabs.shifting.app.companion;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A local read guard invalidated this view; provider failures must never use this classification. */
public final class CompanionReadUnavailable
        extends ResponseStatusException
{
    public CompanionReadUnavailable(HttpStatus status, String reason)
    {
        super(status, reason);
    }
}

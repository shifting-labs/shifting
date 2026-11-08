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
package com.bytequay.agent;

/** An answer to an {@link Approval}. */
public enum Decision
{
    /** Allow this request only. */
    ALLOW_ONCE,

    /** Allow this request and matching later ones in the same session, as the provider scopes them, such as one command prefix. */
    ALLOW_FOR_SESSION,

    /** Refuse it. The agent is told and carries on without it. */
    DENY
}

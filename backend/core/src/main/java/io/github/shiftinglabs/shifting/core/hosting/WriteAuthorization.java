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

import static java.util.Objects.requireNonNull;

/** One operation's authority, checked after preparation and capacity waits immediately before each HTTP mutation. */
public final class WriteAuthorization
{
    private final Runnable check;
    private boolean attempted;

    public WriteAuthorization(Runnable check)
    {
        this.check = requireNonNull(check, "check is null");
    }

    public void beforeWrite()
    {
        try {
            check.run();
        }
        catch (RuntimeException refused) {
            if (!attempted) {
                throw new Refused(refused);
            }
            // An earlier mutation may have succeeded. A later authority failure cannot establish that nothing happened.
            throw new IllegalStateException("A previous write may have happened; check its outcome before trying again", refused);
        }
        attempted = true;
    }

    /** Only this context can establish that no mutation was attempted before the authority check failed. */
    public static final class Refused
            extends RuntimeException
    {
        private Refused(RuntimeException cause)
        {
            super("The action was no longer authorized before it was sent", cause);
        }
    }
}

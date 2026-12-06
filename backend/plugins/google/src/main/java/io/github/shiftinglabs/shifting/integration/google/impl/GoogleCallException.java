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
package io.github.shiftinglabs.shifting.integration.google.impl;

import static java.util.Objects.requireNonNull;

/** Google refused or failed one connector call. {@link #google()} keeps Google's own words, on one line and bounded. */
public class GoogleCallException
        extends IllegalStateException
{
    private static final int LIMIT = 2000;
    private final String google;

    public GoogleCallException(String tool, String google)
    {
        super("Google could not complete " + requireNonNull(tool, "tool is null") + ": " + clean(google));
        this.google = clean(google);
    }

    public String google()
    {
        return google;
    }

    private static String clean(String text)
    {
        String line = requireNonNull(text, "text is null").replaceAll("\\p{Cntrl}+", " ").replaceAll("\\s+", " ").strip();
        if (line.isEmpty()) {
            return "No reason given.";
        }
        return line.length() <= LIMIT ? line : line.substring(0, LIMIT) + "…";
    }
}

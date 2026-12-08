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
package io.github.shiftinglabs.shifting.app.power;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;

/** The internal battery as `pmset -g batt` reports it. */
public record Battery(boolean onBattery, int percent)
{
    private static final Pattern PERCENT = Pattern.compile("InternalBattery\\S*\\s+\\(id=\\d+\\)\\s+(\\d{1,3})%;");

    public Battery
    {
        checkArgument(percent >= 0 && percent <= 100, "percent is out of range");
    }

    /** Empty for a Mac without an internal battery, or output this doesn't recognize. */
    static Optional<Battery> parse(String output)
    {
        Matcher matcher = PERCENT.matcher(output);
        if (!matcher.find()) {
            return Optional.empty();
        }
        int percent = Integer.parseInt(matcher.group(1));
        return percent > 100 ? Optional.empty() : Optional.of(new Battery(output.contains("'Battery Power'"), percent));
    }
}

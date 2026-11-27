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
package io.github.shiftinglabs.shifting.core.domain;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * A gain kept for good with the area it strengthened, so the user's long history outlives the activity ledger's 90 days.
 *
 * @param area the repository, and the folder when there is one, such as "acme/warehouse:plugin/storage"
 */
public record GainRecord(String area, Gain gain)
{
    public GainRecord
    {
        checkText(area, "area", 400);
        requireNonNull(gain, "gain is null");
    }

    /** One record per kind of gain and item, such as "SHIPPED:acme/warehouse#12", so recording it again replaces it. */
    public String key()
    {
        return gain.kind() + ":" + gain.subject();
    }
}

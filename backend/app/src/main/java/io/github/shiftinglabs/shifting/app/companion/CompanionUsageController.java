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

import org.springframework.http.HttpStatusCode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.DateTimeException;
import java.time.ZoneId;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/agent/companion")
public class CompanionUsageController
{
    private final CompanionPairingService pairing;
    private final CompanionUsageReader usage;

    public CompanionUsageController(CompanionPairingService pairing, CompanionUsageReader usage)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.usage = requireNonNull(usage, "usage is null");
    }

    /** {@code zone} is the phone's IANA time zone, so its days and hours are the phone's own. */
    @GetMapping("/usage")
    public CompanionUsageReader.Usage usage(@RequestParam String zone)
    {
        pairing.requirePaired();
        ZoneId local;
        try {
            local = ZoneId.of(zone);
        }
        catch (DateTimeException failure) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(400), "Unknown time zone");
        }
        return usage.usage(local);
    }
}

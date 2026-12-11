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

import io.github.shiftinglabs.shifting.app.companion.CompanionComputerContract.ComputerStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static java.util.Objects.requireNonNull;

/**
 * A Mac reads its own status here and sends it to its account's task host, whose host part passes it on with the sending computer's ID,
 * which the host's helper checked against the account.
 */
@RestController
@RequestMapping("/agent/companion")
public class CompanionComputerController
{
    private final CompanionComputers computers;

    public CompanionComputerController(CompanionComputers computers)
    {
        this.computers = requireNonNull(computers, "computers is null");
    }

    @GetMapping("/computer-status")
    public ComputerStatus status()
    {
        return computers.status();
    }

    @PostMapping("/computers")
    public void keep(@RequestHeader("X-Shifting-Computer") String computerId, @RequestBody ComputerStatus status)
    {
        computers.keep(computerId, status);
    }
}

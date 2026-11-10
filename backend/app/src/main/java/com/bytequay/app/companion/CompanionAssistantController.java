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
package com.bytequay.app.companion;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/agent/companion/assistant")
public class CompanionAssistantController
{
    private final CompanionPairingService pairing;
    private final CompanionAssistantReader assistant;

    public CompanionAssistantController(CompanionPairingService pairing, CompanionAssistantReader assistant)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.assistant = requireNonNull(assistant, "assistant is null");
    }

    @GetMapping("/today")
    public CompanionAssistantContract.Today today()
    {
        var state = pairing.state();
        if (!state.enabled() || state.grants().stream().noneMatch(grant -> grant.status().equals("active"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Enable remote access and pair an iPhone before reading companion data");
        }
        return assistant.today();
    }
}

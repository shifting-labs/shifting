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
package io.github.shiftinglabs.shifting.app.web;

import io.github.shiftinglabs.shifting.app.power.LidClosed;
import io.github.shiftinglabs.shifting.app.power.LidClosedService;
import io.github.shiftinglabs.shifting.app.power.LidClosedStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static java.util.Objects.requireNonNull;

/** The Lid closed setting. The password for its rule goes through the small Shifting app, never through here. */
@RestController
@RequestMapping("/api/lid-closed")
public class LidClosedController
{
    private final LidClosedService service;

    public LidClosedController(LidClosedService service)
    {
        this.service = requireNonNull(service, "service is null");
    }

    @GetMapping
    public LidClosedStatus status()
    {
        return service.status();
    }

    @PutMapping
    public LidClosedStatus mode(@RequestBody ModeRequest request)
    {
        return service.mode(request.mode());
    }

    public record ModeRequest(LidClosed mode)
    {
        public ModeRequest
        {
            requireNonNull(mode, "mode is null");
        }
    }
}

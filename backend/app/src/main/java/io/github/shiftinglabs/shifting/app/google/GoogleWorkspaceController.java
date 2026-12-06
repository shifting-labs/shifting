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
package io.github.shiftinglabs.shifting.app.google;

import io.github.shiftinglabs.shifting.integration.google.GoogleStatus;
import io.github.shiftinglabs.shifting.integration.google.GoogleWorkspace;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/google")
public class GoogleWorkspaceController
{
    private final GoogleWorkspace google;

    public GoogleWorkspaceController(GoogleWorkspace google)
    {
        this.google = requireNonNull(google, "google is null");
    }

    @GetMapping
    public GoogleStatus status()
    {
        return google.status();
    }

    @PostMapping("/install")
    public GoogleStatus install()
    {
        return google.install();
    }

    @PostMapping("/accounts")
    public GoogleStatus addAccount()
    {
        return google.addAccount();
    }

    @PostMapping("/accounts/{profile}/reconnect")
    public GoogleStatus reconnect(@PathVariable String profile)
    {
        return google.reconnect(profile);
    }

    @DeleteMapping("/accounts/{profile}")
    public GoogleStatus remove(@PathVariable String profile)
    {
        return google.remove(profile);
    }

    @PostMapping("/cancel")
    public GoogleStatus cancel()
    {
        return google.cancel();
    }

    @PostMapping("/dismiss")
    public GoogleStatus dismiss()
    {
        return google.dismiss();
    }
}

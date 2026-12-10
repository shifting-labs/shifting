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

import io.github.shiftinglabs.shifting.app.companion.CompanionChanges.Changes;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.AccountPhones;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Approval;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.ClaimEnvelope;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Identity;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Invitation;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Phone;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.PhoneName;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Reached;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Rename;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Revocation;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Snapshot;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.State;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;

import java.time.Duration;
import java.util.List;

import static java.util.Objects.requireNonNull;

/** Electron alone calls these routes with the desktop session; a phone never receives that credential. */
@RestController
@RequestMapping("/agent/companion")
public class CompanionController
{
    private final CompanionPairingService pairing;
    private final CompanionChanges changes;

    public CompanionController(CompanionPairingService pairing, CompanionChanges changes)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.changes = requireNonNull(changes, "changes is null");
    }

    @GetMapping("/state")
    public State state()
    {
        return pairing.state();
    }

    @PostMapping("/enable")
    public State enable(@RequestBody Identity identity)
    {
        return pairing.enable(identity);
    }

    @PostMapping("/rename")
    public State rename(@RequestBody Rename rename)
    {
        return pairing.rename(rename);
    }

    @PostMapping("/disable")
    public State disable()
    {
        return pairing.disable();
    }

    @PostMapping("/invitation")
    public State invite(@RequestBody Invitation invitation)
    {
        return pairing.invite(invitation);
    }

    @PostMapping("/claim")
    public State claim(@RequestBody ClaimEnvelope claim)
    {
        return pairing.claim(claim);
    }

    @PostMapping("/approve")
    public State approve(@RequestBody Approval approval)
    {
        return pairing.approve(approval);
    }

    @PostMapping("/revoke")
    public State revoke(@RequestBody Revocation revocation)
    {
        return pairing.revoke(revocation);
    }

    /** A task host's phones, as its link helper checked its account's list: each gets a grant; any other is revoked. */
    @PostMapping("/account-phones")
    public State accountPhones(@RequestBody AccountPhones phones)
    {
        return pairing.accountPhones(phones);
    }

    @GetMapping("/phones")
    public List<Phone> phones()
    {
        return pairing.phones();
    }

    @PostMapping("/phones/reached")
    public List<Phone> reached(@RequestBody Reached reached)
    {
        return pairing.reached(reached);
    }

    @PostMapping("/phones/name")
    public List<Phone> name(@RequestBody PhoneName name)
    {
        return pairing.name(name);
    }

    @GetMapping("/snapshot")
    public Snapshot snapshot()
    {
        return pairing.snapshot();
    }

    /** Answers when something a phone shows may have changed since `after`, or after 25 seconds with nothing new. */
    @GetMapping("/changes")
    public DeferredResult<Changes> changes(@RequestParam long after)
    {
        return changes.after(after, Duration.ofSeconds(25));
    }
}

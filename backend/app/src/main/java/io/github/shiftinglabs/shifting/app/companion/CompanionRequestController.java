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

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/agent/companion")
public class CompanionRequestController
{
    private final CompanionRequestService requests;
    private final CompanionRequestReconciler reconciler;

    public CompanionRequestController(CompanionRequestService requests, CompanionRequestReconciler reconciler)
    {
        this.requests = requireNonNull(requests, "requests is null");
        this.reconciler = requireNonNull(reconciler, "reconciler is null");
    }

    @PostMapping("/requests")
    public CompanionRequestContract.Receipt accept(@RequestBody CompanionRequestContract.SignedRequest request)
    {
        return requests.accept(request);
    }

    @PostMapping("/receipts/ack")
    public CompanionRequestContract.Acknowledged acknowledge(@RequestBody CompanionRequestContract.Acknowledgements acknowledgements)
    {
        return requests.acknowledge(acknowledgements);
    }

    @PostMapping("/requests/{requestId}/check")
    public CompanionRequestContract.Receipt check(@PathVariable String requestId)
    {
        return requests.receipt(reconciler.check(requestId));
    }

    @GetMapping("/receipts")
    public CompanionRequestContract.Receipts receipts()
    {
        return requests.receipts();
    }
}

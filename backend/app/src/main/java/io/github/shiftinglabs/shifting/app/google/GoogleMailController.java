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

import io.github.shiftinglabs.shifting.integration.google.GoogleMailPage;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailbox;
import io.github.shiftinglabs.shifting.integration.google.GoogleMessage;
import io.github.shiftinglabs.shifting.integration.google.GoogleOutgoingMail;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import static java.util.Objects.requireNonNull;

/** One account's Gmail. Every write here follows the user's click; sending follows their review of the exact mail. */
@RestController
@RequestMapping("/api/google/accounts/{profile}/mail")
public class GoogleMailController
{
    private final GoogleMailbox mailbox;

    public GoogleMailController(GoogleMailbox mailbox)
    {
        this.mailbox = requireNonNull(mailbox, "mailbox is null");
    }

    @GetMapping
    public GoogleMailPage search(@PathVariable String profile, @RequestParam(defaultValue = "") String query, @RequestParam(defaultValue = "") String pageToken)
    {
        return mailbox.search(profile, query, pageToken);
    }

    @PostMapping("/{messageId}/open")
    public GoogleMessage open(@PathVariable String profile, @PathVariable String messageId)
    {
        return mailbox.open(profile, messageId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void send(@PathVariable String profile, @RequestBody GoogleOutgoingMail mail)
    {
        mailbox.send(profile, mail);
    }

    @PostMapping("/{messageId}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(@PathVariable String profile, @PathVariable String messageId)
    {
        mailbox.archive(profile, messageId);
    }

    @PutMapping("/{messageId}/star")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void star(@PathVariable String profile, @PathVariable String messageId, @RequestBody Star request)
    {
        mailbox.star(profile, messageId, request.starred());
    }

    @PostMapping("/{messageId}/unread")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markUnread(@PathVariable String profile, @PathVariable String messageId)
    {
        mailbox.markUnread(profile, messageId);
    }

    /** Saves the attachment into Shifting's private temporary folder; the desktop app opens or copies it from there. */
    @PostMapping("/{messageId}/attachments/{attachmentId}/download")
    public Downloaded download(@PathVariable String profile, @PathVariable String messageId, @PathVariable String attachmentId)
    {
        return new Downloaded(mailbox.attachment(profile, messageId, attachmentId).toString());
    }

    public record Star(boolean starred) {}

    public record Downloaded(String path) {}
}

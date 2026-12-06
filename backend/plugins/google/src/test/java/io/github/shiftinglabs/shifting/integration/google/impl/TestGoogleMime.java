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
package io.github.shiftinglabs.shifting.integration.google.impl;

import io.github.shiftinglabs.shifting.integration.google.GoogleMailAddress;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Base64;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestGoogleMime
{
    static final String MESSAGE = String.join("\r\n",
            "From: =?UTF-8?Q?Riley_Park_=E2=9C=93?= <riley@example.com>",
            "To: Jamie Lee <jamie@example.com>, sam@example.com",
            "Cc: \"Ortiz, Sam\" <sam.ortiz@example.com>",
            "Reply-To: releases@example.com",
            "Subject: =?UTF-8?B?UmVsZWFzZSBzeW5jIOKAlCBub3Rlcw==?=",
            "Date: Sun, 6 Dec 2026 10:42:00 +0800 (CST)",
            "MIME-Version: 1.0",
            "Content-Type: multipart/mixed; boundary=outer",
            "",
            "--outer",
            "Content-Type: multipart/alternative; boundary=inner",
            "",
            "--inner",
            "Content-Type: text/plain; charset=ISO-8859-1",
            "Content-Transfer-Encoding: quoted-printable",
            "",
            "Caf=E9 at ten.",
            "",
            "On Fri, Dec 5, 2026 at 17:20, Sam Ortiz <sam@example.com>",
            "wrote:",
            "> Pin the image tag?",
            "--inner",
            "Content-Type: text/html; charset=UTF-8",
            "Content-Transfer-Encoding: base64",
            "",
            Base64.getMimeEncoder().encodeToString("<p>Café at <b>ten</b>.</p>".getBytes(UTF_8)),
            "--inner--",
            "--outer",
            "Content-Type: application/pdf; name=notes.pdf",
            "Content-Disposition: attachment; filename=notes.pdf",
            "Content-Transfer-Encoding: base64",
            "",
            "JVBERi0xLjQK",
            "--outer--",
            "");

    static String raw(String message)
    {
        return Base64.getUrlEncoder().encodeToString(message.getBytes(UTF_8));
    }

    @Test
    void readsAddressesEncodedHeadersAndBothBodies()
    {
        GoogleMime.Parsed parsed = GoogleMime.parse(raw(MESSAGE));

        assertThat(parsed.from()).isEqualTo(new GoogleMailAddress("Riley Park ✓", "riley@example.com"));
        assertThat(parsed.to()).extracting(GoogleMailAddress::email).containsExactly("jamie@example.com", "sam@example.com");
        assertThat(parsed.cc()).containsExactly(new GoogleMailAddress("Ortiz, Sam", "sam.ortiz@example.com"));
        assertThat(parsed.replyTo()).extracting(GoogleMailAddress::email).containsExactly("releases@example.com");
        assertThat(parsed.subject()).isEqualTo("Release sync — notes");
        assertThat(parsed.date()).contains(Instant.parse("2026-12-06T02:42:00Z"));
        assertThat(parsed.html()).contains("<p>Café at <b>ten</b>.</p>");
        assertThat(parsed.text()).startsWith("Café at ten.");
    }

    @Test
    void leavesReplyToEmptyWhenTheSenderSetNone()
    {
        String plain = "From: riley@example.com\r\nSubject: Hi\r\nContent-Type: text/plain\r\n\r\nHello\r\n";
        GoogleMime.Parsed parsed = GoogleMime.parse(raw(plain));
        assertThat(parsed.replyTo()).isEmpty();
        assertThat(parsed.html()).isEmpty();
        assertThat(parsed.text()).isEqualTo("Hello\r\n");
    }

    @Test
    void refusesWhatIsNotAMessage()
    {
        assertThatThrownBy(() -> GoogleMime.parse("not base64 !")).hasMessage("Gmail returned a message Shifting could not read. Open it in Gmail.");
    }

    @Test
    void splitsTheNewestTextFromItsQuotedHistory()
    {
        GoogleMime.Split wrote = GoogleMime.split("Sounds good.\n\nOn Fri, Dec 5, 2026 at 17:20, Sam Ortiz <sam@example.com>\nwrote:\n> Pin the tag?\n");
        assertThat(wrote.text()).isEqualTo("Sounds good.");
        assertThat(wrote.quoted()).startsWith("On Fri, Dec 5").endsWith("> Pin the tag?");

        GoogleMime.Split trailing = GoogleMime.split("> earlier point\nMy answer.\n\n> older\n> history\n");
        assertThat(trailing.text()).isEqualTo("> earlier point\nMy answer.");
        assertThat(trailing.quoted()).isEqualTo("> older\n> history");

        assertThat(GoogleMime.split("No history here.").quoted()).isEmpty();
        assertThat(GoogleMime.split("> all quoted\n> only").quoted()).isEmpty();
    }

    @Test
    void readsListHeadersAndDates()
    {
        assertThat(GoogleMime.address("Riley Park <riley@example.com>")).isEqualTo(new GoogleMailAddress("Riley Park", "riley@example.com"));
        assertThat(GoogleMime.address("CI for owner/repo")).isEqualTo(new GoogleMailAddress("CI for owner/repo", ""));
        assertThat(GoogleMime.date("Fri, 9 Oct 2026 09:15:00 +0800")).contains(Instant.parse("2026-10-09T01:15:00Z"));
        assertThat(GoogleMime.date("someday")).isEmpty();
        assertThat(GoogleMime.unescape("It&#39;s &lt;ready&gt; &amp; done")).isEqualTo("It's <ready> & done");
    }

    @Test
    void keepsAttachmentNamesInsideTheirFolder()
    {
        assertThat(GoogleMime.safeName("../../etc/passwd")).isEqualTo("_.._etc_passwd").doesNotContain("/");
        assertThat(GoogleMime.safeName(".hidden")).isEqualTo("hidden");
        assertThat(GoogleMime.safeName("")).isEqualTo("attachment");
        assertThat(GoogleMime.safeName("a".repeat(200) + ".pdf")).hasSize(120).endsWith(".pdf");
    }
}

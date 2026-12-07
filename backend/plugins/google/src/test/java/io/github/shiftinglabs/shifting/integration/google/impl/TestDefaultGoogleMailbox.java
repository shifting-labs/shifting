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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccountsListener;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailPage;
import io.github.shiftinglabs.shifting.integration.google.GoogleMessage;
import io.github.shiftinglabs.shifting.integration.google.GoogleOutgoingMail;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestDefaultGoogleMailbox
{
    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkspaceConnector connector = mock(WorkspaceConnector.class);
    private final WorkspaceConnector.Session session = mock(WorkspaceConnector.Session.class);
    private final AppSettingsStore settings = mock(AppSettingsStore.class);
    private final DefaultGoogleWorkspace accounts = new DefaultGoogleWorkspace(connector, settings, mapper, GoogleAccountsListener.NONE);
    @TempDir
    private Path temporary;
    private DefaultGoogleMailbox mailbox;
    private String profile;

    @BeforeEach
    void setup()
            throws Exception
    {
        when(settings.get(anyString())).thenReturn(Optional.empty());
        when(connector.installed()).thenReturn(true);
        when(connector.open(anyString(), any(Boolean.class), any(Runnable.class))).thenReturn(session);
        when(session.alive()).thenReturn(true);
        when(session.calls(anyList())).thenAnswer(invocation -> invocation.<List<WorkspaceConnector.Session.Call>>getArgument(0).stream()
                .map(call -> session.call(call.tool(), call.arguments()))
                .toList());
        when(session.call(eq("people_getMe"), anyMap())).thenReturn(json("{\"resourceName\":\"people/one\",\"emailAddresses\":[{\"value\":\"jamie@example.com\"}]}"));
        accounts.addAccount();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (accounts.status().accounts().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        GoogleStatus status = accounts.status();
        profile = status.accounts().getFirst().profile();
        mailbox = new DefaultGoogleMailbox(accounts, temporary.resolve("attachments"));
    }

    @AfterEach
    void cleanup()
    {
        mailbox.close();
        accounts.close();
    }

    @Test
    void listsAPageWithItsFlagsFromMetadataReads()
            throws Exception
    {
        when(session.call(eq("gmail_search"), argThat(args -> "in:inbox".equals(args.get("query")))))
                .thenReturn(json("{\"messages\":[{\"id\":\"m1\"},{\"id\":\"m2\"}],\"nextPageToken\":\"next\"}"));
        when(session.call(eq("gmail_search"), argThat(args -> "(in:inbox) has:attachment".equals(args.get("query")))))
                .thenReturn(json("{\"messages\":[{\"id\":\"m2\"}]}"));
        when(session.call(eq("gmail_get"), argThat(args -> "m1".equals(args.get("messageId"))))).thenReturn(json("""
                {"id":"m1","threadId":"t1","labelIds":["INBOX","UNREAD","STARRED"],"from":"Riley Park <riley@example.com>","subject":"Release sync",
                 "snippet":"It&#39;s on","date":"Sun, 6 Dec 2026 10:42:00 +0800"}"""));
        when(session.call(eq("gmail_get"), argThat(args -> "m2".equals(args.get("messageId"))))).thenReturn(json("""
                {"id":"m2","threadId":"t2","labelIds":["INBOX"],"from":"CI for owner/repo","subject":"Run failed","snippet":"","date":""}"""));

        GoogleMailPage page = mailbox.search(profile, "in:inbox", "");

        assertThat(page.nextPageToken()).contains("next");
        assertThat(page.mail()).extracting(row -> row.id() + " " + row.unread() + " " + row.starred() + " " + row.attachments())
                .containsExactly("m1 true true false", "m2 false false true");
        assertThat(page.mail().getFirst().snippet()).isEqualTo("It's on");
        assertThat(page.mail().getFirst().from().email()).isEqualTo("riley@example.com");
        verify(session, never()).call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))));
        // The attachment search and both rows' reads go out together.
        verify(session).calls(argThat(calls -> calls.size() == 3));
    }

    @Test
    void opensAMessageFromItsRawFormAndMarksItRead()
            throws Exception
    {
        when(session.call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))))).thenReturn(json("""
                {"id":"m1","threadId":"t1","labelIds":["UNREAD"],"attachments":[{"filename":"notes.pdf","mimeType":"application/pdf","attachmentId":"a1","size":9}]}"""));
        when(session.call(eq("gmail_get"), argThat(args -> "raw".equals(args.get("format")))))
                .thenReturn(json("{\"id\":\"m1\",\"raw\":\"" + TestGoogleMime.raw(TestGoogleMime.MESSAGE) + "\"}"));

        GoogleMessage message = mailbox.open(profile, "m1");

        assertThat(message.html()).isPresent();
        assertThat(message.text()).isEqualTo("Café at ten.");
        assertThat(message.quoted()).startsWith("On Fri, Dec 5");
        assertThat(message.cc()).hasSize(1);
        assertThat(message.attachments()).extracting(file -> file.name() + " " + file.size()).containsExactly("notes.pdf 9");
        verify(session).call(eq("gmail_modify"), argThat(args -> List.of("UNREAD").equals(args.get("removeLabelIds"))));
    }

    @Test
    void opensMailWhoseRawFormIsOverOneMebibyte()
            throws Exception
    {
        String body = "x".repeat(1024 * 1024);
        when(session.call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))))).thenReturn(json("{\"id\":\"m1\",\"labelIds\":[]}"));
        when(session.call(eq("gmail_get"), argThat(args -> "raw".equals(args.get("format")))))
                .thenReturn(json("{\"id\":\"m1\",\"raw\":\"" + TestGoogleMime.raw("Subject: Photos\r\nContent-Type: text/plain\r\n\r\n" + body) + "\"}"));

        assertThat(mailbox.open(profile, "m1").text()).isEqualTo(body);
    }

    @Test
    void readsLargeMailWithoutItsRawForm()
            throws Exception
    {
        when(session.call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))))).thenReturn(json("""
                {"id":"m1","threadId":"t1","labelIds":[],"from":"riley@example.com","to":"jamie@example.com","subject":"Video","body":"See attached.",
                 "attachments":[{"filename":"demo.mov","mimeType":"video/quicktime","attachmentId":"a1","size":20000000}]}"""));
        GoogleMessage message = mailbox.open(profile, "m1");
        assertThat(message.text()).isEqualTo("See attached.");
        assertThat(message.html()).isEmpty();
        verify(session, never()).call(eq("gmail_get"), argThat(args -> "raw".equals(args.get("format"))));
        verify(session, never()).call(eq("gmail_modify"), anyMap());
    }

    @Test
    void sendsARepliesInItsThreadAndNewMailDirectly()
            throws Exception
    {
        when(session.call(eq("gmail_get"), argThat(args -> "metadata".equals(args.get("format"))))).thenReturn(json("{\"id\":\"m1\",\"threadId\":\"t1\"}"));
        when(session.call(eq("gmail_createDraft"), anyMap())).thenReturn(json("{\"id\":\"d1\"}"));
        when(session.call(eq("gmail_sendDraft"), anyMap())).thenReturn(json("{\"id\":\"s1\"}"));
        when(session.call(eq("gmail_send"), anyMap())).thenReturn(json("{\"id\":\"s2\"}"));

        mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of("riley@example.com"), ImmutableList.of("sam@example.com"), "Re: Release sync", "Thanks.",
                Optional.of("m1"), Optional.empty()));
        verify(session).call(eq("gmail_createDraft"), argThat(args -> "t1".equals(args.get("threadId")) && List.of("sam@example.com").equals(args.get("cc"))));
        verify(session).call(eq("gmail_sendDraft"), argThat(args -> "d1".equals(args.get("draftId"))));

        mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of("riley@example.com"), ImmutableList.of(), "Hello", "Hi.", Optional.empty(), Optional.empty()));
        verify(session).call(eq("gmail_send"), argThat(args -> !args.containsKey("cc") && !args.containsKey("threadId")));
    }

    @Test
    void forwardsTheOriginalsAttachments()
            throws Exception
    {
        when(session.call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))))).thenReturn(json("""
                {"id":"m1","threadId":"t1","attachments":[{"filename":"notes.pdf","mimeType":"application/pdf","attachmentId":"a1","size":9}]}"""));
        when(session.call(eq("gmail_downloadAttachment"), anyMap())).thenAnswer(call -> {
            Map<String, Object> args = call.getArgument(1);
            Files.writeString(Path.of((String) args.get("localPath")), "%PDF");
            return json("{\"message\":\"saved\"}");
        });
        when(session.call(eq("gmail_createDraft"), anyMap())).thenReturn(json("{\"id\":\"d1\"}"));
        when(session.call(eq("gmail_sendDraft"), anyMap())).thenReturn(json("{\"id\":\"s1\"}"));

        mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of("alex@example.com"), ImmutableList.of(), "Fwd: Notes", "FYI", Optional.empty(), Optional.of("m1")));

        verify(session).call(eq("gmail_createDraft"), argThat(args -> args.get("attachments") instanceof List<?> files && files.size() == 1
                && ((Map<?, ?>) files.getFirst()).get("filename").equals("notes.pdf")
                && ((String) ((Map<?, ?>) files.getFirst()).get("filePath")).startsWith(temporary.resolve("attachments").toString())));
    }

    @Test
    void saysWhyGoogleRefusedASendAndWhenASendIsUnconfirmed()
            throws Exception
    {
        GoogleOutgoingMail mail = new GoogleOutgoingMail(ImmutableList.of("riley@example.com"), ImmutableList.of(), "Hello", "Hi.", Optional.empty(), Optional.empty());
        when(session.call(eq("gmail_send"), anyMap())).thenThrow(new GoogleCallException("gmail_send", "Daily user sending limit exceeded."));
        assertThatThrownBy(() -> mailbox.send(profile, mail)).hasMessage("Google: Daily user sending limit exceeded.");

        when(session.call(eq("gmail_send"), anyMap())).thenThrow(new IllegalStateException("Google did not respond in time."));
        assertThatThrownBy(() -> mailbox.send(profile, mail)).hasMessage("Sending could not be confirmed. Check Sent mail and Drafts in Gmail before trying again.");
    }

    @Test
    void refusesMailThatIsNotReadyToSend()
    {
        assertThatThrownBy(() -> mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of(), ImmutableList.of(), "Hi", "Hi.", Optional.empty(), Optional.empty())))
                .hasMessage("Add at least one recipient.");
        assertThatThrownBy(() -> mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of("riley@example.com>, x"), ImmutableList.of(), "Hi", "Hi.", Optional.empty(),
                Optional.empty()))).hasMessage("riley@example.com>, x is not an email address.");
        assertThatThrownBy(() -> mailbox.send(profile, new GoogleOutgoingMail(ImmutableList.of("riley@example.com"), ImmutableList.of(), "Hi\nBcc: x", "Hi.",
                Optional.empty(), Optional.empty()))).hasMessage("Enter a subject on one line.");
    }

    @Test
    void savesAnAttachmentUnderItsOwnNameInThePrivateFolder()
            throws Exception
    {
        when(session.call(eq("gmail_get"), argThat(args -> "full".equals(args.get("format"))))).thenReturn(json("""
                {"id":"m1","threadId":"t1","attachments":[{"filename":"../notes.pdf","mimeType":"application/pdf","attachmentId":"a1","size":9}]}"""));
        when(session.call(eq("gmail_downloadAttachment"), anyMap())).thenAnswer(call -> {
            Map<String, Object> args = call.getArgument(1);
            Files.writeString(Path.of((String) args.get("localPath")), "%PDF");
            return json("{}");
        });

        Path saved = mailbox.attachment(profile, "m1", "a1");
        assertThat(saved.getFileName().toString()).isEqualTo("_notes.pdf");
        assertThat(saved.getParent().getParent()).isEqualTo(temporary.resolve("attachments"));
        assertThatThrownBy(() -> mailbox.attachment(profile, "m1", "a2")).hasMessage("That attachment is no longer in this message.");
    }

    @Test
    void writesLabelsForArchiveStarAndUnread()
            throws Exception
    {
        when(session.call(eq("gmail_modify"), anyMap())).thenReturn(json("{}"));
        mailbox.archive(profile, "m1");
        mailbox.star(profile, "m1", true);
        mailbox.markUnread(profile, "m1");
        verify(session).call(eq("gmail_modify"), argThat(args -> List.of("INBOX").equals(args.get("removeLabelIds"))));
        verify(session).call(eq("gmail_modify"), argThat(args -> List.of("STARRED").equals(args.get("addLabelIds"))));
        verify(session).call(eq("gmail_modify"), argThat(args -> List.of("UNREAD").equals(args.get("addLabelIds"))));
    }

    private JsonNode json(String value)
            throws Exception
    {
        return mapper.readTree(value);
    }
}

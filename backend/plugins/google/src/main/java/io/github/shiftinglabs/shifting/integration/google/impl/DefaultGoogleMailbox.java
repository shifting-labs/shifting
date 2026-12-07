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
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.integration.google.GoogleAttachment;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailAddress;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailPage;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailSummary;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailbox;
import io.github.shiftinglabs.shifting.integration.google.GoogleMessage;
import io.github.shiftinglabs.shifting.integration.google.GoogleOutgoingMail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

public class DefaultGoogleMailbox
        implements GoogleMailbox
{
    private static final int PAGE = 25;
    // The connector reads one JSON line of at most 8 MiB; base64 makes a raw message a third larger, so bigger mail is read without it.
    private static final long RAW_LIMIT = 4L * 1024 * 1024;
    private static final Duration KEEP_FILES = Duration.ofHours(1);
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,4096}");
    private static final Pattern EMAIL = Pattern.compile("[^\\s@<>(),;:\"]+@[^\\s@<>(),;:\"]+\\.[^\\s@<>(),;:\"]+");
    private final DefaultGoogleWorkspace accounts;
    private final Path files;

    /**
     * Reads and writes Gmail through the accounts' connector processes.
     *
     * @param files a folder only this user can read, for attachments on their way to being opened, saved or forwarded
     */
    public DefaultGoogleMailbox(DefaultGoogleWorkspace accounts, Path files)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.files = requireNonNull(files, "files is null").toAbsolutePath().normalize();
    }

    @Override
    public GoogleMailPage search(String profile, String query, String pageToken)
    {
        checkArgument(query != null && query.length() <= 1000, "Gmail search must be at most 1000 characters.");
        checkArgument(pageToken != null && pageToken.length() <= 4096, "Invalid Gmail page token.");
        return accounts.withAccount(profile, session -> {
            JsonNode results = session.call("gmail_search", ImmutableMap.of("query", query, "maxResults", PAGE, "pageToken", pageToken));
            JsonNode messages = results.path("messages");
            checkState(messages.isMissingNode() || messages.isArray() && messages.size() <= PAGE, "Unexpected Gmail search result.");
            String next = GoogleData.text(results, "nextPageToken");
            Optional<String> nextPage = next.isEmpty() ? Optional.empty() : Optional.of(next);
            if (messages.isEmpty()) {
                return new GoogleMailPage(ImmutableList.of(), nextPage);
            }
            // Gmail's metadata read has no parts, so one search for the same mail with attachments marks the rows that have them.
            // It goes out with every row's read in one batch: one after another, a page took about ten seconds.
            List<WorkspaceConnector.Session.Call> reads = new ArrayList<>();
            reads.add(new WorkspaceConnector.Session.Call("gmail_search",
                    ImmutableMap.of("query", query.isBlank() ? "has:attachment" : "(" + query + ") has:attachment", "maxResults", 500)));
            for (JsonNode message : messages) {
                reads.add(new WorkspaceConnector.Session.Call("gmail_get", ImmutableMap.of("messageId", GoogleData.required(message, "id"), "format", "metadata")));
            }
            List<JsonNode> answers = session.calls(reads);
            Set<String> withFiles = ids(answers.getFirst());
            ImmutableList.Builder<GoogleMailSummary> mail = ImmutableList.builder();
            for (int index = 0; index < messages.size(); index++) {
                String id = GoogleData.required(messages.get(index), "id");
                JsonNode detail = answers.get(index + 1);
                checkState(id.equals(GoogleData.required(detail, "id")), "Gmail returned a different message.");
                Set<String> labels = labels(detail);
                mail.add(new GoogleMailSummary(id, GoogleData.text(detail, "threadId"), GoogleMime.address(GoogleData.text(detail, "from")),
                        GoogleData.text(detail, "subject"), GoogleMime.unescape(GoogleData.text(detail, "snippet")), GoogleMime.date(GoogleData.text(detail, "date")),
                        labels.contains("UNREAD"), labels.contains("STARRED"), withFiles.contains(id)));
            }
            return new GoogleMailPage(mail.build(), nextPage);
        });
    }

    @Override
    public GoogleMessage open(String profile, String messageId)
    {
        checkId(messageId);
        return accounts.withAccount(profile, session -> {
            JsonNode full = read(session, messageId, "full");
            Set<String> labels = labels(full);
            List<GoogleAttachment> attachments = attachments(full);
            GoogleMime.Parsed parsed = attachments.stream().mapToLong(GoogleAttachment::size).sum() <= RAW_LIMIT
                    ? GoogleMime.parse(GoogleData.required(read(session, messageId, "raw"), "raw", WorkspaceConnector.LINE_LIMIT))
                    : new GoogleMime.Parsed(GoogleMime.address(GoogleData.text(full, "from")), addressList(GoogleData.text(full, "to")), ImmutableList.of(),
                            ImmutableList.of(), GoogleData.text(full, "subject"), GoogleMime.date(GoogleData.text(full, "date")), Optional.empty(),
                            GoogleData.text(full, "body"));
            if (labels.contains("UNREAD")) {
                session.call("gmail_modify", ImmutableMap.of("messageId", messageId, "removeLabelIds", ImmutableList.of("UNREAD")));
            }
            GoogleMime.Split split = GoogleMime.split(parsed.text());
            return new GoogleMessage(messageId, GoogleData.text(full, "threadId"), parsed.from(), parsed.to(), parsed.cc(), parsed.replyTo(), parsed.subject(),
                    parsed.date(), parsed.html(), split.text(), split.quoted(), attachments, labels.contains("STARRED"));
        });
    }

    @Override
    public Path attachment(String profile, String messageId, String attachmentId)
    {
        checkId(messageId);
        checkArgument(attachmentId != null && ID.matcher(attachmentId).matches(), "Unknown attachment.");
        return accounts.withAccount(profile, session -> download(session, messageId, attachments(read(session, messageId, "full")).stream()
                .filter(file -> file.id().equals(attachmentId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("That attachment is no longer in this message."))));
    }

    @Override
    public void send(String profile, GoogleOutgoingMail mail)
    {
        List<String> to = recipients(mail.to());
        List<String> cc = recipients(mail.cc());
        checkArgument(!to.isEmpty(), "Add at least one recipient.");
        checkArgument(mail.subject().length() <= 1000 && !mail.subject().contains("\r") && !mail.subject().contains("\n"), "Enter a subject on one line.");
        checkArgument(!mail.body().isBlank() && mail.body().length() <= 100_000, "Write a message of up to 100,000 characters.");
        mail.inReplyTo().ifPresent(DefaultGoogleMailbox::checkId);
        mail.forwarding().ifPresent(DefaultGoogleMailbox::checkId);
        accounts.withAccount(profile, session -> {
            try {
                ImmutableMap.Builder<String, Object> args = ImmutableMap.<String, Object>builder()
                        .put("to", to).put("subject", mail.subject()).put("body", mail.body()).put("isHtml", false);
                if (!cc.isEmpty()) {
                    args.put("cc", cc);
                }
                if (mail.inReplyTo().isPresent()) {
                    // A draft with the thread id is how the connector adds the reply headers that keep the answer in its thread.
                    args.put("threadId", GoogleData.required(read(session, mail.inReplyTo().get(), "metadata"), "threadId"));
                    sendDraft(session, args.buildOrThrow());
                }
                else if (mail.forwarding().isPresent()) {
                    String original = mail.forwarding().get();
                    ImmutableList.Builder<Map<String, String>> attached = ImmutableList.builder();
                    for (GoogleAttachment file : attachments(read(session, original, "full"))) {
                        attached.add(ImmutableMap.of("filePath", download(session, original, file).toString(), "filename", file.name(), "mimeType", file.type()));
                    }
                    args.put("attachments", attached.build());
                    sendDraft(session, args.buildOrThrow());
                }
                else {
                    GoogleData.required(session.call("gmail_send", args.buildOrThrow()), "id");
                }
                return null;
            }
            catch (GoogleCallException failure) {
                // Google answered with a refusal, so nothing was sent; its words say why.
                throw failure;
            }
            catch (RuntimeException failure) {
                throw new IllegalStateException("Sending could not be confirmed. Check Sent mail and Drafts in Gmail before trying again.");
            }
        });
    }

    @Override
    public void archive(String profile, String messageId)
    {
        modify(profile, messageId, ImmutableMap.of("removeLabelIds", ImmutableList.of("INBOX")));
    }

    @Override
    public void star(String profile, String messageId, boolean starred)
    {
        modify(profile, messageId, ImmutableMap.of(starred ? "addLabelIds" : "removeLabelIds", ImmutableList.of("STARRED")));
    }

    @Override
    public void markUnread(String profile, String messageId)
    {
        modify(profile, messageId, ImmutableMap.of("addLabelIds", ImmutableList.of("UNREAD")));
    }

    private void modify(String profile, String messageId, Map<String, Object> change)
    {
        checkId(messageId);
        accounts.withAccount(profile, session -> session.call("gmail_modify", ImmutableMap.<String, Object>builder().put("messageId", messageId).putAll(change).buildOrThrow()));
    }

    private static void sendDraft(WorkspaceConnector.Session session, Map<String, Object> args)
    {
        JsonNode draft = session.call("gmail_createDraft", args);
        GoogleData.required(session.call("gmail_sendDraft", ImmutableMap.of("draftId", GoogleData.required(draft, "id"))), "id");
    }

    private static JsonNode read(WorkspaceConnector.Session session, String messageId, String format)
    {
        JsonNode detail = session.call("gmail_get", ImmutableMap.of("messageId", messageId, "format", format));
        checkState(messageId.equals(GoogleData.required(detail, "id")), "Gmail returned a different message.");
        return detail;
    }

    private Path download(WorkspaceConnector.Session session, String messageId, GoogleAttachment file)
    {
        Path target = folder().resolve(GoogleMime.safeName(file.name()));
        checkState(target.getParent().startsWith(files), "Attachment path escaped its folder.");
        session.call("gmail_downloadAttachment", ImmutableMap.of("messageId", messageId, "attachmentId", file.id(), "localPath", target.toString()));
        checkState(Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS), "Gmail did not save the attachment.");
        return target;
    }

    /** A new folder for one download, after removing those older than an hour; each holds one file under its own name. */
    private Path folder()
    {
        try {
            Files.createDirectories(files, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            FileTime stale = FileTime.from(Instant.now().minus(KEEP_FILES));
            try (Stream<Path> old = Files.list(files)) {
                for (Path folder : old.filter(path -> modified(path).compareTo(stale) < 0).collect(ImmutableList.toImmutableList())) {
                    delete(folder);
                }
            }
            return Files.createTempDirectory(files, "a");
        }
        catch (IOException failure) {
            throw new IllegalStateException("Shifting could not prepare a folder for the attachment.");
        }
    }

    private static FileTime modified(Path path)
    {
        try {
            return Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS);
        }
        catch (IOException failure) {
            return FileTime.from(Instant.EPOCH);
        }
    }

    private static void delete(Path root)
            throws IOException
    {
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).collect(ImmutableList.toImmutableList())) {
                Files.deleteIfExists(path);
            }
        }
    }

    public void close()
    {
        try {
            if (Files.isDirectory(files, LinkOption.NOFOLLOW_LINKS)) {
                delete(files);
            }
        }
        catch (IOException ignored) {
            // The system clears its temporary folder; files left here hold nothing Shifting reads again.
        }
    }

    private static List<GoogleAttachment> attachments(JsonNode detail)
    {
        ImmutableList.Builder<GoogleAttachment> list = ImmutableList.builder();
        for (JsonNode file : detail.path("attachments")) {
            list.add(new GoogleAttachment(GoogleData.required(file, "attachmentId"), GoogleData.text(file, "filename"),
                    GoogleData.text(file, "mimeType"), file.path("size").asLong(0)));
        }
        return list.build();
    }

    private static List<GoogleMailAddress> addressList(String header)
    {
        return header.isBlank() ? ImmutableList.of() : Stream.of(header.split(",")).map(GoogleMime::address).collect(ImmutableList.toImmutableList());
    }

    private static Set<String> labels(JsonNode detail)
    {
        ImmutableSet.Builder<String> labels = ImmutableSet.builder();
        detail.path("labelIds").forEach(label -> labels.add(label.asText()));
        return labels.build();
    }

    private static Set<String> ids(JsonNode results)
    {
        ImmutableSet.Builder<String> ids = ImmutableSet.builder();
        results.path("messages").forEach(message -> ids.add(message.path("id").asText()));
        return ids.build();
    }

    private static List<String> recipients(List<String> addresses)
    {
        for (String address : addresses) {
            checkArgument(address != null && address.length() <= 320 && EMAIL.matcher(address).matches(), "%s is not an email address.", address);
        }
        checkArgument(addresses.size() <= 100, "Send to at most 100 people at once.");
        return addresses;
    }

    private static void checkId(String messageId)
    {
        checkArgument(messageId != null && ID.matcher(messageId).matches(), "Unknown message.");
    }
}

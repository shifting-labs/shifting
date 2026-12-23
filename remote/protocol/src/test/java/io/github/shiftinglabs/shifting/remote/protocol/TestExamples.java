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
package io.github.shiftinglabs.shifting.remote.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Ask;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Challenge;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Chat;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Exchange;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Join;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Key;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Manage;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Member;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Presence;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.interfaces.ECPublicKey;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The frames as {@code remote/protocol/examples} holds them; the Swift side's tests read the same files. */
class TestExamples
{
    private static final ObjectMapper MAPPER = JsonContracts.mapper();
    private static final Path EXAMPLES = Path.of("examples");

    @Test
    void everyExampleReadsStrictlyAndWritesBack()
            throws IOException
    {
        List<Path> files;
        try (Stream<Path> listed = Files.list(EXAMPLES)) {
            files = listed.filter(Files::isRegularFile).filter(path -> !path.getFileName().toString().equals("devices.json")).collect(toImmutableList());
        }
        assertThat(files).hasSize(38);
        for (Path file : files) {
            ServerFrame frame = frame(file);
            JsonNode written = MAPPER.readTree(MAPPER.writerFor(ServerFrame.class).writeValueAsBytes(frame));
            assertThat(written.get("type").asText()).isEqualTo(file.getFileName().toString().replace(".json", ""));
            assertThat(MAPPER.readTree(MAPPER.writerFor(ServerFrame.class).writeValueAsBytes(MAPPER.readValue(written.toString(), ServerFrame.class))))
                    .isEqualTo(written);
        }
    }

    @Test
    void everyChatExampleReadsStrictlyAndWritesBack()
            throws IOException
    {
        List<Path> files;
        try (Stream<Path> listed = Files.list(EXAMPLES.resolve("chat"))) {
            files = listed.collect(toImmutableList());
        }
        assertThat(files).hasSize(46);
        for (Path file : files) {
            ServerFrame frame = frame(file);
            JsonNode written = MAPPER.readTree(MAPPER.writerFor(ServerFrame.class).writeValueAsBytes(frame));
            assertThat(written.at("/frame/kind").asText()).isEqualTo(file.getFileName().toString().replace(".json", ""));
            assertThat(MAPPER.readTree(MAPPER.writerFor(ServerFrame.class).writeValueAsBytes(MAPPER.readValue(written.toString(), ServerFrame.class))))
                    .isEqualTo(written);
        }
        assertThat(((Welcome) frame(EXAMPLES.resolve("welcome.json"))).features()).containsExactly(ChatFrame.FEATURE);
    }

    @Test
    void chatFramesOutsideTheContractAreRefused()
            throws IOException
    {
        String ask = Files.readString(EXAMPLES.resolve("chat/ask.json"));
        assertThatThrownBy(() -> MAPPER.readValue(ask.replace("Hi Jane", "x".repeat(ChatFrame.MAX_NOTE)), ServerFrame.class)).isInstanceOf(IOException.class);
        // A note keeps its line breaks and no other control character, written as JSON escapes.
        assertThatThrownBy(() -> MAPPER.readValue(ask.replace("Hi Jane", "Hi\\u0007Jane"), ServerFrame.class)).isInstanceOf(IOException.class);
        // Nor half of a pair, which would keep an iPhone or Mac from reading the whole frame; both halves are a character like any other.
        assertThatThrownBy(() -> MAPPER.readValue(ask.replace("Hi Jane", "Hi\\ud83dJane"), ServerFrame.class)).isInstanceOf(IOException.class).hasMessageContaining("Invalid text");
        assertThat(MAPPER.readValue(ask.replace("Hi Jane", "Hi\\ud83d\\ude00Jane"), ServerFrame.class)).isInstanceOf(Chat.class);
        for (String kind : List.of("newGroup", "react")) {
            String frame = Files.readString(EXAMPLES.resolve("chat/" + kind + ".json"));
            String broken = frame.replaceFirst("(\"(?:name|emoji)\"\\s*:\\s*\")[^\"]*", "$1\\\\ude00");
            assertThatThrownBy(() -> MAPPER.readValue(broken, ServerFrame.class)).isInstanceOf(IOException.class).hasMessageContaining("Invalid");
        }
        // Whatever kind of space it's of: to a Mac's app each of these is blank.
        for (String blank : List.of(" ", "\\u00a0", "\\u202f", "\\ufeff", "\\u200b")) {
            String note = ask.replaceFirst("(\"note\"\\s*:\\s*\")[^\"]*", "$1" + blank.replace("\\", "\\\\"));
            assertThatThrownBy(() -> MAPPER.readValue(note, ServerFrame.class)).isInstanceOf(IOException.class).hasMessageContaining("Invalid text");
        }
        assertThat(MAPPER.readValue(ask.replace("Hi Jane,", "Hi Jane,\\n"), ServerFrame.class)).isInstanceOf(Chat.class);
        assertThatThrownBy(() -> MAPPER.readValue(ask.replace("1002", "0"), ServerFrame.class)).isInstanceOf(IOException.class);
        // Friends never ask to be friends, and repositories go by lowercase owner/name.
        String settings = Files.readString(EXAMPLES.resolve("chat/settings.json"));
        assertThatThrownBy(() -> MAPPER.readValue(settings.replace("\"anyone\"", "\"friends\""), ServerFrame.class)).isInstanceOf(IOException.class);
        String repositories = Files.readString(EXAMPLES.resolve("chat/repositories.json"));
        assertThatThrownBy(() -> MAPPER.readValue(repositories.replace("example/harbor", "Example/Harbor"), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(repositories.replace("example/harbor", "harbor"), ServerFrame.class)).isInstanceOf(IOException.class);
        String find = Files.readString(EXAMPLES.resolve("chat/find.json"));
        assertThatThrownBy(() -> MAPPER.readValue(find.replace("jane", "jane doe"), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(find.replace("\"find\"", "\"lookup\""), ServerFrame.class)).isInstanceOf(IOException.class);

        // A message has words, at most 8,000 characters and tabs among them, and goes to a conversation or to a GitHub user, not both.
        String send = Files.readString(EXAMPLES.resolve("chat/send.json"));
        assertThat(MAPPER.readValue(send.replace("Looks good.", "x".repeat(ChatFrame.MAX_TEXT - 24) + "\\t"), ServerFrame.class)).isInstanceOf(Chat.class);
        assertThatThrownBy(() -> MAPPER.readValue(send.replace("Looks good.", "x".repeat(ChatFrame.MAX_TEXT)), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(send.replace("Looks good. Can we ship it in 1.8?", " "), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(send.replace("\"id\" :", "\"githubID\" : 1003, \"id\" :"), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThat(((ChatFrame.Send) ((Chat) MAPPER.readValue(send.replace("\"conversation\" : \"3F2504E0-4F89-41D3-9A0C-0305E82C3310\"", "\"githubID\" : 1003"),
                ServerFrame.class)).frame()).githubId()).contains(1003L);
        // A deleted message keeps no words, and a reaction has no spaces.
        String messages = Files.readString(EXAMPLES.resolve("chat/messages.json"));
        assertThat(MAPPER.readValue(messages.replace("\"Looks good. Can we ship it in 1.9?\"", "\"\"").replace("\"deleted\" : false,\n        \"editedAt\"",
                "\"deleted\" : true,\n        \"editedAt\""), ServerFrame.class)).isInstanceOf(Chat.class);
        assertThatThrownBy(() -> MAPPER.readValue(messages.replace("\"deleted\" : false", "\"deleted\" : true"), ServerFrame.class)).isInstanceOf(IOException.class);
        String react = Files.readString(EXAMPLES.resolve("chat/react.json"));
        assertThatThrownBy(() -> MAPPER.readValue(react.replace("👍", "thumbs up"), ServerFrame.class)).isInstanceOf(IOException.class);
        // A name is one line without space at its ends, a link lasts at most 30 days, and what went to GitHub is a review comment there.
        String rename = Files.readString(EXAMPLES.resolve("chat/rename.json"));
        for (String name : List.of(" Harbor", "", "Har\\nbor", "x".repeat(ChatFrame.MAX_NAME + 1))) {
            assertThatThrownBy(() -> MAPPER.readValue(rename.replace("Harbor", name), ServerFrame.class)).isInstanceOf(IOException.class);
        }
        String link = Files.readString(EXAMPLES.resolve("chat/link.json"));
        assertThatThrownBy(() -> MAPPER.readValue(link.replace("\"days\" : 7", "\"days\" : 31"), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(link.replace("\"uses\" : 10", "\"uses\" : 0"), ServerFrame.class)).isInstanceOf(IOException.class);
        String join = Files.readString(EXAMPLES.resolve("chat/join.json"));
        assertThatThrownBy(() -> MAPPER.readValue(join.replace("q3Vf0Zk9TnC-1xUe_LwB7A", "q3Vf0Zk9"), ServerFrame.class)).isInstanceOf(IOException.class);
        String posted = Files.readString(EXAMPLES.resolve("chat/posted.json"));
        assertThatThrownBy(() -> MAPPER.readValue(posted.replace("https://github.com", "https://example.com"), ServerFrame.class)).isInstanceOf(IOException.class);
        // A search has words, at most 100 characters of them.
        String search = Files.readString(EXAMPLES.resolve("chat/search.json"));
        assertThatThrownBy(() -> MAPPER.readValue(search.replace("ship 1.9", " "), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(search.replace("ship 1.9", "x".repeat(ChatFrame.MAX_SEARCH + 1)), ServerFrame.class)).isInstanceOf(IOException.class);
        // A report is about a message or a person, not both, with its own words as a note at most.
        String report = Files.readString(EXAMPLES.resolve("chat/report.json"));
        assertThatThrownBy(() -> MAPPER.readValue(report.replace("\"message\" :", "\"githubID\" : 1005, \"message\" :"), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(report.replace("Second time this week.", "x".repeat(ChatFrame.MAX_NOTE + 1)), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(report.replace("\"insult\"", "\"boring\""), ServerFrame.class)).isInstanceOf(IOException.class);
    }

    @Test
    void signedExamplesOpenOnlyWithTheirSignersKeys()
            throws IOException
    {
        JsonNode devices = MAPPER.readTree(EXAMPLES.resolve("devices.json").toFile());
        UUID macId = UUID.fromString(devices.at("/mac/id").asText());
        UUID phoneId = UUID.fromString(devices.at("/phone/id").asText());
        UUID travelId = UUID.fromString(devices.at("/travelMac/id").asText());
        byte[] travelKeyBytes = Base64.getDecoder().decode(devices.at("/travelMac/publicKey").asText());
        byte[] phoneKeyBytes = Base64.getDecoder().decode(devices.at("/phone/publicKey").asText());
        ECPublicKey macKey = pairingKey(Base64.getDecoder().decode(devices.at("/mac/publicKey").asText()));
        ECPublicKey phoneKey = pairingKey(phoneKeyBytes);

        Challenge challenge = (Challenge) frame(EXAMPLES.resolve("challenge.json"));
        ServerHello hello = ServerHello.open(((Hello) frame(EXAMPLES.resolve("hello.json"))).signed(), phoneKey);
        assertThat(hello.deviceId()).isEqualTo(phoneId);
        assertThat(hello.nonce()).isEqualTo(challenge.nonce());
        assertThat(hello.server()).isEqualTo("shifting.example.com");
        assertThatThrownBy(() -> ServerHello.open(((Hello) frame(EXAMPLES.resolve("hello.json"))).signed(), macKey))
                .isInstanceOf(IllegalArgumentException.class);

        Join join = (Join) frame(EXAMPLES.resolve("join.json"));
        assertThat(ServerHello.open(join.hello(), pairingKey(join.publicKey())).deviceId()).isEqualTo(macId);
        Ask ask = (Ask) frame(EXAMPLES.resolve("ask.json"));
        assertThat(ServerHello.open(ask.hello(), pairingKey(ask.publicKey())).deviceId()).isEqualTo(travelId);
        assertThat(ask.publicKey()).isEqualTo(travelKeyBytes);

        SignedPayload member = ((Member) frame(EXAMPLES.resolve("member.json"))).signed();
        ServerMember note = ServerMember.open(member, macKey);
        assertThat(note.phoneId()).isEqualTo(phoneId);
        assertThat(note.phoneName()).isEqualTo("iPhone");
        assertThat(note.phonePublicKey()).isEqualTo(phoneKeyBytes);

        // The Studio Mac compares digits with the Travel Mac asking to join its account, then lets it in with an entry it signs.
        Account account = (Account) frame(EXAMPLES.resolve("account.json"));
        assertThat(account.rootId()).isEqualTo(macId);
        assertThat(account.entries()).singleElement().satisfies(entry -> assertThat(entry.payload()).isEqualTo(member.payload()));
        assertThat(((Exchange) frame(EXAMPLES.resolve("exchange.json"))).deviceId()).isEqualTo(travelId);
        Decide decide = (Decide) frame(EXAMPLES.resolve("decide.json"));
        assertThat(account.waiting().getFirst().deviceId()).isEqualTo(decide.deviceId());
        AccountEntry entry = AccountEntry.open(decide.entry().orElseThrow(), macKey);
        assertThat(entry.deviceId()).isEqualTo(travelId);
        assertThat(entry.rootId()).isEqualTo(macId);
        assertThat(entry.approvedBy()).isEqualTo(macId);
        assertThat(entry.publicKey()).isEqualTo(travelKeyBytes);
        assertThatThrownBy(() -> AccountEntry.open(decide.entry().orElseThrow(), pairingKey(travelKeyBytes))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AccountEntry.open(member, macKey)).isInstanceOf(IllegalArgumentException.class);
        // A signature for one purpose never passes for another.
        assertThatThrownBy(() -> ServerHello.open(member, macKey)).isInstanceOf(IllegalArgumentException.class);

        assertThat(SealingKey.open(((Key) frame(EXAMPLES.resolve("key.json"))).signed(), phoneKey).deviceId()).isEqualTo(phoneId);
        Welcome welcome = (Welcome) frame(EXAMPLES.resolve("welcome.json"));
        assertThat(welcome.keys()).hasSize(1);
        assertThat(SealingKey.open(welcome.keys().getFirst(), macKey).deviceId()).isEqualTo(macId);
        assertThat(welcome.peers()).containsExactly(new Presence(macId, Presence.State.CONNECTED, 2_000_000_000_000L));
    }

    @Test
    void framesOutsideTheContractAreRefused()
            throws IOException
    {
        String envelope = Files.readString(EXAMPLES.resolve("envelope.json"));
        assertThatThrownBy(() -> MAPPER.readValue(envelope.replace("\"wake\"", "\"more\" : 1,\n  \"wake\""), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(envelope.replace("\"status\"", "\"two words\""), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue("{\"type\":\"later\"}", ServerFrame.class)).isInstanceOf(IOException.class);
        String pushToken = Files.readString(EXAMPLES.resolve("pushToken.json"));
        assertThatThrownBy(() -> MAPPER.readValue(pushToken.replace("\"development\"", "\"beta\""), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(pushToken.replace("io.github", "io github"), ServerFrame.class)).isInstanceOf(IOException.class);
        String activityToken = Files.readString(EXAMPLES.resolve("activityToken.json"));
        assertThatThrownBy(() -> MAPPER.readValue(activityToken.replace("6f1c2b9a-3d4e-4f5a-8b6c-7d8e9f0a1b2c", "activity"), ServerFrame.class))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(activityToken.replace("\"token\"", "\"pushToken\""), ServerFrame.class)).isInstanceOf(IOException.class);
        String activityUpdate = Files.readString(EXAMPLES.resolve("activityUpdate.json"));
        assertThatThrownBy(() -> MAPPER.readValue(activityUpdate.replace("needsYou", "thinking"), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(activityUpdate.replace(": 12", ": -1"), ServerFrame.class)).isInstanceOf(IOException.class);
        String join = Files.readString(EXAMPLES.resolve("join.json"));
        assertThatThrownBy(() -> MAPPER.readValue(join.replace("ABCD-EFGH-JKLM-NPQR", "ABCD-EFGH-JKLM-NPQ1"), ServerFrame.class))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(join.replace("Studio Mac", "Studio\\nMac"), ServerFrame.class))
                .isInstanceOf(IOException.class);
        String ask = Files.readString(EXAMPLES.resolve("ask.json"));
        assertThatThrownBy(() -> MAPPER.readValue(ask.replace("admin@example.com", "admin.example.com"), ServerFrame.class))
                .isInstanceOf(IOException.class);
        String manage = Files.readString(EXAMPLES.resolve("manage.json"));
        assertThatThrownBy(() -> MAPPER.readValue(manage.replace("\"invite\"", "\"promote\""), ServerFrame.class)).isInstanceOf(IOException.class);
        // Only an invite or a GitHub change names a GitHub user, by a username GitHub would take.
        assertThatThrownBy(() -> MAPPER.readValue(manage.replace("\"invite\"", "\"admin\""), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(manage.replace("sam-example", "-sam"), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThat(MAPPER.readValue(manage.replace("\"invite\"", "\"github\""), ServerFrame.class)).isInstanceOf(Manage.class);
        // Codes are made by the number, 50 at once, and copied and deleted by the code.
        String codes = Files.readString(EXAMPLES.resolve("inviteCodes.json"));
        for (String wrong : ImmutableList.of(codes.replace("\"make\"", "\"delete\""), codes.replace(": 3", ": 0"), codes.replace(": 3", ": 51"),
                codes.replace("\"count\" : 3", "\"code\" : \"K7PM-4XQ2-VRTN-9HBE\""))) {
            assertThatThrownBy(() -> MAPPER.readValue(wrong, ServerFrame.class)).isInstanceOf(IOException.class);
        }
        // GitHub says who someone is once, a secret is 32 bytes, and only someone can be taken.
        String account = Files.readString(EXAMPLES.resolve("account.json"));
        assertThatThrownBy(() -> MAPPER.readValue(account.replace("\"connectsGitHub\" : false", "\"connectsGitHub\" : true"), ServerFrame.class)).isInstanceOf(IOException.class);
        String connect = Files.readString(EXAMPLES.resolve("connectGitHub.json"));
        assertThatThrownBy(() -> MAPPER.readValue(connect.replace("dBjftJeZ4CVP", "dBjftJeZ4"), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue("{\"type\":\"gitHubConnected\",\"taken\":true}", ServerFrame.class)).isInstanceOf(IOException.class);
        assertThat(MAPPER.readValue("{\"type\":\"gitHubConnected\",\"taken\":false}", ServerFrame.class)).isInstanceOf(ServerFrame.GitHubConnected.class);
        // An approval carries the entry that lets the device in, and nothing else does.
        String decide = Files.readString(EXAMPLES.resolve("decide.json"));
        assertThatThrownBy(() -> MAPPER.readValue(decide.replace("\"approve\"", "\"decline\""), ServerFrame.class)).isInstanceOf(IOException.class);
        // Only a waiting request carries an expiry and the account's devices, and only a declined one says who declined it.
        String request = Files.readString(EXAMPLES.resolve("request.json"));
        assertThatThrownBy(() -> MAPPER.readValue(request.replace("\"waiting\"", "\"declined\""), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue(request.replace("\"state\"", "\"declinedBy\" : \"iPhone\", \"state\""), ServerFrame.class)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> MAPPER.readValue("{\"type\":\"request\",\"state\":\"removed\",\"devices\":[]}", ServerFrame.class)).isInstanceOf(IOException.class);
        assertThat(MAPPER.readValue("{\"type\":\"request\",\"state\":\"removed\"}", ServerFrame.class)).isEqualTo(Request.answered(Request.State.REMOVED));
        assertThat(MAPPER.readValue("{\"type\":\"request\",\"state\":\"declined\",\"declinedBy\":\"iPhone\"}", ServerFrame.class))
                .isEqualTo(Request.declined(Optional.of("iPhone")));
    }

    private static ServerFrame frame(Path file)
            throws IOException
    {
        return MAPPER.readValue(file.toFile(), ServerFrame.class);
    }
}

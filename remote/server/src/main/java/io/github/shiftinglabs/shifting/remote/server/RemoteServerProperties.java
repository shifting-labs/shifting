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
package io.github.shiftinglabs.shifting.remote.server;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.EMAIL;
import static java.util.Objects.requireNonNull;

/**
 * How the server runs: the name devices sign into their hellos, the admin's email, whether it sits behind its proxy, how long
 * a new connection has to say hello, how often it pings, how long a silent connection lasts, Apple's push key, if this server
 * holds it, and who may make an account: the people admins invite, whoever signs in with Google or GitHub and has an invite code, or
 * anyone who signs in, up to a number of accounts, whose devices may each send so many messages and megabytes a minute. An invite
 * code's page has Shifting for Mac at the download address, and the page people sign in on links to the privacy address, where there
 * is one: a page that says what this server keeps about them. Chat's settings offer to email the contact address, where there is one.
 */
@ConfigurationProperties("shifting.server")
public record RemoteServerProperties(
        String host,
        String admin,
        @DefaultValue("false") boolean behindProxy,
        @DefaultValue("5s") Duration helloTimeout,
        @DefaultValue("25s") Duration pingInterval,
        @DefaultValue("60s") Duration silenceLimit,
        @DefaultValue("") String apnsKeyFile,
        @DefaultValue("") String apnsKeyId,
        @DefaultValue("") String apnsTeamId,
        @DefaultValue("invite") Signup signup,
        String download,
        @DefaultValue("") String privacy,
        @DefaultValue("") String contact,
        @DefaultValue("500") int maxAccounts,
        @DefaultValue("3000") int messagesPerMinute,
        @DefaultValue("120") int megabytesPerMinute,
        @DefaultValue("") String googleClientId,
        @DefaultValue("") String googleClientSecret,
        @DefaultValue("") String githubClientId,
        @DefaultValue("") String githubClientSecret)
{
    public enum Signup
    {
        INVITE, CODE, OPEN
    }

    /** Apple's key and team IDs: ten capitals and digits. */
    private static final Pattern APPLE_ID = Pattern.compile("[A-Z0-9]{10}");

    public RemoteServerProperties
    {
        requireNonNull(host, "host is null");
        checkArgument(!host.isBlank(), "The server needs its host name");
        checkArgument(admin != null && EMAIL.matcher(admin).matches(), "Set SHIFTING_SERVER_ADMIN to the admin's email");
        requireNonNull(helloTimeout, "helloTimeout is null");
        requireNonNull(pingInterval, "pingInterval is null");
        requireNonNull(silenceLimit, "silenceLimit is null");
        requireNonNull(apnsKeyFile, "apnsKeyFile is null");
        boolean none = apnsKeyFile.isEmpty() && apnsKeyId.isEmpty() && apnsTeamId.isEmpty();
        checkArgument(none || !apnsKeyFile.isEmpty() && APPLE_ID.matcher(apnsKeyId).matches() && APPLE_ID.matcher(apnsTeamId).matches(),
                "Set all of SHIFTING_APNS_KEY_FILE, SHIFTING_APNS_KEY_ID and SHIFTING_APNS_TEAM_ID, or none");
        requireNonNull(signup, "signup is null");
        checkArgument(requireNonNull(download, "download is null").startsWith("https://"), "SHIFTING_SERVER_DOWNLOAD must be an https address");
        checkArgument(requireNonNull(privacy, "privacy is null").isEmpty() || privacy.startsWith("https://"), "SHIFTING_SERVER_PRIVACY must be an https address");
        checkArgument(requireNonNull(contact, "contact is null").isEmpty() || EMAIL.matcher(contact).matches(), "SHIFTING_SERVER_CONTACT must be an email address");
        checkArgument(maxAccounts > 0, "SHIFTING_SERVER_MAX_ACCOUNTS must be positive");
        checkArgument(messagesPerMinute > 0, "SHIFTING_SERVER_MESSAGES_PER_MINUTE must be positive");
        checkArgument(megabytesPerMinute > 0, "SHIFTING_SERVER_MEGABYTES_PER_MINUTE must be positive");
        checkArgument(googleClientId.isBlank() == googleClientSecret.isBlank(), "Set both of SHIFTING_GOOGLE_CLIENT_ID and SHIFTING_GOOGLE_CLIENT_SECRET, or neither");
        checkArgument(githubClientId.isBlank() == githubClientSecret.isBlank(), "Set both of SHIFTING_GITHUB_CLIENT_ID and SHIFTING_GITHUB_CLIENT_SECRET, or neither");
        checkArgument(signup == Signup.INVITE || !googleClientId.isBlank() || !githubClientId.isBlank(),
                "Signing up takes Google or GitHub: set the client ID and secret of one of them, or of both");
    }

    /** People sign in with Google or GitHub on this server's page, and each has limits. */
    public boolean peopleSignIn()
    {
        return signup != Signup.INVITE;
    }

    /** Anyone may sign up, so people here don't know each other, and there's no chat, as strangers would meet there. */
    public boolean anyoneMaySignUp()
    {
        return signup == Signup.OPEN;
    }

    /** This server holds Apple's push key, so it pushes alerts itself. */
    public boolean pushes()
    {
        return !apnsKeyFile.isEmpty();
    }
}

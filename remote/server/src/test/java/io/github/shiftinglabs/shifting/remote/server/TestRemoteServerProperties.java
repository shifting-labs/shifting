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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.remote.server.RemoteServerProperties.Signup;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestRemoteServerProperties
{
    @Test
    void signingUpNeedsSomeoneToSignInWith()
    {
        assertThat(signUp(Signup.OPEN, "id", "secret", "", "").anyoneMaySignUp()).isTrue();
        assertThat(signUp(Signup.OPEN, "", "", "id", "secret").anyoneMaySignUp()).isTrue();
        assertThat(signUp(Signup.INVITE, "", "", "", "").anyoneMaySignUp()).isFalse();
        assertThat(signUp(Signup.CODE, "id", "secret", "", "")).satisfies(properties -> {
            assertThat(properties.peopleSignIn()).isTrue();
            assertThat(properties.anyoneMaySignUp()).isFalse();
        });
        assertThatThrownBy(() -> signUp(Signup.OPEN, "", "", "", "")).hasMessageContaining("Google or GitHub");
        assertThatThrownBy(() -> signUp(Signup.CODE, "", "", "", "")).hasMessageContaining("Google or GitHub");
        assertThatThrownBy(() -> signUp(Signup.OPEN, "id", "", "id", "secret")).hasMessageContaining("SHIFTING_GOOGLE_CLIENT_SECRET");
        assertThatThrownBy(() -> signUp(Signup.OPEN, "id", "secret", "", "secret")).hasMessageContaining("SHIFTING_GITHUB_CLIENT_ID");
    }

    @Test
    void chatIsKeptForGoodUnlessForAMonthOrMore()
    {
        assertThat(properties(Signup.INVITE, 0, "", "", "", "").keptDays()).isEmpty();
        assertThat(properties(Signup.INVITE, 90, "", "", "", "").keptDays()).hasValue(90);
        assertThatThrownBy(() -> properties(Signup.INVITE, 9, "", "", "", "")).hasMessageContaining("SHIFTING_SERVER_CHAT_DAYS");
        assertThatThrownBy(() -> properties(Signup.INVITE, -90, "", "", "", "")).hasMessageContaining("SHIFTING_SERVER_CHAT_DAYS");
    }

    /** What comes too slowly has to end here first: Caddy says "504" of it or, by chance, "499", after which the apps give a file up. */
    @Test
    void aRequestHasLessTimeThanCaddyGivesIt()
            throws Exception
    {
        Binder binder = new Binder(new MapConfigurationPropertySource(ImmutableMap.of(
                "shifting.server.host", "test.example",
                "shifting.server.admin", "admin@example.com",
                "shifting.server.download", "https://example.com/")));
        Matcher caddys = Pattern.compile("read_body (\\d+)s").matcher(Files.readString(Path.of("../deploy/Caddyfile")));
        assertThat(caddys.find()).isTrue();
        assertThat(binder.bind("shifting.server", RemoteServerProperties.class).get().bodyTimeout()).isLessThan(Duration.ofSeconds(Long.parseLong(caddys.group(1))));
    }

    private static RemoteServerProperties signUp(Signup signup, String googleId, String googleSecret, String githubId, String githubSecret)
    {
        return properties(signup, 0, googleId, googleSecret, githubId, githubSecret);
    }

    private static RemoteServerProperties properties(Signup signup, int chatDays, String googleId, String googleSecret, String githubId, String githubSecret)
    {
        Duration second = Duration.ofSeconds(1);
        return new RemoteServerProperties("test.example", "", "admin@example.com", false, second, second, second, second, "", "", "", signup, "https://example.com/", "", "", 500,
                3000, 120, "", 300, chatDays, googleId, googleSecret, githubId, githubSecret);
    }
}

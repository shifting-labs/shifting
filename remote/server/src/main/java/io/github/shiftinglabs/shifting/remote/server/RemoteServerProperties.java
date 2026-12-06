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

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.EMAIL;
import static java.util.Objects.requireNonNull;

/**
 * How the server runs: the name devices sign into their hellos, the admin's email, whether it sits behind its proxy, how long
 * a new connection has to say hello, how often it pings, and how long a silent connection lasts.
 */
@ConfigurationProperties("shifting.server")
public record RemoteServerProperties(
        String host,
        String admin,
        @DefaultValue("false") boolean behindProxy,
        @DefaultValue("5s") Duration helloTimeout,
        @DefaultValue("25s") Duration pingInterval,
        @DefaultValue("60s") Duration silenceLimit)
{
    public RemoteServerProperties
    {
        requireNonNull(host, "host is null");
        checkArgument(!host.isBlank(), "The server needs its host name");
        checkArgument(admin != null && EMAIL.matcher(admin).matches(), "Set SHIFTING_SERVER_ADMIN to the admin's email");
        requireNonNull(helloTimeout, "helloTimeout is null");
        requireNonNull(pingInterval, "pingInterval is null");
        requireNonNull(silenceLimit, "silenceLimit is null");
    }
}
